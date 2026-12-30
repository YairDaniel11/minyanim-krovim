package com.meir.minyanimkrovim;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import com.btbridge.link.BridgeLink;
import com.btbridge.link.BridgeState;
import com.btbridge.link.WebRequest;
import com.btbridge.link.WebResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * עדכון הנתונים דרך "גשר בלוטוס" (אפליקציה נפרדת, ספרייה ב-btlink/): המחשב שמחובר בבלוטוס מוריד מהאינטרנט את אותם
 * קבצים שמוריד {@link DataDownloader}, והם עוברים את אותן בדיקות. מיועד לטלפון בלי אינטרנט, ולכן לא תלוי ב-{@link NetPrefs}.
 *
 * הסדר: מתחברים לגשר, מבקשים אישור חד-פעמי של המשתמש אם צריך, ומורידים. הכול ביוזמת המשתמש, ומשתחרר בסוף.
 * כל המתודות והקריאות החוזרות ב-UI thread. מופע אחד לכל ניסיון.
 */
final class BridgeUpdater implements BridgeLink.Listener {

    interface Callback {
        void onStatus(String text);
        void onSuccess(boolean updated, String generated);
        void onError(String message);
    }

    static final int REQUEST_APPROVE = 2010;
    private static final long CONNECT_TIMEOUT_MS = 20000;
    /** בלי שום התקדמות בזמן הזה - מוותרים (לבקשה עצמה הספרייה מחכה עד שתי דקות). */
    private static final long STALL_TIMEOUT_MS = 130000;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int PEEK_BYTES = 512;
    static final Pattern GENERATED = Pattern.compile("\"generated\"\\s*:\\s*\"([^\"]+)\"");

    private final Activity activity;
    private final Context app;
    private final Callback cb;
    private final BridgeLink link;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean askedApproval, waitingForUser, fetching;
    private volatile boolean over;
    private volatile WebResponse open;

    private final Runnable timeout = new Runnable() {
        @Override public void run() { fail(app.getString(R.string.bridge_no_answer)); }
    };

    static boolean isInstalled(Context c) {
        try {
            c.getPackageManager().getPackageInfo(BridgeLink.BRIDGE_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    BridgeUpdater(Activity activity, Callback cb) {
        this.activity = activity;
        this.app = activity.getApplicationContext();
        this.cb = cb;
        this.link = BridgeLink.get(app);
    }

    void start() {
        cb.onStatus(app.getString(R.string.bridge_connecting));
        main.postDelayed(timeout, CONNECT_TIMEOUT_MS);
        link.addListener(this);
        link.acquire(this);
        onBridgeState(link.state());
    }

    /** המסך נסגר: מפסיקים בלי להודיע. */
    void cancel() {
        if (over) return;
        over = true;
        main.removeCallbacks(timeout);
        link.removeListener(this);
        link.release(this);
        closeOpen();
    }

    /** התשובה ממסך האישור של הגשר. */
    void onApprovalResult(boolean approved) {
        if (over || !waitingForUser) return;
        waitingForUser = false;
        if (!approved) { fail(app.getString(R.string.bridge_not_approved)); return; }
        cb.onStatus(app.getString(R.string.bridge_connecting));
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, CONNECT_TIMEOUT_MS);
        onBridgeState(link.state()); // המצב החדש אולי כבר הגיע, ואם לא - יגיע עוד רגע
    }

    @Override
    public void onBridgeState(BridgeState s) {
        if (over || fetching || waitingForUser) return;
        switch (s.code) {
            case BridgeState.CONNECTING:
                return;
            case BridgeState.READY:
                fetching = true;
                fetch();
                return;
            case BridgeState.NOT_APPROVED:
                if (askedApproval) return; // אושר, והגשר עוד לא עדכן את המצב
                askedApproval = true;
                waitingForUser = true;
                main.removeCallbacks(timeout);
                cb.onStatus(app.getString(R.string.bridge_approve));
                try {
                    // חייב startActivityForResult: כך הגשר יודע מי מבקש
                    activity.startActivityForResult(link.approvalIntent(), REQUEST_APPROVE);
                } catch (ActivityNotFoundException e) {
                    fail(app.getString(R.string.bridge_old));
                }
                return;
            case BridgeState.NO_COMPUTER:
                fail(app.getString(R.string.bridge_no_computer));
                return;
            default:
                fail(s.text());
        }
    }

    private void fetch() {
        progress(0);
        new Thread(new Runnable() {
            @Override public void run() {
                String err = null;
                boolean saved = false;
                try {
                    String json = get(DataDownloader.DATA_URL, GENERATED, MinyanDataStore.nationalGenerated(app));
                    if (json != null && !over) saved = MinyanDataStore.saveDownloadedNational(app, json);
                    if (!over) saved |= community();
                } catch (Exception e) {
                    err = DataDownloader.friendlyMessage(app, e); // הודעות הגשר בעברית, ומוצגות כמו שהן
                }
                final boolean updated = saved;
                final String message = err, gen = MinyanDataStore.nationalGenerated(app);
                main.post(new Runnable() {
                    @Override public void run() {
                        if (over) return;
                        if (message != null) { fail(message); return; }
                        cancel();
                        cb.onSuccess(updated, gen);
                    }
                });
            }
        }, "bridge-update").start();
    }

    /** עדכוני המשתמשים: תוספת, לא תנאי. */
    private boolean community() {
        try {
            String json = get(CommunityData.URL, CommunityData.UPDATED, CommunityData.updated(app));
            return json != null && CommunityData.save(app, json);
        } catch (IOException e) {
            return false;
        }
    }

    /** null אם מה שיש כבר עדכני. */
    private String get(String url, Pattern date, String have) throws IOException {
        WebResponse r = link.fetch(new WebRequest(url).header("User-Agent", "minyanim-krovim-app"));
        open = r;
        try {
            if (over) return null;
            if (!r.ok()) throw new DataDownloader.HttpStatusException(r.status);
            return readIfNewer(r.body, date, have, MAX_BYTES, new Progress() {
                @Override public void onBytes(final int total) {
                    main.post(new Runnable() { @Override public void run() { if (!over) progress(total); } });
                }
            });
        } finally {
            open = null;
            r.close();
        }
    }

    interface Progress { void onBytes(int total); }

    /**
     * קורא את הקובץ, אבל מפסיק כבר בהתחלה אם התאריך שבו לא חדש מ-have: בלוטוס איטי, והקובץ גדול. התאריך נמצא תמיד
     * בתחילת הקובץ; אם לא נמצא שם - קוראים הכול, והבדיקה הרגילה תחליט. טהור.
     */
    static String readIfNewer(InputStream in, Pattern date, String have, int max, Progress p) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
        byte[] buf = new byte[16384];
        boolean checked = false;
        int n, told = 0;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > max) throw new IOException("too big");
            if (!checked && out.size() >= PEEK_BYTES) {
                checked = true;
                if (!newer(out, date, have)) return null;
            }
            if (p != null && out.size() - told >= 32768) p.onBytes(told = out.size());
        }
        if (!checked && !newer(out, date, have)) return null; // קובץ קצר
        return out.toString("UTF-8");
    }

    private static boolean newer(ByteArrayOutputStream out, Pattern date, String have) throws IOException {
        String head = out.toString("ISO-8859-1"); // המפתח והתאריך באותיות לטיניות, ותו עברי עלול להיחתך באמצע
        Matcher m = date.matcher(head);
        return !m.find() || m.group(1).compareTo(have) > 0;
    }

    private void progress(int bytes) {
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, STALL_TIMEOUT_MS);
        cb.onStatus(bytes == 0 ? app.getString(R.string.bridge_checking) : app.getString(R.string.bridge_downloading, bytes / 1024));
    }

    private void fail(String message) {
        if (over) return;
        cancel();
        cb.onError(message);
    }

    /** ברקע, כי סגירה עלולה להמתין לקריאה שבאמצע. */
    private void closeOpen() {
        final WebResponse r = open;
        if (r == null) return;
        new Thread(new Runnable() { @Override public void run() { r.close(); } }, "bridge-close").start();
    }
}
