package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/**
 * הגדרות המשתמש למצב "נתונים ארציים": אזור מגורים (נקודת מרכז + רדיוס),
 * רשימת בתי כנסת להתעלמות, ומקור הנתונים (ארצי / קובץ אישי שנטען ידנית).
 */
public class AreaPrefs {

    public static final String MODE_NATIONAL = "national";
    public static final String MODE_FILE = "file";
    /** שניהם יחד: הנתונים הארציים (לפי האזור) + הקובץ האישי. */
    public static final String MODE_BOTH = "both";

    public static final float[] RADIUS_OPTIONS_KM = {0.5f, 1f, 1.5f, 2f, 3f, 5f, 10f};
    private static final float DEFAULT_RADIUS_KM = 1.5f;

    private static final String PREFS_NAME = "area_prefs";
    private static final String KEY_MODE = "mode";
    private static final String KEY_NAME = "area_name";
    private static final String KEY_LAT = "area_lat";
    private static final String KEY_LON = "area_lon";
    private static final String KEY_RADIUS = "radius_km";
    private static final String KEY_HIDDEN = "hidden_ids";

    private static final String KEY_NEARBY_MODE = "nearby_mode";
    /** "בתי כנסת לידי": לפי המיקום של המכשיר (ברירת מחדל), לפי כתובת שמקלידים בחלונית חיפוש, או לשאול בכל פעם. */
    public static final String NEARBY_GPS = "gps";
    public static final String NEARBY_ADDRESS = "address";
    public static final String NEARBY_ASK = "ask";

    public static String getNearbyMode(Context c) {
        String m = prefs(c).getString(KEY_NEARBY_MODE, NEARBY_GPS);
        return NEARBY_ADDRESS.equals(m) || NEARBY_ASK.equals(m) ? m : NEARBY_GPS;
    }

    public static void setNearbyMode(Context c, String mode) {
        prefs(c).edit().putString(KEY_NEARBY_MODE, mode).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * מצב הנתונים. ברירת מחדל: ארצי; אבל למי שכבר טען קובץ אישי לפני העדכון
     * (ועוד לא בחר מצב) - נשאר על הקובץ שלו, כדי לא לשבור לו את האפליקציה.
     */
    public static String getMode(Context c) {
        String m = prefs(c).getString(KEY_MODE, null);
        if (m != null) return m;
        return MinyanDataStore.hasPersonalFile(c) ? MODE_FILE : MODE_NATIONAL;
    }

    /** האם מוצגים הנתונים הארציים (מצב "ארצי" או "שניהם"). */
    public static boolean usesNational(Context c) {
        String m = getMode(c);
        return MODE_NATIONAL.equals(m) || MODE_BOTH.equals(m);
    }

    /** האם מוצג הקובץ האישי (מצב "קובץ" או "שניהם"). */
    public static boolean usesFile(Context c) {
        String m = getMode(c);
        return MODE_FILE.equals(m) || MODE_BOTH.equals(m);
    }

    public static void setMode(Context c, String mode) {
        prefs(c).edit().putString(KEY_MODE, mode).apply();
        MinyanDataStore.invalidateCache();
    }

    public static boolean hasArea(Context c) {
        SharedPreferences p = prefs(c);
        return p.contains(KEY_LAT) && p.contains(KEY_LON);
    }

    public static String getAreaName(Context c) {
        return prefs(c).getString(KEY_NAME, "");
    }

    /** [lat, lon] או null אם לא נבחר אזור. */
    public static double[] getAreaCenter(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.contains(KEY_LAT) || !p.contains(KEY_LON)) return null;
        return new double[]{
                Double.longBitsToDouble(p.getLong(KEY_LAT, 0)),
                Double.longBitsToDouble(p.getLong(KEY_LON, 0))};
    }

    public static void setArea(Context c, String name, double lat, double lon) {
        prefs(c).edit()
                .putString(KEY_NAME, name)
                .putLong(KEY_LAT, Double.doubleToLongBits(lat))
                .putLong(KEY_LON, Double.doubleToLongBits(lon))
                .apply();
        MinyanDataStore.invalidateCache();
        // זמני היום (שקיעה/נץ) יחושבו לפי האזור שנבחר, ולא לפי נקודה ידנית ישנה
        LocationPrefs.clearManualCoords(c);
    }

    public static float getRadiusKm(Context c) {
        return prefs(c).getFloat(KEY_RADIUS, DEFAULT_RADIUS_KM);
    }

    public static void setRadiusKm(Context c, float km) {
        prefs(c).edit().putFloat(KEY_RADIUS, km).apply();
        MinyanDataStore.invalidateCache();
    }

    /** מזהי בתי כנסת שהמשתמש ביקש להתעלם מהם (עותק - בטוח לשינוי). */
    public static Set<String> getHidden(Context c) {
        Set<String> s = prefs(c).getStringSet(KEY_HIDDEN, null);
        return s == null ? new HashSet<String>() : new HashSet<String>(s);
    }

    public static void setHidden(Context c, Set<String> ids) {
        prefs(c).edit().putStringSet(KEY_HIDDEN, new HashSet<String>(ids)).apply();
        MinyanDataStore.invalidateCache();
    }

    public static void clearHidden(Context c) {
        prefs(c).edit().remove(KEY_HIDDEN).apply();
        MinyanDataStore.invalidateCache();
    }

    // ---- שני מיקומים שמורים (בית / עבודה) ----
    // המיקום הפעיל תמיד מועתק למפתחות האזור הרגילים (setArea), כך שכל שאר הקוד
    // (MinyanDataStore, זמני היום וכו') ממשיך לעבוד בלי שינוי.

    /** המקסימום של מיקומים שמורים (חריצים 0..3). בית/עבודה = 0,1 תמיד מוצגים במסך המיקומים; 2,3 נוספים בלחיצה. */
    public static final int PROFILE_COUNT = 4;
    public static final int MIN_VISIBLE_PROFILES = 2;
    private static final String KEY_VISIBLE_PROFILES = "visible_profiles";
    private static final String KEY_ACTIVE_PROFILE = "active_profile";

    private static String pk(int slot, String field) {
        return "profile" + slot + "_" + field;
    }

    public static boolean hasProfile(Context c, int slot) {
        SharedPreferences p = prefs(c);
        return p.contains(pk(slot, "lat")) && p.contains(pk(slot, "lon"));
    }

    /** התווית שהמשתמש נתן (למשל "בית"); ברירת מחדל "בית" / "עבודה". */
    public static String getProfileLabel(Context c, int slot) {
        return prefs(c).getString(pk(slot, "label"),
                slot == 0 ? "בית" : slot == 1 ? "עבודה" : "מיקום " + (slot + 1));
    }

    /** משנה רק את התווית (גם לחריץ שעוד לא הוגדר לו מיקום). */
    public static void setProfileLabel(Context c, int slot, String label) {
        prefs(c).edit().putString(pk(slot, "label"), label).apply();
    }

    /** תיאור המיקום (כתובת / שם שכונה). */
    public static String getProfileName(Context c, int slot) {
        return prefs(c).getString(pk(slot, "name"), "");
    }

    /** [lat, lon] או null. */
    public static double[] getProfileCenter(Context c, int slot) {
        SharedPreferences p = prefs(c);
        if (!hasProfile(c, slot)) return null;
        return new double[]{
                Double.longBitsToDouble(p.getLong(pk(slot, "lat"), 0)),
                Double.longBitsToDouble(p.getLong(pk(slot, "lon"), 0))};
    }

    /** שומר מיקום בחריץ; אם זה החריץ הפעיל (או אין עדיין פעיל) - גם מחיל אותו מיד. */
    public static void setProfile(Context c, int slot, String label, String name, double lat, double lon) {
        prefs(c).edit()
                .putString(pk(slot, "label"), label)
                .putString(pk(slot, "name"), name)
                .putLong(pk(slot, "lat"), Double.doubleToLongBits(lat))
                .putLong(pk(slot, "lon"), Double.doubleToLongBits(lon))
                .apply();
        MinyanDataStore.invalidateCache();
        if (getActiveProfile(c) == slot) applyProfile(c, slot);
    }

    public static void clearProfile(Context c, int slot) {
        boolean existed = hasProfile(c, slot);
        boolean wasActive = getActiveProfile(c) == slot;
        prefs(c).edit().remove(pk(slot, "label")).remove(pk(slot, "name"))
                .remove(pk(slot, "lat")).remove(pk(slot, "lon")).apply();
        if (!existed || !wasActive) return; // משתמש בלי פרופילים / מחיקת פרופיל לא פעיל - האזור לא משתנה
        for (int other = 0; other < PROFILE_COUNT; other++) {
            if (other != slot && hasProfile(c, other)) {
                setActiveProfile(c, other); // עובר לפרופיל שנשאר ומחיל אותו
                return;
            }
        }
        // לא נשאר פרופיל: מנקים את האזור הרגיל כדי לא להישאר "תקועים" על מיקום שנמחק
        prefs(c).edit().remove(KEY_NAME).remove(KEY_LAT).remove(KEY_LON)
                .putInt(KEY_ACTIVE_PROFILE, 0).apply();
        MinyanDataStore.invalidateCache();
    }

    /**
     * מחליף פרופיל פעיל וגם מתזמן מחדש את מה שתלוי במיקום (התראות זמני היום + ווידג'ט).
     * נקודה משותפת למסכים - כדי שלא יישכח עדכון.
     */
    public static void activateProfileAndReschedule(Context c, int slot) {
        setActiveProfile(c, slot);
        refreshLocationDependents(c);
    }

    /** תזמון מחדש של כל מה שתלוי באזור/מיקום. */
    public static void refreshLocationDependents(Context c) {
        ZmanAlarmStore.rescheduleAll(c);
        MinyanWidgetProvider.reschedule(c);
    }

    /** כמה חריצים מוצגים במסך המיקומים (2..4). מפתח חדש; בהגדרות ישנות/גיבויים ישנים - ברירת מחדל 2, ועוד חריץ שכבר מוגדר. */
    public static int getVisibleProfileCount(Context c) {
        int n = prefs(c).getInt(KEY_VISIBLE_PROFILES, MIN_VISIBLE_PROFILES);
        for (int s = PROFILE_COUNT - 1; s >= n; s--) {
            if (hasProfile(c, s)) { n = s + 1; break; }
        }
        return Math.max(MIN_VISIBLE_PROFILES, Math.min(PROFILE_COUNT, n));
    }

    /** מוסיף חריץ מיקום ריק (עד 4). מחזיר את מספר החריץ החדש או -1 אם הגענו למקסימום. */
    public static int addProfileSlot(Context c) {
        int n = getVisibleProfileCount(c);
        if (n >= PROFILE_COUNT) return -1;
        prefs(c).edit().putInt(KEY_VISIBLE_PROFILES, n + 1).apply();
        return n;
    }

    /** אחרי מחיקה: מקטין את מספר החריצים המוצגים כל עוד האחרון ריק (לא מתחת ל-2). */
    public static void trimVisibleSlots(Context c) {
        int n = getVisibleProfileCount(c);
        while (n > MIN_VISIBLE_PROFILES && !hasProfile(c, n - 1)) n--;
        prefs(c).edit().putInt(KEY_VISIBLE_PROFILES, n).apply();
    }

    /** כמה מיקומים שמורים מוגדרים בפועל. */
    public static int configuredProfileCount(Context c) {
        int n = 0;
        for (int s = 0; s < PROFILE_COUNT; s++) if (hasProfile(c, s)) n++;
        return n;
    }

    /** האם יש לפחות שני מיקומים מוגדרים (רק אז מוצג מעבר בין מיקומים במסך הראשי). */
    public static boolean twoProfilesConfigured(Context c) {
        return configuredProfileCount(c) >= 2;
    }

    public static int getActiveProfile(Context c) {
        return prefs(c).getInt(KEY_ACTIVE_PROFILE, 0);
    }

    /** מחליף למיקום השמור ומחיל אותו כאזור הפעיל. */
    public static void setActiveProfile(Context c, int slot) {
        prefs(c).edit().putInt(KEY_ACTIVE_PROFILE, slot).apply();
        applyProfile(c, slot);
    }

    private static void applyProfile(Context c, int slot) {
        double[] ctr = getProfileCenter(c, slot);
        if (ctr == null) return;
        setArea(c, getProfileName(c, slot), ctr[0], ctr[1]);
    }

    private AreaPrefs() { }
}
