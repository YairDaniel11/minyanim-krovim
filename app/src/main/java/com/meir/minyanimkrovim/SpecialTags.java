package com.meir.minyanimkrovim;

/**
 * תגיות "מניין מיוחד" לפי הערת המניין (MinyanEntry.note - טקסט חופשי).
 *
 * נבחרו לפי ניתוח הנתונים הארציים (14,581 הערות, 4,567 ייחודיות): רוב ההערות הן
 * תיאור מיקום ("בית המדרש", "עזרת נשים", "שטיבל" - ~70%) ולכן אינן תגיות.
 * תגיות עם תוכן הלכתי/זמן, לפי שכיחות: הנץ (~183), מנחה גדולה (~102), ותיקין (~82),
 * סליחות (~38), פלג (~30), חצות (~30). "שיעור" (140) הוא בעיקר "חדר שיעורים" - לא נבחר;
 * "מוקדם" (22) דו-משמעי - לא נבחר.
 */
public class SpecialTags {

    public static final String VATIKIN = "vatikin";
    public static final String SELICHOT = "selichot";
    public static final String NETZ = "netz";
    public static final String MINCHA_GEDOLA = "mincha_gedola";
    public static final String PLAG = "plag";
    public static final String CHATZOT = "chatzot";

    /**
     * מפתח התג (אחד מהקבועים למעלה) או null. טהור - ללא Android.
     * הסדר קובע עדיפות כשיש כמה (ותיקין > סליחות > הנץ > מנחה גדולה > פלג > חצות).
     */
    public static String tagKey(String note, String prayerType) {
        if (note == null || note.length() == 0) return null;
        boolean shacharit = "shacharit".equals(prayerType);
        boolean mincha = "mincha".equals(prayerType);
        boolean arvit = "arvit".equals(prayerType);
        if (shacharit && note.contains("ותיקין")) return VATIKIN; // כולל כותיקין/כוותיקין
        if (shacharit && note.contains("סליחות")) return SELICHOT;
        if (shacharit && note.contains("הנץ")) return NETZ;
        if (mincha && note.contains("מנחה גדולה")) return MINCHA_GEDOLA;
        if ((mincha || arvit) && note.contains("פלג")) return PLAG;
        if (note.contains("חצות")) return CHATZOT;
        return null;
    }

    public static String tagKey(MinyanEntry e) {
        return e == null ? null : tagKey(e.note, e.prayerType);
    }

    /** תווית תצוגה בעברית (R.string.data_tag_*) או null. */
    public static String tagLabel(android.content.Context ctx, MinyanEntry e) {
        String k = tagKey(e);
        if (k == null) return null;
        if (VATIKIN.equals(k)) return ctx.getString(R.string.data_tag_vatikin);
        if (SELICHOT.equals(k)) return ctx.getString(R.string.data_tag_selichot);
        if (NETZ.equals(k)) return ctx.getString(R.string.data_tag_netz);
        if (MINCHA_GEDOLA.equals(k)) return ctx.getString(R.string.data_tag_mincha_gedola);
        if (PLAG.equals(k)) return ctx.getString(R.string.data_tag_plag);
        return ctx.getString(R.string.data_tag_chatzot);
    }
}
