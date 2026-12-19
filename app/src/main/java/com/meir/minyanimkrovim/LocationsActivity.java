package com.meir.minyanimkrovim;

import android.Manifest;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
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
 * עד ארבעה מיקומים שמורים (ברירת מחדל: בית / עבודה, ועוד אפשר להוסיף). לכל מיקום: שם חופשי שהמשתמש קובע, תיאור,
 * והגדרה באחת הדרכים: הקלדת כתובת, בחירת עיר/שכונה, בחירה לפי בית כנסת, או מיקום נוכחי (GPS).
 * השמירה דרך AreaPrefs.setProfile - המיקום הפעיל מועתק לאזור הרגיל, ולכן שורת המיקום
 * במסך הראשי מציגה את הכתובת שנשמרה.
 */
public class LocationsActivity extends BaseActivity {

    private static final int REQ_SHUL_BASE = 3000;   // + מספר החריץ
    private static final int REQ_LOCATION_PERM = 3100;
    private static final long GPS_TIMEOUT_MS = 30000;
    private static final long FRESH_FIX_MS = 2 * 60 * 1000L;
    private static final long MAX_STALE_MS = 24 * 60 * 60 * 1000L;

    private interface OnText { void onText(String text); }

    private LinearLayout container;
    private String lastQuery = "";
    private int gpsSlot = -1;

    // GPS
    private LocationManager locationManager;
    private LocationListener gpsListener;
    private Location staleFallback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable gpsTimeout = new Runnable() {
        @Override public void run() { onGpsTimeout(); }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_locations);
        setTitle(R.string.geo_locations_title);
        container = (LinearLayout) findViewById(R.id.locContainer);
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopLocating();
    }

    @Override
    protected void onDestroy() {
        stopLocating();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** האם המסך נסגר/נהרס - callbacks אסינכרוניים (חיפוש כתובת, GPS) לא יציגו דיאלוגים/Toast אחרי זה. */
    private boolean isGone() {
        return isFinishing() || (Build.VERSION.SDK_INT >= 17 && isDestroyed());
    }

    // ------------------------------------------------------------------ תצוגה

    private void refresh() {
        container.removeAllViews();
        int visible = AreaPrefs.getVisibleProfileCount(this);
        for (int slot = 0; slot < visible; slot++) container.addView(buildCard(slot));
        if (visible < AreaPrefs.PROFILE_COUNT) {
            Button add = cardButton(R.string.geo_add_location, false, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    AreaPrefs.addProfileSlot(LocationsActivity.this);
                    refresh();
                }
            });
            container.addView(add);
        }
    }

    private View buildCard(final int slot) {
        boolean has = AreaPrefs.hasProfile(this, slot);
        boolean active = has && AreaPrefs.getActiveProfile(this) == slot;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(resolveAttrDrawable(R.attr.bgCard));
        int pad = Dialogs.dp(this, 14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = Dialogs.dp(this, 14);
        card.setLayoutParams(clp);

        TextView title = new TextView(this);
        String label = AreaPrefs.getProfileLabel(this, slot);
        title.setText(active ? label + " " + getString(R.string.geo_slot_active) : label);
        title.setTextColor(resolveAttrColor(R.attr.colorTextMain));
        title.setTextSize(16);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        card.addView(title);

        TextView desc = new TextView(this);
        desc.setText(has ? AreaPrefs.getProfileName(this, slot) : getString(R.string.geo_slot_none));
        desc.setTextColor(resolveAttrColor(R.attr.colorTextSecondary));
        desc.setTextSize(13);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Dialogs.dp(this, 2);
        dlp.bottomMargin = Dialogs.dp(this, 10);
        card.addView(desc, dlp);

        card.addView(cardButton(R.string.geo_set_location, true, new View.OnClickListener() {
            @Override public void onClick(View v) { chooseMethod(slot); }
        }));
        if (has) {
            if (!active) {
                card.addView(cardButton(R.string.geo_activate, false, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        AreaPrefs.activateProfileAndReschedule(LocationsActivity.this, slot);
                        refresh();
                    }
                }));
            }
            card.addView(cardButton(R.string.geo_delete, false, new View.OnClickListener() {
                @Override public void onClick(View v) { confirmDelete(slot); }
            }));
        }
        // עריכת שם - זמינה תמיד, גם למיקום שעוד לא הוגדר
        card.addView(cardButton(R.string.geo_edit_name, false, new View.OnClickListener() {
            @Override public void onClick(View v) { editName(slot); }
        }), has ? card.getChildCount() - 1 : card.getChildCount());
        return card;
    }

    private Button cardButton(int textRes, boolean filled, View.OnClickListener l) {
        Button b = Dialogs.button(this, getString(textRes), filled);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Dialogs.dp(this, 6);
        b.setLayoutParams(lp);
        return b;
    }

    // ------------------------------------------------------------------ שם ומחיקה

    private void editName(final int slot) {
        inputDialog(getString(R.string.geo_name_title), getString(R.string.geo_name_hint),
                AreaPrefs.getProfileLabel(this, slot), null, getString(R.string.geo_save),
                new OnText() {
                    @Override public void onText(String text) {
                        String label = text.trim();
                        if (label.length() == 0) return;
                        AreaPrefs.setProfileLabel(LocationsActivity.this, slot, label);
                        refresh();
                    }
                });
    }

    private void confirmDelete(final int slot) {
        Dialogs.confirm(this,
                getString(R.string.geo_delete_confirm, AreaPrefs.getProfileLabel(this, slot)),
                getString(R.string.geo_delete_yes), getString(R.string.geo_cancel), new Runnable() {
                    @Override public void run() {
                        AreaPrefs.clearProfile(LocationsActivity.this, slot);
                        AreaPrefs.trimVisibleSlots(LocationsActivity.this);
                        AreaPrefs.refreshLocationDependents(LocationsActivity.this);
                        refresh();
                    }
                });
    }

    // ------------------------------------------------------------------ בחירת דרך הגדרה

    private void chooseMethod(final int slot) {
        final List<String> labels = new ArrayList<>();
        final List<Integer> ids = new ArrayList<>();
        labels.add(getString(R.string.geo_method_address)); ids.add(0);
        labels.add(getString(R.string.geo_method_city)); ids.add(1);
        labels.add(getString(R.string.geo_method_shul)); ids.add(2);
        if (hasLocationSupport()) { labels.add(getString(R.string.geo_method_gps)); ids.add(3); }
        Dialogs.list(this, getString(R.string.geo_method_title, AreaPrefs.getProfileLabel(this, slot)),
                labels.toArray(new String[0]), new Dialogs.OnChoose() {
                    @Override public void onChoose(int index) {
                        switch (ids.get(index)) {
                            case 0: showAddressDialog(slot); break;
                            case 1: pickCity(slot); break;
                            case 2: pickByShul(slot); break;
                            default: startGps(slot); break;
                        }
                    }
                });
    }

    private void pickCity(final int slot) {
        final DefaultCities.City[] cities = DefaultCities.ALL;
        String[] labels = new String[cities.length];
        for (int i = 0; i < cities.length; i++) labels[i] = cities[i].name;
        Dialogs.list(this, getString(R.string.area_pick_city), labels, new Dialogs.OnChoose() {
            @Override public void onChoose(int which) {
                saveSlot(slot, cities[which].name, cities[which].lat, cities[which].lon);
            }
        });
    }

    private void pickByShul(int slot) {
        Intent i = new Intent(this, ShulListActivity.class);
        i.putExtra(ShulListActivity.EXTRA_MODE, ShulListActivity.MODE_PICK_CENTER);
        startActivityForResult(i, REQ_SHUL_BASE + slot);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        int slot = requestCode - REQ_SHUL_BASE;
        if (slot >= 0 && slot < AreaPrefs.PROFILE_COUNT && resultCode == RESULT_OK && data != null) {
            saveSlot(slot, data.getStringExtra(ShulListActivity.EXTRA_RESULT_NAME),
                    data.getDoubleExtra(ShulListActivity.EXTRA_RESULT_LAT, 0),
                    data.getDoubleExtra(ShulListActivity.EXTRA_RESULT_LON, 0));
        }
    }

    /** שומר מיקום בחריץ; אם הפעיל ריק - החריץ הזה הופך לפעיל, וזמני היום מתעדכנים. */
    private void saveSlot(int slot, String name, double lat, double lon) {
        if (name == null) name = "";
        AreaPrefs.setProfile(this, slot, AreaPrefs.getProfileLabel(this, slot), name, lat, lon);
        int active = AreaPrefs.getActiveProfile(this);
        if (active != slot && !AreaPrefs.hasProfile(this, active)) {
            AreaPrefs.setActiveProfile(this, slot);
            active = slot;
        }
        if (active == slot) AreaPrefs.refreshLocationDependents(this); // האזור קובע גם את מיקום זמני היום והווידג'ט
        Toast.makeText(this, getString(R.string.geo_saved, name), Toast.LENGTH_SHORT).show();
        refresh();
    }

    // ------------------------------------------------------------------ כתובת

    private void showAddressDialog(final int slot) {
        inputDialog(getString(R.string.geo_addr_title), getString(R.string.geo_addr_hint), lastQuery,
                getString(R.string.geo_addr_note), getString(R.string.geo_addr_search),
                new OnText() {
                    @Override public void onText(String text) {
                        String q = text.trim();
                        if (q.length() == 0) {
                            Toast.makeText(LocationsActivity.this, R.string.geo_addr_empty, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        lastQuery = q;
                        search(slot, q, false);
                    }
                });
    }

    private void search(final int slot, final String query, final boolean online) {
        Toast.makeText(this, R.string.geo_searching, Toast.LENGTH_SHORT).show();
        AddressGeocoder.Callback cb = new AddressGeocoder.Callback() {
            @Override public void onResults(List<AddressGeocoder.Result> results) {
                if (isGone()) return;
                handleResults(slot, results);
            }
            @Override public void onNotFound() {
                if (isGone()) return;
                if (online) {
                    Toast.makeText(LocationsActivity.this, R.string.geo_web_not_found, Toast.LENGTH_LONG).show();
                } else {
                    messageDialog(getString(R.string.geo_not_found_title), getString(R.string.geo_not_found_msg),
                            getString(R.string.geo_search_web), getString(R.string.geo_close), new Runnable() {
                                @Override public void run() { search(slot, query, true); }
                            });
                }
            }
            @Override public void onError(String message) {
                if (isGone()) return;
                Toast.makeText(LocationsActivity.this,
                        getString(online ? R.string.geo_web_failed : R.string.geo_search_failed, message),
                        Toast.LENGTH_LONG).show();
            }
        };
        if (online) AddressGeocoder.searchOnline(this, query, cb);
        else AddressGeocoder.searchOffline(this, query, cb);
    }

    private void handleResults(final int slot, List<AddressGeocoder.Result> found) {
        final List<AddressGeocoder.Result> results = AddressPicker.nearAreaFirst(this, found);
        if (results.size() == 1) {
            confirmResult(slot, results.get(0));
            return;
        }
        String[] labels = new String[results.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = results.get(i).label + " (" + results.get(i).accuracy + ")";
        }
        Dialogs.list(this, getString(R.string.geo_pick_result), labels, new Dialogs.OnChoose() {
            @Override public void onChoose(int index) { confirmResult(slot, results.get(index)); }
        });
    }

    private void confirmResult(final int slot, final AddressGeocoder.Result r) {
        messageDialog(getString(R.string.geo_found_title), getString(R.string.geo_found_msg, r.label, r.accuracy),
                getString(R.string.geo_save), getString(R.string.geo_cancel), new Runnable() {
                    @Override public void run() { saveSlot(slot, r.label, r.lat, r.lon); }
                });
    }

    // ------------------------------------------------------------------ GPS (LocationManager, בלי Play Services)

    private boolean hasLocationSupport() {
        try {
            if (locationManager == null) return false;
            List<String> all = locationManager.getAllProviders();
            return all.contains(LocationManager.GPS_PROVIDER) || all.contains(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) {
            return false;
        }
    }

    private void startGps(int slot) {
        gpsSlot = slot;
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION_PERM);
            return;
        }
        locate(slot);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_LOCATION_PERM) return;
        boolean ok = false;
        for (int g : grantResults) if (g == PackageManager.PERMISSION_GRANTED) ok = true;
        if (ok && gpsSlot >= 0) locate(gpsSlot);
        else Toast.makeText(this, R.string.geo_gps_perm_denied, Toast.LENGTH_LONG).show();
    }

    private void locate(final int slot) {
        stopLocating();
        Location best = null;
        List<String> enabled = new ArrayList<>();
        boolean denied = false; // לפחות ספק אחד זרק SecurityException
        String[] providers = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER};
        for (String p : providers) {
            try {
                if (!locationManager.isProviderEnabled(p)) continue;
                enabled.add(p);
                Location l = locationManager.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException e) {
                // ספק אחד נדחה (למשל GPS עם הרשאת COARSE בלבד) - ממשיכים לספק הבא (NETWORK)
                denied = true;
                continue;
            } catch (Exception ignored) { }
        }
        long now = System.currentTimeMillis();
        if (best != null && now - best.getTime() < FRESH_FIX_MS) {
            onFix(slot, best);
            return;
        }
        if (best != null && now - best.getTime() < MAX_STALE_MS) staleFallback = best;
        if (enabled.isEmpty()) {
            if (staleFallback != null) {
                Location f = staleFallback;
                staleFallback = null;
                onFix(slot, f);
            } else if (denied) {
                Toast.makeText(this, R.string.geo_gps_perm_denied, Toast.LENGTH_LONG).show(); // אף ספק לא עבד
            } else {
                Toast.makeText(this, R.string.geo_gps_off, Toast.LENGTH_LONG).show();
                try { startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); } catch (Exception ignored) { }
            }
            return;
        }
        gpsListener = new LocationListener() {
            @Override public void onLocationChanged(Location location) {
                stopLocating();
                if (isGone()) return;
                onFix(slot, location);
            }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
            @Override public void onProviderEnabled(String provider) { }
            @Override public void onProviderDisabled(String provider) { }
        };
        boolean started = false;
        boolean updatesDenied = false;
        for (String p : enabled) {
            try {
                locationManager.requestLocationUpdates(p, 0, 0, gpsListener, Looper.getMainLooper());
                started = true;
            } catch (SecurityException e) {
                updatesDenied = true;
            } catch (Exception ignored) { }
        }
        if (!started) {
            gpsListener = null;
            Toast.makeText(this, updatesDenied ? R.string.geo_gps_perm_denied : R.string.geo_gps_timeout,
                    Toast.LENGTH_LONG).show();
            return;
        }
        gpsSlot = slot;
        Toast.makeText(this, R.string.geo_gps_wait, Toast.LENGTH_LONG).show();
        handler.postDelayed(gpsTimeout, GPS_TIMEOUT_MS);
    }

    private void onGpsTimeout() {
        if (isGone()) { stopLocating(); return; }
        int slot = gpsSlot;
        Location f = staleFallback;
        stopLocating();
        if (f != null && slot >= 0) onFix(slot, f);
        else Toast.makeText(this, R.string.geo_gps_timeout, Toast.LENGTH_LONG).show();
    }

    private void stopLocating() {
        handler.removeCallbacks(gpsTimeout);
        if (gpsListener != null && locationManager != null) {
            try { locationManager.removeUpdates(gpsListener); } catch (Exception ignored) { }
        }
        gpsListener = null;
        staleFallback = null;
    }

    /** נקודה התקבלה: מתארים אותה בכתובת קרובה מהנתונים (אם יש), ושומרים. */
    private void onFix(final int slot, Location loc) {
        final double lat = loc.getLatitude();
        final double lon = loc.getLongitude();
        final String coords = getString(R.string.geo_gps_name,
                String.format(Locale.US, "%.4f", lat), String.format(Locale.US, "%.4f", lon));
        AddressGeocoder.describeNearest(this, lat, lon, new AddressGeocoder.TextCallback() {
            @Override public void onText(String text) {
                if (isGone()) return;
                saveSlot(slot, text != null ? getString(R.string.geo_gps_near, text) : coords, lat, lon);
            }
        });
    }

    // ------------------------------------------------------------------ דיאלוגים (בסגנון Dialogs; אין שם דיאלוג קלט)

    private Dialog newDialog(CharSequence title, LinearLayout box) {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Dialogs.color(this, R.attr.colorBgCard));
        bg.setCornerRadius(Dialogs.dp(this, 20));
        bg.setStroke(Dialogs.dp(this, 1), Dialogs.color(this, R.attr.m3Outline));
        box.setBackgroundDrawable(bg);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Dialogs.dp(this, 16);
        box.setPadding(p, p, p, p);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Dialogs.color(this, R.attr.m3Primary));
        t.setTextSize(17);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, 0, 0, Dialogs.dp(this, 10));
        box.addView(t);
        d.setContentView(box);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.getWindow().setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        return d;
    }

    private LinearLayout buttonRow(Dialog d, Button first, Button second) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // גובה אחיד לשני הכפתורים (MATCH_PARENT בתוך שורה עוטפת = הגבוה מביניהם)
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.setMargins(Dialogs.dp(this, 4), Dialogs.dp(this, 10), Dialogs.dp(this, 4), 0);
        // המסך RTL: הילד הראשון מימין
        row.addView(first, lp);
        row.addView(second, lp);
        return row;
    }

    /** דיאלוג הודעה עם אישור/ביטול. */
    private void messageDialog(String title, String message, String yes, String no, final Runnable onYes) {
        if (isGone()) return;
        LinearLayout box = new LinearLayout(this);
        final Dialog d = newDialog(title, box);
        TextView msg = new TextView(this);
        msg.setText(message);
        msg.setTextColor(Dialogs.color(this, R.attr.colorTextMain));
        msg.setTextSize(15);
        box.addView(msg);
        Button bYes = Dialogs.button(this, yes, true);
        Button bNo = Dialogs.button(this, no, false);
        bYes.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); onYes.run(); }
        });
        bNo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        box.addView(buttonRow(d, bNo, bYes));
        d.show();
        bYes.requestFocus();
    }

    /** דיאלוג עם שדה טקסט. */
    private void inputDialog(String title, String hint, String initial, String note, String okText,
                             final OnText cb) {
        if (isGone()) return;
        LinearLayout box = new LinearLayout(this);
        final Dialog d = newDialog(title, box);
        if (note != null) {
            TextView n = new TextView(this);
            n.setText(note);
            n.setTextColor(Dialogs.color(this, R.attr.colorTextSecondary));
            n.setTextSize(13);
            n.setPadding(0, 0, 0, Dialogs.dp(this, 8));
            box.addView(n);
        }
        final EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(initial);
        et.setSelectAllOnFocus(true);
        et.setSingleLine(true);
        et.setTextSize(17); // כמו הכותרת
        et.setImeOptions(EditorInfo.IME_ACTION_DONE);
        et.setTextColor(Dialogs.color(this, R.attr.colorTextMain));
        et.setHintTextColor(Dialogs.color(this, R.attr.colorTextSecondary));
        et.setEllipsize(android.text.TextUtils.TruncateAt.END); // ההינט הארוך לא חורג מהחלון
        et.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable submit = new Runnable() {
            @Override public void run() {
                String text = et.getText().toString();
                d.dismiss();
                cb.onText(text);
            }
        };
        et.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) {
                submit.run();
                return true;
            }
        });
        Button bOk = Dialogs.button(this, okText, true);
        Button bNo = Dialogs.button(this, getString(R.string.geo_cancel), false);
        bOk.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { submit.run(); }
        });
        bNo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        box.addView(buttonRow(d, bNo, bOk));
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();
    }
}
