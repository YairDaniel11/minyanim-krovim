package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * בדיקות גרף ההליכה האופליין (WalkGraph / WalkRouter / WalkInstructions) מול fixture קטן:
 * תת-גרף של בני ברק (רדיוס 500 מ' סביב רבי עקיבא) ב-src/test/resources/walkgraph/test.bin.gz.
 * הערכים הצפויים נלקחו ממימוש הייחוס בפייתון (tools/walkgraph_common.py) על אותו קובץ:
 * מוצא רבי עקיבא 17 (32.08982,34.82633) -> יעד (32.09271,34.83122): 903.7 מ', 4 צעדים + הגעה.
 */
public class WalkRoutingTest {

    private static final double O_LAT = 32.08982, O_LON = 34.82633;
    private static final double D_LAT = 32.09271, D_LON = 34.83122;

    private WalkGraph g;

    @Before
    public void setUp() throws IOException {
        InputStream in = WalkRoutingTest.class.getResourceAsStream("/walkgraph/test.bin.gz");
        assertNotNull("fixture חסר", in);
        g = WalkGraph.load(in);
    }

    /** התבניות העבריות, זהות ל-strings.xml (walk_*). */
    private static final Map<String, String> T = new HashMap<String, String>();
    static {
        T.put("walk_depart", "התחל ללכת %1$s (%2$d מטר)");
        T.put("walk_straight", "המשך ישר %1$s (%2$d מטר)");
        T.put("walk_turn_line", "%1$s %2$s (%3$d מטר)");
        T.put("walk_turn_slight_right", "פנה קלות ימינה");
        T.put("walk_turn_right", "פנה ימינה");
        T.put("walk_turn_sharp_right", "פנה בחדות ימינה");
        T.put("walk_turn_slight_left", "פנה קלות שמאלה");
        T.put("walk_turn_left", "פנה שמאלה");
        T.put("walk_turn_sharp_left", "פנה בחדות שמאלה");
        T.put("walk_turn_uturn", "פנה פרסה");
        T.put("walk_cross", "חצה את הכביש (%1$d מטר)");
        T.put("walk_cross_named", "חצה את %1$s (%2$d מטר)");
        T.put("walk_steps", "עלה/רד במדרגות %1$s (%2$d מטר)");
        T.put("walk_and", "%1$s ו%2$s");
        T.put("walk_arrive", "הגעת ליעד");
        T.put("walk_on_street", "ב%1$s");
        T.put("walk_on_path", "בשביל");
        T.put("walk_on_sidewalk", "במדרכה");
    }

    private static final WalkInstructions.Templates TEMPLATES = new WalkInstructions.Templates() {
        @Override public String get(String key) {
            String s = T.get(key);
            if (s == null) throw new IllegalArgumentException(key);
            return s;
        }
    };

    // ------------------------------------------------------------------ WalkGraph

    /** קריאת הכותרת בלבד (בחירת קובץ בלי לטעון גרף) מחזירה את אותם גבולות כמו הטעינה המלאה. */
    @Test
    public void readBounds_matchesFullLoad() throws IOException {
        InputStream in = WalkRoutingTest.class.getResourceAsStream("/walkgraph/test.bin.gz");
        assertNotNull("fixture חסר", in);
        double[] b = WalkGraph.readBounds(in);
        assertEquals(g.minLat, b[0], 1e-9);
        assertEquals(g.minLon, b[1], 1e-9);
        assertEquals(g.maxLat, b[2], 1e-9);
        assertEquals(g.maxLon, b[3], 1e-9);
        assertTrue(g.area() > 0);
    }

    @Test
    public void load_counts() {
        assertEquals("test", g.region);
        assertEquals(167, g.nodeCount);
        assertEquals(221, g.edgeCount);
        assertEquals("", g.names[0]);
        assertTrue(g.contains(O_LAT, O_LON));
        assertFalse(g.contains(32.0, 34.8));
        // שכנויות: סכום הדרגות = 2 * קשתות פחות לולאות (קשת שחוזרת לאותו צומת נספרת פעם אחת)
        int loops = 0;
        for (int e = 0; e < g.edgeCount; e++) if (g.edgeA[e] == g.edgeB[e]) loops++;
        assertEquals(2 * g.edgeCount - loops, g.adjStart[g.nodeCount]);
    }

    @Test
    public void snap_originAndFar() {
        WalkGraph.Snap s = g.snap(O_LAT, O_LON, 250);
        assertNotNull(s);
        assertEquals(26.5, s.distM, 1.5);                 // ייחוס פייתון: 26.55 מ'
        assertEquals("רבי עקיבא", g.names[g.edgeName[s.edge]]);
        assertNull(g.snap(32.0, 34.8, 250));              // רחוק מהגרף
        assertNull(g.snap(O_LAT, O_LON, 5));              // מעל הסף
        // נקודה שנמצאת בדיוק על צומת מוצמדת במרחק ~0
        WalkGraph.Snap n = g.snap(g.nodeLat[10] * WalkGraph.UNIT, g.nodeLon[10] * WalkGraph.UNIT, 50);
        assertNotNull(n);
        assertEquals(0.0, n.distM, 0.2);
    }

    // ------------------------------------------------------------------ WalkRouter

    @Test
    public void route_knownPair() {
        WalkGraph.Snap o = g.snap(O_LAT, O_LON, 250), d = g.snap(D_LAT, D_LON, 250);
        WalkRouter.Route r = WalkRouter.route(g, o, d);
        assertNotNull(r);
        assertEquals(903.7, r.totalM, 5.0);               // ייחוס פייתון
        // הקטע הראשון מתחיל בנקודת ההצמדה של המוצא, האחרון נגמר בנקודת ההצמדה של היעד
        WalkRouter.Seg first = r.segs.get(0), last = r.segs.get(r.segs.size() - 1);
        assertEquals(o.lat, first.lat[0], 1e-9);
        assertEquals(o.lon, first.lon[0], 1e-9);
        assertEquals(d.lat, last.lat[last.lat.length - 1], 1e-9);
        assertEquals(d.lon, last.lon[last.lon.length - 1], 1e-9);
        // רציפות: סוף כל קטע = תחילת הבא
        for (int i = 1; i < r.segs.size(); i++) {
            WalkRouter.Seg a = r.segs.get(i - 1), b = r.segs.get(i);
            assertEquals(a.lat[a.lat.length - 1], b.lat[0], 1e-5);
            assertEquals(a.lon[a.lon.length - 1], b.lon[0], 1e-5);
        }
    }

    @Test
    public void route_symmetricAndSameEdge() {
        WalkGraph.Snap o = g.snap(O_LAT, O_LON, 250), d = g.snap(D_LAT, D_LON, 250);
        double ab = WalkRouter.route(g, o, d).totalM, ba = WalkRouter.route(g, d, o).totalM;
        assertEquals(ab, ba, ab * 0.02);
        // שתי נקודות על אותה קשת: מסלול ישיר, קצר מאורך הקשת
        int e = o.edge;
        double[] p = new double[2], q = new double[2];
        int cnt = g.pointCount(e);
        p[0] = g.pointLat(e, 0) * WalkGraph.UNIT;
        p[1] = g.pointLon(e, 0) * WalkGraph.UNIT;
        q[0] = g.pointLat(e, cnt - 1) * WalkGraph.UNIT;
        q[1] = g.pointLon(e, cnt - 1) * WalkGraph.UNIT;
        WalkGraph.Snap s1 = g.snap(p[0], p[1], 5), s2 = g.snap(q[0], q[1], 5);
        if (s1 != null && s2 != null && s1.edge == e && s2.edge == e) {
            WalkRouter.Route r = WalkRouter.route(g, s1, s2);
            assertNotNull(r);
            assertEquals(1, r.segs.size());
            assertTrue(r.totalM <= g.edgeLenDm[e] / 10.0 + 1);
        }
    }

    @Test
    public void weight_stepsAndMainRoad() {
        // מדרגות יקרות פי 1.4; כביש ראשי (cls 4) פי 1.15; שביל רגיל כאורכו
        int stepsEdge = -1, plainEdge = -1;
        for (int e = 0; e < g.edgeCount; e++) {
            if ((g.edgeFlags[e] & WalkGraph.F_STEPS) != 0 && stepsEdge < 0) stepsEdge = e;
            if (g.edgeFlags[e] == (1 << WalkGraph.CLS_SHIFT) && plainEdge < 0) plainEdge = e;
        }
        if (stepsEdge >= 0) assertEquals(140, WalkRouter.weight(g, stepsEdge, 100));
        if (plainEdge >= 0) assertEquals(100, WalkRouter.weight(g, plainEdge, 100));
    }

    // ------------------------------------------------------------------ WalkInstructions

    @Test
    public void instructions_knownRoute() {
        WalkGraph.Snap o = g.snap(O_LAT, O_LON, 250), d = g.snap(D_LAT, D_LON, 250);
        List<WalkInstructions.Step> st = WalkInstructions.build(WalkRouter.route(g, o, d));
        // ייחוס פייתון: התחל ברבי עקיבא 200, ישר במצדה 140, ימינה במדרכה 85, ישר במנחם בגין 490, הגעה
        assertEquals(5, st.size());
        assertEquals(WalkInstructions.DEPART, st.get(0).type);
        assertEquals("רבי עקיבא", st.get(0).name);
        assertEquals(200, st.get(0).meters, 10);
        assertEquals(WalkInstructions.STRAIGHT, st.get(1).type);
        assertEquals("מצדה", st.get(1).name);
        assertEquals(WalkInstructions.TURN, st.get(2).type);
        assertEquals(WalkInstructions.T_RIGHT, st.get(2).turn);
        assertEquals("", st.get(2).name);
        assertEquals(WalkInstructions.STRAIGHT, st.get(3).type);
        assertEquals("מנחם בגין", st.get(3).name);
        assertEquals(490, st.get(3).meters, 10);
        assertEquals(WalkInstructions.ARRIVE, st.get(4).type);
        List<String> txt = WalkInstructions.formatAll(st, TEMPLATES);
        assertTrue(txt.get(0).startsWith("התחל ללכת ברחוב רבי עקיבא ("));
        assertTrue(txt.get(2).startsWith("פנה ימינה במדרכה ("));
        assertEquals("הגעת ליעד", txt.get(4));
    }

    private static WalkRouter.Seg seg(String name, int flags, double lenM, double lat0, double lon0,
                                      double lat1, double lon1) {
        WalkRouter.Seg s = new WalkRouter.Seg();
        s.name = name;
        s.flags = flags;
        s.cls = (flags >> WalkGraph.CLS_SHIFT) & 7;
        s.lenM = lenM;
        s.lat = new double[]{lat0, lat1};
        s.lon = new double[]{lon0, lon1};
        return s;
    }

    @Test
    public void instructions_crossingStepsAndMerging() {
        WalkRouter.Route r = new WalkRouter.Route();
        // צפונה 100 מ' ברחוב אבן גבירול (שני קטעים עוקבים עם אותו שם - מתאחדים)
        r.segs.add(seg("אבן גבירול", 1 << 2, 60, 32.0000, 34.8, 32.00054, 34.8));
        r.segs.add(seg("אבן גבירול", 1 << 2, 40, 32.00054, 34.8, 32.0009, 34.8));
        // חציה מזרחה 10 מ' (דגל מעבר חצייה)
        r.segs.add(seg("", WalkGraph.F_CROSS, 10, 32.0009, 34.8, 32.0009, 34.80011));
        // מדרגות, אותו כיוון (מזרח), 8 מ'
        r.segs.add(seg("", WalkGraph.F_STEPS, 8, 32.0009, 34.80011, 32.0009, 34.80019));
        // רחוב הרצל מזרחה 80 מ'
        r.segs.add(seg("הרצל", 1 << 2, 80, 32.0009, 34.80019, 32.0009, 34.80091));
        List<WalkInstructions.Step> st = WalkInstructions.build(r);
        assertEquals(5, st.size());
        assertEquals(WalkInstructions.DEPART, st.get(0).type);
        assertEquals(100, st.get(0).meters);
        assertEquals(WalkInstructions.CROSS, st.get(1).type);
        assertEquals(WalkInstructions.T_RIGHT, st.get(1).turn);
        assertEquals(WalkInstructions.STEPS, st.get(2).type);
        assertEquals(WalkInstructions.T_NONE, st.get(2).turn);
        assertEquals(WalkInstructions.STRAIGHT, st.get(3).type);   // מזרחה אחרי מזרחה
        List<String> txt = WalkInstructions.formatAll(st, TEMPLATES);
        assertEquals("התחל ללכת ברחוב אבן גבירול (100 מטר)", txt.get(0));
        assertEquals("פנה ימינה וחצה את הכביש (10 מטר)", txt.get(1));
        assertEquals("עלה/רד במדרגות בשביל (8 מטר)", txt.get(2));
        assertEquals("המשך ישר ברחוב הרצל (80 מטר)", txt.get(3));
        assertEquals("הגעת ליעד", txt.get(4));
    }

    @Test
    public void instructions_tinyUnnamedAbsorbed() {
        WalkRouter.Route r = new WalkRouter.Route();
        r.segs.add(seg("הרצל", 1 << 2, 100, 32.0000, 34.8, 32.0009, 34.8));
        r.segs.add(seg("", 1 << 2, 6, 32.0009, 34.8, 32.00095, 34.8));       // קטע זעיר ללא שם - נבלע
        // רחוב חדש לכיוון מזרח (פנייה ימינה 90 מעלות)
        r.segs.add(seg("בן גוריון", 1 << 2, 50, 32.00095, 34.8, 32.00095, 34.80053));
        List<WalkInstructions.Step> st = WalkInstructions.build(r);
        // הקטע הזעיר נבלע בהרצל (106 מ'), ואחריו פנייה ימינה לבן גוריון
        assertEquals(3, st.size());
        assertEquals(WalkInstructions.DEPART, st.get(0).type);
        assertEquals(106, Math.round(st.get(0).lenM));
        assertEquals(WalkInstructions.TURN, st.get(1).type);
        assertEquals(WalkInstructions.T_RIGHT, st.get(1).turn);
        assertEquals("בן גוריון", st.get(1).name);
    }

    @Test
    public void turnKinds_and_rounding_and_names() {
        assertEquals(WalkInstructions.T_NONE, WalkInstructions.turnKind(10));
        assertEquals(WalkInstructions.T_NONE, WalkInstructions.turnKind(-24.9));
        assertEquals(WalkInstructions.T_SLIGHT_RIGHT, WalkInstructions.turnKind(40));
        assertEquals(WalkInstructions.T_RIGHT, WalkInstructions.turnKind(90));
        assertEquals(WalkInstructions.T_LEFT, WalkInstructions.turnKind(-90));
        assertEquals(WalkInstructions.T_SHARP_LEFT, WalkInstructions.turnKind(-140));
        assertEquals(WalkInstructions.T_UTURN, WalkInstructions.turnKind(175));
        assertEquals(7, WalkInstructions.roundMeters(7.4));
        assertEquals(85, WalkInstructions.roundMeters(84));
        assertEquals(610, WalkInstructions.roundMeters(608));
        assertEquals("רחוב רבי עקיבא", WalkInstructions.displayName("רבי עקיבא"));
        assertEquals("רחוב 600", WalkInstructions.displayName("רחוב 600"));
        assertEquals("גשר הרלינג", WalkInstructions.displayName("גשר הרלינג"));
        assertEquals("שדרות רוטשילד", WalkInstructions.displayName("שדרות רוטשילד"));
    }
}
