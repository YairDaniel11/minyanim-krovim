package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** "המניין הקרוב" מציג את כל המניינים שמתחילים באותה שעה. */
public class SameTimeTest {
    private static MinyanEntry e(String name, int min) {
        return new MinyanEntry(name, "", "mincha", "weekday", min, null);
    }

    @Test
    public void allEntriesAtTheSameMinuteAreReturnedInOrder() {
        MinyanEntry a = e("א", 600), b = e("ב", 620), c = e("ג", 620), d = e("ד", 620), f = e("ה", 640);
        List<MinyanEntry> day = Arrays.asList(a, b, c, d, f);
        MinyanEntry next = MinyanDataStore.findNext(day, 610);
        assertSame(b, next);
        List<MinyanEntry> group = MinyanDataStore.findSameTime(day, next);
        assertEquals(Arrays.asList(b, c, d), group);
        List<MinyanEntry> lastGroup = MinyanDataStore.findSameTime(day, MinyanDataStore.findLast(day, 630));
        assertEquals(3, lastGroup.size());
    }

    @Test
    public void singleAndNull() {
        MinyanEntry a = e("א", 600), b = e("ב", 620);
        assertEquals(Arrays.asList(a), MinyanDataStore.findSameTime(Arrays.asList(a, b), a));
        assertTrue(MinyanDataStore.findSameTime(Arrays.asList(a, b), null).isEmpty());
    }
}
