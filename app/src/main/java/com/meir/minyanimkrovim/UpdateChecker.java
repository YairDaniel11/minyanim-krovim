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
         */
        void onResult(boolean hasNew, String versionName, String releaseUrl);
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
        if (running) return;
        running = true;
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        prefs(app).edit().putLong(KEY_LAST_ATTEMPT, System.currentTimeMillis()).apply();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject o = new JSONObject(fetch(LATEST_URL));
                    int latest = lastNumber(o.optString("tag_name", ""));
                    if (latest < 0) latest = lastNumber(o.optString("name", ""));
                    if (latest < 0) return;
                    final String url = o.optString("html_url", "");
                    final int installed = lastNumber(installedVersionName(app));
                    final int latestFinal = latest;
                    prefs(app).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply();
                    main.post(new Runnable() {
                        @Override public void run() {
                            cb.onResult(latestFinal > installed, "1." + latestFinal, url);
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

    /** המספר האחרון במחרוזת ("1.14" / "build-14" -> 14); -1 אם אין. */
    static int lastNumber(String s) {
        Matcher m = LAST_NUMBER.matcher(s == null ? "" : s);
        if (!m.find()) return -1;
        try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException e) { return -1; }
    }

    private static String fetch(String address) throws IOException {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(address).openConnection();
        // אנדרואיד 4.x: TLS 1.2 קיים אבל כבוי כברירת מחדל, ו-GitHub דורש אותו
        if (Build.VERSION.SDK_INT < 21) {
            try {
                conn.setSSLSocketFactory(new Tls12SocketFactory());
            } catch (Exception ignored) { }
        }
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

    /** עוטף SSLSocketFactory ומפעיל TLSv1.2 על כל סוקט (נדרש ל-API 16-20). */
    private static class Tls12SocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;

        Tls12SocketFactory() throws Exception {
            SSLContext ctx = SSLContext.getInstance("TLSv1.2");
            ctx.init(null, null, null);
            delegate = ctx.getSocketFactory();
        }

        private Socket enable(Socket s) {
            if (s instanceof SSLSocket) ((SSLSocket) s).setEnabledProtocols(new String[]{"TLSv1.1", "TLSv1.2"});
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return enable(delegate.createSocket(s, host, port, autoClose));
        }
        @Override public Socket createSocket(String host, int port) throws IOException {
            return enable(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return enable(delegate.createSocket(host, port, localHost, localPort));
        }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return enable(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return enable(delegate.createSocket(address, port, localAddress, localPort));
        }
    }

    private UpdateChecker() { }
}
