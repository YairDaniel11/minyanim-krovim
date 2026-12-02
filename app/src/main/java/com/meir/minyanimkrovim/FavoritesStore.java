package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * בתי כנסת מועדפים. נשמר ב-SharedPreferences 'favorites' כקבוצת מפתחות.
 * מפתח בית כנסת: "id:" + shulId כשיש מזהה (נתונים ארציים), אחרת "name:" + שם (קובץ אישי).
 */
public class FavoritesStore {

    private static final String PREFS = "favorites";
    private static final String KEY_SET = "keys";

    /** המפתח היציב של בית הכנסת של הרשומה. */
    public static String keyOf(MinyanEntry e) {
        if (e.shulId != null && e.shulId.length() > 0) return "id:" + e.shulId;
        return "name:" + (e.shulName == null ? "" : e.shulName);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** עותק של הקבוצה השמורה (אסור לשנות את אובייקט ה-Set שמחזיר SharedPreferences ישירות). */
    public static Set<String> getAll(Context c) {
        return new HashSet<>(prefs(c).getStringSet(KEY_SET, new HashSet<String>()));
    }

    public static boolean isFavorite(Context c, MinyanEntry e) {
        return getAll(c).contains(keyOf(e));
    }

    /** הופך מצב מועדף; מחזיר את המצב החדש (true = עכשיו מועדף). */
    public static boolean toggle(Context c, MinyanEntry e) {
        Set<String> s = getAll(c);
        String k = keyOf(e);
        boolean nowFav;
        if (s.contains(k)) { s.remove(k); nowFav = false; } else { s.add(k); nowFav = true; }
        prefs(c).edit().putStringSet(KEY_SET, s).apply();
        return nowFav;
    }

    /**
     * מחזיר רשימה חדשה שבה רשומות של בתי כנסת מועדפים בראש, ושאר הרשומות אחריהן.
     * הסידור יציב: הסדר הפנימי (לפי שעה) בתוך כל קבוצה נשמר.
     *
     * אזהרה: להצמדה בתצוגת רשימה בלבד. אין להפעיל על הרשימה שממנה מחשבים
     * "המניין הקרוב"/"המניין האחרון" (MinyanDataStore.findNext/findLast מניחות מיון לפי שעה) -
     * חשבו אותם קודם על הרשימה הממוינת המקורית, והצמידו רק את הרשימה שמוצגת.
     */
    public static List<MinyanEntry> sortFavoritesFirst(Context c, List<MinyanEntry> list) {
        Set<String> favs = getAll(c);
        if (favs.isEmpty()) return new ArrayList<>(list);
        List<MinyanEntry> top = new ArrayList<>();
        List<MinyanEntry> rest = new ArrayList<>();
        for (MinyanEntry e : list) {
            if (favs.contains(keyOf(e))) top.add(e); else rest.add(e);
        }
        top.addAll(rest);
        return top;
    }
}
