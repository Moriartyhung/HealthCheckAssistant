"""Fixture completeness and failure classification, including a real CP-SAT smoke test."""
from collections import defaultdict
from copy import deepcopy
import unittest

from hc_sched.v02 import canonical

from catalog_cases_v3 import cases, PARALLEL, SCALES, SHORT
from hc23.catalog import load_catalog
from run_catalog_v3 import verify
from strategy_v23 import solve


class CatalogScheduleCases(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.stations = load_catalog()
        cls.requests = dict(cases(cls.stations))

    def test_full_catalog_and_all_alternatives_for_every_selected_task(self):
        by_type = defaultdict(set)
        for station in self.stations:
            by_type[station.exam_code].add(station.code)
        probes = {f"station-{s.code}" for s in self.stations}
        expected = {"package-08", "package-14", "package-15", "package-20", "package-28",
                    "cohort-mixed", PARALLEL, "cohort-30", "cohort-50", "cohort-100", SHORT}
        self.assertEqual(probes | expected, set(self.requests))
        for name in expected:
            with self.subTest(case=name):
                p = self.requests[name]["input"]["payload"]
                codes = {e["examDefId"]: e["examCode"] for e in p["exams"]}
                self.assertEqual(set(by_type), set(codes.values()))
                candidates = defaultdict(list)
                for c in p["candidates"]:
                    candidates[c["taskId"]].append(c["checkpointId"])
                selected = set()
                for task in p["tasks"]:
                    code = codes[task["examDefId"]]
                    eligible = set()
                    if task["selectionDecision"] == "SELECTED":
                        eligible = by_type[code]
                        selected.add(code)
                    self.assertCountEqual(eligible, candidates[task["taskId"]])
                if name in {"cohort-mixed", *SCALES, "package-28", SHORT}:
                    self.assertEqual(set(by_type), selected)
                if name in SCALES:
                    self.assertEqual(SCALES[name], len(p["visits"]))
                    self.assertLessEqual(len(p["tasks"]), 800)
                    self.assertLessEqual(len(p["candidates"]), 1000)

    def test_simultaneous_demand_uses_every_station_in_one_schedule(self):
        req = self.requests[PARALLEL]
        p = req["input"]["payload"]
        self.assertEqual((10, 67, 133), (len(p["visits"]), len(p["tasks"]), len(p["candidates"])))
        reply = solve(canonical.canonical_bytes(req))
        verify(PARALLEL, req, reply)
        rows = reply["result"]["assignments"]
        self.assertEqual(57, len(rows))
        self.assertLessEqual(max(r["endSec"] for r in rows), 14400)
        self.assertEqual({s.code for s in self.stations}, {r["checkpointId"] for r in rows})

    def test_infeasibility_is_distinct_from_input_rejection(self):
        req = self.requests[SHORT]
        reply = solve(canonical.canonical_bytes(req))
        verify(SHORT, req, reply)
        self.assertEqual("INFEASIBLE", reply["result"]["resultStatus"])
        changed = deepcopy(req)
        changed["input"]["payload"]["tasks"].pop()
        with self.assertRaisesRegex(ValueError, "input rejected: REQUEST_HASH_MISMATCH"):
            verify(SHORT, changed, solve(canonical.canonical_bytes(changed)))

    def test_unknown_failed_check_and_duplicate_are_not_success(self):
        name = "package-08"
        req = self.requests[name]
        reply = solve(canonical.canonical_bytes(req))
        verify(name, req, reply)
        result = reply["result"]
        status = result["resultStatus"]
        result["resultStatus"] = "UNKNOWN"
        with self.assertRaisesRegex(ValueError, "solver returned UNKNOWN"):
            verify(name, req, reply)
        result["resultStatus"] = "CHECK_FAILED"
        result["pythonCheck"]["status"] = "FAILED"
        with self.assertRaisesRegex(ValueError, "check failed"):
            verify(name, req, reply)
        result["resultStatus"] = status
        result["pythonCheck"]["status"] = "PASSED"
        result["assignments"][0] = result["assignments"][1]
        with self.assertRaisesRegex(ValueError, "duplicate"):
            verify(name, req, reply)


if __name__ == "__main__":
    unittest.main()
