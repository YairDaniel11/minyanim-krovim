# -*- coding: utf-8 -*-
"""
בונה גרפי הליכה אופליין לכל הארץ, כאריחים (קובץ .wg לכל אריח) מנתוני OpenStreetMap (ODbL) דרך Overpass.
האריחים חופפים מעט (ברירת מחדל 0.02 מעלה, כ-2 ק"מ) כדי שמסלול קצר ליד תפר בין אריחים עדיין ימצא אריח אחד שמכסה אותו.
אריחים שאין בהם דרכים (ים, מדבר ריק, מדינות שכנות) מדולגים. שימוש חוזר: אריח שכבר נבנה - מדולג (אפשר להפסיק ולהמשיך).

שימוש:
  python build_walk_country.py                 # כל הארץ
  python build_walk_country.py --only 12_3     # אריח אחד (לבדיקה)
  python build_walk_country.py --dry-run       # רשימת האריחים בלבד

הערה: הגרפים של הערים (bneibrak, jerusalem...) נשארים; באפליקציה נבחר הגרף הקטן ביותר שמכסה את שתי הנקודות.
"""
import argparse
import os
import sys
import time
import threading
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_walk_graph as bg  # noqa: E402
import walkgraph_common as wc  # noqa: E402

# גבולות הארץ (כולל יהודה ושומרון והגולן) - מעט רחבים, האריחים הזרים מסוננים ע"י mask()
S0, W0, N1, E1 = 29.40, 34.20, 33.40, 35.90


def mask(lat):
    """טווח אורך (מערב, מזרח) משוער של הארץ בקו רוחב נתון - להשמטת אריחים שכולם מחוץ לארץ."""
    if lat < 30.0:
        lo, hi = 34.75, 35.10
    elif lat < 30.6:
        lo, hi = 34.60, 35.30
    elif lat < 31.0:
        lo, hi = 34.40, 35.50
    elif lat < 31.6:
        lo, hi = 34.20, 35.60
    elif lat < 32.7:
        lo, hi = 34.20, 35.62
    elif lat < 33.05:
        lo, hi = 34.85, 35.90
    else:
        lo, hi = 35.05, 35.90
    return lo, hi


def tiles(step, overlap):
    r = 0
    lat = S0
    while lat < N1 - 1e-9:
        c = 0
        lon = W0
        while lon < E1 - 1e-9:
            s, n = lat, min(lat + step, N1)
            w, e = lon, min(lon + step, E1)
            # האריח מעניין אם הוא נחתך עם הטווח של אחד מקווי הרוחב שבו
            lo = min(mask(s)[0], mask(n)[0])
            hi = max(mask(s)[1], mask(n)[1])
            if e > lo and w < hi:
                yield '%d_%d' % (r, c), (s - overlap, w - overlap, n + overlap, e + overlap)
            lon += step
            c += 1
        lat += step
        r += 1


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--step', type=float, default=0.20)
    ap.add_argument('--overlap', type=float, default=0.02)
    ap.add_argument('--min-comp', type=int, default=40, help='גודל רכיב קשיר מינימלי (צמתים) שנשמר')
    ap.add_argument('--workers', type=int, default=3)
    ap.add_argument('--only', default=None)
    ap.add_argument('--dry-run', action='store_true')
    ap.add_argument('--pause', type=float, default=4.0, help='שניות בין בקשות Overpass')
    ap.add_argument('--out', default=os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'walkgraph'))
    a = ap.parse_args()
    todo = [(k, b) for k, b in tiles(a.step, a.overlap) if not a.only or k == a.only]
    print('%d tiles' % len(todo))
    if a.dry_run:
        for k, b in todo:
            print(k, b)
        return
    os.makedirs(a.out, exist_ok=True)
    lock = threading.Lock()
    state = {'total': 0, 'done': 0}

    def work(item):
        i, (key, bbox) = item
        path = os.path.join(a.out, 'il_%s.wg' % key)
        if os.path.exists(path):
            with lock:
                state['total'] += os.path.getsize(path)
            return
        try:
            osm = bg.fetch(bbox, None)
        except SystemExit as ex:
            print('[%s] FAILED: %s' % (key, ex), flush=True)
            return
        nodes, edges = bg.build(osm, bbox, a.min_comp)
        del osm
        if len(edges) < 10:
            print('[%d/%d] %s empty tile, skipped' % (i + 1, len(todo), key), flush=True)
        else:
            bb = [int(round(v / wc.UNIT)) for v in bbox]
            wc.write_graph(path, 'il_' + key, bb, nodes, edges)
            with lock:
                state['total'] += os.path.getsize(path)
                print('[%d/%d] %s wrote %d bytes; total %.1f MB' % (
                    i + 1, len(todo), key, os.path.getsize(path), state['total'] / 1e6), flush=True)
        time.sleep(a.pause)

    with ThreadPoolExecutor(max_workers=a.workers) as ex:
        list(ex.map(work, list(enumerate(todo))))
    missing = [k for k, _ in todo if not os.path.exists(os.path.join(a.out, 'il_%s.wg' % k))]
    print('DONE total %.1f MB' % (state['total'] / 1e6) if not missing else 'INCOMPLETE %s' % missing)


if __name__ == '__main__':
    main()
