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
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/**
 * שליחת דיווח של משתמש לקליטה (tools/reports-server). הכתובת מגיעה מ-community.json, ואין כאן מפתח או סוד.
 * לא נשלח שום פרט אישי: "dev" הוא מספר אקראי שנוצר כאן, רק כדי לספור אנשים שונים ולהגביל הצפה.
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

    /** התשובה של הקליטה: {"ok":true} או {"ok":false,"error":"..."}. IOException = לא הגיע. */
    static JSONObject send(Context c, JSONObject report) throws IOException {
        String endpoint = CommunityData.endpoint(c);
        if (endpoint.length() == 0) throw new IOException("closed");
        try {
            JSONObject o = new JSONObject(report.toString());
            o.put("dev", device(c));
            o.put("src", "app");
            return post(endpoint, o.toString());
        } catch (JSONException e) {
            throw new IOException("json");
        }
    }

    private static JSONObject post(String endpoint, String body) throws IOException, JSONException {
        HttpsURLConnection conn = open(endpoint);
        conn.setInstanceFollowRedirects(false);
        String next;
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/plain;charset=utf-8");
            conn.getOutputStream().write(body.getBytes("UTF-8"));
            int code = conn.getResponseCode();
            if (code == 200) return new JSONObject(read(conn));
            next = conn.getHeaderField("Location");
            if (code != 302 || next == null || !next.startsWith("https://script.googleusercontent.com/")) throw new DataDownloader.HttpStatusException(code);
        } finally {
            conn.disconnect();
        }
        // הסקריפט כבר רץ, והתשובה שלו מחכה בכתובת השנייה. אם היא לא נפתחת, הדיווח עצמו כבר נקלט
        conn = open(next);
        try {
            if (conn.getResponseCode() == 200) return new JSONObject(read(conn));
        } catch (IOException ignored) {
        } catch (JSONException ignored) {
        } finally {
            conn.disconnect();
        }
        return new JSONObject().put("ok", true);
    }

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
        while ((n = in.read(buf)) > 0 && out.size() < 100000) out.write(buf, 0, n);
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

    /** שולח את מה שמחכה. מחוט רקע. דיווח שהקליטה דחתה לגמרי נמחק; עומס או בעיית רשת - נשאר לפעם הבאה. */
    static void flush(Context c) {
        if (!shouldRetry(c)) return;
        prefs(c).edit().putLong(KEY_TRY, System.currentTimeMillis()).apply();
        while (true) {
            JSONArray q = queue(c);
            if (q.length() == 0) return;
            JSONObject first = q.optJSONObject(0);
            if (first != null) {
                try {
                    JSONObject r = send(c, first);
                    if (!r.optBoolean("ok") && r.optBoolean("retry")) return;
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
