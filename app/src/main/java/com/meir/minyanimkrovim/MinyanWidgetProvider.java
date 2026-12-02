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
 * ווידג'ט מסך בית קטן: שורה 1 - המניין הקרוב (בית כנסת, תפילה, שעה, "עוד X דקות" באדום);
 * שורה 2 - הזמן הקרוב ביותר מזמני היום שעוד לא עבר. RemoteViews בלבד (תואם API 19).
 *
 * רענון: updatePeriodMillis=0, ובמקומו AlarmManager פנימי (חד-פעמי שמתחדש בכל עדכון) -
 * כל ~5 דקות, או מוקדם יותר אם מניין מתחיל לפני כן. בכוונה לא-מדויק ובלי WAKEUP (חיסכון בסוללה).
 */
public class MinyanWidgetProvider extends AppWidgetProvider {

    static final String ACTION_REFRESH = "com.meir.minyanimkrovim.WIDGET_REFRESH";
    private static final long REFRESH_INTERVAL_MS = 5 * 60 * 1000L;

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
                    MinyanWidgetProvider.super.onReceive(context, intent); // APPWIDGET_* -> onUpdate/onDisabled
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
        cancelAlarm(context);
    }

    /** נקרא גם מ-BootReceiver: אחרי אתחול ה-alarm נעלם. */
    public static void reschedule(Context context) {
        updateAll(context);
    }

    static void updateAll(Context context) {
        Context app = context.getApplicationContext();
        AppWidgetManager mgr = AppWidgetManager.getInstance(app);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(app, MinyanWidgetProvider.class));
        if (ids == null || ids.length == 0) {
            cancelAlarm(app);
            return;
        }
        long nextMinyanStartMillis = -1;
        RemoteViews rv = new RemoteViews(app.getPackageName(), R.layout.widget_minyan);
        try {
            AppClock.init(app);
            nextMinyanStartMillis = fill(app, rv);
        } catch (Exception e) {
            rv.setTextViewText(R.id.widget_minyan, app.getString(R.string.widget_empty_no_data));
            rv.setTextViewText(R.id.widget_countdown, "");
            rv.setViewVisibility(R.id.widget_zman, View.GONE);
        }
        Intent open = new Intent(app, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? 0x04000000 : 0);
        rv.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(app, 0, open, flags));
        mgr.updateAppWidget(ids, rv);
        scheduleNext(app, nextMinyanStartMillis);
    }

    /** ממלא את התצוגה; מחזיר את רגע תחילת המניין הבא (זמן AppClock) או -1. */
    private static long fill(Context ctx, RemoteViews rv) throws Exception {
        rv.setViewVisibility(R.id.widget_zman, View.GONE);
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
        List<MinyanEntry> all = MinyanDataStore.loadAll(ctx);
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

        // הזמן הקרוב מזמני היום (דורש מיקום)
        LocationPrefs.Coords coords = LocationPrefs.getEffectiveCoords(ctx);
        if (coords != null) {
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
                break;
            }
        }
        return startMillis;
    }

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
