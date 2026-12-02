package com.meir.minyanimkrovim;

/** חישובי כיוון גיאוגרפיים טהורים (בלי Android) - ניתנים לבדיקת יחידה. */
public final class GeoMath {

    private GeoMath() { }

    /**
     * כיוון התחלתי (0..360, 0=צפון, 90=מזרח, 180=דרום, 270=מערב) מנקודה אחת לשנייה.
     * קו אורך גדול יותר (מזרחה) נותן זווית בין 0 ל-180.
     */
    public static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2), dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0;
    }

    /** אינדקס 0..7 של שמונת הכיוונים: צפון, צ-מזרח, מזרח, ד-מזרח, דרום, ד-מערב, מערב, צ-מערב. */
    public static int compassIndex(double deg) {
        double d = ((deg % 360.0) + 360.0) % 360.0;
        return ((int) Math.round(d / 45.0)) % 8;
    }
}
