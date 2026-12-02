package com.meir.minyanimkrovim;

import java.util.Calendar;

/**
 * לוח עברי וחגים - לישראל (יום טוב אחד; שמיני עצרת = שמחת תורה ב-22 בתשרי).
 * מחלקה טהורה: אין תלות ב-Android (חוץ מ-bannerText(Context, ...) שמשתמש רק ב-getString).
 *
 * ההמרה לפי האלגוריתם הסטנדרטי (דרשוביץ/ריינגולד): מספר ימים מצטבר מתחילת הלוח, חישוב
 * מולד ראש השנה כולל דחיות (ג"ט רד"ו, גט"רד, בט"ו תקפ"ט), שנה מעוברת לפי מחזור 19 שנה,
 * ואורך חשוון/כסלו לפי אורך השנה (חסרה/כסדרה/שלמה).
 *
 * הערה: ההתייחסות היא ליום האזרחי (לפי תאריך הלוח הגרגוריאני). בין השקיעה לחצות
 * האמיתי היום העברי כבר התחלף - לא מטופל (באנר "היום ערב חג" נשאר עד חצות).
 */
public class JewishHolidays {

    public enum Kind { NONE, ERAV_CHAG, CHAG, CHOL_HAMOED, ROSH_CHODESH, PURIM, CHANUKA, FAST }

    public static class Info {
        public final Kind kind;
        public final String name; // שם בעברית; "" כש-NONE
        Info(Kind kind, String name) { this.kind = kind; this.name = name; }
    }

    private static final Info NONE = new Info(Kind.NONE, "");

    /** תבנית ההודעה כשאין משאבים (לבדיקות); ב-Android משתמשים ב-R.string.data_banner_holiday. */
    public static final String BANNER_TEMPLATE =
            "היום %s – השעות המוצגות אינן בהכרח נכונות, יש לבדוק מול בית הכנסת";

    // ---- מספרי חודשים (כמו בלוח הסטנדרטי): ניסן=1 ... אלול=6, תשרי=7, חשוון=8, כסלו=9, טבת=10,
    // שבט=11, אדר (או אדר א')=12, אדר ב'=13 (בשנה מעוברת בלבד).
    private static final int NISAN = 1, SIVAN = 3, TAMMUZ = 4, AV = 5, ELUL = 6, TISHRI = 7,
            KISLEV = 9, TEVET = 10, ADAR = 12, ADAR2 = 13;

    private static final long HEBREW_EPOCH = -1373427L; // קבוע הלוח העברי (R.D.); נבדק מול תאריכים ידועים

    // ------------------------------------------------------------------ המרת לוח

    /** מספר ימים סידורי (R.D., 1 = 1.1.0001 גרגוריאני) לתאריך גרגוריאני. */
    static long fixedFromGregorian(int year, int month1to12, int day) {
        int[] cum = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};
        boolean leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
        long doy = cum[month1to12 - 1] + day + (leap && month1to12 > 2 ? 1 : 0);
        long y = year - 1;
        return 365L * y + y / 4 - y / 100 + y / 400 + doy;
    }

    static boolean isHebrewLeap(long year) {
        return ((7 * year + 1) % 19 + 19) % 19 < 7;
    }

    private static long elapsedDays(long year) {
        long months = (235 * year - 234) / 19;
        long parts = 12084 + 13753 * months;
        long day = months * 29 + parts / 25920;
        if ((3 * (day + 1)) % 7 < 3) day++;
        return day;
    }

    /** ה-R.D. של 1 בתשרי של השנה העברית. */
    static long newYear(long year) {
        long a = elapsedDays(year - 1), b = elapsedDays(year), c = elapsedDays(year + 1);
        long corr = (c - b == 356) ? 2 : ((b - a == 382) ? 1 : 0);
        return HEBREW_EPOCH + b + corr;
    }

    static int daysInHebrewYear(long year) {
        return (int) (newYear(year + 1) - newYear(year));
    }

    static int daysInMonth(long year, int month) {
        int len = daysInHebrewYear(year);
        switch (month) {
            case 8: return (len % 10 == 5) ? 30 : 29;   // חשוון (שלמה = 30)
            case 9: return (len % 10 == 3) ? 29 : 30;   // כסלו (חסרה = 29)
            case 10: return 29;
            case 11: return 30;
            case 12: return isHebrewLeap(year) ? 30 : 29; // אדר א' = 30, אדר רגיל = 29
            case 13: return 29;
            case 1: return 30;
            case 2: return 29;
            case 3: return 30;
            case 4: return 29;
            case 5: return 30;
            case 6: return 29;
            default: return 30; // תשרי
        }
    }

    /** תאריך עברי: {שנה, חודש (לפי המספור שלמעלה), יום}. */
    static long[] toHebrew(long fixed) {
        long y = (long) ((fixed - HEBREW_EPOCH) / 365.2468) + 1;
        while (newYear(y) > fixed) y--;
        while (newYear(y + 1) <= fixed) y++;
        long r = fixed - newYear(y);
        int[] order = isHebrewLeap(y)
                ? new int[]{7, 8, 9, 10, 11, 12, 13, 1, 2, 3, 4, 5, 6}
                : new int[]{7, 8, 9, 10, 11, 12, 1, 2, 3, 4, 5, 6};
        for (int m : order) {
            int len = daysInMonth(y, m);
            if (r < len) return new long[]{y, m, r + 1};
            r -= len;
        }
        return new long[]{y, ELUL, 29};
    }

    /** התאריך העברי של Calendar (לפי יום/חודש/שנה מקומיים) - {שנה, חודש, יום}. */
    public static long[] hebrewDate(Calendar cal) {
        return toHebrew(fixedFromGregorian(cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)));
    }

    // ------------------------------------------------------------------ חגים

    /** מה היום (לפי תאריך Calendar) - סוג ושם בעברית. אף פעם לא null. */
    public static Info describe(Calendar cal) {
        long fixed = fixedFromGregorian(cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
        long[] h = toHebrew(fixed);
        long year = h[0];
        int m = (int) h[1], d = (int) h[2];
        boolean leap = isHebrewLeap(year);
        // יום בשבוע: R.D. 1 (1.1.0001) = יום שני; fixed % 7: 0 = ראשון
        int dow = (int) (((fixed % 7) + 7) % 7); // 0=ראשון ... 6=שבת

        // תשרי
        if (m == TISHRI) {
            if (d == 1 || d == 2) return new Info(Kind.CHAG, "ראש השנה");
            if (d == 3 && dow != 6 || d == 4 && dow == 0) return new Info(Kind.FAST, "צום גדליה");
            if (d == 9) return new Info(Kind.ERAV_CHAG, "ערב יום כיפור");
            if (d == 10) return new Info(Kind.CHAG, "יום כיפור");
            if (d == 14) return new Info(Kind.ERAV_CHAG, "ערב סוכות");
            if (d == 15) return new Info(Kind.CHAG, "סוכות");
            if (d == 21) return new Info(Kind.CHOL_HAMOED, "הושענא רבה");
            if (d >= 16 && d <= 20) return new Info(Kind.CHOL_HAMOED, "חול המועד סוכות");
            if (d == 22) return new Info(Kind.CHAG, "שמיני עצרת ושמחת תורה");
        }
        // ערב ראש השנה: 29 באלול
        if (m == ELUL && d == 29) return new Info(Kind.ERAV_CHAG, "ערב ראש השנה");

        // חנוכה: 25 כסלו + 7 ימים
        if (m == KISLEV && d >= 25) return new Info(Kind.CHANUKA, "חנוכה");
        if (m == TEVET) {
            int kislevLen = daysInMonth(year, KISLEV);
            int lastDay = (kislevLen == 30) ? 2 : 3;
            if (d <= lastDay) return new Info(Kind.CHANUKA, "חנוכה");
            if (d == 10) return new Info(Kind.FAST, "עשרה בטבת");
        }

        // פורים וצום אסתר (אדר, או אדר ב' בשנה מעוברת)
        int purimMonth = leap ? ADAR2 : ADAR;
        if (m == purimMonth) {
            if (d == 14) return new Info(Kind.PURIM, "פורים");
            if (d == 13 && dow != 6) return new Info(Kind.FAST, "תענית אסתר");
            if (d == 11 && dow == 4) return new Info(Kind.FAST, "תענית אסתר"); // י"ג חל בשבת
        }

        // פסח
        if (m == NISAN) {
            if (d == 14) return new Info(Kind.ERAV_CHAG, "ערב פסח");
            if (d == 15) return new Info(Kind.CHAG, "פסח");
            if (d >= 16 && d <= 20) return new Info(Kind.CHOL_HAMOED, "חול המועד פסח");
            if (d == 21) return new Info(Kind.CHAG, "שביעי של פסח");
        }
        // שבועות
        if (m == SIVAN) {
            if (d == 5) return new Info(Kind.ERAV_CHAG, "ערב שבועות");
            if (d == 6) return new Info(Kind.CHAG, "שבועות");
        }
        // צומות הקיץ
        if (m == TAMMUZ && ((d == 17 && dow != 6) || (d == 18 && dow == 0))) {
            return new Info(Kind.FAST, "שבעה עשר בתמוז");
        }
        if (m == AV && ((d == 9 && dow != 6) || (d == 10 && dow == 0))) {
            return new Info(Kind.FAST, "תשעה באב");
        }

        // ראש חודש: א' בחודש (חוץ מתשרי) ו-ל' בחודש מלא
        if (d == 30) return new Info(Kind.ROSH_CHODESH, "ראש חודש");
        if (d == 1 && m != TISHRI) return new Info(Kind.ROSH_CHODESH, "ראש חודש");
        return NONE;
    }

    /** האם יש להציג באנר "השעות אינן בהכרח נכונות": ערב חג, חג, חול המועד, פורים. */
    public static boolean needsBanner(Info info) {
        return info.kind == Kind.ERAV_CHAG || info.kind == Kind.CHAG
                || info.kind == Kind.CHOL_HAMOED || info.kind == Kind.PURIM;
    }

    /** הודעת באנר בעברית (בלי Context - לבדיקות/שימוש טהור); null בחול רגיל, ר"ח, חנוכה וצומות. */
    public static String bannerText(Calendar cal) {
        Info info = describe(cal);
        if (!needsBanner(info)) return null;
        return String.format(java.util.Locale.US, BANNER_TEMPLATE, info.name);
    }

    /** כמו bannerText(Calendar) אבל הטקסט ממשאב המחרוזות (R.string.data_banner_holiday). */
    public static String bannerText(android.content.Context ctx, Calendar cal) {
        Info info = describe(cal);
        if (!needsBanner(info)) return null;
        return ctx.getString(R.string.data_banner_holiday, info.name);
    }
}
