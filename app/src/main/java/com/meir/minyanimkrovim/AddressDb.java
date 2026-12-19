package com.meir.minyanimkrovim;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * קורא מאגר הכתובות האופליין (רחובות + מספרי בית של כל הארץ, מתוך OpenStreetMap - ODbL).
 * הפורמט והאלגוריתם הם מימוש 1:1 של tools/addrdb_common.py (המפרט בראש הקובץ הזה שם):
 * index.tsv.gz = יישובים וגבולותיהם, וקובץ .bin.gz לכל יישוב גדול / משבצת של יישובים קטנים.
 * לוגיקה טהורה (בלי Context): המקור נקרא דרך {@link Source}, ולכן ניתן לבדוק ב-JUnit רגיל.
 * נרמול השמות (כולל כתיב חסר/מלא, קיצורים כמו חזו"א ותארים כמו הרב) זהה לכלי בפייתון - אסור לשנות
 * אותו בלי לשנות את הכלי ולבנות את המאגר מחדש.
 * בטוח לשימוש מכמה חוטים (synchronized); מחזיק cache קטן (LRU) של יישובים שנפענחו.
 */
final class AddressDb {

    /** מקור הקבצים (assets באפליקציה, classpath בבדיקות). */
    interface Source {
        InputStream open(String name) throws IOException;
    }

    /** תוצאה אחת: נקודה + איך חושבה + דיוק משוער. */
    static final class Hit {
        double lat, lon;
        /** point / point-nosuffix / interp-points / nearest-point / interp-line / center */
        String how;
        String street;      // שם הרחוב כפי שבמאגר
        String city;        // שם היישוב
        String label;       // "רחוב מספר, יישוב"
        int meters;         // דיוק משוער במטרים
        String accuracy;    // תיאור דיוק להצגה
        int score;          // איכות התאמת השם (0 = מדויק)
        int settlementStreets;
    }

    static final class Settlement {
        String name;
        String[] aliases;
        String file;
        int nStreets;
    }

    private static final class Street {
        String name;
        String[] aliases;
        int clat, clon;          // מרכז, ביחידות 1e-5 מעלה
        int[][] parts;           // כל קטע: lat0,lon0,lat1,lon1,... (יחידות 1e-5)
        boolean hasRange;
        int nmin, nmax, smin, smax;
        int[] hnNum;
        String[] hnSuf;
        int[] hnLat, hnLon;
        int score;
    }

    private static final double UNIT = 1e-5;
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int MAX_CACHE = 4;
    /** בחיפוש בלי עיר מתעלמים מהתאמות חלשות (שם השאילתה ארוך מהרחוב) - הן מייצרות רעש. */
    private static final int SCAN_MAX_SCORE = 4;
    private static final int MAX_RESULTS = 8;
    private static final int MAX_SCAN_RESULTS = 40;
    /** מקסימום תוצאות בחיפוש כללי כשיש רק התאמות מקורבות (טעויות כתיב). */
    private static final int MAX_FUZZY_RESULTS = 12;

    private final Source src;
    private List<Settlement> index;
    private final Map<String, Street[]> cache = new LinkedHashMap<String, Street[]>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Street[]> eldest) {
            return size() > MAX_CACHE;
        }
    };

    AddressDb(Source src) {
        this.src = src;
    }

    // ------------------------------------------------------------------ נרמול (כמו addrdb_common.py)

    private static final Set<String> GENERIC = new HashSet<String>(Arrays.asList(
            "רחוב", "רח", "שדרות", "שד", "שדרת"));
    private static final Set<String> TITLES = new HashSet<String>(Arrays.asList(
            "הרב", "רבי", "ר", "מרן", "האדמור", "הגאון", "הגר", "הגרא", "רב", "אדמור"));

    /** ניקוד, גרשיים/מרכאות נמחקים, מקף->רווח, רווחים מרוכזים, אותיות קטנות. */
    static String norm(String s) {
        s = Normalizer.normalize(s, Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(s.length());
        boolean pendingSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x591 && c <= 0x5C7 && c != 0x5BE) continue;         // ניקוד וטעמים (מקף עברי U+05BE הוא מפריד, לא ניקוד)
            if (c == '"' || c == '\'' || c == '`' || c == 0xB4 || c == 0x5F3 || c == 0x5F4
                    || c == 0x2019 || c == 0x2018 || c == 0x201C || c == 0x201D) continue;
            boolean sep = c == '-' || c == 0x2013 || c == 0x2014 || c == 0x5BE || c == '_' || c == '/'
                    || c == '.' || c == ',' || c == '(' || c == ')' || Character.isWhitespace(c);
            if (sep) {
                pendingSpace = sb.length() > 0;
                continue;
            }
            if (pendingSpace) { sb.append(' '); pendingSpace = false; }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** שלד כתיב חסר/מלא: מוחק ו/י (אם נשאר משהו). */
    static String skel(String tok) {
        String k = tok.replace("ו", "").replace("י", "");
        return k.length() == 0 ? tok : k;
    }

    private static List<String> tokens(String normalized) {
        List<String> out = new ArrayList<String>();
        if (normalized.length() == 0) return out;
        int st = 0;
        for (int i = 0; i <= normalized.length(); i++) {
            if (i == normalized.length() || normalized.charAt(i) == ' ') {
                if (i > st) out.add(normalized.substring(st, i));
                st = i + 1;
            }
        }
        return out;
    }

    /** אסימוני ליבה לשם רחוב: בלי 'רחוב', בלי תארים, עם פירוק קיצורים, בכתיב שלד. */
    static List<String> coreTokens(String s) {
        List<String> out = new ArrayList<String>();
        for (String t : tokens(norm(s))) {
            if (GENERIC.contains(t) || TITLES.contains(t)) continue;
            if (t.equals("חזוא") || t.equals("חזונאיש")) {
                out.add("חזון");
                out.add("איש");
            } else {
                out.add(t);
            }
        }
        List<String> sk = new ArrayList<String>(out.size());
        for (String t : out) sk.add(skel(t));
        return sk;
    }

    /** תוספת לדירוג של התאמה מקורבת (טעות כתיב): תמיד חלשה מכל התאמה מדויקת. */
    static final int FUZZY_PENALTY = 20;
    private static final int FUZZY_MIN_LEN = 4;   // אורך כולל מינימלי של השאילתה המקופלת
    private static final int FUZZY_EDIT_MIN = 5;  // אסימון קצר מזה - קיפול אותיות בלבד, בלי מרחק עריכה

    /**
     * קיפול אסימון (זהה ל-fold_tok בפייתון): ש/ס, ת/ט, ק/כ, ח/כ, א/ע, אותיות סופיות,
     * ה בסוף מילה כמו א, אות כפולה = אחת. (ו/י כבר נמחקו בכתיב השלד.)
     */
    static String foldTok(String t) {
        if (t.length() > 1 && t.charAt(t.length() - 1) == 'ה') t = t.substring(0, t.length() - 1) + "א";
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            switch (c) {
                case 'ש': c = 'ס'; break;
                case 'ת': c = 'ט'; break;
                case 'ק': case 'ח': case 'ך': c = 'כ'; break;
                case 'ע': c = 'א'; break;
                case 'ם': c = 'מ'; break;
                case 'ן': c = 'נ'; break;
                case 'ף': c = 'פ'; break;
                case 'ץ': c = 'צ'; break;
                default: break;
            }
            if (sb.length() == 0 || sb.charAt(sb.length() - 1) != c) sb.append(c);
        }
        return sb.toString();
    }

    private static List<String> foldList(List<String> core) {
        List<String> out = new ArrayList<String>(core.size());
        for (String t : core) out.add(foldTok(t));
        return out;
    }

    /** אסימוני ליבה מקופלים להתאמה מקורבת; null אם השאילתה קצרה מדי (מונע הצפה). */
    static List<String> foldCore(List<String> core) {
        List<String> f = foldList(core);
        int len = 0;
        for (String t : f) len += t.length();
        return len < FUZZY_MIN_LEN ? null : f;
    }

    private static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int v = Math.min(prev[j] + 1, cur[j - 1] + 1);
                v = Math.min(v, prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                cur[j] = v;
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    /** מרחק בין אסימונים מקופלים: 0 זהים; 1-2 מרחק עריכה (רק אם שניהם ארוכים); -1 לא דומים. */
    private static int tokDist(String a, String b) {
        if (a.equals(b)) return 0;
        if (Math.min(a.length(), b.length()) < FUZZY_EDIT_MIN) return -1;
        int lim = Math.max(a.length(), b.length()) < 9 ? 1 : 2;
        if (Math.abs(a.length() - b.length()) > lim) return -1;
        int d = lev(a, b);
        return d <= lim ? d : -1;
    }

    /** סכום מרחקים כשכל אסימון של a מותאם לדומה ביותר ב-b; -1 אם יש אסימון בלי התאמה. */
    private static int subDist(List<String> a, List<String> b) {
        int tot = 0;
        for (String x : a) {
            int best = -1;
            for (String y : b) {
                int d = tokDist(x, y);
                if (d >= 0 && (best < 0 || d < best)) best = d;
            }
            if (best < 0) return -1;
            tot += best;
        }
        return tot;
    }

    private static int fuzzyCore(List<String> q, List<String> c) {
        if (q.size() == c.size()) {
            int tot = 0;
            boolean ok = true;
            for (int i = 0; i < q.size() && ok; i++) {
                int d = tokDist(q.get(i), c.get(i));
                if (d < 0) ok = false; else tot += d;
            }
            if (ok) return tot;
        }
        int d = subDist(q, c);
        if (d >= 0) return 1 + c.size() - q.size() + d;
        d = subDist(c, q);
        if (d >= 0) return 5 + q.size() - c.size() + d;
        return -1;
    }

    private static int scoreCore(List<String> q, Set<String> qset, List<String> c) {
        if (c.equals(q)) return 0;
        Set<String> cset = new HashSet<String>(c);
        if (cset.containsAll(qset)) return 1 + c.size() - q.size();
        if (qset.containsAll(cset)) return 5 + q.size() - c.size();
        return -1;
    }

    /** האם דירוג (מדויק או מקורב) עובר את הסף לסריקה כללית; בדרג מקורב ניתן מרווח קטן למרחק עריכה. */
    private static boolean keepScan(int score, int maxScore) {
        if (score < 0) return false;
        return score < FUZZY_PENALTY ? score <= maxScore : score - FUZZY_PENALTY <= maxScore + 2;
    }

    /** דירוג התאמת שם שאילתה (ליבה) לשמות רחוב: 0 מדויק, 1+ הרחוב מכיל את השאילתה, 5+ להפך; -1 אין. */
    static int matchScore(List<String> qcore, String name, String[] aliases) {
        return matchScore(qcore, null, name, aliases);
    }

    /** כמו matchScore; אם qfold != null ואין התאמה מדויקת לשם - התאמה מקורבת בדירוג FUZZY_PENALTY+. */
    static int matchScore(List<String> qcore, List<String> qfold, String name, String[] aliases) {
        int best = -1;
        int n = aliases == null ? 0 : aliases.length;
        Set<String> qset = new HashSet<String>(qcore);
        for (int i = -1; i < n; i++) {
            String nm = i < 0 ? name : aliases[i];
            List<String> c = coreTokens(nm);
            if (c.isEmpty()) continue;
            int sc = scoreCore(qcore, qset, c);
            if (sc < 0 && qfold != null) {
                int fs = fuzzyCore(qfold, foldList(c));
                if (fs >= 0) sc = FUZZY_PENALTY + fs;
            }
            if (sc < 0) continue;
            if (best < 0 || sc < best) best = sc;
        }
        return best;
    }

    /** שאילתה מנותחת: רחוב, מספר (-1 אם אין), סיומת אות, ושאר הטקסט אחרי המספר (עיר). */
    static final class Parsed {
        String street = "";
        int num = -1;
        String suf = "";
        String city = "";
    }

    static Parsed parseQuery(String q) {
        List<String> toks = tokens(norm(q));
        Parsed p = new Parsed();
        for (int i = 1; i < toks.size(); i++) {
            String t = toks.get(i);
            int d = 0;
            while (d < t.length() && t.charAt(d) >= '0' && t.charAt(d) <= '9') d++;
            if (d == 0 || d > 6) continue;
            String rest = t.substring(d);
            if (rest.length() > 1 || (rest.length() == 1 && !(rest.charAt(0) >= 'א' && rest.charAt(0) <= 'ת'))) continue;
            p.street = join(toks, 0, i);
            p.num = Integer.parseInt(t.substring(0, d));
            p.suf = rest;
            p.city = join(toks, i + 1, toks.size());
            return p;
        }
        p.street = join(toks, 0, toks.size());
        return p;
    }

    private static String join(List<String> toks, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (i > from) sb.append(' ');
            sb.append(toks.get(i));
        }
        return sb.toString();
    }

    private static List<String> skelTokens(String s) {
        List<String> out = new ArrayList<String>();
        for (String t : tokens(norm(s))) out.add(skel(t));
        return out;
    }

    /** התאמת טקסט עיר לשם/כינוי יישוב: 0 מדויק, 1+ הטקסט הוא תחילית של השם; -1 אין. */
    static int cityMatches(String ctext, String cityName, String[] aliases) {
        List<String> q = skelTokens(ctext);
        if (q.isEmpty()) return -1;
        int best = -1;
        int n = aliases == null ? 0 : aliases.length;
        for (int i = -1; i < n; i++) {
            List<String> c = skelTokens(i < 0 ? cityName : aliases[i]);
            int sc;
            if (c.equals(q)) sc = 0;
            else if (c.size() > q.size() && c.subList(0, q.size()).equals(q)) sc = 1 + c.size() - q.size();
            else continue;
            if (best < 0 || sc < best) best = sc;
        }
        return best;
    }

    // ------------------------------------------------------------------ גיאומטריה

    static double hav(double lat1, double lon1, double lat2, double lon2) {
        double p = Math.PI / 180;
        double s1 = Math.sin((lat2 - lat1) * p / 2);
        double s2 = Math.sin((lon2 - lon1) * p / 2);
        double a = s1 * s1 + Math.cos(lat1 * p) * Math.cos(lat2 * p) * s2 * s2;
        return 12742000 * Math.asin(Math.sqrt(a));
    }

    private static double totalLength(int[][] parts) {
        double tot = 0;
        for (int[] p : parts) {
            for (int i = 2; i + 1 < p.length; i += 2) {
                tot += hav(p[i - 2] * UNIT, p[i - 1] * UNIT, p[i] * UNIT, p[i + 1] * UNIT);
            }
        }
        return tot;
    }

    /** נקודה במרחק s מטרים לאורך שרשור הקטעים; null אם אין נקודות. */
    private static double[] pointAt(int[][] parts, double s) {
        double acc = 0.0;
        double[] last = null;
        for (int[] p : parts) {
            for (int i = 2; i + 1 < p.length; i += 2) {
                double la0 = p[i - 2] * UNIT, lo0 = p[i - 1] * UNIT, la1 = p[i] * UNIT, lo1 = p[i + 1] * UNIT;
                double d = hav(la0, lo0, la1, lo1);
                if (acc + d >= s && d > 0) {
                    double f = (s - acc) / d;
                    return new double[]{la0 + f * (la1 - la0), lo0 + f * (lo1 - lo0)};
                }
                acc += d;
                last = new double[]{la1, lo1};
            }
        }
        return last;
    }

    /** אלגוריתם הגיאוקוד (L23): נקודה מדויקת; הסקה בין שכנות; הסקה מהקו; מרכז הרחוב. */
    private static Hit locate(Street st, int num, String suf, String city, int nStreets) {
        Hit h = new Hit();
        h.street = st.name;
        h.city = city;
        h.score = st.score;
        h.settlementStreets = nStreets;
        boolean done = false;
        if (num >= 0) {
            int n = st.hnNum == null ? 0 : st.hnNum.length;
            if (n > 0) {
                for (int i = 0; i < n && !done; i++) {
                    if (st.hnNum[i] == num && st.hnSuf[i].equals(suf)) {
                        set(h, st.hnLat[i] * UNIT, st.hnLon[i] * UNIT, "point");
                        done = true;
                    }
                }
                for (int i = 0; i < n && !done; i++) {
                    if (st.hnNum[i] == num) {
                        set(h, st.hnLat[i] * UNIT, st.hnLon[i] * UNIT, "point-nosuffix");
                        done = true;
                    }
                }
                if (!done) {
                    boolean anyPar = false;
                    for (int i = 0; i < n; i++) if (st.hnNum[i] % 2 == num % 2) { anyPar = true; break; }
                    int a = -1, b = -1;
                    for (int i = 0; i < n; i++) {
                        if (anyPar && st.hnNum[i] % 2 != num % 2) continue;
                        int v = st.hnNum[i];
                        if (v < num && (a < 0 || v > st.hnNum[a])) a = i;
                        if (v > num && (b < 0 || v < st.hnNum[b])) b = i;
                    }
                    if (a >= 0 && b >= 0) {
                        double f = (num - st.hnNum[a]) / (double) (st.hnNum[b] - st.hnNum[a]);
                        double la0 = st.hnLat[a] * UNIT, lo0 = st.hnLon[a] * UNIT;
                        double la1 = st.hnLat[b] * UNIT, lo1 = st.hnLon[b] * UNIT;
                        set(h, la0 + f * (la1 - la0), lo0 + f * (lo1 - lo0), "interp-points");
                        done = true;
                    } else {
                        int c = a >= 0 ? a : b;
                        if (c >= 0 && !(st.hasRange && st.parts != null)) {
                            set(h, st.hnLat[c] * UNIT, st.hnLon[c] * UNIT, "nearest-point");
                            done = true;
                        }
                    }
                }
            }
            if (!done && st.hasRange && st.parts != null) {
                double s;
                if (st.nmax > st.nmin) s = st.smin + (num - st.nmin) * (double) (st.smax - st.smin) / (st.nmax - st.nmin);
                else s = st.smin;
                double tot = totalLength(st.parts);
                s = Math.max(0.0, Math.min(tot, s));
                double[] pt = pointAt(st.parts, s);
                if (pt != null) {
                    set(h, pt[0], pt[1], "interp-line");
                    done = true;
                }
            }
        }
        if (!done) set(h, st.clat * UNIT, st.clon * UNIT, "center");
        StringBuilder lb = new StringBuilder(st.name);
        if (num >= 0) lb.append(' ').append(num).append(suf);
        if (city != null && city.length() > 0) lb.append(", ").append(city);
        h.label = lb.toString();
        fillAccuracy(h, st);
        if (st.score >= FUZZY_PENALTY) h.accuracy = h.accuracy + " - לפי שם דומה, בדקו שזה הרחוב";
        return h;
    }

    private static void set(Hit h, double lat, double lon, String how) {
        h.lat = lat;
        h.lon = lon;
        h.how = how;
    }

    private static void fillAccuracy(Hit h, Street st) {
        String how = h.how;
        if ("point".equals(how)) { h.meters = 15; h.accuracy = "מספר הבית במפה, כ-15 מ'"; }
        else if ("point-nosuffix".equals(how)) { h.meters = 25; h.accuracy = "מספר הבית במפה, כ-25 מ'"; }
        else if ("interp-points".equals(how)) { h.meters = 50; h.accuracy = "הערכה בין בתים שכנים, כ-50 מ'"; }
        else if ("nearest-point".equals(how)) { h.meters = 100; h.accuracy = "הערכה לפי בית סמוך, כ-100 מ'"; }
        else if ("interp-line".equals(how)) { h.meters = 100; h.accuracy = "הערכה לאורך הרחוב, כ-100 מ'"; }
        else {
            // מרכז הרחוב: הטעות עד חצי מאורך הרחוב
            double len = st.parts == null ? 0 : totalLength(st.parts);
            h.meters = (int) Math.max(80, Math.min(1500, len / 2));
            h.accuracy = "מרכז הרחוב";
        }
    }

    // ------------------------------------------------------------------ פענוח בינארי

    private static final class Rd {
        final byte[] d;
        int p;
        Rd(byte[] d, int p) { this.d = d; this.p = p; }

        int varint() {
            int r = 0, sh = 0;
            while (true) {
                int b = d[p++] & 0xFF;
                r |= (b & 0x7F) << sh;
                if ((b & 0x80) == 0) return r;
                sh += 7;
            }
        }

        int zz() {
            int n = varint();
            return (n & 1) == 0 ? (n >>> 1) : -((n + 1) >>> 1);
        }

        String str() {
            int n = varint();
            String s = new String(d, p, n, UTF8);
            p += n;
            return s;
        }
    }

    /** קובץ מפוענח לרמת בלוקים: שם יישוב -> [התחלה, סוף) בתוך המערך. */
    private static final class FileData {
        byte[] d;
        int flags;
        Map<String, int[]> blocks = new LinkedHashMap<String, int[]>();
    }

    /**
     * פותח קובץ מהמאגר, דחוס או לא. באריזת ה-APK כלי הבנייה פותח את הדחיסה של קבצי .gz ב-assets ומוחק את הסיומת,
     * ולכן באפליקציה הקבצים מגיעים לא דחוסים (ובבדיקות ובכלים - דחוסים). מזהים לפי שני הבתים הראשונים.
     */
    private InputStream openData(String name) throws IOException {
        BufferedInputStream b = new BufferedInputStream(src.open(name), 8192);
        b.mark(2);
        int b0 = b.read(), b1 = b.read();
        b.reset();
        if (b0 == 0x1f && b1 == 0x8b) return new GZIPInputStream(b, 8192);
        return b;
    }

    private FileData readFile(String name) throws IOException {
        InputStream in = openData(name);
        byte[] raw;
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(64 * 1024);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            raw = bo.toByteArray();
        } finally {
            try { in.close(); } catch (IOException ignored) { }
        }
        if (raw.length < 5 || raw[0] != 'A' || raw[1] != 'D') throw new IOException("קובץ כתובות לא תקין: " + name);
        FileData fd = new FileData();
        fd.d = raw;
        fd.flags = raw[3] & 0xFF;
        Rd r = new Rd(raw, 4);
        int nb = r.varint();
        for (int i = 0; i < nb; i++) {
            String cn = r.str();
            int len = r.varint();
            fd.blocks.put(cn, new int[]{r.p, r.p + len});
            r.p += len;
        }
        return fd;
    }

    /**
     * מפענח בלוק יישוב. אם qcore != null - נשמרים רק רחובות שדירוגם 0..maxScore (השאר מדולגים בלי הקצאות).
     */
    private static List<Street> parseBlock(FileData fd, int[] range, List<String> qcore, List<String> qfold, int maxScore) {
        int flags = fd.flags;
        Rd r = new Rd(fd.d, range[0]);
        int n = r.varint();
        int clat = r.zz();
        int clon = r.zz();
        List<Street> out = new ArrayList<Street>(qcore == null ? n : 4);
        for (int i = 0; i < n; i++) {
            String name = r.str();
            int na = r.varint();
            String[] al = new String[na];
            for (int k = 0; k < na; k++) al[k] = r.str();
            clat += r.zz();
            clon += r.zz();
            int score = 0;
            boolean keep = true;
            if (qcore != null) {
                score = matchScore(qcore, qfold, name, al);
                keep = keepScan(score, maxScore);
            }
            Street st = keep ? new Street() : null;
            if (keep) {
                st.name = name;
                st.aliases = al;
                st.clat = clat;
                st.clon = clon;
                st.score = score;
            }
            if ((flags & 2) != 0) {
                int np = r.varint();
                int[][] parts = keep ? new int[np][] : null;
                for (int a = 0; a < np; a++) {
                    int npts = r.varint();
                    int[] pts = keep ? new int[npts * 2] : null;
                    int la = clat, lo = clon;
                    for (int b = 0; b < npts; b++) {
                        la += r.zz();
                        lo += r.zz();
                        if (keep) { pts[2 * b] = la; pts[2 * b + 1] = lo; }
                    }
                    if (keep) parts[a] = pts;
                }
                int nmin = r.varint();
                int nmax = r.varint();
                if (keep) {
                    st.parts = parts;
                    st.nmin = nmin;
                    st.nmax = nmax;
                }
                if (nmin != 0 || nmax != 0) {
                    int smin = r.varint();
                    int smax = r.varint();
                    if (keep) { st.hasRange = true; st.smin = smin; st.smax = smax; }
                }
            }
            if ((flags & 4) != 0) {
                int nh = r.varint();
                int[] num = keep ? new int[nh] : null;
                String[] suf = keep ? new String[nh] : null;
                int[] hl = keep ? new int[nh] : null;
                int[] ho = keep ? new int[nh] : null;
                int la = clat, lo = clon;
                for (int a = 0; a < nh; a++) {
                    int v = r.varint();
                    String sf = (v & 1) != 0 ? r.str() : "";
                    la += r.zz();
                    lo += r.zz();
                    if (keep) { num[a] = v >>> 1; suf[a] = sf; hl[a] = la; ho[a] = lo; }
                }
                if (keep) { st.hnNum = num; st.hnSuf = suf; st.hnLat = hl; st.hnLon = ho; }
            }
            if (keep) out.add(st);
        }
        return out;
    }

    // ------------------------------------------------------------------ אינדקס יישובים

    private synchronized List<Settlement> index() throws IOException {
        if (index != null) return index;
        InputStream in = openData("index.tsv.gz");
        String text;
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(64 * 1024);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            text = new String(bo.toByteArray(), UTF8);
        } finally {
            try { in.close(); } catch (IOException ignored) { }
        }
        List<Settlement> list = new ArrayList<Settlement>();
        int pos = 0;
        while (pos < text.length()) {
            int nl = text.indexOf('\n', pos);
            if (nl < 0) nl = text.length();
            String line = text.substring(pos, nl);
            pos = nl + 1;
            if (line.length() == 0) continue;
            String[] f = line.split("\t", -1);
            if (f.length < 8) continue;
            Settlement s = new Settlement();
            s.name = f[0];
            List<String> al = new ArrayList<String>();
            for (String a : f[1].split(";")) if (a.length() > 0) al.add(a);
            s.aliases = al.toArray(new String[al.size()]);
            try { s.nStreets = Integer.parseInt(f[6].trim()); } catch (NumberFormatException e) { s.nStreets = 0; }
            s.file = f[7].trim();
            list.add(s);
        }
        index = list;
        return list;
    }

    /** היישוב המתאים ביותר לטקסט (התאמה מדויקת/תחילית; שוויון - הגדול יותר); null אם אין. */
    synchronized Settlement findSettlement(String ctext) throws IOException {
        Settlement best = null;
        int bestSc = 0;
        for (Settlement s : index()) {
            int sc = cityMatches(ctext, s.name, s.aliases);
            if (sc < 0) continue;
            if (best == null || sc < bestSc || (sc == bestSc && s.nStreets > best.nStreets)) {
                best = s;
                bestSc = sc;
            }
        }
        return best;
    }

    /**
     * מרכז יישוב (ממוצע מרכזי הרחובות), רק כשהטקסט הוא בדיוק שם יישוב ("בני ברק", "ביתר עילית"). אחרת null.
     * משמש את הממשק לאפליקציות אחרות ("מה המניין הקרוב בבני ברק").
     */
    synchronized Hit settlementCenter(String ctext) throws IOException {
        Settlement best = null;
        for (Settlement s : index()) {
            if (cityMatches(ctext, s.name, s.aliases) != 0) continue;
            if (best == null || s.nStreets > best.nStreets) best = s;
        }
        if (best == null) return null;
        Street[] sts = streetsOf(best);
        if (sts.length == 0) return null;
        double lat = 0, lon = 0;
        for (Street st : sts) {
            lat += st.clat * UNIT;
            lon += st.clon * UNIT;
        }
        Hit h = new Hit();
        h.lat = lat / sts.length;
        h.lon = lon / sts.length;
        h.how = "settlement";
        h.city = best.name;
        h.label = best.name;
        h.meters = 1500;
        h.accuracy = "מרכז היישוב";
        return h;
    }

    private Street[] streetsOf(Settlement s) throws IOException {
        String key = s.file + "|" + s.name;
        Street[] cached = cache.get(key);
        if (cached != null) return cached;
        FileData fd = readFile(s.file);
        int[] rng = fd.blocks.get(s.name);
        if (rng == null) return new Street[0];
        List<Street> l = parseBlock(fd, rng, null, null, 0);
        Street[] arr = l.toArray(new Street[l.size()]);
        cache.put(key, arr);
        return arr;
    }

    // ------------------------------------------------------------------ חיפוש

    /**
     * מחפש כתובת חופשית ("חזון איש 47 בני ברק", "רבי עקיבא 20", "חזו"א"). ריק אם לא נמצא.
     * עם עיר: הרחוב הטוב ביותר ביישוב (רחובות עם דירוג שווה - כולם, כדי לא למזג "שמואל הנביא"/"שמואל הנגיד").
     * בלי עיר: רשימה של יישובים שיש בהם רחוב כזה (עד 8), לבחירת המשתמש.
     */
    synchronized List<Hit> search(String query) throws IOException {
        Parsed p = parseQuery(query);
        String stText = p.street;
        int num = p.num;
        String suf = p.suf;
        Settlement c = null;
        if (p.num >= 0 && p.city.length() > 0) c = findSettlement(p.city);
        if (c == null) {
            // אולי העיר היא סיומת השאילתה ("חזון איש בני ברק", "חזון איש 47 בני ברק")
            List<String> toks = tokens(norm(query));
            for (int k = Math.min(4, toks.size() - 1); k >= 1; k--) {
                Settlement c2 = findSettlement(join(toks, toks.size() - k, toks.size()));
                if (c2 != null) {
                    Parsed p2 = parseQuery(join(toks, 0, toks.size() - k));
                    stText = p2.street;
                    num = p2.num;
                    suf = p2.suf;
                    c = c2;
                    break;
                }
            }
        }
        if (c == null && p.num >= 0 && p.city.length() > 0) return new ArrayList<Hit>(); // עיר שלא במאגר
        List<String> qcore = coreTokens(stText);
        if (qcore.isEmpty()) return new ArrayList<Hit>();
        List<String> qfold = foldCore(qcore);
        if (c != null) return searchIn(c, qcore, qfold, num, suf);
        return scanAll(qcore, qfold, num, suf);
    }

    private List<Hit> searchIn(Settlement c, List<String> qcore, List<String> qfold, int num, String suf) throws IOException {
        Street[] sts = streetsOf(c);
        int best = -1;
        List<Street> ties = new ArrayList<Street>();
        for (Street st : sts) {
            int sc = matchScore(qcore, st.name, st.aliases);
            if (sc < 0) continue;
            if (best < 0 || sc < best) { best = sc; ties.clear(); }
            if (sc == best) { st.score = sc; ties.add(st); }
        }
        if (best < 0 && qfold != null) {
            // אין התאמה מדויקת ביישוב: התאמה מקורבת לטעויות כתיב ("אושיסקין" -> "אוסישקין")
            for (Street st : sts) {
                int sc = matchScore(qcore, qfold, st.name, st.aliases);
                if (sc < 0) continue;
                if (best < 0 || sc < best) { best = sc; ties.clear(); }
                if (sc == best) { st.score = sc; ties.add(st); }
            }
        }
        List<Hit> out = new ArrayList<Hit>();
        for (Street st : ties) {
            out.add(locate(st, num, suf, c.name, c.nStreets));
            if (out.size() >= MAX_RESULTS) break;
        }
        return out;
    }

    /** דיוק התוצאה: 0 = מספר הבית נמצא במפה, 1 = הערכה, 2 = מרכז הרחוב בלבד. */
    private static int tier(String how) {
        if ("point".equals(how) || "point-nosuffix".equals(how)) return 0;
        if ("center".equals(how)) return 2;
        return 1;
    }

    /** אוכלוסיית יישובים גדולים (באלפים, בקירוב) לצורך סדר התצוגה; יישוב שלא ברשימה = 0 (אחריהם לפי מספר רחובות). */
    private static final Map<String, Integer> POP = new HashMap<String, Integer>();
    static {
        String[] n = {"ירושלים", "תל־אביב–יפו", "חיפה", "ראשון לציון", "פתח תקווה", "אשדוד", "נתניה", "באר שבע",
                "בני ברק", "חולון", "בית שמש", "אשקלון", "רחובות", "רמת גן", "בת ים", "כפר סבא", "הרצליה", "חדרה",
                "מודיעין־מכבים־רעות", "מודיעין עילית", "לוד", "רמלה", "רעננה", "אלעד", "קרית אתא", "טבריה",
                "רמת השרון", "קריית טבעון"};
        int[] v = {980, 470, 290, 260, 255, 230, 230, 215, 215, 195, 160, 145, 145, 170, 130, 105, 100, 100,
                100, 80, 80, 75, 80, 55, 60, 48, 48, 18};
        for (int i = 0; i < n.length; i++) POP.put(n[i], v[i]);
    }

    private static int population(String city) {
        Integer v = city == null ? null : POP.get(city);
        return v == null ? 0 : v;
    }

    /** בלי עיר: עוברים על כל יישובי המאגר (קובץ אחד בכל פעם, בלי להחזיק בזיכרון) ומסננים רחובות מתאימים. */
    private List<Hit> scanAll(List<String> qcore, List<String> qfold, int num, String suf) throws IOException {
        Map<String, List<Settlement>> byFile = new LinkedHashMap<String, List<Settlement>>();
        for (Settlement s : index()) {
            List<Settlement> l = byFile.get(s.file);
            if (l == null) { l = new ArrayList<Settlement>(); byFile.put(s.file, l); }
            l.add(s);
        }
        List<Hit> all = new ArrayList<Hit>();
        for (Map.Entry<String, List<Settlement>> e : byFile.entrySet()) {
            FileData fd = null;
            for (Settlement s : e.getValue()) {
                List<Street> found;
                Street[] cached = cache.get(e.getKey() + "|" + s.name);
                if (cached != null) {
                    found = new ArrayList<Street>();
                    for (Street st : cached) {
                        int sc = matchScore(qcore, qfold, st.name, st.aliases);
                        if (keepScan(sc, SCAN_MAX_SCORE)) {
                            st.score = sc;
                            found.add(st);
                        }
                    }
                } else {
                    if (fd == null) fd = readFile(e.getKey());
                    int[] rng = fd.blocks.get(s.name);
                    if (rng == null) continue;
                    found = parseBlock(fd, rng, qcore, qfold, SCAN_MAX_SCORE);
                }
                int best = -1;
                for (Street st : found) if (best < 0 || st.score < best) best = st.score;
                for (Street st : found) if (st.score == best) all.add(locate(st, num, suf, s.name, s.nStreets));
            }
        }
        // התאמה מקורבת נשארת רק אם אין אף התאמה מדויקת מלאה (דירוג 0) באף יישוב - כדי לא להציף
        boolean exactFull = false;
        for (Hit h : all) if (h.score == 0) { exactFull = true; break; }
        if (exactFull) {
            for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).score >= FUZZY_PENALTY) all.remove(i);
        }
        Collections.sort(all, new Comparator<Hit>() {
            @Override public int compare(Hit a, Hit b) {
                if (a.score != b.score) return a.score < b.score ? -1 : 1;
                int ta = tier(a.how), tb = tier(b.how);
                if (ta != tb) return ta < tb ? -1 : 1;
                int pa = population(a.city), pb = population(b.city);
                if (pa != pb) return pa > pb ? -1 : 1;
                if (a.settlementStreets != b.settlementStreets) return a.settlementStreets > b.settlementStreets ? -1 : 1;
                return 0;
            }
        });
        // בלי עיר מציגים יותר תוצאות (רחוב נפוץ כמו "יהודה הנשיא" קיים בעשרות יישובים; ערים גדולות לא ייפלו מהרשימה)
        if (!exactFull) {
            // רק התאמות מקורבות: מגבילים את הכמות (ההתאמות הטובות ביותר ראשונות) כדי לא להציף
            int fz = 0;
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).score >= FUZZY_PENALTY && ++fz > MAX_FUZZY_RESULTS) {
                    while (all.size() > i) all.remove(all.size() - 1);
                    break;
                }
            }
        }
        return all.size() > MAX_SCAN_RESULTS ? new ArrayList<Hit>(all.subList(0, MAX_SCAN_RESULTS)) : all;
    }
}
