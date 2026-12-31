package com.btbridge.link;

import org.json.JSONObject;

/** The state of the connection, at one moment. */
public final class BridgeState {
    /** עוד לא ידוע: מתחברים לגשר בלוטוס. */
    public static final int CONNECTING = 0;
    /** גשר בלוטוס לא מותקן בטלפון. */
    public static final int NOT_INSTALLED = 1;
    /** גשר בלוטוס מותקן, אבל ישן מדי לאפליקציות אחרות. */
    public static final int OLD_BRIDGE = 2;
    /** המשתמש עוד לא אישר את האפליקציה. */
    public static final int NOT_APPROVED = 3;
    /** אין מחשב מחובר. */
    public static final int NO_COMPUTER = 4;
    /** מחשב מחובר, אבל גשר בלוטוס שבו ישן מדי. */
    public static final int OLD_COMPUTER = 5;
    /** אפשר לעבוד. */
    public static final int READY = 6;

    public final int code;
    /** שם המחשב, או ריק. */
    public final String computer;
    /** יש עכשיו גם חיבור וויפי למחשב, ולא רק בלוטוס: אפשר להעביר דברים גדולים. */
    public final boolean wifi;
    /** האפליקציה פועלת ברקע כל עוד מחשב מחובר. */
    public final boolean background;

    BridgeState(int code, String computer, boolean wifi, boolean background) {
        this.code = code;
        this.computer = computer;
        this.wifi = wifi;
        this.background = background;
    }

    static BridgeState of(String json) {
        try {
            JSONObject o = new JSONObject(json);
            return new BridgeState(o.optInt("state"), o.optString("computer"), o.optBoolean("wifi"), o.optBoolean("bg"));
        } catch (Exception e) {
            return new BridgeState(CONNECTING, "", false, false);
        }
    }

    public boolean ready() { return code == READY; }

    /** משפט אחד בשביל המשתמש. */
    public String text() {
        switch (code) {
            case NOT_INSTALLED: return "צריך להתקין את גשר בלוטוס בטלפון";
            case OLD_BRIDGE: return "צריך לעדכן את גשר בלוטוס בטלפון";
            case NOT_APPROVED: return "צריך לאשר את האפליקציה בגשר בלוטוס";
            case NO_COMPUTER: return "אין מחשב מחובר";
            case OLD_COMPUTER: return "צריך לעדכן את גשר בלוטוס במחשב";
            case READY: return computer.length() > 0 ? "מחובר · " + computer : "מחובר";
            default: return "מתחבר…";
        }
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof BridgeState)) return false;
        BridgeState s = (BridgeState) o;
        return s.code == code && s.wifi == wifi && s.background == background && s.computer.equals(computer);
    }

    @Override
    public int hashCode() { return code * 31 + computer.hashCode(); }
}
