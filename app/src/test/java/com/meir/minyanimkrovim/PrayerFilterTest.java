package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** בדיקות סינון "קרובה": שחרית עד חצות היום, מנחה עד שקיעה, ערבית משם ועד חצות הלילה. */
public class PrayerFilterTest {

    private static final int HALF_DAY = 11 * 60 + 40; // 11:40
    private static final int SUNSET = 16 * 60 + 35;   // 16:35

    @Test
    public void midnightIsShacharit() {
        assertEquals("shacharit", PrayerFilter.nearestType(0, HALF_DAY, SUNSET));
    }

    @Test
    public void justBeforeHalfDayIsShacharit() {
        assertEquals("shacharit", PrayerFilter.nearestType(HALF_DAY - 1, HALF_DAY, SUNSET));
    }

    @Test
    public void exactlyHalfDayIsMincha() {
        assertEquals("mincha", PrayerFilter.nearestType(HALF_DAY, HALF_DAY, SUNSET));
    }

    @Test
    public void justBeforeSunsetIsMincha() {
        assertEquals("mincha", PrayerFilter.nearestType(SUNSET - 1, HALF_DAY, SUNSET));
    }

    @Test
    public void exactlySunsetIsArvit() {
        assertEquals("arvit", PrayerFilter.nearestType(SUNSET, HALF_DAY, SUNSET));
    }

    @Test
    public void lastMinuteOfDayIsArvit() {
        assertEquals("arvit", PrayerFilter.nearestType(23 * 60 + 59, HALF_DAY, SUNSET));
    }

    @Test
    public void withoutCoordinatesDefaultsAre12And18() {
        int h = PrayerFilter.DEFAULT_HALF_DAY;
        int s = PrayerFilter.DEFAULT_SUNSET;
        assertEquals(12 * 60, h);
        assertEquals(18 * 60, s);
        assertEquals("shacharit", PrayerFilter.nearestType(11 * 60 + 59, h, s));
        assertEquals("mincha", PrayerFilter.nearestType(12 * 60, h, s));
        assertEquals("mincha", PrayerFilter.nearestType(17 * 60 + 59, h, s));
        assertEquals("arvit", PrayerFilter.nearestType(18 * 60, h, s));
    }
}
