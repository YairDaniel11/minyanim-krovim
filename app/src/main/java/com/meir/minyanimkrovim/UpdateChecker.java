package com.meir.minyanimkrovim;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * בודק ב-GitHub אם יצאה גרסת אפליקציה חדשה מזו המותקנת.
 * הגרסאות בפורמט 1.N (התג בשחרור: build-N) - ההשוואה מספרית על המספר האחרון.
 * כשל רשת/פענוח = שקט (אין קריאה ל-callback).
 */
public class UpdateChecker {

    public static final String LATEST_URL =
            "https://api.github.com/repos/YairDaniel11/minyanim-krovim/releases/latest";
    private static final String PREFS_NAME = "update_prefs";
    private static final String KEY_LAST_CHECK = "last_check_ms";
    /** זמן ניסיון אחרון (גם אם נכשל) - כדי לא לפתוח חוט רשת חדש בכל onResume. */
    private static final String KEY_LAST_ATTEMPT = "last_attempt_ms";
    /** מונע בדיקות מקבילות. */
    private static volatile boolean running = false;
    private static final long AUTO_INTERVAL_MS = 24L * 60 * 60 * 1000;
    private static final int MAX_BYTES = 1024 * 1024;
    private static final Pattern LAST_NUMBER = Pattern.compile("(\\d+)(?!.*\\d)");

    public interface Callback {
        /**
         * נקרא ב-UI thread רק כשהבדיקה הצליחה.
         * @param hasNew      true אם יש גרסה חדשה מהמותקנת
         * @param versionName שם הגרסה העדכנית בפורמט 1.N
         * @param releaseUrl  קישור לעמוד השחרור ב-GitHub
         * @param apkUrl      קובץ ה-APK של השחרור, להורדה מתוך האפליקציה ("" אם אין)
         * @param apkSize     גודל הקובץ לפי GitHub (0 אם לא ידוע)
         */
        void onResult(boolean hasNew, String versionName, String releaseUrl, String apkUrl, long apkSize);
    }

    /** בדיקה אוטומטית: רק אם עברו 24 שעות מהבדיקה האחרונה. מחזיר true אם בוצעה. */
    public static boolean checkAutomatically(Context context, Callback cb) {
        if (running) return false;
        long last = Math.max(prefs(context).getLong(KEY_LAST_CHECK, 0), prefs(context).getLong(KEY_LAST_ATTEMPT, 0));
        long now = System.currentTimeMillis();
        // now < last: השעון הוזז אחורה - נבדוק
        if (last != 0 && now >= last && now - last < AUTO_INTERVAL_MS) return false;
        checkNow(context, cb);
        return true;
    }

    /** בדיקה ידנית (ללא הגבלת זמן). כשל רשת = שקט, ה-callback לא נקרא. */
    public static void checkNow(Context context, final Callback cb) {
        if (running || !NetPrefs.isOnline(context)) return;
        running = true;
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        prefs(app).edit().putLong(KEY_LAST_ATTEMPT, System.currentTimeMillis()).apply();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject o = new JSONObject(fetch(LATEST_URL));
                    // מספר הבנייה נגזר משם קובץ ה-APK ב-assets (תומך בתגים כמו v1.1); אחרת מהתג/השם
                    java.util.List<String> assetNames = new java.util.ArrayList<>();
                    org.json.JSONArray assets = o.optJSONArray("assets");
                    String apk = "";
                    long apkSize = 0;
                    int apkBuild = -1;
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.optJSONObject(i);
                            if (a == null) continue;
                            String name = a.optString("name", "");
                            assetNames.add(name);
                            String dl = a.optString("browser_download_url", "");
                            int b = buildNumberFromApkName(name);
                            if (b > apkBuild && isOurDownload(dl)) {
                                apkBuild = b;
                                apk = dl;
                                apkSize = a.optLong("size", 0);
                            }
                        }
                    }
                    final String apkUrl = apk;
                    final long apkLen = apkSize;
                    int latest = releaseBuildNumber(assetNames, o.optString("tag_name", ""), o.optString("name", ""));
                    if (latest < 0) return;
                    final String url = o.optString("html_url", "");
                    final int installed = lastNumber(installedVersionName(app));
                    final int latestFinal = latest;
                    prefs(app).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply();
                    main.post(new Runnable() {
                        @Override public void run() {
                            cb.onResult(latestFinal > installed, "1." + latestFinal, url, apkUrl, apkLen);
                        }
                    });
                } catch (Exception ignored) {
                    // שקט
                } finally {
                    running = false;
                }
            }
        }, "update-check").start();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static String installedVersionName(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private static final Pattern APK_BUILD =
            Pattern.compile("(?i)minyanim-krovim-\\d+\\.(\\d+)(?:-[^/]*)?\\.apk");

    /** מספר הבנייה משם קובץ APK ("minyanim-krovim-1.28-release.apk" -> 28); -1 אם השם לא בפורמט. טהור. */
    static int buildNumberFromApkName(String name) {
        if (name == null) return -1;
        Matcher m = APK_BUILD.matcher(name);
        if (!m.find()) return -1;
        try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException e) { return -1; }
    }

    /**
     * מספר הבנייה של שחרור: קודם משמות ה-APK ב-assets (הגבוה ביותר אם יש כמה); אם אין - מהתג, ואם אין גם
     * שם - משם השחרור (כמו lastNumber). טהור וניתן לבדיקה בלי Context.
     */
    static int releaseBuildNumber(java.util.List<String> assetNames, String tag, String name) {
        int best = -1;
        if (assetNames != null) {
            for (String a : assetNames) best = Math.max(best, buildNumberFromApkName(a));
        }
        if (best >= 0) return best;
        int n = lastNumber(tag);
        return n >= 0 ? n : lastNumber(name);
    }

    /** קישור הורדה רק מהשחרורים של המאגר הזה ב-GitHub (ולא כתובת אחרת שהגיעה בתשובה). טהור. */
    static boolean isOurDownload(String url) {
        return url != null && url.toLowerCase(java.util.Locale.US).startsWith("https://github.com/yairdaniel11/minyanim-krovim/releases/download/")
                && url.endsWith(".apk") && !url.contains("..");
    }

    /** המספר האחרון במחרוזת ("1.14" / "build-14" -> 14); -1 אם אין. */
    static int lastNumber(String s) {
        Matcher m = LAST_NUMBER.matcher(s == null ? "" : s);
        if (!m.find()) return -1;
        try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException e) { return -1; }
    }

    private static String fetch(String address) throws IOException {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(address).openConnection();
        Tls.prepare(conn); // אנדרואיד 4.4 עד 7
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("User-Agent", "minyanim-krovim-app");
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            if (conn.getResponseCode() != 200) throw new IOException("http " + conn.getResponseCode());
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) throw new IOException("too big");
            }
            return out.toString("UTF-8");
        } finally {
            conn.disconnect();
        }
    }

    private UpdateChecker() { }
}
