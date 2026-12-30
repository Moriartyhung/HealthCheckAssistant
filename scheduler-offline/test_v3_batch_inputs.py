"""Input-only checks for synthetic appointment batches, capacity and directed travel."""
import unittest

from hc_sched.v02 import canonical
from hc_sched.v02.solve import precheck
from hc_sched.v02.validate import ValidationStatus, validate_json

from catalog_cases_v3 import FIRST, LAST, LOCATION_IDS, make_request
from hc23.catalog import load_catalog
from load_cases_v3 import HORIZON, packages


class BatchInputTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.stations = load_catalog()
        cls.small = [[FIRST, "BLOOD_DRAW", LAST], [FIRST, "ABDOMINAL_US", LAST]]

    def test_add_examinations_without_removing_or_replacing_the_previous_package(self):
        exam_codes = {s.exam_code for s in self.stations if s.kind == "EXAM"}
        previous = None
        for count in (632, 700, 750, 800):
            with self.subTest(examinations=count):
                groups = packages(self.stations, count + 201)
                self.assertEqual(100, len(groups))
                self.assertEqual(count, sum(code in exam_codes for group in groups for code in group))
                self.assertEqual(1, sum("PET" in group for group in groups))
                self.assertEqual(1, sum("BREAKFAST" in group for group in groups))
                for i, group in enumerate(groups):
                    self.assertEqual((FIRST, LAST), (group[0], group[-1]))
                    self.assertEqual(len(set(group)), len(group))
                    if previous:
                        self.assertTrue(set(previous[i]) <= set(group))
                        self.assertTrue((set(group) - set(previous[i])) <= exam_codes)
                previous = groups

    def test_unchanged_previous_load_request(self):
        req = make_request("balanced-833", self.stations, packages(self.stations, 833), horizon=HORIZON, wall=20)
        # Baseline from A2 (before adding optional batch parameters).
        self.assertEqual("639b27e17ea7748e53e9f15b11136253e509b4e2dad43bca5b39507c93aafb7c", req["requestHash"])

    def test_arrival_intersects_appointments_and_does_not_change_demand(self):
        baseline = make_request("arrivals", self.stations, self.small)["input"]["payload"]
        req = make_request("arrivals", self.stations, self.small, arrivals=[0, 900],
                           appointments={1: {LAST: (1900, 3000)}}, capacities={"11": 2},
                           same_sec=60, cross_sec=480, travel_overrides={("HC_10F", "HC_11F"): 600})
        p = req["input"]["payload"]
        self.assertEqual([0, 900], [v["releaseSec"] for v in p["visits"]])
        self.assertEqual([0, 900], [v["initialObservation"]["atSec"] for v in p["visits"]])
        self.assertEqual([v["demandSource"] for v in baseline["visits"]], [v["demandSource"] for v in p["visits"]])
        self.assertEqual([c["candidateId"] for c in baseline["candidates"]],
                         [c["candidateId"] for c in p["candidates"]])
        last_id = next(e["examDefId"] for e in p["exams"] if e["examCode"] == LAST)
        for c in p["candidates"]:
            if c["visitId"] == p["visits"][1]["visitId"]:
                self.assertEqual(1900 if c["examDefId"] == last_id else 900, c["earliestSec"])
        for w in p["capacityWindows"]:
            self.assertEqual(2 if w["checkpointId"] == "11" else 1, w["capacity"])
        edges = {(e["fromLocationId"], e["toLocationId"]): e["selectedSec"] for e in p["travelEdges"]}
        a, b = LOCATION_IDS["HC_10F"], LOCATION_IDS["HC_11F"]
        self.assertEqual((60, 600, 480), (edges[a, a], edges[a, b], edges[b, a]))
        self.assertNotEqual(baseline["calendar"]["source"], p["calendar"]["source"])
        self.assertNotEqual(baseline["policies"]["travel"], p["policies"]["travel"])
        self.assertNotEqual(baseline["visits"][1]["initialObservation"]["source"],
                            p["visits"][1]["initialObservation"]["source"])
        report = validate_json(canonical.canonical_bytes(req["input"]))
        self.assertEqual(ValidationStatus.VALID, report.status, report.issues)
        self.assertEqual([], precheck(report.envelope))

    def test_invalid_inputs_are_not_silently_repaired(self):
        for total in (631, 833.5, 99999):
            with self.subTest(total=total), self.assertRaises(ValueError):
                packages(self.stations, total)
        for options in (
            {"arrivals": [0]}, {"arrivals": [-1, 0]}, {"arrivals": [False, 0]},
            {"arrivals": [0, HORIZON]}, {"arrivals": [0, HORIZON - 1]},
            {"capacities": {"unknown": 2}}, {"capacities": {"11": 0}}, {"capacities": {"11": True}},
            {"same_sec": -1}, {"cross_sec": 1.5}, {"travel_overrides": {("HC_10F", "HC_11F"): -1}},
            {"travel_overrides": {("HC_10F", "unknown"): 60}},
        ):
            with self.subTest(options=options), self.assertRaises(ValueError):
                make_request("invalid", self.stations, self.small, horizon=HORIZON, **options)


if __name__ == "__main__":
    unittest.main()
