package com.meir.minyanimkrovim;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class GeoMathTest {

    private static final double D = 0.5;

    @Test public void north() { assertEquals(0, GeoMath.bearing(32.0, 34.8, 32.1, 34.8), D); }
    @Test public void east() { assertEquals(90, GeoMath.bearing(32.0, 34.8, 32.0, 34.9), D); }
    @Test public void south() { assertEquals(180, GeoMath.bearing(32.1, 34.8, 32.0, 34.8), D); }
    @Test public void west() { assertEquals(270, GeoMath.bearing(32.0, 34.9, 32.0, 34.8), D); }

    @Test public void northWestIsAbout315() {
        double b = GeoMath.bearing(32.0, 34.9, 32.05, 34.8);
        assertEquals(7, GeoMath.compassIndex(b)); // צפון-מערב
    }

    @Test public void southEastIsIndex3() {
        assertEquals(3, GeoMath.compassIndex(GeoMath.bearing(32.05, 34.8, 32.0, 34.9)));
    }

    @Test public void compassIndexWraps() {
        assertEquals(0, GeoMath.compassIndex(359.0));
        assertEquals(0, GeoMath.compassIndex(0));
        assertEquals(1, GeoMath.compassIndex(45));
        assertEquals(6, GeoMath.compassIndex(270));
        assertEquals(0, GeoMath.compassIndex(-10));
    }
}
