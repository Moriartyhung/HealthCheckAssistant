"""End-to-end checks for replaceable synthetic demand, staggered arrivals and waiting."""
from copy import deepcopy
import csv
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from hc_sched.v02 import canonical
from hc23.catalog import load_catalog
from export_batch_v3 import export
from run_batch_v3 import DEFAULT, demand, input_tokens, measure, prepare
from strategy_v23 import solve


class BatchRunnerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.stations = load_catalog()
        cls.profiles = {"small": {"11": 2}}
        cls.case = dict(name="custom", profile="small", batchMinutes=5, sameSec=60, crossSec=480,
                        travel=[["HC_10F", "HC_11F", 600], ["HC_11F", "HC_10F", 420]],
                        groups=[["ABDOMINAL_US"], ["BLOOD_DRAW", "HEARING"], ["VISION"],
                                ["BODY_FAT"], ["XRAY"], ["MRI"]])

    def test_custom_mix_and_different_directions(self):
        req, hint = prepare(self.stations, self.profiles, self.case, 5)
        self.assertIsNotNone(hint)
        reply = solve(canonical.canonical_bytes(dict(request=req, assignments=hint)))
        res = reply["result"]
        self.assertIn(res["resultStatus"], {"FEASIBLE", "OPTIMAL"})
        m = measure(req["input"]["payload"], res["assignments"])
        self.assertEqual((6, 7, 19), (m["visits"], m["exams"], m["selected"]))
        self.assertEqual({0: 4, 300: 2}, m["arrivalWaves"])
        self.assertEqual(m["staySec"], int(res["solver"]["objectiveValue"]))
        # Four cross-area legs, one pair to 11F and one pair to radiology.
        self.assertEqual(600 + 420 + 2 * 480 + 15 * 60, m["travelSec"])

    def test_wait_deducts_travel_including_the_initial_leg(self):
        req, _ = prepare(self.stations, {"small": {}}, dict(self.case, groups=[["ABDOMINAL_US"]]), 5)
        p = req["input"]["payload"]
        ids = [c["locationId"] for c in p["candidates"]]
        rows = [dict(visitId="1000", locationId=loc, startSec=start, endSec=end, checkpointId="11")
                for loc, start, end in [(ids[0], 180, 480), (ids[3], 1200, 1800), (ids[-1], 2280, 2580)]]
        m = measure(p, rows)
        self.assertEqual((120, 180, 300, 1080, 2580),
                         (m["preWaitSec"], m["postWaitSec"], m["p95WaitSec"], m["travelSec"], m["staySec"]))
        rows[1]["startSec"] = 1079
        with self.assertRaises(ValueError):
            measure(p, rows)
        self.assertNotIn("preWaitSec", measure(p, []))

    def test_export_counts_wait_over_an_hour_once_per_visit_and_leaves_unknown_blank(self):
        req, _ = prepare(self.stations, {"small": {}}, dict(self.case, groups=[["ABDOMINAL_US"]]), 5)
        p = req["input"]["payload"]
        locations = {s["checkpointId"]: s["locationId"] for s in p["stations"]}
        # Two waits of 30 minutes. The first run adds one second to the final wait.
        rows = [dict(visitId="1000", orderNo=i, checkpointId=code, locationId=locations[code],
                     startSec=start, endSec=end)
                for i, (code, start, end) in enumerate(
                    [("11", 1860, 2160), ("301", 4560, 5160), ("141", 5581, 5881)], 1)]
        def record(name, assignments):
            result = dict(resultStatus="FEASIBLE" if assignments else "UNKNOWN", assignments=assignments)
            return json.dumps(dict(case=name, request=req, response=dict(result=result)))

        records = [record("above", rows)]
        rows[-1].update(startSec=5580, endSec=5880)
        records.extend([record("exact", rows), record("unknown", [])])
        with TemporaryDirectory() as tmp:
            source = Path(tmp) / "results.jsonl"
            source.write_text("\n".join(records), encoding="utf-8")
            export(source)
            with source.with_suffix(".csv").open(encoding="utf-8-sig") as f:
                summary = list(csv.DictReader(f))
            self.assertEqual(["1", "0", ""], [r["總等待超過60分鐘人數"] for r in summary])
            self.assertFalse((source.parent / "results-unknown.csv").exists())

    def test_aligned_bookings_preserve_requests_and_respect_arrivals(self):
        before = deepcopy(self.case)
        req, hint = prepare(self.stations, self.profiles, dict(self.case, align=True), 5)
        self.assertEqual(self.case, before)
        self.assertIsNotNone(hint)
        self.assertTrue(all(v["releaseSec"] % 300 == 0 for v in req["input"]["payload"]["visits"]))
        self.assertEqual(19, len(hint))

    def test_invalid_groups_or_parameters_never_silently_change_demand(self):
        for args in (dict(groups=[["MRI", "MRI"]]), dict(groups=[["UNKNOWN"]]),
                     dict(groups=[["REGISTRATION"]]), dict(groups=[]), dict(exams=800),
                     dict(batchMinutes=-1), dict(batchMinutes=True), dict(sameSec=-1),
                     dict(travel=[["HC_10F", "HC_11F", 15]] * 2), dict(align="false"),
                     dict(misspeltSetting=True)):
            with self.subTest(args=args), self.assertRaises(ValueError):
                prepare(self.stations, self.profiles, dict(self.case, **args), 5)

    def test_stock_cases_have_all_types_and_an_explicit_replay_budget(self):
        config = json.loads(DEFAULT.read_bytes())
        codes = {s.exam_code for s in self.stations}
        for n in {case["exams"] for case in config["cases"]}:
            groups = demand(self.stations, {"exams": n})
            self.assertEqual(codes, {k for g in groups for k in g})
        self.assertEqual(12, input_tokens({"a": [1, 2], "b": [None, True]}))


if __name__ == "__main__":
    unittest.main()
