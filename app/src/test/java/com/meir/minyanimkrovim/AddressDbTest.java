package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * בדיקות קורא מאגר הכתובות מול fixture קטן (בני ברק + אור יהודה, src/test/resources/addrdb).
 * הערכים הצפויים הם הפלט של גיאוקודר הייחוס בפייתון (tools/eval_address_db.py, רמה L23) על אותם קבצים -
 * כלומר הבדיקה מוכיחה שהמימוש ב-Java זהה לו.
 */
public class AddressDbTest {

    private AddressDb db;

    @Before
    public void setUp() {
        db = new AddressDb(new AddressDb.Source() {
            @Override public InputStream open(String name) throws IOException {
                InputStream in = AddressDbTest.class.getResourceAsStream("/addrdb/" + name);
                if (in == null) throw new FileNotFoundException(name);
                return in;
            }
        });
    }

    private void assertHit(AddressDb.Hit h, double lat, double lon, String how, String street) {
        assertNotNull(h);
        assertEquals(lat, h.lat, 2e-5); // עד יחידת קידוד אחת (1e-5) - הבדלי עיגול בהדפסה
        assertEquals(lon, h.lon, 2e-5);
        assertEquals(how, h.how);
        assertEquals(street, h.street);
    }

    @Test public void exactHouseNumberPoint() throws Exception {
        List<AddressDb.Hit> r = db.search("חזון איש 47 בני ברק");
        assertEquals(1, r.size());
        assertHit(r.get(0), 32.08045, 34.83455, "point", "חזון איש");
        assertEquals("חזון איש 47, בני ברק", r.get(0).label);
        assertEquals(15, r.get(0).meters);
    }

    @Test public void secondStreetExactPoint() throws Exception {
        assertHit(db.search("רבי עקיבא 20 בני ברק").get(0), 32.08959, 34.82606, "point", "רבי עקיבא");
        // פסיק ומקף בשם העיר
        assertHit(db.search("רבי עקיבא 20, בני-ברק").get(0), 32.08959, 34.82606, "point", "רבי עקיבא");
    }

    @Test public void abbreviationChazonIsh() throws Exception {
        assertHit(db.search("חזו\"א 12 בני ברק").get(0), 32.08402, 34.83596, "point", "חזון איש");
        assertHit(db.search("חזון-איש 47, בני ברק").get(0), 32.08045, 34.83455, "point", "חזון איש");
    }

    @Test public void streetWithoutNumberIsCenter() throws Exception {
        List<AddressDb.Hit> r = db.search("חזון איש בני ברק");
        assertEquals(1, r.size());
        assertHit(r.get(0), 32.07949, 34.83409, "center", "חזון איש");
        assertEquals("חזון איש, בני ברק", r.get(0).label);
    }

    @Test public void missingNumberIsInterpolatedFromNeighbours() throws Exception {
        assertHit(db.search("רבי עקיבא 21א בני ברק").get(0), 32.08937, 34.82653, "interp-points", "רבי עקיבא");
    }

    @Test public void similarStreetsAreNotMerged() throws Exception {
        List<AddressDb.Hit> r = db.search("שמואל בני ברק");
        assertEquals(2, r.size());
        assertEquals("שמואל הנביא", r.get(0).street);
        assertEquals("שמואל וינברג", r.get(1).street);
        // שם מלא -> רחוב אחד בלבד
        List<AddressDb.Hit> one = db.search("שמואל הנביא בני ברק");
        assertEquals(1, one.size());
        assertEquals("שמואל הנביא", one.get(0).street);
    }

    @Test public void queryWithoutCityScansSettlements() throws Exception {
        List<AddressDb.Hit> r = db.search("חזון איש 47");
        assertEquals(1, r.size());
        assertHit(r.get(0), 32.08045, 34.83455, "point", "חזון איש");
        assertEquals("בני ברק", r.get(0).city);
    }

    @Test public void unknownCityOrStreetGivesNothing() throws Exception {
        assertTrue(db.search("הרצל 10 עיר_שלא_קיימת").isEmpty());
        assertTrue(db.search("אבוחצירא בני ברק").isEmpty());
        assertTrue(db.search("").isEmpty());
    }

    @Test public void normalizationMatchesPythonTool() {
        assertEquals("חזוא", AddressDb.norm("חזו\"א"));
        assertEquals("חזון איש 47 בני ברק", AddressDb.norm("  חזון-איש  47,  בני-ברק "));
        assertEquals(AddressDb.coreTokens("חזון איש"), AddressDb.coreTokens("הרב חזו\"א"));
        assertEquals("[חזן, אש]", AddressDb.coreTokens("חזון איש").toString()); // כתיב שלד (בלי ו/י)
        // כתיב חסר/מלא ותארים
        assertEquals(AddressDb.coreTokens("רחוב הרב קוק"), AddressDb.coreTokens("קוק"));
        assertEquals(AddressDb.coreTokens("ירמיהו"), AddressDb.coreTokens("ירמהו"));
        AddressDb.Parsed p = AddressDb.parseQuery("רבי עקיבא 21א בני ברק");
        assertEquals("רבי עקיבא", p.street);
        assertEquals(21, p.num);
        assertEquals("א", p.suf);
        assertEquals("בני ברק", p.city);
    }
}
