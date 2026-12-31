package com.btbridge.link;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;

/** What a site answered. The body arrives while it is read, and has to be closed. */
public final class WebResponse implements Closeable {
    public final int status;
    /** הכתובת שממנה התשובה הגיעה בסוף, אחרי הפניות. */
    public final String url;
    /** בבתים, או -1 כשהאתר לא אמר. */
    public final long size;
    public final InputStream body;
    private final JSONObject headers;

    WebResponse(JSONObject o, InputStream body) {
        status = o.optInt("status");
        url = o.optString("url");
        size = o.optLong("size", -1);
        JSONObject h = o.optJSONObject("headers");
        headers = h == null ? new JSONObject() : h;
        this.body = body;
    }

    public boolean ok() { return status >= 200 && status < 300; }

    /** כותרת של התשובה, בלי הבדל בין אותיות גדולות לקטנות, או null. */
    public String header(String name) {
        for (Iterator<String> i = headers.keys(); i.hasNext(); ) {
            String k = i.next();
            if (k.equalsIgnoreCase(name)) return headers.optString(k);
        }
        return null;
    }

    /** כל התוכן, וסוגר. */
    public byte[] bytes() throws IOException {
        try {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] b = new byte[32 * 1024];
            int n;
            while ((n = body.read(b)) > 0) all.write(b, 0, n);
            return all.toByteArray();
        } finally {
            close();
        }
    }

    /** כל התוכן כטקסט UTF-8, וסוגר. */
    public String text() throws IOException { return new String(bytes(), "UTF-8"); }

    @Override
    public void close() {
        try { body.close(); } catch (IOException ignored) { }
    }
}
