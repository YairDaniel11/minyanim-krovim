package com.meir.minyanimkrovim;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends BaseActivity {

    private static final int REQUEST_CODE_NOTIF_PERMISSION = 1002;
    private static final int REQUEST_CODE_LOC_NEARBY = 1003;
    private LocationHelper nearbyLocator;
    private static final long REFRESH_INTERVAL_MS = 30_000;

    /** מניין שכבר התחיל עדיין "רלוונטי" עד כמה דקות לאחר תחילתו, לפי סוג התפילה. */
    private static final int VISIBLE_AFTER_START_SHACHARIT = 30;
    private static final int VISIBLE_AFTER_START_OTHER = 5;

    private TextView tvLocation, tvNextTitle, tvNext, tvLastTitle, tvLast, tvAllTitle, tvEmpty;
    private LinearLayout dayRow;
    private LinearLayout listMinyanim;
    private final List<Button> dayButtons = new ArrayList<>();
    private int selectedDayOfWeek;
    /** נשאר true עד שהמשתמש בוחר יום אחר שאינו היום - אז "היום" ממשיך לעקוב אחרי התאריך (חצות). */
    private boolean followToday = true;
    /** התאריך (שנה*1000+יום בשנה) שבו חושב "היום" לאחרונה - לזיהוי חציית חצות. */
    private int lastDateKey = -1;
    /** הדיאלוג/הגיליון הפתוח כעת - נסגר ב-onPause/onDestroy כדי לא לדלוף חלון. */
    private Dialog openDialog;
    /** דיאלוג בחירת תזכורת - נפתח מעל גיליון המניין (openDialog), לכן שדה נפרד כדי לא לאבד את הגיליון. */
    private Dialog reminderDialog;

    // ---- העדפות תצוגה, כרטיסיות מיקום, צ'יפים, באנר עדכון ----
    private static final String VIEW_PREFS = "view_prefs";
    private static final String KEY_DEFAULT_FILTER = "default_filter";
    private static final String KEY_UPDATE_VERSION = "update_version";   // "1.N" של העדכון האחרון שנמצא
    private static final String KEY_UPDATE_URL = "update_url";
    private static final String KEY_UPDATE_APK = "update_apk";       // קובץ ה-APK בשחרור (להורדה מתוך האפליקציה)
    private static final String KEY_UPDATE_SIZE = "update_size";
    private static final String KEY_UPDATE_DISMISSED = "update_dismissed"; // מספר הגרסה האחרונה שנדחתה ("אח\"כ")
    static final String DEFAULT_RELEASES_URL =
            "https://github.com/YairDaniel11/minyanim-krovim/releases/latest";

    private static final String FILTER_NEAR = "near";
    private static final String FILTER_ALL = "all";
    /** צ'יפים: "קרובה" אינה צ'יפ - היא ברירת המחדל (אין צ'יפ נבחר); לחיצה על הצ'יפ הנבחר שוב חוזרת אליה. */
    private static final String[] FILTER_KEYS = {FILTER_ALL, "shacharit", "mincha", "arvit"};

    /** תאריך (dateKey) שבו המשתמש הסתיר את באנר החג - מוסתר עד חצות. */
    private static final String KEY_HOLIDAY_DISMISSED = "holiday_dismissed_date";
    private LinearLayout holidayBanner;
    private TextView tvHolidayText;
    /** "המניין הקרוב" שחושב ב-refresh האחרון (ביום הנוכחי; אחרת null) - לקיצור האייקון. */
    private MinyanEntry lastNext;
    /** הרשימה המוצגת כעת (אחרי סינון והצמדת מועדפים) - למציאת שורה לגלילה. */
    private List<MinyanEntry> shownEntries = new ArrayList<>();
    private LinearLayout profileTabs, updateBanner;
    private ChipFlowLayout chipRow;
    private TextView tvUpdateText;
    private final TextView[] tabTexts = new TextView[AreaPrefs.PROFILE_COUNT];
    private final View[] tabLines = new View[AreaPrefs.PROFILE_COUNT];
    private final TextView[] chips = new TextView[FILTER_KEYS.length];
    private String currentFilter = FILTER_NEAR;
    /** מניני היום שנבחר (ממוינים, לפני סינון תצוגה) - למילוי הגיליון התחתון. */
    private List<MinyanEntry> sheetEntries = new ArrayList<>();

    private boolean firstLoadDone = false;
    private final Handler handler = new Handler();
    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, REFRESH_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setHeaderAction("⋮", new Runnable() { @Override public void run() { showMainMenu(); } });

        tvLocation = (TextView) findViewById(R.id.tvLocation);
        tvNextTitle = (TextView) findViewById(R.id.tvNextTitle);
        tvNext = (TextView) findViewById(R.id.tvNext);
        tvLastTitle = (TextView) findViewById(R.id.tvLastTitle);
        tvLast = (TextView) findViewById(R.id.tvLast);
        tvAllTitle = (TextView) findViewById(R.id.tvAllTitle);
        tvEmpty = (TextView) findViewById(R.id.tvEmpty);
        dayRow = (LinearLayout) findViewById(R.id.dayRow);
        listMinyanim = (LinearLayout) findViewById(R.id.listMinyanim);
        profileTabs = (LinearLayout) findViewById(R.id.profileTabs);
        chipRow = (ChipFlowLayout) findViewById(R.id.chipRow);
        updateBanner = (LinearLayout) findViewById(R.id.updateBanner);
        tvUpdateText = (TextView) findViewById(R.id.tvUpdateText);
        holidayBanner = (LinearLayout) findViewById(R.id.holidayBanner);
        tvHolidayText = (TextView) findViewById(R.id.tvHolidayText);
        findViewById(R.id.btnHolidayDismiss).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // מסתיר עד חצות: נשמר התאריך של היום; ביום הבא הבאנר חוזר (אם יש חג)
                viewPrefs().edit().putInt(KEY_HOLIDAY_DISMISSED, dateKey(AppClock.now())).apply();
                updateHolidayBanner();
            }
        });

        AppClock.init(this);
        selectedDayOfWeek = AppClock.now().get(Calendar.DAY_OF_WEEK);
        lastDateKey = dateKey(AppClock.now());
        // תמיד נפתחים במצב "קרובה" (ברירת המחדל); הסינון שנבחר אינו נשמר. ערך ישן שנשמר (גם "near") מתעלמים ממנו.
        currentFilter = FILTER_NEAR;
        buildDayRow();
        buildChips();
        buildUpdateBannerButtons();
        requestNotificationPermissionIfNeeded();
        // המסך מצויר קודם בצבעי הערכה עם "טוען נתונים..."; הטעינה בפועל (חסימה קצרה) ב-onResume אחרי הציור הראשון
        showEmpty(getString(R.string.label_loading));
        handleNextMinyanShortcut();
    }

    /** האקטיביטי כבר פתוח והמשתמש לחץ על הקיצור "המניין הקרוב" באייקון. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (isGone()) return;
        refresh();
        handleNextMinyanShortcut();
    }

    /**
     * קיצור האייקון (ShortcutIntents): עובר ליום הנוכחי, גולל למניין הקרוב ופותח את הגיליון שלו.
     * אין מניין קרוב היום - נשארים במצב הרגיל. הפעולה נצרכת כדי שלא תחזור בסיבוב מסך.
     */
    private void handleNextMinyanShortcut() {
        Intent in = getIntent();
        if (!ShortcutIntents.isNextMinyan(in)) return;
        int slot = in.getIntExtra(ShortcutIntents.EXTRA_PROFILE, -1);
        boolean sheet = in.getBooleanExtra(ShortcutIntents.EXTRA_SHEET, true);
        ShortcutIntents.consume(in);
        if (slot >= 0 && slot < AreaPrefs.PROFILE_COUNT && AreaPrefs.hasProfile(this, slot)
                && AreaPrefs.getActiveProfile(this) != slot) {
            AreaPrefs.activateProfileAndReschedule(this, slot);
        }
        followToday = true;
        selectedDayOfWeek = AppClock.now().get(Calendar.DAY_OF_WEEK);
        refresh();
        final MinyanEntry next = lastNext;
        if (next == null) return; // אין עוד מניינים - מצב רגיל
        final int idx = shownEntries.indexOf(next);
        final View sv = findScrollParent();
        if (idx >= 0 && sv instanceof ScrollView) {
            sv.post(new Runnable() {
                @Override public void run() {
                    View row = listMinyanim.getChildAt(idx);
                    if (row != null) {
                        ((ScrollView) sv).scrollTo(0, Math.max(0, listMinyanim.getTop() + row.getTop() - 20));
                        row.requestFocus();
                    }
                }
            });
        }
        if (sheet) showMinyanSheet(next);
    }

    private View findScrollParent() {
        View p = (View) listMinyanim.getParent();
        while (p != null && !(p instanceof ScrollView) && p.getParent() instanceof View) {
            p = (View) p.getParent();
        }
        return p;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (NavigationHelper.onPermissionResult(requestCode, grantResults)) return;
        if (requestCode == REQUEST_CODE_LOC_NEARBY) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) showNearbyByGps();
            else Toast.makeText(this, R.string.geo_gps_perm_denied, Toast.LENGTH_LONG).show();
        }
    }

    /**
     * תפריט: בתי כנסת קרובים - לפי ההגדרה: המיקום של המכשיר (GPS), או כתובת שמקלידים בחלונית חיפוש
     * (הכתובת משמשת רק לחיפוש הזה ולא נשמרת). בחירת בית כנסת מפעילה ניווט אליו.
     */
    private void showNearbyShuls() {
        String mode = AreaPrefs.getNearbyMode(this);
        if (AreaPrefs.NEARBY_ASK.equals(mode)) {
            CharSequence[] items = {getString(R.string.nearby_mode_gps), getString(R.string.nearby_mode_address)};
            dismissOpenDialog();
            openDialog = Dialogs.list(this, getString(R.string.settings_nearby_mode_title), items, new Dialogs.OnChoose() {
                @Override public void onChoose(int i) {
                    if (i == 0) showNearbyByGps();
                    else showNearbyByAddress();
                }
            });
            return;
        }
        if (AreaPrefs.NEARBY_ADDRESS.equals(mode)) showNearbyByAddress();
        else showNearbyByGps();
    }

    /** חלונית חיפוש כתובת; הכתובת משמשת רק לרשימה הזו ולא נשמרת. */
    private void showNearbyByAddress() {
        dismissOpenDialog();
        AddressPicker.show(this, new AddressPicker.OnPick() {
            @Override public void onPick(AddressGeocoder.Result r) {
                if (isGone()) return;
                showNearbyList(r.lat, r.lon, r.label);
            }
        });
    }

    /** בתי כנסת הקרובים למיקום הנוכחי של המכשיר (GPS). */
    private void showNearbyByGps() {
        if (!LocationHelper.hasSupport(this)) {
            Toast.makeText(this, R.string.geo_gps_off, Toast.LENGTH_LONG).show();
            return;
        }
        if (!LocationHelper.hasPermission(this)) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_CODE_LOC_NEARBY);
            return;
        }
        Toast.makeText(this, R.string.geo_gps_wait, Toast.LENGTH_LONG).show();
        if (nearbyLocator == null) nearbyLocator = new LocationHelper(this);
        nearbyLocator.locateOnce(new LocationHelper.Callback() {
            @Override public void onFix(android.location.Location l) {
                if (isGone()) return;
                showNearbyList(l.getLatitude(), l.getLongitude(), null);
            }
            @Override public void onError(int msgRes) {
                if (isGone()) return;
                Toast.makeText(MainActivity.this, msgRes, Toast.LENGTH_LONG).show();
            }
        }, 30000);
    }

    /** place = שם המקום לכותרת (null = המיקום הנוכחי). */
    private void showNearbyList(double lat, double lon, String place) {
        List<MinyanDataStore.ShulInfo> all;
        try {
            all = MinyanDataStore.listAllNational(this);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.label_load_error, e.getMessage()), Toast.LENGTH_LONG).show();
            return;
        }
        for (MinyanDataStore.ShulInfo si : all) si.distanceKm = MinyanDataStore.distanceKm(lat, lon, si.lat, si.lon);
        java.util.Collections.sort(all, new java.util.Comparator<MinyanDataStore.ShulInfo>() {
            @Override public int compare(MinyanDataStore.ShulInfo a, MinyanDataStore.ShulInfo b) {
                return Double.compare(a.distanceKm, b.distanceKm);
            }
        });
        final List<MinyanDataStore.ShulInfo> top = new ArrayList<MinyanDataStore.ShulInfo>(
                all.subList(0, Math.min(20, all.size())));
        if (top.isEmpty()) {
            Toast.makeText(this, R.string.nearby_none, Toast.LENGTH_LONG).show();
            return;
        }
        CharSequence[] items = new CharSequence[top.size()];
        for (int i = 0; i < items.length; i++) {
            MinyanDataStore.ShulInfo si = top.get(i);
            double km = si.distanceKm;
            String d = km < 1 ? (Math.round(km * 100) * 10) + " מ'" : String.format(Locale.US, "%.1f ק\"מ", km);
            items[i] = si.name + " - " + d;
        }
        dismissOpenDialog();
        String title = place == null || place.length() == 0 ? getString(R.string.nearby_title)
                : getString(R.string.nearby_title_place, place);
        openDialog = Dialogs.list(this, title, items, new Dialogs.OnChoose() {
            @Override public void onChoose(int i) {
                MinyanDataStore.ShulInfo si = top.get(i);
                NavigationHelper.start(MainActivity.this, si.lat, si.lon, si.name);
            }
        });
    }

    private static int dateKey(Calendar c) {
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR);
    }

    /** אם התאריך השתנה (חצות) והמשתמש עוקב אחרי "היום" - מזיז את היום שנבחר. */
    private void syncSelectedDayWithClock() {
        Calendar now = AppClock.now();
        int key = dateKey(now);
        if (key != lastDateKey) {
            lastDateKey = key;
            if (followToday) selectedDayOfWeek = now.get(Calendar.DAY_OF_WEEK);
        }
    }

    private boolean isGone() {
        return isFinishing() || (Build.VERSION.SDK_INT >= 17 && isDestroyed());
    }

    private void dismissOpenDialog() {
        if (reminderDialog != null) {
            try { reminderDialog.dismiss(); } catch (Exception ignored) { }
            reminderDialog = null;
        }
        if (openDialog != null) {
            try { openDialog.dismiss(); } catch (Exception ignored) { }
            openDialog = null;
        }
    }

    // ---- תפריט (מקש התפריט / המקש הימני / שלוש נקודות) - במקום שורת כפתורים שתופסת מקום במסך ----

    private void showMainMenu() {
        CharSequence[] items = {getString(R.string.btn_zmanim), getString(R.string.menu_nearby_shuls),
                getString(R.string.alarms_title), getString(R.string.report_menu), getString(R.string.btn_settings)};
        dismissOpenDialog();
        openDialog = Dialogs.list(this, getString(R.string.menu_more), items, new Dialogs.OnChoose() {
            @Override public void onChoose(int i) {
                if (i == 0) startActivity(new Intent(MainActivity.this, ZmanimActivity.class));
                else if (i == 1) showNearbyShuls();
                else if (i == 2) startActivity(new Intent(MainActivity.this, AlarmsActivity.class));
                else if (i == 3) showReportMenu();
                else startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
    }

    private void showReportMenu() {
        CharSequence[] items = {getString(R.string.report_menu_update), getString(R.string.report_menu_add)};
        dismissOpenDialog();
        openDialog = Dialogs.list(this, getString(R.string.report_menu), items, new Dialogs.OnChoose() {
            @Override public void onChoose(int i) {
                if (i == 1) startActivity(new Intent(MainActivity.this, ReportActivity.class));
                else startActivity(new Intent(MainActivity.this, ShulListActivity.class)
                        .putExtra(ShulListActivity.EXTRA_MODE, ShulListActivity.MODE_PICK_CENTER)
                        .putExtra(ShulListActivity.EXTRA_FOR_REPORT, true));
            }
        });
    }

    /** מקש התפריט / המקש הימני (soft right) פותחים את התפריט בעיצוב שלנו. */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int k = event.getKeyCode();
        if (k == android.view.KeyEvent.KEYCODE_MENU || k == android.view.KeyEvent.KEYCODE_SOFT_RIGHT) {
            if (event.getAction() == android.view.KeyEvent.ACTION_UP) showMainMenu();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 /* TIRAMISU */) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                        REQUEST_CODE_NOTIF_PERMISSION);
            }
        }
    }

    /**
     * בונה 7 כפתורי יום (א ב ג ד ה ו שבת) בשתי שורות קבועות ברוחב מלא
     * (4 בשורה העליונה, 3 בתחתונה) - כל הכפתורים ב-layout_weight=1, לא
     * ברוחב קבוע בתוך HorizontalScrollView. כך כל 7 הימים, כולל "שבת",
     * תמיד גלויים במלואם בכל רוחב מסך, בלי צורך בגלילה אופקית (שלא
     * עובדת בצורה אמינה בניווט מקשים פיזיים, ועלולה "להסתיר" את הכפתור
     * האחרון בשורה).
     */
    private void buildDayRow() {
        String[] letters = getResources().getStringArray(R.array.day_letters);
        dayRow.removeAllViews();
        dayButtons.clear();

        int todayDow = AppClock.now().get(Calendar.DAY_OF_WEEK);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = 6;
        row2.setLayoutParams(row2Lp);

        for (int i = 0; i < 7; i++) {
            final int calendarDow = i + 1; // Calendar.SUNDAY == 1
            Button b = new Button(this);
            b.setId(View.generateViewId()); // נדרש כדי ש-setNextFocusRightId/LeftId יוכלו לאתר את הכפתור
            b.setText(letters[i]);
            b.setTextSize(13);
            b.setPadding(2, 8, 2, 8);
            b.setAllCaps(false);
            if (calendarDow == todayDow) {
                b.setTypeface(b.getTypeface(), Typeface.BOLD);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(3, 0, 3, 0);
            b.setLayoutParams(lp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedDayOfWeek = calendarDow;
                    // בחירת יום אחר מהיום מפסיקה לעקוב; בחירת "היום" עצמו חוזרת לעקוב
                    followToday = calendarDow == AppClock.now().get(Calendar.DAY_OF_WEEK);
                    refresh();
                }
            });
            // מציג חיווי ברור (אותו עיצוב שימוש בכפתורי הגדרות/זמנים/רענון)
            // כשהכפתור מקבל פוקוס ממקשי הניווט - ראו updateDaySelectionColors.
            b.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    updateDaySelectionColors();
                }
            });
            (i < 4 ? row1 : row2).addView(b);
            dayButtons.add(b);
        }

        dayRow.addView(row1);
        dayRow.addView(row2);

        // שרשור ניווט ימין/שמאל בתוך כל שורה. הפריסה RTL הופכת אוטומטית את
        // הסדר החזותי של ילדי LinearLayout אופקי - כך שהכפתור הראשון שנוסף
        // (א) מוצג הכי מימין, והאחרון בשורה מוצג הכי משמאל. nextFocusRight/Left
        // הם לפי כיוון פיזי בפועל על המסך ולא הופכים אוטומטית עם RTL - לכן
        // משורשרים כאן בהתאם למיקום החזותי בפועל.
        chainRowFocus(row1);
        chainRowFocus(row2);
    }

    /** משרשר nextFocusRight/Left בין כפתורים עוקבים בשורה, לפי הסדר החזותי במסך RTL. */
    private void chainRowFocus(LinearLayout row) {
        int count = row.getChildCount();
        for (int i = 0; i < count; i++) {
            View current = row.getChildAt(i);
            if (i > 0) current.setNextFocusRightId(row.getChildAt(i - 1).getId());
            if (i < count - 1) current.setNextFocusLeftId(row.getChildAt(i + 1).getId());
        }
    }

    /** היום שנבחר = כפתור מלא (primary); שאר הימים = כפתור tonal. "היום" בפועל מודגש (bold) ובצבע primary. */
    private void updateDaySelectionColors() {
        int filled = resolveAttrDrawable(R.attr.bgFilled);
        int tonal = resolveAttrDrawable(R.attr.bgTonal);
        int onPrimary = resolveAttrColor(R.attr.m3OnPrimary);
        int onTonal = resolveAttrColor(R.attr.m3OnSecondaryContainer);
        int primary = resolveAttrColor(R.attr.m3Primary);
        int todayDow = AppClock.now().get(Calendar.DAY_OF_WEEK);
        for (int i = 0; i < dayButtons.size(); i++) {
            boolean selected = (i + 1) == selectedDayOfWeek;
            boolean isToday = (i + 1) == todayDow;
            Button b = dayButtons.get(i);
            b.setBackgroundResource(selected ? filled : tonal);
            b.setTextColor(selected ? onPrimary : (isToday ? primary : onTonal));
            b.setTypeface(null, isToday ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isRecreating()) return; // המסך נוצר מחדש - המופע החדש יטען את הרשימה
        handler.removeCallbacks(refreshRunnable);
        // השהיה קצרה בכניסה ראשונה - כדי שהמסך הצבוע + "טוען נתונים..." יצוירו לפני הטעינה
        handler.postDelayed(refreshRunnable, firstLoadDone ? 0 : 60);
        firstLoadDone = true;
        checkForUpdate();
        CommunityData.auto(this, new Runnable() { // עדכוני משתמשים חדשים, ודיווחים שמחכים לשליחה
            @Override public void run() { if (!isGone()) refresh(); }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshRunnable);
        dismissOpenDialog();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(refreshRunnable);
        NavigationHelper.cancel();
        dismissOpenDialog();
        super.onDestroy();
    }

    private void refresh() {
        syncSelectedDayWithClock(); // חצות: "היום" לא קופא
        updateHolidayBanner();
        lastNext = null;
        updateDaySelectionColors();
        updateProfileTabs();

        String location = MinyanDataStore.loadLocation(this);
        if (location.length() > 0) {
            tvLocation.setVisibility(View.VISIBLE);
            tvLocation.setText(location);
        } else {
            tvLocation.setVisibility(View.GONE);
        }

        if (MinyanDataStore.needsAreaSelection(this)) {
            showEmpty(getString(R.string.label_choose_area));
            return;
        }
        if (!MinyanDataStore.hasData(this)) {
            showEmpty(getString(R.string.label_no_data));
            return;
        }

        Calendar now = AppClock.now();
        List<MinyanEntry> all;
        try {
            all = MinyanDataStore.loadAll(this, now);
        } catch (Exception e) {
            showEmpty(getString(R.string.label_load_error, e.getMessage()));
            return;
        }

        boolean isToday = selectedDayOfWeek == now.get(Calendar.DAY_OF_WEEK);
        String dayType = MinyanDataStore.dayTypeForDayOfWeek(selectedDayOfWeek);
        int nowMinutes = MinyanDataStore.currentMinutesOfDay(now);

        List<MinyanEntry> dayEntries = MinyanDataStore.filterAndSortForToday(all, dayType);
        sheetEntries = dayEntries; // לגיליון התחתון: כל מניני היום, בלי סינון תצוגה
        updateChips();
        tvAllTitle.setVisibility(View.VISIBLE);
        tvEmpty.setVisibility(View.GONE);

        Set<MinyanEntry> highlighted = null;
        final boolean hadDayEntries = !dayEntries.isEmpty(); // לפני כל סינון - היו מניינים ביום הזה?
        boolean allPassed = false;

        if (isToday) {
            tvNextTitle.setVisibility(View.VISIBLE);
            tvNext.setVisibility(View.VISIBLE);
            tvLastTitle.setVisibility(View.VISIBLE);
            tvLast.setVisibility(View.VISIBLE);
            tvAllTitle.setText(R.string.label_all_minyanim_title);

            MinyanEntry next = MinyanDataStore.findNext(dayEntries, nowMinutes);
            MinyanEntry last = MinyanDataStore.findLast(dayEntries, nowMinutes);
            // כמה מניינים שמתחילים באותה שעה - מציגים ומדגישים את כולם, לא רק את הראשון
            List<MinyanEntry> nextGroup = MinyanDataStore.findSameTime(dayEntries, next);
            List<MinyanEntry> lastGroup = MinyanDataStore.findSameTime(dayEntries, last);
            highlighted = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<MinyanEntry, Boolean>());
            highlighted.addAll(nextGroup);
            lastNext = next;

            // שם בית הכנסת מודגש; רק "עוד X דקות" באדום (ב"האחרון" אין צביעה)
            if (next != null) {
                android.text.SpannableStringBuilder nb = new android.text.SpannableStringBuilder();
                for (MinyanEntry e : nextGroup) {
                    if (nb.length() > 0) nb.append('\n');
                    nb.append(describeNext(e, statusLine(e, nowMinutes)));
                }
                tvNext.setText(nb);
            } else {
                tvNext.setText(getString(R.string.no_next_minyan));
            }
            if (last != null) {
                android.text.SpannableStringBuilder lb = new android.text.SpannableStringBuilder();
                for (MinyanEntry e : lastGroup) {
                    if (lb.length() > 0) lb.append('\n');
                    lb.append(describeLast(e, statusLine(e, nowMinutes)));
                }
                tvLast.setText(lb);
            } else {
                tvLast.setText(getString(R.string.no_last_minyan));
            }

            // בסינון תפילה מפורש מוצגים כל מניני אותה תפילה ביום (גם שעברו) - אחרת "שחרית" בערב הציגה ריק
            if (!isPrayerFilter(currentFilter)) {
                dayEntries = filterVisibleForNow(dayEntries, nowMinutes);
                allPassed = hadDayEntries && dayEntries.isEmpty();
            }
        } else {
            tvNextTitle.setVisibility(View.GONE);
            tvNext.setVisibility(View.GONE);
            tvLastTitle.setVisibility(View.GONE);
            tvLast.setVisibility(View.GONE);
            String[] dayNames = getResources().getStringArray(R.array.day_full_names);
            tvAllTitle.setText(getString(R.string.label_all_minyanim_title_for_day,
                    dayNames[selectedDayOfWeek - 1]));
        }

        // סינון הצ'יפים חל על הרשימה בלבד ("המניין הקרוב" ו"האחרון" למעלה לא מושפעים)
        boolean hadEntries = hadDayEntries;
        dayEntries = applyChipFilter(dayEntries, isToday, now, nowMinutes);
        // מועדפים מוצמדים לראש הרשימה המוצגת - רק אחרי שחושבו "הקרוב" ו"האחרון" על הרשימה הממוינת לפי זמן
        dayEntries = pinFavoritesForPrayer(dayEntries, pinTypeFor(isToday, now, nowMinutes));

        if (dayEntries.isEmpty()) {
            shownEntries = new ArrayList<>();
            listMinyanim.setVisibility(View.GONE);
            tvEmpty.setVisibility(View.VISIBLE);
            // אין מניינים ליום הזה - שונה במפורש מ"לא נטען קובץ בכלל"
            tvEmpty.setText(!hadEntries ? R.string.label_no_entries_for_day
                    : allPassed ? R.string.main_no_more_today
                    : R.string.main_filter_empty);
        } else {
            tvEmpty.setVisibility(View.GONE);
            listMinyanim.setVisibility(View.VISIBLE);
            populateList(dayEntries, isToday ? nowMinutes : -1, highlighted);
        }
    }

    /** מדלג על מניינים שהתחילו כבר מזמן (לא רלוונטיים יותר) - שחרית עד 30 דקות אחרי, מנחה/ערבית עד 5. */
    private List<MinyanEntry> filterVisibleForNow(List<MinyanEntry> sortedToday, int nowMinutes) {
        List<MinyanEntry> visible = new ArrayList<>();
        for (MinyanEntry e : sortedToday) {
            if (e.minutesOfDay >= nowMinutes) {
                visible.add(e);
                continue;
            }
            int agoMinutes = nowMinutes - e.minutesOfDay;
            int threshold = "shacharit".equals(e.prayerType)
                    ? VISIBLE_AFTER_START_SHACHARIT : VISIBLE_AFTER_START_OTHER;
            if (agoMinutes <= threshold) visible.add(e);
        }
        return visible;
    }

    private static boolean isPrayerFilter(String f) {
        return "shacharit".equals(f) || "mincha".equals(f) || "arvit".equals(f);
    }

    /** סוג התפילה שמצמידים בו מועדפים לראש: תפילה נבחרת; ב"קרובה"/"הכל" ביום הנוכחי - התפילה הקרובה; אחרת null (בלי הצמדה). */
    private String pinTypeFor(boolean isToday, Calendar now, int nowMinutes) {
        if (isPrayerFilter(currentFilter)) return currentFilter;
        return isToday ? nearPrayerType(now, nowMinutes) : null;
    }

    /** מועדפים מוצמדים לראש רק ברשומות מסוג התפילה הרלוונטית; שאר התפילות שלהם נשארות במקומן לפי שעה. */
    private List<MinyanEntry> pinFavoritesForPrayer(List<MinyanEntry> list, String type) {
        if (type == null) return new ArrayList<>(list);
        Set<String> favs = FavoritesStore.getAll(this);
        if (favs.isEmpty()) return new ArrayList<>(list);
        List<MinyanEntry> top = new ArrayList<>();
        List<MinyanEntry> rest = new ArrayList<>();
        for (MinyanEntry e : list) {
            if (type.equals(e.prayerType) && favs.contains(FavoritesStore.keyOf(e))) top.add(e); else rest.add(e);
        }
        top.addAll(rest);
        return top;
    }

    private void showEmpty(String message) {
        tvNextTitle.setVisibility(View.GONE);
        tvNext.setVisibility(View.GONE);
        tvLastTitle.setVisibility(View.GONE);
        tvLast.setVisibility(View.GONE);
        tvAllTitle.setVisibility(View.GONE);
        chipRow.setVisibility(View.GONE);
        tvEmpty.setText(message);
        listMinyanim.setVisibility(View.GONE);
        tvEmpty.setVisibility(View.VISIBLE);
    }

    /** טקסט "המניין הקרוב": שם בית הכנסת מודגש, ורק "עוד X דקות" (הסטטוס) באדום (colorNext). */
    private CharSequence describeNext(MinyanEntry entry, String status) {
        String base = describeEntry(entry);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(base + " - " + status);
        sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, entry.shulName.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int st = base.length() + 3;
        sb.setSpan(new android.text.style.ForegroundColorSpan(resolveAttrColor(R.attr.colorNext)),
                st, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    /** "המניין האחרון": שם בית הכנסת מודגש, השאר בצבע הרגיל. */
    private CharSequence describeLast(MinyanEntry entry, String status) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(
                describeEntry(entry) + " - " + status);
        sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, entry.shulName.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sb;
    }

    private String describeEntry(MinyanEntry entry) {
        String nusachPart = entry.nusach.length() > 0 ? " (" + entry.nusach + ")" : "";
        return entry.shulName + nusachPart + " - " + entry.prayerLabel(this) + " - " + entry.timeLabel();
    }

    private String statusLine(MinyanEntry entry, int nowMinutes) {
        int diff = entry.minutesOfDay - nowMinutes;
        if (diff == 0) return getString(R.string.starts_now);
        boolean future = diff > 0;
        int total = Math.abs(diff);
        int hours = total / 60;
        int minutes = total % 60;

        if (hours == 0) {
            if (minutes == 1) return getString(future ? R.string.starts_in_one_minute : R.string.started_one_minute_ago);
            return getString(future ? R.string.starts_in_minutes : R.string.started_minutes_ago, minutes);
        }
        if (hours == 1) {
            if (minutes == 0) return getString(future ? R.string.starts_in_one_hour : R.string.started_one_hour_ago);
            if (minutes == 1) return getString(future ? R.string.starts_in_one_hour_one_minute : R.string.started_one_hour_one_minute_ago);
            return getString(future ? R.string.starts_in_one_hour_minutes : R.string.started_one_hour_minutes_ago, minutes);
        }
        if (minutes == 0) return getString(future ? R.string.starts_in_hours : R.string.started_hours_ago, hours);
        if (minutes == 1) return getString(future ? R.string.starts_in_hours_one_minute : R.string.started_hours_one_minute_ago, hours);
        return getString(future ? R.string.starts_in_hours_minutes : R.string.started_hours_minutes_ago, hours, minutes);
    }

    /** ממלא ידנית את מיכל הרשימה (LinearLayout רגיל בתוך ה-ScrollView הראשי - לא ListView). */
    private void populateList(List<MinyanEntry> entries, int nowMinutes, Set<MinyanEntry> highlighted) {
        // חתימת מבנה: אם התוכן (חוץ מטקסט "לפני X דקות") לא השתנה - מעדכנים רק את שורות הסטטוס
        // במקום לבנות מחדש. בנייה מחדש בכל 30 שניות איבדה פוקוס וגרמה לגלילה "לקפוץ" באמצע הרשימה.
        shownEntries = entries;
        // מצב מועדפים / תגית מיוחדת / שינוי אחרון - מחושבים פעם אחת לכל רשומה ונכללים בחתימה
        final Set<String> favs = FavoritesStore.getAll(this);
        final int n = entries.size();
        final boolean[] favFlags = new boolean[n];
        final String[] tags = new String[n];
        final ChangeTracker.EntryChange[] changes = new ChangeTracker.EntryChange[n];
        StringBuilder sb = new StringBuilder();
        sb.append(nowMinutes >= 0).append('|').append(resolveAttrDrawable(R.attr.bgCard)).append('|')
                .append(currentFilter).append('|')
                .append(resolveAttrColor(R.attr.colorNext)).append('|')
                .append(resolveAttrColor(R.attr.m3Primary)).append('|');
        for (int i = 0; i < n; i++) {
            MinyanEntry e = entries.get(i);
            favFlags[i] = favs.contains(FavoritesStore.keyOf(e));
            tags[i] = SpecialTags.tagLabel(this, e);
            changes[i] = ChangeTracker.getChangeFor(this, e);
            sb.append(e.shulId).append('#').append(e.shulName).append('~').append(e.nusach).append('~').append(e.prayerLabel(this))
                    .append('~').append(e.timeLabel()).append('~').append(highlighted != null && highlighted.contains(e))
                    .append('~').append(favFlags[i]).append('~').append(tags[i])
                    .append('~').append(e.communityDate)
                    .append('~').append(changes[i] == null ? "" : changes[i].type + changes[i].oldTime).append(';');
        }
        String signature = sb.toString();
        if (signature.equals(listSignature) && listMinyanim.getChildCount() == entries.size()) {
            if (nowMinutes >= 0) {
                for (int i = 0; i < entries.size(); i++) {
                    TextView st = (TextView) listMinyanim.getChildAt(i).findViewById(R.id.tvStatusLine);
                    String s = statusLine(entries.get(i), nowMinutes);
                    if (!s.contentEquals(st.getText())) st.setText(s);
                    TextView badge = (TextView) listMinyanim.getChildAt(i).findViewById(R.id.tvBadge);
                    String bt = badgeText(entries.get(i), nowMinutes);
                    if (!bt.contentEquals(badge.getText())) badge.setText(bt);
                }
            }
            return;
        }
        listSignature = signature;

        // שמירת פוקוס וגלילה לפני הבנייה מחדש, ושחזורם אחריה
        View focused = listMinyanim.getFocusedChild();
        int focusedIndex = focused != null ? listMinyanim.indexOfChild(focused) : -1;
        View scrollParent = (View) listMinyanim.getParent();
        while (scrollParent != null && !(scrollParent instanceof android.widget.ScrollView)
                && scrollParent.getParent() instanceof View) {
            scrollParent = (View) scrollParent.getParent();
        }
        final android.widget.ScrollView sv = scrollParent instanceof android.widget.ScrollView
                ? (android.widget.ScrollView) scrollParent : null;
        final int savedScrollY = sv != null ? sv.getScrollY() : 0;
        // חוסם מתן פוקוס אוטומטי לילד הראשון ב-removeAllViews/addView (גורם לקפיצת גלילה)
        int oldFocusability = listMinyanim.getDescendantFocusability();
        listMinyanim.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);

        listMinyanim.removeAllViews();
        LayoutInflater inflater = getLayoutInflater();

        int cardDrawable = resolveAttrDrawable(R.attr.bgCard);
        int mainTextColor = resolveAttrColor(R.attr.colorTextMain);
        int secondaryTextColor = resolveAttrColor(R.attr.colorTextSecondary);
        int nextColor = resolveAttrColor(R.attr.colorNext); // אדום - הדגשת המניין הקרוב
        int primaryColor = resolveAttrColor(R.attr.m3Primary);
        int onPrimaryColor = resolveAttrColor(R.attr.m3OnPrimary);
        final float density = getResources().getDisplayMetrics().density;

        final int amberBg = amberBg(), amberFg = amberFg();
        for (int idx = 0; idx < n; idx++) {
            final MinyanEntry entry = entries.get(idx);
            View row = inflater.inflate(R.layout.list_item_minyan, listMinyanim, false);
            TextView tvTagChip = (TextView) row.findViewById(R.id.tvTag);
            TextView tvChangedChip = (TextView) row.findViewById(R.id.tvChanged);
            TextView tvFavChip = (TextView) row.findViewById(R.id.tvFav);

            // תגית מיוחדת: צ'יפ ממולא עדין בצבע primary
            if (tags[idx] != null) {
                GradientDrawable tg = new GradientDrawable();
                tg.setCornerRadius(10 * density);
                tg.setColor((primaryColor & 0x00FFFFFF) | 0x26000000);
                tvTagChip.setBackgroundDrawable(tg);
                tvTagChip.setTextColor(primaryColor);
                tvTagChip.setText(tags[idx]);
                tvTagChip.setVisibility(View.VISIBLE);
            }
            // תג "עודכן (היה ..)" / "חדש" - זהב/ענבר
            ChangeTracker.EntryChange ch = changes[idx];
            if (ch != null) {
                GradientDrawable cg = new GradientDrawable();
                cg.setCornerRadius(10 * density);
                cg.setColor(amberBg);
                tvChangedChip.setBackgroundDrawable(cg);
                tvChangedChip.setTextColor(amberFg);
                if (ChangeTracker.TYPE_ADDED.equals(ch.type)) {
                    tvChangedChip.setText(R.string.data_added_badge);
                } else if (ch.oldTime != null) {
                    tvChangedChip.setText(getString(R.string.data_changed_from, ch.oldTime));
                } else {
                    tvChangedChip.setText(R.string.data_changed_badge);
                }
                tvChangedChip.setVisibility(View.VISIBLE);
            }
            // תג טקסט "מועדף" ליד השם (בלי כוכב)
            if (favFlags[idx]) {
                GradientDrawable fg = new GradientDrawable();
                fg.setCornerRadius(10 * density);
                fg.setColor(amberBg);
                tvFavChip.setBackgroundDrawable(fg);
                tvFavChip.setTextColor(amberFg);
                tvFavChip.setVisibility(View.VISIBLE);
            }
            // לחיצה ארוכה על השורה מחליפה מועדף
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { toggleFavorite(entry); return true; }
            });
            View bar = row.findViewById(R.id.vBar);
            TextView badge = (TextView) row.findViewById(R.id.tvBadge);
            TextView tvName = (TextView) row.findViewById(R.id.tvShulName);
            TextView tvPrayer = (TextView) row.findViewById(R.id.tvPrayerLine);
            TextView tvStatus = (TextView) row.findViewById(R.id.tvStatusLine);

            String nusachPart = entry.nusach.length() > 0 ? entry.nusach + " | " : "";
            String prefix = nusachPart + entry.prayerLabel(this) + " | ";
            String timeText = entry.timeLabel();
            boolean isHighlighted = highlighted != null && highlighted.contains(entry);

            tvName.setText(entry.shulName);
            // שעה שהגיעה ממשתמשים מסומנת בשורה משלה (לא בצ'יפ, כדי לא לקצר את שם בית הכנסת)
            String byUsers = entry.communityDate == null ? "" : "\n" + getString(R.string.community_updated);
            android.text.SpannableString line = new android.text.SpannableString(prefix + timeText + byUsers);
            if (byUsers.length() > 0) {
                line.setSpan(new android.text.style.ForegroundColorSpan(amberStar()), line.length() - byUsers.length(), line.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            // השעה בצבע רגיל; האדום רק בשורת הסטטוס ("עוד X דקות") ובפס/תג
            tvPrayer.setText(line);
            if (nowMinutes >= 0) {
                tvStatus.setText(statusLine(entry, nowMinutes));
                tvStatus.setVisibility(View.VISIBLE);
            } else {
                tvStatus.setVisibility(View.GONE); // יום אחר: אין "לפני X שעות"
            }

            row.setBackgroundResource(cardDrawable);
            tvName.setTextColor(mainTextColor);
            tvPrayer.setTextColor(secondaryTextColor);
            tvStatus.setTextColor(isHighlighted ? nextColor : secondaryTextColor);

            // פס אנכי: אדום לקרוב ביותר, primary חלש (שקוף חלקית) לשאר
            GradientDrawable barBg = new GradientDrawable();
            barBg.setCornerRadius(2 * density);
            barBg.setColor(isHighlighted ? nextColor : (primaryColor & 0x00FFFFFF) | 0x66000000);
            bar.setBackgroundDrawable(barBg);

            // תג עגול עם הזמן שנותר; ביום אחר - אין תג
            if (nowMinutes >= 0) {
                GradientDrawable badgeBg = new GradientDrawable();
                badgeBg.setCornerRadius(20 * density);
                badgeBg.setColor(isHighlighted ? nextColor : (primaryColor & 0x00FFFFFF) | 0x26000000);
                badge.setBackgroundDrawable(badgeBg);
                badge.setTextColor(isHighlighted ? onPrimaryColor : primaryColor);
                badge.setText(badgeText(entry, nowMinutes));
                badge.setVisibility(View.VISIBLE);
            } else {
                badge.setVisibility(View.GONE);
            }
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showMinyanSheet(entry); }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, 4);
            row.setLayoutParams(lp);

            listMinyanim.addView(row);
        }

        listMinyanim.setDescendantFocusability(oldFocusability);
        if (sv != null) {
            // שחזור הגלילה אחרי שהפריסה החדשה הושלמה; ואז החזרת הפוקוס לאותה שורה (בלי לגלול)
            final int idx = Math.min(focusedIndex, listMinyanim.getChildCount() - 1);
            sv.post(new Runnable() {
                @Override
                public void run() {
                    sv.scrollTo(0, savedScrollY);
                    if (idx >= 0) {
                        View target = listMinyanim.getChildAt(idx);
                        if (target != null) target.requestFocus();
                        sv.scrollTo(0, savedScrollY);
                    }
                }
            });
        }
    }

    // ------------------------------------------------------------------ זהב/ענבר, מועדפים, באנר חג

    /** ערכה כהה = רקע ראשי כהה (אין attr ייעודי לזה). */
    private boolean isDarkTheme() {
        int bg = resolveAttrColor(R.attr.colorBgMain);
        double lum = 0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg);
        return lum < 128;
    }
    private int amberBg() { return isDarkTheme() ? 0xFF4A3A0A : 0xFFFFE08A; }
    private int amberFg() { return isDarkTheme() ? 0xFFFFD773 : 0xFF5C4300; }
    private int amberStar() { return isDarkTheme() ? 0xFFFFC83D : 0xFFC77700; }

    /** מחליף מצב מועדף של בית הכנסת, ומרענן את הרשימה (המועדפים מוצמדים לראש). */
    private boolean toggleFavorite(MinyanEntry e) {
        boolean now = FavoritesStore.toggle(this, e);
        Toast.makeText(this, now ? R.string.ui_fav_added : R.string.ui_fav_removed, Toast.LENGTH_SHORT).show();
        refresh();
        return now;
    }

    /** באנר חג/ערב חג בראש המסך; כפתור "הסתר" מסתיר עד חצות. מתעדכן בכל refresh. */
    private void updateHolidayBanner() {
        Calendar now = AppClock.now();
        String text = JewishHolidays.bannerText(this, now);
        boolean dismissed = viewPrefs().getInt(KEY_HOLIDAY_DISMISSED, -1) == dateKey(now);
        if (text == null || dismissed) {
            holidayBanner.setVisibility(View.GONE);
            return;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(8 * getResources().getDisplayMetrics().density);
        bg.setColor(amberBg());
        holidayBanner.setBackgroundDrawable(bg);
        tvHolidayText.setTextColor(amberFg());
        ((TextView) findViewById(R.id.btnHolidayDismiss)).setTextColor(amberFg());
        if (!text.contentEquals(tvHolidayText.getText())) tvHolidayText.setText(text);
        holidayBanner.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ תג הזמן שנותר

    /** "12 ד'" / "1:05 ש'" לעתידי; "לפני X" לשעבר; "עכשיו" בדיוק בזמן. */
    private String badgeText(MinyanEntry entry, int nowMinutes) {
        int diff = entry.minutesOfDay - nowMinutes;
        if (diff == 0) return getString(R.string.main_badge_now);
        int total = Math.abs(diff);
        String span = total < 60
                ? getString(R.string.main_badge_min, total)
                : getString(R.string.main_badge_hm, total / 60, total % 60);
        return diff > 0 ? span : getString(R.string.main_badge_ago, span);
    }

    // ------------------------------------------------------------------ כרטיסיות מיקום

    private SharedPreferences viewPrefs() {
        return getSharedPreferences(VIEW_PREFS, Context.MODE_PRIVATE);
    }

    /** חתימת המצב שעליו נבנו הכרטיסיות (מיקומים מוגדרים + תוויות) - בנייה מחדש רק כשהיא משתנה. */
    private String profileTabsSig = "";

    /** בונה כרטיסייה לכל מיקום מוגדר (עד 3); הטקסט והקו התחתון מתעדכנים ב-updateProfileTabs. */
    private void buildProfileTabs(int[] slots) {
        profileTabs.removeAllViews();
        for (int i = 0; i < tabTexts.length; i++) { tabTexts[i] = null; tabLines[i] = null; }
        for (int i = 0; i < slots.length; i++) {
            final int slot = slots[i];
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(this);
            t.setTextSize(15);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setFocusable(true);
            t.setClickable(true);
            t.setBackgroundResource(R.drawable.list_selector_file); // חיווי פוקוס ל-DPAD
            t.setPadding(Dialogs.dp(this, 8), Dialogs.dp(this, 10), Dialogs.dp(this, 8), Dialogs.dp(this, 10));
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectProfile(slot); }
            });
            View line = new View(this);
            col.addView(t, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            col.addView(line, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Dialogs.dp(this, 3)));
            profileTabs.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tabTexts[slot] = t;
            tabLines[slot] = line;
        }
    }

    private void selectProfile(int slot) {
        if (AreaPrefs.getActiveProfile(this) != slot) {
            AreaPrefs.activateProfileAndReschedule(this, slot);
        }
        refresh();
    }

    /** בונה כפתור-תפריט אחד (מיקום פעיל + חץ) שפותח רשימת בחירה - למצב של 4 מיקומים. */
    private void buildProfileDropdown(final int[] slots) {
        profileTabs.removeAllViews();
        for (int i = 0; i < tabTexts.length; i++) { tabTexts[i] = null; tabLines[i] = null; }
        TextView t = new TextView(this);
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setFocusable(true);
        t.setClickable(true);
        t.setBackgroundResource(R.drawable.list_selector_file);
        t.setTextColor(resolveAttrColor(R.attr.m3Primary));
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(Dialogs.dp(this, 8), Dialogs.dp(this, 10), Dialogs.dp(this, 8), Dialogs.dp(this, 10));
        t.setTag("dropdown");
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String[] labels = new String[slots.length];
                for (int i = 0; i < slots.length; i++) labels[i] = AreaPrefs.getProfileLabel(MainActivity.this, slots[i]);
                Dialogs.list(MainActivity.this, getString(R.string.main_pick_location), labels, new Dialogs.OnChoose() {
                    @Override public void onChoose(int index) { selectProfile(slots[index]); }
                });
            }
        });
        profileTabs.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /**
     * מעבר בין מיקומים שמורים: עד 3 מוגדרים - כרטיסיות; 4 - תפריט נפתח.
     * מוצג רק כששני מיקומים לפחות מוגדרים; הנבחרת עם קו תחתון בצבע primary.
     */
    private void updateProfileTabs() {
        boolean show = AreaPrefs.twoProfilesConfigured(this);
        profileTabs.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        int count = 0;
        int[] slots = new int[AreaPrefs.PROFILE_COUNT];
        StringBuilder sig = new StringBuilder();
        for (int i = 0; i < AreaPrefs.PROFILE_COUNT; i++) {
            if (AreaPrefs.hasProfile(this, i)) {
                slots[count++] = i;
                sig.append(i).append(':').append(AreaPrefs.getProfileLabel(this, i)).append('|');
            }
        }
        int[] used = java.util.Arrays.copyOf(slots, count);
        boolean dropdown = count > 3;
        int active = AreaPrefs.getActiveProfile(this);
        sig.append(dropdown ? "D" : "T");
        if (dropdown) sig.append(active);
        String s = sig.toString();
        if (!s.equals(profileTabsSig)) {
            profileTabsSig = s;
            if (dropdown) buildProfileDropdown(used); else buildProfileTabs(used);
        }
        int primary = resolveAttrColor(R.attr.m3Primary);
        int secondary = resolveAttrColor(R.attr.colorTextSecondary);
        if (dropdown) {
            TextView t = (TextView) profileTabs.getChildAt(0);
            t.setText(AreaPrefs.getProfileLabel(this, active) + "  ▾");
            return;
        }
        for (int i = 0; i < used.length; i++) {
            int slot = used[i];
            boolean sel = slot == active;
            String label = AreaPrefs.getProfileLabel(this, slot);
            if (!label.contentEquals(tabTexts[slot].getText())) tabTexts[slot].setText(label);
            tabTexts[slot].setTextColor(sel ? primary : secondary);
            tabTexts[slot].setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            tabLines[slot].setBackgroundColor(sel ? primary : Color.TRANSPARENT);
        }
    }

    // ------------------------------------------------------------------ צ'יפים לסינון הרשימה

    private void buildChips() {
        chipRow.removeAllViews();
        for (int i = 0; i < FILTER_KEYS.length; i++) {
            final String key = FILTER_KEYS[i];
            TextView c = new TextView(this);
            c.setText(chipLabel(key));
            c.setTextSize(13);
            c.setGravity(Gravity.CENTER);
            c.setSingleLine(true);
            c.setFocusable(true);
            c.setClickable(true);
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // לחיצה על הצ'יפ הנבחר שוב = חזרה לברירת המחדל "קרובה"
                    currentFilter = key.equals(currentFilter) ? FILTER_NEAR : key;
                    refresh();
                }
            });
            chipRow.addView(c);
            chips[i] = c;
        }
    }

    private String chipLabel(String key) {
        if (FILTER_ALL.equals(key)) return getString(R.string.main_chip_all);
        if ("shacharit".equals(key)) return getString(R.string.prayer_shacharit);
        if ("mincha".equals(key)) return getString(R.string.prayer_mincha);
        return getString(R.string.prayer_arvit);
    }

    /** הנבחר = bgFilled, השאר = bgTonal. מחליף רקע רק כשהמצב השתנה (כדי לא לאפס פוקוס/ריפוד בכל רענון). */
    private void updateChips() {
        chipRow.setVisibility(View.VISIBLE);
        int filled = resolveAttrDrawable(R.attr.bgFilled);
        int tonal = resolveAttrDrawable(R.attr.bgTonal);
        int onPrimary = resolveAttrColor(R.attr.m3OnPrimary);
        int onTonal = resolveAttrColor(R.attr.m3OnSecondaryContainer);
        for (int i = 0; i < chips.length; i++) {
            boolean sel = FILTER_KEYS[i].equals(currentFilter);
            int bg = sel ? filled : tonal;
            TextView c = chips[i];
            if (!Integer.valueOf(bg).equals(c.getTag())) {
                c.setBackgroundResource(bg);
                c.setPadding(Dialogs.dp(this, 12), Dialogs.dp(this, 6), Dialogs.dp(this, 12), Dialogs.dp(this, 6));
                c.setTag(bg);
            }
            c.setTextColor(sel ? onPrimary : onTonal);
            c.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    /**
     * מסנן את הרשימה (בלבד) לפי הצ'יפ. "קרובה" = רק התפילה הרלוונטית לפי השעה, ביום הנוכחי בלבד:
     * מחצות הלילה ועד חצות היום - שחרית; מחצות היום ועד השקיעה - מנחה; מהשקיעה עד חצות הלילה - ערבית.
     * (חצות היום והשקיעה מ-SunTimes לפי המיקום הפעיל; בלי קואורדינטות: 12:00 ו-18:00.)
     * ביום אחר "קרובה" = הכל.
     */
    private List<MinyanEntry> applyChipFilter(List<MinyanEntry> entries, boolean isToday,
                                              Calendar now, int nowMinutes) {
        String type = null;
        if (FILTER_NEAR.equals(currentFilter)) {
            if (isToday) type = nearPrayerType(now, nowMinutes);
        } else if (!FILTER_ALL.equals(currentFilter)) {
            type = currentFilter;
        }
        if (type == null) return entries;
        List<MinyanEntry> out = new ArrayList<>();
        for (MinyanEntry e : entries) {
            if (type.equals(e.prayerType)) out.add(e);
        }
        return out;
    }

    private String nearPrayerType(Calendar now, int nowMinutes) {
        int chatzot = PrayerFilter.DEFAULT_HALF_DAY;
        int shkia = PrayerFilter.DEFAULT_SUNSET;
        LocationPrefs.Coords c = LocationPrefs.getEffectiveCoords(this);
        if (c != null) {
            SunTimes.Zmanim z = SunTimes.computeZmanim(c.lat, c.lon, now);
            if (z.valid) {
                chatzot = z.chatzotHayom;
                shkia = z.shkiatHachama;
            }
        }
        return PrayerFilter.nearestType(nowMinutes, chatzot, shkia);
    }

    // ------------------------------------------------------------------ גיליון תחתון למניין

    private String clockOf(int minutesOfDay) {
        return String.format(Locale.US, "%02d:%02d", (minutesOfDay / 60) % 24, minutesOfDay % 60);
    }

    /** כתובת בית הכנסת: לפי id כשיש (מדויק גם כששני בתי כנסת חולקים שם), אחרת לפי שם. */
    private String lookupAddress(MinyanEntry entry) {
        try {
            boolean byId = entry.shulId.length() > 0;
            for (MinyanDataStore.ShulInfo si : MinyanDataStore.listAllNational(this)) {
                boolean match = byId ? si.id.equals(entry.shulId) : si.name.equals(entry.shulName);
                if (match && si.address != null && si.address.length() > 0) return si.address;
            }
        } catch (Exception ignored) { }
        return "";
    }

    /** בית הכנסת של הרשומה עם קואורדינטות תקינות (לניווט), או null (קובץ אישי / אין קואורדינטות). */
    private MinyanDataStore.ShulInfo lookupShulWithCoords(MinyanEntry entry) {
        try {
            boolean byId = entry.shulId.length() > 0;
            for (MinyanDataStore.ShulInfo si : MinyanDataStore.listAllNational(this)) {
                boolean match = byId ? si.id.equals(entry.shulId) : si.name.equals(entry.shulName);
                if (!match) continue;
                if (Double.isNaN(si.lat) || Double.isNaN(si.lon) || (si.lat == 0 && si.lon == 0)) return null;
                return si;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private String prayerName(String type) {
        if ("shacharit".equals(type)) return getString(R.string.prayer_shacharit);
        if ("mincha".equals(type)) return getString(R.string.prayer_mincha);
        if ("arvit".equals(type)) return getString(R.string.prayer_arvit);
        return type;
    }

    /** מסיר מהערת המניין את שם בית הכנסת ("בית הכנסת "X"") - הוא כבר מופיע בכותרת הגיליון. ריק אם לא נשאר דבר. */
    private static String cleanNote(String note, String shulName) {
        if (note == null) return "";
        String n = note;
        n = n.replaceAll("(?:ב)?בית\\s+הכנסת\\s*[\"״'׳][^\"״'׳]*[\"״'׳]", " ");
        if (shulName != null && shulName.length() > 0) n = n.replace(shulName, " ");
        n = n.replaceAll("\\s+", " ").replaceAll("^[\\s,;:\\-–]+|[\\s,;:\\-–]+$", "");
        return n;
    }

    private void showMinyanSheet(final MinyanEntry clicked) {
        Calendar now = AppClock.now();
        final boolean today = selectedDayOfWeek == now.get(Calendar.DAY_OF_WEEK);
        final int nowMin = MinyanDataStore.currentMinutesOfDay(now);
        int main = resolveAttrColor(R.attr.colorTextMain);
        int secondary = resolveAttrColor(R.attr.colorTextSecondary);
        int primary = resolveAttrColor(R.attr.m3Primary);
        int nextColor = resolveAttrColor(R.attr.colorNext);

        if (isGone()) return;
        dismissOpenDialog();
        final Dialog d = new Dialog(this);
        openDialog = d;
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        // פינות עליונות מעוגלות בלבד
        float r = 20 * getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(resolveAttrColor(R.attr.colorBgCard));
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Dialogs.dp(this, 16);
        box.setPadding(p, p, p, p);

        TextView title = new TextView(this);
        title.setText(clicked.shulName);
        title.setTextColor(primary);
        title.setTextSize(20);
        title.setTypeface(null, Typeface.BOLD);
        box.addView(title);

        String address = lookupAddress(clicked);
        if (address.length() > 0) {
            TextView ta = new TextView(this);
            ta.setText(address);
            ta.setTextColor(secondary);
            ta.setTextSize(14);
            ta.setPadding(0, Dialogs.dp(this, 2), 0, 0);
            box.addView(ta);
        }

        TextView sub = new TextView(this);
        sub.setText(R.string.main_sheet_minyanim_today);
        sub.setTextColor(secondary);
        sub.setTextSize(13);
        sub.setTypeface(null, Typeface.BOLD);
        sub.setPadding(0, Dialogs.dp(this, 16), 0, Dialogs.dp(this, 4));
        box.addView(sub);

        // כל מניני אותו בית כנסת באותו יום; הקרוב (אם היום) מודגש
        MinyanEntry nextOfShul = null;
        if (today) {
            for (MinyanEntry e : sheetEntries) {
                if (e.sameShul(clicked) && e.minutesOfDay >= nowMin) { nextOfShul = e; break; }
            }
        }
        for (MinyanEntry e : sheetEntries) {
            if (!e.sameShul(clicked)) continue;
            TextView line = new TextView(this);
            // שורה ראשונה: שעה מודגשת וגדולה + שם התפילה; שורה שנייה (אם יש): נוסח/הערה בצבע משני וקטן
            android.text.SpannableStringBuilder lsb = new android.text.SpannableStringBuilder();
            // שעה: מודגשת באדום. שם התפילה: מודגש בצבע רגיל, גדול ב-1. ההערה (בסוגריים) והנוסח: בשורה מתחת, לא מודגשים, קטנים ב-1
            String timeStr = e.timeLabel().replaceAll("\\s*\\(.*\\)$", "");
            lsb.append(timeStr);
            lsb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, lsb.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            lsb.setSpan(new android.text.style.ForegroundColorSpan(nextColor), 0, lsb.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            lsb.append("   ");
            int ps = lsb.length();
            lsb.append(e.prayerLabel(this));
            lsb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), ps, lsb.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            lsb.setSpan(new android.text.style.ForegroundColorSpan(main), ps, lsb.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            lsb.setSpan(new android.text.style.RelativeSizeSpan(16f / 15f), ps, lsb.length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            String tagText = SpecialTags.tagLabel(this, e);
            if (tagText != null) lsb.append("  [").append(tagText).append("]");
            StringBuilder under = new StringBuilder();
            String cleanNote = cleanNote(e.note, e.shulName);
            if (cleanNote.length() > 0) under.append("(").append(cleanNote).append(")");
            if (e.nusach.length() > 0) { if (under.length() > 0) under.append("  "); under.append(e.nusach); }
            if (under.length() > 0) {
                int ns = lsb.length() + 1;
                lsb.append("\n").append(under);
                lsb.setSpan(new android.text.style.StyleSpan(Typeface.NORMAL), ns, lsb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                lsb.setSpan(new android.text.style.ForegroundColorSpan(secondary), ns, lsb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                lsb.setSpan(new android.text.style.RelativeSizeSpan(14f / 15f), ns, lsb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            ChangeTracker.EntryChange ec = ChangeTracker.getChangeFor(this, e);
            if (ec != null) {
                String badge = ChangeTracker.TYPE_ADDED.equals(ec.type) ? getString(R.string.data_added_badge)
                        : (ec.oldTime != null ? getString(R.string.data_changed_from, ec.oldTime)
                        : getString(R.string.data_changed_badge));
                int st = lsb.length() + 2;
                lsb.append("  ").append(badge);
                lsb.setSpan(new android.text.style.ForegroundColorSpan(amberStar()), st, lsb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                lsb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), st, lsb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (e.communityDate != null) {
                int cs = lsb.length() + 1;
                lsb.append("\n").append(getString(CommunityData.isOld(e.communityDate, AppClock.nowMillis())
                        ? R.string.community_updated_old : R.string.community_updated_on, CommunityData.shortDate(e.communityDate)));
                lsb.setSpan(new android.text.style.ForegroundColorSpan(amberStar()), cs, lsb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                lsb.setSpan(new android.text.style.RelativeSizeSpan(14f / 15f), cs, lsb.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            line.setText(lsb);
            line.setTextSize(15);
            line.setPadding(0, Dialogs.dp(this, 6), 0, Dialogs.dp(this, 6));
            line.setTextColor(main);
            box.addView(line);
            View rowDiv = new View(this);
            rowDiv.setBackgroundColor((secondary & 0x00FFFFFF) | 0x22000000);
            box.addView(rowDiv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }

        // מניינים שבוטלו לאחרונה (לא מופיעים ברשימה) - שורה מחוצה "בוטל"
        if (clicked.shulId.length() > 0) {
            String sheetDayType = MinyanDataStore.dayTypeForDayOfWeek(selectedDayOfWeek);
            for (ChangeTracker.Change rc : ChangeTracker.getRemovedFor(this, clicked.shulId)) {
                if (!sheetDayType.equals(rc.dayType())) continue;
                for (String tm : rc.oldTimes.split(",")) {
                    if (tm.trim().length() == 0) continue;
                    TextView rl = new TextView(this);
                    android.text.SpannableString rs = new android.text.SpannableString(
                            getString(R.string.ui_removed_line, tm.trim(), prayerName(rc.prayerType())));
                    rs.setSpan(new android.text.style.StrikethroughSpan(), 0, rs.length(),
                            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    rl.setText(rs);
                    rl.setTextSize(15);
                    rl.setTextColor(secondary);
                    rl.setPadding(0, Dialogs.dp(this, 3), 0, Dialogs.dp(this, 3));
                    box.addView(rl);
                }
            }
        }

        // ניווט: שורת בורר מוצא + כפתור "נווט" (רק כשיש קואורדינטות לבית הכנסת)
        final MinyanDataStore.ShulInfo navShul = lookupShulWithCoords(clicked);
        if (navShul != null) {
            // כפתור "נווט" למעלה (רוחב מלא), ומתחתיו שורת המוצא עם רווח
            LinearLayout navRow = new LinearLayout(this);
            navRow.setOrientation(LinearLayout.VERTICAL);
            navRow.setPadding(0, Dialogs.dp(this, 14), 0, 0);
            final TextView originRow = new TextView(this);
            originRow.setText(NavigationHelper.getOriginRowText(this));
            originRow.setTextColor(primary);
            originRow.setTextSize(14);
            originRow.setFocusable(true);
            originRow.setClickable(true);
            originRow.setBackgroundResource(R.drawable.list_selector_file); // חיווי פוקוס ל-DPAD
            originRow.setPadding(Dialogs.dp(this, 8), Dialogs.dp(this, 10), Dialogs.dp(this, 8), Dialogs.dp(this, 10));
            originRow.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    NavigationHelper.showOriginChooser(MainActivity.this, new Runnable() {
                        @Override public void run() { originRow.setText(NavigationHelper.getOriginRowText(MainActivity.this)); }
                    });
                }
            });
            Button bNav = Dialogs.button(this, getString(R.string.ui_btn_navigate), true);
            bNav.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    NavigationHelper.start(MainActivity.this, navShul.lat, navShul.lon, clicked.shulName);
                }
            });
            bNav.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    NavigationHelper.showAppChooser(MainActivity.this, null);
                    return true;
                }
            });
            navRow.addView(bNav, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.setMargins(0, Dialogs.dp(this, 10), 0, Dialogs.dp(this, 4));
            navRow.addView(originRow, olp);
            box.addView(navRow);
        }

        // הוספה/הסרה ממועדפים (גם למכשירי מקשים בלי כוכב נגיש)
        final Button bFav = Dialogs.button(this, getString(FavoritesStore.isFavorite(this, clicked)
                ? R.string.ui_fav_remove : R.string.ui_fav_add), false);
        bFav.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean nowFav = toggleFavorite(clicked);
                bFav.setText(nowFav ? R.string.ui_fav_remove : R.string.ui_fav_add);
            }
        });
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, Dialogs.dp(this, 10), 0, 0);
        box.addView(bFav, flp);

        // דיווח על שעות: רק לבית כנסת מהנתונים הארציים (לקובץ אישי אין מה לדווח)
        if (navShul != null && clicked.shulId.length() > 0) {
            Button bReport = Dialogs.button(this, getString(R.string.report_btn), false);
            bReport.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    startActivity(new Intent(MainActivity.this, ReportActivity.class).putExtra(ReportActivity.EXTRA_SHUL_ID, navShul.id));
                }
            });
            box.addView(bReport, flp);
        }

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, Dialogs.dp(this, 8), 0, 0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp.setMargins(Dialogs.dp(this, 4), 0, Dialogs.dp(this, 4), 0);
        Button bRemind = null;
        if (today) {
            bRemind = Dialogs.button(this, getString(R.string.main_sheet_reminder), true);
            bRemind.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { chooseReminder(clicked, d); }
            });
            buttons.addView(bRemind, blp);
        }
        Button bClose = Dialogs.button(this, getString(R.string.main_sheet_close), false);
        bClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        buttons.addView(bClose, blp);
        box.addView(buttons);

        final ScrollView sv = new ScrollView(this);
        sv.setBackgroundDrawable(bg);
        sv.addView(box);
        d.setContentView(sv);

        Window w = d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setGravity(Gravity.BOTTOM);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setWindowAnimations(R.style.MainSheetAnim); // החלקה מלמטה
        d.show();
        (bRemind != null ? bRemind : bClose).requestFocus(); // פוקוס ראשוני למקשי DPAD
        // הפוקוס על הכפתור התחתון גלל את הגיליון לסופו - מחזירים לראש (פעמיים: אחרי הפריסה ואחרי גלילת הפוקוס)
        sv.scrollTo(0, 0);
        sv.post(new Runnable() { @Override public void run() { sv.scrollTo(0, 0); } });
    }

    private void chooseReminder(final MinyanEntry e, final Dialog sheet) {
        Calendar now = AppClock.now();
        if (e.minutesOfDay <= MinyanDataStore.currentMinutesOfDay(now)) {
            Toast.makeText(this, R.string.main_reminder_passed, Toast.LENGTH_SHORT).show();
            return;
        }
        final int[] options = {5, 10, 15, 20};
        CharSequence[] items = new CharSequence[options.length];
        for (int i = 0; i < options.length; i++) {
            items[i] = getString(R.string.main_reminder_option, options[i]);
        }
        if (isGone()) return;
        if (reminderDialog != null) {
            try { reminderDialog.dismiss(); } catch (Exception ignored) { }
        }
        reminderDialog = Dialogs.list(this, getString(R.string.main_reminder_choose, clockOf(e.minutesOfDay)), items,
                new Dialogs.OnChoose() {
                    @Override public void onChoose(int i) {
                        if (scheduleReminder(e, options[i])) sheet.dismiss();
                    }
                });
    }

    /** תזכורת חד-פעמית "צא מהבית" X דקות לפני המניין. מחזיר true אם נקבעה. */
    private boolean scheduleReminder(MinyanEntry e, int minutesBefore) {
        // Android 13+: בלי הרשאת התראות התזכורת לא תוצג - מבקשים הרשאה ולא מציגים "נקבעה" מטעה
        if (Build.VERSION.SDK_INT >= 33 /* TIRAMISU */
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_CODE_NOTIF_PERMISSION);
            Toast.makeText(this, R.string.main_reminder_need_notif_perm, Toast.LENGTH_LONG).show();
            return false;
        }
        Calendar target = AppClock.now();
        target.set(Calendar.HOUR_OF_DAY, e.minutesOfDay / 60);
        target.set(Calendar.MINUTE, e.minutesOfDay % 60);
        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);
        target.add(Calendar.MINUTE, -minutesBefore);
        long appMillis = target.getTimeInMillis();
        if (appMillis <= AppClock.nowMillis()) {
            Toast.makeText(this, R.string.main_reminder_time_passed, Toast.LENGTH_SHORT).show();
            return false;
        }
        // המרה לזמן אמיתי של המכשיר (במצב שעון ידני AppClock שונה משעון המערכת).
        long realMillis = AppClock.toRealMillis(appMillis);
        // מרחב גדול (0x10000..0x10000+0xFFFFF) - לא מתנגש עם 100-102 / 5000+id / 3000-3100
        int requestCode = 0x10000 + ((e.shulName + "|" + e.prayerType + "|" + e.minutesOfDay).hashCode() & 0xFFFFF);
        String text = getString(R.string.main_reminder_text, e.prayerLabel(this), e.shulName,
                minutesBefore, clockOf(e.minutesOfDay));
        AlarmScheduler.scheduleReminder(this, requestCode, realMillis, getString(R.string.main_reminder_title), text);
        Toast.makeText(this, getString(R.string.main_reminder_set,
                clockOf(target.get(Calendar.HOUR_OF_DAY) * 60 + target.get(Calendar.MINUTE))),
                Toast.LENGTH_SHORT).show();
        return true;
    }

    // ------------------------------------------------------------------ באנר עדכון

    private void buildUpdateBannerButtons() {
        findViewById(R.id.btnUpdateDownload).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String url = viewPrefs().getString(KEY_UPDATE_URL, "");
                String apk = viewPrefs().getString(KEY_UPDATE_APK, "");
                // עדכון מתוך האפליקציה: הורדה והתקנה. בלי קובץ בשחרור - עמוד השחרור בדפדפן, כמו קודם
                if (apk.length() > 0) {
                    ApkUpdater.start(MainActivity.this, apk, viewPrefs().getLong(KEY_UPDATE_SIZE, 0),
                            viewPrefs().getString(KEY_UPDATE_VERSION, ""), url);
                } else {
                    ApkUpdater.openPage(MainActivity.this, url);
                }
            }
        });
        findViewById(R.id.btnUpdateLater).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // מסתיר עד שתצא גרסה חדשה יותר מהנוכחית שנמצאה
                int n = UpdateChecker.lastNumber(viewPrefs().getString(KEY_UPDATE_VERSION, ""));
                viewPrefs().edit().putInt(KEY_UPDATE_DISMISSED, n).apply();
                updateBannerView();
            }
        });
    }

    /** בדיקה אוטומטית (פעם ב-24 שעות); תוצאה חיובית נשמרת כך שהבאנר נשאר עד סגירה. כשל רשת - שקט. */
    private void checkForUpdate() {
        updateBannerView();
        UpdateChecker.checkAutomatically(this, new UpdateChecker.Callback() {
            @Override public void onResult(boolean hasNew, String versionName, String releaseUrl, String apkUrl, long apkSize) {
                SharedPreferences.Editor ed = viewPrefs().edit();
                if (hasNew) {
                    ed.putString(KEY_UPDATE_VERSION, versionName).putString(KEY_UPDATE_URL, releaseUrl)
                            .putString(KEY_UPDATE_APK, apkUrl).putLong(KEY_UPDATE_SIZE, apkSize);
                } else {
                    ed.remove(KEY_UPDATE_VERSION).remove(KEY_UPDATE_URL).remove(KEY_UPDATE_APK).remove(KEY_UPDATE_SIZE);
                }
                ed.apply();
                if (!isGone()) updateBannerView();
            }
        });
    }

    private void updateBannerView() {
        String version = viewPrefs().getString(KEY_UPDATE_VERSION, "");
        int latest = UpdateChecker.lastNumber(version);
        boolean show = latest > installedBuildNumber()
                && latest > viewPrefs().getInt(KEY_UPDATE_DISMISSED, -1);
        if (show) tvUpdateText.setText(getString(R.string.main_update_available, version));
        updateBanner.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private int installedBuildNumber() {
        try {
            String vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return UpdateChecker.lastNumber(vn);
        } catch (Exception e) {
            return 0;
        }
    }

    /** חתימת המבנה של הרשימה שנבנתה לאחרונה - למניעת בנייה מחדש כשהתוכן לא השתנה. */
    private String listSignature = "";
}
