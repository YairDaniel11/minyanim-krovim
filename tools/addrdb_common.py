# -*- coding: utf-8 -*-
"""
קוד משותף לכלי מאגר הכתובות: נרמול שמות עברית, פענוח הפורמט הבינארי,
ו"מגאוקודר" ייחוס (מימוד של מה שאפליקציית ה-Java תצטרך לעשות).

פורמט קובץ (כל המספרים varint ללא סימן, או zigzag-varint היכן שמצוין):
  קובץ  := 'A' 'D' ver(1) flags(1) varint nBlocks { str cityName, varint len, block }
  flags := bit0=מרכז רחוב (תמיד), bit1=קו רחוב + טווח מספרים, bit2=נקודות מספרי בית
  block := varint nStreets, zz originLat, zz originLon (יחידות 1e-5 מעלה ~1.1 מטר),
           { street }
  street := str name, varint nAlias, str alias*,
            zz dLat, zz dLon  (מרכז, יחסית למרכז הרחוב הקודם / ל-origin)
            [flag1] varint nParts { varint nPts, zz dLat, zz dLon * (הראשון יחסית למרכז, שאר - לקודם) },
                    varint nMin, varint nMax, [אם nMin|nMax] varint sMin, varint sMax (מטרים לאורך הקו)
            [flag2] varint nHn { varint (num<<1|hasSuffix), [str suffix], zz dLat, zz dLon }
  str := varint byteLen + UTF-8
"""
import gzip
import math
import re
import unicodedata

UNIT = 1e-5  # מעלה ליחידה

# ניקוד וטעמים U+0591..U+05C7 - חוץ ממקף עברי U+05BE (הוא מפריד מילים: 'תל־אביב' = 'תל אביב', לא 'תלאביב')
_NIQQUD = re.compile(r'[֑-ֽֿ-ׇ]')
_QUOTES = re.compile("[\"'`´׳״’‘“”]")
_SEPS = re.compile(r"[-–—־_/.,()]")
GENERIC = {'רחוב', 'רח', 'שדרות', 'שד', 'שדרת'}
TITLES = {'הרב', 'רבי', 'ר', 'מרן', 'האדמור', 'הגאון', 'הגר', 'הגרא', 'רב', 'אדמור'}
ABBR = {'חזוא': ['חזון', 'איש'], 'חזונאיש': ['חזון', 'איש'], 'חזון': ['חזון']}


def norm(s):
    """נרמול: ניקוד, גרשיים/מרכאות נמחקים, מקף->רווח, רווחים מרוכזים."""
    s = unicodedata.normalize('NFKC', s)
    s = _NIQQUD.sub('', s)
    s = _QUOTES.sub('', s)
    s = _SEPS.sub(' ', s)
    return ' '.join(s.lower().split())


def skel(tok):
    """שלד כתיב חסר/מלא: מוחק ו/י (אם נשאר משהו)."""
    k = tok.replace('ו', '').replace('י', '')
    return k or tok


def core_tokens(s):
    """אסימוני ליבה לשם רחוב: בלי 'רחוב', בלי תארים (הרב/רבי), עם פירוק קיצורים, בכתיב שלד."""
    out = []
    for t in norm(s).split():
        if t in GENERIC or t in TITLES:
            continue
        if t in ABBR and t != 'חזון':
            out.extend(ABBR[t])
        else:
            out.append(t)
    return tuple(skel(t) for t in out)


def has_hebrew(s):
    return re.search(r'[֐-׿]', s) is not None


# ---------------------------------------------------------------- varint IO
def w_varint(buf, n):
    n = int(n)
    assert n >= 0, n
    while n > 0x7F:
        buf.append((n & 0x7F) | 0x80)
        n >>= 7
    buf.append(n)


def zz(n):
    n = int(n)
    return (n << 1) if n >= 0 else ((-n << 1) - 1)


def w_zz(buf, n):
    w_varint(buf, zz(n))


def w_str(buf, s):
    b = s.encode('utf-8')
    w_varint(buf, len(b))
    buf.extend(b)


class Reader(object):
    def __init__(self, data, pos=0):
        self.d = data
        self.p = pos

    def varint(self):
        r = 0
        sh = 0
        while True:
            b = self.d[self.p]
            self.p += 1
            r |= (b & 0x7F) << sh
            if not b & 0x80:
                return r
            sh += 7

    def zz(self):
        n = self.varint()
        return (n >> 1) if not (n & 1) else -((n + 1) >> 1)

    def str(self):
        n = self.varint()
        s = self.d[self.p:self.p + n].decode('utf-8')
        self.p += n
        return s

    def byte(self):
        b = self.d[self.p]
        self.p += 1
        return b


def read_file(data):
    """-> (flags, [(cityName, blockBytes)])"""
    assert data[:2] == b'AD'
    flags = data[3]
    r = Reader(data, 4)
    n = r.varint()
    blocks = []
    for _ in range(n):
        name = r.str()
        ln = r.varint()
        blocks.append((name, data[r.p:r.p + ln]))
        r.p += ln
    return flags, blocks


def read_block(block, flags):
    """-> list of street dicts. lat/lon בדרגות."""
    r = Reader(block)
    n = r.varint()
    olat = r.zz()
    olon = r.zz()
    clat, clon = olat, olon
    streets = []
    for _ in range(n):
        st = {}
        st['name'] = r.str()
        st['aliases'] = [r.str() for _ in range(r.varint())]
        clat += r.zz()
        clon += r.zz()
        st['center'] = (clat * UNIT, clon * UNIT)
        if flags & 2:
            parts = []
            for _ in range(r.varint()):
                npts = r.varint()
                la, lo = clat, clon
                pts = []
                for _ in range(npts):
                    la += r.zz()
                    lo += r.zz()
                    pts.append((la * UNIT, lo * UNIT))
                parts.append(pts)
            st['parts'] = parts
            nmin = r.varint()
            nmax = r.varint()
            st['range'] = None
            if nmin or nmax:
                st['range'] = (nmin, nmax, r.varint(), r.varint())
        if flags & 4:
            hn = []
            la, lo = clat, clon
            for _ in range(r.varint()):
                v = r.varint()
                suf = r.str() if v & 1 else ''
                la += r.zz()
                lo += r.zz()
                hn.append((v >> 1, suf, la * UNIT, lo * UNIT))
            st['hn'] = hn
        streets.append(st)
    return streets


# ---------------------------------------------------------------- geometry
def hav(lat1, lon1, lat2, lon2):
    p = math.pi / 180
    a = (math.sin((lat2 - lat1) * p / 2) ** 2 +
         math.cos(lat1 * p) * math.cos(lat2 * p) * math.sin((lon2 - lon1) * p / 2) ** 2)
    return 12742000 * math.asin(math.sqrt(a))


def point_at(parts, s):
    """נקודה במרחק s מטרים לאורך שרשור הקטעים."""
    acc = 0.0
    last = None
    for pts in parts:
        for i in range(1, len(pts)):
            d = hav(pts[i - 1][0], pts[i - 1][1], pts[i][0], pts[i][1])
            if acc + d >= s and d > 0:
                f = (s - acc) / d
                return (pts[i - 1][0] + f * (pts[i][0] - pts[i - 1][0]),
                        pts[i - 1][1] + f * (pts[i][1] - pts[i - 1][1]))
            acc += d
            last = pts[i]
    return last


# ---------------------------------------------------------------- geocoder
_NUM = re.compile(r'^(\d+)([א-ת]?)$')
_NUMSL = re.compile(r'^(\d+)[/\-](\d+)$')


def parse_query(q):
    """-> (street_text, number, suffix, city_text)  (city_text עשוי להיות '' ואז נזהה לפי אסימונים)"""
    toks = norm(q).split()
    for i, t in enumerate(toks):
        m = _NUM.match(t)
        m2 = _NUMSL.match(t)
        if i > 0 and (m or m2):
            num = int((m or m2).group(1))
            suf = m.group(2) if m else ''
            return ' '.join(toks[:i]), num, suf, ' '.join(toks[i + 1:])
    return ' '.join(toks), None, '', ''


# התאמה מקורבת לטעויות כתיב - דרג חלש, רק כשאין התאמה מדויקת. קיפול אסימון: ש/ס, ת/ט, ק/כ, ח/כ, א/ע,
# אותיות סופיות, ה בסוף מילה כמו א, אות כפולה = אחת; ובנוסף מרחק עריכה קטן לאסימונים ארוכים.
# (ו/י כבר נמחקים בכתיב השלד.)
FUZZY_PENALTY = 20
FUZZY_MIN_LEN = 4        # אורך כולל מינימלי של השאילתה (מקופלת) כדי להפעיל התאמה מקורבת
FUZZY_EDIT_MIN = 5       # אסימון קצר מזה - רק קיפול אותיות, בלי מרחק עריכה
_FOLD = {'ש': 'ס', 'ת': 'ט', 'ק': 'כ', 'ח': 'כ', 'ע': 'א', 'ך': 'כ', 'ם': 'מ', 'ן': 'נ', 'ף': 'פ', 'ץ': 'צ'}


def fold_tok(tok):
    if len(tok) > 1 and tok.endswith('ה'):
        tok = tok[:-1] + 'א'
    out = []
    for ch in tok:
        ch = _FOLD.get(ch, ch)
        if not out or out[-1] != ch:
            out.append(ch)
    return ''.join(out)


def fold_core(core):
    """אסימוני ליבה (כבר בכתיב שלד) -> אסימונים מקופלים, או None אם קצר מדי להתאמה מקורבת."""
    f = tuple(fold_tok(t) for t in core)
    if sum(len(t) for t in f) < FUZZY_MIN_LEN:
        return None
    return f


def _lev(a, b):
    prev = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        cur = [i]
        for j in range(1, len(b) + 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] != b[j - 1])))
        prev = cur
    return prev[len(b)]


def tok_dist(a, b):
    """מרחק בין אסימונים מקופלים: 0 זהים; 1-2 מרחק עריכה (רק אם שניהם ארוכים); None אם לא דומים."""
    if a == b:
        return 0
    if min(len(a), len(b)) < FUZZY_EDIT_MIN:
        return None
    lim = 1 if max(len(a), len(b)) < 9 else 2
    if abs(len(a) - len(b)) > lim:
        return None
    d = _lev(a, b)
    return d if d <= lim else None


def _sub_dist(a, b):
    """סכום המרחקים כשכל אסימון של a מותאם לאסימון הדומה ביותר ב-b; None אם יש אסימון בלי התאמה."""
    tot = 0
    for x in a:
        best = None
        for y in b:
            d = tok_dist(x, y)
            if d is not None and (best is None or d < best):
                best = d
        if best is None:
            return None
        tot += best
    return tot


def _fuzzy_core(q, c):
    if len(q) == len(c):
        tot = 0
        for x, y in zip(q, c):
            d = tok_dist(x, y)
            if d is None:
                tot = None
                break
            tot += d
        if tot is not None:
            return tot
    d = _sub_dist(q, c)
    if d is not None:
        return 1 + len(c) - len(q) + d
    d = _sub_dist(c, q)
    if d is not None:
        return 5 + len(q) - len(c) + d
    return None


def _score_core(q, c):
    if c == q:
        return 0
    if set(q) <= set(c):
        return 1 + len(c) - len(q)
    if set(c) <= set(q):
        return 5 + len(q) - len(c)
    return None


def match_score(qcore, scores_names, qfold=None):
    """דירוג התאמה: 0 מדויק, 1+ הרחוב מכיל את השאילתה, 5+ להפך; None אין.
    אם qfold ניתן (fold_core של השאילתה) ואין התאמה מדויקת - התאמה מקורבת בדירוג FUZZY_PENALTY+."""
    best = None
    for nm in scores_names:
        c = core_tokens(nm)
        if not c:
            continue
        sc = _score_core(qcore, c)
        if sc is None and qfold is not None:
            fs = _fuzzy_core(qfold, tuple(fold_tok(t) for t in c))
            if fs is not None:
                sc = FUZZY_PENALTY + fs
        if sc is None:
            continue
        if best is None or sc < best:
            best = sc
    return best


def city_matches(ctext, city_name, aliases=()):
    q = tuple(skel(t) for t in norm(ctext).split())
    if not q:
        return None
    best = None
    for nm in [city_name] + list(aliases):
        c = tuple(skel(t) for t in norm(nm).split())
        if c == q:
            sc = 0
        elif len(c) > len(q) and c[:len(q)] == q:
            sc = 1 + len(c) - len(q)
        else:
            continue
        if best is None or sc < best:
            best = sc
    return best


def locate(streets, street_text, num, suf, level_flags):
    """מחזיר (lat, lon, how, street_display) או None. how: point/exact-suffix/interp-points/interp-line/center."""
    qcore = core_tokens(street_text)
    if not qcore:
        return None
    best = None
    for st in streets:
        sc = match_score(qcore, [st['name']] + st['aliases'])
        if sc is not None and (best is None or sc < best[0]):
            best = (sc, st)
    if best is None:
        qfold = fold_core(qcore)
        if qfold is not None:
            for st in streets:
                sc = match_score(qcore, [st['name']] + st['aliases'], qfold)
                if sc is not None and (best is None or sc < best[0]):
                    best = (sc, st)
    if best is None:
        return None
    st = best[1]
    if num is None:
        return st['center'][0], st['center'][1], 'center', st['name']
    hn = st.get('hn')
    if hn:
        for (n, sf, la, lo) in hn:
            if n == num and sf == suf:
                return la, lo, 'point', st['name']
        same = [h for h in hn if h[0] == num]
        if same:
            return same[0][2], same[0][3], 'point-nosuffix', st['name']
        par = [h for h in hn if h[0] % 2 == num % 2] or hn
        lo_ = [h for h in par if h[0] < num]
        hi_ = [h for h in par if h[0] > num]
        a = max(lo_, key=lambda h: h[0]) if lo_ else None
        b = min(hi_, key=lambda h: h[0]) if hi_ else None
        if a and b:
            f = (num - a[0]) / float(b[0] - a[0])
            return (a[2] + f * (b[2] - a[2]), a[3] + f * (b[3] - a[3]), 'interp-points', st['name'])
        c = a or b
        if c and not (st.get('range') and st.get('parts')):
            return c[2], c[3], 'nearest-point', st['name']
    rng = st.get('range')
    if rng and st.get('parts'):
        nmin, nmax, smin, smax = rng
        if nmax > nmin:
            s = smin + (num - nmin) * float(smax - smin) / (nmax - nmin)
        else:
            s = smin
        tot = sum(hav(p[i - 1][0], p[i - 1][1], p[i][0], p[i][1]) for p in st['parts'] for i in range(1, len(p)))
        s = max(0.0, min(tot, s))
        pt = point_at(st['parts'], s)
        if pt:
            return pt[0], pt[1], 'interp-line', st['name']
    return st['center'][0], st['center'][1], 'center', st['name']
