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
        assertTrue(CommunityData.validEndpoint("https://script.google.com/macros/s/AKfy_b-1/exec"));
        assertFalse(CommunityData.validEndpoint("https://example.com/macros/s/AKfy/exec"));
        assertFalse(CommunityData.validEndpoint(""));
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
