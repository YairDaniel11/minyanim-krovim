package com.meir.minyanimkrovim;

import android.content.Context;

/** הגדרה "יש חיבור לאינטרנט": כשכבויה - האפליקציה לא תבצע שום פעולת רשת (עדכונים, הוראות הליכה, חיפוש ברשת). */
public final class NetPrefs {
    private NetPrefs() { }

    private static final String PREFS = "net_prefs";
    private static final String KEY_ONLINE = "online";

    public static boolean isOnline(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ONLINE, true);
    }

    public static void setOnline(Context c, boolean v) {
        c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ONLINE, v).apply();
    }
}
