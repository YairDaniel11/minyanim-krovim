package com.meir.minyanimkrovim;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * גרפי ההליכה האופליין מ-assets/walkgraph/*.wg (קובץ לכל אזור: ערים וגם אריחי כל הארץ).
 * בהפעלה הראשונה נקראות רק כותרות הקבצים (גבולות האזור) - הגרף עצמו נטען רק כשצריך, ומוחזקים בזיכרון עד שניים
 * (כדי שלא לצרוך זיכרון בטלפונים ישנים). כשכמה גרפים מכסים את אותן נקודות נבחר הקטן ביותר (עיר ולא אריח).
 * לא נקרא מחוט הממשק (קריאה ופענוח gzip) - לקרוא מחוט רקע.
 */
final class WalkGraphStore {

    private WalkGraphStore() { }

    private static final String DIR = "walkgraph";
    private static final int CACHE = 2;

    private static final class Entry {
        final String file;
        final double minLat, minLon, maxLat, maxLon;
        WalkGraph graph;   // null עד הטעינה
        Entry(String file, double[] b) {
            this.file = file;
            minLat = b[0]; minLon = b[1]; maxLat = b[2]; maxLon = b[3];
        }
        boolean contains(double lat, double lon) {
            return lat >= minLat && lat <= maxLat && lon >= minLon && lon <= maxLon;
        }
        double area() { return (maxLat - minLat) * (maxLon - minLon); }
    }

    private static final List<Entry> entries = new ArrayList<Entry>();
    private static final List<Entry> loadedOrder = new ArrayList<Entry>();
    private static boolean indexed;

    /** קורא את כותרות כל הקבצים (פעם אחת). */
    private static void index(Context c) throws IOException {
        if (indexed) return;
        String[] files = c.getAssets().list(DIR);
        if (files != null) {
            for (String f : files) {
                if (!f.endsWith(".wg")) continue;
                InputStream in = c.getAssets().open(DIR + "/" + f);
                try {
                    entries.add(new Entry(f, WalkGraph.readBounds(in)));
                } finally {
                    try { in.close(); } catch (IOException ignored) { }
                }
            }
        }
        indexed = true;
    }

    private static WalkGraph graphOf(Context c, Entry e) throws IOException {
        if (e.graph == null) {
            InputStream in = c.getAssets().open(DIR + "/" + e.file);
            try {
                e.graph = WalkGraph.load(in);
            } finally {
                try { in.close(); } catch (IOException ignored) { }
            }
        }
        loadedOrder.remove(e);
        loadedOrder.add(e);
        while (loadedOrder.size() > CACHE) loadedOrder.remove(0).graph = null;
        return e.graph;
    }

    /** הגרף ההדוק ביותר שמכסה את הנקודה, או null. IOException אם קובץ פגום. */
    static synchronized WalkGraph forPoint(Context c, double lat, double lon) throws IOException {
        return forPoints(c, lat, lon, lat, lon);
    }

    /** הגרף ההדוק ביותר שמכסה את שתי הנקודות, או null (אזור שאינו נתמך - ההוראות יגיעו מהרשת). */
    static synchronized WalkGraph forPoints(Context c, double lat1, double lon1, double lat2, double lon2)
            throws IOException {
        index(c);
        Entry best = null;
        for (Entry e : entries) {
            if (e.contains(lat1, lon1) && e.contains(lat2, lon2) && (best == null || e.area() < best.area())) {
                best = e;
            }
        }
        return best == null ? null : graphOf(c, best);
    }
}
