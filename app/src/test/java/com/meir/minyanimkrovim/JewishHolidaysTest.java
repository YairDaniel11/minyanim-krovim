package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;
import java.util.GregorianCalendar;

/** בדיקות ללוח העברי והחגים (לישראל). התאריכים נבדקו מול לוחות ידועים. */
public class JewishHolidaysTest {

    private static Calendar cal(int y, int m, int d) {
        return new GregorianCalendar(y, m - 1, d);
    }

    private static JewishHolidays.Info at(int y, int m, int d) {
        return JewishHolidays.describe(cal(y, m, d));
    }

    private static void assertDate(int y, int m, int d, long hy, int hm, int hd) {
        long[] h = JewishHolidays.hebrewDate(cal(y, m, d));
        assertEquals(hy, h[0]);
        assertEquals(hm, h[1]);
        assertEquals(hd, h[2]);
    }

    @Test public void conversion_knownDates() {
        assertDate(2026, 9, 12, 5787, 7, 1);   // ראש השנה תשפ"ז
        assertDate(2026, 9, 21, 5787, 7, 10);  // יום כיפור תשפ"ז
        assertDate(2027, 4, 22, 5787, 1, 15);  // פסח תשפ"ז (5787 מעוברת)
        assertDate(2025, 9, 23, 5786, 7, 1);
        assertDate(2025, 4, 13, 5785, 1, 15);
        assertDate(2025, 6, 2, 5785, 3, 6);    // שבועות תשפ"ה
        assertDate(2024, 10, 3, 5785, 7, 1);
    }

    @Test public void leapYears() {
        assertTrue(JewishHolidays.isHebrewLeap(5784));
        assertTrue(JewishHolidays.isHebrewLeap(5787));
        assertTrue(!JewishHolidays.isHebrewLeap(5785));
        assertTrue(!JewishHolidays.isHebrewLeap(5786));
    }

    @Test public void roshHashanaAndErev() {
        assertEquals(JewishHolidays.Kind.ERAV_CHAG, at(2026, 9, 11).kind);
        assertEquals("ערב ראש השנה", at(2026, 9, 11).name);
        assertEquals(JewishHolidays.Kind.CHAG, at(2026, 9, 12).kind);
        assertEquals("ראש השנה", at(2026, 9, 12).name);
        assertEquals(JewishHolidays.Kind.CHAG, at(2026, 9, 13).kind); // יום שני של ר"ה
    }

    @Test public void yomKippur() {
        assertEquals(JewishHolidays.Kind.ERAV_CHAG, at(2026, 9, 20).kind);
        assertEquals(JewishHolidays.Kind.CHAG, at(2026, 9, 21).kind);
        assertEquals("יום כיפור", at(2026, 9, 21).name);
    }

    @Test public void sukkotInIsrael() {
        // 15 תשרי תשפ"ז = 26.9.2026; שמיני עצרת (22) = 3.10.2026
        assertEquals(JewishHolidays.Kind.ERAV_CHAG, at(2026, 9, 25).kind);
        assertEquals(JewishHolidays.Kind.CHAG, at(2026, 9, 26).kind);
        assertEquals(JewishHolidays.Kind.CHOL_HAMOED, at(2026, 9, 27).kind);
        assertEquals("הושענא רבה", at(2026, 10, 2).name);
        assertEquals(JewishHolidays.Kind.CHAG, at(2026, 10, 3).kind);
        assertTrue(at(2026, 10, 3).name.contains("שמחת תורה"));
        // בישראל אין יום טוב שני: 23 תשרי רגיל
        assertEquals(JewishHolidays.Kind.NONE, at(2026, 10, 4).kind);
    }

    @Test public void pesach() {
        assertEquals(JewishHolidays.Kind.ERAV_CHAG, at(2027, 4, 21).kind);
        assertEquals("ערב פסח", at(2027, 4, 21).name);
        assertEquals(JewishHolidays.Kind.CHAG, at(2027, 4, 22).kind);
        assertEquals(JewishHolidays.Kind.CHOL_HAMOED, at(2027, 4, 24).kind);
        assertEquals(JewishHolidays.Kind.CHAG, at(2027, 4, 28).kind);
        assertEquals("שביעי של פסח", at(2027, 4, 28).name);
        assertEquals(JewishHolidays.Kind.NONE, at(2027, 4, 29).kind);
    }

    @Test public void shavuot() {
        assertEquals(JewishHolidays.Kind.ERAV_CHAG, at(2025, 6, 1).kind);
        assertEquals(JewishHolidays.Kind.CHAG, at(2025, 6, 2).kind);
        assertEquals(JewishHolidays.Kind.NONE, at(2025, 6, 3).kind);
    }

    @Test public void purim() {
        assertEquals(JewishHolidays.Kind.PURIM, at(2025, 3, 14).kind);  // שנה פשוטה
        assertEquals(JewishHolidays.Kind.PURIM, at(2027, 3, 23).kind);  // שנה מעוברת: אדר ב'
    }

    @Test public void bannerOnlyWhenNeeded() {
        String b = JewishHolidays.bannerText(cal(2027, 4, 21));
        assertNotNull(b);
        assertTrue(b.contains("ערב פסח"));
        assertNull(JewishHolidays.bannerText(cal(2026, 12, 2))); // חול רגיל
        assertNull(JewishHolidays.bannerText(cal(2026, 9, 14))); // 3 תשרי: צום גדליה - בלי באנר (נבדק בנפרד)
    }

    @Test public void fastGedaliaNoBanner() {
        // 3 תשרי תשפ"ז = 14.9.2026 (יום שני)
        assertEquals(JewishHolidays.Kind.FAST, at(2026, 9, 14).kind);
    }

    @Test public void ordinaryDay() {
        assertEquals(JewishHolidays.Kind.NONE, at(2026, 12, 2).kind); // 22 כסלו
    }

    @Test public void chanukaAndRoshChodesh() {
        // 25 כסלו תשפ"ז = 5.12.2026
        assertEquals(JewishHolidays.Kind.CHANUKA, at(2026, 12, 5).kind);
        assertEquals(JewishHolidays.Kind.NONE, at(2026, 12, 4).kind);
    }
}
