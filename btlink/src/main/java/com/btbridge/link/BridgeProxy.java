package com.btbridge.link;

import org.json.JSONObject;

/**
 * A proxy inside the phone that leads to the computer and from there to the internet ({@link BridgeLink#proxy}). The name and the
 * password are made for this app alone, and must not be written or sent anywhere.
 */
public final class BridgeProxy {
    public final String host;
    public final int port;
    public final String user;
    public final String password;
    /** What it asks the password for. Random, so no site can ask for the same. */
    public final String realm;

    BridgeProxy(JSONObject o) {
        host = o.optString("host");
        port = o.optInt("port");
        user = o.optString("user");
        password = o.optString("password");
        realm = o.optString("realm");
    }

    /** Whether it is this proxy that asks for a name and a password, and not a site. */
    public boolean asks(String host, String realm) { return this.host.equals(host) && this.realm.equals(realm); }

    public boolean same(BridgeProxy p) { return p != null && port == p.port && password.equals(p.password); }
}
