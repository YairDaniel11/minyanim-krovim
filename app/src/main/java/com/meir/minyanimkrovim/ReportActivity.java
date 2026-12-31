package com.meir.minyanimkrovim;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * דיווח על בית כנסת: עדכון שעות (EXTRA_SHUL_ID) או הוספת בית כנסת חסר (בלי EXTRA_SHUL_ID).
 * הכול בכפתורים וברשימות, כדי שיעבוד במקשים. השליחה: ReportSender. אותו מסך באתר: report.html.
 */
public class ReportActivity extends BaseActivity {

    public static final String EXTRA_SHUL_ID = "shul_id";
    private static final int REQUEST_LOCATION = 1;
    private static final String[] DAYS = {"weekday", "friday", "shabbat"};
    private static final int[] DAY_NAMES = {R.string.report_day_weekday, R.string.report_day_friday, R.string.report_day_shabbat};
    private static final String[] PRAYERS = {"shacharit", "mincha", "arvit"};
    private static final int[] PRAYER_NAMES = {R.string.prayer_shacharit, R.string.prayer_mincha, R.string.prayer_arvit};
    /**
     * "" = שעה קבועה; "=..." = בחירה מוכנה בלי להקליד (נץ החמה, 20 דקות לפני או אחרי השקיעה);
     * השאר יחסית לשקיעה או לנץ, עם מספר דקות שמקלידים.
     */
    private static final String[] KINDS = {"", "=נץ", "=שקיעה-20", "=שקיעה+20", "שקיעה-", "שקיעה+", "נץ-", "נץ+"};
    private static final int[] KIND_NAMES = {R.string.report_kind_fixed, R.string.report_kind_netz,
            R.string.report_kind_before_sunset_20, R.string.report_kind_after_sunset_20, R.string.report_kind_before_sunset,
            R.string.report_kind_after_sunset, R.string.report_kind_before_sunrise, R.string.report_kind_after_sunrise};

    private static boolean ready(int kind) { return KINDS[kind].startsWith("="); }

    /** שעה אחת: t = "19:30" / "שקיעה-15", n = הערה. */
    private static final class Item {
        final String t, n;
        Item(String t, String n) { this.t = t; this.n = n; }
        @Override public String toString() { return t + "|" + n; }
    }

    private String shulId;                 // null = בית כנסת חדש
    private String shulName = "", shulAddress = "";
    private final Map<String, List<Item>> original = new LinkedHashMap<>(), now = new LinkedHashMap<>();
    private JSONObject dates;
    /** לכל תפילה - השעות שמשתמשים הוסיפו או שינו (שדה "cut"); null בקובץ עדכונים ישן. */
    private JSONObject changed;
    private int day;
    private LinearLayout box, hoursBox, nearBox;
    private final Button[] dayTabs = new Button[DAYS.length];
    private EditText etName, etAddress;
    private Button btnNusach, btnSend;
    private TextView tvPlace;
    private String nusach = "";
    private double lat = Double.NaN, lon = Double.NaN;
    private LocationHelper locator;
    private Dialog open;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_report);
        box = (LinearLayout) findViewById(R.id.reportBox);
        shulId = getIntent().getStringExtra(EXTRA_SHUL_ID);
        for (String d : DAYS) for (String p : PRAYERS) {
            original.put(d + "." + p, new ArrayList<Item>());
            now.put(d + "." + p, new ArrayList<Item>());
        }
        if (shulId != null && !readShul()) { finish(); return; }
        if (state != null) restore(state);
        setTitle(shulId == null ? R.string.report_title_add : R.string.report_title_update);
        build();
    }

    // ---------------------------------------------------------------- נתונים

    private boolean readShul() {
        try {
            JSONObject s = MinyanDataStore.findNational(this, shulId);
            if (s == null) return false;
            shulName = s.optString("name", "");
            shulAddress = s.optString("address", "");
            dates = s.optJSONObject("cu");
            changed = s.optJSONObject("cut");
            JSONObject prayers = s.optJSONObject("prayers");
            for (int d = 0; prayers != null && d < DAYS.length; d++) {
                JSONObject dayObj = prayers.optJSONObject(DAYS[d]);
                for (int p = 0; dayObj != null && p < PRAYERS.length; p++) {
                    List<Item> list = items(dayObj.opt(PRAYERS[p]));
                    original.get(DAYS[d] + "." + PRAYERS[p]).addAll(list);
                    now.get(DAYS[d] + "." + PRAYERS[p]).addAll(list);
                }
            }
            return true;
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.label_load_error, e.getMessage()), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private static List<Item> items(Object raw) {
        List<Item> out = new ArrayList<>();
        JSONArray a = raw instanceof JSONArray ? (JSONArray) raw : new JSONArray();
        if (raw instanceof String) a.put(raw);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            String t = o == null ? a.optString(i, "") : o.optString("t", "");
            if (ReportSender.isTime(t.trim())) out.add(new Item(t.trim(), o == null ? "" : o.optString("n", "")));
        }
        return out;
    }

    private static JSONArray json(List<Item> list) throws JSONException {
        JSONArray a = new JSONArray();
        for (Item i : list) {
            JSONObject o = new JSONObject().put("t", i.t);
            String n = ReportSender.cleanNote(i.n);
            if (n.length() > 0) o.put("n", n);
            a.put(o);
        }
        return a;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) { // סיבוב מסך או החלפת ערכת צבעים באמצע מילוי
        super.onSaveInstanceState(out);
        try {
            JSONObject s = new JSONObject();
            for (Map.Entry<String, List<Item>> e : now.entrySet()) s.put(e.getKey(), json(e.getValue()));
            out.putString("slots", s.toString());
        } catch (JSONException ignored) { }
        out.putInt("day", day);
        out.putString("nusach", nusach);
        out.putDouble("lat", lat);
        out.putDouble("lon", lon);
        if (etName != null) {
            out.putString("name", etName.getText().toString());
            out.putString("address", etAddress.getText().toString());
        }
    }

    private void restore(Bundle in) {
        try {
            JSONObject s = new JSONObject(in.getString("slots", "{}"));
            for (Map.Entry<String, List<Item>> e : now.entrySet()) {
                if (!s.has(e.getKey())) continue;
                e.getValue().clear();
                e.getValue().addAll(items(s.opt(e.getKey())));
            }
        } catch (JSONException ignored) { }
        day = in.getInt("day");
        nusach = in.getString("nusach", "");
        lat = in.getDouble("lat", Double.NaN);
        lon = in.getDouble("lon", Double.NaN);
        if (shulId == null) {
            shulName = in.getString("name", "");
            shulAddress = in.getString("address", "");
        }
    }

    // ---------------------------------------------------------------- מסך

    private TextView label(CharSequence s, int size, int colorAttr, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(resolveAttrColor(colorAttr));
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(0, Dialogs.dp(this, 6), 0, Dialogs.dp(this, 2));
        return t;
    }

    private EditText field(int hint, String value, int max) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setTextSize(16);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        e.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        e.setTextColor(resolveAttrColor(R.attr.colorTextMain));
        e.setHintTextColor(resolveAttrColor(R.attr.colorTextSecondary));
        return e;
    }

    private Button button(LinearLayout to, CharSequence s, boolean filled, View.OnClickListener l) {
        Button b = Dialogs.button(this, s, filled);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Dialogs.dp(this, 4), 0, Dialogs.dp(this, 4));
        to.addView(b, lp);
        return b;
    }

    private void build() {
        if (shulId != null) {
            box.addView(label(shulName, 18, R.attr.m3Primary, true));
            if (shulAddress.length() > 0) box.addView(label(shulAddress, 14, R.attr.colorTextSecondary, false));
            box.addView(label(getString(R.string.report_only_changes), 14, R.attr.colorTextMain, false));
        } else {
            buildAddFields();
        }

        LinearLayout tabs = new LinearLayout(this);
        for (int i = 0; i < DAYS.length; i++) {
            final int d = i;
            dayTabs[i] = Dialogs.button(this, getString(DAY_NAMES[i]), false);
            dayTabs[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { day = d; drawHours(); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(Dialogs.dp(this, 2), Dialogs.dp(this, 8), Dialogs.dp(this, 2), 0);
            tabs.addView(dayTabs[i], lp);
        }
        box.addView(tabs);
        hoursBox = new LinearLayout(this);
        hoursBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(hoursBox);
        drawHours();

        btnSend = button(box, getString(R.string.report_send), true, new View.OnClickListener() {
            @Override public void onClick(View v) { submit(); }
        });
        if (shulId != null) {
            button(box, getString(R.string.report_closed), false, new View.OnClickListener() {
                @Override public void onClick(View v) { confirmKind(R.string.report_closed_ask, "close"); }
            });
            if (dates != null && !shulId.startsWith("u")) {
                button(box, getString(R.string.report_revert), false, new View.OnClickListener() {
                    @Override public void onClick(View v) { confirmKind(R.string.report_revert_ask, "revert"); }
                });
            }
        }
        box.addView(label(getString(R.string.report_privacy), 13, R.attr.colorTextSecondary, false));
    }

    private void buildAddFields() {
        etName = field(R.string.report_name_hint, shulName, 60);
        etAddress = field(R.string.report_address_hint, shulAddress, 80);
        box.addView(label(getString(R.string.report_name), 14, R.attr.colorTextMain, true));
        box.addView(etName);
        box.addView(label(getString(R.string.report_address), 14, R.attr.colorTextMain, true));
        button(box, getString(R.string.report_find_address), false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                AddressPicker.show(ReportActivity.this, new AddressPicker.OnPick() {
                    @Override public void onPick(AddressGeocoder.Result r) {
                        if (isGone()) return;
                        String l = r.label == null ? "" : r.label;
                        etAddress.setText(l.length() > 80 ? l.substring(0, 80) : l);
                        setPlace(r.lat, r.lon);
                    }
                });
            }
        });
        button(box, getString(R.string.report_my_location), false, new View.OnClickListener() {
            @Override public void onClick(View v) { locate(); }
        });
        box.addView(etAddress);
        tvPlace = label("", 14, R.attr.m3Primary, true);
        box.addView(tvPlace);
        nearBox = new LinearLayout(this);
        nearBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(nearBox);
        btnNusach = button(box, "", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String[] opts = getResources().getStringArray(R.array.report_nusach);
                show(Dialogs.list(ReportActivity.this, getString(R.string.report_nusach), opts, new Dialogs.OnChoose() {
                    @Override public void onChoose(int i) { nusach = i == 0 ? "" : opts[i]; drawNusach(); }
                }));
            }
        });
        drawNusach();
        drawPlace();
        etName.requestFocus();
    }

    private void drawNusach() {
        btnNusach.setText(getString(R.string.report_nusach_is, nusach.length() == 0 ? getString(R.string.report_unknown) : nusach));
    }

    private void drawPlace() {
        tvPlace.setText(Double.isNaN(lat) ? R.string.report_place_missing : R.string.report_place_set);
        nearBox.removeAllViews();
        if (Double.isNaN(lat)) return;
        // אולי הוא כבר רשום: אז מעדכנים אותו במקום ליצור כפילות
        try {
            int n = 0;
            for (final MinyanDataStore.ShulInfo s : MinyanDataStore.listAllNational(this)) {
                if (MinyanDataStore.distanceKm(lat, lon, s.lat, s.lon) > 0.1 || n == 5) continue;
                if (n++ == 0) nearBox.addView(label(getString(R.string.report_already_here), 14, R.attr.colorTextMain, false));
                button(nearBox, s.name, false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        startActivity(new Intent(ReportActivity.this, ReportActivity.class).putExtra(EXTRA_SHUL_ID, s.id));
                        finish();
                    }
                });
            }
        } catch (Exception ignored) { }
    }

    private void setPlace(double la, double lo) {
        lat = la;
        lon = lo;
        drawPlace();
    }

    private void locate() {
        if (!LocationHelper.hasSupport(this)) {
            Toast.makeText(this, R.string.geo_gps_off, Toast.LENGTH_LONG).show();
            return;
        }
        if (!LocationHelper.hasPermission(this)) { // רק ב-Android 6 ומעלה; לפני כן ההרשאה ניתנת בהתקנה
            if (Build.VERSION.SDK_INT >= 23) requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_LOCATION);
            return;
        }
        Toast.makeText(this, R.string.geo_gps_wait, Toast.LENGTH_LONG).show();
        if (locator == null) locator = new LocationHelper(this);
        locator.locateOnce(new LocationHelper.Callback() {
            @Override public void onFix(Location l) { if (!isGone()) setPlace(l.getLatitude(), l.getLongitude()); }
            @Override public void onError(int msgRes) { if (!isGone()) Toast.makeText(ReportActivity.this, msgRes, Toast.LENGTH_LONG).show(); }
        }, 30000);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == REQUEST_LOCATION && LocationHelper.hasPermission(this)) locate();
    }

    /** השעות של היום שנבחר. לחיצה על שעה פותחת עריכה או מחיקה. */
    private void drawHours() {
        for (int i = 0; i < DAYS.length; i++) {
            dayTabs[i].setBackgroundResource(resolveAttrDrawable(i == day ? R.attr.bgFilled : R.attr.bgTonal));
            dayTabs[i].setTextColor(resolveAttrColor(i == day ? R.attr.m3OnPrimary : R.attr.m3OnSecondaryContainer));
        }
        hoursBox.removeAllViews();
        for (int p = 0; p < PRAYERS.length; p++) {
            final String key = DAYS[day] + "." + PRAYERS[p];
            final String prayer = getString(PRAYER_NAMES[p]);
            final List<Item> list = now.get(key);
            hoursBox.addView(label(prayer, 16, R.attr.m3Primary, true));
            String date = dates == null ? "" : dates.optString(key, "");
            final JSONArray marked = changed == null ? null : changed.optJSONArray(key);
            if (date.length() > 0 && marked == null) hoursBox.addView(label(getString(R.string.community_updated_on, CommunityData.shortDate(date)), 13, R.attr.colorTextSecondary, false));
            for (int i = 0; i < list.size(); i++) {
                final int index = i;
                String text = readable(list.get(i));
                // רק שעה שמשתמשים הוסיפו או שינו מסומנת, ולא כל השעות של התפילה
                if (date.length() > 0 && marked != null && contains(marked, list.get(i).t)) {
                    text += "\n" + getString(R.string.community_updated_on, CommunityData.shortDate(date));
                }
                button(hoursBox, text, false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        CharSequence[] opts = {getString(R.string.report_edit), getString(R.string.report_delete)};
                        show(Dialogs.list(ReportActivity.this, readable(list.get(index)), opts, new Dialogs.OnChoose() {
                            @Override public void onChoose(int which) {
                                if (which == 0) editTime(prayer, list, index);
                                else { list.remove(index); drawHours(); }
                            }
                        }));
                    }
                });
            }
            Button add = button(hoursBox, getString(R.string.report_add_time, prayer), false, new View.OnClickListener() {
                @Override public void onClick(View v) { editTime(prayer, list, -1); }
            });
            add.setTextSize(13);
        }
    }

    private static boolean contains(JSONArray a, String t) {
        for (int i = 0; i < a.length(); i++) if (t.equals(a.optString(i, ""))) return true;
        return false;
    }

    private String readable(Item i) {
        String[] k = ReportSender.fromTime(i.t);
        String t = i.t;
        int ready = -1;
        for (int j = 1; j < KINDS.length; j++) if (ready(j) && KINDS[j].substring(1).equals(i.t)) ready = j;
        if (ready > 0) {
            t = getString(KIND_NAMES[ready]);
        } else if (k[0].length() > 0) {
            for (int j = 1; j < KINDS.length; j++) if (KINDS[j].equals(k[0])) t = getString(KIND_NAMES[j]) + ": " + k[1];
        }
        return i.n.length() > 0 ? t + " (" + i.n + ")" : t;
    }

    /** index = -1: שעה חדשה. */
    private void editTime(String prayer, final List<Item> list, final int index) {
        final Item old = index < 0 ? new Item("", "") : list.get(index);
        final String[] start = ReportSender.fromTime(old.t);
        final int[] kind = {0};
        for (int i = 0; i < KINDS.length; i++) if (KINDS[i].equals(start[0])) kind[0] = i;
        for (int i = 0; i < KINDS.length; i++) if (ready(i) && KINDS[i].substring(1).equals(old.t)) kind[0] = i;
        LinearLayout form = new LinearLayout(this);
        final Dialog d = Dialogs.base(this, prayer, form);
        final EditText value = field(R.string.report_time_hint, start[1], 5);
        value.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        final EditText note = field(R.string.report_note_hint, old.n, 80);
        final Button bKind = Dialogs.button(this, "", false);
        final Runnable drawKind = new Runnable() {
            @Override public void run() {
                bKind.setText(KIND_NAMES[kind[0]]);
                value.setHint(kind[0] == 0 ? R.string.report_time_hint : R.string.report_minutes_hint);
                value.setVisibility(ready(kind[0]) ? View.GONE : View.VISIBLE); // בחירה מוכנה: אין מה להקליד
            }
        };
        bKind.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                CharSequence[] names = new CharSequence[KINDS.length];
                for (int i = 0; i < names.length; i++) names[i] = getString(KIND_NAMES[i]);
                Dialogs.list(ReportActivity.this, getString(R.string.report_kind), names, new Dialogs.OnChoose() {
                    @Override public void onChoose(int i) {
                        if ((i == 0) != (kind[0] == 0) || ready(i) || ready(kind[0])) value.setText("");
                        kind[0] = i;
                        drawKind.run();
                        (ready(i) ? note : value).requestFocus();
                    }
                });
            }
        });
        drawKind.run();
        form.addView(bKind);
        form.addView(value);
        form.addView(note);
        LinearLayout row = new LinearLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(Dialogs.dp(this, 4), Dialogs.dp(this, 8), Dialogs.dp(this, 4), 0);
        Button cancel = Dialogs.button(this, getString(R.string.geo_cancel), false), ok = Dialogs.button(this, getString(R.string.report_ok), true);
        cancel.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { d.dismiss(); } });
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String t = ready(kind[0]) ? KINDS[kind[0]].substring(1) : ReportSender.toTime(KINDS[kind[0]], value.getText().toString());
                if (t == null) {
                    Toast.makeText(ReportActivity.this, kind[0] == 0 ? R.string.report_time_bad : R.string.report_minutes_bad, Toast.LENGTH_LONG).show();
                    return;
                }
                Item i = new Item(t, note.getText().toString().trim());
                if (index < 0) list.add(i); else list.set(index, i);
                d.dismiss();
                drawHours();
            }
        });
        row.addView(cancel, lp);
        row.addView(ok, lp);
        form.addView(row);
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
        show(d);
        (ready(kind[0]) ? note : value).requestFocus();
    }

    private void show(Dialog d) { open = d; }

    // ---------------------------------------------------------------- שליחה

    private void submit() {
        try {
            JSONObject slots = new JSONObject();
            boolean gone = false, any = false;
            for (Map.Entry<String, List<Item>> e : now.entrySet()) {
                boolean changed = !e.getValue().toString().equals(original.get(e.getKey()).toString());
                if (!changed) continue;
                slots.put(e.getKey(), json(e.getValue()));
                any = true;
                if (e.getValue().isEmpty()) gone = true;
            }
            JSONObject r = new JSONObject();
            if (shulId == null) {
                shulName = etName.getText().toString().trim();
                shulAddress = etAddress.getText().toString().trim();
                if (shulName.length() < 2) { warn(R.string.report_need_name, etName); return; }
                if (Double.isNaN(lat)) { warn(R.string.report_need_place, null); return; }
                if (shulAddress.length() < 3) { warn(R.string.report_need_address, etAddress); return; }
                if (ReportSender.forbidden(shulName) || ReportSender.forbidden(shulAddress)) { warn(R.string.report_forbidden, etName); return; }
                if (!any) { warn(R.string.report_need_time, null); return; }
                r.put("kind", "add").put("nusach", nusach).put("lat", lat).put("lon", lon);
            } else {
                if (!any) { warn(R.string.report_no_change, null); return; }
                r.put("kind", "update").put("shul", shulId);
            }
            r.put("name", cut(shulName, 90)).put("address", cut(shulAddress, 120)).put("slots", slots);
            send(r, gone ? R.string.report_thanks_deleted : R.string.report_thanks);
        } catch (JSONException e) {
            warn(R.string.report_failed, null);
        }
    }

    private static String cut(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }

    private void warn(int msg, View focus) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        if (focus != null) focus.requestFocus();
    }

    private void confirmKind(int question, final String kind) {
        show(Dialogs.confirm(this, getString(question), getString(R.string.report_yes), getString(R.string.geo_cancel), new Runnable() {
            @Override public void run() {
                try {
                    send(new JSONObject().put("kind", kind).put("shul", shulId).put("name", cut(shulName, 90)).put("address", cut(shulAddress, 120)),
                            R.string.report_thanks_simple);
                } catch (JSONException ignored) { }
            }
        }));
    }

    private void send(final JSONObject report, final int thanks) {
        if (!NetPrefs.isOnline(this)) { offerLater(report, getString(R.string.report_net_off)); return; }
        btnSend.setEnabled(false);
        btnSend.setText(R.string.report_sending);
        final Context app = getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                IOException error = null;
                try { ReportSender.send(app, report); } catch (IOException e) { error = e; }
                final IOException err = error;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (err == null) {
                            Toast.makeText(app, thanks, Toast.LENGTH_LONG).show();
                            if (!isGone()) finish();
                            return;
                        }
                        if (isGone()) { // המסך נסגר באמצע השליחה - לא מאבדים את הדיווח
                            ReportSender.enqueue(app, report);
                            return;
                        }
                        btnSend.setEnabled(true);
                        btnSend.setText(R.string.report_send);
                        offerLater(report, getString("closed".equals(err.getMessage()) ? R.string.report_not_open : R.string.report_no_net));
                    }
                });
            }
        }, "report-send").start();
    }

    private void offerLater(final JSONObject report, String why) {
        show(Dialogs.confirm(this, why, getString(R.string.report_save_later), getString(R.string.geo_cancel), new Runnable() {
            @Override public void run() {
                ReportSender.enqueue(ReportActivity.this, report);
                Toast.makeText(ReportActivity.this, R.string.report_saved, Toast.LENGTH_LONG).show();
                finish();
            }
        }));
    }

    private boolean isGone() { return isFinishing() || isDestroyed(); }

    @Override
    protected void onDestroy() {
        if (open != null) try { open.dismiss(); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
