package com.meir.minyanimkrovim;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * הגדרת אזור המגורים (עיר/שכונה + רדיוס), ניהול רשימת בתי הכנסת להצגה/התעלמות,
 * והורדת הנתונים העדכניים מ-GitHub. מקור הנתונים (ארצי / קובץ / שניהם) נבחר בהגדרות.
 */
public class AreaActivity extends BaseActivity {

    private static final int REQUEST_PICK_CENTER = 2001;
    private static final int REQUEST_MANAGE = 2002;
    private static final int REQUEST_OPEN_DATA = 2003;
    private static final int REQUEST_BROWSE_DATA = 2004;
    private static final int REQUEST_STORAGE_PERM = 2005;

    private TextView tvCurrent, tvCount, tvDataInfo;
    private TextView tvBridge;
    private Button btnRadius, btnDownload, btnBridge;
    private BridgeUpdater bridge; // null כשלא מעדכנים דרך גשר בלוטוס

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_area);
        setTitle(R.string.area_title);

        tvCurrent = (TextView) findViewById(R.id.tvAreaCurrent);
        tvCount = (TextView) findViewById(R.id.tvAreaCount);
        tvDataInfo = (TextView) findViewById(R.id.tvDataInfo);
        btnRadius = (Button) findViewById(R.id.btnRadius);
        btnDownload = (Button) findViewById(R.id.btnDownload);

        findViewById(R.id.btnPickCity).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showCityDialog(); }
        });
        findViewById(R.id.btnPickByShul).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openShulList(REQUEST_PICK_CENTER); }
        });
        findViewById(R.id.btnPickAddress).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // אותה חוויה כמו בבחירת מוצא בניווט; הבחירה קובעת את מרכז האזור (הרדיוס נשאר)
                AddressPicker.show(AreaActivity.this, new AddressPicker.OnPick() {
                    @Override public void onPick(AddressGeocoder.Result r) {
                        setArea(r.label, r.lat, r.lon);
                        Toast.makeText(AreaActivity.this, getString(R.string.geo_saved, r.label), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
        btnRadius.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showRadiusDialog(); }
        });
        findViewById(R.id.btnManageShuls).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!AreaPrefs.hasArea(AreaActivity.this)) {
                    Toast.makeText(AreaActivity.this, R.string.area_choose_first, Toast.LENGTH_SHORT).show();
                    return;
                }
                openShulList(REQUEST_MANAGE);
            }
        });
        findViewById(R.id.btnLocations).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(AreaActivity.this, LocationsActivity.class)); }
        });
        findViewById(R.id.btnLoadData).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openDataFilePicker(); }
        });
        btnDownload.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startDownload(); }
        });
        tvBridge = (TextView) findViewById(R.id.tvBridge);
        btnBridge = (Button) findViewById(R.id.btnBridge);
        btnBridge.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startBridge(); }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void openShulList(int request) {
        Intent i = new Intent(this, ShulListActivity.class);
        i.putExtra(ShulListActivity.EXTRA_MODE,
                request == REQUEST_PICK_CENTER ? ShulListActivity.MODE_PICK_CENTER : ShulListActivity.MODE_MANAGE);
        startActivityForResult(i, request);
    }

    private void showCityDialog() {
        // העתק ממוין א-ב (לא משנים את המערך המקורי)
        final DefaultCities.City[] cities = DefaultCities.ALL.clone();
        final java.text.Collator coll = java.text.Collator.getInstance(new Locale("he", "IL"));
        java.util.Arrays.sort(cities, new java.util.Comparator<DefaultCities.City>() {
            @Override public int compare(DefaultCities.City a, DefaultCities.City b) {
                return coll.compare(ShulListActivity.sortKey(a.name), ShulListActivity.sortKey(b.name));
            }
        });
        String[] labels = new String[cities.length];
        for (int i = 0; i < cities.length; i++) labels[i] = cities[i].name;
        Dialogs.list(this, getString(R.string.area_pick_city), labels, new Dialogs.OnChoose() {
                    @Override public void onChoose(int which) {
                        setArea(cities[which].name, cities[which].lat, cities[which].lon);
                    }
                });
    }

    private void showRadiusDialog() {
        final float[] opts = AreaPrefs.RADIUS_OPTIONS_KM;
        String[] labels = new String[opts.length];
        for (int i = 0; i < opts.length; i++) labels[i] = getString(R.string.area_radius_option, formatKm(opts[i]));
        Dialogs.list(this, getString(R.string.area_radius_title), labels, new Dialogs.OnChoose() {
                    @Override public void onChoose(int which) {
                        AreaPrefs.setRadiusKm(AreaActivity.this, opts[which]);
                        refresh();
                    }
                });
    }

    private void setArea(String name, double lat, double lon) {
        AreaPrefs.setArea(this, name, lat, lon);
        // יש פרופיל פעיל מוגדר: שומרים גם אליו (עם התווית הקיימת), כדי שהחלפת כרטיסייה/עריכת שם
        // לא תחזיר את האזור הישן
        int active = AreaPrefs.getActiveProfile(this);
        if (AreaPrefs.hasProfile(this, active)) {
            AreaPrefs.setProfile(this, active, AreaPrefs.getProfileLabel(this, active),
                    name == null ? "" : name, lat, lon);
        }
        AreaPrefs.refreshLocationDependents(this); // האזור קובע גם את מיקום זמני היום והווידג'ט
        refresh();
    }

    private void startDownload() {
        btnDownload.setEnabled(false);
        btnDownload.setText(R.string.area_downloading);
        DataDownloader.download(this, new DataDownloader.Callback() {
            @Override public void onSuccess(boolean updated, String generated) {
                btnDownload.setEnabled(true);
                Toast.makeText(AreaActivity.this,
                        updated ? getString(R.string.area_download_updated, generated)
                                : getString(R.string.area_download_uptodate),
                        Toast.LENGTH_LONG).show();
                refresh();
            }
            @Override public void onError(String message) {
                btnDownload.setEnabled(true);
                Toast.makeText(AreaActivity.this, getString(R.string.area_download_failed, message), Toast.LENGTH_LONG).show();
                refresh();
            }
        });
    }

    /** עדכון דרך המחשב, בלי אינטרנט בטלפון. התוצאה נשארת כתובה מתחת לכפתור. */
    private void startBridge() {
        if (bridge != null || !btnDownload.isEnabled()) return; // לא מכבים את הכפתור: במקשים הפוקוס היה קופץ
        btnDownload.setEnabled(false);
        bridge = new BridgeUpdater(this, new BridgeUpdater.Callback() {
            @Override public void onStatus(String text) { tvBridge.setText(text); }
            @Override public void onSuccess(boolean updated, String generated) {
                bridgeDone(updated ? getString(R.string.area_download_updated, generated) : getString(R.string.area_download_uptodate));
            }
            @Override public void onError(String message) { bridgeDone(message); }
        });
        bridge.start();
    }

    private void bridgeDone(String text) {
        bridge = null;
        btnDownload.setEnabled(true);
        tvBridge.setText(text);
        refresh();
    }

    @Override
    protected void onDestroy() {
        if (bridge != null) { bridge.cancel(); bridge = null; }
        super.onDestroy();
    }

    // ---- טעינת קובץ נתונים ארצי שהועתק מהמחשב (אותה גישה כמו בהגדרות: בורר מערכת / דפדפן פנימי) ----

    private void openDataFilePicker() {
        if (Build.VERSION.SDK_INT < 29) {
            openInternalBrowser();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(Intent.createChooser(intent, getString(R.string.geo_data_load_file)),
                    REQUEST_OPEN_DATA);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.geo_import_invalid, String.valueOf(e.getMessage())),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void openInternalBrowser() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQUEST_STORAGE_PERM);
            return;
        }
        startActivityForResult(new Intent(this, FileBrowserActivity.class), REQUEST_BROWSE_DATA);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_STORAGE_PERM) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startActivityForResult(new Intent(this, FileBrowserActivity.class), REQUEST_BROWSE_DATA);
            } else {
                Toast.makeText(this, R.string.file_browser_permission_denied, Toast.LENGTH_LONG).show();
            }
        }
    }

    /** קורא ובודק בחוט רקע; מציג: נשמר / כבר חדש / קובץ לא תקין. */
    private void importDataFile(final Uri uri) {
        final android.content.Context app = getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                boolean saved = false;
                String err = null;
                try {
                    saved = MinyanDataStore.importNationalFromUri(app, uri);
                } catch (Exception e) {
                    err = DataDownloader.friendlyMessage(app, e);
                }
                final boolean fs = saved;
                final String fe = err;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        if (fe != null) {
                            Toast.makeText(AreaActivity.this, getString(R.string.geo_import_invalid, fe), Toast.LENGTH_LONG).show();
                        } else if (fs) {
                            Toast.makeText(AreaActivity.this,
                                    getString(R.string.geo_import_saved, MinyanDataStore.nationalGenerated(AreaActivity.this)),
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(AreaActivity.this, R.string.geo_import_uptodate, Toast.LENGTH_LONG).show();
                        }
                        refresh();
                    }
                });
            }
        }, "data-import").start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == BridgeUpdater.REQUEST_APPROVE) {
            if (bridge != null) bridge.onApprovalResult(resultCode == RESULT_OK);
            return;
        }
        if (requestCode == REQUEST_OPEN_DATA && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importDataFile(data.getData());
        } else if (requestCode == REQUEST_BROWSE_DATA && resultCode == RESULT_OK && data != null) {
            String path = data.getStringExtra(FileBrowserActivity.EXTRA_SELECTED_PATH);
            if (path != null) importDataFile(Uri.fromFile(new java.io.File(path)));
        }
        if (requestCode == REQUEST_PICK_CENTER && resultCode == RESULT_OK && data != null) {
            setArea(data.getStringExtra(ShulListActivity.EXTRA_RESULT_NAME),
                    data.getDoubleExtra(ShulListActivity.EXTRA_RESULT_LAT, 0),
                    data.getDoubleExtra(ShulListActivity.EXTRA_RESULT_LON, 0));
        }
    }

    private static String formatKm(float km) {
        return (km == Math.floor(km)) ? String.valueOf((int) km) : String.format(Locale.US, "%.1f", km);
    }

    private void refresh() {
        boolean national = AreaPrefs.usesNational(this);
        if (AreaPrefs.hasArea(this)) {
            tvCurrent.setText(getString(R.string.area_current, AreaPrefs.getAreaName(this)));
            if (national) {
                int count = 0;
                try { count = MinyanDataStore.listInArea(this).size(); } catch (Exception ignored) { }
                tvCount.setText(getString(R.string.area_count, count));
            } else {
                tvCount.setText(R.string.area_file_mode_note);
            }
        } else {
            tvCurrent.setText(R.string.area_none);
            tvCount.setText(national ? "" : getString(R.string.area_file_mode_note));
        }
        btnRadius.setText(getString(R.string.area_radius, formatKm(AreaPrefs.getRadiusKm(this))));

        String embedded = MinyanDataStore.embeddedGenerated(this);
        String used = MinyanDataStore.nationalGenerated(this);
        tvDataInfo.setText(getString(R.string.area_data_info, used.length() == 0 ? "?" : used,
                used.equals(embedded) ? getString(R.string.area_data_src_embedded) : getString(R.string.area_data_src_downloaded)));
        int hasBridge = BridgeUpdater.isInstalled(this) ? View.VISIBLE : View.GONE;
        btnBridge.setVisibility(hasBridge);
        tvBridge.setVisibility(hasBridge);
        if (btnDownload.isEnabled()) btnDownload.setText(R.string.area_download);
    }
}
