package com.meir.minyanimkrovim;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** עדכוני המשתמשים מעל הנתונים הארציים, ופענוח השעות במסך הדיווח. */
public class CommunityDataTest {

    private static JSONObject national() throws Exception {
        return new JSONObject("{\"shuls\":["
                + "{\"id\":\"45\",\"name\":\"א\",\"prayers\":{\"weekday\":{\"mincha\":[\"19:36\"],\"arvit\":[\"20:10\"]}}},"
                + "{\"id\":\"46\",\"name\":\"ב\",\"prayers\":{\"weekday\":{\"mincha\":[\"13:00\"]}}}]}");
    }

    private static JSONArray shuls(String changes) throws Exception {
        JSONObject n = national();
        CommunityData.apply(n, new JSONObject("{\"shuls\":[" + changes + "]}"));
        return n.getJSONArray("shuls");
    }

    @Test public void updateReplacesOnlyItsPrayer() throws Exception {
        JSONObject s = shuls("{\"id\":\"45\",\"slots\":{\"weekday.mincha\":{\"v\":[\"שקיעה-15\"],\"date\":\"2026-12-20\"},"
                + "\"shabbat.arvit\":{\"v\":[\"18:00\"],\"date\":\"2026-12-21\"}}}").getJSONObject(0);
        assertEquals("[\"שקיעה-15\"]", s.getJSONObject("prayers").getJSONObject("weekday").getJSONArray("mincha").toString());
        assertEquals("[\"20:10\"]", s.getJSONObject("prayers").getJSONObject("weekday").getJSONArray("arvit").toString());
        assertEquals("18:00", s.getJSONObject("prayers").getJSONObject("shabbat").getJSONArray("arvit").getString(0));
        assertEquals("2026-12-20", s.getJSONObject("cu").getString("weekday.mincha"));
    }

    @Test public void onlyChangedTimesAreMarked() throws Exception {
        JSONObject s = shuls("{\"id\":\"45\",\"slots\":{\"weekday.mincha\":{\"v\":[\"19:36\",\"21:00\"],\"date\":\"2026-12-20\",\"u\":[\"21:00\"]}}}").getJSONObject(0);
        JSONArray u = s.getJSONObject("cut").getJSONArray("weekday.mincha");
        assertTrue(MinyanDataStore.changedByUsers(u, new MinyanEntry("45", "א", "", "mincha", "weekday", 21 * 60, null), null));
        assertFalse(MinyanDataStore.changedByUsers(u, new MinyanEntry("45", "א", "", "mincha", "weekday", 19 * 60 + 36, null), null));
        // קובץ ישן בלי u: כל התפילה מסומנת כמו קודם
        assertTrue(MinyanDataStore.changedByUsers(null, new MinyanEntry("45", "א", "", "mincha", "weekday", 19 * 60 + 36, null), null));
        JSONObject old = shuls("{\"id\":\"45\",\"slots\":{\"weekday.mincha\":{\"v\":[\"19:40\"],\"date\":\"2026-12-20\"}}}").getJSONObject(0);
        assertFalse(old.has("cut"));
    }

    @Test public void confirmationKeepsTimes() throws Exception {
        JSONObject s = shuls("{\"id\":\"45\",\"slots\":{\"weekday.mincha\":{\"date\":\"2026-12-20\"}}}").getJSONObject(0);
        assertEquals("19:36", s.getJSONObject("prayers").getJSONObject("weekday").getJSONArray("mincha").getString(0));
        assertEquals("2026-12-20", s.getJSONObject("cu").getString("weekday.mincha"));
    }

    @Test public void newAndClosedShuls() throws Exception {
        JSONArray a = shuls("{\"id\":\"46\",\"closed\":\"2026-12-20\"},{\"id\":\"99\",\"slots\":{}},"
                + "{\"id\":\"u7\",\"new\":true,\"name\":\"ג\",\"lat\":31.8,\"lon\":35.2,\"slots\":{\"friday.mincha\":{\"v\":[\"16:00\"],\"date\":\"2026-12-20\"}}}");
        assertEquals(2, a.length());
        assertEquals("45", a.getJSONObject(0).getString("id"));
        assertEquals("u7", a.getJSONObject(1).getString("id"));
        assertEquals("16:00", a.getJSONObject(1).getJSONObject("prayers").getJSONObject("friday").getJSONArray("mincha").getString(0));
    }

    @Test public void nothingToApply() throws Exception {
        JSONObject n = national();
        CommunityData.apply(n, null);
        CommunityData.apply(n, new JSONObject());
        assertEquals(national().toString(), n.toString());
    }

    @Test public void datesAndEndpoint() throws Exception {
        assertEquals("5.3.26", CommunityData.shortDate("2026-03-05"));
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.clear();
        c.set(2026, 11, 27);
        assertFalse(CommunityData.isOld("2026-12-01", c.getTimeInMillis()));
        assertTrue(CommunityData.isOld("2026-07-01", c.getTimeInMillis()));
        assertEquals("2026-12-27T00:00:00Z", CommunityData.readUpdated("{\n \"format\": 1,\n \"updated\": \"2026-12-27T00:00:00Z\","));
        String id = "1FAIpQLSf_-0123456789";
        JSONObject o = new JSONObject().put("form", id).put("entry", "123456").put("sheet", id);
        assertArrayEquals(new String[]{id, "123456", id}, CommunityData.target(o));
        assertNull(CommunityData.target(o.put("entry", "")));
        assertNull(CommunityData.target(o.put("entry", "123456").put("form", "../../evil/x?aaaaaaaaaaaaa")));
        assertNull(CommunityData.target(null));
    }

    @Test public void reportText() throws Exception {
        JSONObject r = new JSONObject("{\"kind\":\"update\",\"shul\":\"45\",\"name\":\"אוהל {משה}\",\"address\":\"א\",\"slots\":{\"weekday.mincha\":[{\"t\":\"16:20\"}],\"friday.arvit\":[]}}");
        ReportSender.prepare(r, "secret");
        String id = r.getString("id"), w = r.getString("w");
        assertTrue(id.matches("[1-9]\\d{9}"));
        assertTrue(w.matches("[0-9a-f]{12}"));
        ReportSender.prepare(r, "secret"); // שליחה חוזרת מהתור: אותו מזהה
        assertEquals(id, r.getString("id"));
        String t = ReportSender.text(r);
        assertTrue(t, t.startsWith("עדכון שעות: אוהל משה, א; מנחה חול 16:20; ערבית שישי אין | {"));
        assertEquals("45", new JSONObject(t.substring(t.indexOf('{'))).getString("shul"));
        JSONObject other = new JSONObject().put("shul", "46");
        ReportSender.prepare(other, "secret");
        assertFalse(w.equals(other.getString("w")));
    }

    @Test public void noLinksOrPhones() {
        assertTrue(ReportSender.forbidden("התקשרו 02-1234567"));
        assertTrue(ReportSender.forbidden("www.a.com"));
        assertFalse(ReportSender.forbidden("הרב קוק 5/12 ירושלים"));
        assertEquals("גבאי אולם", ReportSender.cleanNote("גבאי 052-1234567 אולם www.a.com"));
    }

    @Test public void typedTimes() {
        assertEquals("19:30", ReportSender.toTime("", "1930"));
        assertEquals("08:05", ReportSender.toTime("", " 8:05 "));
        assertNull(ReportSender.toTime("", "2575"));
        assertNull(ReportSender.toTime("", ""));
        assertEquals("שקיעה-15", ReportSender.toTime("שקיעה-", "15"));
        assertEquals("נץ", ReportSender.toTime("נץ-", "0"));
        assertNull(ReportSender.toTime("נץ-", "19:30"));
        assertNull(ReportSender.toTime("נץ-", "181"));
        assertArrayEquals(new String[]{"שקיעה+", "20"}, ReportSender.fromTime("שקיעה+20"));
        assertArrayEquals(new String[]{"", "19:30"}, ReportSender.fromTime("19:30"));
        assertTrue(ReportSender.isTime("שקיעה"));
        assertFalse(ReportSender.isTime("מנחה גדולה"));
    }
}
