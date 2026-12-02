package com.meir.minyanimkrovim;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** מסך "התראות": התראות לזמני היום והתראות שחרית/מנחה/ערבית. */
public class AlarmsActivity extends BaseActivity {

    private static final int[] BEFORE_OPTIONS = {0, 5, 10, 15, 20, 30, 45, 60, 90};
    private CheckBox cbShacharit, cbMincha, cbArvit;
    private Button btnTimeShacharit, btnTimeMincha, btnTimeArvit;
    private LinearLayout zmanAlarmList;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_alarms);
        setTitle(R.string.alarms_title);
        cbShacharit = (CheckBox) findViewById(R.id.cbShacharit);
        cbMincha = (CheckBox) findViewById(R.id.cbMincha);
        cbArvit = (CheckBox) findViewById(R.id.cbArvit);
        btnTimeShacharit = (Button) findViewById(R.id.btnTimeShacharit);
        btnTimeMincha = (Button) findViewById(R.id.btnTimeMincha);
        btnTimeArvit = (Button) findViewById(R.id.btnTimeArvit);
        zmanAlarmList = (LinearLayout) findViewById(R.id.zmanAlarmList);
        findViewById(R.id.btnAddZmanAlarm).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startAddZmanAlarm(); }
        });
        refreshZmanAlarmList();
        setupPrayerRow(cbShacharit, btnTimeShacharit, AlarmScheduler.TYPE_SHACHARIT);
        setupPrayerRow(cbMincha, btnTimeMincha, AlarmScheduler.TYPE_MINCHA);
        setupPrayerRow(cbArvit, btnTimeArvit, AlarmScheduler.TYPE_ARVIT);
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
                        ZmanAlarmStore.remove(AlarmsActivity.this, id);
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
                        boolean ok = ZmanAlarmStore.add(AlarmsActivity.this, key, before, which == 0);
                        Toast.makeText(AlarmsActivity.this,
                                ok ? R.string.zman_alarm_added : R.string.zman_alarm_need_location,
                                Toast.LENGTH_SHORT).show();
                        refreshZmanAlarmList();
                    }
                });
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
                int currentMinutes = AlarmScheduler.getMinutesOfDay(AlarmsActivity.this, type);
                AlarmScheduler.setAlarm(AlarmsActivity.this, type, isChecked, currentMinutes);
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
                AlarmScheduler.setAlarm(AlarmsActivity.this, type, checkBox.isChecked(), newMinutes);
            }
        }, cur / 60, cur % 60, true).show();
    }

    private String formatMinutes(int minutesOfDay) {
        return String.format(Locale.US, "%02d:%02d", minutesOfDay / 60, minutesOfDay % 60);
    }

}
