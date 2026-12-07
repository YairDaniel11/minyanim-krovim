# -*- coding: utf-8 -*-
"""
בדיקת מאגר הכתובות האמיתי (app/src/main/assets/addrdb) מול ייחוס הפייתון של אלגוריתם החיפוש
(מראה של AddressDb.search ב-Java: ניתוח שאילתה, זיהוי עיר, חיפוש ביישוב / סריקה כללית,
התאמה מקורבת לטעויות כתיב כדרג חלש).
הרצה:  python tools/test_address_db.py      (יוצא בקוד 1 אם נכשל; ההדפסה ב-ASCII בלבד)
"""
import gzip
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from addrdb_common import (norm, skel, core_tokens, fold_core, match_score, city_matches,  # noqa: E402
                           parse_query, locate, read_file, read_block, FUZZY_PENALTY)

DB = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'addrdb')
SCAN_MAX_SCORE = 4
MAX_SCAN_RESULTS = 40
MAX_FUZZY_RESULTS = 12
TA = 'תל־אביב–יפו'


class Db(object):
    def __init__(self, d):
        self.d = d
        self.index = []
        with gzip.open(os.path.join(d, 'index.tsv.gz'), 'rb') as f:
            for ln in f.read().decode('utf-8').splitlines():
                p = ln.split('\t')
                if len(p) < 8:
                    continue
                self.index.append({'name': p[0], 'aliases': [a for a in p[1].split(';') if a],
                                   'n': int(p[6]), 'file': p[7].strip()})
        self.files = {}

    def streets(self, c):
        if c['file'] not in self.files:
            with gzip.open(os.path.join(self.d, c['file']), 'rb') as f:
                flags, blocks = read_file(f.read())
            self.files[c['file']] = (flags, dict(blocks))
        flags, blocks = self.files[c['file']]
        return read_block(blocks[c['name']], flags) if c['name'] in blocks else []

    def find_settlement(self, text):
        best = None
        for c in self.index:
            sc = city_matches(text, c['name'], c['aliases'])
            if sc is None:
                continue
            if best is None or sc < best[0] or (sc == best[0] and c['n'] > best[1]['n']):
                best = (sc, c)
        return best[1] if best else None

    def search(self, query):
        """-> [(city, street, score, how)]  (מראה של AddressDb.search)"""
        st, num, suf, ctext = parse_query(query)
        c = None
        if num is not None and ctext:
            c = self.find_settlement(ctext)
        if c is None:
            toks = norm(query).split()
            for k in range(min(4, len(toks) - 1), 0, -1):
                c2 = self.find_settlement(' '.join(toks[-k:]))
                if c2:
                    st, num, suf, _ = parse_query(' '.join(toks[:-k]))
                    c = c2
                    break
        if c is None and num is not None and ctext:
            return []
        qcore = core_tokens(st)
        if not qcore:
            return []
        qfold = fold_core(qcore)
        if c is not None:
            return self._search_in(c, qcore, qfold, num, suf)
        return self._scan_all(qcore, qfold, num, suf)

    def _search_in(self, c, qcore, qfold, num, suf):
        sts = self.streets(c)
        best, ties = None, []
        for fold in (None, qfold):
            if fold is None and best is not None:
                break
            if fold is not None and best is not None:
                break  # יש התאמה מדויקת - בלי מקורבת
            for s in sts:
                sc = match_score(qcore, [s['name']] + s['aliases'], fold)
                if sc is None:
                    continue
                if best is None or sc < best:
                    best, ties = sc, []
                if sc == best:
                    ties.append(s)
        return [(c['name'], s['name'], best, None) for s in ties[:8]]

    def _scan_all(self, qcore, qfold, num, suf):
        allh = []
        for c in self.index:
            found = []
            for s in self.streets(c):
                sc = match_score(qcore, [s['name']] + s['aliases'], qfold)
                if keep_scan(sc, SCAN_MAX_SCORE):
                    found.append((sc, s['name']))
            if found:
                b = min(f[0] for f in found)
                allh += [(c['name'], n, sc, c['n']) for sc, n in found if sc == b]
        exact_full = any(h[2] == 0 for h in allh)
        if exact_full:
            allh = [h for h in allh if h[2] < FUZZY_PENALTY]
        allh.sort(key=lambda h: (h[2], -h[3]))
        if not exact_full:
            fz = 0
            for i, h in enumerate(allh):
                if h[2] >= FUZZY_PENALTY:
                    fz += 1
                    if fz > MAX_FUZZY_RESULTS:
                        allh = allh[:i]
                        break
        return allh[:MAX_SCAN_RESULTS]


def keep_scan(score, max_score):
    if score is None:
        return False
    return score <= max_score if score < FUZZY_PENALTY else score - FUZZY_PENALTY <= max_score + 2


def cities(res):
    return [r[0] for r in res]


FAILS = []


def check(cond, msg):
    if not cond:
        FAILS.append(msg)
        sys.stdout.write('FAIL: %s\n' % msg.encode('ascii', 'backslashreplace').decode())


def main():
    db = Db(DB)
    # ---- הבקשה המקורית: כל אלה חייבים להחזיר את תל אביב-יפו
    must_ta = ['ראול ולנברג', 'ראול ולנברג תל אביב', 'וולנברג 5 תל אביב', 'ראול ולנברג 5 תל אביב יפו',
               'ראול ולנברג 5 תל-אביב', 'ראול ולנברג 5, תל־אביב', 'ראול ולנברג 5 תל אביב-יפו',
               'ראול ולנברג 5 תל אביב',
               'אוסישקין', 'אוסישקין 10 תל אביב', 'אוסישקין 10 תל אביב יפו', 'אוסישקין 10 תל־אביב',
               'אושיסקין', 'אושיסקין 10 תל אביב', 'אושיסקין תל אביב', 'אושיסקין 10 תל אביב יפו',
               'אושיסקין 10 תל-אביב', 'אושישקין 10 תל אביב']
    for q in must_ta:
        res = db.search(q)
        check(TA in cities(res), 'חסרה תל אביב-יפו בשאילתה: %s -> %d תוצאות' % (q, len(res)))
    # ---- כללי: טעויות כתיב נפוצות על רחובות אחרים (עם עיר) מוצאות את הרחוב הנכון
    gen = [('זבוטינסקי 5 תל אביב', None), ('בן יהודה 5 תל אביב', 'בן יהודה'),
           ('בן יהודא 5 תל אביב', 'בן יהודה'), ('דיזנגוף 5 תל אביב', 'דיזנגוף'), ('דיזינגוף 5 תל אביב', 'דיזנגוף'),
           ('דיזנגוף 5 תל אביב', 'דיזנגוף'), ('אבן גבירול 5 תל אביב', 'אבן גבירול'), ('אבן גבירל 5 תל אביב', None),
           ('הירקון 5 תל אביב', None), ('היירקון 5 תל אביב', None), ('ארלוזרוב 5 תל אביב', None), ('ארלוסורוב 5 תל אביב', None)]
    for q, want in gen:
        res = db.search(q)
        check(res != [] or want is None, 'כללי: אין תוצאה ל %s' % q)
        if want and res:
            check(any(r[1] == want for r in res), 'כללי: %s -> %s' % (q, [r[1] for r in res]))
    # ---- אין הצפה: התאמה מדויקת מבטלת מקורבת; תוצאה בעיר ספציפית - רחוב אחד
    ex = db.search('אוסישקין')
    check(all(r[2] < FUZZY_PENALTY for r in ex), 'התאמה מקורבת הוצפה על שאילתה מדויקת')
    one = db.search('אושיסקין 10 תל אביב')
    check(len(one) == 1 and one[0][1] == 'אוסישקין', 'אושיסקין בתל אביב: %s' % (one,))
    check(one and one[0][2] >= FUZZY_PENALTY, 'אושיסקין בתל אביב צריך להיות דרג מקורב')
    # שאילתה מדויקת ביישוב לא נפגעת
    ex1 = db.search('אוסישקין 10 תל אביב')
    check(len(ex1) == 1 and ex1[0][2] == 0, 'אוסישקין בתל אביב צריך להיות מדויק')
    # שאילתה לא קיימת לא מחזירה זבל
    check(db.search('קקקקקקק תל אביב') == [], 'רחוב לא קיים החזיר תוצאות')
    check(db.search('הרצל 10 עיר_שלא_קיימת') == [], 'עיר לא קיימת החזירה תוצאות')
    # קצר מדי למקורב
    check(fold_core(core_tokens('דן')) is None, 'שאילתה קצרה צריכה לא לאפשר מקורב')
    # נרמול: מקף עברי הוא מפריד
    check(norm('תל־אביב–יפו') == 'תל אביב יפו', 'מקף עברי לא מפריד')
    if FAILS:
        sys.stdout.write('FAILED %d\n' % len(FAILS))
        sys.exit(1)
    sys.stdout.write('OK all\n')


if __name__ == '__main__':
    main()
