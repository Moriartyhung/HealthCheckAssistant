"""A2 coverage, matched demand and warm-start checks without running the full load suite."""
from collections import Counter
import json
import unittest

from hc23.bounds import analytic_bounds
from hc23.catalog import _DEMO, load_catalog
from hc23.greedy import check_rows
from hc23.instance import from_payload
from load_cases_v3 import BLOOD, HORIZON, LOADS, cases, packages
from load_hint_v3 import LoadHint


class LoadTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.stations = load_catalog()
        cls.payloads = {name: req["input"]["payload"] for name, req in cases(cls.stations)}

    def test_visit_sizes_match_the_old_demo_at_632_then_demand_only_grows(self):
        legacy = json.loads(_DEMO.read_bytes())["input"]["payload"]
        old_sizes = Counter(t["visitId"] for t in legacy["tasks"] if t["selectionDecision"] == "SELECTED")
        previous = None
        for size in LOADS:
            groups = packages(self.stations, size)
            self.assertEqual(100, len(groups))
            self.assertEqual(size, sum(map(len, groups)))
            if previous is None:
                self.assertEqual(Counter(old_sizes.values()), Counter(map(len, groups)))
            else:
                self.assertTrue(all(set(a) <= set(b) for a, b in zip(previous, groups, strict=True)))
            previous = groups

    def test_all_choices_preserved_and_service_counts_explicit(self):
        for name, p in self.payloads.items():
            with self.subTest(case=name):
                selected = [t for t in p["tasks"] if t["selectionDecision"] == "SELECTED"]
                self.assertEqual(int(name.split("-")[1]), len(selected))
                self.assertEqual(100, len(p["tasks"]) - len(selected))
                by_exam = {e["examDefId"]: e for e in p["exams"]}
                self.assertEqual(201, sum(by_exam[t["examDefId"]]["kind"] == "SERVICE" for t in selected))
                expected = {(t["taskId"], s.code) for t in selected for s in self.stations
                            if by_exam[t["examDefId"]]["examCode"] == s.exam_code}
                self.assertCountEqual(expected, [(c["taskId"], c["checkpointId"]) for c in p["candidates"]])
                self.assertTrue(all(t["earliestStartSec"] == 0 and t["latestEndSec"] == HORIZON
                                    for t in p["tasks"]))
                self.assertTrue(all(w["capacity"] == 1 for w in p["capacityWindows"]))

    def test_lower_bounds_identify_different_bottlenecks(self):
        bounds = {name: analytic_bounds(from_payload(p)) for name, p in self.payloads.items()}
        self.assertEqual(14984, bounds["balanced-833"]["deskBound"])
        self.assertGreater(bounds[BLOOD]["makespanAnalytic"], HORIZON)
        self.assertLess(bounds[BLOOD]["deskBound"], HORIZON)
        for size in (632, 650, 700):
            self.assertLessEqual(bounds[f"balanced-{size}"]["makespanAnalytic"], HORIZON)

    def test_hint_is_checked_and_does_not_change_demand(self):
        payload = self.payloads["balanced-632"]
        original = json.dumps(payload)
        hint = LoadHint(payload)
        rows = hint.best_hint()
        self.assertIsNotNone(rows)
        self.assertEqual(original, json.dumps(payload))
        self.assertEqual(632, len(rows))
        self.assertTrue(check_rows(hint.inst, rows))
        self.assertEqual(43, len({r["checkpointId"] for r in rows}))
        self.assertLessEqual(max(r["endSec"] for r in rows), HORIZON)
        rows[0]["endSec"] += 1
        self.assertFalse(check_rows(hint.inst, rows))


if __name__ == "__main__":
    unittest.main()
