package com.meir.minyanimkrovim;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;

import java.util.Calendar;
import java.util.List;

/**
 * בסיס משותף לכל סוגי הווידג'טים: משולב (מניין + זמן), מניין בלבד, זמן בלבד.
 * RemoteViews בלבד (תואם API 19).
 *
 * רענון: updatePeriodMillis=0, ובמקומו AlarmManager פנימי אחד לכל הסוגים (חד-פעמי שמתחדש בכל עדכון) -
 * כל ~5 דקות, או מוקדם יותר אם מניין מתחיל לפני כן. בכוונה לא-מדויק ובלי WAKEUP (חיסכון בסוללה).
 * ה-alarm מתבטל רק כשאין אף ווידג'ט מאף סוג.
 */
public abstract class BaseWidgetProvider extends AppWidgetProvider {

    static final String ACTION_REFRESH = "com.meir.minyanimkrovim.WIDGET_REFRESH";
    private static final long REFRESH_INTERVAL_MS = 5 * 60 * 1000L;

    private static final int KIND_COMBINED = 0, KIND_MINYAN = 1, KIND_ZMAN = 2;

    /** כל סוגי הווידג'טים; האינדקס = סוג התצוגה (KIND_*). */
    private static final Class<?>[] PROVIDERS = {
            MinyanWidgetProvider.class, MinyanOnlyWidgetProvider.class, ZmanOnlyWidgetProvider.class
    };

    /** זמני היום הרלוונטיים לווידג'ט, לפי סדר היום. */
    private static final String[] ZMAN_KEYS = {
            "alot161", "netz", "shemaGra", "chatzot", "minchaGedola", "plag", "shkia", "tzeit85"
    };

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        updateAll(context);
    }

    @Override
    public void onReceive(final Context context, final Intent intent) {
        // עבודה כבדה (פענוח JSON) - בחוט רקע עם goAsync, לא על ה-main thread
        final PendingResult pending = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BaseWidgetProvider.super.onReceive(context, intent); // APPWIDGET_* -> onUpdate/onDisabled
                    String a = intent.getAction();
                    if (ACTION_REFRESH.equals(a)
                            || Intent.ACTION_TIME_CHANGED.equals(a)
                            || Intent.ACTION_TIMEZONE_CHANGED.equals(a)) {
                        updateAll(context);
                    }
                } catch (Exception ignored) {
                } finally {
                    if (pending != null) pending.finish();
                }
            }
        }).start();
    }

    @Override
    public void onDisabled(Context context) {
        // סוג אחד התרוקן - updateAll מבטל את ה-alarm רק אם אין ווידג'טים משום סוג
        updateAll(context);
    }

    /** נקרא גם מ-BootReceiver/הגדרות: מרענן את כל סוגי הווידג'טים ומתזמן מחדש. */
    public static void reschedule(Context context) {
        updateAll(context);
    }

    static void updateAll(Context context) {
        Context app = context.getApplicationContext();
        AppWidgetManager mgr = AppWidgetManager.getInstance(app);
        int[][] ids = new int[PROVIDERS.length][];
        boolean any = false;
        for (int k = 0; k < PROVIDERS.length; k++) {
            ids[k] = mgr.getAppWidgetIds(new ComponentName(app, PROVIDERS[k]));
            if (ids[k] != null && ids[k].length > 0) any = true;
        }
        if (!any) {
            cancelAlarm(app);
            return;
        }
        try {
            AppClock.init(app);
        } catch (Exception ignored) {
        }
        long nextStart = -1;
        for (int k = 0; k < PROVIDERS.length; k++) {
            if (ids[k] == null || ids[k].length == 0) continue;
            RemoteViews rv = new RemoteViews(app.getPackageName(), layoutFor(k));
            try {
                long s = fill(app, rv, k);
                if (s > 0 && (nextStart < 0 || s < nextStart)) nextStart = s;
            } catch (Exception e) {
                rv.setTextViewText(k == KIND_ZMAN ? R.id.widget_zman : R.id.widget_minyan,
                        app.getString(R.string.widget_empty_no_data));
                if (k != KIND_ZMAN) rv.setTextViewText(R.id.widget_countdown, "");
                if (k == KIND_COMBINED) rv.setViewVisibility(R.id.widget_zman, View.GONE);
            }
            Intent open = new Intent(app, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? 0x04000000 : 0);
            rv.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(app, 0, open, flags));
            mgr.updateAppWidget(ids[k], rv);
        }
        scheduleNext(app, nextStart);
    }

    private static int layoutFor(int kind) {
        return kind == KIND_MINYAN ? R.layout.widget_minyan_only
                : kind == KIND_ZMAN ? R.layout.widget_zman_only
                : R.layout.widget_minyan;
    }

    /** ממלא את התצוגה לפי הסוג; מחזיר את רגע תחילת המניין הבא (זמן AppClock) או -1. */
    private static long fill(Context ctx, RemoteViews rv, int kind) {
        long start = -1;
        if (kind != KIND_ZMAN) start = fillMinyan(ctx, rv);
        if (kind == KIND_COMBINED) fillZman(ctx, rv, false);
        else if (kind == KIND_ZMAN) fillZman(ctx, rv, true);
        return start;
    }

    /** שורת המניין הקרוב + ספירה לאחור (widget_minyan, widget_countdown). */
    private static long fillMinyan(Context ctx, RemoteViews rv) {
        rv.setTextViewText(R.id.widget_countdown, "");

        if (MinyanDataStore.needsAreaSelection(ctx)) {
            rv.setTextViewText(R.id.widget_minyan, ctx.getString(R.string.widget_empty_no_area));
            return -1;
        }
        if (!MinyanDataStore.hasData(ctx)) {
            rv.setTextViewText(R.id.widget_minyan, ctx.getString(R.string.widget_empty_no_data));
            return -1;
        }

        // אותה לוגיקה כמו MainActivity.refresh (אבל עם AppClock)
        Calendar now = AppClock.now();
        int nowMinutes = MinyanDataStore.currentMinutesOfDay(now);
        List<MinyanEntry> all;
        try {
            all = MinyanDataStore.loadAll(ctx);
        } catch (Exception e) {
            // קובץ פגום/לא נקרא - מציגים "אין נתונים" ולא קורסים
            rv.setTextViewText(R.id.widget_minyan, ctx.getString(R.string.widget_empty_no_data));
            return -1;
        }
        List<MinyanEntry> today = MinyanDataStore.filterAndSortForToday(all,
                MinyanDataStore.dayTypeForDayOfWeek(now.get(Calendar.DAY_OF_WEEK)));
        MinyanEntry next = MinyanDataStore.findNext(today, nowMinutes);

        long startMillis = -1;
        if (next == null) {
            rv.setTextViewText(R.id.widget_minyan, ctx.getString(R.string.widget_no_more_minyan));
        } else {
            rv.setTextViewText(R.id.widget_minyan, ctx.getString(R.string.widget_minyan_row,
                    next.shulName, next.prayerLabel(ctx), next.timeLabel()));
            int diff = next.minutesOfDay - nowMinutes;
            rv.setTextViewText(R.id.widget_countdown, diff <= 0
                    ? ctx.getString(R.string.widget_now)
                    : diff < 60
                    ? ctx.getString(R.string.widget_in_minutes, diff)
                    : ctx.getString(R.string.widget_in_hours, diff / 60, diff % 60));
            Calendar start = (Calendar) now.clone();
            start.set(Calendar.HOUR_OF_DAY, next.minutesOfDay / 60);
            start.set(Calendar.MINUTE, next.minutesOfDay % 60);
            start.set(Calendar.SECOND, 0);
            start.set(Calendar.MILLISECOND, 0);
            startMillis = start.getTimeInMillis();
        }
        return startMillis;
    }

    /**
     * שורת הזמן הקרוב מזמני היום (widget_zman, דורש מיקום).
     * standalone=false (משולב): אין מה להציג -> הסתרה. standalone=true: מציג הודעה.
     */
    private static void fillZman(Context ctx, RemoteViews rv, boolean standalone) {
        rv.setViewVisibility(R.id.widget_zman, View.GONE);
        int msgRes = R.string.widget_zman_no_location;
        LocationPrefs.Coords coords = LocationPrefs.getEffectiveCoords(ctx);
        if (coords != null) {
            msgRes = R.string.widget_zman_none_left;
            Calendar now = AppClock.now();
            int nowMinutes = MinyanDataStore.currentMinutesOfDay(now);
            SunTimes.Zmanim z = SunTimes.computeZmanim(coords.lat, coords.lon, now);
            for (String key : z.valid ? ZMAN_KEYS : new String[0]) {
                int m = ZmanimList.minutes(z, key);
                if (m < 0 || m < nowMinutes) continue;
                int diff = m - nowMinutes;
                String in = diff < 60
                        ? ctx.getString(R.string.widget_zman_in_minutes, diff)
                        : ctx.getString(R.string.widget_zman_in_hours, diff / 60, diff % 60);
                String clock = String.format(java.util.Locale.US, "%02d:%02d", (m / 60) % 24, m % 60);
                rv.setTextViewText(R.id.widget_zman, ctx.getString(R.string.widget_zman_row,
                        ctx.getString(ZmanimList.labelRes(key)), clock, in));
                rv.setViewVisibility(R.id.widget_zman, View.VISIBLE);
                return;
            }
        }
        if (standalone) {
            rv.setTextViewText(R.id.widget_zman, ctx.getString(msgRes));
            rv.setViewVisibility(R.id.widget_zman, View.VISIBLE);
        }
    }

    /** broadcast יחיד לכל הסוגים (מופנה ל-MinyanWidgetProvider; ה-onReceive משותף ומרענן את כולם). */
    private static PendingIntent refreshIntent(Context ctx) {
        Intent i = new Intent(ctx, MinyanWidgetProvider.class).setAction(ACTION_REFRESH);
        return PendingIntent.getBroadcast(ctx, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? 0x04000000 : 0));
    }

    /** alarm חד-פעמי לא-מדויק: עוד ~5 דקות, או בתחילת המניין הבא אם הוא קרוב יותר. */
    private static void scheduleNext(Context ctx, long nextMinyanStartAppMillis) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long real = System.currentTimeMillis();
        long at = real + REFRESH_INTERVAL_MS;
        if (nextMinyanStartAppMillis > 0) {
            long startReal = AppClock.toRealMillis(nextMinyanStartAppMillis);
            if (startReal > real && startReal < at) at = startReal + 1000;
        }
        am.set(AlarmManager.RTC, at, refreshIntent(ctx)); // לא-מדויק ולא RTC_WAKEUP (חיסכון בסוללה)
    }

    private static void cancelAlarm(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(refreshIntent(ctx));
    }
}
