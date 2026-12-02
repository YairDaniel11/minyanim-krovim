# -*- coding: utf-8 -*-
"""
בדיקת איכות ומדידת גדלים למאגר הכתובות שנבנה ע"י build_address_db.py.
  python eval_address_db.py --db OUTDIR --shuls ..\\data\\minyanim-israel.json [--examples-only]
מדפיס: טבלת גדלים (ארצי + ערים לדוגמה), דוגמאות כתובת, ובדיקת שפיות מול קואורדינטות בתי הכנסת.
"""
import argparse
import collections
import gzip
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from addrdb_common import (norm, skel, read_file, read_block, parse_query, city_matches, locate, hav)

SAMPLE = ['בני ברק', 'ירושלים', 'בית שמש', 'מודיעין עילית', 'אשדוד', 'תל אביב']


class Level(object):
    def __init__(self, d, flags):
        self.d = d
        self.flags = flags
        self.index = []
        with gzip.open(os.path.join(d, 'index.tsv.gz'), 'rb') as f:
            for ln in f.read().decode('utf-8').splitlines():
                p = ln.split('\t')
                self.index.append({'name': p[0], 'aliases': [a for a in p[1].split(';') if a], 'file': p[7], 'n': int(p[6])})
        self.cache = {}

    def streets(self, city):
        k = (city['file'], city['name'])
        if k not in self.cache:
            with gzip.open(os.path.join(self.d, city['file']), 'rb') as f:
                flags, blocks = read_file(f.read())
            for nm, b in blocks:
                self.cache[(city['file'], nm)] = read_block(b, flags)
        return self.cache[k]

    def find_city(self, ctext):
        if not hasattr(self, '_fc'):
            self._fc = {}
        if ctext in self._fc:
            return self._fc[ctext]
        self._fc[ctext] = self._find_city(ctext)
        return self._fc[ctext]

    def _find_city(self, ctext):
        best = None
        for c in self.index:
            sc = city_matches(ctext, c['name'], c['aliases'])
            if sc is not None and (best is None or (sc, -c['n']) < (best[0], -best[1]['n'])):
                best = (sc, c)
        return best[1] if best else None


def split_query(L, text):
    """-> (street_text, num, suf, city) או None"""
    st, num, suf, ctext = parse_query(text)
    if num is not None and ctext:
        c = L.find_city(ctext)
        if c:
            return st, num, suf, c
    toks = norm(text).split()
    # אין מספר/עיר מזוהה: נסה סיומות כעיר
    for k in range(min(4, len(toks) - 1), 0, -1):
        c = L.find_city(' '.join(toks[-k:]))
        if c:
            rest = ' '.join(toks[:-k])
            st, num, suf, _ = parse_query(rest)
            return st, num, suf, c
    return None


def geocode(L, text):
    sp = split_query(L, text)
    if not sp:
        return None, 'עיר לא זוהתה'
    st, num, suf, c = sp
    r = locate(L.streets(c), st, num, suf, L.flags)
    if not r:
        return None, 'רחוב לא נמצא ב' + c['name']
    return r, c['name']


def pct(xs, p):
    xs = sorted(xs)
    return xs[min(len(xs) - 1, int(len(xs) * p))] if xs else float('nan')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--db', required=True)
    ap.add_argument('--shuls', required=True)
    ap.add_argument('--examples-only', action='store_true')
    a = ap.parse_args()
    LV = collections.OrderedDict([('L1', 1), ('L2', 3), ('L3', 5), ('L23', 7)])
    levels = {k: Level(os.path.join(a.db, k), f) for k, f in LV.items()}

    # ---- גדלים
    print('== גדלים (בייטים) ==')
    for k in LV:
        sz = json.load(open(os.path.join(a.db, k, 'sizes.json'), encoding='utf-8'))
        n = sz['national']
        print('%-4s ארצי: zip=%d  stream.gz=%d  sum(gz files)=%d  index.gz=%d  raw=%d  files=%d  settlements=%d streets=%d' % (
            k, n['zip_all'], n['single_stream_gzip'], n['sum_gzip_files'], n['index_gz'], n['raw_total'], n['n_files'],
            n['n_settlements'], n['n_streets']))
        for nm in SAMPLE:
            for cn, v in sz['cities'].items():
                if norm(cn).replace('־', ' ') == norm(nm) or norm(cn) == norm(nm) or norm(cn).startswith(norm(nm) + ' '):
                    print('     %-16s רחובות=%-5d raw=%-7d gzip=%-7d zip=%-7d' % (cn, v['streets'], v['raw'], v['gzip'], v['zip']))
                    break

    # ---- דוגמאות
    ex = ['חזון איש 47 בני ברק', 'רבי עקיבא 20 בני ברק', 'הרב אלנקווה 25 ירושלים', 'רחוב הרצל 10 בית שמש',
          'חזו"א 47 בני ברק', 'חזון-איש 47, בני ברק', 'רבי עקיבא 20, בני-ברק']
    shuls = json.load(open(a.shuls, encoding='utf-8'))['shuls']
    print('\n== דוגמאות ==')
    for e in ex:
        print(e)
        for k in LV:
            r, info = geocode(levels[k], e)
            if r:
                print('   %-4s %.5f,%.5f  %-16s [%s]' % (k, r[0], r[1], r[2], r[3]))
            else:
                print('   %-4s -- %s' % (k, info))
        # בדיקת שפיות: בתי כנסת באותה כתובת (מחרוזת מכילה את הרחוב והמספר)
        st, num, suf, _ = parse_query(e)
        if num:
            toks = [t for t in norm(st).split() if t not in ('רחוב', 'הרב', 'רבי')]
            hits = [s for s in shuls if all(skel(t) in skel_all(s.get('address', '')) for t in toks) and (' %d ' % num) in (' ' + norm(s.get('address', '')) + ' ')]
            for s in hits[:3]:
                r, _ = geocode(levels['L23'], e)
                dd = ('%.0fm' % hav(r[0], r[1], s['lat'], s['lon'])) if r else '?'
                print('   בית כנסת בנתונים: %s | %s | %.5f,%.5f | מרחק מ-L23: %s' % (s['name'], s.get('address', ''), s['lat'], s['lon'], dd))

    if a.examples_only:
        return
    # ---- בדיקה מול כל בתי הכנסת
    print('\n== שפיות מול %d בתי כנסת (כתובת עם מספר בית) ==' % len(shuls))
    stats = {k: {'err': [], 'how': collections.Counter(), 'fail': collections.Counter()} for k in LV}
    n_num = 0
    unresolved = 0
    bad = []
    fails = []
    for s in shuls:
        addr = s.get('address') or ''
        sp = split_query(levels['L1'], addr)
        if not sp or sp[1] is None:
            if sp is None:
                unresolved += 1
            continue
        n_num += 1
        for k in LV:
            r, info = geocode(levels[k], addr)
            if not r:
                if k == 'L1' and len(fails) < 40:
                    fails.append((addr, info))
                stats[k]['fail'][info.split(' ')[0] + ' ' + info.split(' ')[1] if ' ' in info else info] += 1
                continue
            d = hav(r[0], r[1], s['lat'], s['lon'])
            stats[k]['err'].append(d)
            stats[k]['how'][r[2]] += 1
            if k == 'L23' and d > 500 and len(bad) < 15:
                bad.append((addr, round(d), r[2], s['name']))
    print('כתובות עם מספר ועיר מזוהה: %d ; עיר לא זוהתה: %d' % (n_num, unresolved))
    for k in LV:
        e = stats[k]['err']
        print('%-4s נמצאו %d/%d (%.0f%%)  חציון=%.0fm  p75=%.0fm  p90=%.0fm  <=50m:%.0f%%  <=100m:%.0f%%  <=250m:%.0f%%' % (
            k, len(e), n_num, 100.0 * len(e) / max(1, n_num), pct(e, .5), pct(e, .75), pct(e, .9),
            100.0 * sum(1 for x in e if x <= 50) / max(1, len(e)), 100.0 * sum(1 for x in e if x <= 100) / max(1, len(e)),
            100.0 * sum(1 for x in e if x <= 250) / max(1, len(e))))
        print('     אופן:', dict(stats[k]['how']), ' כשלים:', dict(stats[k]['fail']))
    print('דוגמאות כשל רחוב (L1):')
    for f_ in fails:
        print('  ', f_)
    print('חריגים L23 >500m:')
    for b in bad:
        print('  ', b)


def skel_all(addr):
    return set(skel(t) for t in norm(addr).split())


if __name__ == '__main__':
    main()
