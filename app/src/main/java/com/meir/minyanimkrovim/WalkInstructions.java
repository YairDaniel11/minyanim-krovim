package com.meir.minyanimkrovim;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * הופך מסלול ({@link WalkRouter.Route}) להוראות הליכה בעברית: איחוד קטעים עוקבים לפי שם רחוב,
 * זוויות פנייה, מעברי חצייה ומדרגות. לוגיקה טהורה (בלי Context):
 * המבנה ({@link Step}) נבדק ביחידה, והניסוח נעשה דרך {@link Templates} (באפליקציה: strings.xml).
 * מימוש הייחוס בפייתון: tools/walkgraph_common.py (instructions) - שומרים על אותם ספים.
 */
final class WalkInstructions {

    private WalkInstructions() { }

    static final int DEPART = 0, STRAIGHT = 1, TURN = 2, CROSS = 3, STEPS = 4, ARRIVE = 5;
    /** סוגי פנייה (Step.turn). */
    static final int T_NONE = 0, T_SLIGHT_RIGHT = 1, T_RIGHT = 2, T_SHARP_RIGHT = 3,
            T_SLIGHT_LEFT = 4, T_LEFT = 5, T_SHARP_LEFT = 6, T_UTURN = 7;

    /** ספי זווית (מעלות). */
    static final double STRAIGHT_MAX = 25, SLIGHT_MAX = 60, TURN_MAX = 120, SHARP_MAX = 165;
    /** טווח המדידה של כיוון בתחילת/סוף קטע (מטרים) - מונע תלות בזיגזוג קצר. */
    static final double BEARING_SPAN_M = 15;
    /** קטע ללא שם קצר מזה (באמצע המסלול) נבלע בקטע הקודם. */
    static final double TINY_UNNAMED_M = 15;

    /** הוראה אחת. */
    static final class Step {
        int type;
        int turn = T_NONE;      // רלוונטי ל-TURN, ול-CROSS/STEPS כשיש פנייה לפניהם
        String name = "";
        int cls;                // מחלקת הדרך (0 = שביל/מדרכה)
        int meters;             // אורך מעוגן להצגה
        double lenM;
        double lat, lon;        // תחילת הפעולה
    }

    /** מקור תבניות הניסוח (באפליקציה: strings.xml; בבדיקות: מפה). */
    interface Templates {
        /** תבנית לפי מפתח; ראו {@link #KEYS}. פרמטרים: %1$s = "where" / שם, %2$d = מטרים. */
        String get(String key);
    }

    /** מפתחות התבניות (זהים לשמות ב-strings.xml עם קידומת walk_). */
    static final String K_DEPART = "walk_depart", K_STRAIGHT = "walk_straight", K_CROSS = "walk_cross",
            K_STEPS = "walk_steps", K_ARRIVE = "walk_arrive", K_ON_STREET = "walk_on_street",
            K_ON_PATH = "walk_on_path", K_ON_SIDEWALK = "walk_on_sidewalk", K_CROSS_NAMED = "walk_cross_named",
            K_AND = "walk_and", K_TURN_PREFIX = "walk_turn_";
    static final String[] TURN_KEYS = {"", "slight_right", "right", "sharp_right", "slight_left", "left",
            "sharp_left", "uturn"};

    // ------------------------------------------------------------------ בניית הצעדים

    static int turnKind(double delta) {
        double a = Math.abs(delta);
        if (a < STRAIGHT_MAX) return T_NONE;
        boolean right = delta > 0;
        if (a < SLIGHT_MAX) return right ? T_SLIGHT_RIGHT : T_SLIGHT_LEFT;
        if (a < TURN_MAX) return right ? T_RIGHT : T_LEFT;
        if (a < SHARP_MAX) return right ? T_SHARP_RIGHT : T_SHARP_LEFT;
        return T_UTURN;
    }

    static int roundMeters(double m) {
        if (m < 20) return (int) Math.round(m);
        if (m < 100) return (int) (Math.round(m / 5.0) * 5);
        return (int) (Math.round(m / 10.0) * 10);
    }

    private static final class Group {
        String name;
        int kind;      // 0 הליכה, 1 מדרגות, 2 חצייה
        int cls;
        double lenM;
        List<double[]> pts = new ArrayList<double[]>();
    }

    private static int kindOf(WalkRouter.Seg s) {
        return s.steps() ? 1 : (s.crossing() ? 2 : 0);
    }

    static List<Step> build(WalkRouter.Route route) {
        List<Group> groups = new ArrayList<Group>();
        for (WalkRouter.Seg s : route.segs) {
            int kind = kindOf(s);
            Group last = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            boolean merge = last != null && last.kind == kind && last.name.equals(s.name);
            // קטע קצר ללא שם באמצע הדרך נבלע בקודם (חיבורי מדרכה קטנים), אלא אם זה מעבר/מדרגות
            if (!merge && last != null && kind == 0 && s.name.length() == 0 && s.lenM < TINY_UNNAMED_M
                    && last.kind == 0) {
                merge = true;
            }
            Group g;
            if (merge) {
                g = last;
            } else {
                g = new Group();
                g.name = s.name;
                g.kind = kind;
                g.cls = s.cls;
                groups.add(g);
            }
            g.lenM += s.lenM;
            for (int i = (g.pts.isEmpty() ? 0 : 1); i < s.lat.length; i++) {
                g.pts.add(new double[]{s.lat[i], s.lon[i]});
            }
        }
        List<Step> out = new ArrayList<Step>();
        double prevBearing = Double.NaN;
        for (int i = 0; i < groups.size(); i++) {
            Group g = groups.get(i);
            Step st = new Step();
            st.name = g.name;
            st.cls = g.cls;
            st.lenM = g.lenM;
            st.meters = roundMeters(g.lenM);
            st.lat = g.pts.get(0)[0];
            st.lon = g.pts.get(0)[1];
            int turn = T_NONE;
            if (!Double.isNaN(prevBearing)) {
                double b0 = edgeBearing(g.pts, false);
                turn = turnKind(((b0 - prevBearing + 540) % 360) - 180);
            }
            if (g.kind == 1) {
                st.type = STEPS;
                st.turn = turn;
            } else if (g.kind == 2) {
                st.type = CROSS;
                st.turn = turn;
            } else if (i == 0) {
                st.type = DEPART;
            } else if (turn == T_NONE) {
                st.type = STRAIGHT;
            } else {
                st.type = TURN;
                st.turn = turn;
            }
            // "המשך ישר" ללא פנייה שממשיך באותו רחוב (או במדרכה לאורכו) מצטרף לצעד הקודם - בלי כפל
            Step prev = out.isEmpty() ? null : out.get(out.size() - 1);
            if (st.type == STRAIGHT && prev != null
                    && (prev.type == DEPART || prev.type == TURN || prev.type == STRAIGHT)
                    && (st.name.length() == 0 || st.name.equals(prev.name))) {
                prev.lenM += st.lenM;
                prev.meters = roundMeters(prev.lenM);
            } else {
                out.add(st);
            }
            prevBearing = edgeBearing(g.pts, true);
        }
        Step arrive = new Step();
        arrive.type = ARRIVE;
        if (!groups.isEmpty()) {
            List<double[]> p = groups.get(groups.size() - 1).pts;
            arrive.lat = p.get(p.size() - 1)[0];
            arrive.lon = p.get(p.size() - 1)[1];
        }
        out.add(arrive);
        return out;
    }

    /** כיוון (0..360) בתחילת הקבוצה או בסופה, נמדד על פני ~BEARING_SPAN_M מטר מהקצה. */
    static double edgeBearing(List<double[]> pts, boolean atEnd) {
        int n = pts.size();
        if (n < 2) return 0;
        double acc = 0;
        if (atEnd) {
            double[] q = pts.get(n - 1);
            for (int k = n - 2; k >= 0; k--) {
                double[] p = pts.get(k), nx = pts.get(k + 1);
                acc += WalkGraph.distM(p[0], p[1], nx[0], nx[1]);
                if (acc >= BEARING_SPAN_M || k == 0) return GeoMath.bearing(p[0], p[1], q[0], q[1]);
            }
        } else {
            double[] q = pts.get(0);
            for (int k = 1; k < n; k++) {
                double[] p = pts.get(k - 1), nx = pts.get(k);
                acc += WalkGraph.distM(p[0], p[1], nx[0], nx[1]);
                if (acc >= BEARING_SPAN_M || k == n - 1) return GeoMath.bearing(q[0], q[1], nx[0], nx[1]);
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------ ניסוח

    /** מילים שאם השם מתחיל בהן - לא מוסיפים "רחוב" לפניו (גשר הרלינג, שדרות ..., רחוב 600). */
    private static final String[] PLACE_WORDS = {"רחוב", "שדרות", "שדרת", "שד'", "דרך", "גשר", "כביש", "סמטת",
            "סמטה", "מעבר", "כיכר", "מדרחוב", "שביל", "מנהרת", "מנהרה", "צומת"};

    /** שם להצגה: "רחוב X" אלא אם השם כבר מתחיל במילת סוג. */
    static String displayName(String name) {
        for (String w : PLACE_WORDS) {
            if (name.equals(w) || name.startsWith(w + " ")) return name;
        }
        return "רחוב " + name;
    }

    /** "ברחוב X" / "בשביל" / "במדרכה". */
    static String where(Step s, Templates t) {
        if (s.name.length() > 0) return String.format(Locale.US, t.get(K_ON_STREET), displayName(s.name));
        return t.get(s.cls == 0 ? K_ON_PATH : K_ON_SIDEWALK);
    }

    static String turnText(int turn, Templates t) {
        return t.get(K_TURN_PREFIX + TURN_KEYS[turn]);
    }

    /** ניסוח צעד אחד לפי התבניות. */
    static String format(Step s, Templates t) {
        switch (s.type) {
            case DEPART:
                return String.format(Locale.US, t.get(K_DEPART), where(s, t), s.meters);
            case STRAIGHT:
                return String.format(Locale.US, t.get(K_STRAIGHT), where(s, t), s.meters);
            case TURN:
                return String.format(Locale.US, t.get(K_TURN_PREFIX + "line"), turnText(s.turn, t), where(s, t),
                        s.meters);
            case CROSS: {
                String base = s.name.length() > 0
                        ? String.format(Locale.US, t.get(K_CROSS_NAMED), displayName(s.name), s.meters)
                        : String.format(Locale.US, t.get(K_CROSS), s.meters);
                return s.turn == T_NONE ? base
                        : String.format(Locale.US, t.get(K_AND), turnText(s.turn, t), base);
            }
            case STEPS: {
                String base = String.format(Locale.US, t.get(K_STEPS), where(s, t), s.meters);
                return s.turn == T_NONE ? base
                        : String.format(Locale.US, t.get(K_AND), turnText(s.turn, t), base);
            }
            default:
                return t.get(K_ARRIVE);
        }
    }

    static List<String> formatAll(List<Step> steps, Templates t) {
        List<String> out = new ArrayList<String>();
        for (Step s : steps) out.add(format(s, t));
        return out;
    }
}
