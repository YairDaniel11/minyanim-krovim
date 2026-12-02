package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * בדיקות מנוע ההתאמה האופליין של כתובות (AddressMatcher) מעל fixtures קטנים שנבנים כאן.
 * הכתובות בנתונים הן טקסט חופשי בצורה "רחוב מספר עיר" (בלי פסיק).
 */
public class AddressMatcherTest {

    private static final double EPS = 1e-9;

    private static MinyanDataStore.ShulInfo shul(String id, String address, double lat, double lon) {
        return new MinyanDataStore.ShulInfo(id, "בית כנסת " + id, address, lat, lon);
    }

    /**
     * בני ברק: חזון איש - צד אי-זוגי (lon 34.8300) וצד זוגי (lon 34.8310), lat עולה עם המספר.
     * ירושלים: חזון איש (רחוב באותו שם בעיר אחרת), שמואל הנביא ושמואל הנגיד (רחובות שונים),
     * וירמיהו הנביא (להתאמה חלקית "ירמיהו").
     */
    private static List<MinyanDataStore.ShulInfo> fixture() {
        List<MinyanDataStore.ShulInfo> l = new ArrayList<>();
        l.add(shul("1", "חזון איש 10 בני ברק", 32.0800, 34.8310));
        l.add(shul("2", "חזון איש 20 בני ברק", 32.0900, 34.8310));
        l.add(shul("3", "חזון איש 11 בני ברק", 32.0805, 34.8300));
        l.add(shul("4", "חזון איש 21 בני ברק", 32.0905, 34.8300));
        l.add(shul("5", "חזו\"א 40 בני ברק", 32.1000, 34.8310)); // קיצור בכתובת השמורה
        l.add(shul("6", "חזון איש 5 ירושלים", 31.7800, 35.2200));
        l.add(shul("7", "חזון איש 15 ירושלים", 31.7900, 35.2100));
        l.add(shul("8", "שמואל הנביא 10 ירושלים", 31.7900, 35.2150));
        l.add(shul("9", "שמואל הנביא 20 ירושלים", 31.7910, 35.2150));
        l.add(shul("10", "שמואל הנגיד 3 ירושלים", 31.7700, 35.2300));
        l.add(shul("11", "ירמיהו הנביא 5 ירושלים", 31.7850, 35.2000));
        l.add(shul("12", "כתובת בלי מיקום 5 ירושלים", Double.NaN, Double.NaN));
        l.add(shul("13", "", 31.0, 34.0)); // בלי כתובת - מדלגים
        return l;
    }

    private static List<AddressGeocoder.Result> search(String q) {
        return AddressMatcher.offlineSearch(fixture(), q);
    }

    // ------------------------------------------------------------------ נרמול

    @Test
    public void normStreetHandlesAbbreviationsPrefixesAndQuotes() {
        assertEquals(Arrays.asList("חזון", "איש"), AddressMatcher.normStreet("חזו\"א"));
        assertEquals(Arrays.asList("חזון", "איש"), AddressMatcher.normStreet("חזו״א"));
        assertEquals(Arrays.asList("חזון", "איש"), AddressMatcher.normStreet("רח' חזון איש"));
        assertEquals(Arrays.asList("חזון", "איש"), AddressMatcher.normStreet("רחוב חזון איש"));
        assertEquals(Arrays.asList("חזון", "איש"), AddressMatcher.normStreet("הרב חזון-איש"));
        // ה' הידיעה נחתכת רק משמות ארוכים מ-3 אותיות
        assertEquals(Arrays.asList("נביא"), AddressMatcher.normStreet("הנביא"));
        assertEquals(Arrays.asList("הלל"), AddressMatcher.normStreet("הלל"));
    }

    @Test
    public void normCityUnifiesAlitSpelling() {
        assertEquals("מודיעין עילית", AddressMatcher.normCity("מודיעין עלית"));
        assertEquals("מודיעין עילית", AddressMatcher.normCity("מודיעין עילית"));
    }

    @Test
    public void streetCompatibleMeansContainmentNotSameLength() {
        assertTrue(AddressMatcher.streetCompatible(Arrays.asList("ירמיהו"), Arrays.asList("ירמיהו", "הנביא")));
        assertTrue(AddressMatcher.streetCompatible(Arrays.asList("ירמיהו", "הנביא"), Arrays.asList("ירמיהו")));
        assertFalse(AddressMatcher.streetCompatible(Arrays.asList("שמואל", "הנביא"), Arrays.asList("שמואל", "הנגיד")));
    }

    // ------------------------------------------------------------------ אינטרפולציה

    @Test
    public void exactHouseNumberUsesThatShul() {
        List<AddressGeocoder.Result> r = search("חזון איש 21, בני ברק");
        assertEquals(1, r.size());
        assertEquals(32.0905, r.get(0).lat, EPS);
        assertEquals(34.8300, r.get(0).lon, EPS);
        assertEquals("חזון איש 21, בני ברק", r.get(0).label);
        assertEquals("כתובת בית הכנסת עצמו", r.get(0).accuracy);
    }

    @Test
    public void oddNumberInterpolatesBetweenOddNeighboursOnly() {
        // 15 בין 11 ל-21 (צד אי-זוגי); הצד הזוגי (lon 34.8310) לא משתתף
        List<AddressGeocoder.Result> r = search("חזון איש 15, בני ברק");
        assertEquals(1, r.size());
        double t = (15 - 11) / 10.0;
        assertEquals(32.0805 + t * (32.0905 - 32.0805), r.get(0).lat, EPS);
        assertEquals(34.8300, r.get(0).lon, EPS);
        assertEquals("חזון איש 15, בני ברק", r.get(0).label);
        assertTrue(r.get(0).accuracy.startsWith("כ-"));
    }

    @Test
    public void evenNumberWithAbbreviatedStreetAndNoComma() {
        // 'חזו"א 12 בני ברק': קיצור + בלי פסיק; בין 10 ל-20 (צד זוגי, lon 34.8310)
        List<AddressGeocoder.Result> r = search("חזו\"א 12 בני ברק");
        assertEquals(1, r.size());
        assertEquals(32.0800 + 0.2 * 0.0100, r.get(0).lat, EPS);
        assertEquals(34.8310, r.get(0).lon, EPS);
        assertEquals("חזון איש 12, בני ברק", r.get(0).label);
    }

    @Test
    public void numberBeyondLastOnSameSideUsesNearestSameSide() {
        // 47: אין מספר אי-זוגי גבוה יותר - הקרוב בצד אי-זוגי הוא 21 (40 הוא זוגי)
        List<AddressGeocoder.Result> r = search("חזון איש 47, בני ברק");
        assertEquals(1, r.size());
        assertEquals(32.0905, r.get(0).lat, EPS);
        assertEquals(34.8300, r.get(0).lon, EPS);
        assertEquals("כ-250 מ'", r.get(0).accuracy); // 40 + 26*8 = 248 -> 250
    }

    @Test
    public void streetWithoutNumberReturnsCentroid() {
        List<AddressGeocoder.Result> r = search("חזון איש בני ברק");
        assertEquals(1, r.size());
        double lat = (32.0800 + 32.0900 + 32.0805 + 32.0905 + 32.1000) / 5;
        double lon = (34.8310 + 34.8310 + 34.8300 + 34.8300 + 34.8310) / 5;
        assertEquals(lat, r.get(0).lat, EPS);
        assertEquals(lon, r.get(0).lon, EPS);
        assertEquals("מרכז הרחוב", r.get(0).accuracy);
        assertEquals("חזון איש, בני ברק", r.get(0).label);
    }

    // ------------------------------------------------------------------ בלי עיר / רחובות דומים

    @Test
    public void sameStreetInSeveralCitiesReturnsOneResultPerCity() {
        List<AddressGeocoder.Result> r = search("חזון איש 9");
        assertEquals(2, r.size());
        boolean bneiBrak = false, jerusalem = false;
        for (AddressGeocoder.Result x : r) {
            if (x.label.endsWith("בני ברק")) bneiBrak = true;
            if (x.label.endsWith("ירושלים")) jerusalem = true;
            assertTrue(x.label.startsWith("חזון איש 9"));
        }
        assertTrue(bneiBrak && jerusalem);
    }

    @Test
    public void streetNamedShmuelHanaviDoesNotMergeWithShmuelHanagid() {
        List<AddressGeocoder.Result> nevi = search("שמואל הנביא 14 ירושלים");
        assertEquals(1, nevi.size());
        assertTrue(nevi.get(0).label.startsWith("שמואל הנביא 14"));
        assertEquals(31.7900 + 0.4 * 0.0010, nevi.get(0).lat, EPS); // בין 10 ל-20 (זוגי), לא בכיוון "הנגיד"

        List<AddressGeocoder.Result> nagid = search("שמואל הנגיד 3 ירושלים");
        assertEquals(1, nagid.size());
        assertEquals(31.7700, nagid.get(0).lat, EPS);
        assertTrue(nagid.get(0).label.startsWith("שמואל הנגיד"));
    }

    @Test
    public void ambiguousPartialNameKeepsSeparateStreets() {
        // "שמואל" לבדו תואם חלקית לשני הרחובות - לא ממוזגים, שתי תוצאות לבחירה
        List<AddressGeocoder.Result> r = search("שמואל 5 ירושלים");
        assertEquals(2, r.size());
        assertFalse(r.get(0).label.equals(r.get(1).label));
    }

    @Test
    public void partialStreetNameMatchesLongerStoredName() {
        // "ירמיהו" -> "ירמיהו הנביא" (התאמה חלקית, רמה 1)
        List<AddressGeocoder.Result> r = search("ירמיהו 5 ירושלים");
        assertEquals(1, r.size());
        assertEquals(31.7850, r.get(0).lat, EPS);
        assertEquals("כתובת בית הכנסת עצמו", r.get(0).accuracy);
    }

    // ------------------------------------------------------------------ קצוות

    @Test
    public void emptyOrUnknownQueriesReturnNothing() {
        assertTrue(search(null).isEmpty());
        assertTrue(search("").isEmpty());
        assertTrue(search("   ").isEmpty());
        assertTrue(search("רחוב שלא קיים 3 בני ברק").isEmpty());
        assertTrue(search("חזון איש 3 חיפה").isEmpty());
    }

    @Test
    public void shulsWithoutCoordinatesAreIgnored() {
        assertTrue(search("כתובת בלי מיקום 5 ירושלים").isEmpty());
    }
}
