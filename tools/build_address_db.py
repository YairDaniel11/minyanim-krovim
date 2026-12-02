# -*- coding: utf-8 -*-
"""
בונה מאגר כתובות קומפקטי (יישוב -> רחובות -> מרכז / קו / מספרי בית) מקובץ OpenStreetMap (PBF).

מקור נתונים: OpenStreetMap contributors, רישיון ODbL - חובה לציין "© תורמי OpenStreetMap" (ראה README של המאגר).
הורדה: https://download.geofabrik.de/asia/israel-and-palestine-latest.osm.pbf

שימוש (בתוך venv עם osmium + shapely):
  python build_address_db.py --pbf il.osm.pbf --out OUTDIR [--simplify 4] [--group-min 60]

מפיק ב-OUTDIR/L1, L2, L3 (רמות, ראה addrdb_common.py לפורמט):
  index.tsv                      שם \t כינויים \t minlat \t minlon \t maxlat \t maxlon \t רחובות \t קובץ
  <file>.bin.gz                  יישוב גדול = קובץ משלו; יישובים קטנים מקובצים לפי משבצת 0.5 מעלות (region_*)
  israel_L<n>.zip                כל הקבצים + index בארכיון אחד (ZipFile ב-Java)
  israel_L<n>.stream.gz          כל הבלוקים בזרם gzip אחד (למדידה בלבד - דחיסה משותפת)
  sizes.json                     גדלים אמיתיים (לפי יישוב: raw / gzip / zip)

רמות (מצטברות בתוכן):
  L1 = מרכז רחוב בלבד.   L2 = L1 + קו רחוב מפושט + טווח מספרי בית (הסקה לינארית).
  L3 = L1 + נקודות מספרי בית בפועל (בלי קו; מספר חסר מוסק מהמספרים השכנים).
  L23 = L2 + L3 (לעיון/מדידה).
"""
import argparse
import collections
import gzip
import io
import json
import math
import os
import re
import sys
import time
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from addrdb_common import (UNIT, norm, skel, has_hebrew, w_varint, w_zz, w_str)

import osmium
import shapely.wkb as swkb
from shapely.geometry import LineString, Point
from shapely.ops import linemerge
from shapely.strtree import STRtree

HIGHWAYS = {'motorway', 'trunk', 'primary', 'secondary', 'tertiary', 'unclassified', 'residential',
            'living_street', 'pedestrian', 'service', 'road',
            'motorway_link', 'trunk_link', 'primary_link', 'secondary_link', 'tertiary_link'}
NAME_KEYS = ('name:he', 'name', 'alt_name', 'short_name', 'old_name', 'official_name', 'name:he:alt')
_HN = re.compile(r'^\s*(\d{1,5})\s*([^\d;,]{0,6}?)\s*(?:[;,/\-].*)?$')


def parse_hn(s):
    m = _HN.match(s or '')
    if not m:
        return None
    suf = m.group(2).strip()
    if len(suf) > 3:
        suf = ''
    return int(m.group(1)), suf


def best_name(tags):
    nm = tags.get('name:he') or tags.get('name') or ''
    if not has_hebrew(nm):
        nm = next((tags.get(k) for k in NAME_KEYS if tags.get(k) and has_hebrew(tags.get(k))), '')
    return nm.strip()


def names_all(tags):
    out = []
    for k in NAME_KEYS:
        v = tags.get(k)
        if v:
            for p in v.split(';'):
                p = p.strip()
                if p and has_hebrew(p):
                    out.append(p)
    return out


def q(v):
    return int(round(v / UNIT))


# ------------------------------------------------------------------ pass 1: read PBF
def read_pbf(pbf):
    t = time.time()
    wkbf = osmium.geom.WKBFactory()
    fp = osmium.FileProcessor(pbf).with_locations().with_areas(osmium.filter.KeyFilter('boundary'))
    streets = []   # (name, aliases, [(lon,lat)...])
    hns = []       # (street, num, suf, lat, lon, city)
    polys = []     # (level, name, aliases, geom)
    places = []    # (name, aliases, lon, lat)  place=city/town/village/hamlet
    for o in fp:
        tg = o.tags
        if o.is_way():
            hw = tg.get('highway')
            if hw in HIGHWAYS and (tg.get('name') or tg.get('name:he')):
                nm = best_name(tg)
                if nm:
                    try:
                        pts = [(n.lon, n.lat) for n in o.nodes]
                    except Exception:
                        continue
                    if len(pts) >= 2:
                        streets.append((nm, names_all(tg), pts))
            hn = tg.get('addr:housenumber')
            if hn and (tg.get('addr:street') or tg.get('addr:place')):
                p = parse_hn(hn)
                if p:
                    try:
                        ns = [(n.lon, n.lat) for n in o.nodes]
                        lon = sum(a for a, b in ns) / len(ns)
                        lat = sum(b for a, b in ns) / len(ns)
                    except Exception:
                        continue
                    hns.append((tg.get('addr:street') or tg.get('addr:place'), p[0], p[1], lat, lon, tg.get('addr:city', '')))
        elif o.is_node():
            if tg.get('place') in ('city', 'town', 'village', 'hamlet', 'suburb') and tg.get('place') != 'suburb':
                nm = best_name(tg)
                if nm:
                    places.append((nm, names_all(tg), o.lon, o.lat))
            hn = tg.get('addr:housenumber')
            if hn and (tg.get('addr:street') or tg.get('addr:place')):
                p = parse_hn(hn)
                if p:
                    hns.append((tg.get('addr:street') or tg.get('addr:place'), p[0], p[1], o.lat, o.lon, tg.get('addr:city', '')))
        elif o.is_area():
            if tg.get('boundary') == 'administrative' and tg.get('admin_level') in ('6', '7', '8'):
                nm = best_name(tg)
                if nm:
                    try:
                        g = swkb.loads(wkbf.create_multipolygon(o), hex=True)
                    except Exception:
                        continue
                    polys.append((int(tg['admin_level']), nm, names_all(tg), g))
    print('pass1 %.0fs: %d street ways, %d housenumbers, %d admin polys, %d places' % (time.time() - t, len(streets), len(hns), len(polys), len(places)),
          file=sys.stderr)
    return streets, hns, polys, places


# ------------------------------------------------------------------ settlement assignment
class Settlements(object):
    def __init__(self, polys, places):
        # רק רמה 8 (עיר/מועצה מקומית/יישוב), בלי "מועצה אזורית"; מי שמחוץ לפוליגון -> צומת place הקרוב (עד ~4 ק"מ)
        self.polys = [p for p in polys if p[0] == 8 and not p[1].startswith('מועצה אזורית')]
        self.places = places
        self.ptree = STRtree([Point(p[2], p[3]) for p in places]) if places else None
        self.geoms = [p[3] for p in self.polys]
        self.tree = STRtree(self.geoms)
        self.areas = [g.area for g in self.geoms]
        self.names = {}
        for lvl, nm, al, g in self.polys:
            self.names[nm] = (nm, al)
        for nm, al, lon, lat in places:
            self.names.setdefault(nm, (nm, al))

    def find(self, lon, lat):
        pt = Point(lon, lat)
        best = None
        for i in self.tree.query(pt, predicate='intersects'):
            if best is None or self.areas[i] < self.areas[best]:
                best = i
        if best is not None:
            return self.polys[best][1]
        if self.ptree is not None:
            i = self.ptree.nearest(pt)
            pl = self.places[i]
            if math.hypot((pl[2] - lon) * 0.85, pl[3] - lat) < 0.036:  # ~4 ק"מ
                return pl[0]
        return None


# ------------------------------------------------------------------ model build
def metric(lat0):
    return 111320.0 * math.cos(math.radians(lat0)), 110574.0


def build_model(streets, hns, polys, places, simplify_m):
    t = time.time()
    S = Settlements(polys, places)
    # רחובות: קיבוץ לפי (יישוב, שם מנורמל)
    groups = {}   # (city, key) -> dict
    unassigned = 0
    for nm, al, pts in streets:
        mid = pts[len(pts) // 2]
        city = S.find(mid[0], mid[1])
        if city is None:
            unassigned += 1
            continue
        key = (city, ' '.join(skel(x) for x in norm(nm).split()))
        g = groups.get(key)
        if g is None:
            g = groups[key] = {'name': nm, 'aliases': set(), 'lines': [], 'hn': []}
        for a in al:
            g['aliases'].add(a)
        g['lines'].append(pts)
    # מספרי בית
    nohn = 0
    for st, num, suf, lat, lon, ctag in hns:
        if not has_hebrew(st):
            nohn += 1
            continue
        city = S.find(lon, lat) or (ctag if ctag else None)
        if city is None:
            nohn += 1
            continue
        key = (city, ' '.join(skel(x) for x in norm(st).split()))
        g = groups.get(key)
        if g is None:
            g = groups[key] = {'name': st.strip(), 'aliases': set(), 'lines': [], 'hn': []}
        g['hn'].append((num, suf, lat, lon))
    print('groups %d (unassigned ways %d, dropped hn %d)' % (len(groups), unassigned, nohn), file=sys.stderr)

    cities = collections.defaultdict(list)
    for (city, key), g in groups.items():
        finish_street(g, simplify_m)
        cities[city].append(g)
    print('model %.0fs: %d settlements' % (time.time() - t, len(cities)), file=sys.stderr)
    return cities, S


def finish_street(g, simplify_m):
    # מיזוג קווים ופישוט
    lines = [LineString(p) for p in g['lines'] if len(p) >= 2]
    allpts = [p for l in g['lines'] for p in l]
    if lines:
        lat0 = sum(p[1] for p in allpts) / len(allpts)
        mx, my = metric(lat0)
        # עבודה במטרים מקומיים
        x0, y0 = allpts[0]
        ml = []
        for l in g['lines']:
            ml.append(LineString([((x - x0) * mx, (y - y0) * my) for x, y in l]))
        merged = linemerge(ml)
        geoms = list(merged.geoms) if merged.geom_type == 'MultiLineString' else [merged]
        parts = []
        for ln in geoms:
            sl = ln.simplify(simplify_m, preserve_topology=False)
            if sl.is_empty or len(sl.coords) < 2:
                continue
            parts.append([(x0 + x / mx, y0 + y / my) for x, y in sl.coords])
        parts.sort(key=lambda p: (p[0][1], p[0][0]))
        g['parts'] = [[(round(la, 5), round(lo, 5)) for lo, la in p] for p in parts]  # (lat, lon)
        g['mxy'] = (mx, my)
    else:
        g['parts'] = []
    # מרכז
    if g['parts']:
        tot = plen(g['parts'])
        g['center'] = pos_at(g['parts'], tot / 2.0)
    elif g['hn']:
        g['center'] = (sum(h[2] for h in g['hn']) / len(g['hn']), sum(h[3] for h in g['hn']) / len(g['hn']))
    else:
        g['center'] = None
    # טווח מספרי בית (רגרסיה: מיקום לאורך הקו כפונקציה של המספר)
    g['range'] = None
    if g['parts'] and len(g['hn']) >= 2:
        g['range'] = fit_range(g)
    # ניקוי כפילויות נקודות בית (אותו מספר+סיומת)
    seen = {}
    for h in g['hn']:
        seen.setdefault((h[0], h[1]), h)
    g['hn'] = sorted(seen.values(), key=lambda h: (h[0], h[1]))
    # אליאסים: רק אם שונים משם התצוגה
    base = ' '.join(skel(x) for x in norm(g['name']).split())
    g['aliases'] = sorted(a for a in g['aliases']
                          if ' '.join(skel(x) for x in norm(a).split()) != base)
    del g['lines']


def seglen(a, b):
    dy = (b[0] - a[0]) * 110574.0
    dx = (b[1] - a[1]) * 111320.0 * math.cos(math.radians((a[0] + b[0]) / 2))
    return math.hypot(dx, dy)


def plen(parts):
    return sum(seglen(p[i - 1], p[i]) for p in parts for i in range(1, len(p)))


def pos_at(parts, s):
    acc = 0.0
    last = parts[0][0]
    for p in parts:
        for i in range(1, len(p)):
            d = seglen(p[i - 1], p[i])
            if acc + d >= s and d > 0:
                f = (s - acc) / d
                return (p[i - 1][0] + f * (p[i][0] - p[i - 1][0]), p[i - 1][1] + f * (p[i][1] - p[i - 1][1]))
            acc += d
            last = p[i]
    return last


def project(parts, lat, lon):
    """מחזיר (s לאורך השרשור, מרחק)"""
    best = None
    acc = 0.0
    for p in parts:
        for i in range(1, len(p)):
            a, b = p[i - 1], p[i]
            cx = math.cos(math.radians(a[0])) * 111320.0
            ax, ay = a[1] * cx, a[0] * 110574.0
            bx, by = b[1] * cx, b[0] * 110574.0
            px, py = lon * cx, lat * 110574.0
            dx, dy = bx - ax, by - ay
            L2 = dx * dx + dy * dy
            f = 0.0 if L2 == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / L2))
            d = math.hypot(px - (ax + f * dx), py - (ay + f * dy))
            s = acc + f * math.sqrt(L2)
            if best is None or d < best[1]:
                best = (s, d)
            acc += math.sqrt(L2)
    return best


def fit_range(g):
    pts = []
    for (n, sf, la, lo) in g['hn']:
        r = project(g['parts'], la, lo)
        if r and r[1] < 150:
            pts.append((n, r[0]))
    if len(pts) < 2 or len(set(p[0] for p in pts)) < 2:
        return None
    for _ in range(2):  # רגרסיה + זריקת חריגים
        mn = sum(p[0] for p in pts) / len(pts)
        ms = sum(p[1] for p in pts) / len(pts)
        sxx = sum((p[0] - mn) ** 2 for p in pts)
        if sxx == 0:
            return None
        b = sum((p[0] - mn) * (p[1] - ms) for p in pts) / sxx
        a = ms - b * mn
        res = sorted(abs(p[1] - (a + b * p[0])) for p in pts)
        med = res[len(res) // 2]
        keep = [p for p in pts if abs(p[1] - (a + b * p[0])) <= max(40.0, 3 * med)]
        if len(keep) < 2 or len(keep) == len(pts):
            break
        pts = keep
    ns = [p[0] for p in pts]
    nmin, nmax = min(ns), max(ns)
    tot = plen(g['parts'])
    smin = max(0.0, min(tot, a + b * nmin))
    smax = max(0.0, min(tot, a + b * nmax))
    return nmin, nmax, int(round(smin)), int(round(smax))


# ------------------------------------------------------------------ encoding
def encode_block(streets, flags):
    sts = [g for g in streets if g['center'] is not None]
    sts.sort(key=lambda g: g['name'])
    buf = bytearray()
    w_varint(buf, len(sts))
    olat = q(sts[0]['center'][0]) if sts else 0
    olon = q(sts[0]['center'][1]) if sts else 0
    w_zz(buf, olat)
    w_zz(buf, olon)
    clat, clon = olat, olon
    for g in sts:
        w_str(buf, g['name'])
        w_varint(buf, len(g['aliases']))
        for a in g['aliases']:
            w_str(buf, a)
        la, lo = q(g['center'][0]), q(g['center'][1])
        w_zz(buf, la - clat)
        w_zz(buf, lo - clon)
        clat, clon = la, lo
        if flags & 2:
            w_varint(buf, len(g['parts']))
            for p in g['parts']:
                w_varint(buf, len(p))
                pla, plo = clat, clon
                for (x, y) in p:
                    a, b = q(x), q(y)
                    w_zz(buf, a - pla)
                    w_zz(buf, b - plo)
                    pla, plo = a, b
            r = g['range']
            if r:
                w_varint(buf, r[0])
                w_varint(buf, r[1])
                w_varint(buf, r[2])
                w_varint(buf, r[3])
            else:
                w_varint(buf, 0)
                w_varint(buf, 0)
        if flags & 4:
            w_varint(buf, len(g['hn']))
            pla, plo = clat, clon
            for (n, sf, x, y) in g['hn']:
                w_varint(buf, (n << 1) | (1 if sf else 0))
                if sf:
                    w_str(buf, sf)
                a, b = q(x), q(y)
                w_zz(buf, a - pla)
                w_zz(buf, b - plo)
                pla, plo = a, b
    return bytes(buf), len(sts)


def encode_file(blocks, flags):
    buf = bytearray(b'AD')
    buf.append(1)
    buf.append(flags)
    w_varint(buf, len(blocks))
    for name, b in blocks:
        w_str(buf, name)
        w_varint(buf, len(b))
        buf.extend(b)
    return bytes(buf)


def gz(b):
    bio = io.BytesIO()
    with gzip.GzipFile(fileobj=bio, mode='wb', compresslevel=9, mtime=0) as f:
        f.write(b)
    return bio.getvalue()


def zipsize(name, b):
    bio = io.BytesIO()
    with zipfile.ZipFile(bio, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        z.writestr(name, b)
    return len(bio.getvalue())


def slug(s, i):
    return 'c%04d' % i


def write_level(cities, S, out, level_name, flags, group_min):
    d = os.path.join(out, level_name)
    os.makedirs(d, exist_ok=True)
    blocks = {}
    for city, sts in cities.items():
        b, n = encode_block(sts, flags)
        if n:
            blocks[city] = (b, n, sts)
    # חלוקה לקבצים: גדולים לבד, קטנים לפי משבצת
    files = collections.OrderedDict()
    for i, (city, (b, n, sts)) in enumerate(sorted(blocks.items(), key=lambda kv: kv[0])):
        if n >= group_min:
            fname = 'city_%04d.bin.gz' % i
        else:
            cs = [g['center'] for g in sts]
            la = sum(c[0] for c in cs) / len(cs)
            lo = sum(c[1] for c in cs) / len(cs)
            fname = 'region_%d_%d.bin.gz' % (int(la * 2), int(lo * 2))
        files.setdefault(fname, []).append(city)
    index = []
    sizes = {'files': {}, 'cities': {}}
    stream = bytearray()
    zbio = io.BytesIO()
    zf = zipfile.ZipFile(zbio, 'w', zipfile.ZIP_DEFLATED, compresslevel=9)
    tot_gz_files = 0
    for fname, cs in files.items():
        raw = encode_file([(c, blocks[c][0]) for c in cs], flags)
        g = gz(raw)
        with open(os.path.join(d, fname), 'wb') as f:
            f.write(g)
        tot_gz_files += len(g)
        zf.writestr(fname[:-3], raw)  # בתוך ה-zip שומרים .bin ללא gzip כפול
        stream.extend(raw)
        sizes['files'][fname] = {'raw': len(raw), 'gzip': len(g), 'zip': zipsize(fname, raw), 'cities': cs}
        for c in cs:
            sts = blocks[c][2]
            cen = [x['center'] for x in sts]
            al = S.names.get(c, (c, []))[1]
            index.append((c, al, min(x[0] for x in cen), min(x[1] for x in cen),
                          max(x[0] for x in cen), max(x[1] for x in cen), blocks[c][1], fname))
            b1 = encode_file([(c, blocks[c][0])], flags)
            sizes['cities'][c] = {'streets': blocks[c][1], 'raw': len(b1), 'gzip': len(gz(b1)), 'zip': zipsize('x.bin', b1)}
    lines = []
    for (c, al, a, b, c2, d2, n, f) in index:
        lines.append('\t'.join([c, ';'.join(al), '%.4f' % a, '%.4f' % b, '%.4f' % c2, '%.4f' % d2, str(n), f]))
    itxt = ('\n'.join(lines) + '\n').encode('utf-8')
    igz = gz(itxt)
    with open(os.path.join(d, 'index.tsv.gz'), 'wb') as f:
        f.write(igz)
    zf.writestr('index.tsv', itxt)
    zf.close()
    with open(os.path.join(d, 'israel_%s.zip' % level_name), 'wb') as f:
        f.write(zbio.getvalue())
    sg = gz(bytes(stream))
    with open(os.path.join(d, 'israel_%s.stream.gz' % level_name), 'wb') as f:
        f.write(sg)
    sizes['national'] = {'zip_all': len(zbio.getvalue()), 'single_stream_gzip': len(sg),
                         'sum_gzip_files': tot_gz_files, 'index_gz': len(igz), 'raw_total': len(stream),
                         'n_files': len(files), 'n_settlements': len(index),
                         'n_streets': sum(b[1] for b in blocks.values())}
    with open(os.path.join(d, 'sizes.json'), 'w', encoding='utf-8') as f:
        json.dump(sizes, f, ensure_ascii=False, indent=1)
    print('%s: %s' % (level_name, json.dumps(sizes['national'])), file=sys.stderr)
    return sizes


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--pbf', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--simplify', type=float, default=4.0, help='סבילות פישוט קו (מטרים)')
    ap.add_argument('--group-min', type=int, default=60, help='יישוב עם פחות רחובות מקובץ לקובץ אזורי')
    ap.add_argument('--levels', default='L1,L2,L3,L23')
    a = ap.parse_args()
    t0 = time.time()
    streets, hns, polys, places = read_pbf(a.pbf)
    cities, S = build_model(streets, hns, polys, places, a.simplify)
    del streets, hns
    os.makedirs(a.out, exist_ok=True)
    FL = {'L1': 1, 'L2': 1 | 2, 'L3': 1 | 4, 'L23': 1 | 2 | 4}
    for ln in a.levels.split(','):
        write_level(cities, S, a.out, ln, FL[ln], a.group_min)
    print('total %.0fs' % (time.time() - t0), file=sys.stderr)


if __name__ == '__main__':
    main()
