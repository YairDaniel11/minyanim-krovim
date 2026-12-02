package com.meir.minyanimkrovim;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * קבלת מיקום נוכחי דרך LocationManager (בלי Play Services), בלוגיקה זהה ל-LocationsActivity.locate:
 * getLastKnownLocation + עדכון בודד עם timeout, ו-SecurityException לכל ספק בנפרד.
 * בקשת ההרשאה עצמה (requestPermissions) היא באחריות ה-Activity המארחת. כל ה-callbacks חוזרים ב-thread הראשי.
 * מופע אחד = בקשה פעילה אחת; start* חדש מבטל את הקודם.
 * (LocationsActivity לא שונה - יש לו עותק משלו של אותה לוגיקה.)
 */
public class LocationHelper {

    public interface Callback {
        void onFix(Location location);
        /** msgRes = מזהה מחרוזת (geo_gps_perm_denied / geo_gps_off / geo_gps_timeout). */
        void onError(int msgRes);
    }

    private static final long FRESH_FIX_MS = 2 * 60 * 1000L;
    private static final long MAX_STALE_MS = 24 * 60 * 60 * 1000L;
    private static final long LIVE_LAST_KNOWN_MS = 10 * 60 * 1000L;
    private static final String[] PROVIDERS = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER};

    private final LocationManager lm;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationListener listener;
    private Location staleFallback;
    private Callback onceCb;
    private boolean lastRegisterDenied;

    private final Runnable timeout = new Runnable() {
        @Override public void run() {
            Callback cb = onceCb;
            Location f = staleFallback;
            stop();
            if (cb == null) return;
            if (f != null) cb.onFix(f);
            else cb.onError(R.string.geo_gps_timeout);
        }
    };

    public LocationHelper(Context context) {
        lm = (LocationManager) context.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
    }

    /** האם ניתנה הרשאת מיקום (תמיד true לפני API 23). */
    public static boolean hasPermission(Context c) {
        if (Build.VERSION.SDK_INT < 23) return true;
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** האם יש במכשיר ספק מיקום כלשהו. */
    public static boolean hasSupport(Context c) {
        try {
            LocationManager m = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            if (m == null) return false;
            List<String> all = m.getAllProviders();
            return all.contains(LocationManager.GPS_PROVIDER) || all.contains(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) {
            return false;
        }
    }

    /** מיקום חד-פעמי: טרי מ-getLastKnown, אחרת עדכון בודד עד timeoutMs (ואז מיקום ישן עד 24 שעות אם יש). */
    public void locateOnce(Callback cb, long timeoutMs) {
        stop();
        if (lm == null) { cb.onError(R.string.geo_gps_off); return; }
        Location best = null;
        List<String> enabled = new ArrayList<String>();
        boolean denied = false;
        for (String p : PROVIDERS) {
            try {
                if (!lm.isProviderEnabled(p)) continue;
                enabled.add(p);
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException e) {
                denied = true; // ספק אחד נדחה - ממשיכים לבא
            } catch (Exception ignored) { }
        }
        long now = System.currentTimeMillis();
        if (best != null && now - best.getTime() < FRESH_FIX_MS) { cb.onFix(best); return; }
        if (best != null && now - best.getTime() < MAX_STALE_MS) staleFallback = best;
        if (enabled.isEmpty()) {
            Location f = staleFallback;
            staleFallback = null;
            if (f != null) cb.onFix(f);
            else cb.onError(denied ? R.string.geo_gps_perm_denied : R.string.geo_gps_off);
            return;
        }
        onceCb = cb;
        listener = new LocationListener() {
            @Override public void onLocationChanged(Location location) {
                Callback c = onceCb;
                stop();
                if (c != null) c.onFix(location);
            }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
            @Override public void onProviderEnabled(String provider) { }
            @Override public void onProviderDisabled(String provider) { }
        };
        if (!register(enabled, 0)) {
            boolean d = lastRegisterDenied;
            stop();
            cb.onError(d ? R.string.geo_gps_perm_denied : R.string.geo_gps_timeout);
            return;
        }
        handler.postDelayed(timeout, timeoutMs);
    }

    /** עדכונים רציפים (מרווח מינימלי minTimeMs) עד stop(). onError נקרא רק אם אי אפשר להתחיל. */
    public void startUpdates(final Callback cb, long minTimeMs) {
        stop();
        if (lm == null) { cb.onError(R.string.geo_gps_off); return; }
        List<String> enabled = new ArrayList<String>();
        boolean denied = false;
        Location best = null;
        for (String p : PROVIDERS) {
            try {
                if (!lm.isProviderEnabled(p)) continue;
                enabled.add(p);
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException e) {
                denied = true;
            } catch (Exception ignored) { }
        }
        if (enabled.isEmpty()) {
            cb.onError(denied ? R.string.geo_gps_perm_denied : R.string.geo_gps_off);
            return;
        }
        listener = new LocationListener() {
            @Override public void onLocationChanged(Location location) { cb.onFix(location); }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
            @Override public void onProviderEnabled(String provider) { }
            @Override public void onProviderDisabled(String provider) { }
        };
        if (!register(enabled, minTimeMs)) {
            boolean d = lastRegisterDenied;
            stop();
            cb.onError(d ? R.string.geo_gps_perm_denied : R.string.geo_gps_timeout);
            return;
        }
        if (best != null && System.currentTimeMillis() - best.getTime() < LIVE_LAST_KNOWN_MS) cb.onFix(best);
    }

    private boolean register(List<String> providers, long minTimeMs) {
        boolean started = false;
        lastRegisterDenied = false;
        for (String p : providers) {
            try {
                lm.requestLocationUpdates(p, minTimeMs, 0, listener, Looper.getMainLooper());
                started = true;
            } catch (SecurityException e) {
                lastRegisterDenied = true;
            } catch (Exception ignored) { }
        }
        return started;
    }

    /** מבטל בקשה פעילה ומסיר מאזינים (לקרוא ב-onPause/onDestroy). */
    public void stop() {
        handler.removeCallbacks(timeout);
        if (listener != null && lm != null) {
            try { lm.removeUpdates(listener); } catch (Exception ignored) { }
        }
        listener = null;
        staleFallback = null;
        onceCb = null;
    }
}
