package com.meir.minyanimkrovim;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * receiver סטטי - שידורים מוגנים מגיעים גם אם האפליקציה לא רצה ברקע:
 * אתחול, עדכון האפליקציה (האזעקות נמחקות בעדכון), שינוי שעה/אזור זמן.
 */
public class BootReceiver extends BroadcastReceiver {
    /** AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED (API 31) - כמחרוזת כדי לא לדרוש API חדש בקומפילציה. */
    static final String ACTION_EXACT_ALARM_PERM_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED";

    @Override
    public void onReceive(final Context context, Intent intent) {
        final String action = intent.getAction();
        if (action == null) return;
        final boolean full = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        final boolean timeChange = Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action);
        // Android 12+: המשתמש אישר/ביטל "אזעקות מדויקות" - האזעקות שנקבעו כלא-מדויקות (או בוטלו) מתוזמנות מחדש
        final boolean exactPermChange = ACTION_EXACT_ALARM_PERM_CHANGED.equals(action);
        if (!full && !timeChange && !exactPermChange) return;

        final PendingResult pending = goAsync(); // חישוב זמנים עלול לקחת זמן - לא על ה-main thread
        final Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AppClock.init(app);
                    AlarmScheduler.rescheduleAllFromPrefs(app);
                    // תזכורות "צא מהבית": עתידיות מתוזמנות מחדש; איחור עד 10 דקות נורה מיד, מעבר לכך מדלגים
                    ReminderStore.rescheduleAll(app);
                    // הווידג'ט מטפל בעצמו ב-TIME_SET/TIMEZONE_CHANGED (בלי לולאה) - כאן רק אחרי אתחול/עדכון
                    if (full || exactPermChange) MinyanWidgetProvider.reschedule(app);
                    // העדכון הותקן: קובץ ה-APK שהורד מתוך האפליקציה כבר לא נחוץ
                    if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) ApkUpdater.clean(app);
                } catch (Exception ignored) {
                } finally {
                    if (pending != null) pending.finish();
                }
            }
        }).start();
    }
}
