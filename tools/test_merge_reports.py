#!/usr/bin/env python3
"""בדיקות ל-merge_reports.py:  python tools/test_merge_reports.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from merge_reports import LIMIT_SHUL, clean_report, merge, parse_sheet

M = "weekday.mincha"


def official(mincha="19:36", **extra):
    a = {"id": "45", "name": "בית הכנסת אוהל משה", "lat": 31.79, "lon": 35.2, "address": "הרב קוק 5 ירושלים",
         "prayers": {"weekday": {"mincha": [{"t": mincha, "n": "אולם גדול"}], "arvit": ["20:10"]}}}
    return {"shuls": [a] + list(extra.get("more", []))}


def row(r, who, day, **d):
    if "times" in d:
        d["slots"] = {M: [{"t": t} for t in d.pop("times")]}
    d.setdefault("shul", "45")
    d.setdefault("kind", "update")
    return {"r": r, "w": who, "t": "2026-12-%02dT10:00:00.000Z" % day, "d": d}


def add(r, who, day, name="שערי תפילה", lat=31.8, lon=35.21, **d):
    return row(r, who, day, kind="add", name=name, address="יפו 100 ירושלים", lat=lat, lon=lon, **d)


def run(rows, off=None, prev=None):
    return merge(off or official(), prev or {}, rows)


def times(res, i=0, slot=M):
    return res["shuls"][i]["slots"][slot]["v"]


class T(unittest.TestCase):
    def test_single_update(self):
        s = run([row(1, "a", 1, times=["שקיעה - 15"])])["shuls"][0]
        self.assertEqual(s["slots"], {M: {"v": ["שקיעה-15"], "date": "2026-12-01", "by": 1, "base": "19:36", "u": ["שקיעה-15"]}})

    def test_only_changed_times_are_marked(self):
        rows = [row(1, "a", 1, slots={M: [{"t": "19:36", "n": "אולם גדול"}, {"t": "21:00"}]})]
        self.assertEqual(run(rows)["shuls"][0]["slots"][M]["u"], ["21:00"])
        rows = [row(1, "a", 1, slots={M: [{"t": "19:36", "n": "אולם קטן"}]})]  # שינוי בהערה בלבד: אישור, לא מסומן
        self.assertEqual(run(rows)["shuls"][0]["slots"][M]["u"], [])
        rows = [row(1, "a", 1, slots={M: [{"t": "19:40", "n": "אולם גדול"}, {"t": "נץ"}]})]
        self.assertEqual(run(rows)["shuls"][0]["slots"][M]["u"], ["נץ", "19:40"])

    def test_newest_wins_when_equal(self):
        self.assertEqual(times(run([row(1, "a", 1, times=["16:20"]), row(2, "b", 2, times=["16:25"])])), ["16:25"])

    def test_two_people_beat_one(self):
        rows = [row(1, "a", 1, times=["16:20"]), row(2, "b", 2, times=["16:20"]), row(3, "c", 3, times=["03:00"])]
        self.assertEqual(times(run(rows)), ["16:20"])

    def test_same_person_counts_once(self):
        rows = [row(1, "a", 1, times=["16:20"]), row(2, "b", 2, times=["16:25"]), row(3, "a", 3, times=["16:20"]), row(4, "b", 4, times=["16:30"])]
        self.assertEqual(times(run(rows)), ["16:30"])

    def test_delete_needs_two(self):
        self.assertEqual(run([row(1, "a", 1, times=[])])["shuls"], [])
        self.assertEqual(times(run([row(1, "a", 1, times=[]), row(2, "b", 2, times=[])])), [])

    def test_revert(self):
        rows = [row(1, "a", 1, times=["03:00"]), row(2, "b", 2, kind="revert")]
        self.assertEqual(run(rows)["shuls"], [])

    def test_close_and_reopen(self):
        rows = [row(1, "a", 1, kind="close")]
        self.assertEqual(run(rows)["shuls"], [])
        rows.append(row(2, "b", 2, kind="close"))
        self.assertEqual(run(rows)["shuls"][0]["closed"], "2026-12-02")
        rows.append(row(3, "c", 3, times=["16:20"]))
        self.assertNotIn("closed", run(rows)["shuls"][0])

    def test_cancelled_row_disappears(self):
        rows = [row(1, "a", 1, times=["16:20"]), row(2, "b", 2, times=["03:00"])]
        first = run(rows)
        self.assertEqual(times(run(rows[:1], prev=first)), ["16:20"])

    def test_official_update_is_newer(self):
        rows = [row(1, "a", 1, times=["16:20"])]
        first = run(rows)
        second = run(rows, official("16:30"), first)
        self.assertEqual(second["shuls"], [])
        self.assertEqual(run(rows, official("16:30"), second), second)  # וגם לא חוזר בהרצה הבאה
        rows.append(row(2, "b", 9, times=["16:35"]))
        self.assertEqual(times(run(rows, official("16:30"), second)), ["16:35"])

    def test_confirmation_keeps_notes_and_expires(self):
        rows = [row(1, "a", 1, times=["19:36"])]
        first = run(rows)
        self.assertNotIn("v", first["shuls"][0]["slots"][M])
        self.assertEqual(run(rows, official("16:30"), first)["shuls"], [])

    def test_add_and_duplicates(self):
        rows = [add(1, "a", 1, times=["16:20"]), add(2, "b", 2, name='ביהכ"נ שערי תפילה', lat=31.80003, times=["16:30"])]
        res = run(rows)["shuls"]
        self.assertEqual(len(res), 1)
        self.assertEqual((res[0]["id"], res[0]["new"], res[0]["slots"][M]["v"]), ("u1", True, ["16:30"]))
        other = run(rows[:1] + [add(3, "b", 2, name="חניכי הישיבות", times=["16:30"])])["shuls"]
        self.assertEqual([s["id"] for s in other], ["u1", "u3"])

    def test_update_of_new_shul(self):
        res = run([add(1, "a", 1, times=["16:20"]), row(2, "b", 2, shul="u1", times=["16:40"])])
        self.assertEqual(times(res), ["16:40"])

    def test_add_of_existing_is_update(self):
        res = run([add(1, "a", 1, name="אוהל משה", lat=31.79, lon=35.2, times=["16:20"])])["shuls"]
        self.assertEqual((len(res), res[0]["id"]), (1, "45"))

    def test_new_shul_that_nedarim_added_later(self):
        rows = [add(1, "a", 1, times=["16:20"])]
        first = run(rows)
        off = official(more=[{"id": "99", "name": "שערי תפילה", "lat": 31.8, "lon": 35.21, "prayers": {"weekday": {"mincha": ["16:45"]}}}])
        second = run(rows, off, first)
        self.assertEqual(second["shuls"], [])
        self.assertEqual(run(rows, off, second)["shuls"], [])

    def test_bad_reports_are_ignored(self):
        bad = [row(1, "a", 1, times=["25:00"]), row(2, "a", 1, times=["=1+1"]), row(3, "a", 1, shul="../x", times=["16:20"]),
               add(4, "a", 1, name="התקשרו 02-1234567", times=["16:20"]), add(5, "a", 1, name="בקרו www.x.co", times=["16:20"]),
               add(6, "a", 1, lat=48.8, lon=2.3, times=["16:20"]), add(7, "a", 1), {"r": 8}, row(9, "a", 1, shul="77", times=["16:20"])]
        self.assertEqual([clean_report(b) for b in bad[:8]], [None] * 8)
        self.assertEqual(run(bad)["shuls"], [])

    @staticmethod
    def sheet(*texts, cancel=None):
        """תשובת gviz כמו שהיא מגיעה מהגיליון. כל דיווח בדקה אחרת, היום."""
        import datetime
        import json
        n = datetime.datetime.now()
        rows = [{"c": [{"v": "Date(%d,%d,%d,0,%d,5)" % (n.year, n.month - 1, n.day, i), "f": "x"}, {"v": t}, {"v": "x"} if i == cancel else None]} for i, t in enumerate(texts)]
        table = {"cols": [{"id": "A", "label": "חותמת זמן", "type": "datetime"}, {"id": "B", "label": "דיווח", "type": "string"}, {"id": "C", "label": "לביטול"}], "rows": rows}
        return "/*O_o*/\ngoogle.visualization.Query.setResponse(%s);" % json.dumps({"version": "0.6", "status": "ok", "table": table})

    @staticmethod
    def text(id, w="a", t="16:20", shul="45"):
        return 'עדכון שעות: אוהל משה | {"kind":"update","id":"%s","w":"%s","shul":"%s","slots":{"%s":[{"t":"%s"}]}}' % (id, w, shul, M, t)

    def test_sheet(self):
        rows = parse_sheet(self.sheet("בדיקה", '{"kind":"בדיקה","id":"1234567890","slots":{}}', self.text("2000000001"), "{", self.text("2000000001", "b", "03:00"), self.text("7")))
        self.assertEqual([r["r"] for r in rows], [2000000001])  # ניסיון, שבור, מזהה כפול ומזהה קצר - נזרקים
        self.assertEqual(times(run(rows)), ["16:20"])

    def test_sheet_cancel_and_limit(self):
        self.assertEqual([r["r"] for r in parse_sheet(self.sheet(self.text("2000000001"), self.text("2000000002"), cancel=0))], [2000000002])
        many = [self.text(str(2000000000 + i), "w%d" % i) for i in range(20)]
        self.assertEqual(len(parse_sheet(self.sheet(*many))), LIMIT_SHUL)

    def test_sheet_error(self):
        with self.assertRaises(ValueError):
            parse_sheet('x({"status":"error"});')

    def test_trial_report_is_ignored(self):
        self.assertIsNone(clean_report(row(1, "a", 1, slots={M: [{"t": "16:20"}, {"t": "16:40", "n": "בדיקה"}]})))

    def test_skipped_ids(self):
        self.assertEqual([r["r"] for r in parse_sheet(self.sheet(self.text("8147761284"), self.text("2000000001")))], [2000000001])

    def test_notes_are_cleaned(self):
        r = row(1, "a", 1, slots={M: [{"t": "16:20", "n": "גבאי 052-1234567 אולם www.a.com"}]})
        self.assertEqual(clean_report(r)["slots"][M], [{"t": "16:20", "n": "גבאי אולם"}])


if __name__ == "__main__":
    unittest.main()
