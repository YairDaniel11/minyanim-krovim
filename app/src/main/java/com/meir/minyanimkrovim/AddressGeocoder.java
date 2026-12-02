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
 * הפיכת כתובת מוקלדת ("חזון איש 47, בני ברק") לנקודה על המפה, בלי שירות חיצוני:
 * משתמשים בכתובות בתי הכנסת שכבר בנתונים הארציים. לכתובת עם מספר בית - אינטרפולציה
 * לינארית בין בתי הכנסת הקרובים באותו רחוב ומאותו צד (זוגי/אי-זוגי); בלי מספר - מרכז הרחוב.
 * הכתובות בנתונים הן טקסט חופשי בצורה "רחוב מספר עיר" (בלי פסיק בין המספר לעיר).
 * חיפוש באינטרנט (Nominatim) קיים רק כפעולה נפרדת שהמשתמש יזם.
 * כל החיפושים רצים בחוט רקע; ה-callback חוזר ב-thread הראשי.
 */
public class AddressGeocoder {

    /** תוצאה אחת: נקודה + תווית להצגה/שמירה + הערכת דיוק. */
    public static class Result {
        public final double lat, lon;
        public final String label;
        public final String accuracy;
        Result(double lat, double lon, String label, String accuracy) {
            this.lat = lat; this.lon = lon; this.label = label; this.accuracy = accuracy;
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
                try {
                    res = offlineSearch(MinyanDataStore.listAllNational(app), query);
                } catch (Exception e) {
                    err = String.valueOf(e.getMessage());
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

    /** כתובת מנותחת (גם של שאילתה וגם של בית כנסת). number=-1 אם אין. */
    private static class Addr {
        String streetRaw = "";      // הרחוב כפי שהוקלד/נשמר (להצגה)
        List<String> street = new ArrayList<>(); // רחוב מנורמל
        int number = -1;
        String cityRaw = "";        // העיר (להצגה)
        String cityNorm = "";       // העיר מנורמלת (להשוואה)
    }

    private static class Point {
        double lat, lon;
        int num;
        Addr addr;
    }

    static List<Result> offlineSearch(List<MinyanDataStore.ShulInfo> shuls, String query) {
        List<Addr> queries = parseQuery(query);
        if (queries.isEmpty()) return new ArrayList<>();

        // נקודות עם כתובת מנותחת
        List<Point> pts = new ArrayList<>();
        for (MinyanDataStore.ShulInfo s : shuls) {
            if (s.address == null || s.address.trim().length() == 0) continue;
            if (Double.isNaN(s.lat) || Double.isNaN(s.lon)) continue;
            Addr a = parseStored(s.address);
            if (a == null) continue;
            Point p = new Point();
            p.lat = s.lat; p.lon = s.lon; p.num = a.number; p.addr = a;
            pts.add(p);
        }

        // לכל פיצול אפשרי של השאילתה (רחוב/עיר) - התאמה מדויקת; אם אין - התאמה חלקית
        for (int level = 0; level < 2; level++) {
            List<Point> matched = new ArrayList<>();
            Addr used = null;
            for (Addr q : queries) {
                for (Point p : pts) {
                    if (streetMatches(p.addr, q, level) && cityMatches(p.addr, q)) {
                        if (!matched.contains(p)) matched.add(p);
                        used = q;
                    }
                }
                if (!matched.isEmpty()) break; // הפיצול הארוך ביותר שמצא - מנצח
            }
            if (matched.isEmpty()) continue;
            return buildResults(matched, used);
        }
        return new ArrayList<>();
    }

    private static List<Result> buildResults(List<Point> matched, Addr q) {
        // קבוצות לפי עיר + רחוב (רחובות שונים באותה עיר, למשל "שמואל הנביא" / "שמואל הנגיד", לא ימוזגו)
        List<List<Point>> groups = new ArrayList<>();
        for (Point p : matched) {
            List<Point> target = null;
            for (List<Point> g : groups) {
                Point f = g.get(0);
                if (f.addr.cityNorm.equals(p.addr.cityNorm) && streetCompatible(f.addr.street, p.addr.street)) {
                    target = g;
                    break;
                }
            }
            if (target == null) { target = new ArrayList<>(); groups.add(target); }
            target.add(p);
        }
        List<List<Point>> gl = new ArrayList<>();
        for (List<Point> g : groups) gl.add(removeOutliers(g));
        // אם המשתמש ציין עיר והקבוצות קרובות מאוד (למשל "מודיעין עילית" / "חפציבה מודיעין עילית") - מאחדים
        // בלי עיר - מאחדים רק קבוצות צמודות (עד ק"מ) כדי לא להציג ערים שונות כאחת
        gl = mergeClose(gl, q.cityNorm.length() > 0 ? 3.0 : 1.0);

        List<Result> out = new ArrayList<>();
        for (List<Point> g : gl) out.add(resolveGroup(g, q));
        // יותר מדי תוצאות דומות? מגבילים ל-6, הגדולות (לפי כמות נקודות) קודם
        return out.size() > 6 ? out.subList(0, 6) : out;
    }

    /** אותו רחוב: מילות האחד מוכלות בשני (ירמיהו / ירמיהו הנביא), אבל לא רחובות שונים באורך זהה. */
    private static boolean streetCompatible(List<String> a, List<String> b) {
        return a.containsAll(b) || b.containsAll(a);
    }

    private static List<List<Point>> mergeClose(List<List<Point>> gl, double km) {
        List<List<Point>> res = new ArrayList<>();
        for (List<Point> g : gl) {
            double[] c = centroid(g);
            boolean merged = false;
            for (List<Point> r : res) {
                double[] rc = centroid(r);
                if (streetCompatible(g.get(0).addr.street, r.get(0).addr.street)
                        && MinyanDataStore.distanceKm(c[0], c[1], rc[0], rc[1]) <= km) {
                    r.addAll(g);
                    merged = true;
                    break;
                }
            }
            if (!merged) res.add(new ArrayList<>(g));
        }
        return res;
    }

    /** מסיר נקודות שרחוקות מאוד מהחציון (נתוני מיקום שגויים) - מעל 3 ק"מ. */
    private static List<Point> removeOutliers(List<Point> g) {
        if (g.size() < 3) return g;
        double[] med = median(g);
        List<Point> keep = new ArrayList<>();
        for (Point p : g) {
            if (MinyanDataStore.distanceKm(med[0], med[1], p.lat, p.lon) <= 3.0) keep.add(p);
        }
        return keep.isEmpty() ? g : keep;
    }

    private static double[] median(List<Point> g) {
        double[] la = new double[g.size()], lo = new double[g.size()];
        for (int i = 0; i < g.size(); i++) { la[i] = g.get(i).lat; lo[i] = g.get(i).lon; }
        java.util.Arrays.sort(la);
        java.util.Arrays.sort(lo);
        return new double[]{la[la.length / 2], lo[lo.length / 2]};
    }

    private static double[] centroid(List<Point> g) {
        double a = 0, b = 0;
        for (Point p : g) { a += p.lat; b += p.lon; }
        return new double[]{a / g.size(), b / g.size()};
    }

    private static Result resolveGroup(List<Point> g, Addr q) {
        Point first = g.get(0);
        String streetName = first.addr.streetRaw;
        // העיר להצגה: הנפוצה ביותר בקבוצה (הקצרה ביותר, כדי לא לקבל "חפציבה מודיעין עילית" במקום "מודיעין עילית")
        String city = first.addr.cityRaw;
        for (Point p : g) if (p.addr.cityRaw.length() > 0
                && (city.length() == 0 || p.addr.cityRaw.length() < city.length())) city = p.addr.cityRaw;

        if (city.equals(streetName)) city = ""; // כתובת בלי מספר שכוללת רק עיר
        int n = q.number;
        String label;
        if (n < 0) {
            double[] c = centroid(g);
            label = join(streetName, null, city);
            return new Result(c[0], c[1], label, "מרכז הרחוב");
        }
        label = join(streetName, String.valueOf(n), city);

        // התאמה מדויקת למספר
        double sa = 0, so = 0;
        int cnt = 0;
        for (Point p : g) if (p.num == n) { sa += p.lat; so += p.lon; cnt++; }
        if (cnt > 0) return new Result(sa / cnt, so / cnt, label, "כתובת בית הכנסת עצמו");

        // אינטרפולציה מאותו צד
        Point lo = null, hi = null, loAny = null, hiAny = null;
        for (Point p : g) {
            if (p.num < 0) continue;
            boolean same = (p.num % 2) == (n % 2);
            if (p.num < n) {
                if (same && (lo == null || p.num > lo.num)) lo = p;
                if (loAny == null || p.num > loAny.num) loAny = p;
            } else {
                if (same && (hi == null || p.num < hi.num)) hi = p;
                if (hiAny == null || p.num < hiAny.num) hiAny = p;
            }
        }
        if (lo != null && hi != null && lo.num != hi.num) {
            double t = (n - lo.num) / (double) (hi.num - lo.num);
            double lat = lo.lat + t * (hi.lat - lo.lat);
            double lon = lo.lon + t * (hi.lon - lo.lon);
            double span = MinyanDataStore.distanceKm(lo.lat, lo.lon, hi.lat, hi.lon) * 1000;
            return new Result(lat, lon, label, approx(Math.max(30, span / 2.5)));
        }
        // צד אחד בלבד: הקרוב במספר (מאותו צד אם יש, אחרת מכל צד)
        Point best = null;
        for (Point p : new Point[]{lo, hi}) {
            if (p != null && (best == null || Math.abs(p.num - n) < Math.abs(best.num - n))) best = p;
        }
        boolean sameSide = best != null;
        if (best == null) {
            for (Point p : new Point[]{loAny, hiAny}) {
                if (p != null && (best == null || Math.abs(p.num - n) < Math.abs(best.num - n))) best = p;
            }
        }
        if (best != null) {
            double m = 40 + Math.abs(best.num - n) * (sameSide ? 8 : 12);
            return new Result(best.lat, best.lon, label, approx(m));
        }
        double[] c = centroid(g); // כל הנקודות ברחוב בלי מספר
        return new Result(c[0], c[1], label, "מרכז הרחוב");
    }

    private static String approx(double meters) {
        int m = (int) (Math.round(meters / 10.0) * 10);
        return "כ-" + m + " מ'";
    }

    private static String join(String street, String num, String city) {
        StringBuilder sb = new StringBuilder(street);
        if (num != null) sb.append(' ').append(num);
        if (city != null && city.length() > 0) sb.append(", ").append(city);
        return sb.toString();
    }

    // ------------------------------------------------------------------ ניתוח כתובות

    /** כל הפיצולים האפשריים של השאילתה, הארוך ביותר לרחוב קודם. */
    private static List<Addr> parseQuery(String query) {
        List<Addr> out = new ArrayList<>();
        if (query == null) return out;
        String q = query.trim();
        if (q.length() == 0) return out;

        int comma = firstComma(q);
        if (comma >= 0) {
            Addr a = parseStreetNumber(q.substring(0, comma));
            if (a == null) return out;
            a.cityRaw = q.substring(comma + 1).replace(',', ' ').trim();
            a.cityNorm = normCity(a.cityRaw);
            out.add(a);
            return out;
        }
        List<String> raw = splitWords(q);
        int numIdx = -1;
        for (int i = 0; i < raw.size(); i++) {
            if (startsWithDigit(raw.get(i))) { numIdx = i; break; }
        }
        if (numIdx >= 0) {
            Addr a = new Addr();
            a.streetRaw = joinWords(raw, 0, numIdx);
            a.street = normStreet(a.streetRaw);
            a.number = leadingInt(raw.get(numIdx));
            a.cityRaw = joinWords(raw, numIdx + 1, raw.size());
            a.cityNorm = normCity(a.cityRaw);
            if (a.street.isEmpty()) return out;
            out.add(a);
            return out;
        }
        // בלי מספר ובלי פסיק: אולי "רחוב עיר" - מנסים כל פיצול (רחוב ארוך קודם)
        for (int k = raw.size(); k >= 1; k--) {
            Addr a = new Addr();
            a.streetRaw = joinWords(raw, 0, k);
            a.street = normStreet(a.streetRaw);
            a.cityRaw = joinWords(raw, k, raw.size());
            a.cityNorm = normCity(a.cityRaw);
            if (!a.street.isEmpty()) out.add(a);
        }
        return out;
    }

    /** "חזון איש 47" / "חזון איש" -> Addr בלי עיר. */
    private static Addr parseStreetNumber(String s) {
        List<String> raw = splitWords(s);
        int numIdx = -1;
        for (int i = 0; i < raw.size(); i++) {
            if (startsWithDigit(raw.get(i))) { numIdx = i; break; }
        }
        Addr a = new Addr();
        if (numIdx >= 0) {
            a.streetRaw = joinWords(raw, 0, numIdx);
            a.number = leadingInt(raw.get(numIdx));
        } else {
            a.streetRaw = joinWords(raw, 0, raw.size());
        }
        a.street = normStreet(a.streetRaw);
        return a.street.isEmpty() ? null : a;
    }

    /** כתובת בית כנסת: "רחוב מספר עיר" (או "רחוב פינת ... עיר", או רחוב+עיר בלי מספר). */
    private static Addr parseStored(String address) {
        List<String> raw = splitWords(address);
        if (raw.isEmpty()) return null;
        Addr a = new Addr();
        int corner = -1;
        for (int i = 0; i < raw.size(); i++) {
            if (raw.get(i).equals("פינת") || raw.get(i).equals("פינה")) { corner = i; break; }
        }
        int numIdx = -1;
        for (int i = 0; i < raw.size(); i++) {
            if (startsWithDigit(raw.get(i))) { numIdx = i; break; }
        }
        if (corner > 0) {
            // רחוב פינת רחוב - אין מספר בית אמין
            a.streetRaw = joinWords(raw, 0, corner);
            a.cityRaw = cleanCityTail(raw, corner + 1);
        } else if (numIdx > 0) {
            a.streetRaw = joinWords(raw, 0, numIdx);
            a.number = leadingInt(raw.get(numIdx));
            a.cityRaw = cleanCityTail(raw, numIdx + 1);
        } else if (numIdx == 0) {
            return null; // מתחיל במספר - לא ניתן לזהות רחוב
        } else {
            // בלי מספר: רחוב ועיר מעורבבים - מחזיקים הכול כ"רחוב" וגם כעיר, ההתאמה תהיה לפי תחילית
            a.streetRaw = joinWords(raw, 0, raw.size());
            a.cityRaw = a.streetRaw;
        }
        a.street = normStreet(a.streetRaw);
        a.cityNorm = normCity(a.cityRaw);
        return a.street.isEmpty() ? null : a;
    }

    /** העיר: כל מה שאחרי המספר, בלי מיקודים (7 ספרות) ובלי מספרים שיש בהם מקף/לוכסן. */
    private static String cleanCityTail(List<String> raw, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < raw.size(); i++) {
            String w = raw.get(i);
            if (startsWithDigit(w)) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(w);
        }
        return sb.toString();
    }

    private static boolean streetMatches(Addr stored, Addr q, int level) {
        // בית כנסת בלי מספר ובלי פיצול ברור (street == city): התאמה אם השאילתה כוללת את כל התחילית
        if (level == 0) {
            return stored.street.equals(q.street);
        }
        // התאמה חלקית: כל מילות הרחוב הקצר נמצאות בארוך (ירמיהו -> ירמיהו הנביא)
        List<String> a = stored.street, b = q.street;
        if (a.size() == b.size()) return a.equals(b);
        List<String> shortL = a.size() < b.size() ? a : b;
        List<String> longL = a.size() < b.size() ? b : a;
        return longL.containsAll(shortL) && shortL.size() >= 1 && shortL.get(0).length() >= 3;
    }

    private static boolean cityMatches(Addr stored, Addr q) {
        if (q.cityNorm.length() == 0) return true;
        return stored.cityNorm.contains(q.cityNorm);
    }

    // ------------------------------------------------------------------ נרמול

    private static int firstComma(String s) {
        int a = s.indexOf(',');
        int b = s.indexOf('،');
        if (a < 0) return b;
        return b < 0 ? a : Math.min(a, b);
    }

    /** מפרק למילים: מקפים/רווחים/פסיקים -> רווח (גרשיים נשארים - מנורמלים בהמשך). */
    private static List<String> splitWords(String s) {
        String t = s.replace('-', ' ').replace('–', ' ').replace('־', ' ').replace(',', ' ')
                .replace('.', ' ').replace('(', ' ').replace(')', ' ');
        List<String> out = new ArrayList<>();
        for (String w : t.split("\\s+")) if (w.length() > 0) out.add(w);
        return out;
    }

    private static String joinWords(List<String> w, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(w.get(i));
        }
        return sb.toString();
    }

    private static boolean startsWithDigit(String w) {
        return w.length() > 0 && w.charAt(0) >= '0' && w.charAt(0) <= '9';
    }

    private static int leadingInt(String w) {
        int i = 0;
        while (i < w.length() && w.charAt(i) >= '0' && w.charAt(i) <= '9' && i < 6) i++;
        try { return Integer.parseInt(w.substring(0, i)); } catch (Exception e) { return -1; }
    }

    /** מסיר גרשיים/גרש/ניקוד, ומאחד כתיב מקובל. */
    private static String stripQuotes(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\'' || c == '׳' || c == '״' || c == '’' || c == '”'
                    || c == '“' || c == '‘' || c == '`') continue;
            if (c >= '֑' && c <= 'ׇ') continue; // ניקוד וטעמים
            sb.append(c);
        }
        return sb.toString();
    }

    private static List<String> normStreet(String raw) {
        List<String> words = new ArrayList<>();
        for (String w : splitWords(raw)) {
            String n = stripQuotes(w);
            if (n.length() > 0) words.add(n);
        }
        // קידומות שאינן חלק מהשם
        while (!words.isEmpty() && (words.get(0).equals("רח") || words.get(0).equals("רחוב")
                || words.get(0).equals("הרב") || words.get(0).equals("רב"))) {
            words.remove(0);
        }
        // קיצורים נפוצים
        String joined = joinWords(words, 0, words.size());
        if (joined.startsWith("חזוא")) {
            words.set(0, "חזון");
            words.add(1, "איש");
        }
        // ה' הידיעה בתחילת השם (לא חותכים שמות קצרים)
        if (!words.isEmpty()) {
            String f = words.get(0);
            if (f.length() > 3 && f.charAt(0) == 'ה') words.set(0, f.substring(1));
        }
        // "דרך"/"שדרות" נשארים (חלק מהשם)
        return words;
    }

    private static String normCity(String raw) {
        List<String> words = new ArrayList<>();
        for (String w : splitWords(raw)) {
            String n = stripQuotes(w);
            if (n.length() > 0) words.add(n);
        }
        String s = joinWords(words, 0, words.size());
        s = s.replace("עלית", "עילית").replace("אלעד", "אלעד");
        return s;
    }

    // ------------------------------------------------------------------ אינטרנט (Nominatim)

    /** רק ביוזמת המשתמש: שולח את הכתובת ל-OpenStreetMap. */
    public static void searchOnline(final Context context, final String query, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                List<Result> res = null;
                String err = null;
                try {
                    res = nominatim(query);
                } catch (Exception e) {
                    err = String.valueOf(e.getMessage());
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
            if (code != 200) throw new IOException("השרת החזיר שגיאה " + code);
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
