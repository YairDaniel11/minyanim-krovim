package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/**
 * מסך אופליין "כיוון ומרחק": מרחק בקו אווירי, זמן הליכה משוער, כיוון בעברית וחץ שמסתובב לפי חיישן
 * (אם קיים). מוצא GPS = עדכון חי. אין מפה. הוראות הליכה: כשהמוצא והיעד בתוך אזור שיש לו גרף הליכה מוטמע
 * (בני ברק; assets/walkgraph) - מחושבות במכשיר, אופליין ({@link WalkRouter}); אחרת, אופציונלית ברשת, משרת הולכי הרגל
 * הציבורי של FOSSGIS (OSRM).
 */
public class DirectionActivity extends BaseActivity implements SensorEventListener {

    public static final String EXTRA_DEST_LAT = "destLat";
    public static final String EXTRA_DEST_LON = "destLon";
    public static final String EXTRA_DEST_NAME = "destName";
    public static final String EXTRA_ORIGIN_GPS = "originGps";
    public static final String EXTRA_ORIGIN_LAT = "originLat";
    public static final String EXTRA_ORIGIN_LON = "originLon";
    public static final String EXTRA_ORIGIN_LABEL = "originLabel";

    private static final int REQ_LOC = 7742;
    private static final double WALK_KMH = 5.0;
    private static final double DETOUR = 1.3;

    private double destLat, destLon, originLat = Double.NaN, originLon = Double.NaN;
    private String destName, originLabel;
    private boolean liveGps;
    private boolean permAsked;
    private LocationHelper locHelper;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextView tvDest, tvOrigin, tvTurn, tvExplain, tvDistance, tvWalk, tvDirection, tvStatus, tvSteps;
    private DirectionPlanView plan;
    private Button btnSteps;

    private SensorManager sm;
    private Sensor rotSensor, accSensor, magSensor;
    private final float[] acc = new float[3], mag = new float[3];
    private boolean haveAcc, haveMag;
    private float azimuth = Float.NaN; // מעלות, 0=צפון
    private double bearing = Double.NaN;
    private float shownRotation = Float.NaN;
    private boolean stepsLoading;
    /** גרף ההליכה האופליין של האזור (נטען ברקע; null = אין/עוד לא נטען). */
    private volatile WalkGraph walkGraph;
    private static final double SNAP_MAX_M = 300;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_direction);
        setTitle(R.string.nav_dir_title);

        Intent in = getIntent();
        destLat = in.getDoubleExtra(EXTRA_DEST_LAT, 0);
        destLon = in.getDoubleExtra(EXTRA_DEST_LON, 0);
        destName = in.getStringExtra(EXTRA_DEST_NAME);
        liveGps = in.getBooleanExtra(EXTRA_ORIGIN_GPS, false);
        if (!liveGps && in.hasExtra(EXTRA_ORIGIN_LAT)) {
            originLat = in.getDoubleExtra(EXTRA_ORIGIN_LAT, 0);
            originLon = in.getDoubleExtra(EXTRA_ORIGIN_LON, 0);
            originLabel = in.getStringExtra(EXTRA_ORIGIN_LABEL);
        }
        if (originLabel == null) originLabel = getString(R.string.nav_origin_gps);

        tvDest = (TextView) findViewById(R.id.tvDirDest);
        tvOrigin = (TextView) findViewById(R.id.tvDirOrigin);
        plan = (DirectionPlanView) findViewById(R.id.dirPlan);
        tvTurn = (TextView) findViewById(R.id.tvDirTurn);
        tvExplain = (TextView) findViewById(R.id.tvDirExplain);
        setupPlanColors();
        findViewById(R.id.btnDirOrigin).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                NavigationHelper.showOriginChooser(DirectionActivity.this, new Runnable() {
                    @Override public void run() { applyStoredOrigin(); }
                });
            }
        });
        findViewById(R.id.btnDirApp).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                NavigationHelper.showAppChooser(DirectionActivity.this, null);
            }
        });
        tvDistance = (TextView) findViewById(R.id.tvDirDistance);
        tvWalk = (TextView) findViewById(R.id.tvDirWalk);
        tvDirection = (TextView) findViewById(R.id.tvDirDirection);
        tvStatus = (TextView) findViewById(R.id.tvDirStatus);
        tvSteps = (TextView) findViewById(R.id.tvDirSteps);
        btnSteps = (Button) findViewById(R.id.btnDirSteps);
        Button back = (Button) findViewById(R.id.btnDirBack);

        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        btnSteps.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadSteps(); }
        });
        // לא מבקשים פוקוס על "חזרה" (בתחתית) - זה גלל את המסך לתחתית. המסך נפתח מהראש;
        // במקשי חיצים הפוקוס יעבור לפקד הראשון בלחיצה הראשונה.
        final android.widget.ScrollView scroll = (android.widget.ScrollView) findViewById(R.id.dirScroll);
        scroll.post(new Runnable() {
            @Override public void run() { scroll.scrollTo(0, 0); }
        });

        tvDest.setText(getString(R.string.nav_dir_dest, destName == null ? "" : destName));

        sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sm != null) {
            rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (rotSensor == null) {
                accSensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                magSensor = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
                if (accSensor == null || magSensor == null) { accSensor = null; magSensor = null; }
            }
        }
        refresh();
        loadWalkGraphAsync();
    }

    /** טוען ברקע את גרף ההליכה שמכסה את היעד (אם יש), ואז מרענן את תווית הכפתור. */
    private void loadWalkGraphAsync() {
        new Thread(new Runnable() {
            @Override public void run() {
                WalkGraph g = null;
                try {
                    // אם המוצא כבר ידוע - גרף שמכסה את שתי הנקודות; אחרת לפי היעד בלבד (ההתאמה נבדקת ב-offlineAvailable())
                    if (!Double.isNaN(originLat)) {
                        g = WalkGraphStore.forPoints(DirectionActivity.this, originLat, originLon, destLat, destLon);
                    }
                    if (g == null) g = WalkGraphStore.forPoint(DirectionActivity.this, destLat, destLon);
                } catch (Throwable ignored) { }
                walkGraph = g;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (!isFinishing()) refresh();
                    }
                });
            }
        }, "walkgraph").start();
    }

    /** האם אפשר לחשב הוראות אופליין: יש גרף, והמוצא והיעד בתוך האזור שלו. */
    private boolean offlineAvailable() {
        WalkGraph g = walkGraph;
        return g != null && !Double.isNaN(originLat) && g.contains(originLat, originLon)
                && g.contains(destLat, destLon);
    }

    private boolean hasSensor() { return rotSensor != null || accSensor != null; }

    /** צבעי השרטוט לפי ערכת הנושא: נייר לבן בערכה בהירה, צבע הכרטיס בערכה כהה. */
    private void setupPlanColors() {
        int bg = resolveAttrColor(R.attr.colorBgMain);
        boolean dark = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) < 128;
        int paper = dark ? resolveAttrColor(R.attr.colorBgCard) : Color.WHITE;
        plan.setColors(paper, resolveAttrColor(R.attr.colorTextMain), resolveAttrColor(R.attr.m3Primary),
                resolveAttrColor(R.attr.m3OnPrimary), resolveAttrColor(R.attr.colorNext),
                resolveAttrColor(R.attr.colorTextSecondary), resolveAttrColor(R.attr.m3Outline),
                dark ? 0xFF3A4240 : 0xFFE6EEEB);
        plan.setLabels(getString(R.string.ui_dir_you), getString(R.string.nav_dir_n), getString(R.string.nav_dir_e),
                getString(R.string.nav_dir_s), getString(R.string.nav_dir_w));
    }

    /** אחרי "שנה מוצא": קורא את המוצא השמור ומחשב מחדש (GPS = עדכון חי; אחרת נקודה קבועה). */
    private void applyStoredOrigin() {
        NavigationHelper.Origin o = NavigationHelper.getOrigin(this);
        if (locHelper != null) locHelper.stop();
        tvStatus.setText("");
        if (o.type == NavigationHelper.TYPE_GPS) {
            liveGps = true;
            originLat = Double.NaN;
            originLon = Double.NaN;
            originLabel = getString(R.string.nav_origin_gps);
            refresh();
            startLive();
        } else {
            liveGps = false;
            originLat = o.lat;
            originLon = o.lon;
            originLabel = NavigationHelper.getOriginLabel(this);
            refresh();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sm != null) {
            if (rotSensor != null) sm.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_UI);
            else if (accSensor != null) {
                sm.registerListener(this, accSensor, SensorManager.SENSOR_DELAY_UI);
                sm.registerListener(this, magSensor, SensorManager.SENSOR_DELAY_UI);
            }
        }
        if (liveGps) startLive();
    }

    @Override
    protected void onPause() {
        if (sm != null) sm.unregisterListener(this);
        if (locHelper != null) locHelper.stop(); // הסרת עדכוני מיקום
        super.onPause();
    }

    // ------------------------------------------------------------------ GPS חי

    private void startLive() {
        if (!LocationHelper.hasPermission(this)) {
            if (!permAsked && Build.VERSION.SDK_INT >= 23) {
                permAsked = true;
                requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            } else {
                tvStatus.setText(R.string.nav_dir_need_gps);
            }
            return;
        }
        if (locHelper == null) locHelper = new LocationHelper(this);
        locHelper.startUpdates(new LocationHelper.Callback() {
            @Override public void onFix(Location l) {
                originLat = l.getLatitude();
                originLon = l.getLongitude();
                refresh();
            }
            @Override public void onError(int msgRes) {
                tvStatus.setText(R.string.nav_dir_need_gps);
            }
        }, 4000);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_LOC) return;
        boolean ok = false;
        for (int g : grantResults) if (g == PackageManager.PERMISSION_GRANTED) ok = true;
        if (ok) startLive();
        else tvStatus.setText(R.string.nav_dir_need_gps);
    }

    // ------------------------------------------------------------------ תצוגה

    private void refresh() {
        tvOrigin.setText(getString(R.string.nav_dir_from, originLabel));
        if (Double.isNaN(originLat)) {
            tvDistance.setText("");
            tvWalk.setText("");
            tvDirection.setVisibility(View.GONE);
            tvExplain.setVisibility(View.GONE);
            tvTurn.setVisibility(View.GONE);
            bearing = Double.NaN;
            plan.setTarget(Double.NaN, "");
            if (liveGps && tvStatus.getText().length() == 0) tvStatus.setText(R.string.nav_dir_no_origin);
            return;
        }
        double km = MinyanDataStore.distanceKm(originLat, originLon, destLat, destLon);
        bearing = bearing(originLat, originLon, destLat, destLon);
        String dist = formatDistance(km);
        tvDistance.setText(dist);
        int minutes = (int) Math.ceil(km * DETOUR / WALK_KMH * 60.0);
        if (minutes < 1) minutes = 1;
        if (minutes <= 90) tvWalk.setText(getString(R.string.ui_dir_walk_big, minutes));
        else if (minutes < 48 * 60) tvWalk.setText(getString(R.string.ui_dir_walk_hours,
                String.format(Locale.US, "%.1f", minutes / 60.0)));
        else tvWalk.setText(getString(R.string.ui_dir_walk_days, (int) Math.round(minutes / 1440.0)));
        plan.setTarget(bearing, dist);
        tvStatus.setText("");
        btnSteps.setText(offlineAvailable() ? R.string.walk_btn_offline : R.string.nav_dir_steps_btn);
        if (hasSensor()) {
            // עם חיישן: חרוט + הוראת פנייה (הוראת הפנייה מתעדכנת ב-updateHeading)
            tvDirection.setVisibility(View.GONE);
            tvExplain.setVisibility(View.GONE);
        } else {
            // בלי חיישן: כיוון קבוע לפי צפון + הסבר
            int i = GeoMath.compassIndex(bearing);
            tvDirection.setText(compassName(bearing));
            tvDirection.setVisibility(View.VISIBLE);
            tvExplain.setText(getString(R.string.ui_dir_explain, getString(TOWARD_IDS[i])));
            tvExplain.setVisibility(View.VISIBLE);
            tvTurn.setVisibility(View.GONE);
        }
        updateHeading();
    }

    private static final int[] TOWARD_IDS = {R.string.ui_dir_toward_n, R.string.ui_dir_toward_ne,
            R.string.ui_dir_toward_e, R.string.ui_dir_toward_se, R.string.ui_dir_toward_s,
            R.string.ui_dir_toward_sw, R.string.ui_dir_toward_w, R.string.ui_dir_toward_nw};

    private String formatDistance(double km) {
        double m = km * 1000;
        if (m < 1000) {
            int r = (int) Math.round(m);
            if (r >= 100) r = Math.round(r / 10f) * 10;
            return getString(R.string.nav_dir_m, r);
        }
        // מרחקים גדולים: בלי ספרה עשרונית ועם פסיק אלפים (9,445 ק"מ)
        return getString(R.string.nav_dir_km, km >= 100
                ? String.format(Locale.US, "%,.0f", km) : String.format(Locale.US, "%.1f", km));
    }

    /** כיוון התחלתי (0..360, 0=צפון) מנקודה לנקודה. */
    static double bearing(double lat1, double lon1, double lat2, double lon2) {
        return GeoMath.bearing(lat1, lon1, lat2, lon2);
    }

    private String compassName(double deg) {
        int[] ids = {R.string.nav_dir_n, R.string.nav_dir_ne, R.string.nav_dir_e, R.string.nav_dir_se,
                R.string.nav_dir_s, R.string.nav_dir_sw, R.string.nav_dir_w, R.string.nav_dir_nw};
        return getString(ids[GeoMath.compassIndex(deg)]);
    }

    /**
     * עם חיישן בלבד: מעדכן את החרוט "לאן הטלפון מכוון" (השרטוט עצמו נשאר צפון-למעלה) ואת הוראת הפנייה.
     * shownRotation = הכיוון המוצג (מוחלק לאורך הקשת הקצרה).
     */
    private void updateHeading() {
        if (!hasSensor() || Float.isNaN(azimuth)) return;
        float h = azimuth;
        if (!Float.isNaN(shownRotation)) {
            float diff = ((h - shownRotation + 540) % 360) - 180;
            if (Math.abs(diff) >= 2) h = (shownRotation + diff * 0.5f + 360) % 360;
            else h = shownRotation;
        }
        shownRotation = h;
        plan.setHeading(h);
        if (Double.isNaN(bearing)) return;
        // הזווית היחסית: כיוון היעד פחות כיוון הטלפון, בטווח -180..180 (חיובי = ימינה)
        float rel = (float) (((bearing - h + 540) % 360) - 180);
        float a = Math.abs(rel);
        String t;
        if (a < 15) t = getString(R.string.ui_dir_ahead);
        else if (a > 165) t = getString(R.string.ui_dir_turn_back);
        else t = getString(rel > 0 ? R.string.ui_dir_right : R.string.ui_dir_left, Math.round(a));
        if (!t.contentEquals(tvTurn.getText())) tvTurn.setText(t);
        tvTurn.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ חיישנים

    @Override
    public void onSensorChanged(SensorEvent e) {
        float[] r = new float[9];
        float[] o = new float[3];
        if (e.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(r, e.values);
        } else {
            if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
                lowPass(e.values, acc, haveAcc);
                haveAcc = true;
            } else {
                lowPass(e.values, mag, haveMag);
                haveMag = true;
            }
            if (!haveAcc || !haveMag) return;
            if (!SensorManager.getRotationMatrix(r, null, acc, mag)) return;
        }
        SensorManager.getOrientation(r, o);
        float az = (float) Math.toDegrees(o[0]);
        if (!Double.isNaN(originLat)) { // תיקון סטייה מגנטית
            try {
                GeomagneticField g = new GeomagneticField((float) originLat, (float) originLon, 0,
                        System.currentTimeMillis());
                az += g.getDeclination();
            } catch (Exception ignored) { }
        }
        azimuth = (az + 360) % 360;
        updateHeading();
    }

    private static void lowPass(float[] in, float[] out, boolean init) {
        for (int i = 0; i < 3; i++) out[i] = init ? out[i] + 0.15f * (in[i] - out[i]) : in[i];
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    // ------------------------------------------------------------------ הוראות הליכה (אופציונלי, רשת)

    private void loadSteps() {
        if (stepsLoading) return;
        if (Double.isNaN(originLat)) {
            tvSteps.setVisibility(View.VISIBLE);
            tvSteps.setText(R.string.nav_dir_steps_need_origin);
            return;
        }
        // יעד רחוק (מעל 5 ק"מ או מעל שעת הליכה): שואלים לפני שמחשבים
        double km = MinyanDataStore.distanceKm(originLat, originLon, destLat, destLon);
        int mins = (int) Math.ceil(km * DETOUR / WALK_KMH * 60.0);
        if (km > 5.0 || mins > 60) {
            int msg = (km > 5.0 && mins > 60) ? R.string.nav_dir_far_both
                    : (km > 5.0 ? R.string.nav_dir_far_km : R.string.nav_dir_far_time);
            Dialogs.confirm(this, getString(msg),
                    getString(R.string.btn_ok), getString(R.string.geo_cancel),
                    new Runnable() { @Override public void run() { startLoadSteps(); } });
            return;
        }
        startLoadSteps();
    }

    private void startLoadSteps() {
        if (stepsLoading) return;
        stepsLoading = true;
        tvSteps.setVisibility(View.VISIBLE);
        tvSteps.setText(R.string.nav_dir_steps_loading);
        // אופליין קודם: אם המוצא והיעד בתוך גרף ההליכה המוטמע - מחשבים במכשיר (בלי רשת)
        if (offlineAvailable()) {
            loadOfflineSteps(walkGraph, originLat, originLon);
            return;
        }
        // הגרף עוד לא נטען (או שהטעינה ברקע נכשלה): טוענים כאן במפורש לפני שנופלים לרשת
        final double oLat = originLat, oLon = originLon;
        new Thread(new Runnable() {
            @Override public void run() {
                WalkGraph g = null;
                String why = null;
                try {
                    g = WalkGraphStore.forPoints(DirectionActivity.this, oLat, oLon, destLat, destLon);
                } catch (Throwable t) {
                    why = getString(R.string.walk_load_failed, t.getClass().getSimpleName());
                }
                if (g == null && why == null) why = getString(R.string.walk_outside_area);
                final WalkGraph fg = g;
                final String fwhy = why;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        if (fg != null) { walkGraph = fg; loadOfflineSteps(fg, oLat, oLon); }
                        else fetchOnlineSteps(fwhy);
                    }
                });
            }
        }, "walkgraph-click").start();
    }

    // ------------------------------------------------------------------ הוראות הליכה אופליין

    /** מפתח תבנית -> מחרוזת ב-strings.xml (מפורש, כדי ש-shrinkResources לא יסיר את המחרוזות). */
    private final WalkInstructions.Templates walkTemplates = new WalkInstructions.Templates() {
        @Override public String get(String key) {
            int id;
            if (key.equals(WalkInstructions.K_DEPART)) id = R.string.walk_depart;
            else if (key.equals(WalkInstructions.K_STRAIGHT)) id = R.string.walk_straight;
            else if (key.equals("walk_turn_line")) id = R.string.walk_turn_line;
            else if (key.equals("walk_turn_slight_right")) id = R.string.walk_turn_slight_right;
            else if (key.equals("walk_turn_right")) id = R.string.walk_turn_right;
            else if (key.equals("walk_turn_sharp_right")) id = R.string.walk_turn_sharp_right;
            else if (key.equals("walk_turn_slight_left")) id = R.string.walk_turn_slight_left;
            else if (key.equals("walk_turn_left")) id = R.string.walk_turn_left;
            else if (key.equals("walk_turn_sharp_left")) id = R.string.walk_turn_sharp_left;
            else if (key.equals("walk_turn_uturn")) id = R.string.walk_turn_uturn;
            else if (key.equals(WalkInstructions.K_CROSS)) id = R.string.walk_cross;
            else if (key.equals(WalkInstructions.K_CROSS_NAMED)) id = R.string.walk_cross_named;
            else if (key.equals(WalkInstructions.K_STEPS)) id = R.string.walk_steps;
            else if (key.equals(WalkInstructions.K_AND)) id = R.string.walk_and;
            else if (key.equals(WalkInstructions.K_ARRIVE)) id = R.string.walk_arrive;
            else if (key.equals(WalkInstructions.K_ON_STREET)) id = R.string.walk_on_street;
            else if (key.equals(WalkInstructions.K_ON_PATH)) id = R.string.walk_on_path;
            else id = R.string.walk_on_sidewalk;
            return getString(id);
        }
    };

    /**
     * מחשב מסלול והוראות על הגרף המוטמע (חוט רקע). אם אחת הנקודות רחוקה מדי מהרשת או שאין מסלול - מציג הודעה
     * בעברית וממשיך להוראות מהרשת (ואם גם הן נכשלות - נשאר הכיוון האווירי שמוצג תמיד).
     */
    private void loadOfflineSteps(final WalkGraph g, final double oLat, final double oLon) {
        new Thread(new Runnable() {
            @Override public void run() {
                String text = null, note = null;
                try {
                    WalkGraph.Snap so = g.snap(oLat, oLon, SNAP_MAX_M);
                    WalkGraph.Snap sd = g.snap(destLat, destLon, SNAP_MAX_M);
                    if (so == null || sd == null) {
                        note = getString(R.string.walk_far_from_path);
                    } else {
                        WalkRouter.Route r = WalkRouter.route(g, so, sd);
                        if (r == null) {
                            note = getString(R.string.walk_no_route);
                        } else {
                            double total = r.totalM + so.distM + sd.distM;
                            int minutes = Math.max(1, (int) Math.ceil(total / (WALK_KMH * 1000.0 / 60.0)));
                            java.util.List<String> lines = WalkInstructions.formatAll(WalkInstructions.build(r),
                                    walkTemplates);
                            StringBuilder sb = new StringBuilder();
                            sb.append(getString(R.string.walk_offline_header, formatDistance(total / 1000.0), minutes))
                                    .append("\n\n");
                            for (int i = 0; i < lines.size(); i++) {
                                sb.append(i + 1).append(". ").append(lines.get(i)).append('\n');
                            }
                            text = sb.toString().trim();
                        }
                    }
                } catch (Throwable ex) { // גם חוסר זיכרון/שגיאה - לא להישאר תקועים ב"טוען הוראות"
                    note = getString(R.string.walk_no_route);
                }
                final String ft = text, fn = note;
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) { stepsLoading = false; return; }
                        if (ft != null) {
                            stepsLoading = false;
                            tvSteps.setText(ft);
                        } else {
                            fetchOnlineSteps(fn);
                        }
                    }
                });
            }
        }, "walkroute").start();
    }

    // ------------------------------------------------------------------ הוראות הליכה מהרשת (OSRM)

    /** offlineNote (אם לא null) = הודעת כשל אופליין שתוצג לפני תוצאת הרשת / שגיאתה. */
    private void fetchOnlineSteps(final String offlineNote) {
        if (!NetPrefs.isOnline(this)) {
            stepsLoading = false;
            tvSteps.setText((offlineNote == null ? "" : offlineNote + "\n\n") + getString(R.string.net_off_steps));
            return;
        }
        // שרת הולכי הרגל של FOSSGIS (השרת הדמו router.project-osrm.org מנתב רכב בלבד).
        // אין פרמטר language - OSRM לא תומך בו ומחזיר HTTP 400; ההוראות מתורגמות לעברית בצד האפליקציה.
        final String url = "https://routing.openstreetmap.de/routed-foot/route/v1/foot/"
                + String.format(Locale.US, "%.6f,%.6f;%.6f,%.6f", originLon, originLat, destLon, destLat)
                + "?overview=false&steps=true";
        new Thread(new Runnable() {
            @Override public void run() {
                String text = null, err = null;
                try {
                    text = fetchSteps(url);
                } catch (Exception ex) {
                    err = NavigationHelper.friendlyError(ex);
                }
                final String ft = text, fe = err;
                handler.post(new Runnable() {
                    @Override public void run() {
                        stepsLoading = false;
                        if (isFinishing()) return;
                        String pre = offlineNote == null ? "" : offlineNote + "\n\n";
                        if (fe != null) tvSteps.setText(pre + getString(R.string.nav_dir_steps_failed, fe));
                        else tvSteps.setText(pre + ft);
                    }
                });
            }
        }, "osrm").start();
    }

    /** קורא את גוף התגובה (עד תקרה) כמחרוזת UTF-8. */
    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > 512 * 1024) break;
        }
        return out.toString("UTF-8");
    }

    private String fetchSteps(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        // אנדרואיד 4.x: TLS 1.2 קיים אבל כבוי כברירת מחדל
        if (Build.VERSION.SDK_INT < 21 && c instanceof HttpsURLConnection) {
            try {
                ((HttpsURLConnection) c).setSSLSocketFactory(new Tls12SocketFactory());
            } catch (Exception ignored) { }
        }
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", "MinyanimKrovim-Android");
        c.setRequestProperty("Accept", "application/json");
        String body;
        try {
            int code = c.getResponseCode();
            if (code != 200) {
                // הודעת שגיאה מועילה: הקוד + תחילת גוף השגיאה (OSRM מחזיר JSON עם message)
                String eb = "";
                try { eb = readAll(c.getErrorStream()).trim(); } catch (Exception ignored) { }
                try {
                    JSONObject ej = new JSONObject(eb);
                    String m = ej.optString("message", ej.optString("code", ""));
                    if (m.length() > 0) eb = ej.optString("code", "") + (ej.optString("code", "").length() > 0 ? ": " : "") + m;
                } catch (Exception ignored) { }
                if (eb.length() > 160) eb = eb.substring(0, 160);
                throw new java.io.IOException(NavigationHelper.httpErrorText(code));
            }
            body = readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
        JSONObject root = new JSONObject(body);
        JSONArray routes = root.optJSONArray("routes");
        if (routes == null || routes.length() == 0) {
            throw new java.io.IOException("לא נמצא מסלול הליכה בין שתי הנקודות");
        }
        JSONArray steps = routes.getJSONObject(0).getJSONArray("legs").getJSONObject(0).getJSONArray("steps");
        StringBuilder sb = new StringBuilder();
        int num = 0;
        for (int i = 0; i < steps.length(); i++) {
            JSONObject s = steps.getJSONObject(i);
            JSONObject man = s.getJSONObject("maneuver");
            String type = man.optString("type");
            String modRaw = man.optString("modifier");
            String mod = hebModifier(modRaw);
            String name = s.optString("name");
            int dist = (int) Math.round(s.optDouble("distance", 0));
            num++;
            sb.append(num).append(". ");
            if ("arrive".equals(type)) {
                sb.append("הגעתם ליעד");
            } else {
                if ("depart".equals(type)) sb.append("התחילו ללכת");
                else if ("roundabout".equals(type) || "rotary".equals(type) || "roundabout turn".equals(type)) sb.append("היכנסו לכיכר");
                else if ("exit roundabout".equals(type) || "exit rotary".equals(type)) sb.append("צאו מהכיכר");
                else if (mod.length() > 0 && !"straight".equals(modRaw)) sb.append("פנו ").append(mod);
                else sb.append("המשיכו ישר");
                if (name.length() > 0) sb.append(" ברחוב ").append(name);
                if (dist > 0) sb.append(", ואז המשיכו ").append(dist).append(" מטר");
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static String hebModifier(String m) {
        if ("left".equals(m)) return "שמאלה";
        if ("right".equals(m)) return "ימינה";
        if ("slight left".equals(m)) return "מעט שמאלה";
        if ("slight right".equals(m)) return "מעט ימינה";
        if ("sharp left".equals(m)) return "בחדות שמאלה";
        if ("sharp right".equals(m)) return "בחדות ימינה";
        if ("uturn".equals(m)) return "פניית פרסה";
        return "";
    }
}
