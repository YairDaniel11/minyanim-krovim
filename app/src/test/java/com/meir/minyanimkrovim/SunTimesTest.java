package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.TimeZone;

/**
 * בדיקות SunTimes/ZmanimList. הערכים "הידועים" הם קירוב מהזיכרון (לא נלקחו ישירות מ-Hebcal),
 * ולכן הסבילות בהם רחבה (5 דקות); בנוסף יש בדיקות רגרסיה צרות (דקה) על ערכי האלגוריתם עצמו,
 * ובדיקות תכונות (סדר הזמנים, מונוטוניות עונתית) שאינן תלויות בערך מדויק.
 */
public class SunTimesTest {

    private static final double JLM_LAT = 31.778, JLM_LON = 35.235;
    private static final double BB_LAT = 32.084, BB_LON = 34.834;

    private static Calendar day(int y, int m, int d) {
        Calendar c = new GregorianCalendar(TimeZone.getTimeZone("Asia/Jerusalem"));
        c.clear();
        c.set(y, m - 1, d, 10, 0, 0);
        return c;
    }

    private static int hm(int h, int m) { return h * 60 + m; }

    // ------------------------------------------------------------------ ערכים

    @Test
    public void jerusalemSunsetWinterSolsticeNearKnownValue() {
        // שקיעה בירושלים ב-21.12 היא בערך 16:38-16:40
        SunTimes.Result r = SunTimes.compute(JLM_LAT, JLM_LON, day(2024, 12, 21));
        assertTrue(r.valid);
        assertEquals(hm(16, 39), r.sunsetMinutes, 5);
    }

    @Test
    public void jerusalemSunsetSummerSolsticeNearKnownValue() {
        // שעון קיץ (UTC+3): שקיעה בירושלים ב-21.6 היא בערך 19:48-19:51
        SunTimes.Result r = SunTimes.compute(JLM_LAT, JLM_LON, day(2024, 6, 21));
        assertEquals(hm(19, 49), r.sunsetMinutes, 5);
    }

    @Test
    public void regressionValuesOfCurrentAlgorithm() {
        // ערכים שחושבו מהאלגוריתם עצמו (NOAA) - מגינים מפני שינוי לא מכוון בחישוב
        SunTimes.Result jlm = SunTimes.compute(JLM_LAT, JLM_LON, day(2024, 12, 21));
        assertEquals(hm(16, 40), jlm.sunsetMinutes, 1);
        assertEquals(hm(6, 35), jlm.sunriseMinutes, 1);
        SunTimes.Result bb = SunTimes.compute(BB_LAT, BB_LON, day(2024, 12, 21));
        assertEquals(hm(16, 40), bb.sunsetMinutes, 1);
        SunTimes.Result bbSummer = SunTimes.compute(BB_LAT, BB_LON, day(2024, 6, 21));
        assertEquals(hm(19, 50), bbSummer.sunsetMinutes, 1);
    }

    @Test
    public void daylightSavingOffsetIsAppliedAroundSwitch() {
        // 2025: מעבר לשעון קיץ ב-28.3 - השקיעה בשעון המקומי קופצת בכשעה
        SunTimes.Result before = SunTimes.compute(JLM_LAT, JLM_LON, day(2025, 3, 27));
        SunTimes.Result after = SunTimes.compute(JLM_LAT, JLM_LON, day(2025, 3, 29));
        int diff = after.sunsetMinutes - before.sunsetMinutes;
        assertTrue("diff=" + diff, diff >= 58 && diff <= 65);
    }

    // ------------------------------------------------------------------ תכונות

    @Test
    public void summerDayIsLongerThanWinterDay() {
        SunTimes.Result w = SunTimes.compute(JLM_LAT, JLM_LON, day(2024, 12, 21));
        SunTimes.Result s = SunTimes.compute(JLM_LAT, JLM_LON, day(2024, 6, 21));
        int winter = w.sunsetMinutes - w.sunriseMinutes;
        int summer = s.sunsetMinutes - s.sunriseMinutes;
        assertTrue(summer > winter + 180); // כ-14.2 מול כ-10 שעות
    }

    @Test
    public void easternPlaceSeesSunsetEarlierThanWesternSameLatitude() {
        SunTimes.Result east = SunTimes.compute(32.0, 35.5, day(2024, 12, 21));
        SunTimes.Result west = SunTimes.compute(32.0, 34.5, day(2024, 12, 21));
        assertTrue(east.sunsetMinutes < west.sunsetMinutes);
    }

    private static void assertOrderedZmanim(SunTimes.Zmanim z) {
        assertTrue(z.valid);
        assertTrue("alot161<netz", z.alotHashachar < z.netzHachama);
        assertTrue("alot72<netz", z.alot72 < z.netzHachama);
        assertTrue("netz<shemaGra", z.netzHachama < z.sofZmanShemaGra);
        assertTrue("shemaMga<shemaGra", z.sofZmanShemaMga < z.sofZmanShemaGra);
        assertTrue("shemaGra<tefilaGra", z.sofZmanShemaGra < z.sofZmanTefilaGra);
        assertTrue("tefilaMga<tefilaGra", z.sofZmanTefilaMga < z.sofZmanTefilaGra);
        assertTrue("tefilaGra<chatzot", z.sofZmanTefilaGra < z.chatzotHayom);
        assertTrue("chatzot<minchaGedola", z.chatzotHayom < z.minchaGedola);
        assertTrue("minchaGedola<minchaKetana", z.minchaGedola < z.minchaKetana);
        assertTrue("minchaKetana<plag", z.minchaKetana < z.plagHamincha);
        assertTrue("plag<shkia", z.plagHamincha < z.shkiatHachama);
        assertTrue("shkia<tzeit", z.shkiatHachama < z.tzeitHakochavim);
        assertTrue("tzeit<tzeitRt", z.tzeitHakochavim < z.tzeitRt72);
    }

    @Test
    public void zmanimAreInOrderThroughTheYear() {
        int[][] dates = {{2024, 1, 15}, {2024, 3, 20}, {2024, 6, 21}, {2024, 9, 22}, {2024, 12, 21}, {2026, 12, 2}};
        for (int[] d : dates) {
            assertOrderedZmanim(SunTimes.computeZmanim(JLM_LAT, JLM_LON, day(d[0], d[1], d[2])));
            assertOrderedZmanim(SunTimes.computeZmanim(BB_LAT, BB_LON, day(d[0], d[1], d[2])));
        }
    }

    @Test
    public void chatzotIsMidwayBetweenNetzAndShkia() {
        SunTimes.Zmanim z = SunTimes.computeZmanim(JLM_LAT, JLM_LON, day(2024, 12, 21));
        assertEquals((z.netzHachama + z.shkiatHachama) / 2.0, z.chatzotHayom, 1.0);
    }

    @Test
    public void computeAndComputeZmanimAgree() {
        Calendar d = day(2024, 12, 21);
        SunTimes.Result r = SunTimes.compute(JLM_LAT, JLM_LON, d);
        SunTimes.Zmanim z = SunTimes.computeZmanim(JLM_LAT, JLM_LON, d);
        assertEquals(r.sunriseMinutes, z.netzHachama);
        assertEquals(r.sunsetMinutes, z.shkiatHachama);
    }

    @Test
    public void polarNightIsInvalid() {
        Calendar d = day(2024, 12, 21);
        assertFalse(SunTimes.compute(85, 0, d).valid);
        assertFalse(SunTimes.computeZmanim(85, 0, d).valid);
    }

    // ------------------------------------------------------------------ ZmanimList

    @Test
    public void zmanimListKeysMapToZmanimFieldsInDayOrder() {
        SunTimes.Zmanim z = SunTimes.computeZmanim(JLM_LAT, JLM_LON, day(2024, 12, 21));
        assertEquals(z.netzHachama, ZmanimList.minutes(z, "netz"));
        assertEquals(z.shkiatHachama, ZmanimList.minutes(z, "shkia"));
        assertEquals(z.chatzotHayom, ZmanimList.minutes(z, "chatzot"));
        assertEquals(z.tzeitRt72, ZmanimList.minutes(z, "tzeitRt"));
        assertEquals(-1, ZmanimList.minutes(z, "nonexistent"));
        // כל מפתחות הרשימה מוכרים, והרשימה לפי סדר היום (עולה; עלות 16.1 מול 72 לא תמיד מסודרות)
        int prev = -1;
        for (ZmanimList.Item item : ZmanimList.ALL) {
            int m = ZmanimList.minutes(z, item.key);
            assertTrue("key " + item.key, m >= 0);
            assertTrue("order at " + item.key, m >= prev || item.key.equals("alot72"));
            prev = m;
        }
    }
}
