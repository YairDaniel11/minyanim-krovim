package com.meir.minyanimkrovim;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** קריאת הקובץ שמגיע דרך גשר בלוטוס: עצירה מוקדמת כשאין חדש, גבול גודל, וקובץ שנקטע. */
public class BridgeUpdaterTest {

    /** מוסר עד step בתים בכל קריאה, כמו שמגיע בבלוטוס, וסופר כמה נקראו. */
    private static final class Slow extends InputStream {
        final InputStream in;
        final int step, breakAt;
        int read;
        Slow(byte[] b, int step, int breakAt) { in = new ByteArrayInputStream(b); this.step = step; this.breakAt = breakAt; }
        @Override public int read() throws IOException { throw new IOException("unused"); }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (breakAt >= 0 && read >= breakAt) throw new IOException("נקטע");
            int n = in.read(b, off, Math.min(len, step));
            if (n > 0) read += n;
            return n;
        }
    }

    private static String file(String date, int size) {
        StringBuilder s = new StringBuilder("{\"format\":2,\"generated\":\"" + date + "\",\"source\":\"נדרים פלוס\",\"x\":\"");
        while (s.length() < size) s.append('א');
        return s.append("\"}").toString();
    }

    private static String read(Slow s, String have, int max) throws IOException {
        return BridgeUpdater.readIfNewer(s, BridgeUpdater.GENERATED, have, max, null);
    }

    @Test public void newerFileIsReadWhole() throws Exception {
        String f = file("2026-12-28", 100000);
        for (int step : new int[]{1, 7, 511, 4096, 1 << 20}) {
            assertEquals(f, read(new Slow(f.getBytes("UTF-8"), step, -1), "2026-12-21", 1 << 20));
        }
    }

    @Test public void sameOrOlderStopsAtTheBeginning() throws Exception {
        byte[] b = file("2026-12-21", 500000).getBytes("UTF-8");
        for (String have : new String[]{"2026-12-21", "2026-12-28"}) {
            Slow s = new Slow(b, 4096, -1);
            assertNull(read(s, have, 1 << 22));
            assertTrue("read " + s.read, s.read <= 4096);
        }
    }

    @Test public void shortFile() throws Exception {
        String c = "{\"format\":1,\"updated\":\"2026-12-29T10:00:00Z\",\"shuls\":[]}";
        assertNull(BridgeUpdater.readIfNewer(new Slow(c.getBytes("UTF-8"), 9, -1), CommunityData.UPDATED, "2026-12-29T10:00:00Z", 1000, null));
        assertEquals(c, BridgeUpdater.readIfNewer(new Slow(c.getBytes("UTF-8"), 9, -1), CommunityData.UPDATED, "", 1000, null));
    }

    @Test public void noDateIsLeftForTheRegularCheck() throws Exception {
        String page = "<html>חסום</html>";
        assertEquals(page, read(new Slow(page.getBytes("UTF-8"), 5, -1), "2026-12-21", 1000));
    }

    @Test public void tooBigAndBroken() throws Exception {
        byte[] b = file("2026-12-28", 50000).getBytes("UTF-8");
        try { read(new Slow(b, 4096, -1), "2026-12-21", 20000); fail(); } catch (IOException e) { assertEquals("too big", e.getMessage()); }
        try { read(new Slow(b, 4096, 30000), "2026-12-21", 1 << 20); fail(); } catch (IOException e) { assertEquals("נקטע", e.getMessage()); }
    }
}
