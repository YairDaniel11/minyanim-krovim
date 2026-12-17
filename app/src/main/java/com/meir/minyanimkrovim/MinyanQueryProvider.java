package com.meir.minyanimkrovim;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * ממשק קריאה בלבד לאפליקציות אחרות (למשל העוזר הקולי "עוזר אישי"): "מה המניין הקרוב".
 *
 * <ul>
 *   <li>{@code content://com.meir.minyanimkrovim.query/profiles} - המיקומים השמורים:
 *       slot, label, active. בלי כתובת או קואורדינטות (פרטיות).</li>
 *   <li>{@code content://com.meir.minyanimkrovim.query/next?profile=<slot>&prayer=<type>&count=<n>} -
 *       המניינים הבאים מהשעה הנוכחית ({@link AppClock}), לפי מיקום שמור (ברירת מחדל: הפעיל) ולפי
 *       הגדרות האזור (רדיוס, מקור נתונים, בתי כנסת מוסתרים). אם היום נגמר - ממשיך למחר.
 *       prayer = shacharit / mincha / arvit (אופציונלי). עמודות: shul, nusach, prayer, prayer_label,
 *       minutes, time, note, day (today/tomorrow), profile, profile_label, area.
 *       במקום מיקום שמור אפשר לתת נקודה: lat, lon (ו-place = שם להצגה); אז profile = -1 ו-area = place.</li>
 *   <li>{@code content://com.meir.minyanimkrovim.query/geocode?q=<טקסט>} - חיפוש אופליין של עיר, שכונה או כתובת
 *       ("בני ברק", "רבי עקיבא 100 בני ברק"): עד 5 שורות lat, lon, label, accuracy. בלי אינטרנט.</li>
 * </ul>
 * לא משנה שום הגדרה (גם לא את המיקום הפעיל). מחזיר רק נתונים ציבוריים (זמני תפילות ובתי כנסת).
 */
public class MinyanQueryProvider extends ContentProvider {

    public static final String AUTHORITY = "com.meir.minyanimkrovim.query";

    @Override public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        String path = uri.getLastPathSegment();
        if ("profiles".equals(path)) return profiles();
        if ("next".equals(path)) return next(uri);
        if ("geocode".equals(path)) return geocode(uri);
        return null;
    }

    private Cursor profiles() {
        MatrixCursor c = new MatrixCursor(new String[]{"slot", "label", "active"});
        int active = AreaPrefs.getActiveProfile(getContext());
        for (int s = 0; s < AreaPrefs.PROFILE_COUNT; s++) {
            if (!AreaPrefs.hasProfile(getContext(), s)) continue;
            c.addRow(new Object[]{s, AreaPrefs.getProfileLabel(getContext(), s), s == active ? 1 : 0});
        }
        return c;
    }

    private Cursor geocode(Uri uri) {
        MatrixCursor c = new MatrixCursor(new String[]{"lat", "lon", "label", "accuracy"});
        String q = uri.getQueryParameter("q");
        if (q == null || q.trim().length() == 0) return c;
        List<AddressGeocoder.Result> res = AddressGeocoder.searchOfflineSync(getContext(), q.trim());
        for (int i = 0; i < res.size() && i < 5; i++) {
            AddressGeocoder.Result r = res.get(i);
            c.addRow(new Object[]{r.lat, r.lon, r.label, r.accuracy});
        }
        return c;
    }

    private Cursor next(Uri uri) {
        MatrixCursor c = new MatrixCursor(new String[]{"shul", "nusach", "prayer", "prayer_label", "minutes",
                "time", "note", "day", "profile", "profile_label", "area"});
        int slot = AreaPrefs.getActiveProfile(getContext());
        try {
            String p = uri.getQueryParameter("profile");
            if (p != null) slot = Integer.parseInt(p);
        } catch (NumberFormatException ignored) {
        }
        String prayer = uri.getQueryParameter("prayer");
        int count = 3;
        try {
            String n = uri.getQueryParameter("count");
            if (n != null) count = Math.max(1, Math.min(20, Integer.parseInt(n)));
        } catch (NumberFormatException ignored) {
        }

        double[] center = AreaPrefs.getProfileCenter(getContext(), slot);
        String label = "";
        String area = AreaPrefs.getAreaName(getContext());
        double[] point = point(uri);
        if (point != null) {
            // נקודה שהאפליקציה הקוראת נתנה (עיר/כתובת שנשאלה) - בלי לגעת במיקומים השמורים
            center = point;
            slot = -1;
            String place = uri.getQueryParameter("place");
            area = place != null ? place : "";
        } else if (center != null) {
            label = AreaPrefs.getProfileLabel(getContext(), slot);
            String name = AreaPrefs.getProfileName(getContext(), slot);
            if (name.length() > 0) area = name;
        } else {
            center = AreaPrefs.getAreaCenter(getContext()); // אין מיקומים שמורים - האזור הרגיל
            slot = -1;
        }

        Calendar now = AppClock.now();
        List<MinyanEntry> all;
        try {
            all = MinyanDataStore.loadAllAt(getContext(), now, center);
        } catch (Exception e) {
            return c;
        }
        int nowMinutes = MinyanDataStore.currentMinutesOfDay(now);
        List<MinyanEntry> today = MinyanDataStore.filterAndSortForToday(all, MinyanDataStore.currentDayType(now));
        List<Object[]> rows = new ArrayList<>();
        for (MinyanEntry e : today) {
            if (rows.size() >= count) break;
            if (e.minutesOfDay < nowMinutes) continue;
            if (prayer != null && !prayer.equals(e.prayerType)) continue;
            rows.add(row(e, "today", slot, label, area));
        }
        if (rows.isEmpty()) {
            Calendar tomorrow = (Calendar) now.clone();
            tomorrow.add(Calendar.DAY_OF_YEAR, 1);
            for (MinyanEntry e : MinyanDataStore.filterAndSortForToday(all, MinyanDataStore.currentDayType(tomorrow))) {
                if (rows.size() >= count) break;
                if (prayer != null && !prayer.equals(e.prayerType)) continue;
                rows.add(row(e, "tomorrow", slot, label, area));
            }
        }
        for (Object[] r : rows) c.addRow(r);
        return c;
    }

    /** lat/lon מהשאילתה, או null. */
    static double[] point(Uri uri) {
        try {
            String la = uri.getQueryParameter("lat"), lo = uri.getQueryParameter("lon");
            if (la == null || lo == null) return null;
            double lat = Double.parseDouble(la), lon = Double.parseDouble(lo);
            if (Double.isNaN(lat) || Double.isNaN(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
            return new double[]{lat, lon};
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Object[] row(MinyanEntry e, String day, int slot, String label, String area) {
        int h = (e.minutesOfDay / 60) % 24, m = e.minutesOfDay % 60;
        String time = String.format(java.util.Locale.US, "%02d:%02d", h, m);
        return new Object[]{e.shulName, e.nusach, e.prayerType, e.prayerLabel(getContext()), e.minutesOfDay,
                time, e.note, day, slot, label, area};
    }

    @Override public String getType(Uri uri) {
        return "vnd.android.cursor.dir/vnd." + AUTHORITY;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
