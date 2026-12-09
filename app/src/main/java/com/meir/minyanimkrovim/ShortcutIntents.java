package com.meir.minyanimkrovim;

import android.content.Intent;

/**
 * חוזה קיצור הדרך באייקון האפליקציה (לחיצה ארוכה, Android 7.1+ / API 25; ב-API נמוך מתעלמים ממנו).
 *
 * <p>הקיצור הסטטי "המניין הקרוב" מוגדר ב-res/xml/shortcuts.xml ומפעיל את MainActivity עם
 * הפעולה {@link #ACTION_NEXT_MINYAN}.
 *
 * <p><b>מה MainActivity צריכה לממש (עדיין לא מחובר - סוכן אחר מחבר):</b>
 * <ol>
 *   <li>ב-onCreate (אחרי שהרשימה נטענה) וגם ב-onNewIntent (האקטיביטי כבר פתוח; לקרוא setIntent(intent))
 *       לבדוק {@code ShortcutIntents.isNextMinyan(getIntent())}.</li>
 *   <li>אם כן: לעבור ליום הנוכחי (לא יום שבוע שנבחר ידנית), לגלול למניין הקרוב ולהדגיש אותו,
 *       או לפתוח את גיליון הפרטים שלו. אם אין עוד מניינים היום - להישאר במצב הרגיל.</li>
 *   <li>לצרוך את הפעולה כדי שסיבוב מסך/חזרה לא יפעיל שוב:
 *       {@code ShortcutIntents.consume(getIntent())}.</li>
 * </ol>
 */
public final class ShortcutIntents {

    private ShortcutIntents() { }

    /** הפעולה שהקיצור שולח ל-MainActivity. */
    public static final String ACTION_NEXT_MINYAN = "com.meir.minyanimkrovim.action.NEXT_MINYAN";

    /** אופציונלי (int): חריץ המיקום השמור שיוצג (למשל מהעוזר הקולי: "המניין הקרוב - עבודה"). */
    public static final String EXTRA_PROFILE = "com.meir.minyanimkrovim.extra.PROFILE";

    /**
     * אופציונלי (boolean, ברירת מחדל true): לפתוח את גיליון הפרטים של המניין הקרוב.
     * false = רק המסך הראשי (היום, גלול למניין הקרוב) - למשל הכפתור "פתח במניינים קרובים" בעוזר הקולי.
     */
    public static final String EXTRA_SHEET = "com.meir.minyanimkrovim.extra.SHEET";

    /** האם ה-Intent מגיע מקיצור "המניין הקרוב" (null בטוח). */
    public static boolean isNextMinyan(Intent intent) {
        return intent != null && ACTION_NEXT_MINYAN.equals(intent.getAction());
    }

    /** מנקה את הפעולה מה-Intent אחרי הטיפול, כדי שלא תטופל פעמיים. */
    public static void consume(Intent intent) {
        if (intent != null && ACTION_NEXT_MINYAN.equals(intent.getAction())) {
            intent.setAction(Intent.ACTION_MAIN);
        }
    }
}
