package com.btbridge.link;

import android.os.ParcelFileDescriptor;

/**
 * What the bridge tells an app. New methods are added only at the end: apps with an older library stay as they are.
 * A long text comes in "big" (a pipe, UTF-8) instead of "json".
 */
oneway interface IBridgeApp {
    void state(String json);
    void answer(int id, String json, in ParcelFileDescriptor body);
    void message(int channel, String json, in ParcelFileDescriptor big);
    void closed(int channel, String why);
    void event(String json);
}
