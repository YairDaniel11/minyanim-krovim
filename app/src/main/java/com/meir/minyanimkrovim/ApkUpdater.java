package com.meir.minyanimkrovim;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.HttpsURLConnection;

/**
 * עדכון גרסה מתוך האפליקציה (כמו בעוזר אישי): מוריד את קובץ ה-APK של הגרסה האחרונה מ-GitHub Releases
 * (הכתובת והגודל מגיעים מ-UpdateChecker), מציג אחוזי התקדמות עם ביטול, ופותח את מסך ההתקנה של אנדרואיד.
 * באנדרואיד 8 ומעלה צריך פעם אחת לאשר "התקנה ממקור זה"; הקובץ כבר הורד, ולחיצה נוספת מתקינה.
 * אנדרואיד 7 ומעלה לא מקבל נתיב קובץ, ולכן הקובץ מוגש דרך ApkProvider. אחרי שהעדכון הותקן הקבצים נמחקים (clean).
 */
final class ApkUpdater {

    static final String AUTHORITY = "com.meir.minyanimkrovim.apk";
    private static final long MAX_BYTES = 150L * 1024 * 1024;
    private static volatile boolean busy;

    private ApkUpdater() { }

    /** התיקייה של קבצי העדכון (לא דורשת הרשאת אחסון). */
    static File dir(Context c) {
        File d = c.getExternalFilesDir("update");
        if (d == null) d = new File(c.getFilesDir(), "update");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    /** שם קובץ בטוח לפי הגרסה: "minyanim-krovim-1.29.apk". טהור. */
    static String fileName(String version) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+(?:\\.\\d+)*").matcher(version == null ? "" : version);
        return "minyanim-krovim-" + (m.find() ? m.group() : "update") + ".apk";
    }

    /** מחיקת הורדות ישנות (אחרי שהעדכון הותקן - מ-BootReceiver ב-MY_PACKAGE_REPLACED). */
    static void clean(Context c) {
        File[] files = dir(c).listFiles();
        if (files == null) return;
        for (File f : files) if (f.getName().startsWith("minyanim-krovim-")) f.delete();
    }

    /**
     * מוריד ומתקין. url = קובץ ה-APK בשחרור; size = הגודל לפי GitHub (0 = לא ידוע);
     * fallback = עמוד השחרור, שנפתח בדפדפן אם ההורדה נכשלה.
     */
    static void start(final Activity a, final String url, final long size, String version, final String fallback) {
        if (busy) return;
        final File target = new File(dir(a), fileName(version));
        if (target.isFile() && size > 0 && target.length() == size) { // כבר הורד (למשל לפני אישור ההתקנה)
            install(a, target);
            return;
        }
        busy = true;
        final AtomicBoolean cancel = new AtomicBoolean();
        LinearLayout box = new LinearLayout(a);
        final Dialog d = Dialogs.base(a, a.getString(R.string.update_downloading, version), box);
        final TextView pct = new TextView(a);
        pct.setTextSize(16);
        pct.setTextColor(Dialogs.color(a, R.attr.colorTextMain));
        pct.setText("0%");
        box.addView(pct);
        Button stop = Dialogs.button(a, a.getString(R.string.update_cancel), false);
        stop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cancel.set(true); d.dismiss(); }
        });
        box.addView(stop);
        d.setCancelable(false);
        d.show();
        stop.requestFocus(); // מכשירי מקשים
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    download(url, size, target, cancel, new Progress() {
                        @Override public void on(final int p) {
                            main.post(new Runnable() { @Override public void run() { pct.setText(p + "%"); } });
                        }
                    });
                    main.post(new Runnable() {
                        @Override public void run() {
                            busy = false;
                            if (d.isShowing()) d.dismiss();
                            if (!cancel.get() && !a.isFinishing()) install(a, target);
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            busy = false;
                            if (d.isShowing()) d.dismiss();
                            if (cancel.get() || a.isFinishing()) return;
                            Toast.makeText(a, R.string.update_failed, Toast.LENGTH_LONG).show();
                            openPage(a, fallback);
                        }
                    });
                }
            }
        }, "apk-update").start();
    }

    interface Progress { void on(int pct); }

    /** הורדה עם מעקב ידני אחרי הפניות (GitHub מפנה לשרת קבצים), כדי שכל חיבור יעבור דרך Tls. */
    static void download(String url, long size, File f, AtomicBoolean cancel, Progress p) throws IOException {
        HttpURLConnection conn = null;
        for (int hop = 0; hop < 6; hop++) {
            URL u = new URL(url);
            if (!"https".equals(u.getProtocol())) throw new IOException("not https");
            conn = (HttpURLConnection) u.openConnection();
            Tls.prepare((HttpsURLConnection) conn); // אנדרואיד 4.4 עד 7
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", "minyanim-krovim-app");
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) throw new IOException("redirect");
                url = new URL(u, loc).toString();
                conn = null;
                continue;
            }
            if (code != 200) { conn.disconnect(); throw new IOException("http " + code); }
            break;
        }
        if (conn == null) throw new IOException("too many redirects");
        long total = size > 0 ? size : conn.getContentLength();
        File tmp = new File(f.getPath() + ".part");
        InputStream in = conn.getInputStream();
        OutputStream out = new FileOutputStream(tmp);
        try {
            byte[] b = new byte[64 * 1024];
            long got = 0;
            int n, last = -1;
            while ((n = in.read(b)) > 0) {
                if (cancel.get()) throw new IOException("cancelled");
                out.write(b, 0, n);
                got += n;
                if (got > MAX_BYTES) throw new IOException("too big");
                int pct = total > 0 ? (int) Math.min(100, got * 100 / total) : 0;
                if (pct != last) { last = pct; p.on(pct); }
            }
        } finally {
            try { out.close(); } catch (IOException ignored) { }
            try { in.close(); } catch (IOException ignored) { }
            conn.disconnect();
        }
        if (size > 0 && tmp.length() != size) { tmp.delete(); throw new IOException("incomplete"); }
        f.delete();
        if (!tmp.renameTo(f)) throw new IOException("rename");
        f.setReadable(true, false); // מתקין החבילות באנדרואיד ישן קורא את הקובץ ישירות
    }

    /** פותח את מסך ההתקנה; באנדרואיד 8+ בלי אישור - קודם מסך האישור. */
    static void install(Activity a, File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(a, R.string.update_allow_install, Toast.LENGTH_LONG).show();
            try {
                a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (Exception ignored) { }
            return;
        }
        Uri u = Build.VERSION.SDK_INT >= 24
                ? Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(apk.getName()))
                : Uri.fromFile(apk);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(u, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(a, R.string.update_failed, Toast.LENGTH_LONG).show();
        }
    }

    static void openPage(Activity a, String url) {
        if (url == null || url.length() == 0) url = MainActivity.DEFAULT_RELEASES_URL;
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(a, R.string.main_update_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    /** מגיש את קובץ העדכון למתקין החבילות בלבד (לא exported; הרשאה זמנית דרך FLAG_GRANT_READ_URI_PERMISSION). */
    public static final class ApkProvider extends ContentProvider {
        @Override public boolean onCreate() { return true; }

        private File file(Uri uri) throws FileNotFoundException {
            String name = uri.getLastPathSegment();
            if (name == null || name.contains("/") || name.contains("..") || !name.endsWith(".apk")) {
                throw new FileNotFoundException(String.valueOf(uri));
            }
            File f = new File(dir(getContext()), name);
            if (!f.isFile()) throw new FileNotFoundException(f.getPath());
            return f;
        }

        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
        }

        @Override public String getType(Uri uri) { return "application/vnd.android.package-archive"; }

        @Override public Cursor query(Uri uri, String[] proj, String sel, String[] args, String sort) {
            try {
                File f = file(uri);
                MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
                c.addRow(new Object[]{f.getName(), f.length()});
                return c;
            } catch (FileNotFoundException e) {
                return null;
            }
        }

        @Override public Uri insert(Uri uri, ContentValues v) { return null; }
        @Override public int delete(Uri uri, String s, String[] a) { return 0; }
        @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
    }
}
