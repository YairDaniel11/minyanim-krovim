package com.btbridge.app;
import android.content.*;
/** adb shell am broadcast -n com.btbridge.app/.Mode --es mode X */
public class Mode extends BroadcastReceiver {
    static SharedPreferences p(Context c) { return c.getSharedPreferences("fake", 0); }
    @Override public void onReceive(Context c, Intent i) {
        p(c).edit().putString("mode", i.getStringExtra("mode")).commit();
        Fake.tell(c);
    }
}
