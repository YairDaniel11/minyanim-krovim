package com.meir.minyanimkrovim;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * טעינת גרפי ההליכה האופליין מ-assets/walkgraph/*.bin.gz (קובץ לכל אזור) עם cache בזיכרון.
 * כשיתווספו אזורים נוספים (ערים/כל הארץ) - פשוט מוסיפים קבצים לתיקייה; {@link #forPoints} בוחר את האזור שמכסה את
 * שתי הנקודות. לא נקרא מחוט הממשק (הטעינה כוללת פענוח gzip) - לקרוא מחוט רקע.
 */
final class WalkGraphStore {

    private WalkGraphStore() { }

    private static final String DIR = "walkgraph";
    private static final List<WalkGraph> loaded = new ArrayList<WalkGraph>();
    private static boolean allLoaded;

    /** כל האזורים הזמינים (נטענים פעם אחת). IOException אם קובץ פגום. */
    static synchronized List<WalkGraph> all(Context c) throws IOException {
        if (!allLoaded) {
            String[] files = c.getAssets().list(DIR);
            if (files != null) {
                for (String f : files) {
                    if (!f.endsWith(".bin.gz")) continue;
                    InputStream in = c.getAssets().open(DIR + "/" + f);
                    try {
                        loaded.add(WalkGraph.load(in));
                    } finally {
                        try { in.close(); } catch (IOException ignored) { }
                    }
                }
            }
            allLoaded = true;
        }
        return loaded;
    }

    /** הגרף שמכסה את שתי הנקודות, או null (אזור שאינו נתמך - ההוראות יגיעו מהרשת). */
    static WalkGraph forPoints(Context c, double lat1, double lon1, double lat2, double lon2) throws IOException {
        for (WalkGraph g : all(c)) {
            if (g.contains(lat1, lon1) && g.contains(lat2, lon2)) return g;
        }
        return null;
    }
}
