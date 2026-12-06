# -*- coding: utf-8 -*-
"""
בונה גרף הליכה אופליין לאזור (כרגע: בני ברק) מנתוני OpenStreetMap (ODbL) ושומר ב-
app/src/main/assets/walkgraph/<region>.wg  (פורמט ב-walkgraph_common.py).

שימוש:
  python build_walk_graph.py                       # בני ברק, משיכה מ-Overpass (בקשה קטנה אחת)
  python build_walk_graph.py --osm cache.json      # שימוש בקובץ Overpass JSON שכבר נשמר
  python build_walk_graph.py --region ramatgan --bbox 32.05,34.80,32.10,34.84   # אזור נוסף בעתיד

לא מורידים PBF של הארץ. אחרי ההרצה: tools/test_walk_graph.py לאימות מסלול.
"""
import argparse
import json
import math
import os
import random
import sys
import time
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from addrdb_common import hav  # noqa: E402
import walkgraph_common as wc  # noqa: E402

UNIT = wc.UNIT
# בני ברק (32.065,34.815,32.110,34.850) + שוליים קטנים
DEFAULT_BBOX = (32.060, 34.810, 32.115, 34.855)
OVERPASS = ['https://overpass-api.de/api/interpreter',
            'https://overpass.kumi.systems/api/interpreter',
            'https://lz4.overpass-api.de/api/interpreter',
            'https://overpass.private.coffee/api/interpreter']

HIGHWAYS = {
    'footway': 0, 'pedestrian': 0, 'path': 0, 'steps': 0, 'track': 0, 'cycleway': 0, 'corridor': 0,
    'living_street': 1, 'residential': 1, 'service': 1, 'unclassified': 1,
    'tertiary': 2, 'tertiary_link': 2,
    'secondary': 3, 'secondary_link': 3,
    'primary': 4, 'primary_link': 4, 'trunk': 4, 'trunk_link': 4,
}
# הערה: בכוונה אין motorway/motorway_link


def query(bbox):
    s, w, n, e = bbox
    hw = '|'.join(sorted(HIGHWAYS))
    return ('[out:json][timeout:120];\n'
            '(way["highway"~"^(%s)$"](%.4f,%.4f,%.4f,%.4f););\n'
            '(._;>;);\nout body;' % (hw, s, w, n, e))


def fetch(bbox, cache):
    q = query(bbox)
    last = None
    start = random.randrange(len(OVERPASS))
    for attempt in range(8):
        url = OVERPASS[(start + attempt) % len(OVERPASS)]
        try:
            req = urllib.request.Request(url, data=urllib.parse.urlencode({'data': q}).encode(),
                                         headers={'User-Agent': 'MinyanimKrovim-walkgraph-build/1.0'})
            with urllib.request.urlopen(req, timeout=180) as r:
                raw = r.read()
            d = json.loads(raw.decode('utf-8'))
            if 'elements' not in d:
                raise ValueError('no elements: %s' % raw[:200])
            if cache:
                with open(cache, 'wb') as f:
                    f.write(raw)
            return d
        except Exception as ex:  # noqa
            last = ex
            print('Overpass %s failed: %s' % (url, ex), file=sys.stderr)
            time.sleep(5 + attempt * 5)
    raise SystemExit('Overpass failed: %s' % last)


def usable(tags):
    hw = tags.get('highway')
    if hw not in HIGHWAYS:
        return False
    if tags.get('area') == 'yes':
        return False
    if tags.get('service') == 'parking_aisle':
        return False
    if tags.get('highway') in ('proposed', 'construction'):
        return False
    foot = tags.get('foot')
    if foot in ('no', 'private'):
        return False
    acc = tags.get('access')
    if acc in ('no', 'private') and foot not in ('yes', 'designated', 'permissive'):
        return False
    if tags.get('indoor') == 'yes':
        return False
    return True


def way_name(tags):
    return (tags.get('name:he') or tags.get('name') or '').strip()


def way_flags(tags):
    fl = HIGHWAYS[tags['highway']] << wc.CLS_SHIFT
    if tags['highway'] == 'steps':
        fl |= wc.F_STEPS
    if tags.get('footway') == 'crossing' or tags.get('cycleway') == 'crossing' or \
            (tags.get('highway') in ('footway', 'path', 'cycleway') and tags.get('crossing')):
        fl |= wc.F_CROSS
    return fl


def simplify(pts, tol_m):
    """Douglas-Peucker (איטרטיבי) על רשימת (lat,lon) ביחידות 1e-5."""
    if len(pts) <= 2:
        return pts
    coslat = math.cos(pts[0][0] * UNIT * math.pi / 180)

    def xy(p):
        return (p[1] * UNIT * coslat * 111320.0, p[0] * UNIT * 111320.0)

    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        i, j = stack.pop()
        ax, ay = xy(pts[i])
        bx, by = xy(pts[j])
        dx, dy = bx - ax, by - ay
        L = dx * dx + dy * dy
        md, mk = -1.0, -1
        for k in range(i + 1, j):
            px, py = xy(pts[k])
            if L == 0:
                d = math.hypot(px - ax, py - ay)
            else:
                t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / L))
                d = math.hypot(px - ax - t * dx, py - ay - t * dy)
            if d > md:
                md, mk = d, k
        if md > tol_m:
            keep[mk] = True
            stack.append((i, mk))
            stack.append((mk, j))
    return [p for p, k in zip(pts, keep) if k]


def build(osm, bbox, min_comp=0):
    """min_comp=0: רק הרכיב הקשיר הגדול ביותר (ערים); אחרת - כל רכיב עם לפחות min_comp צמתים (אריחי הארץ)."""
    nodes = {}
    ways = []
    for el in osm['elements']:
        if el['type'] == 'node':
            nodes[el['id']] = (int(round(el['lat'] / UNIT)), int(round(el['lon'] / UNIT)))
        elif el['type'] == 'way' and usable(el.get('tags', {})):
            ways.append(el)
    print('OSM: %d nodes, %d usable ways' % (len(nodes), len(ways)))

    # ספירת שימושים לכל צומת: כמה פעמים הוא מופיע + האם קצה דרך
    use = {}
    for w in ways:
        ids = [n for n in w['nodes'] if n in nodes]
        for k, n in enumerate(ids):
            c = use.get(n, 0) + (2 if 0 < k < len(ids) - 1 else 1)
            use[n] = c
    # צומת "אמיתי" בשלב ראשון: שימוש != 2 (קצה בודד, או חיבור של 3+ קצוות); כל דרך נחתכת בהם
    raw_edges = []  # (nodeA, nodeB, [pts...], name, flags)
    for w in ways:
        ids = [n for n in w['nodes'] if n in nodes]
        if len(ids) < 2:
            continue
        tags = w['tags']
        name, fl = way_name(tags), way_flags(tags)
        start = 0
        for k in range(1, len(ids)):
            if k == len(ids) - 1 or use[ids[k]] != 2:
                chain = [nodes[n] for n in ids[start:k + 1]]
                if ids[start] != ids[k] or len(chain) > 2:
                    raw_edges.append([ids[start], ids[k], chain, name, fl])
                start = k
    # שלב 2: צמצום צמתי דרגה 2 בין קשתות עם אותם מאפיינים (חיבורי דרכים עוקבות)
    adj = {}
    for i, e in enumerate(raw_edges):
        adj.setdefault(e[0], []).append(i)
        adj.setdefault(e[1], []).append(i)
    removed = set()
    for n, lst in list(adj.items()):
        lst = [i for i in lst if i not in removed]
        if len(lst) != 2 or lst[0] == lst[1]:
            continue
        e1, e2 = raw_edges[lst[0]], raw_edges[lst[1]]
        if e1[3] != e2[3] or e1[4] != e2[4]:
            continue
        # סידור שני הקטעים כך ש-e1 מסתיים ב-n ו-e2 מתחיל ב-n
        if e1[1] != n:
            if e1[0] == n:
                e1[0], e1[1], e1[2] = e1[1], e1[0], e1[2][::-1]
            else:
                continue
        if e2[0] != n:
            if e2[1] == n:
                e2[0], e2[1], e2[2] = e2[1], e2[0], e2[2][::-1]
            else:
                continue
        if e1[0] == e2[1] and e1[0] == n:
            continue
        e1[1] = e2[1]
        e1[2] = e1[2] + e2[2][1:]
        removed.add(lst[1])
        # עדכון adj של הקצה השני
        adj[e1[1]] = [lst[0] if x == lst[1] else x for x in adj[e1[1]]]
        adj[n] = []
    raw_edges = [e for i, e in enumerate(raw_edges) if i not in removed]

    # אינדוקס צמתים, אורכים, פישוט
    index = {}
    glist = []
    edges = []
    for a, b, pts, name, fl in raw_edges:
        if a == b and len(pts) < 4:
            continue
        for n in (a, b):
            if n not in index:
                index[n] = len(glist)
                glist.append(nodes[n])
        length = sum(hav(pts[k][0] * UNIT, pts[k][1] * UNIT, pts[k + 1][0] * UNIT, pts[k + 1][1] * UNIT)
                     for k in range(len(pts) - 1))
        if length <= 0:
            continue
        mid = simplify(pts, 2.0)[1:-1]
        edges.append({'a': index[a], 'b': index[b], 'len_dm': max(1, int(round(length * 10))),
                      'name': name, 'flags': fl, 'shape': mid})
    print('Graph before component filter: %d nodes, %d edges' % (len(glist), len(edges)))

    # הרכיב הקשיר הגדול (union-find)
    par = list(range(len(glist)))

    def find(x):
        while par[x] != x:
            par[x] = par[par[x]]
            x = par[x]
        return x
    for e in edges:
        ra, rb = find(e['a']), find(e['b'])
        if ra != rb:
            par[ra] = rb
    sizes = {}
    for i in range(len(glist)):
        sizes[find(i)] = sizes.get(find(i), 0) + 1
    if not sizes:
        return [], []
    big = max(sizes, key=sizes.get)
    if min_comp > 0:
        keep = [i for i in range(len(glist)) if sizes[find(i)] >= min_comp or find(i) == big]
    else:
        keep = [i for i in range(len(glist)) if find(i) == big]
    # מיון הצמתים לפי lat (דחיסה טובה יותר), מיפוי מחדש
    keep.sort(key=lambda i: (glist[i][0], glist[i][1]))
    remap = {old: new for new, old in enumerate(keep)}
    nodes_out = [glist[i] for i in keep]
    edges_out = []
    for e in edges:
        if e['a'] in remap and e['b'] in remap:
            e = dict(e)
            e['a'], e['b'] = remap[e['a']], remap[e['b']]
            edges_out.append(e)
    print('Kept components: %d nodes, %d edges' % (len(nodes_out), len(edges_out)))
    return nodes_out, edges_out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--region', default='bneibrak')
    ap.add_argument('--bbox', default=None, help='south,west,north,east')
    ap.add_argument('--osm', default=None, help='קובץ Overpass JSON קיים (במקום משיכה)')
    ap.add_argument('--save-osm', default=None, help='לשמור את תשובת Overpass לקובץ')
    ap.add_argument('--out', default=os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'walkgraph'))
    a = ap.parse_args()
    bbox = tuple(float(x) for x in a.bbox.split(',')) if a.bbox else DEFAULT_BBOX
    if a.osm:
        with open(a.osm, 'rb') as f:
            osm = json.loads(f.read().decode('utf-8'))
    else:
        osm = fetch(bbox, a.save_osm)
    nodes, edges = build(osm, bbox)
    os.makedirs(a.out, exist_ok=True)
    path = os.path.join(a.out, a.region + '.wg')
    bb = [int(round(v / UNIT)) for v in (bbox[0], bbox[1], bbox[2], bbox[3])]
    raw = wc.write_graph(path, a.region, bb, nodes, edges)
    print('wrote %s: %d bytes gz (%d raw), %d nodes, %d edges' % (
        path, os.path.getsize(path), len(raw), len(nodes), len(edges)))


if __name__ == '__main__':
    main()
