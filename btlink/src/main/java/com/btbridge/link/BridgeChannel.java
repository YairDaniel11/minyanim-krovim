package com.btbridge.link;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Messages both ways with a service on the computer. It is opened again by itself whenever a computer is back, until
 * {@link #close}. Every message arrives once and in order, as long as it stays open.
 */
public final class BridgeChannel {
    /** Everything is called on one thread of the channel, in order. It may take its time. */
    public interface Listener {
        /** Open, for the first time or again. Whatever was sent before and wasn't answered may be lost. */
        void onOpen(BridgeChannel c);
        void onMessage(BridgeChannel c, JSONObject message);
        /** Not open any more, for now. {@code why} may be empty. */
        void onClosed(BridgeChannel c, String why);
    }

    final String service;
    private final BridgeLink link;
    private final Listener listener;
    private final ExecutorService calls;
    /** Its number while it is opening or open, or 0. */
    volatile int id;
    private boolean open;
    boolean ended;

    BridgeChannel(BridgeLink link, String service, Listener listener) {
        this.link = link;
        this.service = service;
        this.listener = listener;
        calls = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "bridge-" + service);
            t.setDaemon(true);
            return t;
        });
    }

    public synchronized boolean isOpen() { return open; }

    /** False when it isn't open now: the message wasn't sent. */
    public boolean send(JSONObject message) { return send(message.toString()); }

    /** The same, for a message that is already written: one JSON object. */
    public boolean send(String json) {
        int n;
        synchronized (this) {
            if (!open) return false;
            n = id;
        }
        return link.send(n, json);
    }

    /** Ends it for good. */
    public void close() { link.forget(this); }

    synchronized void opened(int which) {
        if (which != id || open || ended) return;
        open = true;
        calls.execute(() -> listener.onOpen(this));
    }

    synchronized void arrived(int which, String json) {
        if (which != id || ended) return;
        // The first message may get here before the word that it is open.
        opened(which);
        calls.execute(() -> {
            JSONObject o;
            try { o = new JSONObject(json); } catch (Exception e) { return; }
            listener.onMessage(this, o);
        });
    }

    synchronized void closed(int which, String why) {
        if (which != id || id == 0) return;
        id = 0;
        boolean was = open;
        open = false;
        if (was && !ended) calls.execute(() -> listener.onClosed(this, why == null ? "" : why));
    }

    synchronized void end() {
        ended = true;
        calls.shutdown();
    }
}
