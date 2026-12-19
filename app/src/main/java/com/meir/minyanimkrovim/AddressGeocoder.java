package com.meir.minyanimkrovim;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * הפיכת כתובת מוקלדת ("חזון איש 47, בני ברק") לנקודה על המפה, בלי שירות חיצוני.
 * סדר החיפוש האופליין:
 * (א) {@link AddressDb} - מאגר הרחובות ומספרי הבית של כל הארץ (assets/addrdb, מקור OpenStreetMap);
 *     תומך גם בשאילתה בלי עיר (רשימת יישובים לבחירה) וברחובות דומים (לא ממוזגים);
 * (ב) אם לא נמצא - {@link AddressMatcher}: כתובות בתי הכנסת שכבר בנתונים הארציים (אינטרפולציה בין
 *     בתי כנסת באותו רחוב ומאותו צד; בלי מספר - מרכז הרחוב). הכתובות בנתונים הן טקסט חופשי "רחוב מספר עיר";
 * (ג) אם לא נמצא - הצעה לחפש באינטרנט (Nominatim), רק כפעולה נפרדת שהמשתמש יזם.
 * כל החיפושים רצים בחוט רקע; ה-callback חוזר ב-thread הראשי.
 */
public class AddressGeocoder {

    /** תוצאה אחת: נקודה + תווית להצגה/שמירה + הערכת דיוק. */
    public static class Result {
        public final double lat, lon;
        public final String label;
        public final String accuracy;
        /** true אם זה רק מרכז הרחוב (לא מספר הבית). */
        final boolean streetCenter;
        Result(double lat, double lon, String label, String accuracy) {
            this(lat, lon, label, accuracy, false);
        }
        Result(double lat, double lon, String label, String accuracy, boolean streetCenter) {
            this.lat = lat; this.lon = lon; this.label = label; this.accuracy = accuracy;
            this.streetCenter = streetCenter;
        }
    }

    public interface Callback {
        /** רשימה לא ריקה (יותר מתוצאה אחת = עמימות, יש לבקש מהמשתמש לבחור). */
        void onResults(List<Result> results);
        void onNotFound();
        void onError(String message);
    }

    public interface TextCallback { void onText(String text); }

    private static final String NOMINATIM =
            "https://nominatim.openstreetmap.org/search?format=json&limit=5&countrycodes=il&accept-language=he&q=";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AddressGeocoder() { }

    // ------------------------------------------------------------------ אופליין

    public static void searchOffline(final Context context, final String query, final Callback cb) {
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                List<Result> res = null;
                String err = null;
                List<Result> db = searchDb(app, query);
                try {
                    // כשהמאגר מצא רק מרכז רחוב למרות שביקשו מספר בית - כתובת בית כנסת מדויקת עדיפה, אם יש
                    if (db.isEmpty() || (hasDigit(query) && allCenter(db))) {
                        res = AddressMatcher.offlineSearch(MinyanDataStore.listAllNational(app), query);
                    }
                } catch (Exception e) {
                    err = NavigationHelper.friendlyError(e);
                }
                if (res == null || res.isEmpty()) {
                    res = db;
                    err = null;
                }
                final List<Result> fr = res;
                final String fe = err;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (fe != null) cb.onError(fe);
                        else if (fr == null || fr.isEmpty()) cb.onNotFound();
                        else cb.onResults(fr);
                    }
                });
            }
        }, "geo-offline").start();
    }

    /**
     * חיפוש אופליין סינכרוני (לממשק לאפליקציות אחרות, שרץ ממילא ברקע): עיר/שכונה מהרשימה המובנית,
     * שם יישוב בלבד (מרכז היישוב), ואחרת כמו {@link #searchOffline} - מאגר הרחובות ואז כתובות בתי הכנסת.
     * רשימה ריקה = לא נמצא.
     */
    static List<Result> searchOfflineSync(Context context, String query) {
        Context app = context.getApplicationContext();
        List<Result> out = new ArrayList<>();
        String q = AddressDb.norm(query);
        if (q.length() == 0) return out;
        for (DefaultCities.City c : DefaultCities.ALL) {
            if (AddressDb.norm(c.name).equals(q)) {
                out.add(new Result(c.lat, c.lon, c.name, "מרכז האזור"));
                return out;
            }
        }
        try {
            AddressDb.Hit h = db(app).settlementCenter(query);
            if (h != null) {
                out.add(new Result(h.lat, h.lon, h.label, h.accuracy, true));
                return out;
            }
        } catch (Exception ignored) {
        } catch (OutOfMemoryError ignored) {
        }
        List<Result> dbRes = searchDb(app, query);
        try {
            if (dbRes.isEmpty() || (hasDigit(query) && allCenter(dbRes))) {
                List<Result> m = AddressMatcher.offlineSearch(MinyanDataStore.listAllNational(app), query);
                if (m != null && !m.isEmpty()) return m;
            }
        } catch (Exception ignored) {
        }
        return dbRes;
    }

    // ------------------------------------------------------------------ מאגר הרחובות (assets/addrdb)

    private static AddressDb dbInstance;

    private static synchronized AddressDb db(final Context app) {
        if (dbInstance == null) {
            dbInstance = new AddressDb(new AddressDb.Source() {
                @Override public InputStream open(String name) throws IOException {
                    try {
                        return app.getAssets().open("addrdb/" + name);
                    } catch (java.io.FileNotFoundException e) {
                        // באריזת ה-APK הסיומת .gz נמחקת מ-assets (והקובץ נשמר לא דחוס) - בלי זה המאגר לא נטען כלל
                        if (!name.endsWith(".gz")) throw e;
                        return app.getAssets().open("addrdb/" + name.substring(0, name.length() - 3));
                    }
                }
            });
        }
        return dbInstance;
    }

    /** חיפוש במאגר; כל כשל (קובץ חסר, חוסר זיכרון) = רשימה ריקה, והחיפוש ממשיך למקור הבא. */
    private static List<Result> searchDb(Context app, String query) {
        List<Result> out = new ArrayList<>();
        try {
            for (AddressDb.Hit h : db(app).search(query)) {
                out.add(new Result(h.lat, h.lon, h.label, h.accuracy, "center".equals(h.how)));
            }
        } catch (Exception ignored) {
            out.clear();
        } catch (OutOfMemoryError e) {
            out.clear();
        }
        return out;
    }

    private static boolean hasDigit(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isDigit(s.charAt(i))) return true;
        return false;
    }

    private static boolean allCenter(List<Result> l) {
        for (Result r : l) if (!r.streetCenter) return false;
        return true;
    }

    /** כתובת מילולית של בית הכנסת הקרוב ביותר (עד 400 מ') - לתיאור מיקום GPS. null אם אין. */
    public static void describeNearest(final Context context, final double lat, final double lon,
                                       final TextCallback cb) {
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                String text = null;
                try {
                    double best = 0.4;
                    for (MinyanDataStore.ShulInfo s : MinyanDataStore.listAllNational(app)) {
                        if (s.address == null || s.address.trim().length() == 0) continue;
                        double d = MinyanDataStore.distanceKm(lat, lon, s.lat, s.lon);
                        if (d < best) { best = d; text = s.address.trim(); }
                    }
                } catch (Exception ignored) { }
                final String ft = text;
                MAIN.post(new Runnable() { @Override public void run() { cb.onText(ft); } });
            }
        }, "geo-describe").start();
    }

    // מנוע ההתאמה (ניתוח כתובות, אינטרפולציה) הוצא ל-AddressMatcher כדי שיהיה ניתן לבדיקה בלי Android.


    // ------------------------------------------------------------------ אינטרנט (Nominatim)

    /** רק ביוזמת המשתמש: שולח את הכתובת ל-OpenStreetMap. */
    public static void searchOnline(final Context context, final String query, final Callback cb) {
        if (!NetPrefs.isOnline(context)) { cb.onError(context.getString(R.string.net_off_search)); return; }
        new Thread(new Runnable() {
            @Override public void run() {
                List<Result> res = null;
                String err = null;
                try {
                    res = nominatim(query);
                } catch (Exception e) {
                    err = NavigationHelper.friendlyError(e);
                }
                final List<Result> fr = res;
                final String fe = err;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (fe != null) cb.onError(fe);
                        else if (fr == null || fr.isEmpty()) cb.onNotFound();
                        else cb.onResults(fr);
                    }
                });
            }
        }, "geo-online").start();
    }

    private static List<Result> nominatim(String query) throws Exception {
        String url = NOMINATIM + URLEncoder.encode(query.trim(), "UTF-8");
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        if (conn instanceof HttpsURLConnection && Build.VERSION.SDK_INT < 21) {
            // אנדרואיד 4.x: TLS 1.2 קיים אבל כבוי כברירת מחדל
            try {
                ((HttpsURLConnection) conn).setSSLSocketFactory(new Tls12SocketFactory());
            } catch (Exception ignored) { }
        }
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("User-Agent", "MinyanimKrovim-Android");
        conn.setRequestProperty("Accept-Language", "he");
        String body;
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException(NavigationHelper.httpErrorText(code));
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 512 * 1024) throw new IOException("תשובה גדולה מהצפוי");
            }
            body = out.toString("UTF-8");
        } finally {
            conn.disconnect();
        }
        JSONArray arr = new JSONArray(body);
        List<Result> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            double lat = Double.parseDouble(o.getString("lat"));
            double lon = Double.parseDouble(o.getString("lon"));
            out.add(new Result(lat, lon, shortName(o.optString("display_name", query)), "OpenStreetMap"));
        }
        return out;
    }

    /** display_name של Nominatim ארוך (כולל מחוז ומדינה) - שומרים 3 הרכיבים הראשונים. */
    private static String shortName(String s) {
        String[] parts = s.split(",");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length && i < 3; i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts[i].trim());
        }
        return sb.toString();
    }

    /** עוטף SSLSocketFactory ומפעיל TLSv1.2 על כל סוקט (נדרש ל-API 16-20). */
    private static class Tls12SocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;

        Tls12SocketFactory() throws Exception {
            SSLContext ctx = SSLContext.getInstance("TLSv1.2");
            ctx.init(null, null, null);
            delegate = ctx.getSocketFactory();
        }

        private Socket enable(Socket s) {
            if (s instanceof SSLSocket) ((SSLSocket) s).setEnabledProtocols(new String[]{"TLSv1.1", "TLSv1.2"});
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return enable(delegate.createSocket(s, host, port, autoClose));
        }
        @Override public Socket createSocket(String host, int port) throws IOException {
            return enable(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return enable(delegate.createSocket(host, port, localHost, localPort));
        }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return enable(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return enable(delegate.createSocket(address, port, localAddress, localPort));
        }
    }
}
