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
 * (אם קיים). מוצא GPS = עדכון חי. אין מפה. אופציונלי (ברשת): הוראות הליכה משרת הולכי הרגל הציבורי של FOSSGIS (OSRM).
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
        back.requestFocus(); // DPAD: הכפתור ממוקד מההתחלה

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
        tvWalk.setText(getString(R.string.ui_dir_walk_big, minutes));
        plan.setTarget(bearing, dist);
        tvStatus.setText("");
        if (hasSensor()) {
            // עם חיישן: חרוט + הוראת פנייה (הוראת הפנייה מתעדכנת ב-updateHeading)
            tvDirection.setVisibility(View.GONE);
            tvExplain.setVisibility(View.GONE);
        } else {
            // בלי חיישן: כיוון קבוע לפי צפון + הסבר
            int i = ((int) Math.round(bearing / 45.0)) % 8;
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
        return getString(R.string.nav_dir_km, String.format(Locale.US, "%.1f", km));
    }

    /** כיוון התחלתי (0..360, 0=צפון) מנקודה לנקודה. */
    static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2), dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }

    private String compassName(double deg) {
        int[] ids = {R.string.nav_dir_n, R.string.nav_dir_ne, R.string.nav_dir_e, R.string.nav_dir_se,
                R.string.nav_dir_s, R.string.nav_dir_sw, R.string.nav_dir_w, R.string.nav_dir_nw};
        return getString(ids[((int) Math.round(deg / 45.0)) % 8]);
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
        stepsLoading = true;
        tvSteps.setVisibility(View.VISIBLE);
        tvSteps.setText(R.string.nav_dir_steps_loading);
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
                    err = String.valueOf(ex.getMessage());
                }
                final String ft = text, fe = err;
                handler.post(new Runnable() {
                    @Override public void run() {
                        stepsLoading = false;
                        if (isFinishing()) return;
                        if (fe != null) tvSteps.setText(getString(R.string.nav_dir_steps_failed, fe));
                        else tvSteps.setText(ft);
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
                throw new Exception("קוד " + code + (eb.length() > 0 ? " - " + eb : ""));
            }
            body = readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
        JSONObject root = new JSONObject(body);
        JSONArray routes = root.optJSONArray("routes");
        if (routes == null || routes.length() == 0) {
            throw new Exception("לא נמצא מסלול הליכה (" + root.optString("code", "?") + ")");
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
                if (dist > 0) sb.append(" (").append(dist).append(" מטר)");
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static String hebModifier(String m) {
        if ("left".equals(m)) return "שמאלה";
        if ("right".equals(m)) return "ימינה";
        if ("slight left".equals(m)) return "קלות שמאלה";
        if ("slight right".equals(m)) return "קלות ימינה";
        if ("sharp left".equals(m)) return "חדות שמאלה";
        if ("sharp right".equals(m)) return "חדות ימינה";
        if ("uturn".equals(m)) return "פניית פרסה";
        return "";
    }
}
