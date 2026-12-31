package com.btbridge.link;

import android.os.ParcelFileDescriptor;
import com.btbridge.link.IBridgeApp;

/** What an app asks of the bridge. New methods are added only at the end, and new kinds of requests only inside "json". */
interface IBridge {
    /** The first call. Returns the state, the same text as in IBridgeApp.state. */
    String hello(int version, IBridgeApp app);
    /** Answered with IBridgeApp.answer and the same id. */
    oneway void request(int id, String json, in ParcelFileDescriptor body);
    oneway void cancel(int id);
    oneway void send(int channel, String json, in ParcelFileDescriptor big);
    oneway void close(int channel);
    /** The app doesn't need the bridge now. */
    oneway void bye();
}
