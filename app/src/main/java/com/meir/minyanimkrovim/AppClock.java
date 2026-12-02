package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;

/**
 * מקור הזמן היחיד של האפליקציה. כברירת מחדל - שעון המכשיר; במצב "ידני" (למכשירים
 * שהשעון/התאריך שלהם משובשים) - שעון המכשיר + היסט קבוע שנקבע כשהמשתמש הזין שעה ותאריך.
 * יש להשתמש ב-AppClock.now() / AppClock.nowMillis() במקום Calendar.getInstance() / System.currentTimeMillis().
 */
public class AppClock {

    private static final String PREFS = "clock_prefs";
    private static final String KEY_MANUAL = "manual";
    private static final String KEY_OFFSET = "offset_ms";

    private static volatile boolean loaded;
    private static volatile boolean manual;
    private static volatile long offsetMs;

    private static void load(Context c) {
        SharedPreferences p = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        manual = p.getBoolean(KEY_MANUAL, false);
        offsetMs = p.getLong(KEY_OFFSET, 0L);
        loaded = true;
    }

    /** חייב להיקרא לפני השימוש הראשון (למשל מ-Application/BaseActivity/Receivers); בטוח לקרוא שוב. */
    public static void init(Context c) {
        if (!loaded) load(c);
    }

    public static boolean isManual(Context c) {
        init(c);
        return manual;
    }

    public static long nowMillis() {
        return System.currentTimeMillis() + (manual ? offsetMs : 0L);
    }

    public static Calendar now() {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(nowMillis());
        return cal;
    }

    /** ההיסט הנוכחי (מילישניות) בין זמן האפליקציה לשעון המכשיר; 0 בשעון רגיל. */
    public static long offsetMillis() {
        return manual ? offsetMs : 0L;
    }

    /**
     * ממיר רגע בזמן האפליקציה לרגע אמיתי לפי שעון המכשיר (appMillis פחות ההיסט) - חובה לפני
     * שמוסרים זמן ל-AlarmManager, שעובד תמיד לפי שעון המכשיר האמיתי.
     */
    public static long toRealMillis(long appMillis) {
        return appMillis - offsetMillis();
    }

    /** מעבר למצב לפי המכשיר. */
    public static void useDeviceClock(Context c) {
        c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MANUAL, false).putLong(KEY_OFFSET, 0L).apply();
        load(c);
    }

    /** מעבר למצב ידני: "עכשיו" הוא התאריך והשעה שניתנו (בשעון המקומי של המכשיר). */
    public static void setManualNow(Context c, Calendar desired) {
        long offset = desired.getTimeInMillis() - System.currentTimeMillis();
        c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MANUAL, true).putLong(KEY_OFFSET, offset).apply();
        load(c);
    }

    private AppClock() { }
}
