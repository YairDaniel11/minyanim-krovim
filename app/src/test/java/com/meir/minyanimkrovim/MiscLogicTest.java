package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** בדיקות ללוגיקה קטנה וטהורה: AppClock, MinyanEntry.sameShul, UpdateChecker.lastNumber, זמנים יחסיים. */
public class MiscLogicTest {

    // ------------------------------------------------------------------ AppClock

    /** AppClock שומר מצב בשדות סטטיים פרטיים (ובלי Context אין setter) - מגדירים אותם בהשתקפות. */
    private static void setClock(boolean manual, long offset) throws Exception {
        Field m = AppClock.class.getDeclaredField("manual");
        m.setAccessible(true);
        m.setBoolean(null, manual);
        Field o = AppClock.class.getDeclaredField("offsetMs");
        o.setAccessible(true);
        o.setLong(null, offset);
    }

    /** מחזיר את AppClock למצב ברירת המחדל (שעון המכשיר) כדי לא להשפיע על בדיקות אחרות. */
    @After
    public void resetClock() throws Exception {
        setClock(false, 0L);
    }

    @Test
    public void toRealMillisIsIdentityOnDeviceClock() {
        assertEquals(123456789L, AppClock.toRealMillis(123456789L));
    }

    @Test
    public void toRealMillisSubtractsManualOffset() throws Exception {
        setClock(true, 3600000L); // שעון ידני מקדים בשעה
        assertEquals(1000000L, AppClock.toRealMillis(4600000L));
        assertEquals(3600000L, AppClock.offsetMillis());
    }

    @Test
    public void toRealMillisHandlesNegativeOffset() throws Exception {
        setClock(true, -86400000L); // שעון ידני מפגר ביום
        assertEquals(86400000L + 5L, AppClock.toRealMillis(5L));
    }

    @Test
    public void offsetIgnoredWhenNotManual() throws Exception {
        setClock(false, 999999L); // היסט שמור אבל מצב לא ידני
        assertEquals(0L, AppClock.offsetMillis());
        assertEquals(42L, AppClock.toRealMillis(42L));
    }

    // ------------------------------------------------------------------ MinyanEntry.sameShul

    private static MinyanEntry entry(String id, String name) {
        return new MinyanEntry(id, name, "", "shacharit", "weekday", 360, null);
    }

    @Test
    public void sameShulById() {
        assertTrue(entry("7", "א").sameShul(entry("7", "שם אחר")));
        assertFalse(entry("7", "אותו שם").sameShul(entry("8", "אותו שם")));
    }

    @Test
    public void sameShulFallsBackToNameWhenIdMissing() {
        assertTrue(entry("", "בית המדרש").sameShul(entry("", "בית המדרש")));
        assertFalse(entry("", "בית המדרש").sameShul(entry("", "אחר")));
        // id רק בצד אחד - משווים לפי שם
        assertTrue(entry("7", "בית המדרש").sameShul(entry("", "בית המדרש")));
        assertFalse(entry("7", "בית המדרש").sameShul(entry("", "אחר")));
    }

    @Test
    public void sameShulNullAndNullIds() {
        assertFalse(entry("1", "x").sameShul(null));
        // קונסטרקטור בלי id (null הופך ל-"")
        MinyanEntry a = new MinyanEntry("שם", "", "mincha", "friday", 1000, null);
        assertEquals("", a.shulId);
        assertTrue(a.sameShul(new MinyanEntry(null, "שם", "", "arvit", "weekday", 1, null)));
    }

    // ------------------------------------------------------------------ עדכון מתוך האפליקציה

    @Test public void apkDownloadOnlyFromOurReleases() {
        assertTrue(UpdateChecker.isOurDownload("https://github.com/YairDaniel11/minyanim-krovim/releases/download/build-29/minyanim-krovim-1.29-release.apk"));
        assertFalse(UpdateChecker.isOurDownload("https://evil.example/minyanim-krovim-1.29-release.apk"));
        assertFalse(UpdateChecker.isOurDownload("https://github.com/YairDaniel11/minyanim-krovim/releases/download/x/../../a.apk"));
        assertFalse(UpdateChecker.isOurDownload(null));
        assertEquals("minyanim-krovim-1.29.apk", ApkUpdater.fileName("1.29"));
        assertEquals("minyanim-krovim-1.29.apk", ApkUpdater.fileName("../1.29/x"));
    }

    // ------------------------------------------------------------------ UpdateChecker.lastNumber

    @Test
    public void lastNumberParsesVersionsAndTags() {
        assertEquals(14, UpdateChecker.lastNumber("1.14"));
        assertEquals(9, UpdateChecker.lastNumber("1.9"));
        assertEquals(14, UpdateChecker.lastNumber("build-14"));
        assertEquals(100, UpdateChecker.lastNumber("1.100"));
    }

    @Test
    public void releaseBuildNumberPrefersApkNameOverTag() {
        assertEquals(28, UpdateChecker.buildNumberFromApkName("minyanim-krovim-1.28-release.apk"));
        assertEquals(5, UpdateChecker.buildNumberFromApkName("minyanim-krovim-1.5-debug.apk"));
        assertEquals(-1, UpdateChecker.buildNumberFromApkName("notes.txt"));
        assertEquals(-1, UpdateChecker.buildNumberFromApkName(null));
        List<String> assets = new ArrayList<>();
        assets.add("source.zip");
        assets.add("minyanim-krovim-1.28-release.apk");
        // תג בשם v1.1 - מספר הבנייה האמיתי מגיע מה-APK
        assertEquals(28, UpdateChecker.releaseBuildNumber(assets, "v1.1", "v1.1"));
        // אין APK: חוזרים לתג, ואז לשם
        assertEquals(14, UpdateChecker.releaseBuildNumber(new ArrayList<String>(), "build-14", ""));
        assertEquals(9, UpdateChecker.releaseBuildNumber(null, "", "1.9"));
        assertEquals(-1, UpdateChecker.releaseBuildNumber(null, "", ""));
    }

    @Test
    public void lastNumberComparesNumericallyNotLexically() {
        // כמחרוזות "1.9" > "1.14", אבל כמספרים 14 > 9
        assertTrue(UpdateChecker.lastNumber("1.14") > UpdateChecker.lastNumber("1.9"));
        assertEquals(UpdateChecker.lastNumber("1.14"), UpdateChecker.lastNumber("build-14"));
    }

    @Test
    public void lastNumberReturnsMinusOneWhenMissingOrInvalid() {
        assertEquals(-1, UpdateChecker.lastNumber(""));
        assertEquals(-1, UpdateChecker.lastNumber(null));
        assertEquals(-1, UpdateChecker.lastNumber("latest"));
        assertEquals(-1, UpdateChecker.lastNumber("99999999999999999999")); // גלישת int
    }

    @Test
    public void lastNumberTakesTheLastOne() {
        assertEquals(3, UpdateChecker.lastNumber("v2.1-rc3"));
    }

    // ------------------------------------------------------------------ זמנים יחסיים

    /** נץ 06:00, שקיעה 17:00 (דקות-מחצות). */
    private static SunTimes.Result sun() {
        return new SunTimes.Result(true, 6 * 60, 17 * 60);
    }

    @Test
    public void fixedTimeParsing() {
        assertEquals(18 * 60 + 5, MinyanDataStore.resolveTime("18:05", sun()).minutes);
        assertNull(MinyanDataStore.resolveTime("18:05", sun()).autoNote);
        assertEquals(-1, MinyanDataStore.parseTimeToMinutes("24:00"));
        assertEquals(-1, MinyanDataStore.parseTimeToMinutes("12:60"));
        assertEquals(-1, MinyanDataStore.parseTimeToMinutes("12"));
        assertEquals(0, MinyanDataStore.parseTimeToMinutes("00:00"));
        assertEquals(23 * 60 + 59, MinyanDataStore.parseTimeToMinutes(" 23:59 "));
    }

    @Test
    public void sunsetMinusTwenty() {
        MinyanDataStore.TimeResolution r = MinyanDataStore.resolveTime("שקיעה-20", sun());
        assertEquals(17 * 60 - 20, r.minutes);
        assertEquals("20 דק' לפני שקיעה", r.autoNote);
    }

    @Test
    public void sunsetPlusAndPlain() {
        MinyanDataStore.TimeResolution plus = MinyanDataStore.resolveTime("שקיעה+10", sun());
        assertEquals(17 * 60 + 10, plus.minutes);
        assertEquals("10 דק' אחרי שקיעה", plus.autoNote);
        MinyanDataStore.TimeResolution plain = MinyanDataStore.resolveTime("שקיעה", sun());
        assertEquals(17 * 60, plain.minutes);
        assertEquals("שקיעה", plain.autoNote);
    }

    @Test
    public void sunriseAndEnglishAliasesAndSpaces() {
        assertEquals(6 * 60, MinyanDataStore.resolveTime("נץ", sun()).minutes);
        assertEquals(6 * 60, MinyanDataStore.resolveTime("הנץ", sun()).minutes);
        assertEquals(6 * 60 - 5, MinyanDataStore.resolveTime("netz - 5", sun()).minutes);
        assertEquals(17 * 60 - 20, MinyanDataStore.resolveTime("SUNSET-20", sun()).minutes);
        assertEquals(17 * 60 + 5, MinyanDataStore.resolveTime("shkia + 5", sun()).minutes);
    }

    @Test
    public void relativeTimeWrapsAroundMidnight() {
        SunTimes.Result late = new SunTimes.Result(true, 5 * 60, 23 * 60 + 50);
        assertEquals(10, MinyanDataStore.resolveTime("שקיעה+20", late).minutes);
        SunTimes.Result early = new SunTimes.Result(true, 5, 18 * 60);
        assertEquals(1440 - 5, MinyanDataStore.resolveTime("נץ-10", early).minutes);
    }

    @Test
    public void relativeTimeUnresolvableWithoutSun() {
        assertEquals(-1, MinyanDataStore.resolveTime("שקיעה-20", null).minutes);
        assertEquals(-1, MinyanDataStore.resolveTime("שקיעה-20", new SunTimes.Result(false, -1, -1)).minutes);
        assertEquals(-1, MinyanDataStore.resolveTime("חצות", sun()).minutes);
        assertEquals(-1, MinyanDataStore.resolveTime("", sun()).minutes);
    }

    // ------------------------------------------------------------------ מיון/חיפוש מניינים

    @Test
    public void filterSortFindNextAndLast() {
        List<MinyanEntry> all = new ArrayList<>();
        all.add(new MinyanEntry("ב", "", "mincha", "weekday", 18 * 60, null));
        all.add(new MinyanEntry("א", "", "shacharit", "weekday", 6 * 60, null));
        all.add(new MinyanEntry("ג", "", "arvit", "friday", 19 * 60, null));
        all.add(new MinyanEntry("ד", "", "shacharit", "weekday", 8 * 60, null));
        List<MinyanEntry> wd = MinyanDataStore.filterAndSortForToday(all, "weekday");
        assertEquals(3, wd.size());
        assertEquals(6 * 60, wd.get(0).minutesOfDay);
        assertEquals(18 * 60, wd.get(2).minutesOfDay);
        assertEquals(8 * 60, MinyanDataStore.findNext(wd, 7 * 60).minutesOfDay);
        assertEquals(8 * 60, MinyanDataStore.findNext(wd, 8 * 60).minutesOfDay); // כולל שעה זהה
        assertNull(MinyanDataStore.findNext(wd, 18 * 60 + 1));
        assertEquals(6 * 60, MinyanDataStore.findLast(wd, 7 * 60).minutesOfDay);
        assertNull(MinyanDataStore.findLast(wd, 5 * 60));
    }

    @Test
    public void dayTypeForDayOfWeek() {
        assertEquals("shabbat", MinyanDataStore.dayTypeForDayOfWeek(Calendar.SATURDAY));
        assertEquals("friday", MinyanDataStore.dayTypeForDayOfWeek(Calendar.FRIDAY));
        assertEquals("weekday", MinyanDataStore.dayTypeForDayOfWeek(Calendar.SUNDAY));
        assertEquals("weekday", MinyanDataStore.dayTypeForDayOfWeek(Calendar.THURSDAY));
    }
}
