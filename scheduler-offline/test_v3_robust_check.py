"""Unit checks for changed routes, capacity and realized disruptions."""
import unittest

from catalog_cases_v3 import FIRST, LAST, make_request
from check_robust_v3 import RobustChecker
from hc23.catalog import load_catalog


def request(groups, **options):
    return dict(request=make_request("robust-check", load_catalog(), groups, same_sec=60, cross_sec=480,
                                     horizon=14400, **options))


class RobustCheckTests(unittest.TestCase):
    def setUp(self):
        self.record = request([[FIRST, "ABDOMINAL_US", "BLOOD_DRAW", LAST]], arrivals=[60],
                              travel_overrides={("HC_10F", "HC_11F"): 600, ("HC_11F", "HC_10F"): 420})
        self.audit = RobustChecker(self.record)
        self.capacity = self.audit.capacity.copy()
        self.events = dict(late={"1000": 60}, overrun={"2002": 60}, elevator={"2001": 90, "2003": 30},
                           outages=[("303", 2000, 2120), ("303", 1700, 1760)])
        # Blood draw before abdominal ultrasound. The ultrasound resumes twice.
        self.rows = [("2000", "12", 180, 480), ("2002", "171", 540, 900),
                     ("2001", "303", 1590, 2370), ("2003", "142", 2850, 3150)]

    def test_changed_order_and_parallel_station(self):
        self.assertEqual(self.audit.check(self.capacity, self.events, reversed(self.rows)),
                         {"finish": 3150, "late_visits": 0, "wait": 210})
        events = dict(self.events, outages=[])
        other = self.rows[:2] + [("2001", "302", 1590, 2190), self.rows[-1]]
        self.assertEqual(self.audit.check(self.capacity, events, other)["wait"], 210)
        # An explicit clinical constraint, if present, must still win over reordering.
        self.record["request"]["input"]["payload"]["constraints"].append(
            dict(type="PRECEDENCE", fromTaskId="2001", toTaskId="2002",
                 fromAnchor="END", toAnchor="START", minLagSec=0, maxLagSec=None))
        with self.assertRaisesRegex(ValueError, "precedence"):
            RobustChecker(self.record).check(self.capacity, self.events, other)

    def test_wrong_task_or_station(self):
        for rows in (self.rows[:3], self.rows + self.rows[:1], self.rows + [("2004", "11", 4000, 4300)],
                     self.rows[:2] + [("2001", "21", 1590, 2190), self.rows[-1]]):
            with self.assertRaises(ValueError):
                self.audit.check(self.capacity, self.events, rows)

    def test_late_initial_release_and_both_travel_directions(self):
        for i in (0, 1, 2, 3):
            tid, station, start, end = self.rows[i]
            # The last task alone has a 30 second queue.
            delta = 31 if i == 3 else 1
            rows = self.rows.copy()
            rows[i] = tid, station, start - delta, end - delta
            with self.assertRaisesRegex(ValueError, "arrival or travel"):
                self.audit.check(self.capacity, self.events, rows)

    def test_invalid_events_and_observing_overtime(self):
        for event in (dict(elevator={"2002": 1}), dict(overrun={"2000": 1}), dict(late={"1000": -1}),
                      dict(overrun={"2002": 59}), dict(outages=[("303", 1590, 1770)]),
                      dict(outages=[("303", 2190, 2370)]), dict(outages=[("12", 10, 20), ("12", 15, 30)])):
            with self.assertRaises(ValueError):
                self.audit.check(self.capacity, dict(self.events, **event), self.rows)
        for seconds in (0, 1):
            rows = self.rows[:3] + [("2003", "142", 14100 + seconds, 14400 + seconds)]
            result = self.audit.check(self.capacity, self.events, rows)
            self.assertEqual((result["finish"], result["late_visits"]), (14400 + seconds, seconds))

    def test_unknown_floor_does_not_trigger_elevator(self):
        audit = RobustChecker(request([[FIRST, "CT", LAST]]))
        rows = [("2000", "11", 60, 360), ("2001", "401", 870, 1470), ("2002", "141", 1950, 2250)]
        events = dict(late={}, overrun={}, elevator={}, outages=[])
        self.assertEqual(audit.check(audit.capacity, events, rows)["wait"], 30)
        with self.assertRaisesRegex(ValueError, "elevator"):
            audit.check(audit.capacity, dict(events, elevator={"2001": 30}), rows)

    def test_separate_visits_compete_for_station(self):
        audit = RobustChecker(request([[FIRST, "ENT", LAST]] * 2))
        events = dict(late={}, overrun={}, elevator={}, outages=[])
        rows = [("2000", "11", 60, 360), ("2001", "41", 420, 1020), ("2002", "141", 1080, 1380),
                ("2004", "12", 60, 360), ("2005", "41", 420, 1020), ("2006", "142", 1080, 1380)]
        for capacity in (audit.capacity, dict(audit.capacity, **{"41": 0}),
                         dict(audit.capacity, unknown=2), {"41": 2}):
            with self.assertRaises(ValueError):
                audit.check(capacity, events, rows)
        self.assertEqual(audit.check(dict(audit.capacity, **{"41": 2}), events, rows)["wait"], 0)
        rows[4:] = [("2005", "41", 1020, 1620), ("2006", "142", 1680, 1980)]
        self.assertEqual(audit.check(audit.capacity, events, rows)["wait"], 600)


if __name__ == "__main__":
    unittest.main()
