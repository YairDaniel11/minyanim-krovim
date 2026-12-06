# -*- coding: utf-8 -*-
"""
קוד משותף לגרף ההליכה האופליין: כתיבה/קריאה של הפורמט הבינארי + A* ייחוס + ניסוח הוראות (ייחוס לבדיקות).
משתמש באותם varint/zigzag כמו addrdb_common.py.

פורמט קובץ walkgraph/<region>.bin.gz (gzip של):
  'W' 'G' ver(1) flags(1)              flags: 0 כרגע (שמור: bit0=רכב)
  str regionName
  zz originLat, zz originLon           (יחידות 1e-5 מעלה ~1.1 מטר)
  zz minLat, zz minLon, zz maxLat, zz maxLon   גבולות האזור המכוסה (ה-bbox שנמשך), מוחלטים
  varint nNodes  { zz dLat, zz dLon }  (הראשון יחסית ל-origin, שאר - לקודם; ממוינים לפי lat)
  varint nNames  { str }               (אינדקס 0 = ללא שם; נשמר כמחרוזת ריקה)
  varint nEdges  {                     (ממוינים לפי a; דו-כיווניים)
      varint dA        a = a_prev + dA
      zz     b - a
      varint lenDm     אורך בעשירית מטר
      varint nameIdx
      varint flags     bit0=מדרגות, bit1=מעבר חצייה, bits2..4 = מחלקת דרך (cls)
      varint nShape    { zz dLat, zz dLon }  נקודות ביניים מ-a אל b (כל אחת יחסית לקודמת; הראשונה לצומת a)
  }
cls: 0=שביל/מדרכה/מדרחוב, 1=רחוב שכונתי/שירות, 2=tertiary, 3=secondary, 4=primary/trunk
"""
import gzip
import heapq
import math

from addrdb_common import Reader, hav, w_str, w_varint, w_zz

UNIT = 1e-5
F_STEPS = 1
F_CROSS = 2
CLS_SHIFT = 2


def write_graph(path, region, bbox, nodes, edges):
    """nodes: [(lat,lon)] ביחידות 1e-5 (int); edges: dict(a,b,len_dm,name,flags,shape[(lat,lon)])
    מחזיר bytes (לפני gzip)."""
    buf = bytearray(b'WG')
    buf.append(1)
    buf.append(0)
    w_str(buf, region)
    olat, olon = nodes[0]
    w_zz(buf, olat)
    w_zz(buf, olon)
    for v in bbox:
        w_zz(buf, v)
    w_varint(buf, len(nodes))
    pl, po = olat, olon
    for la, lo in nodes:
        w_zz(buf, la - pl)
        w_zz(buf, lo - po)
        pl, po = la, lo
    names = ['']
    idx = {'': 0}
    for e in edges:
        n = e['name']
        if n not in idx:
            idx[n] = len(names)
            names.append(n)
    w_varint(buf, len(names))
    for n in names:
        w_str(buf, n)
    edges = sorted(edges, key=lambda e: (e['a'], e['b']))
    w_varint(buf, len(edges))
    pa = 0
    for e in edges:
        w_varint(buf, e['a'] - pa)
        pa = e['a']
        w_zz(buf, e['b'] - e['a'])
        w_varint(buf, e['len_dm'])
        w_varint(buf, idx[e['name']])
        w_varint(buf, e['flags'])
        w_varint(buf, len(e['shape']))
        pl, po = nodes[e['a']]
        for la, lo in e['shape']:
            w_zz(buf, la - pl)
            w_zz(buf, lo - po)
            pl, po = la, lo
    data = bytes(buf)
    with open(path, 'wb') as f:
        # mtime=0: פלט דטרמיניסטי
        f.write(gzip.compress(data, 9, mtime=0))
    return data


def read_graph(path):
    with open(path, 'rb') as f:
        data = gzip.decompress(f.read())
    assert data[:2] == b'WG'
    r = Reader(data, 4)
    g = {'region': r.str()}
    olat, olon = r.zz(), r.zz()
    g['bbox'] = tuple(r.zz() * UNIT for _ in range(4))  # minLat,minLon,maxLat,maxLon
    n = r.varint()
    nodes = []
    la, lo = olat, olon
    for _ in range(n):
        la += r.zz()
        lo += r.zz()
        nodes.append((la, lo))
    names = [r.str() for _ in range(r.varint())]
    edges = []
    a = 0
    for _ in range(r.varint()):
        a += r.varint()
        b = a + r.zz()
        ln = r.varint()
        nm = names[r.varint()]
        fl = r.varint()
        pl, po = nodes[a]
        shape = []
        for _ in range(r.varint()):
            pl += r.zz()
            po += r.zz()
            shape.append((pl, po))
        edges.append({'a': a, 'b': b, 'len_dm': ln, 'name': nm, 'flags': fl, 'shape': shape})
    g['nodes'] = nodes
    g['edges'] = edges
    return g


# ---------------------------------------------------------------- A* ייחוס (מקביל ל-WalkRouter.java)
def edge_weight(e):
    """משקל בעשירית מטר: מדרגות יקרות יותר, כבישים ראשיים מעט יקרים."""
    w = e['len_dm']
    cls = (e['flags'] >> CLS_SHIFT) & 7
    if e['flags'] & F_STEPS:
        return w * 14 // 10
    if cls >= 4:
        return w * 115 // 100
    return w


def pts_of(g, e):
    n = g['nodes']
    return [n[e['a']]] + e['shape'] + [n[e['b']]]


def snap(g, lat, lon, max_m=250.0):
    """הצמדה לקשת הקרובה. מחזיר (edgeIdx, segIdx, t, (la,lo), dist_m) או None."""
    best = None
    coslat = math.cos(lat * math.pi / 180)
    for ei, e in enumerate(g['edges']):
        pts = pts_of(g, e)
        for i in range(len(pts) - 1):
            ax, ay = pts[i][1] * UNIT * coslat, pts[i][0] * UNIT
            bx, by = pts[i + 1][1] * UNIT * coslat, pts[i + 1][0] * UNIT
            px, py = lon * coslat, lat
            dx, dy = bx - ax, by - ay
            L = dx * dx + dy * dy
            t = 0.0 if L == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / L))
            qx, qy = ax + t * dx, ay + t * dy
            d = math.hypot(px - qx, py - qy) * 111320.0
            if best is None or d < best[4]:
                la = pts[i][0] + t * (pts[i + 1][0] - pts[i][0])
                lo = pts[i][1] + t * (pts[i + 1][1] - pts[i][1])
                best = (ei, i, t, (la, lo), d)
    if best and best[4] <= max_m:
        return best
    return None


def route(g, o, d):
    """A* על הגרף עם צמתים וירטואליים. מחזיר רשימת מקטעים:
    [{'name','flags','len_m','pts':[(lat,lon)...]}] או None. o,d - תוצאות snap."""
    nodes = g['nodes']
    edges = g['edges']
    N = len(nodes)
    adj = [[] for _ in range(N + 2)]
    for ei, e in enumerate(edges):
        adj[e['a']].append((e['b'], ei, False))
        adj[e['b']].append((e['a'], ei, True))
    S, T = N, N + 1

    def seg_pts(e, i, t, p, forward_from_a):
        pass

    # אורך מצטבר לאורך הקשת עד נקודת ההצמדה
    def split_costs(snp):
        ei, i, t, p, _ = snp
        e = edges[ei]
        pts = pts_of(g, e)
        before = [pts[j] for j in range(i + 1)] + [p]
        after = [p] + [pts[j] for j in range(i + 1, len(pts))]
        return e, before, after

    def plen(pts):
        return sum(hav(pts[k][0] * UNIT, pts[k][1] * UNIT, pts[k + 1][0] * UNIT, pts[k + 1][1] * UNIT)
                   for k in range(len(pts) - 1))

    extra = {}  # צמתים וירטואליים: id -> [(to, weight_dm, seg)]
    for vid, snp in ((S, o), (T, d)):
        e, before, after = split_costs(snp)
        total = e['len_dm'] / 10.0
        lb, la_ = plen(before), plen(after)
        sc = total / ((lb + la_) or 1)
        for to, part, rev in ((e['a'], before, True), (e['b'], after, False)):
            lenm = (lb if rev else la_) * sc
            w = int(round(lenm * 10 * edge_weight(e) / max(1, e['len_dm'])))
            seg = {'name': e['name'], 'flags': e['flags'], 'len_m': lenm,
                   'pts': list(reversed(part)) if rev else list(part)}
            extra.setdefault(vid, []).append((to, w, seg, rev))
    # אם המוצא והיעד על אותה קשת - ישיר
    direct = None
    if o[0] == d[0]:
        e = edges[o[0]]
        pts = pts_of(g, e)
        def pos(snp):
            return (snp[1], snp[2])
        a_, b_ = (o, d) if pos(o) <= pos(d) else (d, o)
        mid = [a_[3]] + [pts[j] for j in range(a_[1] + 1, b_[1] + 1)] + [b_[3]]
        lm = plen(mid)
        total = plen(pts)
        lm = lm * (e['len_dm'] / 10.0) / (total or 1)
        direct = (int(round(lm * 10 * edge_weight(e) / max(1, e['len_dm']))),
                  {'name': e['name'], 'flags': e['flags'], 'len_m': lm,
                   'pts': mid if a_ is o else list(reversed(mid))})
    # לכל צומת אמיתי שיש לו קשת אל S/T
    into_T = {}
    for to, w, seg, rev in extra.get(T, []):
        sg = dict(seg)
        sg['pts'] = list(reversed(seg['pts']))
        into_T[to] = (w, sg)

    def h(n):
        return hav(nodes[n][0] * UNIT, nodes[n][1] * UNIT, d[3][0] * UNIT, d[3][1] * UNIT) * 10

    dist = {}
    prev = {}
    pq = []
    for to, w, seg, rev in extra.get(S, []):
        if to not in dist or w < dist[to]:
            dist[to] = w
            prev[to] = (None, seg)
            heapq.heappush(pq, (w + h(to), w, to))
    best_total = direct[0] if direct else None
    best_end = None
    done = set()
    while pq:
        f, gcost, u = heapq.heappop(pq)
        if best_total is not None and f >= best_total:
            break
        if u in done:
            continue
        done.add(u)
        if u in into_T:
            tot = gcost + into_T[u][0]
            if best_total is None or tot < best_total:
                best_total = tot
                best_end = u
        for v, ei, rev in adj[u]:
            e = edges[ei]
            w = gcost + edge_weight(e)
            if v not in dist or w < dist[v]:
                dist[v] = w
                pts = pts_of(g, e)
                prev[v] = (u, {'name': e['name'], 'flags': e['flags'], 'len_m': e['len_dm'] / 10.0,
                               'pts': list(reversed(pts)) if rev else pts})
                heapq.heappush(pq, (w + h(v), w, v))
    if direct and (best_end is None or direct[0] <= best_total):
        return [direct[1]]
    if best_end is None:
        return None
    segs = [into_T[best_end][1]]
    u = best_end
    while u is not None:
        p, seg = prev[u]
        segs.append(seg)
        u = p
    segs.reverse()
    return segs


# ---------------------------------------------------------------- הוראות (ייחוס; מקביל ל-WalkInstructions.java)
STRAIGHT_MAX, SLIGHT_MAX, TURN_MAX, SHARP_MAX = 25, 60, 120, 165
BEARING_SPAN_M = 15.0
TINY_UNNAMED_M = 15.0
TURN_TEXT = {'slight_right': 'פנה קלות ימינה', 'right': 'פנה ימינה', 'sharp_right': 'פנה בחדות ימינה',
             'slight_left': 'פנה קלות שמאלה', 'left': 'פנה שמאלה', 'sharp_left': 'פנה בחדות שמאלה',
             'uturn': 'פנה פרסה'}


def bearing(p, q):
    la1, la2 = p[0] * math.pi / 180, q[0] * math.pi / 180
    dl = (q[1] - p[1]) * math.pi / 180
    y = math.sin(dl) * math.cos(la2)
    x = math.cos(la1) * math.sin(la2) - math.sin(la1) * math.cos(la2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360) % 360


def _hv(p, q):
    return hav(p[0], p[1], q[0], q[1])


def edge_bearing(pts, at_end):
    """pts במעלות. כיוון בתחילת/סוף הקבוצה, נמדד על פני ~15 מטר מהקצה."""
    n = len(pts)
    if n < 2:
        return 0.0
    acc = 0.0
    if at_end:
        q = pts[-1]
        for k in range(n - 2, -1, -1):
            acc += _hv(pts[k], pts[k + 1])
            if acc >= BEARING_SPAN_M or k == 0:
                return bearing(pts[k], q)
    else:
        q = pts[0]
        for k in range(1, n):
            acc += _hv(pts[k - 1], pts[k])
            if acc >= BEARING_SPAN_M or k == n - 1:
                return bearing(q, pts[k])
    return 0.0


def turn_kind(delta):
    a = abs(delta)
    if a < STRAIGHT_MAX:
        return None
    side = 'right' if delta > 0 else 'left'
    if a < SLIGHT_MAX:
        return 'slight_' + side
    if a < TURN_MAX:
        return side
    if a < SHARP_MAX:
        return 'sharp_' + side
    return 'uturn'


def round_m(m):
    if m < 20:
        return int(math.floor(m + 0.5))
    if m < 100:
        return int(math.floor(m / 5.0 + 0.5)) * 5
    return int(math.floor(m / 10.0 + 0.5)) * 10


PLACE_WORDS = ('רחוב', 'שדרות', 'שדרת', "שד'", 'דרך', 'גשר', 'כביש', 'סמטת', 'סמטה', 'מעבר', 'כיכר', 'מדרחוב',
               'שביל', 'מנהרת', 'מנהרה', 'צומת')


def display_name(name):
    for w in PLACE_WORDS:
        if name == w or name.startswith(w + ' '):
            return name
    return 'רחוב ' + name


def instructions(segs):
    """segs: פלט route() (נקודות ביחידות 1e-5 - מומרות כאן למעלות). מחזיר רשימת טקסטים בעברית."""
    groups = []
    for s in segs:
        kind = 1 if s['flags'] & F_STEPS else (2 if s['flags'] & F_CROSS else 0)
        pts = [(p[0] * UNIT, p[1] * UNIT) for p in s['pts']]
        last = groups[-1] if groups else None
        merge = last is not None and last['kind'] == kind and last['name'] == s['name']
        if (not merge and last is not None and kind == 0 and not s['name'] and s['len_m'] < TINY_UNNAMED_M
                and last['kind'] == 0):
            merge = True
        if merge:
            g = last
            g['pts'] += pts[1:]
        else:
            g = {'name': s['name'], 'kind': kind, 'cls': (s['flags'] >> CLS_SHIFT) & 7, 'len': 0.0, 'pts': list(pts)}
            groups.append(g)
        g['len'] += s['len_m']
    steps = []  # [סוג, כמות פנייה, קבוצה]; הצטרפות "המשך ישר" לצעד הקודם כמו ב-Java
    prev_b = None
    for i, g in enumerate(groups):
        turn = None
        if prev_b is not None:
            turn = turn_kind(((edge_bearing(g['pts'], False) - prev_b + 540) % 360) - 180)
        if g['kind'] == 1:
            typ = 'steps'
        elif g['kind'] == 2:
            typ = 'cross'
        elif i == 0:
            typ = 'depart'
        elif turn is None:
            typ = 'straight'
        else:
            typ = 'turn'
        prev = steps[-1] if steps else None
        if (typ == 'straight' and prev is not None and prev[0] in ('depart', 'turn', 'straight')
                and (not g['name'] or g['name'] == prev[2]['name'])):
            prev[2]['len'] += g['len']
        else:
            steps.append([typ, turn, dict(g)])
        prev_b = edge_bearing(g['pts'], True)
    out = []
    for typ, turn, g in steps:
        name = g['name']
        where = ('ב' + display_name(name)) if name else ('בשביל' if g['cls'] == 0 else 'במדרכה')
        m = round_m(g['len'])
        if typ == 'steps':
            base = 'עלה/רד במדרגות %s (%d מטר)' % (where, m)
        elif typ == 'cross':
            base = ('חצה את %s (%d מטר)' % (display_name(name), m)) if name else ('חצה את הכביש (%d מטר)' % m)
        elif typ == 'depart':
            out.append('התחל ללכת %s (%d מטר)' % (where, m))
            continue
        elif typ == 'straight':
            out.append('המשך ישר %s (%d מטר)' % (where, m))
            continue
        else:
            out.append('%s %s (%d מטר)' % (TURN_TEXT[turn], where, m))
            continue
        out.append(base if turn is None else '%s ו%s' % (TURN_TEXT[turn], base))
    out.append('הגעת ליעד')
    return out
