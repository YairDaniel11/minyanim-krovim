package com.meir.minyanimkrovim;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.format.DateFormat;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class SettingsActivity extends BaseActivity {

    private static final int REQUEST_CODE_OPEN_FILE = 1001;
    private static final int REQUEST_CODE_BROWSE_FILE = 1003;
    private static final int REQUEST_CODE_STORAGE_PERMISSION = 1004;
    // גיבוי והעברה
    private static final int REQUEST_CODE_BACKUP_CREATE = 1006;
    private static final int REQUEST_CODE_BACKUP_OPEN = 1007;
    private static final int REQUEST_CODE_BACKUP_BROWSE = 1008;
    private static final int REQUEST_CODE_PERM_BACKUP_WRITE = 1009;
    private static final int REQUEST_CODE_PERM_BACKUP_READ = 1010;

    /** "כמה דקות לפני" - האפשרויות בהוספת התראה לזמן יום. */
    private static final int[] BEFORE_OPTIONS = {0, 5, 10, 15, 20, 30, 45, 60, 90};

    private CheckBox cbShacharit, cbMincha, cbArvit;
    private Button btnTimeShacharit, btnTimeMincha, btnTimeArvit, btnBattery, btnLoadFile;
    private RadioGroup rgTheme, rgSource;
    private TextView tvSourceNote, tvLocationStatus;
    private EditText etLat, etLon;
    private LinearLayout zmanAlarmList;
    private boolean updatingSourceUi, updatingThemeUi, updatingClockUi;
    private RadioGroup rgClock;
    private TextView tvClockNow;
    private View clockManualBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        btnLoadFile = (Button) findViewById(R.id.btnLoadFile);
        cbShacharit = (CheckBox) findViewById(R.id.cbShacharit);
        cbMincha = (CheckBox) findViewById(R.id.cbMincha);
        cbArvit = (CheckBox) findViewById(R.id.cbArvit);
        btnTimeShacharit = (Button) findViewById(R.id.btnTimeShacharit);
        btnTimeMincha = (Button) findViewById(R.id.btnTimeMincha);
        btnTimeArvit = (Button) findViewById(R.id.btnTimeArvit);
        btnBattery = (Button) findViewById(R.id.btnBattery);
        rgTheme = (RadioGroup) findViewById(R.id.rgTheme);
        rgSource = (RadioGroup) findViewById(R.id.rgSource);
        tvSourceNote = (TextView) findViewById(R.id.tvSourceNote);
        tvLocationStatus = (TextView) findViewById(R.id.tvLocationStatus);
        etLat = (EditText) findViewById(R.id.etLat);
        etLon = (EditText) findViewById(R.id.etLon);
        zmanAlarmList = (LinearLayout) findViewById(R.id.zmanAlarmList);

        findViewById(R.id.btnArea).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(SettingsActivity.this, AreaActivity.class)); }
        });
        btnLoadFile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openFilePicker(); }
        });

        setupSourceSelector();
        setupLocationSection();
        setupZmanAlarmsSection();

        setupPrayerRow(cbShacharit, btnTimeShacharit, AlarmScheduler.TYPE_SHACHARIT);
        setupPrayerRow(cbMincha, btnTimeMincha, AlarmScheduler.TYPE_MINCHA);
        setupPrayerRow(cbArvit, btnTimeArvit, AlarmScheduler.TYPE_ARVIT);

        if (Build.VERSION.SDK_INT < 23) btnBattery.setVisibility(View.GONE); // אין מנגנון כזה לפני אנדרואיד 6
        btnBattery.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestIgnoreBatteryOptimizations(); }
        });

        setupThemeSelector();
        setupClockSection();
        setupBackupSection();
        setupNavAppRow();
    }

    /** שורת "אפליקציית ניווט: X" - לחיצה פותחת את בורר האפליקציה (נגיש ב-DPAD כשאר הכפתורים). */
    private void setupNavAppRow() {
        final Button b = (Button) findViewById(R.id.btnNavApp);
        b.setText(getString(R.string.ui_settings_nav_app, NavigationHelper.getAppLabel(this)));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                NavigationHelper.showAppChooser(SettingsActivity.this, new Runnable() {
                    @Override public void run() {
                        b.setText(getString(R.string.ui_settings_nav_app, NavigationHelper.getAppLabel(SettingsActivity.this)));
                    }
                });
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSourceUi();
        refreshLocationStatus();
        refreshClockUi();
    }

    // ------------------------------------------------------------------ מקור הנתונים

    private void setupSourceSelector() {
        rgSource.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (updatingSourceUi) return;
                String mode = checkedId == R.id.rbSrcFile ? AreaPrefs.MODE_FILE
                        : checkedId == R.id.rbSrcBoth ? AreaPrefs.MODE_BOTH
                        : AreaPrefs.MODE_NATIONAL;
                AreaPrefs.setMode(SettingsActivity.this, mode);
                refreshSourceUi();
            }
        });
    }

    private void refreshSourceUi() {
        updatingSourceUi = true;
        String mode = AreaPrefs.getMode(this);
        int id = AreaPrefs.MODE_FILE.equals(mode) ? R.id.rbSrcFile
                : AreaPrefs.MODE_BOTH.equals(mode) ? R.id.rbSrcBoth : R.id.rbSrcNational;
        ((RadioButton) findViewById(id)).setChecked(true);
        updatingSourceUi = false;

        boolean needsFile = AreaPrefs.usesFile(this) && !MinyanDataStore.hasPersonalFile(this);
        tvSourceNote.setVisibility(needsFile ? View.VISIBLE : View.GONE);
        tvSourceNote.setText(R.string.source_file_missing);
    }

    // ------------------------------------------------------------------ מיקום לזמני היום

    private void setupLocationSection() {
        findViewById(R.id.btnPickCity).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showCityDialog(); }
        });
        findViewById(R.id.btnSaveLocation).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveManualLocation(); }
        });
        findViewById(R.id.btnClearLocation).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                LocationPrefs.clearManualCoords(SettingsActivity.this);
                etLat.setText("");
                etLon.setText("");
                onLocationChanged();
            }
        });
        LocationPrefs.Coords manual = LocationPrefs.getManualCoords(this);
        if (manual != null) {
            etLat.setText(formatCoord(manual.lat));
            etLon.setText(formatCoord(manual.lon));
        }
    }

    private void showCityDialog() {
        final DefaultCities.City[] cities = DefaultCities.ALL;
        String[] labels = new String[cities.length];
        for (int i = 0; i < cities.length; i++) labels[i] = cities[i].name;
        Dialogs.list(this, getString(R.string.location_pick_city), labels, new Dialogs.OnChoose() {
                    @Override public void onChoose(int which) {
                        DefaultCities.City city = cities[which];
                        LocationPrefs.setManualCoords(SettingsActivity.this, city.lat, city.lon, city.name);
                        etLat.setText(formatCoord(city.lat));
                        etLon.setText(formatCoord(city.lon));
                        onLocationChanged();
                    }
                });
    }

    private void saveManualLocation() {
        try {
            double lat = Double.parseDouble(etLat.getText().toString().trim());
            double lon = Double.parseDouble(etLon.getText().toString().trim());
            if (lat < -90 || lat > 90 || lon < -180 || lon > 180) throw new NumberFormatException();
            LocationPrefs.setManualCoords(this, lat, lon);
            onLocationChanged();
        } catch (NumberFormatException e) {
            Toast.makeText(this, R.string.zmanim_invalid_location, Toast.LENGTH_SHORT).show();
        }
    }

    private void onLocationChanged() {
        Toast.makeText(this, R.string.zmanim_location_saved, Toast.LENGTH_SHORT).show();
        refreshLocationStatus();
        ZmanAlarmStore.rescheduleAll(this); // זמני ההתראות תלויים במיקום
    }

    private void refreshLocationStatus() {
        tvLocationStatus.setText(LocationPrefs.statusText(this));
    }

    private static String formatCoord(double value) {
        return String.format(Locale.US, "%.4f", value);
    }

    // ------------------------------------------------------------------ התראות לזמני היום

    private void setupZmanAlarmsSection() {
        findViewById(R.id.btnAddZmanAlarm).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startAddZmanAlarm(); }
        });
        refreshZmanAlarmList();
    }

    private void refreshZmanAlarmList() {
        zmanAlarmList.removeAllViews();
        List<ZmanAlarmStore.Alarm> alarms = ZmanAlarmStore.list(this);
        if (alarms.isEmpty()) {
            TextView none = new TextView(this);
            none.setText(R.string.zman_alarm_none);
            none.setTextColor(resolveAttrColor(R.attr.colorTextSecondary));
            none.setTextSize(13);
            zmanAlarmList.addView(none);
            return;
        }
        for (final ZmanAlarmStore.Alarm a : alarms) {
            TextView row = new TextView(this);
            String before = a.before == 0 ? getString(R.string.zman_alarm_before_0)
                    : getString(R.string.zman_alarm_before_n, a.before);
            String type = getString(a.repeat ? R.string.zman_alarm_type_repeat : R.string.zman_alarm_type_once);
            row.setText(getString(R.string.zman_alarm_row, getString(ZmanimList.labelRes(a.key)), before, type));
            row.setTextColor(resolveAttrColor(R.attr.m3OnSecondaryContainer));
            row.setTextSize(14);
            row.setBackgroundResource(resolveAttrDrawable(R.attr.bgTonal));
            row.setFocusable(true);
            row.setClickable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = 6;
            row.setLayoutParams(lp);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirmDeleteZmanAlarm(a.id); }
            });
            zmanAlarmList.addView(row);
        }
    }

    private void confirmDeleteZmanAlarm(final int id) {
        Dialogs.confirm(this, getString(R.string.zman_alarm_delete_title),
                getString(R.string.zman_alarm_delete), getString(R.string.btn_cancel), new Runnable() {
                    @Override public void run() {
                        ZmanAlarmStore.remove(SettingsActivity.this, id);
                        refreshZmanAlarmList();
                    }
                });
    }

    /** שלושה שלבים: איזה זמן -> כמה דקות לפני -> קבועה/חד-פעמית. */
    private void startAddZmanAlarm() {
        if (LocationPrefs.getEffectiveCoords(this) == null) {
            Toast.makeText(this, R.string.zman_alarm_need_location, Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[ZmanimList.ALL.length];
        for (int i = 0; i < labels.length; i++) labels[i] = getString(ZmanimList.ALL[i].labelRes);
        Dialogs.list(this, getString(R.string.zman_alarm_pick_zman), labels, new Dialogs.OnChoose() {
                    @Override public void onChoose(int which) {
                        pickBefore(ZmanimList.ALL[which].key);
                    }
                });
    }

    private void pickBefore(final String key) {
        String[] labels = new String[BEFORE_OPTIONS.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = BEFORE_OPTIONS[i] == 0 ? getString(R.string.zman_alarm_before_0)
                    : getString(R.string.zman_alarm_before_n, BEFORE_OPTIONS[i]);
        }
        Dialogs.list(this, getString(R.string.zman_alarm_pick_before), labels, new Dialogs.OnChoose() {
                    @Override public void onChoose(int which) {
                        pickType(key, BEFORE_OPTIONS[which]);
                    }
                });
    }

    private void pickType(final String key, final int before) {
        String[] labels = {getString(R.string.zman_alarm_type_repeat), getString(R.string.zman_alarm_type_once)};
        Dialogs.list(this, getString(R.string.zman_alarm_pick_type), labels, new Dialogs.OnChoose() {
                    @Override public void onChoose(int which) {
                        boolean ok = ZmanAlarmStore.add(SettingsActivity.this, key, before, which == 0);
                        Toast.makeText(SettingsActivity.this,
                                ok ? R.string.zman_alarm_added : R.string.zman_alarm_need_location,
                                Toast.LENGTH_SHORT).show();
                        refreshZmanAlarmList();
                    }
                });
    }

    // ------------------------------------------------------------------ ערכת נושא

    private void setupThemeSelector() {
        findViewById(R.id.btnThemePalette).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPaletteDialog(); }
        });
        refreshThemeUi();

        rgTheme.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (updatingThemeUi) return;
                String newMode = checkedId == R.id.rbThemeLight ? ThemeUtil.MODE_LIGHT
                        : checkedId == R.id.rbThemeDark ? ThemeUtil.MODE_DARK
                        : ThemeUtil.MODE_SYSTEM;
                ThemeUtil.setMode(SettingsActivity.this, newMode);
                recreate();
            }
        });
    }

    /** מציג את הערכה הנוכחית על הכפתור, ומסנכרן את בורר בהיר/כהה (מושבת בערכה חד-מצבית). */
    private void refreshThemeUi() {
        updatingThemeUi = true;
        ThemeUtil.Palette p = ThemeUtil.getPalette(this);
        ((Button) findViewById(R.id.btnThemePalette)).setText(
                getString(R.string.theme_palette_label, getString(p.labelRes)));

        TextView note = (TextView) findViewById(R.id.tvThemeModeNote);
        boolean both = p.supportsBoth();
        for (int i = 0; i < rgTheme.getChildCount(); i++) rgTheme.getChildAt(i).setEnabled(both);
        int checkedId;
        if (both) {
            String mode = ThemeUtil.getMode(this);
            checkedId = ThemeUtil.MODE_LIGHT.equals(mode) ? R.id.rbThemeLight
                    : ThemeUtil.MODE_DARK.equals(mode) ? R.id.rbThemeDark
                    : R.id.rbThemeSystem;
            note.setVisibility(View.GONE);
        } else {
            checkedId = p.supportsDark() ? R.id.rbThemeDark : R.id.rbThemeLight;
            note.setText(p.supportsDark() ? R.string.theme_mode_fixed_dark : R.string.theme_mode_fixed_light);
            note.setVisibility(View.VISIBLE);
        }
        ((RadioButton) findViewById(checkedId)).setChecked(true);
        updatingThemeUi = false;
    }

    /** דיאלוג רשימה: לכל ערכה נקודה בצבע הראשי שלה; הערכה הנוכחית מסומנת ב-V. */
    private void showPaletteDialog() {
        final ThemeUtil.Palette[] all = ThemeUtil.PALETTES;
        String currentId = ThemeUtil.getPalette(this).id;
        boolean dark = ThemeUtil.isDarkMode(this);
        CharSequence[] labels = new CharSequence[all.length];
        for (int i = 0; i < all.length; i++) {
            int swatchRes = dark ? (all[i].swatchDark != 0 ? all[i].swatchDark : all[i].swatchLight)
                    : (all[i].swatchLight != 0 ? all[i].swatchLight : all[i].swatchDark);
            int color = getResources().getColor(swatchRes); // getColor(int) - בטוח ל-API 19
            String text = "\u25CF  " + getString(all[i].labelRes) + (all[i].id.equals(currentId) ? "  (נבחר)" : "");
            SpannableString ss = new SpannableString(text);
            ss.setSpan(new ForegroundColorSpan(color), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            labels[i] = ss;
        }
        Dialogs.list(this, getString(R.string.theme_pick_palette), labels, new Dialogs.OnChoose() {
            @Override public void onChoose(int which) {
                if (all[which].id.equals(ThemeUtil.getPalette(SettingsActivity.this).id)) return;
                ThemeUtil.setPalette(SettingsActivity.this, all[which].id);
                recreate(); // מחיל את הערכה על המסך (BaseActivity יטפל במסכים האחרים ב-onResume)
            }
        });
    }

    // ------------------------------------------------------------------ שעון ותאריך ידני

    private void setupClockSection() {
        rgClock = (RadioGroup) findViewById(R.id.rgClock);
        tvClockNow = (TextView) findViewById(R.id.tvClockNow);
        clockManualBox = findViewById(R.id.clockManualBox);

        rgClock.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (updatingClockUi) return;
                if (checkedId == R.id.rbClockManual) {
                    if (!AppClock.isManual(SettingsActivity.this)) {
                        AppClock.setManualNow(SettingsActivity.this, AppClock.now()); // מתחילים מהשעה הנוכחית
                    }
                } else {
                    AppClock.useDeviceClock(SettingsActivity.this);
                }
                onClockChanged();
            }
        });
        findViewById(R.id.btnClockDate).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickAppDate(); }
        });
        findViewById(R.id.btnClockTime).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickAppTime(); }
        });
        refreshClockUi();
    }

    private void refreshClockUi() {
        updatingClockUi = true;
        boolean manual = AppClock.isManual(this);
        ((RadioButton) findViewById(manual ? R.id.rbClockManual : R.id.rbClockDevice)).setChecked(true);
        updatingClockUi = false;
        clockManualBox.setVisibility(manual ? View.VISIBLE : View.GONE);
        tvClockNow.setText(getString(R.string.clock_now_format,
                DateFormat.format("EEEE, d/M/yyyy  HH:mm", AppClock.now())));
    }

    private void pickAppDate() {
        Calendar c = AppClock.now();
        new DatePickerDialog(this, ThemeUtil.pickerTheme(this), new DatePickerDialog.OnDateSetListener() {
            @Override public void onDateSet(DatePicker view, int year, int month, int day) {
                Calendar n = AppClock.now();
                n.set(year, month, day); // שעה ודקה נשמרות
                AppClock.setManualNow(SettingsActivity.this, n);
                onClockChanged();
            }
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void pickAppTime() {
        Calendar c = AppClock.now();
        new TimePickerDialog(this, ThemeUtil.pickerTheme(this), new TimePickerDialog.OnTimeSetListener() {
            @Override public void onTimeSet(TimePicker view, int hour, int minute) {
                Calendar n = AppClock.now();
                n.set(Calendar.HOUR_OF_DAY, hour);
                n.set(Calendar.MINUTE, minute);
                n.set(Calendar.SECOND, 0);
                n.set(Calendar.MILLISECOND, 0);
                AppClock.setManualNow(SettingsActivity.this, n);
                onClockChanged();
            }
        }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show();
    }

    /** אחרי כל שינוי בשעון: כל האזעקות תלויות בו, ולכן מתזמנים אותן מחדש. */
    private void onClockChanged() {
        refreshClockUi();
        AlarmScheduler.rescheduleAllFromPrefs(this); // כולל התראות זמני היום
        MinyanWidgetProvider.reschedule(this);
    }

    // ------------------------------------------------------------------ התראות מניינים

    private void setupPrayerRow(final CheckBox checkBox, final Button timeButton, final String type) {
        boolean enabled = AlarmScheduler.isEnabled(this, type);
        int minutes = AlarmScheduler.getMinutesOfDay(this, type);
        checkBox.setChecked(enabled);
        timeButton.setText(formatMinutes(minutes) + " - " + getString(R.string.settings_set_time));

        checkBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                int currentMinutes = AlarmScheduler.getMinutesOfDay(SettingsActivity.this, type);
                AlarmScheduler.setAlarm(SettingsActivity.this, type, isChecked, currentMinutes);
            }
        });

        timeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTimePickerDialog(type, timeButton, checkBox);
            }
        });
    }

    /** בורר השעה המקורי של המכשיר (גלילה תקינה במקשים). */
    private void showTimePickerDialog(final String type, final Button timeButton, final CheckBox checkBox) {
        int cur = AlarmScheduler.getMinutesOfDay(this, type);
        new android.app.TimePickerDialog(this, ThemeUtil.pickerTheme(this), new android.app.TimePickerDialog.OnTimeSetListener() {
            @Override public void onTimeSet(android.widget.TimePicker view, int hour, int minute) {
                int newMinutes = hour * 60 + minute;
                timeButton.setText(formatMinutes(newMinutes) + " - " + getString(R.string.settings_set_time));
                AlarmScheduler.setAlarm(SettingsActivity.this, type, checkBox.isChecked(), newMinutes);
            }
        }, cur / 60, cur % 60, true).show();
    }

    private String formatMinutes(int minutesOfDay) {
        return String.format(Locale.US, "%02d:%02d", minutesOfDay / 60, minutesOfDay % 60);
    }

    private void requestIgnoreBatteryOptimizations() {
        if (Build.VERSION.SDK_INT >= 23 /* M - המנגנון קיים רק מכאן */) {
            String pkg = getPackageName();
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(pkg)) {
                Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                intent.setData(Uri.parse("package:" + pkg));
                startActivity(intent);
                return;
            }
        }
        Toast.makeText(this, R.string.settings_ignore_battery, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------ טעינת קובץ אישי

    /**
     * במכשירים ישנים (SDK < 29) בורר המערכת לרוב לא חושף עיון באחסון מקומי, ועל ROMs כשרים
     * מצומצמים ייתכן שאין בכלל אפליקציית ניהול קבצים - לכן שם פותחים את הדפדפן הפנימי.
     */
    private void openFilePicker() {
        if (Build.VERSION.SDK_INT < 29) {
            openInternalFileBrowser();
        } else {
            openSystemFilePicker();
        }
    }

    private void openSystemFilePicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(
                    Intent.createChooser(intent, getString(R.string.btn_load_file)),
                    REQUEST_CODE_OPEN_FILE);
        } catch (Exception e) {
            Toast.makeText(this, R.string.label_no_data, Toast.LENGTH_LONG).show();
        }
    }

    private void openInternalFileBrowser() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},
                    REQUEST_CODE_STORAGE_PERMISSION);
            return;
        }
        startActivityForResult(new Intent(this, FileBrowserActivity.class), REQUEST_CODE_BROWSE_FILE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQUEST_CODE_PERM_BACKUP_WRITE) {
            if (granted) writeBackupToPublicFolder();
            else Toast.makeText(this, R.string.backup_perm_denied, Toast.LENGTH_LONG).show();
            return;
        }
        if (requestCode == REQUEST_CODE_PERM_BACKUP_READ) {
            if (granted) startActivityForResult(new Intent(this, FileBrowserActivity.class), REQUEST_CODE_BACKUP_BROWSE);
            else Toast.makeText(this, R.string.file_browser_permission_denied, Toast.LENGTH_LONG).show();
            return;
        }
        if (requestCode == REQUEST_CODE_STORAGE_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startActivityForResult(new Intent(this, FileBrowserActivity.class), REQUEST_CODE_BROWSE_FILE);
            } else {
                Toast.makeText(this, R.string.file_browser_permission_denied, Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CODE_BACKUP_CREATE) {
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                writeBackupToUri(data.getData());
            }
            return;
        }
        if (requestCode == REQUEST_CODE_BACKUP_OPEN) {
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                confirmImportBackup(data.getData());
            }
            return;
        }
        if (requestCode == REQUEST_CODE_BACKUP_BROWSE) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                String path = data.getStringExtra(FileBrowserActivity.EXTRA_SELECTED_PATH);
                if (path != null) confirmImportBackup(Uri.fromFile(new java.io.File(path)));
            }
            return;
        }
        if (requestCode == REQUEST_CODE_OPEN_FILE && resultCode == Activity.RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri == null) return;
            importFile(uri);
        } else if (requestCode == REQUEST_CODE_BROWSE_FILE && resultCode == Activity.RESULT_OK && data != null) {
            String path = data.getStringExtra(FileBrowserActivity.EXTRA_SELECTED_PATH);
            if (path == null) return;
            importFile(Uri.fromFile(new java.io.File(path)));
        }
    }

    // ------------------------------------------------------------------ גיבוי והעברה

    private void setupBackupSection() {
        findViewById(R.id.btnBackupExport).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startBackupExport(); }
        });
        findViewById(R.id.btnBackupImport).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startBackupImport(); }
        });
    }

    /**
     * ייצוא: ACTION_CREATE_DOCUMENT רק ב-API 29+. במכשירים ישנים / מכשירי מקשים אפליקציית "קבצים"
     * של המערכת קורסת ("לצערנו קבצים עצר") כשנפתח בורר השמירה, ולכן שם כותבים ישירות לתיקיית
     * ההורדות / לאחסון הפרטי-חיצוני של האפליקציה, בלי לפתוח את בורר המערכת בכלל.
     */
    private void startBackupExport() {
        if (Build.VERSION.SDK_INT >= 29) {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, BackupManager.defaultFileName());
            if (intent.resolveActivity(getPackageManager()) != null) {
                try {
                    startActivityForResult(intent, REQUEST_CODE_BACKUP_CREATE);
                    return;
                } catch (Exception ignored) {
                    // נופלים לכתיבה ישירה
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQUEST_CODE_PERM_BACKUP_WRITE);
            return;
        }
        writeBackupToPublicFolder();
    }

    private void writeBackupToUri(Uri uri) {
        if (uri == null) {
            Toast.makeText(this, getString(R.string.backup_export_fail, getString(R.string.backup_err_generic)),
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            BackupManager.buildJson(this); // אימות שהבנייה עובדת לפני פתיחת הקובץ (שלא יישאר קובץ ריק)
            java.io.OutputStream out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new java.io.IOException("no stream");
            try {
                BackupManager.writeTo(this, out);
            } finally {
                out.close();
            }
            Toast.makeText(this, R.string.backup_export_ok_generic, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.backup_export_fail, friendlyIoError(e)),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** API 19-28: Download הציבורי; API 29+: תיקיית האפליקציה בחיצוני (נגישה במנהל קבצים / USB). */
    private void writeBackupToPublicFolder() {
        java.io.File dir = null;
        if (Build.VERSION.SDK_INT <= 28) {
            dir = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS);
        }
        try {
            java.io.File f;
            try {
                if (dir == null) throw new java.io.IOException("scoped");
                f = BackupManager.writeToDir(this, dir);
            } catch (Exception first) {
                java.io.File ext = getExternalFilesDir(null);
                if (ext == null) throw first;
                f = BackupManager.writeToDir(this, ext);
            }
            Toast.makeText(this, getString(R.string.backup_export_ok, f.getAbsolutePath()),
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.backup_export_fail, friendlyIoError(e)),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** ייבוא: API 29+ בורר המערכת; ישן - הדפדפן הפנימי (כמו טעינת קובץ אישי). */
    private void startBackupImport() {
        if (Build.VERSION.SDK_INT < 29) {
            if (Build.VERSION.SDK_INT >= 23
                    && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                            != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},
                        REQUEST_CODE_PERM_BACKUP_READ);
                return;
            }
            startActivityForResult(new Intent(this, FileBrowserActivity.class), REQUEST_CODE_BACKUP_BROWSE);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_CODE_BACKUP_OPEN);
        } catch (Exception e) {
            Toast.makeText(this, R.string.backup_no_picker, Toast.LENGTH_LONG).show();
        }
    }

    private void confirmImportBackup(final Uri uri) {
        Dialogs.confirm(this, getString(R.string.backup_import_confirm),
                getString(R.string.backup_import_yes), getString(R.string.btn_cancel), new Runnable() {
                    @Override public void run() { doImportBackup(uri); }
                });
    }

    private void doImportBackup(Uri uri) {
        java.io.InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) throw new java.io.IOException("no stream");
            BackupManager.importFrom(this, in);
            Toast.makeText(this, R.string.backup_import_ok, Toast.LENGTH_LONG).show();
            recreate(); // מחיל את ערכת הנושא ומרענן את כל המסך
        } catch (BackupManager.BackupException e) {
            Toast.makeText(this, getString(R.string.backup_import_fail, e.getMessage()), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.backup_import_fail, friendlyIoError(e)),
                    Toast.LENGTH_LONG).show();
        } finally {
            if (in != null) {
                try { in.close(); } catch (java.io.IOException ignored) { }
            }
        }
    }

    /** הודעה בעברית לשגיאת קובץ (בלי טקסט טכני/אנגלי גולמי). */
    private String friendlyIoError(Exception e) {
        if (e instanceof SecurityException) return getString(R.string.backup_err_denied);
        String m = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.US);
        if (m.contains("enospc") || m.contains("space")) return getString(R.string.backup_err_space);
        if (m.contains("eacces") || m.contains("permission") || m.contains("not writable")
                || m.contains("read-only") || m.contains("erofs")) return getString(R.string.backup_err_denied);
        return getString(R.string.backup_err_generic);
    }

    private void importFile(Uri uri) {
        try {
            MinyanDataStore.importFromUri(this, uri);
            Toast.makeText(this, R.string.btn_load_file, Toast.LENGTH_SHORT).show();
            refreshSourceUi();
        } catch (Exception e) {
            String msg = getString(R.string.label_load_error, friendlyIoError(e));
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        }
    }
}
