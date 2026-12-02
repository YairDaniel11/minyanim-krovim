package com.meir.minyanimkrovim;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;

/**
 * יישום ערכת נושא בלי AndroidX/AppCompat - שיטה גולמית שנתמכת מ-API 1.
 *
 * ערכת נושא = "ערכת צבעים" (Palette: טורקיז, נייבי...) x "מצב" (בהיר/כהה). חלק מהערכות תומכות
 * רק במצב אחד (ספיה - בהיר בלבד; AMOLED - כהה בלבד) ואז המצב נקבע על ידן.
 *
 * איך מוסיפים ערכה חדשה:
 *  1. colors.xml: בלוק צבעים בשם id_l_* (בהיר) ו/או id_d_* (כהה) - אותם 13 תפקידים כמו בערכות הקיימות.
 *  2. drawable: bg_filled_id_l/d, bg_tonal_id_l/d, bg_card_id_l/d (העתקה של ערכה קיימת עם הצבעים החדשים).
 *  3. values/styles.xml: סגנון AppTheme.Id.Light / AppTheme.Id.Dark (parent="PlatformLight"/"PlatformDark")
 *     שמגדיר את אותם attrs כמו בערכות הקיימות. אין צורך לגעת ב-values-v21.
 *  4. strings.xml: theme_palette_id (שם לתצוגה).
 *  5. כאן: שורה אחת ב-PALETTES (id, שם, סגנון בהיר/כהה או 0, צבעי הנקודה ברשימה).
 */
public class ThemeUtil {

    public static final String MODE_SYSTEM = "system";
    public static final String MODE_LIGHT = "light";
    public static final String MODE_DARK = "dark";

    /** ערכת צבעים. lightStyle/darkStyle = 0 כשהמצב לא נתמך. */
    public static final class Palette {
        public final String id;
        public final int labelRes;
        public final int lightStyle, darkStyle;
        public final int swatchLight, swatchDark; // צבע ראשי (לנקודה ברשימה), 0 אם אין

        Palette(String id, int labelRes, int lightStyle, int darkStyle, int swatchLight, int swatchDark) {
            this.id = id;
            this.labelRes = labelRes;
            this.lightStyle = lightStyle;
            this.darkStyle = darkStyle;
            this.swatchLight = swatchLight;
            this.swatchDark = swatchDark;
        }

        public boolean supportsLight() { return lightStyle != 0; }
        public boolean supportsDark() { return darkStyle != 0; }
        /** יש בחירה אמיתית בין בהיר לכהה. */
        public boolean supportsBoth() { return supportsLight() && supportsDark(); }
    }

    public static final String DEFAULT_PALETTE = "teal";

    /** הראשונה = ברירת המחדל (הערכה ההיסטורית של האפליקציה). */
    public static final Palette[] PALETTES = {
            new Palette("teal", R.string.theme_palette_teal,
                    R.style.AppTheme_Teal_Light, R.style.AppTheme_Teal_Dark,
                    R.color.teal_l_primary, R.color.teal_d_primary),
            new Palette("navy", R.string.theme_palette_navy,
                    R.style.AppTheme_Navy_Light, R.style.AppTheme_Navy_Dark,
                    R.color.navy_l_primary, R.color.navy_d_primary),
            new Palette("gold", R.string.theme_palette_gold,
                    R.style.AppTheme_Gold_Light, R.style.AppTheme_Gold_Dark,
                    R.color.gold_l_primary, R.color.gold_d_primary),
            new Palette("graphite", R.string.theme_palette_graphite,
                    R.style.AppTheme_Graphite_Light, R.style.AppTheme_Graphite_Dark,
                    R.color.graphite_l_primary, R.color.graphite_d_primary),
            new Palette("sepia", R.string.theme_palette_sepia,
                    R.style.AppTheme_Sepia_Light, 0,
                    R.color.sepia_l_primary, 0),
            new Palette("amoled", R.string.theme_palette_amoled,
                    0, R.style.AppTheme_Amoled_Dark,
                    0, R.color.amoled_d_primary),
    };

    private static final String PREFS_NAME = "theme_prefs";
    private static final String KEY_MODE = "theme_mode";       // ללא שינוי - תאימות לבחירה קיימת
    private static final String KEY_PALETTE = "theme_palette"; // חדש; חסר = טורקיז (כמו שהיה)

    public static void applyTheme(Activity activity) {
        activity.setTheme(currentStyle(activity));
    }

    /** מזהה הסגנון הנוכחי - משמש את BaseActivity לזיהוי שינוי ערכה שדורש recreate. */
    public static int currentStyle(Context context) {
        Palette p = getPalette(context);
        return isDarkMode(context) ? p.darkStyle : p.lightStyle;
    }

    public static String getMode(Context context) {
        return prefs(context).getString(KEY_MODE, MODE_SYSTEM);
    }

    public static void setMode(Context context, String mode) {
        prefs(context).edit().putString(KEY_MODE, mode).apply();
    }

    public static Palette getPalette(Context context) {
        String id = prefs(context).getString(KEY_PALETTE, DEFAULT_PALETTE);
        for (Palette p : PALETTES) if (p.id.equals(id)) return p;
        return PALETTES[0];
    }

    public static void setPalette(Context context, String id) {
        prefs(context).edit().putString(KEY_PALETTE, id).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** כהה/בהיר בפועל: ערכה חד-מצבית קובעת בעצמה, אחרת לפי בחירת המשתמש / המערכת. */
    public static boolean isDarkMode(Context context) {
        Palette p = getPalette(context);
        if (!p.supportsBoth()) return p.supportsDark();
        String mode = getMode(context);
        if (MODE_LIGHT.equals(mode)) return false;
        if (MODE_DARK.equals(mode)) return true;
        return isSystemDarkMode(context);
    }

    /** ערכת ה-Dialog של המערכת (TimePicker/DatePicker) התואמת בהירות/כהות. */
    public static int pickerTheme(Context context) {
        return isDarkMode(context) ? android.R.style.Theme_Holo_Dialog : android.R.style.Theme_Holo_Light_Dialog;
    }

    private static boolean isSystemDarkMode(Context context) {
        // Configuration.UI_MODE_NIGHT_MASK זמין מ-API 8, אבל למכשיר ישן שאין בו
        // מושג Dark Mode ברמת מערכת (לפני API 29) הדגל פשוט לא יוגדר -
        // ברירת המחדל ההגיונית לענף הזה: להישאר על ערכת הנושא הכהה.
        int nightModeFlags = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return nightModeFlags == Configuration.UI_MODE_NIGHT_YES;
        }
        // מתחת ל-Android 10: אין הבחנה אמינה - ברירת מחדל היסטורית: כהה
        return true;
    }
}
