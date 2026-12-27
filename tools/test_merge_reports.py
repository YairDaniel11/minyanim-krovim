#!/usr/bin/env python3
"""בדיקות ל-merge_reports.py:  python tools/test_merge_reports.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from merge_reports import clean_report, merge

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
        self.assertEqual(s["slots"], {M: {"v": ["שקיעה-15"], "date": "2026-12-01", "by": 1, "base": "19:36"}})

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


if __name__ == "__main__":
    unittest.main()
