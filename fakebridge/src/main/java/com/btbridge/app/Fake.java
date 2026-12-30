package com.btbridge.app;
import android.app.Service;
import android.content.*;
import android.os.*;
import android.util.Log;
import com.btbridge.link.*;
import java.io.*;
import org.json.JSONObject;
/** מחקה את הצד של הגשר לפי ה-AIDL: מצב, אישור ובקשת fetch. */
public class Fake extends Service {
    static volatile IBridgeApp app;
    static String state(Context c) {
        SharedPreferences p = Mode.p(c);
        int s = !p.getBoolean("ok", false) ? BridgeState.NOT_APPROVED : p.getString("mode", "").equals("nocomputer") ? BridgeState.NO_COMPUTER : BridgeState.READY;
        try { return new JSONObject().put("state", s).put("computer", "PC").put("wifi", false).put("bg", false).toString(); } catch (Exception e) { return "{}"; }
    }
    static void tell(Context c) { try { if (app != null) app.state(state(c)); } catch (Exception e) { app = null; } }
    @Override public IBinder onBind(Intent i) { return stub; }
    private final IBridge.Stub stub = new IBridge.Stub() {
        @Override public String hello(int v, IBridgeApp a) { app = a; Log.i("FAKE", "hello " + state(Fake.this)); return state(Fake.this); }
        @Override public void request(final int id, String json, ParcelFileDescriptor body) {
            final IBridgeApp a = app;
            final String j = json;
            new Thread(new Runnable() { @Override public void run() { serve(a, id, j); } }).start();
        }
        @Override public void cancel(int id) { Log.i("FAKE", "cancel"); }
        @Override public void send(int ch, String json, ParcelFileDescriptor big) { }
        @Override public void close(int ch) { }
        @Override public void bye() { Log.i("FAKE", "bye"); app = null; }
    };
    private void serve(IBridgeApp a, int id, String json) {
        int sent = 0;
        String name = "?";
        try {
            String url = new JSONObject(json).getString("url"), mode = Mode.p(this).getString("mode", "ok");
            name = url.substring(url.lastIndexOf('/') + 1);
            int status = mode.equals("404") ? 404 : 200;
            ParcelFileDescriptor[] p = ParcelFileDescriptor.createPipe();
            JSONObject h = new JSONObject().put("ok", true).put("status", status).put("url", url).put("headers", new JSONObject()).put("size", -1);
            a.answer(id, h.toString(), p[0]);
            p[0].close();
            InputStream in = mode.equals("html") ? new ByteArrayInputStream("<html>blocked</html>".getBytes()) : getAssets().open(mode.equals("old") ? "old-" + name : name);
            OutputStream o = new BufferedOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(p[1]), 1);
            try {
                byte[] b = new byte[4096];
                int n;
                String why = null;
                while ((n = in.read(b)) > 0) {
                    AnswerBody.write(o, java.util.Arrays.copyOf(b, n));
                    o.flush();
                    sent += n;
                    SystemClock.sleep(5);
                    if (mode.equals("cut") && sent > 200000) { why = "החיבור למחשב נקטע"; break; }
                    if (mode.equals("die") && sent > 200000) { Log.i("FAKE", "dying"); android.os.Process.killProcess(android.os.Process.myPid()); }
                }
                AnswerBody.end(o, why);
                o.flush();
            } finally { o.close(); }
            Log.i("FAKE", "served " + name + " " + sent + " all");
        } catch (Exception e) { Log.i("FAKE", "served " + name + " " + sent + " stopped: " + e); }
    }
}
