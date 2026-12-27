#!/usr/bin/env python3
"""
בונה את data/community.json מדיווחי המשתמשים (אתר report.html והאפליקציה), בלי אישור ידני.

הקובץ של נדרים פלוס (data/minyanim-israel.json) לא משתנה: העדכונים נשמרים בקובץ נפרד, והאפליקציה והאתר
מניחים אותם מעליו בטעינה. לכן העדכון השבועי מנדרים לא מוחק אותם, ותמיד אפשר לדעת מה הגיע מהמשתמשים.

הכללים (הכול מחושב מחדש בכל הרצה מכל הדיווחים שלא בוטלו, ולכן ביטול שורה בגיליון מבטל את ההשפעה שלה):
  * שעות: לכל תפילה בכל סוג יום בנפרד. קובע מה שדיווחו הכי הרבה אנשים שונים ב-30 הימים שלפני הדיווח האחרון;
    בשוויון - הדיווח החדש. כך מי שמתקן שעה ישנה מתקבל מיד, אבל דיווח בודד לא הופך שעה ששניים אישרו.
  * מחיקה (תפילה בלי שעות, או בית כנסת שנסגר) נכנסת רק אחרי שני אנשים שונים.
  * "להחזיר למקור" הוא קול בעד השעות של נדרים, ונספר כמו כל דיווח.
  * דיווח שזהה למקור הוא אישור: השעות וההערות של נדרים נשארות, ורק נרשם תאריך.
  * אם נדרים עצמם שינו את התפילה אחרי הדיווח - הנתון שלהם חדש יותר, והדיווח מפסיק לחול.
  * בית כנסת חדש נכנס מדיווח אחד. שם דומה באותו מקום = אותו בית כנסת, ולא כפילות.
  * יותר מ-MAX_CHANGES בתי כנסת שהשתנו בהרצה אחת = כנראה הצפה: לא כותבים כלום והפעולה נכשלת (GitHub שולח מייל).

שימוש:  python tools/merge_reports.py [--reports קובץ.json] [--dir data]
בלי --reports הדיווחים נקראים מהכתובת שבשדה "endpoint" ב-community.json (ריק = אין מה לעשות).
תלויות: ספריית הסטנדרט בלבד. בדיקות: tools/test_merge_reports.py
"""
import argparse
import datetime
import json
import math
import os
import re
import sys
import urllib.request

ENDPOINT = re.compile(r"^https://script\.google\.com/macros/s/[\w-]+/exec$")
DAYS = ("weekday", "friday", "shabbat")
PRAYERS = ("shacharit", "mincha", "arvit")
SLOTS = [d + "." + p for d in DAYS for p in PRAYERS]
WINDOW = datetime.timedelta(days=30)
SAME_PLACE_KM = 0.08
MAX_CHANGES = 150
STOP = {"בית", "כנסת", "הכנסת", "ביהכנ", "ביהכנס", "ביהמד", "בהמד", "מדרש", "המדרש", "קהילת", "מנין", "מניין", "עש", "שע", "של", "דחסידי", "חסידי"}
ORIGINAL = "original"  # קול בעד הנתונים המקוריים


# ---------------------------------------------------------------- בדיקת דיווח (שוב, גם אחרי השרת)

def clean_text(x, limit):
    s = " ".join(re.sub(r"[\x00-\x1f\x7f\u200b-\u200f\u202a-\u202e\u2066-\u2069<>{}\\]", " ", str(x or "")).split())
    s = s.lstrip("=+-@' ")
    if len(s) > limit or re.search(r"https?:|www\.|@|\.(com|net|org|co|il)\b", s, re.I) or re.search(r"\d[\d\s\-]{5,}\d", s):
        raise ValueError("text")
    return s


def clean_time(x):
    s = re.sub(r"\s+", "", str(x or ""))
    m = re.match(r"^(\d{1,2}):(\d{2})$", s)
    if m and int(m.group(1)) < 24 and int(m.group(2)) < 60:
        return "%02d:%s" % (int(m.group(1)), m.group(2))
    m = re.match(r"^(שקיעה|נץ)(?:([+-])(\d{1,3}))?$", s)
    if m and int(m.group(3) or 0) <= 180:
        return m.group(1) + (m.group(2) + str(int(m.group(3))) if int(m.group(3) or 0) else "")
    raise ValueError("time")


def clean_report(row):
    """מחזיר דיווח תקין, או None."""
    try:
        d = row["d"]
        t = datetime.datetime.strptime(row["t"][:19], "%Y-%m-%dT%H:%M:%S")
        r = {"r": int(row["r"]), "t": t, "w": str(row["w"])[:16], "kind": d["kind"]}
        if r["kind"] not in ("update", "add", "close", "revert"):
            return None
        if r["kind"] == "add":
            r["name"], r["address"] = clean_text(d["name"], 60), clean_text(d["address"], 80)
            r["nusach"] = clean_text(d.get("nusach"), 20)
            r["lat"], r["lon"] = round(float(d["lat"]), 5), round(float(d["lon"]), 5)
            if not (29.4 <= r["lat"] <= 33.4 and 34.2 <= r["lon"] <= 35.95):
                return None
            if min(len(re.findall("[א-ת]", r[k])) for k in ("name", "address")) < 2:
                return None
        elif not re.match(r"^u?\d{1,12}$", d["shul"]):
            return None
        else:
            r["shul"] = d["shul"]
        if r["kind"] in ("update", "add"):
            r["slots"] = {}
            for k, items in d["slots"].items():
                if k not in SLOTS or len(items) > 15:
                    return None
                vals = {}
                for o in items:
                    vals.setdefault(clean_time(o["t"]), clean_text(o.get("n"), 80))
                r["slots"][k] = [{"t": a, "n": n} if n else a for a, n in sorted(vals.items(), key=lambda i: sort_key(i[0]))]
            if not r["slots"] or (r["kind"] == "add" and not any(r["slots"].values())):
                return None
        return r
    except (KeyError, TypeError, ValueError, AttributeError):
        return None


def sort_key(t):
    """סדר סביר גם לזמנים יחסיים (נץ בבוקר, שקיעה בערב)."""
    m = re.match(r"^(\d\d):(\d\d)$", t)
    if m:
        return int(m.group(1)) * 60 + int(m.group(2))
    m = re.match(r"^(\D+?)([+-]\d+)?$", t)
    return (360 if m.group(1) == "נץ" else 1080) + int(m.group(2) or 0)


# ---------------------------------------------------------------- עזרים

def km(a, b):
    x = math.radians(b["lon"] - a["lon"]) * math.cos(math.radians((a["lat"] + b["lat"]) / 2))
    return 6371.0 * math.hypot(x, math.radians(b["lat"] - a["lat"]))


def words(name):
    n = re.sub(r"[\"'׳״`]", "", name)
    return {w for w in re.split(r"[^א-תa-zA-Z0-9]+", n) if len(w) > 1} - STOP


def same_name(a, b):
    a, b = words(a), words(b)
    if not a or not b:
        return a == b
    return len(a & b) >= 0.6 * min(len(a), len(b))


def official_slot(shul, slot):
    d, p = slot.split(".")
    v = ((shul or {}).get("prayers", {}).get(d) or {}).get(p) or []
    return v if isinstance(v, list) else [v]


def fingerprint(v):
    """מה היה במקור כשהדיווח התקבל: השעות בלבד, כדי ששינוי ניסוח בהערה לא יבטל דיווח."""
    return ",".join(sorted({(x["t"] if isinstance(x, dict) else x) for x in v}))


def latest_per_person(reports):
    last = {}
    for r in sorted(reports, key=lambda r: (r["t"], r["r"])):
        last[r["w"]] = r
    return sorted(last.values(), key=lambda r: (r["t"], r["r"]))


def choose(votes):
    """votes: [(ערך, דיווח)] לפי סדר זמן, אחד לכל אדם. מחזיר (ערך, הדיווח האחרון שתומך בו, כמה תומכים)."""
    newest = votes[-1][1]["t"]
    tally = {}
    for value, r in votes:
        if newest - r["t"] <= WINDOW:
            key = json.dumps(value, ensure_ascii=False) if value == ORIGINAL else fingerprint(value)
            n = tally.get(key, (None, None, 0))[2]
            tally[key] = (value, r, n + 1)
    # מחיקה של תפילה דורשת שני אנשים
    ok = [c for c in tally.values() if c[0] or c[2] >= 2]
    return max(ok, key=lambda c: (c[2], c[1]["t"], c[1]["r"])) if ok else None


# ---------------------------------------------------------------- המיזוג

def merge(official, previous, rows):
    shuls = {s["id"]: s for s in official["shuls"]}
    reports = [r for r in (clean_report(x) for x in rows) if r]
    reports.sort(key=lambda r: (r["t"], r["r"]))

    prev = {s["id"]: s for s in previous.get("shuls", [])}
    expired = set(previous.get("expired", []))
    # בתי כנסת חדשים: מצרפים דיווחים על אותו מקום, או מפנים לבית הכנסת הקיים
    new = {}
    alias = {}
    for r in reports:
        if r["kind"] != "add":
            continue
        near = [s for s in list(official["shuls"]) + list(new.values()) if km(r, s) <= SAME_PLACE_KM and same_name(r["name"], s["name"])]
        if near:
            r["shul"] = min(near, key=lambda s: km(r, s))["id"]
        else:
            r["shul"] = "u%d" % r["r"]
            new[r["shul"]] = {"id": r["shul"], "name": r["name"], "address": r["address"], "nusach": r["nusach"], "lat": r["lat"], "lon": r["lon"]}
        alias["u%d" % r["r"]] = r["shul"]
    # בית כנסת שהמשתמשים הוסיפו ובינתיים נכנס גם לנדרים: הנתון של נדרים חדש יותר
    moved = {u for u, sid in alias.items() if sid in shuls and u in prev}
    expired.update("%d:%s" % (r["r"], slot) for r in reports if r["shul"] in moved or "u%d" % r["r"] in moved for slot in r.get("slots", {}))
    by_shul = {}
    for r in reports:
        sid = alias.get(r["shul"], r["shul"])
        if sid in shuls or sid in new:
            by_shul.setdefault(sid, []).append(r)

    alive = set()
    result = []
    for sid, rs in by_shul.items():
        rec = dict(new[sid], new=True) if sid in new else {"id": sid}
        slots = {}
        for slot in SLOTS:
            votes = []
            for r in latest_per_person([r for r in rs if r["kind"] == "revert" or slot in r.get("slots", {})]):
                key = "%d:%s" % (r["r"], slot)
                if key in expired:
                    alive.add(key)
                else:
                    votes.append((ORIGINAL if r["kind"] == "revert" else r["slots"][slot], r))
            best = choose(votes) if votes else None
            if not best or best[0] == ORIGINAL:
                continue
            value, r, count = best
            now = fingerprint(official_slot(shuls.get(sid), slot))
            old = prev.get(sid, {}).get("slots", {}).get(slot)
            base = old["base"] if old else now
            if base != now:  # נדרים עדכנו את התפילה הזו אחרי הדיווחים
                alive.update("%d:%s" % (x["r"], slot) for _, x in votes)
                continue
            slots[slot] = {"v": value, "date": r["t"].strftime("%Y-%m-%d"), "by": count, "base": base}
            if value and fingerprint(value) == now:
                del slots[slot]["v"]  # אישור שהשעות נכונות: רק התאריך חדש, וההערות של נדרים נשארות
        closes = latest_per_person(rs)
        if len(closes) >= 2 and all(r["kind"] == "close" for r in closes[-2:]):
            rec["closed"] = closes[-1]["t"].strftime("%Y-%m-%d")
        elif not slots:
            continue
        else:
            rec["slots"] = slots
        result.append(rec)
    result.sort(key=lambda s: (s.get("new", False), int(s["id"].lstrip("u"))))
    return {"shuls": result, "expired": sorted(alive)}


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def fetch(endpoint):
    if not ENDPOINT.match(endpoint):
        sys.exit("ERROR: unexpected endpoint")
    req = urllib.request.Request(endpoint + "?a=export", headers={"User-Agent": "minyanim-krovim-data-updater"})
    with urllib.request.urlopen(req, timeout=90) as f:
        d = json.loads(f.read(20_000_000).decode("utf-8"))
    if not d.get("ok") or not isinstance(d.get("rows"), list):
        sys.exit("ERROR: the reports server did not return reports - keeping previous data")
    return d["rows"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--reports", help="קובץ דיווחים (לבדיקה) במקום השרת")
    ap.add_argument("--dir", default=os.path.join(os.path.dirname(__file__), "..", "data"))
    args = ap.parse_args()
    path = os.path.join(args.dir, "community.json")
    previous = load(path)
    if args.reports:
        rows = load(args.reports)["rows"]
    elif previous.get("endpoint"):
        rows = fetch(previous["endpoint"])
    else:
        print("no endpoint yet - nothing to do")
        return
    new = merge(load(os.path.join(args.dir, "minyanim-israel.json")), previous, rows)
    if new["shuls"] == previous.get("shuls") and new["expired"] == previous.get("expired"):
        print("no change (%d reports)" % len(rows))
        return
    a = {s["id"]: s for s in previous.get("shuls", [])}
    b = {s["id"]: s for s in new["shuls"]}
    changed = [i for i in set(a) | set(b) if a.get(i) != b.get(i)]
    if len(changed) > MAX_CHANGES:
        sys.exit("ERROR: %d synagogues changed at once - looks like a flood, keeping previous data" % len(changed))
    # "updated" נכתב ראשון: האפליקציה משווה לפיו בלי לפענח את כל הקובץ
    doc = {"format": 1, "updated": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), "endpoint": previous.get("endpoint", "")}
    doc.update(new)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(doc, f, ensure_ascii=False, indent=1)
        f.write("\n")
    print("community.json: %d synagogues, %d changed, %d reports" % (len(b), len(changed), len(rows)))


if __name__ == "__main__":
    main()
