package com.meir.minyanimkrovim;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ניווט רגלי למניין: נקודת מוצא, בחירת אפליקציית ניווט, ומסך חלופי אופליין (DirectionActivity).
 *
 * <h3>חיבור ל-MainActivity (גיליון המניין)</h3>
 * <ul>
 *   <li>שורת הבורר "מוצא: מיקום נוכחי": הטקסט = {@link #getOriginRowText(Context)}
 *       (או {@link #getOriginLabel(Context)} בלבד); בלחיצה: {@code NavigationHelper.showOriginChooser(this, new Runnable(){...רענון הטקסט...})}.</li>
 *   <li>כפתור "נווט": {@code NavigationHelper.start(this, lat, lon, שם)}.
 *       לחיצה ארוכה עליו: {@code NavigationHelper.showAppChooser(this, null)} (בחירת אפליקציית ברירת מחדל).</li>
 *   <li>ב-MainActivity.onRequestPermissionsResult: {@code if (NavigationHelper.onPermissionResult(requestCode, grantResults)) return;}
 *       (נדרש רק ל-{@link #resolveOrigin}; start() לא מבקש הרשאה - DirectionActivity מבקש בעצמו).</li>
 *   <li>ב-onDestroy (לא חובה): {@link #cancel()}.</li>
 * </ul>
 * <h3>חיבור בהגדרות</h3>
 * שורה "אפליקציית ניווט" ששמה = {@link #getAppLabel(Context)} ובלחיצה {@code showAppChooser(this, runnableRefresh)}.
 * <h3>הערות</h3>
 * כשהמוצא GPS, אפליקציות חיצוניות מקבלות ניווט מהמיקום הנוכחי שלהן (לא מעבירים origin), ו-DirectionActivity
 * מאתר בעצמו. מוצא פרופיל/כתובת מועבר ל-Google Maps כ-origin, ול-DirectionActivity.
 */
public final class NavigationHelper {

    private NavigationHelper() { }

    // ------------------------------------------------------------------ מוצא

    public static final int TYPE_GPS = 0, TYPE_PROFILE = 1, TYPE_ADDRESS = 2;

    public static class Origin {
        public int type = TYPE_GPS;
        public int slot;          // PROFILE
        public double lat, lon;   // PROFILE / ADDRESS
        public String name = "";  // ADDRESS
    }

    public interface OriginCallback {
        void onResolved(double lat, double lon, String label);
        void onError(String message);
    }

    private static final String PREFS = "nav_prefs";
    private static final String K_TYPE = "origin_type", K_SLOT = "origin_slot", K_LAT = "origin_lat",
            K_LON = "origin_lon", K_NAME = "origin_name", K_APP = "nav_app";
    private static final int REQ_LOC = 7741;
    private static final long GPS_TIMEOUT_MS = 25000;

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** המוצא השמור (או GPS; פרופיל שנמחק -> GPS). */
    public static Origin getOrigin(Context c) {
        SharedPreferences p = prefs(c);
        Origin o = new Origin();
        o.type = p.getInt(K_TYPE, TYPE_GPS);
        if (o.type == TYPE_PROFILE) {
            o.slot = p.getInt(K_SLOT, 0);
            double[] ctr = (o.slot >= 0 && o.slot < AreaPrefs.PROFILE_COUNT)
                    ? AreaPrefs.getProfileCenter(c, o.slot) : null;
            if (ctr == null) { o.type = TYPE_GPS; return o; }
            o.lat = ctr[0]; o.lon = ctr[1];
        } else if (o.type == TYPE_ADDRESS) {
            try {
                o.lat = Double.parseDouble(p.getString(K_LAT, ""));
                o.lon = Double.parseDouble(p.getString(K_LON, ""));
            } catch (Exception e) { o.type = TYPE_GPS; return o; }
            o.name = p.getString(K_NAME, "");
        } else {
            o.type = TYPE_GPS;
        }
        return o;
    }

    private static void saveOrigin(Context c, Origin o) {
        SharedPreferences.Editor e = prefs(c).edit();
        e.putInt(K_TYPE, o.type);
        e.putInt(K_SLOT, o.slot);
        e.putString(K_LAT, Double.toString(o.lat));
        e.putString(K_LON, Double.toString(o.lon));
        e.putString(K_NAME, o.name == null ? "" : o.name);
        e.apply();
    }

    /** "מיקום נוכחי" / שם הפרופיל / כתובת. */
    public static String getOriginLabel(Context c) {
        Origin o = getOrigin(c);
        if (o.type == TYPE_PROFILE) return AreaPrefs.getProfileLabel(c, o.slot);
        if (o.type == TYPE_ADDRESS) return o.name;
        return c.getString(R.string.nav_origin_gps);
    }

    /** טקסט מוכן לשורת הבורר: "מוצא: מיקום נוכחי". */
    public static String getOriginRowText(Context c) {
        Origin o = getOrigin(c);
        return "מוצא: " + getOriginLabel(c);
    }

    /** דיאלוג בחירת מוצא; onChanged (יכול להיות null) נקרא אחרי שינוי. */
    public static void showOriginChooser(final Activity a, final Runnable onChanged) {
        final List<Integer> kinds = new ArrayList<Integer>(); // 0=gps, 1/2=פרופיל slot+1... מקודד: -1 כתובת
        final List<String> labels = new ArrayList<String>();
        kinds.add(-2);
        labels.add(a.getString(R.string.nav_origin_gps));
        for (int s = 0; s < AreaPrefs.PROFILE_COUNT; s++) {
            if (AreaPrefs.hasProfile(a, s)) {
                kinds.add(s);
                labels.add(AreaPrefs.getProfileLabel(a, s));
            }
        }
        kinds.add(-1);
        labels.add(a.getString(R.string.nav_origin_other_addr));
        Dialogs.list(a, a.getString(R.string.nav_origin_title), labels.toArray(new CharSequence[0]),
                new Dialogs.OnChoose() {
                    @Override public void onChoose(int index) {
                        int k = kinds.get(index);
                        if (k == -1) { askAddress(a, onChanged); return; }
                        Origin o = new Origin();
                        if (k == -2) o.type = TYPE_GPS;
                        else { o.type = TYPE_PROFILE; o.slot = k; }
                        saveOrigin(a, o);
                        if (onChanged != null) onChanged.run();
                    }
                });
    }

    // ------------------------------------------------------------------ כתובת אחרת

    private static boolean gone(Activity a) {
        return a.isFinishing() || (Build.VERSION.SDK_INT >= 17 && a.isDestroyed());
    }

    private static void askAddress(final Activity a, final Runnable onChanged) {
        askAddress(a, onChanged, null);
    }

    /** prefill: טקסט קודם שיוחזר לשדה (למשל אחרי "חזור" מרשימת התוצאות). */
    private static void askAddress(final Activity a, final Runnable onChanged, String prefill) {
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(a);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Dialogs.color(a, R.attr.colorBgCard));
        bg.setCornerRadius(Dialogs.dp(a, 20));
        bg.setStroke(Dialogs.dp(a, 1), Dialogs.color(a, R.attr.m3Outline));
        box.setBackgroundDrawable(bg);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Dialogs.dp(a, 16);
        box.setPadding(p, p, p, p);
        TextView t = new TextView(a);
        t.setText(R.string.geo_addr_title);
        t.setTextColor(Dialogs.color(a, R.attr.m3Primary));
        t.setTextSize(17);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, 0, 0, Dialogs.dp(a, 10));
        box.addView(t);
        final EditText et = new EditText(a);
        et.setHint(R.string.geo_addr_hint);
        et.setTextSize(17); // כמו הכותרת
        et.setEllipsize(android.text.TextUtils.TruncateAt.END); // ההינט הארוך לא חורג מהחלון
        et.setSingleLine(true);
        if (prefill != null) { et.setText(prefill); et.setSelection(prefill.length()); }
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setTextColor(Dialogs.color(a, R.attr.colorTextMain));
        et.setHintTextColor(Dialogs.color(a, R.attr.colorTextSecondary));
        et.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable submit = new Runnable() {
            @Override public void run() {
                String q = et.getText().toString().trim();
                if (q.length() == 0) {
                    Toast.makeText(a, R.string.geo_addr_empty, Toast.LENGTH_SHORT).show();
                    return;
                }
                d.dismiss();
                search(a, q, false, onChanged);
            }
        };
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                submit.run();
                return true;
            }
        });
        Button ok = Dialogs.button(a, a.getString(R.string.geo_addr_search), true);
        Button no = Dialogs.button(a, a.getString(R.string.geo_cancel), false);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { submit.run(); }
        });
        no.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        LinearLayout row = new LinearLayout(a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(Dialogs.dp(a, 4), Dialogs.dp(a, 10), Dialogs.dp(a, 4), 0);
        row.addView(no, lp);
        row.addView(ok, lp);
        box.addView(row);
        d.setContentView(box);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.getWindow().setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.92f),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
    }

    private static final int PAGE_SIZE = 8;

    /** מציג עד limit תוצאות; אם יש עוד - שורה אחרונה "טען עוד ערים". חזור = חזרה להקלדת הכתובת. */
    private static void showResults(final Activity a, final List<AddressGeocoder.Result> results, final int limit,
                                    final String query, final boolean online, final Runnable onChanged) {
        final boolean more = results.size() > limit;
        int n = more ? limit : results.size();
        String[] labels = new String[n + (more ? 1 : 0)];
        for (int i = 0; i < n; i++) {
            labels[i] = results.get(i).label + " (" + results.get(i).accuracy + ")";
        }
        if (more) labels[n] = a.getString(R.string.geo_load_more, results.size() - n);
        final int shown = n;
        Dialog pick = Dialogs.list(a, a.getString(R.string.geo_pick_result), labels, new Dialogs.OnChoose() {
            @Override public void onChoose(int index) {
                if (index >= shown) showResults(a, results, results.size(), query, online, onChanged);
                else chooseAddress(a, results.get(index), onChanged);
            }
        });
        if (pick != null && !online) {
            pick.setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override public void onCancel(DialogInterface di) {
                    if (!gone(a)) askAddress(a, onChanged, query);
                }
            });
        }
    }

    private static void search(final Activity a, final String query, final boolean online, final Runnable onChanged) {
        Toast.makeText(a, R.string.geo_searching, Toast.LENGTH_SHORT).show();
        AddressGeocoder.Callback cb = new AddressGeocoder.Callback() {
            @Override public void onResults(final List<AddressGeocoder.Result> results) {
                if (gone(a)) return;
                if (results.size() == 1) { chooseAddress(a, results.get(0), onChanged); return; }
                showResults(a, results, PAGE_SIZE, query, online, onChanged);
            }
            @Override public void onNotFound() {
                if (gone(a)) return;
                if (online) {
                    Toast.makeText(a, R.string.geo_web_not_found, Toast.LENGTH_LONG).show();
                } else {
                    Dialogs.confirm(a, a.getString(R.string.geo_not_found_title),
                            a.getString(R.string.geo_search_web), a.getString(R.string.geo_close),
                            new Runnable() {
                                @Override public void run() { search(a, query, true, onChanged); }
                            });
                }
            }
            @Override public void onError(String message) {
                if (gone(a)) return;
                Toast.makeText(a, a.getString(online ? R.string.geo_web_failed : R.string.geo_search_failed, message),
                        Toast.LENGTH_LONG).show();
            }
        };
        if (online) AddressGeocoder.searchOnline(a, query, cb);
        else AddressGeocoder.searchOffline(a, query, cb);
    }

    private static void chooseAddress(Activity a, AddressGeocoder.Result r, Runnable onChanged) {
        Origin o = new Origin();
        o.type = TYPE_ADDRESS;
        o.lat = r.lat;
        o.lon = r.lon;
        o.name = r.label;
        saveOrigin(a, o);
        if (onChanged != null) onChanged.run();
    }

    // ------------------------------------------------------------------ פתרון מוצא (GPS חד-פעמי)

    private static LocationHelper gps;
    private static Activity pendingActivity;
    private static OriginCallback pendingCb;

    /** מבטל GPS/בקשת הרשאה ממתינים. */
    public static void cancel() {
        if (gps != null) gps.stop();
        gps = null;
        pendingActivity = null;
        pendingCb = null;
    }

    /** פותר את המוצא השמור לקואורדינטות. ל-GPS: מבקש הרשאה (API 23+) ומאתר חד-פעמית. */
    public static void resolveOrigin(final Activity a, final OriginCallback cb) {
        Origin o = getOrigin(a);
        if (o.type == TYPE_PROFILE) { cb.onResolved(o.lat, o.lon, AreaPrefs.getProfileLabel(a, o.slot)); return; }
        if (o.type == TYPE_ADDRESS) { cb.onResolved(o.lat, o.lon, o.name); return; }
        if (!LocationHelper.hasSupport(a)) { cb.onError(a.getString(R.string.geo_gps_off)); return; }
        if (!LocationHelper.hasPermission(a)) {
            pendingActivity = a;
            pendingCb = cb;
            a.requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            return;
        }
        locateGps(a, cb);
    }

    private static void locateGps(final Activity a, final OriginCallback cb) {
        if (gps != null) gps.stop();
        gps = new LocationHelper(a);
        Toast.makeText(a, R.string.nav_locating, Toast.LENGTH_SHORT).show();
        gps.locateOnce(new LocationHelper.Callback() {
            @Override public void onFix(Location l) {
                if (gone(a)) return;
                cb.onResolved(l.getLatitude(), l.getLongitude(), a.getString(R.string.nav_origin_gps));
            }
            @Override public void onError(int msgRes) {
                if (gone(a)) return;
                cb.onError(a.getString(msgRes));
            }
        }, GPS_TIMEOUT_MS);
    }

    /** ללקרוא מ-onRequestPermissionsResult של ה-Activity המארחת. מחזיר true אם הטיפול היה שלנו. */
    public static boolean onPermissionResult(int requestCode, int[] grantResults) {
        if (requestCode != REQ_LOC) return false;
        Activity a = pendingActivity;
        OriginCallback cb = pendingCb;
        pendingActivity = null;
        pendingCb = null;
        if (a == null || cb == null || gone(a)) return true;
        boolean ok = false;
        if (grantResults != null) for (int g : grantResults) if (g == PackageManager.PERMISSION_GRANTED) ok = true;
        if (ok) locateGps(a, cb);
        else cb.onError(a.getString(R.string.geo_gps_perm_denied));
        return true;
    }

    // ------------------------------------------------------------------ אפליקציות ניווט

    private static final String APP_ASK = "ask", APP_GMAPS = "gmaps", APP_WAZE = "waze", APP_OSMAND = "osmand",
            APP_ORGANIC = "organic", APP_MAPSME = "mapsme", APP_GEO = "geo", APP_INTERNAL = "internal";

    private static final String PKG_GMAPS = "com.google.android.apps.maps", PKG_WAZE = "com.waze",
            PKG_ORGANIC = "app.organicmaps", PKG_MAPSME = "com.mapswithme.maps.pro";
    private static final String[] PKG_OSMAND = {"net.osmand.plus", "net.osmand"};

    private static boolean pkgInstalled(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String osmandPkg(Context c) {
        for (String p : PKG_OSMAND) if (pkgInstalled(c, p)) return p;
        return null;
    }

    private static String pkgOf(Context c, String key) {
        if (APP_GMAPS.equals(key)) return PKG_GMAPS;
        if (APP_WAZE.equals(key)) return PKG_WAZE;
        if (APP_ORGANIC.equals(key)) return PKG_ORGANIC;
        if (APP_MAPSME.equals(key)) return PKG_MAPSME;
        if (APP_OSMAND.equals(key)) return osmandPkg(c);
        return null;
    }

    private static boolean isInstalled(Context c, String key) {
        return pkgOf(c, key) != null && pkgInstalled(c, pkgOf(c, key));
    }

    private static int labelRes(String key) {
        if (APP_GMAPS.equals(key)) return R.string.nav_app_gmaps;
        if (APP_WAZE.equals(key)) return R.string.nav_app_waze;
        if (APP_OSMAND.equals(key)) return R.string.nav_app_osmand;
        if (APP_ORGANIC.equals(key)) return R.string.nav_app_organic;
        if (APP_MAPSME.equals(key)) return R.string.nav_app_mapsme;
        if (APP_GEO.equals(key)) return R.string.nav_app_geo;
        if (APP_INTERNAL.equals(key)) return R.string.nav_app_internal;
        return R.string.nav_app_ask;
    }

    /** אייקוני האפליקציות המותקנות (null לשורות בלי אפליקציה: ברירת מחדל/אופליין). */
    private static android.graphics.drawable.Drawable[] iconsFor(Context c, List<String> keys) {
        android.graphics.drawable.Drawable[] out = new android.graphics.drawable.Drawable[keys.size()];
        PackageManager pm = c.getPackageManager();
        for (int i = 0; i < out.length; i++) {
            try {
                String k = keys.get(i);
                if (APP_GEO.equals(k)) {
                    // אפליקציית מפות כלשהי שמטפלת ב-geo: (אייקון הראשונה שאינה מוכרת)
                    List<ResolveInfo> l = pm.queryIntentActivities(
                            new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=0,0")), 0);
                    for (ResolveInfo ri : l) {
                        String p = ri.activityInfo.packageName;
                        if (!PKG_GMAPS.equals(p) && !PKG_WAZE.equals(p) && !PKG_ORGANIC.equals(p)
                                && !PKG_MAPSME.equals(p) && !isOsmand(p)) {
                            out[i] = ri.loadIcon(pm);
                            break;
                        }
                    }
                } else {
                    String pkg = pkgOf(c, k);
                    if (pkg != null) out[i] = pm.getApplicationIcon(pkg);
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    private static final String[] EXTERNAL ={APP_WAZE, APP_GMAPS, APP_OSMAND, APP_ORGANIC, APP_MAPSME};

    /** האם קיימת אפליקציה (שאינה אחת המוכרות) שמטפלת ב-geo:. */
    private static boolean hasOtherGeoApp(Context c) {
        try {
            List<ResolveInfo> l = c.getPackageManager().queryIntentActivities(
                    new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=0,0")), 0);
            for (ResolveInfo ri : l) {
                String p = ri.activityInfo.packageName;
                if (!PKG_GMAPS.equals(p) && !PKG_WAZE.equals(p) && !PKG_ORGANIC.equals(p)
                        && !PKG_MAPSME.equals(p) && !isOsmand(p)) return true;
            }
        } catch (Exception ignored) { }
        return false;
    }

    private static boolean isOsmand(String p) {
        for (String s : PKG_OSMAND) if (s.equals(p)) return true;
        return false;
    }

    /** ההעדפה השמורה, מנורמלת: אפליקציה שהוסרה -> "שאל בכל פעם". */
    private static String getPrefKey(Context c) {
        String k = prefs(c).getString(K_APP, APP_ASK);
        if (APP_INTERNAL.equals(k) || APP_ASK.equals(k)) return k;
        if (APP_GEO.equals(k)) return hasOtherGeoApp(c) ? k : APP_ASK;
        for (String e : EXTERNAL) if (e.equals(k)) return isInstalled(c, k) ? k : APP_ASK;
        return APP_ASK;
    }

    /** שם ההעדפה הנוכחית (לשורת הגדרות). */
    public static String getAppLabel(Context c) {
        return c.getString(labelRes(getPrefKey(c)));
    }

    /** דיאלוג בחירת אפליקציית הניווט המועדפת (מציג רק מה שמותקן). */
    public static void showAppChooser(final Activity a, final Runnable onChanged) {
        final List<String> keys = new ArrayList<String>();
        keys.add(APP_ASK);
        for (String k : EXTERNAL) if (isInstalled(a, k)) keys.add(k);
        if (hasOtherGeoApp(a)) keys.add(APP_GEO);
        keys.add(APP_INTERNAL);
        String cur = getPrefKey(a);
        CharSequence[] labels = new CharSequence[keys.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = a.getString(labelRes(keys.get(i))) + (keys.get(i).equals(cur) ? " (נבחר)" : "");
        }
        Dialogs.list(a, a.getString(R.string.nav_app_pick_title), labels, iconsFor(a, keys), new Dialogs.OnChoose() {
            @Override public void onChoose(int index) {
                prefs(a).edit().putString(K_APP, keys.get(index)).apply();
                if (onChanged != null) onChanged.run();
            }
        });
    }

    // ------------------------------------------------------------------ התחלת ניווט

    /** מתחיל ניווט ליעד: לפי ההעדפה, או דיאלוג "פתח ב:"; בלי אף אפליקציה - DirectionActivity. */
    public static void start(final Activity a, final double destLat, final double destLon, final String destName) {
        final Origin o = getOrigin(a);
        String pref = getPrefKey(a);
        if (APP_INTERNAL.equals(pref)) { openDirection(a, destLat, destLon, destName, o); return; }
        if (!APP_ASK.equals(pref)) {
            if (launch(a, pref, destLat, destLon, destName, o)) return;
        }
        final List<String> keys = new ArrayList<String>();
        for (String k : EXTERNAL) if (isInstalled(a, k)) keys.add(k);
        if (hasOtherGeoApp(a)) keys.add(APP_GEO);
        if (keys.isEmpty()) { openDirection(a, destLat, destLon, destName, o); return; }
        keys.add(APP_INTERNAL);
        // (הוסרה השורה "אפליקציית ניווט..." שפתחה רשימה זהה; ברירת מחדל נקבעת בלחיצה ארוכה על "נווט"/בהגדרות)
        CharSequence[] labels = new CharSequence[keys.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = a.getString(labelRes(keys.get(i)));
        Dialogs.list(a, a.getString(R.string.nav_open_in), labels, iconsFor(a, keys), new Dialogs.OnChoose() {
            @Override public void onChoose(int index) {
                String k = keys.get(index);
                if (APP_INTERNAL.equals(k)) {
                    openDirection(a, destLat, destLon, destName, o);
                } else if (!launch(a, k, destLat, destLon, destName, o)) {
                    Toast.makeText(a, R.string.nav_open_failed, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    // ------------------------------------------------------------------ הודעות שגיאה ידידותיות

    /** טקסט עברי ברור לשגיאת HTTP לפי הקוד. */
    public static String httpErrorText(int code) {
        if (code == 429) return "נשלחו יותר מדי בקשות לשרת. נסו שוב בעוד דקה";
        if (code == 400 || code == 404) return "השרת לא הצליח לחשב מסלול בין הנקודות האלה";
        if (code >= 500) return "השרת אינו זמין כרגע. נסו שוב מאוחר יותר";
        return "השרת החזיר תשובה לא צפויה (קוד " + code + ")";
    }

    private static boolean hasHebrew(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0x0590 && ch <= 0x05FF) return true;
        }
        return false;
    }

    /** ממיר חריגת רשת להודעה בעברית (בלי טקסט טכני/אנגלי). הודעות עבריות שכבר נוסחו - נשמרות. */
    public static String friendlyError(Throwable e) {
        Throwable t = e;
        for (int i = 0; i < 5 && t != null; i++) {
            if (t instanceof java.net.UnknownHostException || t instanceof java.net.NoRouteToHostException
                    || t instanceof java.net.ConnectException) {
                return "אין חיבור לאינטרנט או שהשרת אינו זמין. בדקו את החיבור ונסו שוב";
            }
            if (t instanceof java.net.SocketTimeoutException) {
                return "תם הזמן הקצוב לתשובה מהשרת. נסו שוב";
            }
            if (t instanceof javax.net.ssl.SSLException) {
                return "לא ניתן ליצור חיבור מאובטח לשרת (בדקו שהתאריך והשעה במכשיר נכונים)";
            }
            t = t.getCause();
        }
        if (e != null && hasHebrew(e.getMessage())) return e.getMessage();
        if (e instanceof java.io.IOException) return "אירעה שגיאת תקשורת. נסו שוב";
        return "אירעה שגיאה לא צפויה. נסו שוב";
    }

    private static String coord(double v) {
        return String.format(Locale.US, "%.6f", v);
    }

    /** פותח אפליקציה חיצונית. false אם לא נפתחה. */
    private static boolean launch(Activity a, String key, double lat, double lon, String name, Origin o) {
        String dest = coord(lat) + "," + coord(lon);
        Intent i;
        if (APP_WAZE.equals(key)) {
            i = new Intent(Intent.ACTION_VIEW, Uri.parse("waze://?ll=" + dest + "&navigate=yes"));
            i.setPackage(PKG_WAZE);
        } else if (APP_GMAPS.equals(key)) {
            String url = "https://www.google.com/maps/dir/?api=1&destination=" + dest + "&travelmode=walking";
            if (o.type != TYPE_GPS) url += "&origin=" + coord(o.lat) + "," + coord(o.lon);
            i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.setPackage(PKG_GMAPS);
        } else if (APP_OSMAND.equals(key)) {
            String pkg = osmandPkg(a);
            if (pkg == null) return false;
            i = null;
            // OsmAnd קורא את היעד בשמות פרמטרים שונים בין גרסאות/סכמות (lat/lon, end_lat/end_lon, dest_lat/dest_lon),
            // ולכן שולחים את כולם יחד - פרמטר לא מוכר פשוט מתעלמים ממנו. נקודת מוצא רק כשהיא לא ה-GPS.
            String q = "lat=" + coord(lat) + "&lon=" + coord(lon)
                    + "&end_lat=" + coord(lat) + "&end_lon=" + coord(lon)
                    + "&dest_lat=" + coord(lat) + "&dest_lon=" + coord(lon);
            if (name != null && name.length() > 0) q += "&end_name=" + Uri.encode(name);
            if (o.type != TYPE_GPS) {
                q += "&start_lat=" + coord(o.lat) + "&start_lon=" + coord(o.lon);
            }
            q += "&profile=pedestrian&force=true";
            // מנסים לפתוח ישירות (בלי resolveActivity, שנכשל לעיתים בגלל חשיפת חבילות) ועוברים לבא בתור
            String[] schemes = {"osmandmaps://navigate?", "https://osmand.net/map/navigate?", "osmand.api://navigate?"};
            for (String sc : schemes) {
                Intent oi = new Intent(Intent.ACTION_VIEW, Uri.parse(sc + q));
                oi.setPackage(pkg);
                try {
                    a.startActivity(oi);
                    // osmand.api פועל ברקע בלי להציג מסך - מביאים את OsmAnd לחזית
                    if (sc.startsWith("osmand.api")) {
                        Intent li = a.getPackageManager().getLaunchIntentForPackage(pkg);
                        if (li != null) a.startActivity(li);
                    }
                    return true;
                } catch (RuntimeException ignored) { }
            }
            if (i == null) {
                i = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + dest + "&mode=w"));
                i.setPackage(pkg);
                if (i.resolveActivity(a.getPackageManager()) == null) i = geoIntent(lat, lon, name, pkg);
            }
        } else if (APP_ORGANIC.equals(key)) {
            i = geoIntent(lat, lon, name, PKG_ORGANIC);
        } else if (APP_MAPSME.equals(key)) {
            i = geoIntent(lat, lon, name, PKG_MAPSME);
        } else if (APP_GEO.equals(key)) {
            i = Intent.createChooser(geoIntent(lat, lon, name, null), a.getString(R.string.nav_open_in));
        } else {
            return false;
        }
        try {
            a.startActivity(i);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Intent geoIntent(double lat, double lon, String name, String pkg) {
        String label = name == null ? "" : Uri.encode(name);
        Intent i = new Intent(Intent.ACTION_VIEW,
                Uri.parse("geo:" + coord(lat) + "," + coord(lon) + "?q=" + coord(lat) + "," + coord(lon)
                        + (label.length() > 0 ? "(" + label + ")" : "")));
        if (pkg != null) i.setPackage(pkg);
        return i;
    }

    /** פותח את מסך "כיוון ומרחק" האופליין. */
    public static void openDirection(Activity a, double destLat, double destLon, String destName, Origin o) {
        Intent i = new Intent(a, DirectionActivity.class);
        i.putExtra(DirectionActivity.EXTRA_DEST_LAT, destLat);
        i.putExtra(DirectionActivity.EXTRA_DEST_LON, destLon);
        i.putExtra(DirectionActivity.EXTRA_DEST_NAME, destName);
        i.putExtra(DirectionActivity.EXTRA_ORIGIN_GPS, o.type == TYPE_GPS);
        if (o.type != TYPE_GPS) {
            i.putExtra(DirectionActivity.EXTRA_ORIGIN_LAT, o.lat);
            i.putExtra(DirectionActivity.EXTRA_ORIGIN_LON, o.lon);
            i.putExtra(DirectionActivity.EXTRA_ORIGIN_LABEL, getOriginLabel(a));
        }
        a.startActivity(i);
    }
}
