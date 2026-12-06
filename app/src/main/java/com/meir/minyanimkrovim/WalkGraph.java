package com.meir.minyanimkrovim;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.zip.GZIPInputStream;

/**
 * גרף הליכה אופליין לאזור אחד (למשל בני ברק), מתוך OpenStreetMap (ODbL).
 * הפורמט מוגדר ב-tools/walkgraph_common.py (המפרט בראש הקובץ שם); נבנה ע"י tools/build_walk_graph.py
 * ונשמר ב-assets/walkgraph/&lt;region&gt;.bin.gz. קובץ לכל אזור - כך אפשר להוסיף ערים בלי לשנות את הקוד.
 * לוגיקה טהורה (בלי Context): ניתן לבדוק ב-JUnit. הגרף אינו משתנה אחרי הטעינה - בטוח לשימוש מכמה חוטים.
 *
 * מבנה: צמתים (int[] בגודל 1e-5 מעלה) וקשתות דו-כיווניות; לכל קשת אורך בעשירית מטר, שם רחוב, דגלים
 * (מדרגות / מעבר חצייה / מחלקת דרך) ונקודות ביניים (צורה מפושטת). שכנויות בפורמט CSR.
 */
final class WalkGraph {

    static final int F_STEPS = 1;
    static final int F_CROSS = 2;
    static final int CLS_SHIFT = 2;

    static final double UNIT = 1e-5;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    String region;
    /** גבולות האזור המכוסה (מעלות). */
    double minLat, minLon, maxLat, maxLon;

    int nodeCount;
    int[] nodeLat, nodeLon;          // יחידות 1e-5
    String[] names;                  // names[0] = ""

    int edgeCount;
    int[] edgeA, edgeB, edgeLenDm, edgeName, edgeFlags;
    int[] shapeStart;                // edgeCount+1; נקודות הביניים של קשת e: [shapeStart[e], shapeStart[e+1])
    int[] shapeLat, shapeLon;

    int[] adjStart;                  // nodeCount+1
    int[] adjEdge;                   // אינדקסי קשתות לכל צומת

    /** תוצאת הצמדה של נקודה לקשת הקרובה. */
    static final class Snap {
        int edge;
        int seg;        // אינדקס הקטע בתוך הקשת (בין נקודה seg לנקודה seg+1 של {a, ביניים..., b})
        double t;       // 0..1 בתוך הקטע
        double lat, lon;
        double distM;   // מרחק הנקודה המקורית מהקשת
    }

    // ------------------------------------------------------------------ קריאה

    /**
     * קורא רק את הכותרת (קורא כמה מאות בתים ראשונים מהקובץ הדחוס) ומחזיר את גבולות האזור:
     * {minLat, minLon, maxLat, maxLon} במעלות. מאפשר לבחור קובץ בלי לטעון את כל הגרף.
     */
    static double[] readBounds(InputStream gz) throws IOException {
        InputStream in = new GZIPInputStream(new BufferedInputStream(gz, 1 << 12));
        byte[] head = new byte[256];
        int got = 0, n;
        while (got < head.length && (n = in.read(head, got, head.length - got)) > 0) got += n;
        in.close();
        byte[] d = new byte[got];
        System.arraycopy(head, 0, d, 0, got);
        if (d.length < 4 || d[0] != 'W' || d[1] != 'G') throw new IOException("walkgraph: bad magic");
        if (d[2] != 1) throw new IOException("walkgraph: unsupported version " + d[2]);
        R r = new R(d, 4);
        r.str();
        r.zz();
        r.zz();
        double minLat = r.zz() * UNIT, minLon = r.zz() * UNIT, maxLat = r.zz() * UNIT, maxLon = r.zz() * UNIT;
        return new double[]{minLat, minLon, maxLat, maxLon};
    }

    /** שטח תיבת הגבולות (מעלות רבועות) - לבחירת הגרף ההדוק ביותר כשכמה גרפים חופפים. */
    double area() {
        return (maxLat - minLat) * (maxLon - minLon);
    }

    static WalkGraph load(InputStream gz) throws IOException {
        InputStream in = new GZIPInputStream(new BufferedInputStream(gz, 1 << 15));
        ByteArrayOutputStream bo = new ByteArrayOutputStream(1 << 16);
        byte[] buf = new byte[1 << 14];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return parse(bo.toByteArray());
    }

    private static final class R {
        final byte[] d;
        int p;
        R(byte[] d, int p) { this.d = d; this.p = p; }
        int varint() throws IOException {
            int r = 0, sh = 0;
            while (true) {
                if (p >= d.length) throw new IOException("walkgraph: truncated");
                int b = d[p++] & 0xFF;
                r |= (b & 0x7F) << sh;
                if ((b & 0x80) == 0) return r;
                sh += 7;
                if (sh > 35) throw new IOException("walkgraph: bad varint");
            }
        }
        int zz() throws IOException {
            int v = varint();
            return (v & 1) == 0 ? (v >>> 1) : -((v + 1) >>> 1);
        }
        String str() throws IOException {
            int len = varint();
            if (len < 0 || p + len > d.length) throw new IOException("walkgraph: bad string");
            String s = new String(d, p, len, UTF8);
            p += len;
            return s;
        }
    }

    static WalkGraph parse(byte[] data) throws IOException {
        if (data.length < 4 || data[0] != 'W' || data[1] != 'G') throw new IOException("walkgraph: bad magic");
        if (data[2] != 1) throw new IOException("walkgraph: unsupported version " + data[2]);
        R r = new R(data, 4);
        WalkGraph g = new WalkGraph();
        g.region = r.str();
        int olat = r.zz(), olon = r.zz();
        g.minLat = r.zz() * UNIT;
        g.minLon = r.zz() * UNIT;
        g.maxLat = r.zz() * UNIT;
        g.maxLon = r.zz() * UNIT;
        int n = r.varint();
        g.nodeCount = n;
        g.nodeLat = new int[n];
        g.nodeLon = new int[n];
        int la = olat, lo = olon;
        for (int i = 0; i < n; i++) {
            la += r.zz();
            lo += r.zz();
            g.nodeLat[i] = la;
            g.nodeLon[i] = lo;
        }
        int nn = r.varint();
        g.names = new String[nn];
        for (int i = 0; i < nn; i++) g.names[i] = r.str();
        int m = r.varint();
        g.edgeCount = m;
        g.edgeA = new int[m];
        g.edgeB = new int[m];
        g.edgeLenDm = new int[m];
        g.edgeName = new int[m];
        g.edgeFlags = new int[m];
        g.shapeStart = new int[m + 1];
        int[] tmpLat = new int[256], tmpLon = new int[256];
        int total = 0;
        int a = 0;
        for (int e = 0; e < m; e++) {
            a += r.varint();
            int b = a + r.zz();
            if (a < 0 || a >= n || b < 0 || b >= n) throw new IOException("walkgraph: bad edge");
            g.edgeA[e] = a;
            g.edgeB[e] = b;
            g.edgeLenDm[e] = r.varint();
            g.edgeName[e] = r.varint();
            g.edgeFlags[e] = r.varint();
            int ns = r.varint();
            g.shapeStart[e] = total;
            if (total + ns > tmpLat.length) {
                int nl = Math.max(tmpLat.length * 2, total + ns);
                tmpLat = java.util.Arrays.copyOf(tmpLat, nl);
                tmpLon = java.util.Arrays.copyOf(tmpLon, nl);
            }
            int pl = g.nodeLat[a], po = g.nodeLon[a];
            for (int k = 0; k < ns; k++) {
                pl += r.zz();
                po += r.zz();
                tmpLat[total] = pl;
                tmpLon[total] = po;
                total++;
            }
        }
        g.shapeStart[m] = total;
        g.shapeLat = java.util.Arrays.copyOf(tmpLat, total);
        g.shapeLon = java.util.Arrays.copyOf(tmpLon, total);
        g.buildAdjacency();
        return g;
    }

    private void buildAdjacency() {
        int[] deg = new int[nodeCount + 1];
        for (int e = 0; e < edgeCount; e++) {
            deg[edgeA[e]]++;
            if (edgeB[e] != edgeA[e]) deg[edgeB[e]]++;
        }
        adjStart = new int[nodeCount + 1];
        for (int i = 0; i < nodeCount; i++) adjStart[i + 1] = adjStart[i] + deg[i];
        adjEdge = new int[adjStart[nodeCount]];
        int[] fill = new int[nodeCount];
        for (int e = 0; e < edgeCount; e++) {
            adjEdge[adjStart[edgeA[e]] + fill[edgeA[e]]++] = e;
            if (edgeB[e] != edgeA[e]) adjEdge[adjStart[edgeB[e]] + fill[edgeB[e]]++] = e;
        }
    }

    // ------------------------------------------------------------------ שאילתות

    /** האם הנקודה בתוך האזור שהגרף מכסה (תיבת הגבולות שנמשכה). */
    boolean contains(double lat, double lon) {
        return lat >= minLat && lat <= maxLat && lon >= minLon && lon <= maxLon;
    }

    /** מספר הנקודות בקשת, כולל שני הצמתים: ביניים + 2. */
    int pointCount(int e) {
        return shapeStart[e + 1] - shapeStart[e] + 2;
    }

    /** נקודה k של הקשת (0 = צומת a, האחרונה = צומת b), ביחידות 1e-5. */
    int pointLat(int e, int k) {
        if (k == 0) return nodeLat[edgeA[e]];
        int cnt = shapeStart[e + 1] - shapeStart[e];
        if (k == cnt + 1) return nodeLat[edgeB[e]];
        return shapeLat[shapeStart[e] + k - 1];
    }

    int pointLon(int e, int k) {
        if (k == 0) return nodeLon[edgeA[e]];
        int cnt = shapeStart[e + 1] - shapeStart[e];
        if (k == cnt + 1) return nodeLon[edgeB[e]];
        return shapeLon[shapeStart[e] + k - 1];
    }

    int otherEnd(int e, int node) {
        return edgeA[e] == node ? edgeB[e] : edgeA[e];
    }

    int cls(int e) {
        return (edgeFlags[e] >> CLS_SHIFT) & 7;
    }

    /**
     * מצמיד נקודה לקטע הקרוב ביותר בגרף. null אם הקרוב ביותר רחוק מ-maxM מטר (או שהגרף ריק).
     * סריקה לינארית של כל הקטעים (מאות אלפי פעולות - מילי-שניות בודדות).
     */
    Snap snap(double lat, double lon, double maxM) {
        double coslat = Math.cos(Math.toRadians(lat));
        double mPerDegLat = 111320.0, mPerDegLon = 111320.0 * coslat;
        double best = Double.MAX_VALUE;
        Snap s = null;
        for (int e = 0; e < edgeCount; e++) {
            int cnt = pointCount(e);
            double ay = pointLat(e, 0) * UNIT, ax = pointLon(e, 0) * UNIT;
            for (int i = 0; i + 1 < cnt; i++) {
                double by = pointLat(e, i + 1) * UNIT, bx = pointLon(e, i + 1) * UNIT;
                double dx = (bx - ax) * mPerDegLon, dy = (by - ay) * mPerDegLat;
                double px = (lon - ax) * mPerDegLon, py = (lat - ay) * mPerDegLat;
                double len2 = dx * dx + dy * dy;
                double t = len2 == 0 ? 0 : (px * dx + py * dy) / len2;
                if (t < 0) t = 0;
                else if (t > 1) t = 1;
                double ex = px - t * dx, ey = py - t * dy;
                double d2 = ex * ex + ey * ey;
                if (d2 < best) {
                    best = d2;
                    if (s == null) s = new Snap();
                    s.edge = e;
                    s.seg = i;
                    s.t = t;
                    s.lat = ay + t * (by - ay);
                    s.lon = ax + t * (bx - ax);
                }
                ay = by;
                ax = bx;
            }
        }
        if (s == null) return null;
        s.distM = Math.sqrt(best);
        return s.distM <= maxM ? s : null;
    }

    /** מרחק בקו אווירי במטרים (מקורב אקוויריקטנגולרי; מספיק לטווחי עיר). */
    static double distM(double lat1, double lon1, double lat2, double lon2) {
        double coslat = Math.cos(Math.toRadians((lat1 + lat2) / 2));
        double dy = (lat2 - lat1) * 111320.0, dx = (lon2 - lon1) * 111320.0 * coslat;
        return Math.sqrt(dx * dx + dy * dy);
    }
}
