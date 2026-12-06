# -*- coding: utf-8 -*-
"""
בונה את אריחי גרף ההליכה של כל הארץ מקובץ PBF מקומי (Geofabrik: israel-and-palestine) - בלי Overpass.
אותם אריחים ואותו פורמט כמו build_walk_country.py (שם הקובץ il_<שורה>_<עמודה>.wg), ואותה פונקציית build().

דרישות: venv עם osmium (pip install osmium).
שימוש:
  python build_walk_pbf.py --pbf il.osm.pbf [--only 13_2] [--force]
"""
import argparse
import os
import sys
from array import array

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import osmium  # noqa: E402
import build_walk_graph as bg  # noqa: E402
import build_walk_country as bc  # noqa: E402
import walkgraph_common as wc  # noqa: E402


class Collector(osmium.SimpleHandler):
    """אוסף את כל הדרכים השמישות: תגיות רלוונטיות + מזהי צמתים + קואורדינטות (ללא אינדקס צמתים נפרד)."""

    def __init__(self):
        super().__init__()
        self.ways = []  # (tags dict, array ids, array lat, array lon)

    def way(self, w):
        hw = w.tags.get('highway')
        if hw is None or hw not in bg.HIGHWAYS:
            return
        tags = {k: w.tags.get(k) for k in ('highway', 'area', 'service', 'foot', 'access', 'indoor', 'footway',
                                            'cycleway', 'crossing', 'name', 'name:he') if w.tags.get(k) is not None}
        if not bg.usable(tags):
            return
        ids, la, lo = array('q'), array('d'), array('d')
        for n in w.nodes:
            if not n.location.valid():
                continue
            ids.append(n.ref)
            la.append(n.lat)
            lo.append(n.lon)
        if len(ids) >= 2:
            self.ways.append((tags, ids, la, lo, min(la), max(la), min(lo), max(lo)))


def tile_osm(ways, bbox):
    """בונה מבנה בסגנון Overpass לאריח: כל דרך שיש לה צומת בתוך התיבה (כולל כל צמתיה, כמו '>' ב-Overpass)."""
    s, w, n, e = bbox
    els = []
    seen = set()
    wid = 0
    for tags, ids, la, lo, wmin, wmax, omin, omax in ways:
        if wmax < s or wmin > n or omax < w or omin > e:
            continue
        inside = False
        for i in range(len(ids)):
            if s <= la[i] <= n and w <= lo[i] <= e:
                inside = True
                break
        if not inside:
            continue
        wid += 1
        els.append({'type': 'way', 'id': wid, 'tags': tags, 'nodes': list(ids)})
        for i in range(len(ids)):
            if ids[i] not in seen:
                seen.add(ids[i])
                els.append({'type': 'node', 'id': ids[i], 'lat': la[i], 'lon': lo[i]})
    return {'elements': els}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--pbf', required=True)
    ap.add_argument('--step', type=float, default=0.20)
    ap.add_argument('--overlap', type=float, default=0.02)
    ap.add_argument('--min-comp', type=int, default=40)
    ap.add_argument('--only', default=None)
    ap.add_argument('--force', action='store_true', help='לבנות מחדש גם אריחים קיימים')
    ap.add_argument('--out', default=os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'walkgraph'))
    a = ap.parse_args()
    todo = [(k, b) for k, b in bc.tiles(a.step, a.overlap) if not a.only or k == a.only]
    print('%d tiles; reading %s ...' % (len(todo), a.pbf), flush=True)
    col = Collector()
    col.apply_file(a.pbf, locations=True)
    print('usable ways: %d' % len(col.ways), flush=True)
    os.makedirs(a.out, exist_ok=True)
    total = 0
    for i, (key, bbox) in enumerate(todo):
        path = os.path.join(a.out, 'il_%s.wg' % key)
        if os.path.exists(path) and not a.force:
            total += os.path.getsize(path)
            continue
        osm = tile_osm(col.ways, bbox)
        if len(osm['elements']) < 20:
            print('[%d/%d] %s empty' % (i + 1, len(todo), key), flush=True)
            continue
        nodes, edges = bg.build(osm, bbox, a.min_comp)
        del osm
        if len(edges) < 10:
            print('[%d/%d] %s empty' % (i + 1, len(todo), key), flush=True)
            continue
        bb = [int(round(v / wc.UNIT)) for v in bbox]
        wc.write_graph(path, 'il_' + key, bb, nodes, edges)
        total += os.path.getsize(path)
        print('[%d/%d] %s %d bytes; total %.1f MB' % (i + 1, len(todo), key, os.path.getsize(path), total / 1e6),
              flush=True)
    print('DONE total %.1f MB' % (total / 1e6))


if __name__ == '__main__':
    main()
