package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * עדכוני המשתמשים (data/community.json): שעות שמשתמשים תיקנו ובתי כנסת שהוסיפו באתר או באפליקציה.
 * הקובץ נבנה ב-GitHub פעם בשעה מהדיווחים (tools/merge_reports.py). הקובץ של נדרים פלוס לא משתנה: העדכונים
 * מונחים מעליו בזיכרון, בטעינה (apply), ולכל תפילה שעודכנה נשמר התאריך - שדה "cu" של בית הכנסת, ובשדה "cut"
 * השעות שמשתמשים הוסיפו או שינו בה, כדי שרק הן יסומנו "עודכן ע"י המשתמשים" (ולא כל המניינים של התפילה).
 */
public final class CommunityData {

    static final String URL = "https://raw.githubusercontent.com/YairDaniel11/minyanim-krovim/main/data/community.json";
    private static final String FILE = "community.json"; // אותו שם גם ב-assets (העותק שבתוך האפליקציה)
    private static final String PREFS = "community_prefs";
    private static final String KEY_LAST_TRY = "last_try_ms";
    private static final long AUTO_INTERVAL_MS = 6L * 60 * 60 * 1000;
    /** עדכון ישן מזה מוצג עם "כדאי לוודא" (השעות משתנות בין קיץ לחורף). */
    static final int OLD_DAYS = 90;
    static final Pattern UPDATED = Pattern.compile("\"updated\"\\s*:\\s*\"([^\"]+)\"");
    private static volatile boolean running;

    private CommunityData() { }

    // ---------------------------------------------------------------- לוגיקה טהורה

    /** מניח את עדכוני המשתמשים מעל הנתונים הארציים. משנה את national במקום. */
    static void apply(JSONObject national, JSONObject community) throws JSONException {
        JSONArray shuls = national.optJSONArray("shuls");
        JSONArray changes = community == null ? null : community.optJSONArray("shuls");
        if (shuls == null || changes == null || changes.length() == 0) return;
        Map<String, JSONObject> byId = new HashMap<>();
        for (int i = 0; i < changes.length(); i++) {
            JSONObject c = changes.optJSONObject(i);
            if (c != null) byId.put(c.optString("id", ""), c);
        }
        JSONArray out = new JSONArray();
        for (int i = 0; i < shuls.length(); i++) {
            JSONObject shul = shuls.getJSONObject(i);
            JSONObject c = byId.remove(shul.optString("id", ""));
            if (c != null) {
                if (c.has("closed")) continue; // משתמשים דיווחו שנסגר
                putSlots(shul, c.optJSONObject("slots"));
            }
            out.put(shul);
        }
        for (int i = 0; i < changes.length(); i++) { // בתי כנסת חדשים, לפי הסדר שבקובץ
            JSONObject c = changes.optJSONObject(i);
            if (c == null || !c.optBoolean("new") || c.has("closed") || byId.get(c.optString("id", "")) != c) continue;
            JSONObject shul = new JSONObject();
            for (String k : new String[]{"id", "name", "address", "nusach", "lat", "lon"}) if (c.has(k)) shul.put(k, c.get(k));
            shul.put("prayers", new JSONObject());
            putSlots(shul, c.optJSONObject("slots"));
            out.put(shul);
        }
        national.put("shuls", out);
    }

    private static void putSlots(JSONObject shul, JSONObject slots) throws JSONException {
        if (slots == null) return;
        JSONObject prayers = shul.optJSONObject("prayers");
        if (prayers == null) shul.put("prayers", prayers = new JSONObject());
        JSONObject dates = new JSONObject(), only = new JSONObject();
        for (Iterator<String> it = slots.keys(); it.hasNext(); ) {
            String key = it.next();
            int dot = key.indexOf('.');
            JSONObject s = slots.optJSONObject(key);
            if (dot < 0 || s == null) continue;
            String day = key.substring(0, dot), prayer = key.substring(dot + 1);
            JSONArray v = s.optJSONArray("v"); // בלי v = משתמש אישר שהשעות הקיימות נכונות
            if (v != null) {
                JSONObject d = prayers.optJSONObject(day);
                if (d == null) prayers.put(day, d = new JSONObject());
                d.put(prayer, v);
            }
            dates.put(key, s.optString("date", ""));
            JSONArray u = s.optJSONArray("u"); // השעות שמשתמשים הוסיפו או שינו; בלי u (קובץ ישן) = כל התפילה
            if (u != null) only.put(key, u);
        }
        shul.put("cu", dates);
        if (only.length() > 0) shul.put("cut", only);
    }

    /** "2026-12-27" -> "27.12.26"; טקסט לא מוכר מוחזר כמות שהוא. */
    static String shortDate(String iso) {
        Matcher m = Pattern.compile("\\d\\d(\\d\\d)-(\\d\\d)-(\\d\\d)").matcher(iso == null ? "" : iso);
        if (!m.matches()) return iso == null ? "" : iso;
        return Integer.parseInt(m.group(3)) + "." + Integer.parseInt(m.group(2)) + "." + m.group(1);
    }

    static boolean isOld(String iso, long nowMs) {
        Matcher m = Pattern.compile("(\\d{4})-(\\d\\d)-(\\d\\d)").matcher(iso == null ? "" : iso);
        if (!m.matches()) return false;
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.clear();
        c.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1, Integer.parseInt(m.group(3)));
        return nowMs - c.getTimeInMillis() > OLD_DAYS * 86400000L;
    }

    static String readUpdated(String json) {
        Matcher m = UPDATED.matcher(json.length() > 300 ? json.substring(0, 300) : json);
        return m.find() ? m.group(1) : "";
    }

    /** {form, entry, sheet} - טופס Google שאליו נשלחים דיווחים והגיליון שלו; null אם הקבלה עוד לא נפתחה. */
    static String[] target(JSONObject o) {
        if (o == null) return null;
        String f = o.optString("form", ""), e = o.optString("entry", ""), s = o.optString("sheet", "");
        return f.matches("[\\w-]{20,100}") && e.matches("\\d{5,12}") && s.matches("[\\w-]{20,100}") ? new String[]{f, e, s} : null;
    }

    // ---------------------------------------------------------------- קבצים

    private static String text(InputStream in) throws IOException {
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    /** התוכן החדש מבין ההורדה והעותק שבתוך האפליקציה ("" אם אין). */
    private static String best(Context c) {
        String a = "", d = "";
        try { a = text(c.getAssets().open(FILE)); } catch (IOException ignored) { }
        try { if (c.getFileStreamPath(FILE).exists()) d = text(new FileInputStream(c.getFileStreamPath(FILE))); } catch (IOException ignored) { }
        return readUpdated(d).compareTo(readUpdated(a)) > 0 ? d : a;
    }

    /** null אם אין עדכונים או שהקובץ פגום - ואז פשוט מוצגים הנתונים הארציים. */
    static JSONObject load(Context c) {
        try { return new JSONObject(best(c)); } catch (JSONException e) { return null; }
    }

    /** חלק ממפתח ה-cache של MinyanDataStore. */
    static String key(Context c) {
        File f = c.getFileStreamPath(FILE);
        return f.exists() ? f.lastModified() + ":" + f.length() : "-";
    }

    /** מוריד ושומר אם חדש יותר. לקרוא מחוט רקע. מחזיר true אם נשמר. */
    static boolean download(Context c) throws IOException {
        return save(c, DataDownloader.fetch(URL));
    }

    /** תאריך העדכון של מה שיש עכשיו ("" אם אין). */
    static String updated(Context c) { return readUpdated(best(c)); }

    /** בודק ושומר אם חדש יותר. לקרוא מחוט רקע. מחזיר true אם נשמר. */
    static boolean save(Context c, String json) throws IOException {
        try {
            if (new JSONObject(json).optJSONArray("shuls") == null) throw new IOException("community");
        } catch (JSONException e) {
            throw new IOException("community");
        }
        if (readUpdated(json).compareTo(readUpdated(best(c))) <= 0) return false;
        FileOutputStream out = c.openFileOutput(FILE, Context.MODE_PRIVATE);
        try { out.write(json.getBytes("UTF-8")); } finally { out.close(); }
        MinyanDataStore.invalidateCache();
        return true;
    }

    /** בפתיחת המסך הראשי: שולח דיווחים שמחכים, ופעם ב-6 שעות מוריד עדכונים. שקט לגמרי כשאין רשת. */
    static void auto(Context context, final Runnable onChanged) {
        final Context c = context.getApplicationContext();
        if (running || !NetPrefs.isOnline(c)) return;
        final SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long last = p.getLong(KEY_LAST_TRY, 0), now = System.currentTimeMillis();
        final boolean due = last == 0 || now < last || now - last >= AUTO_INTERVAL_MS;
        if (!due && !ReportSender.shouldRetry(c)) return;
        running = true;
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (due) {
                        p.edit().putLong(KEY_LAST_TRY, System.currentTimeMillis()).apply();
                        try { if (download(c)) main.post(onChanged); } catch (Exception ignored) { }
                    }
                    ReportSender.flush(c);
                } finally {
                    running = false;
                }
            }
        }, "community").start();
    }
}
