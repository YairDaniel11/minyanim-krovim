# -*- coding: utf-8 -*-
"""
בדיקת גרף ההליכה: A* ייחוס על אותו קובץ ש-WalkGraph.java קורא, מסלול אמיתי + הוראות + בדיקת אופטימליות מול Dijkstra.
  python tools/test_walk_graph.py                      # מסלול רבי עקיבא 17 -> בית הכנסת ברחוב 600
  python tools/test_walk_graph.py --make-fixture       # יוצר src/test/resources/walkgraph/test.bin.gz (תת-גרף קטן לבדיקות JUnit)
"""
import argparse
import heapq
import math
import os
import random
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import walkgraph_common as wc  # noqa: E402
from addrdb_common import hav  # noqa: E402

ROOT = os.path.join(HERE, '..')
GRAPH = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'walkgraph', 'bneibrak.bin.gz')
FIXTURE = os.path.join(ROOT, 'app', 'src', 'test', 'resources', 'walkgraph', 'test.bin.gz')

ORIGIN = (32.08982, 34.82633)   # רבי עקיבא 17, בני ברק
DEST = (32.10489, 34.84436)     # בית הכנסת ברחוב 600


def dijkstra_nodes(g, src):
    """Dijkstra רגיל על צמתי הגרף (בלי היוריסטיקה) - משקלים בעשירית מטר, כמו wc.edge_weight."""
    n = len(g['nodes'])
    adj = [[] for _ in range(n)]
    for e in g['edges']:
        w = wc.edge_weight(e)
        adj[e['a']].append((e['b'], w))
        adj[e['b']].append((e['a'], w))
    dist = [float('inf')] * n
    dist[src] = 0
    pq = [(0, src)]
    while pq:
        d, u = heapq.heappop(pq)
        if d > dist[u]:
            continue
        for v, w in adj[u]:
            if d + w < dist[v]:
                dist[v] = d + w
                heapq.heappush(pq, (d + w, v))
    return dist


def seg_weight(seg):
    """משקל מקטע (עשיריות מטר) כפי ש-A* חישב."""
    f = seg['flags']
    cls = (f >> wc.CLS_SHIFT) & 7
    k = 1.4 if f & wc.F_STEPS else (1.15 if cls >= 4 else 1.0)
    return seg['len_m'] * 10 * k


def total_len(segs):
    return sum(s['len_m'] for s in segs)


def make_fixture(g, center, radius_m):
    nodes = g['nodes']
    keep = set(i for i, (la, lo) in enumerate(nodes)
               if hav(la * wc.UNIT, lo * wc.UNIT, center[0], center[1]) <= radius_m)
    edges = [e for e in g['edges'] if e['a'] in keep and e['b'] in keep]
    # הרכיב הקשיר הגדול
    par = {}

    def find(x):
        par.setdefault(x, x)
        while par[x] != x:
            par[x] = par[par[x]]
            x = par[x]
        return x
    for e in edges:
        par[find(e['a'])] = find(e['b'])
    cnt = {}
    for e in edges:
        cnt[find(e['a'])] = cnt.get(find(e['a']), 0) + 1
    big = max(cnt, key=cnt.get)
    edges = [e for e in edges if find(e['a']) == big]
    used = sorted(set([e['a'] for e in edges] + [e['b'] for e in edges]), key=lambda i: nodes[i])
    remap = {o: n for n, o in enumerate(used)}
    nn = [nodes[i] for i in used]
    ee = []
    for e in edges:
        e = dict(e)
        e['a'], e['b'] = remap[e['a']], remap[e['b']]
        ee.append(e)
    la0, lo0 = center
    r_deg = radius_m / 111320.0
    bb = [int(round((la0 - r_deg) / wc.UNIT)), int(round((lo0 - r_deg / math.cos(la0 * math.pi / 180)) / wc.UNIT)),
          int(round((la0 + r_deg) / wc.UNIT)), int(round((lo0 + r_deg / math.cos(la0 * math.pi / 180)) / wc.UNIT))]
    os.makedirs(os.path.dirname(FIXTURE), exist_ok=True)
    wc.write_graph(FIXTURE, 'test', bb, nn, ee)
    print('fixture: %s %d bytes, %d nodes, %d edges' % (FIXTURE, os.path.getsize(FIXTURE), len(nn), len(ee)))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--graph', default=GRAPH)
    ap.add_argument('--make-fixture', action='store_true')
    a = ap.parse_args()
    g = wc.read_graph(a.graph)
    print('graph: %s, %d nodes, %d edges, bbox=%s' % (g['region'], len(g['nodes']), len(g['edges']), g['bbox']))
    if a.make_fixture:
        make_fixture(g, (32.0900, 34.8270), 500)
        return
    o = wc.snap(g, *ORIGIN)
    d = wc.snap(g, *DEST)
    print('snap origin: %.1f m, dest: %.1f m' % (o[4], d[4]))
    segs = wc.route(g, o, d)
    tot = total_len(segs)
    air = hav(ORIGIN[0], ORIGIN[1], DEST[0], DEST[1])
    print('ROUTE: %.0f m (aerial %.0f m, ratio %.2f), %d segments' % (tot, air, tot / air, len(segs)))
    for i, line in enumerate(wc.instructions(segs), 1):
        print('%2d. %s' % (i, line))
    # אימות אופטימליות: A* (עם צמתים וירטואליים) מול Dijkstra רגיל, על 40 זוגות צמתים אקראיים
    random.seed(7)
    nodes = g['nodes']
    worst = 0.0
    for _ in range(40):
        i, j = random.randrange(len(nodes)), random.randrange(len(nodes))
        s1 = wc.snap(g, nodes[i][0] * wc.UNIT, nodes[i][1] * wc.UNIT)
        s2 = wc.snap(g, nodes[j][0] * wc.UNIT, nodes[j][1] * wc.UNIT)
        r = wc.route(g, s1, s2)
        assert r is not None, (i, j)
        ref = dijkstra_nodes(g, i)[j]
        got = sum(seg_weight(x) for x in r)
        # ההצמדה לקשת שכנה בקצה יכולה לשנות את התוצאה בכמה עשיריות מטר; סטייה יחסית קטנה
        worst = max(worst, abs(got - ref) / max(ref, 1.0))
    print('A* vs Dijkstra on 40 random node pairs: worst relative diff = %.4f' % worst)
    assert worst < 0.02


if __name__ == '__main__':
    main()
