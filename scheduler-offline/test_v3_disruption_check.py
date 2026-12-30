"""Independent execution checks using a short synthetic cross-floor visit."""
import unittest

from catalog_cases_v3 import FIRST, LAST, make_request
from check_disruptions_v3 import Checker, check
from hc23.catalog import load_catalog


def fixture(count=1):
    groups = [[FIRST, "ABDOMINAL_US", LAST]] * count
    req = make_request("audit", load_catalog(), groups, same_sec=60, cross_sec=480, horizon=14400)
    rows = []
    for c in req["input"]["payload"]["candidates"]:
        if c["checkpointId"] in ("11", "301", "141"):
            i = len(rows) % 3
            start = (60, 840, 1920)[i] + len(rows) // 3 * 600
            rows.append(dict(c, orderNo=str(i + 1), startSec=start, endSec=start + c["durationSec"]))
    return {"request": req, "response": {"result": {"assignments": rows}}}


class ExecutionCheckTests(unittest.TestCase):
    def setUp(self):
        self.record = fixture()
        self.audit = Checker(self.record).check
        self.events = dict(late={}, overrun={}, elevator={}, outages=[])
        self.rows = [("2000", 60, 360), ("2001", 840, 1440), ("2002", 1920, 2220)]

    def test_all_shocks_with_repeated_pauses(self):
        events = dict(late={"1000": 60}, overrun={"2001": 30}, elevator={"2001": 90},
                      outages=[("301", 1600, 1660), ("301", 1200, 1500)])
        rows = [("2000", 120, 420), ("2001", 990, 1980), ("2002", 2500, 2800)]
        # Two pauses cost 360 seconds, final desk queue costs 40.
        self.assertEqual(check(self.record, events, rows), {"finish": 2800, "late_visits": 0, "wait": 400})
        with self.assertRaises(ValueError):
            self.audit(events, [rows[0], ("2001", 990, 1620), rows[2]])

    def test_exact_time_boundaries_and_overtime(self):
        self.events["outages"] = [("301", 0, 840), ("301", 1440, 1600)]
        for extra in (0, 1):
            rows = self.rows[:2] + [("2002", 14100 + extra, 14400 + extra)]
            self.assertEqual(self.audit(self.events, rows)["late_visits"], extra)
        for outage in [("301", 840, 900), ("301", 1439, 1490), ("301", 100, 840)]:
            with self.assertRaises(ValueError):
                self.audit(dict(self.events, outages=[*self.events["outages"], outage]), self.rows)

    def test_wrong_route_or_demand_is_rejected(self):
        for rows in (self.rows[:-1], self.rows * 2, self.rows + [("2003", 2220, 2221)],
                     [self.rows[0], ("2001", 839, 1439), self.rows[2]]):
            with self.assertRaises(ValueError):
                self.audit(self.events, rows)
        self.record["response"]["result"]["assignments"][1]["checkpointId"] = "141"
        with self.assertRaises(ValueError):
            Checker(self.record)

    def test_ineligible_or_unaccounted_delays(self):
        for event in [dict(late={"1000": 1}), dict(elevator={"2001": 1}), dict(elevator={"2000": 1}),
                      dict(overrun={"2000": 1}), dict(overrun={"2001": -1}), dict(late={"9999": 1})]:
            with self.assertRaises(ValueError):
                self.audit(dict(self.events, **event), self.rows)

    def test_capacity_allows_touching_intervals_only(self):
        record = fixture(2)
        rows = [(a["taskId"], a["startSec"], a["endSec"]) for a in record["response"]["result"]["assignments"]]
        checker = Checker(record)
        checker.check(self.events, rows)
        rows[3] = ("2004", 659, 959)
        rows[4] = ("2005", 1439, 2039)
        with self.assertRaisesRegex(ValueError, "capacity"):
            checker.check(self.events, rows)
        for w in record["request"]["input"]["payload"]["capacityWindows"]:
            if w["checkpointId"] == "301":
                w["capacity"] = 2
        check(record, self.events, rows)


if __name__ == "__main__":
    unittest.main()
