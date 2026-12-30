package com.btbridge.link;

import org.json.JSONException;
import org.json.JSONObject;

/** One request to a site, made by the computer. */
public final class WebRequest {
    final String url;
    private String method = "GET";
    private final JSONObject headers = new JSONObject();
    byte[] body;
    private boolean inside;
    private String page;

    public WebRequest(String url) { this.url = url; }

    /** GET, POST, PUT, PATCH, DELETE או HEAD. */
    public WebRequest method(String m) { method = m; return this; }

    public WebRequest header(String name, String value) {
        try { headers.put(name, value); } catch (JSONException ignored) { }
        return this;
    }

    /** תוכן הבקשה, עד {@link BridgeLink#MAX_BODY}. */
    public WebRequest body(byte[] b, String contentType) {
        body = b;
        if (contentType != null) header("Content-Type", contentType);
        return this;
    }

    /**
     * מתוך האתר עצמו, עם ההתחברות שיש אליו בדפדפן הנפרד שבמחשב. האתר חייב להופיע בהצהרה שבמניפסט, והבקשה היא רק
     * לאותו אתר. בלי זה הבקשה רגילה, בלי שום התחברות.
     */
    public WebRequest inside() { inside = true; return this; }

    /** הדף באתר שממנו פונים, כשהדף הראשי שלו לא מתאים. רק עם {@link #inside}. */
    public WebRequest fromPage(String pageUrl) { page = pageUrl; return this; }

    JSONObject json() throws JSONException {
        JSONObject o = new JSONObject().put("url", url).put("method", method).put("headers", headers);
        if (inside) o.put("inside", true);
        if (page != null) o.put("page", page);
        return o;
    }
}
