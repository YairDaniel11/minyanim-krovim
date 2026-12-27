package com.meir.minyanimkrovim;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * מעקב שינויים בין גרסאות של הנתונים הארציים (תג "עודכן" למשך 7 ימים).
 *
 * איך זה עובד: בכל שמירה של נתונים ארציים חדשים (MinyanDataStore.saveDownloadedNational,
 * ובהכרח גם importNationalFromUri שקורא לה) נקרא onNationalSaved. נבנה snapshot קומפקטי:
 * מפתח "shulId|prayer|dayType" -> השעות (ממוינות, מופרדות בפסיק). מושווה ל-snapshot הקודם
 * (קובץ פנימי changes_snapshot.txt, ~290KB ל-1.4K בתי כנסת / ~8K מפתחות - נמדד; זמן בנייה והשוואה
 * עשרות ms). השינויים (שונה/נוסף/בוטל) נשמרים עם חותמת זמן (AppClock.nowMillis) בקובץ
 * changes_list.txt ופגים אחרי 7 ימים.
 * אין snapshot קודם (התקנה ראשונה/אתחול) = לא מסמנים כלום, רק שומרים snapshot בסיס.
 * שגיאות במעקב לעולם לא מפילות את שמירת הנתונים.
 */
public class ChangeTracker {

    public static final String TYPE_CHANGED = "changed";
    public static final String TYPE_ADDED = "added";
    public static final String TYPE_REMOVED = "removed";

    public static final long TTL_MS = 7L * 24 * 60 * 60 * 1000;
    private static final int MAX_CHANGES = 5000;

    private static final String SNAPSHOT_FILE = "changes_snapshot.txt";
    private static final String CHANGES_FILE = "changes_list.txt";

    /** שינוי בודד ברמת מפתח (בית כנסת + תפילה + סוג יום). */
    public static class Change {
        public final String key;        // shulId|prayer|dayType
        public final String type;
        public final String oldTimes;   // "" אם נוסף
        public final String newTimes;   // "" אם בוטל
        public final long timestamp;
        public Change(String key, String type, String oldTimes, String newTimes, long timestamp) {
            this.key = key; this.type = type; this.oldTimes = oldTimes;
            this.newTimes = newTimes; this.timestamp = timestamp;
        }
        public String shulId() { int i = key.indexOf('|'); return i < 0 ? key : key.substring(0, i); }
        public String prayerType() { String[] p = key.split("\\|"); return p.length > 1 ? p[1] : ""; }
        public String dayType() { String[] p = key.split("\\|"); return p.length > 2 ? p[2] : ""; }
    }

    /** התוצאה לרשומה ספציפית: type = TYPE_CHANGED/TYPE_ADDED; oldTime = "HH:mm" הישן (null כשנוסף). */
    public static class EntryChange {
        public final String type;
        public final String oldTime;
        EntryChange(String type, String oldTime) { this.type = type; this.oldTime = oldTime; }
    }

    // ------------------------------------------------------------------ API ציבורי

    /** שינוי אחרון (פחות מ-7 ימים) לרשומה, או null. רשומות בלי shulId (קובץ אישי) - תמיד null. */
    public static EntryChange getChangeFor(Context ctx, MinyanEntry e) {
        if (e == null || e.shulId == null || e.shulId.length() == 0) return null;
        if (e.communityDate != null) return null; // השעה הגיעה ממשתמשים, והמעקב כאן הוא על הנתונים של נדרים
        Change c = recentMap(ctx).get(e.shulId + "|" + e.prayerType + "|" + e.dayType);
        if (c == null) return null;
        String t = fmt(e.minutesOfDay);
        List<String> oldL = split(c.oldTimes), newL = split(c.newTimes);
        if (TYPE_ADDED.equals(c.type)) {
            return newL.contains(t) ? new EntryChange(TYPE_ADDED, null) : null;
        }
        if (TYPE_CHANGED.equals(c.type)) {
            if (oldL.contains(t)) return null;      // השעה הזו לא השתנתה
            if (!newL.contains(t)) return null;
            String old = null;
            for (String o : oldL) if (!newL.contains(o)) { old = o; break; }
            if (old == null && !oldL.isEmpty()) old = oldL.get(0);
            return new EntryChange(TYPE_CHANGED, old);
        }
        return null;
    }

    /** מניינים שבוטלו (פחות מ-7 ימים) של בית כנסת - אינם מופיעים ברשימה, לתצוגה נפרדת. */
    public static List<Change> getRemovedFor(Context ctx, String shulId) {
        List<Change> out = new ArrayList<>();
        if (shulId == null || shulId.length() == 0) return out;
        for (Change c : recentMap(ctx).values()) {
            if (TYPE_REMOVED.equals(c.type) && shulId.equals(c.shulId())) out.add(c);
        }
        return out;
    }

    /** האם יש שינוי כלשהו (פחות מ-7 ימים) בבית הכנסת. */
    public static boolean hasRecentChanges(Context ctx, String shulId) {
        if (shulId == null || shulId.length() == 0) return false;
        for (Change c : recentMap(ctx).values()) if (shulId.equals(c.shulId())) return true;
        return false;
    }

    /**
     * hook: נקרא אחרי שנתונים ארציים חדשים נכתבו. root = ה-JSON החדש.
     * לא זורק חריגות.
     */
    public static synchronized void onNationalSaved(Context ctx, JSONObject root) {
        try {
            AppClock.init(ctx);
            long now = AppClock.nowMillis();
            Map<String, String> neu = buildSnapshot(root);
            Map<String, String> old = readSnapshot(ctx);
            if (old != null) {
                List<Change> diff = diff(old, neu, now);
                // שומרים שינויים קודמים שלא פגו ושלא נדרסו ע"י שינוי חדש באותו מפתח
                Map<String, Change> merged = new LinkedHashMap<>();
                for (Change c : readChanges(ctx)) if (now - c.timestamp <= TTL_MS) merged.put(c.key, c);
                for (Change c : diff) merged.put(c.key, c);
                List<Change> all = new ArrayList<>(merged.values());
                if (all.size() > MAX_CHANGES) all = all.subList(all.size() - MAX_CHANGES, all.size());
                writeChanges(ctx, all);
            }
            writeSnapshot(ctx, neu);
            cache = null;
        } catch (Throwable ignored) {
            cache = null;
        }
    }

    // ------------------------------------------------------------------ לוגיקה טהורה (ללא Android)

    /** משווה שני snapshots. */
    static List<Change> diff(Map<String, String> old, Map<String, String> neu, long ts) {
        List<Change> out = new ArrayList<>();
        for (Map.Entry<String, String> e : neu.entrySet()) {
            String o = old.get(e.getKey());
            if (o == null) out.add(new Change(e.getKey(), TYPE_ADDED, "", e.getValue(), ts));
            else if (!o.equals(e.getValue())) out.add(new Change(e.getKey(), TYPE_CHANGED, o, e.getValue(), ts));
        }
        for (Map.Entry<String, String> e : old.entrySet()) {
            if (!neu.containsKey(e.getKey())) out.add(new Change(e.getKey(), TYPE_REMOVED, e.getValue(), "", ts));
        }
        return out;
    }

    static String fmt(int minutes) {
        return String.format(java.util.Locale.US, "%02d:%02d", (minutes / 60) % 24, minutes % 60);
    }

    private static List<String> split(String s) {
        if (s == null || s.length() == 0) return Collections.<String>emptyList();
        return Arrays.asList(s.split(","));
    }

    private static String normalizeTime(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        int m = MinyanDataStore.parseTimeToMinutes(s);
        if (m >= 0) return fmt(m);
        if (s.matches("^(שקיעה|נץ|הנץ)\\s*([+-]\\s*\\d+)?$")) return s.replaceAll("\\s+", "");
        return null; // תיאור הלכתי חופשי - לא שעה
    }

    private static void collect(TreeSet<String> times, Object v) {
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            for (int i = 0; i < a.length(); i++) {
                Object it = a.opt(i);
                if (it instanceof JSONObject) it = ((JSONObject) it).opt("t");
                if (it instanceof String) { String n = normalizeTime((String) it); if (n != null) times.add(n); }
            }
        } else if (v instanceof String) {
            String n = normalizeTime((String) v);
            if (n != null) times.add(n);
        }
    }

    /** snapshot של כל הנתונים הארציים: מפתח -> שעות ממוינות מופרדות בפסיק. */
    static Map<String, String> buildSnapshot(JSONObject root) {
        Map<String, String> out = new HashMap<>();
        JSONArray shuls = root.optJSONArray("shuls");
        if (shuls == null) return out;
        String[] days = {"weekday", "friday", "shabbat"};
        String[] prayers = {"shacharit", "mincha", "arvit"};
        for (int i = 0; i < shuls.length(); i++) {
            JSONObject shul = shuls.optJSONObject(i);
            if (shul == null) continue;
            String id = shul.optString("id", "");
            JSONObject pr = shul.optJSONObject("prayers");
            if (id.length() == 0 || pr == null) continue;
            for (String d : days) {
                JSONObject day = pr.optJSONObject(d);
                if (day == null) continue;
                for (String p : prayers) {
                    TreeSet<String> times = new TreeSet<>();
                    collect(times, day.opt(p));
                    if (times.isEmpty()) continue;
                    StringBuilder sb = new StringBuilder();
                    for (String t : times) { if (sb.length() > 0) sb.append(','); sb.append(t); }
                    out.put(id + "|" + p + "|" + d, sb.toString());
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ אחסון

    private static List<Change> cache;
    private static long cacheStamp;

    private static synchronized Map<String, Change> recentMap(Context ctx) {
        File f = ctx.getFileStreamPath(CHANGES_FILE);
        long stamp = f.exists() ? f.lastModified() + f.length() : -1;
        if (cache == null || stamp != cacheStamp) {
            cache = readChanges(ctx);
            cacheStamp = stamp;
        }
        AppClock.init(ctx);
        long now = AppClock.nowMillis();
        Map<String, Change> m = new HashMap<>();
        for (Change c : cache) if (now - c.timestamp <= TTL_MS) m.put(c.key, c);
        return m;
    }

    private static Map<String, String> readSnapshot(Context ctx) throws IOException {
        File f = ctx.getFileStreamPath(SNAPSHOT_FILE);
        if (!f.exists()) return null;
        Map<String, String> m = new HashMap<>();
        BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            String line;
            while ((line = r.readLine()) != null) {
                int i = line.indexOf('\t');
                if (i > 0) m.put(line.substring(0, i), line.substring(i + 1));
            }
        } finally { r.close(); }
        return m;
    }

    private static void writeSnapshot(Context ctx, Map<String, String> snap) throws IOException {
        OutputStreamWriter w = new OutputStreamWriter(ctx.openFileOutput(SNAPSHOT_FILE, Context.MODE_PRIVATE), "UTF-8");
        try {
            StringBuilder sb = new StringBuilder(snap.size() * 36);
            for (Map.Entry<String, String> e : snap.entrySet()) {
                sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
            }
            w.write(sb.toString());
        } finally { w.close(); }
    }

    private static List<Change> readChanges(Context ctx) {
        List<Change> out = new ArrayList<>();
        File f = ctx.getFileStreamPath(CHANGES_FILE);
        if (!f.exists()) return out;
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] p = line.split("\t", -1);
                    if (p.length < 5) continue;
                    out.add(new Change(p[0], p[1], p[2], p[3], Long.parseLong(p[4])));
                }
            } finally { r.close(); }
        } catch (Exception ignored) { }
        return out;
    }

    private static void writeChanges(Context ctx, List<Change> list) throws IOException {
        FileOutputStream os = ctx.openFileOutput(CHANGES_FILE, Context.MODE_PRIVATE);
        OutputStreamWriter w = new OutputStreamWriter(os, "UTF-8");
        try {
            StringBuilder sb = new StringBuilder();
            for (Change c : list) {
                sb.append(c.key).append('\t').append(c.type).append('\t').append(c.oldTimes)
                        .append('\t').append(c.newTimes).append('\t').append(c.timestamp).append('\n');
            }
            w.write(sb.toString());
        } finally { w.close(); }
    }
}
