"""Regression checks for the offline V3 input audit. No solver or database required."""
from collections import Counter
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from hc23 import catalog


class CatalogCases(unittest.TestCase):
    def test_preserves_source_order_estimates_and_alternative_stations(self):
        stations = catalog.load_catalog()
        self.assertEqual(43, len(stations))
        self.assertEqual(43, len({s.code for s in stations}))
        self.assertEqual(["61", "42", "71"], [s.code for s in stations[9:12]])
        self.assertEqual(["161", "162", "163", "164"],
                         [s.code for s in stations if s.exam_code == "VISION"])
        by_exam = {s.exam_code: s for s in stations}
        self.assertEqual(28, len(by_exam))
        self.assertEqual({"REGISTRATION", "CHECKOUT", "BREAKFAST"},
                         {code for code, s in by_exam.items() if s.kind == "SERVICE"})
        self.assertEqual("身高體重血壓", by_exam["ANTHROPOMETRY_BP"].exam_name)
        self.assertEqual(621 * 60, sum(s.duration_sec for s in by_exam.values()))
        self.assertEqual(10_800, by_exam["PET"].duration_sec)
        self.assertIsNone(by_exam["PET"].location)
        self.assertEqual({"HC_10F": 33, "HC_11F": 4, "RADIOLOGY": 3, "HC_7F": 1, "HC_8F": 1, None: 1},
                         Counter(s.location for s in stations))

    def test_missing_or_corrupt_manifest_is_rejected(self):
        original = catalog._MANIFEST.read_text(encoding="utf-8-sig")
        blood = "| 29 | 171 | 抽血 | BLOOD_DRAW | 5 | 300 | HC_10F |"
        errors = [
            (blood, "", "section 5"),
            (blood, blood.replace("171", "161"), "line 29"),
            (blood, blood.replace("抽血", "視力"), "line 29"),
            (blood, blood.replace("BLOOD_DRAW", "VISION"), "incorrect exam"),
            (blood, blood.replace("300", "5"), "minutes and seconds"),
            (blood, blood.replace("HC_10F", "HC_11F"), "incorrect location"),
            ("NULL（PET未知）", "HC_8F", "incorrect location"),
            ("| 檢驗大樓 | NULL |", "| 檢驗大樓 | 10F |", "location definitions"),
            ("| VISION | 視力 | EXAM |", "| VISION | 視力 | SERVICE |", "kind"),
        ]
        with TemporaryDirectory() as directory:
            path = Path(directory) / "manifest.md"
            for before, after, error in errors:
                with self.subTest(after=after):
                    self.assertIn(before, original)
                    path.write_text(original.replace(before, after, 1), encoding="utf-8")
                    with self.assertRaisesRegex(ValueError, error):
                        catalog.load_catalog(manifest=path)

    def test_draft_must_match_station_durations_and_counts(self):
        draft = json.loads(catalog._DRAFT.read_bytes())
        with TemporaryDirectory() as directory:
            path = Path(directory) / "draft.json"
            draft["HC_OFFERING"][0]["DURATION_SEC"] = 1
            path.write_text(json.dumps(draft), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "duration mismatch"):
                catalog.load_catalog(draft_file=path)
            draft["HC_OFFERING"].append(draft["HC_OFFERING"][0])
            path.write_text(json.dumps(draft), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "HC_OFFERING"):
                catalog.load_catalog(draft_file=path)

    def test_git_eol_changes_are_accepted_but_source_drift_is_not(self):
        raw = catalog._CHECKPOINTS.read_bytes().replace(b"\r\n", b"\n")
        with TemporaryDirectory() as directory:
            path = Path(directory) / "checkpoint.txt"
            path.write_bytes(raw)
            lf = catalog.load_catalog(checkpoints=path)
            path.write_bytes(raw.replace(b"\n", b"\r\n"))
            self.assertEqual(lf, catalog.load_catalog(checkpoints=path))
            path.write_bytes(raw.replace(b";171;5", b";171;6"))
            with self.assertRaisesRegex(ValueError, "line 29"):
                catalog.load_catalog(checkpoints=path)
            path.write_bytes(raw.replace(b"\n\n", b"\n", 1))
            with self.assertRaisesRegex(ValueError, "line 33"):
                catalog.load_catalog(checkpoints=path)
            path.write_bytes(raw.replace(b"PET;801;180", b""))
            with self.assertRaisesRegex(ValueError, "found 42"):
                catalog.load_catalog(checkpoints=path)
            path.write_bytes(raw.removeprefix(b"\xef\xbb\xbf"))
            with self.assertRaisesRegex(ValueError, "digest"):
                catalog.load_catalog(checkpoints=path)

    def test_v23_summary_only_counts_selected_tasks_as_work(self):
        self.assertEqual({
            "visits": 100, "stations": 12, "exams": 10, "locations": 4, "tasks": 732,
            "selected": 632, "excluded": 100, "candidates": 832, "min_selected": 5, "max_selected": 8,
        }, catalog.demo_summary())

    def test_excluded_task_must_not_have_candidates(self):
        fixture = json.loads(catalog._DEMO.read_text(encoding="utf-8"))
        payload = fixture["input"]["payload"]
        declined = next(t for t in payload["tasks"] if t["selectionDecision"] == "EXCLUDED")
        payload["candidates"][0]["taskId"] = declined["taskId"]
        with TemporaryDirectory() as directory:
            path = Path(directory) / "fixture.json"
            path.write_text(json.dumps(fixture), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "candidate"):
                catalog.demo_summary(path)


if __name__ == "__main__":
    unittest.main()
