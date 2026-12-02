package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * גיבוי והעברת הגדרות לקובץ JSON יחיד (ייצוא / ייבוא).
 *
 * <p>מה מיוצא: כל קובצי ה-SharedPreferences שברשימה {@link #PREF_FILES} (רשימה אחת, קלה להרחבה -
 * מוסיפים שם קובץ וזהו; קובץ שלא קיים במכשיר פשוט מדולג), ובנוסף הקובץ האישי
 * (minyanim_data.json) אם הוא קטן מ-{@link #MAX_PERSONAL_BYTES}.
 * לא מיוצאים: הנתונים הארציים (נטענים/מתעדכנים מהרשת) ומצב דחיית עדכון (update_prefs / view_prefs).
 *
 * <p>החלטה - היסט שעון ידני (clock_prefs: manual, offset_ms) לא מיוצא ולא מיובא: זו תאריך/שעה
 * דמיוניים שמיועדים לבדיקה במכשיר מסוים, ויבוא שלהם למכשיר אחר היה גורם שם להצגת מניינים לפי
 * זמן שגוי בלי שהמשתמש יבין למה. לכן הם ב-{@link #SKIP_KEYS}, ו-clock_prefs נשאר ברשימה רק
 * כדי שמפתחות עתידיים (אם יתווספו) יעברו.
 *
 * <p>פורמט: {"app":"minyanim-krovim-backup","version":1,"created":millis,"prefs":{file:{key:{"t":type,"v":value}}},
 * "personalFile":"...תוכן..."}. הסוגים: b (boolean), i, l, f, s, ss (Set של מחרוזות).
 */
public final class BackupManager {

    private BackupManager() { }

    /** גרסת הפורמט. ייבוא של גרסה גבוהה יותר נדחה; נמוכה/שווה מתקבלת. */
    public static final int VERSION = 1;
    private static final String APP_ID = "minyanim-krovim-backup";

    /** קובץ אישי גדול מזה לא נכלל בגיבוי (נשאר במכשיר המקורי). */
    public static final int MAX_PERSONAL_BYTES = 256 * 1024;
    /** שם הקובץ האישי ב-filesDir - חייב להתאים ל-MinyanDataStore.FILE_NAME (שם פרטי שם). */
    private static final String PERSONAL_FILE = "minyanim_data.json";
    private static final String PRE_IMPORT_FILE = "backup_before_import.json";

    /**
     * קובצי ה-SharedPreferences לגיבוי. להרחבה: להוסיף שם. קבצים לא קיימים מדולגים ללא שגיאה.
     * (nav_prefs / favorites - נוספים במקביל על ידי פיצ'רים אחרים; אם לא קיימים לא יקרה כלום.)
     */
    public static final String[] PREF_FILES = {
            "area_prefs",             // אזור, שני חריצי מיקום, רדיוס, hidden, מצב נתונים
            "location_prefs",         // מיקום לזמני היום
            "theme_prefs",            // ערכת נושא ומצב בהיר/כהה
            "clock_prefs",            // (היסט ידני מסונן - ראו SKIP_KEYS)
            "view_prefs",             // רק default_filter (ראו ONLY_KEYS)
            "zman_alarm_prefs",       // התראות זמני היום
            "minyanim_alarm_prefs",   // התראות שחרית/מנחה/ערבית
            "nav_prefs",              // אם קיים
            "favorites"               // אם קיים
    };

    /** קבצים שמיוצאים רק עבור המפתחות הללו. */
    private static final Map<String, Set<String>> ONLY_KEYS = new HashMap<String, Set<String>>();
    /** מפתחות שלעולם לא מיוצאים/מיובאים. */
    private static final Map<String, Set<String>> SKIP_KEYS = new HashMap<String, Set<String>>();

    static {
        Set<String> view = new HashSet<String>();
        view.add("default_filter");
        ONLY_KEYS.put("view_prefs", view);

        Set<String> clock = new HashSet<String>();
        clock.add("manual");
        clock.add("offset_ms");
        SKIP_KEYS.put("clock_prefs", clock);
    }

    /** שגיאת ייבוא עם הודעה בעברית שמוכנה להצגה. */
    public static class BackupException extends Exception {
        public BackupException(String message) { super(message); }
    }

    /** האם המפתח נכלל בגיבוי עבור הקובץ. */
    private static boolean allowed(String file, String key) {
        Set<String> only = ONLY_KEYS.get(file);
        if (only != null && !only.contains(key)) return false;
        Set<String> skip = SKIP_KEYS.get(file);
        return skip == null || !skip.contains(key);
    }

    private static boolean isKnownFile(String name) {
        for (String f : PREF_FILES) if (f.equals(name)) return true;
        return false;
    }

    /** שם קובץ ברירת מחדל: minyanim-krovim-backup-YYYYMMDD.json */
    public static String defaultFileName() {
        return "minyanim-krovim-backup-"
                + new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date()) + ".json";
    }

    // ------------------------------------------------------------------ ייצוא

    /** בונה את מסמך הגיבוי. */
    public static String buildJson(Context context) throws JSONException {
        Context app = context.getApplicationContext();
        JSONObject root = new JSONObject();
        root.put("app", APP_ID);
        root.put("version", VERSION);
        root.put("created", System.currentTimeMillis());

        JSONObject prefsObj = new JSONObject();
        for (String file : PREF_FILES) {
            try {
                SharedPreferences sp = app.getSharedPreferences(file, Context.MODE_PRIVATE);
                Map<String, ?> all = sp.getAll();
                if (all == null || all.isEmpty()) continue;
                JSONObject fileObj = new JSONObject();
                for (Map.Entry<String, ?> e : all.entrySet()) {
                    if (!allowed(file, e.getKey())) continue;
                    JSONObject typed = encode(e.getValue());
                    if (typed != null) fileObj.put(e.getKey(), typed);
                }
                if (fileObj.length() > 0) prefsObj.put(file, fileObj);
            } catch (Exception ignored) {
                // קובץ בעייתי לא מפיל את כל הגיבוי
            }
        }
        root.put("prefs", prefsObj);

        String personal = readPersonalIfSmall(app);
        if (personal != null) root.put("personalFile", personal);
        return root.toString(2);
    }

    private static JSONObject encode(Object v) throws JSONException {
        JSONObject o = new JSONObject();
        if (v instanceof Boolean) { o.put("t", "b"); o.put("v", ((Boolean) v).booleanValue()); }
        else if (v instanceof Integer) { o.put("t", "i"); o.put("v", ((Integer) v).intValue()); }
        else if (v instanceof Long) { o.put("t", "l"); o.put("v", ((Long) v).longValue()); }
        else if (v instanceof Float) { o.put("t", "f"); o.put("v", ((Float) v).doubleValue()); }
        else if (v instanceof String) { o.put("t", "s"); o.put("v", v); }
        else if (v instanceof Set) {
            JSONArray arr = new JSONArray();
            for (Object s : (Set<?>) v) arr.put(String.valueOf(s));
            o.put("t", "ss");
            o.put("v", arr);
        } else return null;
        return o;
    }

    private static String readPersonalIfSmall(Context app) {
        try {
            File f = app.getFileStreamPath(PERSONAL_FILE);
            if (!f.exists() || f.length() == 0 || f.length() > MAX_PERSONAL_BYTES) return null;
            InputStream in = app.openFileInput(PERSONAL_FILE);
            try {
                return new String(readFully(in), "UTF-8");
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** כותב את הגיבוי לזרם (נסגר על ידי הקורא). */
    public static void writeTo(Context context, OutputStream out) throws IOException, JSONException {
        out.write(buildJson(context).getBytes("UTF-8"));
        out.flush();
    }

    /**
     * כותב קובץ גיבוי לתיקייה נתונה ומחזיר אותו. בטוח: בונה את התוכן בזיכרון קודם, כותב לקובץ זמני
     * (.tmp) באותה תיקייה ורק אחר כך משנה את שמו; לעולם לא דורס קובץ קיים (מוסיף מספר לשם אם צריך).
     */
    public static File writeToDir(Context context, File dir) throws IOException, JSONException {
        byte[] data = buildJson(context).getBytes("UTF-8"); // כשל בבנייה - עוד לפני נגיעה בדיסק
        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) throw new IOException("mkdirs failed");
        if (!dir.isDirectory() || !dir.canWrite()) throw new IOException("dir not writable");

        String base = defaultFileName();
        String stem = base.substring(0, base.length() - ".json".length());
        File target = new File(dir, base);
        for (int i = 2; target.exists() && i < 1000; i++) target = new File(dir, stem + "-" + i + ".json");
        if (target.exists()) throw new IOException("name taken");

        File tmp = new File(dir, target.getName() + ".tmp");
        FileOutputStream out = null;
        boolean ok = false;
        try {
            out = new FileOutputStream(tmp);
            out.write(data);
            out.flush();
            try { out.getFD().sync(); } catch (Exception ignored) { }
            out.close();
            out = null;
            if (!tmp.renameTo(target)) throw new IOException("rename failed");
            ok = true;
        } finally {
            if (out != null) {
                try { out.close(); } catch (IOException ignored) { }
            }
            if (!ok) tmp.delete();
        }
        return target;
    }

    // ------------------------------------------------------------------ ייבוא

    /**
     * מייבא גיבוי: מאמת מבנה וגרסה, שומר גיבוי טרום-כתיבה (backup_before_import.json ב-filesDir),
     * מחיל את ההגדרות, ומרענן cache/התראות/ווידג'ט. הקורא צריך לעשות recreate() כדי שהערכה תחול.
     */
    public static void importFrom(Context context, InputStream in) throws BackupException {
        Context app = context.getApplicationContext();
        JSONObject root;
        try {
            byte[] data = readLimited(in, 2 * 1024 * 1024);
            root = new JSONObject(new String(data, "UTF-8"));
        } catch (BackupException e) {
            throw e;
        } catch (Exception e) {
            throw new BackupException(app.getString(R.string.backup_err_not_json));
        }
        if (!APP_ID.equals(root.optString("app"))) {
            throw new BackupException(app.getString(R.string.backup_err_not_backup));
        }
        int version = root.optInt("version", -1);
        if (version < 1) throw new BackupException(app.getString(R.string.backup_err_not_backup));
        if (version > VERSION) throw new BackupException(app.getString(R.string.backup_err_newer));
        JSONObject prefsObj = root.optJSONObject("prefs");
        if (prefsObj == null) throw new BackupException(app.getString(R.string.backup_err_not_backup));

        // אימות מלא לפני כל כתיבה, כדי שקובץ פגום לא ישאיר מצב חצי-מוחל
        String personal = root.optString("personalFile", null);
        if (personal != null && personal.length() > 0) {
            try {
                new JSONObject(personal);
            } catch (JSONException e) {
                throw new BackupException(app.getString(R.string.backup_err_not_backup));
            }
            if (personal.length() > MAX_PERSONAL_BYTES * 2) {
                throw new BackupException(app.getString(R.string.backup_err_not_backup));
            }
        } else {
            personal = null;
        }

        // גיבוי מצב נוכחי לפני כתיבה
        try {
            FileOutputStream out = app.openFileOutput(PRE_IMPORT_FILE, Context.MODE_PRIVATE);
            try {
                out.write(buildJson(app).getBytes("UTF-8"));
            } finally {
                out.close();
            }
        } catch (Exception ignored) {
            // כשל בגיבוי הביטחון לא חוסם ייבוא
        }

        try {
            Iterator<String> files = prefsObj.keys();
            while (files.hasNext()) {
                String file = files.next();
                if (!isKnownFile(file)) continue; // קובץ לא מוכר - מתעלמים (אבטחה)
                JSONObject fileObj = prefsObj.optJSONObject(file);
                if (fileObj == null) continue;
                SharedPreferences sp = app.getSharedPreferences(file, Context.MODE_PRIVATE);
                SharedPreferences.Editor ed = sp.edit();
                // מסירים את המפתחות המותרים הקיימים, כדי שהמצב יהיה זהה לגיבוי (ולא ערבוב)
                for (String existing : sp.getAll().keySet()) {
                    if (allowed(file, existing)) ed.remove(existing);
                }
                Iterator<String> keys = fileObj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    if (!allowed(file, key)) continue;
                    JSONObject typed = fileObj.optJSONObject(key);
                    if (typed != null) decodeInto(ed, key, typed);
                }
                ed.commit();
            }
            if (personal != null) {
                FileOutputStream out = app.openFileOutput(PERSONAL_FILE, Context.MODE_PRIVATE);
                try {
                    out.write(personal.getBytes("UTF-8"));
                } finally {
                    out.close();
                }
            }
        } catch (Exception e) {
            throw new BackupException(app.getString(R.string.backup_err_apply, String.valueOf(e.getMessage())));
        }

        MinyanDataStore.invalidateCache();
        try {
            AlarmScheduler.rescheduleAllFromPrefs(app); // כולל התראות זמני היום
            MinyanWidgetProvider.reschedule(app);
        } catch (Exception ignored) {
            // ההגדרות כבר נשמרו; תזמון ייעשה גם באתחול/פתיחת האפליקציה
        }
    }

    private static void decodeInto(SharedPreferences.Editor ed, String key, JSONObject typed)
            throws JSONException {
        String t = typed.optString("t", "");
        if ("b".equals(t)) ed.putBoolean(key, typed.getBoolean("v"));
        else if ("i".equals(t)) ed.putInt(key, typed.getInt("v"));
        else if ("l".equals(t)) ed.putLong(key, typed.getLong("v"));
        else if ("f".equals(t)) ed.putFloat(key, (float) typed.getDouble("v"));
        else if ("s".equals(t)) ed.putString(key, typed.getString("v"));
        else if ("ss".equals(t)) {
            JSONArray arr = typed.getJSONArray("v");
            Set<String> set = new HashSet<String>();
            for (int i = 0; i < arr.length(); i++) set.add(arr.getString(i));
            ed.putStringSet(key, set); // API 11+ ; minSdk 19 בסדר
        }
    }

    // ------------------------------------------------------------------ עזר

    private static byte[] readFully(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static byte[] readLimited(InputStream in, int max) throws IOException, BackupException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > max) throw new IOException("too large");
        }
        return bos.toByteArray();
    }
}
