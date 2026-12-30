package com.btbridge.link;

import org.json.JSONObject;

/** A file or a folder on the computer, in a folder that the user approved for this app ({@link BridgeLink#folders}). */
public final class ComputerFile {
    public final String name;
    /** הנתיב המלא במחשב. את זה מעבירים ל-{@link BridgeLink#list} ול-{@link BridgeLink#openFile}. */
    public final String path;
    public final boolean folder;
    /** בבתים. 0 לתיקייה. */
    public final long size;
    /** מתי השתנה, באלפיות שנייה, או 0 כשלא ידוע. */
    public final long modified;

    ComputerFile(JSONObject o) {
        name = o.optString("n");
        path = o.optString("p");
        folder = o.optBoolean("d");
        size = o.optLong("s");
        modified = o.optLong("m");
    }
}
