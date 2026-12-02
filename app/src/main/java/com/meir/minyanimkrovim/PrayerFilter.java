package com.meir.minyanimkrovim;

/** לוגיקה טהורה (בלי Android) של סינון "קרובה" במסך הראשי - ניתנת לבדיקה ב-JUnit. */
final class PrayerFilter {

    /** ברירת מחדל כשאין קואורדינטות: חצות היום 12:00. */
    static final int DEFAULT_HALF_DAY = 12 * 60;
    /** ברירת מחדל כשאין קואורדינטות: שקיעה 18:00. */
    static final int DEFAULT_SUNSET = 18 * 60;

    private PrayerFilter() { }

    /**
     * סוג התפילה הרלוונטי עכשיו: עד חצות היום - שחרית; מחצות היום עד השקיעה - מנחה;
     * מהשקיעה (כולל) עד חצות הלילה - ערבית.
     */
    static String nearestType(int minutesNow, int halfDayMin, int sunsetMin) {
        if (minutesNow < halfDayMin) return "shacharit";
        if (minutesNow < sunsetMin) return "mincha";
        return "arvit";
    }
}
