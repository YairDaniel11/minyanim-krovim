package com.btbridge.link;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

/**
 * Lets an app work in the background while a computer is connected: the bridge holds on to this service, and so the app needs
 * no service or permanent notification of its own. The app declares it in its manifest, and opens its channels in
 * Application.onCreate. Nothing can be asked of it from outside.
 */
public class BridgeAppService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        BridgeLink.get(this).acquire(this);
        return new Binder();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        BridgeLink.get(this).release(this);
        return false;
    }

    @Override
    public void onDestroy() {
        BridgeLink.get(this).release(this);
        super.onDestroy();
    }
}
