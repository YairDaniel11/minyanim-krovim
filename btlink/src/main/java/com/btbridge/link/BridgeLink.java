package com.btbridge.link;

import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * An app's way to the computer, through "גשר בלוטוס" that is installed on the same phone. One for the whole app.
 * It works only while someone holds it: {@link #acquire} when a screen is shown, {@link #release} when it is hidden, and
 * {@link BridgeAppService} for the background.
 */
public final class BridgeLink {
    /** Changes only when an older bridge can't work with this library. */
    static final int VERSION = 1;
    public static final String BRIDGE_PACKAGE = "com.btbridge.app";
    /** The largest body of a request, in bytes. */
    public static final int MAX_BODY = 1024 * 1024;

    /** A text up to this many characters goes in the call itself; Android limits those. */
    private static final int MAX_TEXT = 60_000;
    /** How long the connection stays after the last one let go. The user may not let the app work in the background: then only a moment. */
    private static final long STAY = 60_000, STAY_FRONT = 5000;

    public interface Listener {
        /** On the main thread, after every change. */
        void onBridgeState(BridgeState state);
    }

    /** What the user did on the computer with a notification that was sent there ({@link #notifyComputer}). On the main thread. */
    public interface NotificationListener {
        void onReply(String key, String text);
        /** Asked to open it on the phone. Android lets an app in the background open a screen only in some cases. */
        void onOpen(String key);
        void onDismiss(String key);
    }

    /** Changes in sites that are watched ({@link #watch}). On a thread of their own, one at a time. */
    public interface WatchListener {
        /** {@code found}: what the pattern found, when one was given. Otherwise the whole answer is in {@code body}. */
        void onNews(String key, int status, byte[] body, List<String> found);
        /** Told once; the computer goes on trying. Codes as in {@link BridgeException}. */
        void onWatchFailed(String key, String code, String message);
    }

    private static BridgeLink self;

    public static synchronized BridgeLink get(Context c) {
        if (self == null) self = new BridgeLink(c.getApplicationContext());
        return self;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** What goes to the bridge, in order. */
    private final ExecutorService out = Executors.newSingleThreadExecutor(BridgeLink::thread);
    private final ExecutorService pool = Executors.newCachedThreadPool(BridgeLink::thread);
    private final Set<Object> holders = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final List<BridgeChannel> channels = new CopyOnWriteArrayList<>();
    private final Map<Integer, Call> calls = new ConcurrentHashMap<>();
    private final AtomicInteger ids = new AtomicInteger();
    private volatile BridgeState state = new BridgeState(BridgeState.CONNECTING, "", false, false);
    private volatile IBridge bridge;
    private volatile NotificationListener notifications;
    private boolean bound;
    /** The bridge told its state since the connection began, and it is newer than what the first call returned. */
    private boolean told;
    private int retry;

    private BridgeLink(Context c) { app = c; }

    private static Thread thread(Runnable r) {
        Thread t = new Thread(r, "bridge-link");
        t.setDaemon(true);
        return t;
    }

    // ---------------------------------------------------------------- holding on to the bridge

    /** {@code who}: any object, usually the screen itself. */
    public void acquire(Object who) {
        main.post(() -> {
            holders.add(who);
            main.removeCallbacks(leave);
            bind();
        });
    }

    /** A minute after the last one let go, the connection to the bridge ends: whoever comes back by then finds everything open. */
    public void release(Object who) {
        main.post(() -> {
            if (holders.remove(who) && holders.isEmpty()) main.postDelayed(leave, state.background ? STAY : STAY_FRONT);
        });
    }

    public BridgeState state() { return state; }

    public void addListener(Listener l) { listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }
    public void setNotificationListener(NotificationListener l) { notifications = l; }

    private void bind() {
        if (bound || holders.isEmpty()) return;
        Intent i = new Intent("com.btbridge.link.BRIDGE").setPackage(BRIDGE_PACKAGE);
        boolean ok;
        try { ok = app.bindService(i, connection, Context.BIND_AUTO_CREATE); } catch (SecurityException e) { ok = false; }
        if (ok) {
            bound = true;
            return;
        }
        // Android wants this also when it refused.
        try { app.unbindService(connection); } catch (IllegalArgumentException ignored) { }
        boolean installed;
        try { app.getPackageManager().getPackageInfo(BRIDGE_PACKAGE, 0); installed = true; }
        catch (PackageManager.NameNotFoundException e) { installed = false; }
        set(new BridgeState(installed ? BridgeState.OLD_BRIDGE : BridgeState.NOT_INSTALLED, "", false, false));
        // It may be installed or updated while this app is open.
        main.removeCallbacks(again);
        main.postDelayed(again, 5000);
    }

    private final Runnable again = this::bind;

    private final Runnable leave = () -> {
        if (!holders.isEmpty()) return;
        main.removeCallbacks(again);
        IBridge b = bridge;
        if (b != null) try { b.bye(); } catch (Exception ignored) { }
        unbind();
    };

    private void unbind() {
        if (bound) try { app.unbindService(connection); } catch (IllegalArgumentException ignored) { }
        bound = false;
        lost();
    }

    /** The bridge isn't there: nothing that was open with it goes on. */
    private void lost() {
        bridge = null;
        told = false;
        for (Call c : calls.values()) c.done(error(BridgeException.IO, "החיבור לגשר בלוטוס נקטע"), null);
        calls.clear();
        for (BridgeChannel c : channels) c.closed(c.id, "");
        set(new BridgeState(BridgeState.CONNECTING, "", false, state.background));
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            IBridge b = IBridge.Stub.asInterface(binder);
            bridge = b;
            out.execute(() -> {
                try {
                    String s = b.hello(VERSION, me);
                    main.post(() -> { if (bridge == b && !told) set(BridgeState.of(s)); });
                } catch (Exception e) {
                    main.post(() -> { if (bridge == b) { unbind(); main.postDelayed(again, 3000); } });
                }
            });
        }

        /** It stopped, and Android starts it again by itself. */
        @Override
        public void onServiceDisconnected(ComponentName name) { lost(); }

        /** It was updated or removed (from Android 8): this binding will not come back. */
        @Override
        public void onBindingDied(ComponentName name) {
            unbind();
            main.postDelayed(again, 2000);
        }
    };

    private void set(BridgeState s) {
        BridgeState before = state;
        state = s;
        if (s.ready()) for (BridgeChannel c : channels) reopen(c);
        if (s.equals(before)) return;
        for (Listener l : listeners) l.onBridgeState(s);
    }

    private final IBridgeApp.Stub me = new IBridgeApp.Stub() {
        @Override
        public void state(String json) { main.post(() -> { if (bridge != null) { told = true; set(BridgeState.of(json)); } }); }

        @Override
        public void answer(int id, String json, ParcelFileDescriptor body) {
            Call c = calls.remove(id);
            JSONObject o;
            try { o = new JSONObject(json); } catch (JSONException e) { o = error(BridgeException.IO, "תשובה לא תקינה"); }
            if (c != null) c.done(o, body);
            else close(body);
        }

        @Override
        public void message(int channel, String json, ParcelFileDescriptor big) {
            String text;
            // The calls come one at a time, so what is read here keeps its place.
            try { text = big == null ? json : read(big); } catch (IOException e) { return; }
            for (BridgeChannel c : channels) if (c.id == channel) c.arrived(channel, text);
        }

        @Override
        public void closed(int channel, String why) {
            for (BridgeChannel c : channels) if (c.id == channel) {
                c.closed(channel, why);
                later(c);
            }
        }

        @Override
        public void event(String json) {
            main.post(() -> {
                NotificationListener l = notifications;
                try {
                    JSONObject o = new JSONObject(json);
                    if (l == null) return;
                    String key = o.optString("key");
                    switch (o.optString("t")) {
                        case "reply": l.onReply(key, o.optString("text")); break;
                        case "open": l.onOpen(key); break;
                        case "dismiss": l.onDismiss(key); break;
                    }
                } catch (JSONException ignored) { }
            });
        }
    };

    // ---------------------------------------------------------------- the user's approval

    /**
     * The screen where the user approves this app. Open it with startActivityForResult, or it won't know who is asking.
     * RESULT_OK: approved. What is asked for is written in the app's manifest.
     */
    public Intent approvalIntent() { return new Intent("com.btbridge.link.APPROVE").setPackage(BRIDGE_PACKAGE); }

    /**
     * A screen for signing in to a site in the computer's separate browser: in a window that opens on the computer once, or
     * from the phone. {@code url}: the page to open.
     */
    public Intent loginIntent(String url) { return new Intent("com.btbridge.link.LOGIN").setPackage(BRIDGE_PACKAGE).putExtra("url", url); }

    /** Whether the app works in the background while a computer is connected. The user can change it in the bridge too. */
    public void setBackground(boolean on) {
        pool.execute(() -> {
            try { ask(put(new JSONObject(), "op", "background", "on", on), null, 20); } catch (IOException ignored) { }
        });
    }

    // ---------------------------------------------------------------- requests

    private static final class Call {
        final CountDownLatch ready = new CountDownLatch(1);
        JSONObject answer;
        ParcelFileDescriptor body;
        private boolean over;

        synchronized void done(JSONObject o, ParcelFileDescriptor b) {
            if (over) { close(b); return; }
            over = true;
            answer = o;
            body = b;
            ready.countDown();
        }

        /** Nobody waits for it any more. */
        synchronized void drop() {
            if (!over) { over = true; return; }
            close(body);
        }
    }

    /** Asks the bridge, and waits. {@code body} is closed here. */
    private Call ask(JSONObject o, ParcelFileDescriptor body, int seconds) throws IOException {
        if (Looper.myLooper() == Looper.getMainLooper()) { close(body); throw new IllegalStateException("לא קוראים לזה מהתהליכון הראשי"); }
        IBridge b = bridge;
        if (b == null) { close(body); throw notNow(); }
        int id = ids.incrementAndGet();
        Call c = new Call();
        calls.put(id, c);
        String text = o.toString();
        out.execute(() -> {
            try { b.request(id, text, body); }
            catch (Exception e) { calls.remove(id); c.done(error(BridgeException.IO, "החיבור לגשר בלוטוס נקטע"), null); }
            finally { close(body); }
        });
        boolean came = false;
        try { came = c.ready.await(seconds, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (!came) {
            calls.remove(id);
            c.drop();
            try { b.cancel(id); } catch (Exception ignored) { }
            throw new BridgeException(BridgeException.IO, Thread.currentThread().isInterrupted() ? "בוטל" : "אין תשובה מהמחשב");
        }
        if (c.answer.has("err")) {
            close(c.body);
            throw new BridgeException(c.answer.optString("err"), c.answer.optString("msg", "שגיאה"));
        }
        return c;
    }

    private BridgeException notNow() {
        BridgeState s = state;
        String code = s.code == BridgeState.NOT_INSTALLED || s.code == BridgeState.OLD_BRIDGE ? BridgeException.NO_BRIDGE
            : s.code == BridgeState.NOT_APPROVED ? BridgeException.NOT_APPROVED : BridgeException.NO_COMPUTER;
        return new BridgeException(code, s.text());
    }

    /**
     * A request to a site through the computer. Waits for the beginning of the answer; the rest arrives while it is read.
     * Not on the main thread. The answer has to be closed.
     */
    public WebResponse fetch(WebRequest r) throws IOException {
        JSONObject o;
        try { o = r.json().put("op", "fetch"); } catch (JSONException e) { throw new BridgeException(BridgeException.IO, "הבקשה לא תקינה"); }
        if (r.body != null && r.body.length > MAX_BODY) throw new BridgeException(BridgeException.IO, "תוכן הבקשה ארוך מדי");
        Call c = ask(o, r.body == null ? null : pipe(r.body), 120);
        InputStream in = c.body == null ? new ByteArrayInputStream(new byte[0]) : new AnswerBody(new ParcelFileDescriptor.AutoCloseInputStream(c.body));
        return new WebResponse(c.answer, in);
    }

    /** Sends a file to the computer's downloads folder, and waits until it is there. Not on the main thread. */
    public void sendFile(File f, String name) throws IOException {
        sendFile(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), name);
    }

    /** The same, for something that came from another app: ContentResolver.openFileDescriptor(uri, "r"). It is closed here. */
    public void sendFile(ParcelFileDescriptor f, String name) throws IOException {
        close(ask(put(new JSONObject(), "op", "file", "name", name), f, 6 * 3600).body);
    }

    /**
     * A screen where the user picks files on the computer. Open it with startActivityForResult, and give the result to
     * {@link #pickedFiles}. The app gets only what was picked. Needs a bridge from version 0.16; in an older one no such screen exists
     * (ActivityNotFoundException).
     */
    public Intent pickFileIntent(boolean many) { return new Intent("com.btbridge.link.PICK").setPackage(BRIDGE_PACKAGE).putExtra("many", many); }

    /**
     * What was picked: addresses for ContentResolver (openFileDescriptor, query for the name and size). They can be read while the
     * screen that asked is there, so what is needed for longer has to be copied.
     */
    public static List<Uri> pickedFiles(Intent result) {
        List<Uri> all = new ArrayList<>();
        ClipData c = result == null ? null : result.getClipData();
        if (c != null) for (int i = 0; i < c.getItemCount(); i++) all.add(c.getItemAt(i).getUri());
        else if (result != null && result.getData() != null) all.add(result.getData());
        return all;
    }

    /**
     * A screen where the user chooses a folder on the computer that the app may work with from now on. Open it with
     * startActivityForResult. Needs "files.read" or "files.write" in the manifest, and a bridge from version 0.16.
     */
    public Intent pickFolderIntent() { return new Intent("com.btbridge.link.PICK").setPackage(BRIDGE_PACKAGE).putExtra("folder", true); }

    /** The folders that the user chose for this app on the computer that is connected now. Not on the main thread. */
    public List<ComputerFile> folders() throws IOException { return files(ask(put(new JSONObject(), "op", "folders"), null, 30)); }

    /** What is in a folder: one of {@link #folders}, or a folder under it. Needs "files.read". Not on the main thread. */
    public List<ComputerFile> list(String path) throws IOException { return files(ask(put(new JSONObject(), "op", "list", "path", path), null, 120)); }

    private static List<ComputerFile> files(Call c) throws IOException {
        if (c.body == null) throw new BridgeException(BridgeException.IO, "תשובה לא תקינה");
        try {
            JSONArray a = new JSONArray(read(c.body));
            List<ComputerFile> all = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) all.add(new ComputerFile(a.getJSONObject(i)));
            return all;
        } catch (JSONException e) { throw new BridgeException(BridgeException.IO, "תשובה לא תקינה"); }
    }

    /**
     * Opens a file in one of those folders for reading, from any place in it. It comes from the computer as it is read (before
     * Android 8 all of it comes first). Needs "files.read". Not on the main thread, and neither is the reading. It has to be closed.
     */
    public ParcelFileDescriptor openFile(String path) throws IOException {
        Call c = ask(put(new JSONObject(), "op", "read", "path", path), null, 6 * 3600);
        if (c.body == null) throw new BridgeException(BridgeException.IO, "תשובה לא תקינה");
        return c.body;
    }

    /**
     * Saves a new file in one of those folders (or in a folder under it), and waits until it is there. A file that already exists isn't
     * replaced: the new one gets another name. Returns its path. Needs "files.write". Not on the main thread.
     */
    public String writeFile(String folder, String name, File f) throws IOException {
        return writeFile(folder, name, ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY));
    }

    /** The same, for something that came from another app. It is closed here. */
    public String writeFile(String folder, String name, ParcelFileDescriptor f) throws IOException {
        Call c = ask(put(new JSONObject(), "op", "write", "path", folder, "name", name), f, 6 * 3600);
        close(c.body);
        return c.answer.optString("path");
    }

    /**
     * A way to the internet for a whole browser component (or anything else that can use a proxy): every address it asks for goes
     * through the computer. Needs "internet" in the manifest. Waits; not on the main thread.
     * Ask again each time the state becomes {@link BridgeState#READY}: after a break it may be another one.
     */
    public BridgeProxy proxy() throws IOException { return new BridgeProxy(ask(put(new JSONObject(), "op", "proxy"), null, 40).answer); }

    /** Why the last try to reach a site through {@link #proxy} failed, in words for the user. Null when it isn't known. */
    public String proxyProblem(String host) {
        try {
            String s = ask(put(new JSONObject(), "op", "proxy-why", "host", host), null, 10).answer.optString("why");
            return s.isEmpty() ? null : s;
        } catch (IOException e) { return e.getMessage(); }
    }

    /**
     * Shows a notification on the computer too. Call it together with a notification that is posted on the phone, with the same
     * words: when the user already sees all the phone's notifications on the computer, it isn't shown there twice.
     */
    public void notifyComputer(String key, String title, String text, boolean canReply) {
        boolean posted = Build.VERSION.SDK_INT < 24 || ((NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE)).areNotificationsEnabled();
        pool.execute(() -> {
            try { ask(put(new JSONObject(), "op", "notify", "key", key, "title", title, "text", text, "reply", canReply, "posted", posted), null, 20); }
            catch (IOException ignored) { }
        });
    }

    // ---------------------------------------------------------------- channels

    /** Messages with a service on the computer. It is opened as soon as it can be, and again after every break. */
    public BridgeChannel open(String service, BridgeChannel.Listener l) {
        BridgeChannel c = new BridgeChannel(this, service, l);
        channels.add(c);
        main.post(() -> { if (state.ready()) reopen(c); });
        return c;
    }

    private void reopen(BridgeChannel c) {
        int id;
        synchronized (c) {
            if (c.id != 0 || c.ended) return;
            id = c.id = ids.incrementAndGet();
        }
        pool.execute(() -> {
            try {
                ask(put(new JSONObject(), "op", "open", "ch", id, "svc", c.service), null, 40);
                retry = 0;
                c.opened(id);
            } catch (IOException e) {
                c.closed(id, e.getMessage());
                later(c);
            }
        });
    }

    /** Tries again after a while, and each time a little later. */
    private void later(BridgeChannel c) {
        main.postDelayed(() -> { if (state.ready()) reopen(c); }, Math.min(60_000, 2000L << Math.min(5, retry++)));
    }

    boolean send(int channel, String json) {
        IBridge b = bridge;
        if (b == null) return false;
        out.execute(() -> {
            ParcelFileDescriptor big = null;
            try {
                if (json.length() > MAX_TEXT) big = pipe(json.getBytes("UTF-8"));
                b.send(channel, big == null ? json : null, big);
            } catch (Exception ignored) {
                // The bridge is gone, and the channel is closed because of that too.
            } finally {
                close(big);
            }
        });
        return true;
    }

    void forget(BridgeChannel c) {
        channels.remove(c);
        int id = c.id;
        c.end();
        IBridge b = bridge;
        if (id != 0 && b != null) out.execute(() -> { try { b.close(id); } catch (Exception ignored) { } });
    }

    // ---------------------------------------------------------------- watching a site

    private final Map<String, JSONObject> watches = new LinkedHashMap<>();
    private BridgeChannel watching;
    private volatile WatchListener watchListener;

    private SharedPreferences kept() { return app.getSharedPreferences("btbridge-link", Context.MODE_PRIVATE); }

    /** Set once, before {@link #watch}, for example in Application.onCreate. */
    public void setWatchListener(WatchListener l) { watchListener = l; }

    /**
     * The computer makes this request again and again, and tells only when the answer changed. Call it each time the app starts,
     * with the same {@code key}: what was already told isn't told again.
     *
     * @param seconds at least 10
     * @param pattern a regular expression, or null. With it only what it finds is compared and sent (the first group, when it
     *                has one), which is much lighter on Bluetooth than the whole page
     */
    public void watch(String key, WebRequest r, int seconds, String pattern) {
        try {
            JSONObject ask = r.json();
            if (r.body != null) ask.put("body", Base64.encodeToString(r.body, Base64.NO_WRAP));
            JSONObject o = put(new JSONObject(), "t", "add", "key", key, "every", seconds, "ask", ask);
            if (pattern != null) o.put("pick", pattern);
            synchronized (watches) {
                watches.put(key, o);
                if (watching == null) watching = open("watch", watcher);
                else sendWatch(watching, o);
            }
        } catch (JSONException e) { throw new IllegalArgumentException(e); }
    }

    public void unwatch(String key) {
        kept().edit().remove("hash:" + key).apply();
        synchronized (watches) {
            if (watches.remove(key) == null || watching == null) return;
            watching.send(put(new JSONObject(), "t", "remove", "key", key));
            if (watches.isEmpty()) { watching.close(); watching = null; }
        }
    }

    private void sendWatch(BridgeChannel c, JSONObject o) {
        try { c.send(new JSONObject(o.toString()).put("hash", kept().getString("hash:" + o.optString("key"), ""))); }
        catch (JSONException ignored) { }
    }

    private final BridgeChannel.Listener watcher = new BridgeChannel.Listener() {
        @Override
        public void onOpen(BridgeChannel c) { synchronized (watches) { for (JSONObject o : watches.values()) sendWatch(c, o); } }

        @Override
        public void onMessage(BridgeChannel c, JSONObject m) {
            WatchListener l = watchListener;
            String key = m.optString("key");
            synchronized (watches) { if (l == null || !watches.containsKey(key)) return; }
            if (m.optString("t").equals("fail")) { l.onWatchFailed(key, m.optString("code"), m.optString("msg")); return; }
            JSONArray f = m.optJSONArray("found");
            List<String> found = null;
            if (f != null) { found = new ArrayList<>(); for (int i = 0; i < f.length(); i++) found.add(f.optString(i)); }
            l.onNews(key, m.optInt("status"), f != null ? new byte[0] : Base64.decode(m.optString("body"), Base64.DEFAULT), found);
            // Only now: if the app stops in the middle, it is told again.
            kept().edit().putString("hash:" + key, m.optString("hash")).apply();
        }

        @Override
        public void onClosed(BridgeChannel c, String why) { }
    };

    // ---------------------------------------------------------------- small things

    private static JSONObject put(JSONObject o, Object... kv) {
        try { for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]); }
        catch (JSONException e) { throw new IllegalArgumentException(e); }
        return o;
    }

    private static JSONObject error(String code, String msg) { return put(new JSONObject(), "err", code, "msg", msg); }

    static void close(ParcelFileDescriptor f) {
        if (f != null) try { f.close(); } catch (IOException ignored) { }
    }

    /** The end from which {@code data} can be read, by another app too. */
    private ParcelFileDescriptor pipe(byte[] data) throws IOException {
        ParcelFileDescriptor[] p = ParcelFileDescriptor.createPipe();
        pool.execute(() -> {
            try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(p[1])) { o.write(data); } catch (IOException ignored) { }
        });
        return p[0];
    }

    private static String read(ParcelFileDescriptor f) throws IOException {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(f)) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] b = new byte[32 * 1024];
            int n;
            while ((n = in.read(b)) > 0) all.write(b, 0, n);
            return all.toString("UTF-8");
        }
    }
}
