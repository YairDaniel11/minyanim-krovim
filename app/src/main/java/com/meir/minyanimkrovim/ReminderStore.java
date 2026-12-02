package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * אחסון תזכורות חד-פעמיות ("צא מהבית") כדי ששרדו אתחול/עדכון אפליקציה.
 * נשמר JSON קטן ב-SharedPreferences. הזמן השמור (millis) הוא זמן אמיתי של
 * שעון המכשיר (AppClock.toRealMillis כבר הומר בעת הקביעה).
 *
 * הערה לגבי שעון ידני: מכיוון שנשמר זמן אמיתי מוחלט, אם המשתמש משנה את
 * ההיסט של השעון הידני אחרי קביעת התזכורת - התזכורת לא תזוז איתו, והיא
 * תירה ברגע האמיתי המקורי (שעשוי כבר לא להתאים לשעה הידנית החדשה).
 * המשתמש יכול לבטל/לקבוע מחדש.
 */
public class ReminderStore {

    private static final String PREFS = "minyanim_reminders";
    private static final String KEY_LIST = "list";

    /** תזכורת שהמכשיר היה כבוי בזמנה ועברו עד כך דקות - עדיין נורית (באיחור). מעבר לכך מדלגים. */
    public static final long MAX_LATE_MS = 10L * 60 * 1000;
    /** תזכורות שעברו מעל שעה נמחקות מהאחסון. */
    public static final long PURGE_AFTER_MS = 60L * 60 * 1000;

    public static class Reminder {
        public final int requestCode;
        public final long millis;
        public final String title;
        public final String text;

        public Reminder(int requestCode, long millis, String title, String text) {
            this.requestCode = requestCode;
            this.millis = millis;
            this.title = title;
            this.text = text;
        }
    }

    private static final Object LOCK = new Object();

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static List<Reminder> readLocked(Context c) {
        List<Reminder> out = new ArrayList<Reminder>();
        String raw = prefs(c).getString(KEY_LIST, null);
        if (raw == null) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new Reminder(o.getInt("id"), o.getLong("t"),
                        o.optString("title", ""), o.optString("text", "")));
            }
        } catch (Exception e) {
            // JSON פגום - מתחילים מרשימה ריקה
            out.clear();
        }
        return out;
    }

    private static void writeLocked(Context c, List<Reminder> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Reminder r : list) {
                JSONObject o = new JSONObject();
                o.put("id", r.requestCode);
                o.put("t", r.millis);
                o.put("title", r.title == null ? "" : r.title);
                o.put("text", r.text == null ? "" : r.text);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        prefs(c).edit().putString(KEY_LIST, arr.toString()).apply();
    }

    /** שומר (או מחליף לפי requestCode) תזכורת. */
    public static void put(Context c, int requestCode, long millis, String title, String text) {
        synchronized (LOCK) {
            List<Reminder> list = readLocked(c);
            removeById(list, requestCode);
            list.add(new Reminder(requestCode, millis, title, text));
            writeLocked(c, list);
        }
    }

    /** מוחק רשומה בלבד (בלי לבטל alarm) - נקרא אחרי ירייה. */
    public static void remove(Context c, int requestCode) {
        synchronized (LOCK) {
            List<Reminder> list = readLocked(c);
            if (removeById(list, requestCode)) writeLocked(c, list);
        }
    }

    private static boolean removeById(List<Reminder> list, int id) {
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).requestCode == id) {
                list.remove(i);
                removed = true;
            }
        }
        return removed;
    }

    /** רשימת התזכורות הפעילות (עתידיות), ממוינת לפי זמן. מנקה תזכורות ישנות מעל שעה. */
    public static List<Reminder> listActive(Context c) {
        long now = System.currentTimeMillis();
        List<Reminder> active = new ArrayList<Reminder>();
        synchronized (LOCK) {
            List<Reminder> list = readLocked(c);
            List<Reminder> keep = new ArrayList<Reminder>();
            for (Reminder r : list) {
                if (r.millis < now - PURGE_AFTER_MS) continue; // ישנה - נמחקת
                keep.add(r);
                if (r.millis >= now) active.add(r);
            }
            if (keep.size() != list.size()) writeLocked(c, keep);
        }
        java.util.Collections.sort(active, new java.util.Comparator<Reminder>() {
            @Override
            public int compare(Reminder a, Reminder b) {
                return a.millis < b.millis ? -1 : (a.millis == b.millis ? 0 : 1);
            }
        });
        return active;
    }

    /**
     * מתזמן מחדש את כל התזכורות אחרי אתחול/עדכון/שינוי שעה.
     * עתידית - מתוזמנת. עברה עד MAX_LATE_MS - נורית מיד (באיחור קצר).
     * עברה יותר מכך - מדלגים ונמחקת (ישנה מעל שעה נמחקת בכל מקרה).
     */
    public static void rescheduleAll(Context c) {
        long now = System.currentTimeMillis();
        List<Reminder> toSchedule = new ArrayList<Reminder>();
        synchronized (LOCK) {
            List<Reminder> list = readLocked(c);
            List<Reminder> keep = new ArrayList<Reminder>();
            for (Reminder r : list) {
                if (r.millis < now - MAX_LATE_MS) continue; // איחור גדול - מדלגים
                keep.add(r);
                toSchedule.add(r);
            }
            if (keep.size() != list.size()) writeLocked(c, keep);
        }
        for (Reminder r : toSchedule) {
            // זמן שעבר ירה מיידית אצל AlarmManager
            AlarmScheduler.setReminderAlarm(c, r.requestCode, Math.max(r.millis, now), r.title, r.text);
        }
    }
}
