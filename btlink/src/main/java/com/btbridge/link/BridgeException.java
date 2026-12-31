package com.btbridge.link;

import java.io.IOException;

/** Something that was asked of the bridge didn't work. The message is in Hebrew, and can be shown to the user as it is. */
public final class BridgeException extends IOException {
    /** גשר בלוטוס לא מותקן, או ישן מדי. */
    public static final String NO_BRIDGE = "nobridge";
    /** המשתמש עוד לא אישר את האפליקציה: {@link BridgeLink#approvalIntent}. */
    public static final String NOT_APPROVED = "notapproved";
    /** אין עכשיו מחשב מחובר. */
    public static final String NO_COMPUTER = "nocomputer";
    /** צריך להתחבר לאתר בדפדפן שבמחשב: {@link BridgeLink#loginIntent}. */
    public static final String LOGIN = "login";
    /** האפליקציה לא הצהירה על זה במניפסט, או שזה כבוי במחשב. */
    public static final String DENIED = "denied";
    /** הדפדפן שבמחשב תפוס: החלון להתחברות פתוח בו עכשיו. */
    public static final String BUSY = "busy";
    /** גרסת גשר בלוטוס במחשב לא מכירה את זה. */
    public static final String UNSUPPORTED = "unsupported";
    /** כל בעיה אחרת: האתר לא ענה, או שהחיבור נקטע. */
    public static final String IO = "io";

    public final String code;

    public BridgeException(String code, String message) {
        super(message);
        this.code = code;
    }
}
