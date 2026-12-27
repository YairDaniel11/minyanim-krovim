package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/**
 * שליחת דיווח של משתמש לטופס Google. מזהי הטופס והגיליון מגיעים מ-community.json, ואין כאן מפתח או סוד.
 * לא נשלח שום פרט אישי: "dev" הוא מספר אקראי שנשאר במכשיר, ונשלחת רק טביעה שלו יחד עם בית הכנסת (prepare).
 * דיווח שלא נשלח בגלל הרשת נשמר בתור, ונשלח כשהאפליקציה נפתחת עם רשת.
 */
final class ReportSender {
    private static final String PREFS = "reports";
    private static final String KEY_DEV = "dev", KEY_QUEUE = "queue", KEY_TRY = "last_try_ms";
    private static final int MAX_QUEUE = 30;

    private ReportSender() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static synchronized String device(Context c) {
        String d = prefs(c).getString(KEY_DEV, "");
        if (d.length() == 0) {
            d = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            prefs(c).edit().putString(KEY_DEV, d).apply();
        }
        return d;
    }

    /**
     * שולח דיווח לטופס. חוזר בשקט רק כשידוע שהדיווח נרשם; IOException = לא הגיע ("closed" = הקבלה עוד לא נפתחה).
     * המזהה נשמר בתוך report, ולכן שליחה חוזרת של אותו דיווח לא נספרת פעמיים.
     */
    static void send(Context c, JSONObject report) throws IOException {
        String[] to = CommunityData.target(CommunityData.load(c));
        if (to == null) throw new IOException("closed");
        String body;
        try {
            prepare(report, device(c));
            body = "entry." + to[1] + "=" + URLEncoder.encode(text(report), "UTF-8");
        } catch (JSONException e) {
            throw new IOException("json");
        }
        HttpsURLConnection conn = open("https://docs.google.com/forms/d/e/" + to[0] + "/formResponse");
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
            conn.getOutputStream().write(body.getBytes("UTF-8"));
            int code = conn.getResponseCode();
            if (code != 200) throw new DataDownloader.HttpStatusException(code);
            if (read(conn).contains("form_confirm")) return; // הקישור "שליחת תשובה נוספת" בדף האישור
        } finally {
            conn.disconnect();
        }
        // דף לא מוכר (למשל בלי הקישור הזה, או דף חסימה): בודקים בגיליון אם הדיווח נרשם
        String q = "select A where B contains '\"id\":\"" + report.optString("id") + "\"'";
        conn = open("https://docs.google.com/spreadsheets/d/" + to[2] + "/gviz/tq?headers=1&tqx=out:json&tq=" + URLEncoder.encode(q, "UTF-8"));
        try {
            if (conn.getResponseCode() == 200 && read(conn).contains("\"rows\":[{")) return;
        } finally {
            conn.disconnect();
        }
        throw new IOException("unconfirmed");
    }

    // ---------------------------------------------------------------- תוכן הדיווח (לוגיקה טהורה)

    /** מוסיף מזהה אקראי לדיווח, ו-w: מאפשר רק לספור אנשים שונים על אותו בית כנסת, ולא לקשר בין דיווחים של אותו אדם. */
    static void prepare(JSONObject r, String device) throws JSONException {
        if (r.has("id")) return;
        java.util.Random rnd = new java.util.Random();
        StringBuilder id = new StringBuilder().append(1 + rnd.nextInt(9));
        while (id.length() < 10) id.append(rnd.nextInt(10));
        String place = r.has("shul") ? r.getString("shul") : String.format(java.util.Locale.US, "%.3f,%.3f", r.getDouble("lat"), r.getDouble("lon"));
        StringBuilder w = new StringBuilder();
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest((device + "|" + place).getBytes("UTF-8"));
            for (int i = 0; i < 6; i++) w.append(String.format(java.util.Locale.US, "%02x", h[i]));
        } catch (Exception e) {
            throw new JSONException("w");
        }
        r.put("id", id.toString()).put("w", w.toString());
    }

    /** שורה אחת שאפשר להבין בגיליון, ואחריה הנתונים (merge_reports.py קורא מה-"{" הראשון). */
    static String text(JSONObject r) {
        String kind = r.optString("kind");
        String s = ("update".equals(kind) ? "עדכון שעות" : "add".equals(kind) ? "בית כנסת חדש" : "close".equals(kind) ? "נסגר" : "להחזיר למקור")
                + ": " + r.optString("name") + ", " + r.optString("address");
        String[][] days = {{"weekday", "חול"}, {"friday", "שישי"}, {"shabbat", "שבת"}}, prayers = {{"shacharit", "שחרית"}, {"mincha", "מנחה"}, {"arvit", "ערבית"}};
        JSONObject slots = r.optJSONObject("slots");
        for (String[] d : days) for (String[] p : prayers) {
            JSONArray a = slots == null ? null : slots.optJSONArray(d[0] + "." + p[0]);
            if (a == null) continue;
            s += "; " + p[1] + " " + d[1];
            if (a.length() == 0) s += " אין";
            for (int i = 0; i < a.length(); i++) s += (i == 0 ? " " : ", ") + a.optJSONObject(i).optString("t");
        }
        return s.replaceAll("[{}]", "") + " | " + r;
    }

    /** קישור, מייל או טלפון - אסורים בשם ובכתובת. אותה בדיקה שוב ב-merge_reports.py. */
    static boolean forbidden(String s) {
        return LINK.matcher(s).find() || PHONE.matcher(s).find();
    }

    static String cleanNote(String s) {
        String t = PHONE.matcher(LINK_WORD.matcher(s).replaceAll(" ")).replaceAll(" ").replaceAll("[<>{}\\\\]", " ").replaceAll("\\s+", " ").trim();
        return t.length() > 80 ? t.substring(0, 80) : t;
    }

    private static final String LINK_RE = "(?:https?:|www\\.|@|\\.(?:com|net|org|co|il)\\b)";
    private static final Pattern LINK = Pattern.compile(LINK_RE, Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK_WORD = Pattern.compile("\\S*" + LINK_RE + "\\S*", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE = Pattern.compile("\\d[\\d\\s\\-]{5,}\\d");

    private static HttpsURLConnection open(String address) throws IOException {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(address).openConnection();
        Tls.prepare(conn);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(40000);
        conn.setRequestProperty("User-Agent", "minyanim-krovim-app");
        return conn;
    }

    private static String read(HttpsURLConnection conn) throws IOException {
        InputStream in = conn.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0 && out.size() < 1000000) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    // ---------------------------------------------------------------- תור

    private static JSONArray queue(Context c) {
        try { return new JSONArray(prefs(c).getString(KEY_QUEUE, "[]")); } catch (JSONException e) { return new JSONArray(); }
    }

    static synchronized void enqueue(Context c, JSONObject report) {
        JSONArray q = queue(c), out = new JSONArray();
        for (int i = Math.max(0, q.length() - MAX_QUEUE + 1); i < q.length(); i++) out.put(q.optJSONObject(i));
        out.put(report);
        prefs(c).edit().putString(KEY_QUEUE, out.toString()).apply();
    }

    static boolean shouldRetry(Context c) {
        long last = prefs(c).getLong(KEY_TRY, 0), now = System.currentTimeMillis();
        return queue(c).length() > 0 && (now < last || now - last > 10 * 60 * 1000L);
    }

    /** שולח את מה שמחכה. מחוט רקע. מה שלא נרשם נשאר לפעם הבאה. */
    static void flush(Context c) {
        if (!shouldRetry(c)) return;
        prefs(c).edit().putLong(KEY_TRY, System.currentTimeMillis()).apply();
        while (true) {
            JSONArray q = queue(c);
            if (q.length() == 0) return;
            JSONObject first = q.optJSONObject(0);
            if (first != null) {
                try {
                    send(c, first);
                } catch (IOException e) {
                    return;
                }
            }
            removeFirst(c);
        }
    }

    private static synchronized void removeFirst(Context c) {
        JSONArray q = queue(c), out = new JSONArray();
        for (int i = 1; i < q.length(); i++) out.put(q.optJSONObject(i));
        prefs(c).edit().putString(KEY_QUEUE, out.toString()).apply();
    }

    // ---------------------------------------------------------------- שעות (לוגיקה טהורה)

    private static final Pattern CLOCK = Pattern.compile("(\\d{1,2})[:.]?(\\d{2})");
    private static final Pattern SUN = Pattern.compile("(שקיעה|נץ)(?:([+-])(\\d{1,3}))?");

    /**
     * מה שהוקלד -> זמן בפורמט של הנתונים, או null אם לא ברור.
     * kind: "" = שעה קבועה ("1930" / "19:30"), או "שקיעה-" / "שקיעה+" / "נץ-" / "נץ+" ואז value = דקות.
     */
    static String toTime(String kind, String value) {
        String v = value == null ? "" : value.replaceAll("\\s", "");
        if (kind.length() == 0) {
            Matcher m = CLOCK.matcher(v);
            if (!m.matches()) return null;
            int h = Integer.parseInt(m.group(1)), min = Integer.parseInt(m.group(2));
            return h > 23 || min > 59 ? null : String.format(java.util.Locale.US, "%02d:%02d", h, min);
        }
        if (!v.matches("\\d{1,3}") || Integer.parseInt(v) > 180) return null;
        int n = Integer.parseInt(v);
        return n == 0 ? kind.substring(0, kind.length() - 1) : kind + n;
    }

    /** ההפך: {kind, value}. */
    static String[] fromTime(String t) {
        Matcher m = SUN.matcher(t);
        if (!m.matches()) return new String[]{"", t};
        return new String[]{m.group(1) + (m.group(2) == null ? "-" : m.group(2)), m.group(3) == null ? "0" : m.group(3)};
    }

    static boolean isTime(String s) {
        return s != null && (SUN.matcher(s).matches() || MinyanDataStore.parseTimeToMinutes(s) >= 0);
    }
}
