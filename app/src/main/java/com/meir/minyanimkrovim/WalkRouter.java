package com.meir.minyanimkrovim;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * ניתוב A* על {@link WalkGraph} (מערכי int). נקודת המוצא והיעד מוצמדות לקשת כ"צמתים וירטואליים":
 * הקשת המוצמדת מתפצלת לשני חלקים (עד הצומת A ועד הצומת B) בלי לשנות את הגרף עצמו.
 * משקל קשת = אורך בעשירית מטר, כפול 1.4 במדרגות וכפול 1.15 בכביש ראשי (primary/trunk) - העדפה לשבילים ולרחובות שקטים.
 * היוריסטיקה = מרחק אווירי (קטן-שווה למשקל האמיתי, ולכן המסלול אופטימלי).
 * לוגיקה טהורה (בלי Context). מימוש הייחוס בפייתון: tools/walkgraph_common.py (route).
 */
final class WalkRouter {

    private WalkRouter() { }

    /** קטע במסלול: קשת (או חלק ממנה) בכיוון ההליכה. */
    static final class Seg {
        String name = "";
        int flags;
        int cls;
        double lenM;
        double[] lat, lon;   // נקודות הקטע בכיוון ההליכה (מעלות)

        boolean steps() { return (flags & WalkGraph.F_STEPS) != 0; }
        boolean crossing() { return (flags & WalkGraph.F_CROSS) != 0; }
    }

    static final class Route {
        final List<Seg> segs = new ArrayList<Seg>();
        double totalM;
    }

    /** משקל קשת בעשירית מטר, לפי אורך נתון. */
    static int weight(WalkGraph g, int e, int lenDm) {
        int f = g.edgeFlags[e];
        if ((f & WalkGraph.F_STEPS) != 0) return (int) ((long) lenDm * 14 / 10);
        if (g.cls(e) >= 4) return (int) ((long) lenDm * 115 / 100);
        return lenDm;
    }

    private static double geomLenM(WalkGraph g, int e, int from, int to) {
        double s = 0;
        for (int i = from; i < to; i++) {
            s += WalkGraph.distM(g.pointLat(e, i) * WalkGraph.UNIT, g.pointLon(e, i) * WalkGraph.UNIT,
                    g.pointLat(e, i + 1) * WalkGraph.UNIT, g.pointLon(e, i + 1) * WalkGraph.UNIT);
        }
        return s;
    }

    /** חלק מקשת מנקודת הצמדה אל צומת A (towardA) או B. הנקודה הראשונה = נקודת ההצמדה. */
    private static Seg partial(WalkGraph g, WalkGraph.Snap s, boolean towardA) {
        int e = s.edge;
        int cnt = g.pointCount(e);
        List<double[]> pts = new ArrayList<double[]>();
        pts.add(new double[]{s.lat, s.lon});
        if (towardA) {
            for (int k = s.seg; k >= 0; k--) pts.add(new double[]{g.pointLat(e, k) * WalkGraph.UNIT, g.pointLon(e, k) * WalkGraph.UNIT});
        } else {
            for (int k = s.seg + 1; k < cnt; k++) pts.add(new double[]{g.pointLat(e, k) * WalkGraph.UNIT, g.pointLon(e, k) * WalkGraph.UNIT});
        }
        return segFrom(g, e, pts);
    }

    private static Seg segFrom(WalkGraph g, int e, List<double[]> pts) {
        Seg sg = new Seg();
        sg.name = g.names[g.edgeName[e]];
        sg.flags = g.edgeFlags[e];
        sg.cls = g.cls(e);
        sg.lat = new double[pts.size()];
        sg.lon = new double[pts.size()];
        double geom = 0;
        for (int i = 0; i < pts.size(); i++) {
            sg.lat[i] = pts.get(i)[0];
            sg.lon[i] = pts.get(i)[1];
            if (i > 0) geom += WalkGraph.distM(sg.lat[i - 1], sg.lon[i - 1], sg.lat[i], sg.lon[i]);
        }
        // קנה מידה: האורך האמיתי של הקשת (מהמקור) מול אורך הצורה המפושטת
        double full = geomLenM(g, e, 0, g.pointCount(e) - 1);
        sg.lenM = full > 0 ? geom * (g.edgeLenDm[e] / 10.0) / full : geom;
        return sg;
    }

    private static Seg fullEdge(WalkGraph g, int e, boolean reverse) {
        int cnt = g.pointCount(e);
        List<double[]> pts = new ArrayList<double[]>();
        for (int k = 0; k < cnt; k++) {
            int kk = reverse ? cnt - 1 - k : k;
            pts.add(new double[]{g.pointLat(e, kk) * WalkGraph.UNIT, g.pointLon(e, kk) * WalkGraph.UNIT});
        }
        Seg s = segFrom(g, e, pts);
        s.lenM = g.edgeLenDm[e] / 10.0;
        return s;
    }

    private static int partWeight(WalkGraph g, int e, Seg part) {
        return weight(g, e, (int) Math.round(part.lenM * 10));
    }

    private static Seg reversed(Seg s) {
        Seg r = new Seg();
        r.name = s.name;
        r.flags = s.flags;
        r.cls = s.cls;
        r.lenM = s.lenM;
        int n = s.lat.length;
        r.lat = new double[n];
        r.lon = new double[n];
        for (int i = 0; i < n; i++) {
            r.lat[i] = s.lat[n - 1 - i];
            r.lon[i] = s.lon[n - 1 - i];
        }
        return r;
    }

    /** מסלול מנקודה מוצמדת o לנקודה מוצמדת d, או null אם אין (לא אמור לקרות ברכיב קשיר אחד). */
    static Route route(WalkGraph g, WalkGraph.Snap o, WalkGraph.Snap d) {
        Route res = new Route();
        // אותה קשת: הליכה ישירה בין שתי הנקודות
        if (o.edge == d.edge) {
            boolean fwd = o.seg < d.seg || (o.seg == d.seg && o.t <= d.t);
            WalkGraph.Snap p = fwd ? o : d, q = fwd ? d : o;
            List<double[]> pts = new ArrayList<double[]>();
            pts.add(new double[]{p.lat, p.lon});
            for (int k = p.seg + 1; k <= q.seg; k++) {
                pts.add(new double[]{g.pointLat(o.edge, k) * WalkGraph.UNIT, g.pointLon(o.edge, k) * WalkGraph.UNIT});
            }
            pts.add(new double[]{q.lat, q.lon});
            Seg sg = segFrom(g, o.edge, pts);
            if (!fwd) sg = reversed(sg);
            res.segs.add(sg);
            res.totalM = sg.lenM;
            return res;
        }
        int n = g.nodeCount;
        int[] gs = new int[n];
        int[] prevEdge = new int[n];
        int[] prevNode = new int[n];
        boolean[] closed = new boolean[n];
        Arrays.fill(gs, Integer.MAX_VALUE);
        Arrays.fill(prevEdge, -2);
        Arrays.fill(prevNode, -1);

        // זריעה: שני קצות הקשת של המוצא
        Seg oToA = partial(g, o, true), oToB = partial(g, o, false);
        int a0 = g.edgeA[o.edge], b0 = g.edgeB[o.edge];
        // חלקי היעד: מצומת הקצה אל נקודת היעד
        Seg dFromA = reversed(partial(g, d, true)), dFromB = reversed(partial(g, d, false));
        int a1 = g.edgeA[d.edge], b1 = g.edgeB[d.edge];
        int wA1 = partWeight(g, d.edge, dFromA), wB1 = partWeight(g, d.edge, dFromB);

        PriorityQueue<Long> pq = new PriorityQueue<Long>();
        int wOa = partWeight(g, o.edge, oToA), wOb = partWeight(g, o.edge, oToB);
        seed(g, pq, gs, prevEdge, a0, wOa, d);
        if (wOb < gs[b0]) seed(g, pq, gs, prevEdge, b0, wOb, d);
        // סימון מקור הזריעה (-1 = זריעה מהחלק של המוצא; נבדוק לפי הצומת)
        int bestTotal = Integer.MAX_VALUE, bestEnd = -1;
        while (!pq.isEmpty()) {
            long top = pq.poll();
            int f = (int) (top >>> 32);
            int u = (int) (top & 0xFFFFFFFFL);
            if (f >= bestTotal) break;
            if (closed[u]) continue;
            closed[u] = true;
            int gu = gs[u];
            if (u == a1 && gu + wA1 < bestTotal) { bestTotal = gu + wA1; bestEnd = u; }
            if (u == b1 && gu + wB1 < bestTotal) { bestTotal = gu + wB1; bestEnd = u; }
            for (int i = g.adjStart[u]; i < g.adjStart[u + 1]; i++) {
                int e = g.adjEdge[i];
                int v = g.otherEnd(e, u);
                if (closed[v]) continue;
                int nw = gu + weight(g, e, g.edgeLenDm[e]);
                if (nw < gs[v]) {
                    gs[v] = nw;
                    prevEdge[v] = e;
                    prevNode[v] = u;
                    pq.add(key(nw + heuristic(g, v, d), v));
                }
            }
        }
        if (bestEnd < 0) return null;
        // שחזור: מהסוף להתחלה
        List<Seg> rev = new ArrayList<Seg>();
        // (אם a1==b1 או שני הקצוות מתאימים - נבחר את המשקל הנמוך כבר ב-bestEnd; נקבע לפי המשקל)
        int u = bestEnd;
        boolean endViaA = (u == a1) && (u != b1 || gs[u] + wA1 <= gs[u] + wB1);
        rev.add(endViaA ? dFromA : dFromB);
        while (true) {
            int pe = prevEdge[u];
            if (pe == -1) {
                // צומת זריעה: החלק הראשון מהמוצא
                rev.add(u == a0 && (u != b0 || wOa <= wOb) ? oToA : oToB);
                break;
            }
            int pu = prevNode[u];
            rev.add(fullEdge(g, pe, g.edgeA[pe] != pu));
            u = pu;
        }
        for (int i = rev.size() - 1; i >= 0; i--) {
            res.segs.add(rev.get(i));
            res.totalM += rev.get(i).lenM;
        }
        return res;
    }

    private static void seed(WalkGraph g, PriorityQueue<Long> pq, int[] gs, int[] prevEdge, int node, int w,
                             WalkGraph.Snap d) {
        if (w < gs[node]) {
            gs[node] = w;
            prevEdge[node] = -1;
            pq.add(key(w + heuristic(g, node, d), node));
        }
    }

    private static int heuristic(WalkGraph g, int node, WalkGraph.Snap d) {
        return (int) (WalkGraph.distM(g.nodeLat[node] * WalkGraph.UNIT, g.nodeLon[node] * WalkGraph.UNIT,
                d.lat, d.lon) * 10);
    }

    private static long key(int f, int node) {
        return ((long) f << 32) | (node & 0xFFFFFFFFL);
    }
}
