"""Independent checks for A2 walking profiles and frozen scale-study appointments."""
from collections import Counter
import json
import unittest

from disruptions_v3 import HERE, empty_events
from hc23.catalog import load_catalog
from mobility_bounds_v3 import breast_and_pet_bound
from mobility_v3 import BASE, Scenario, cohort, profiles
from robust_bound_v3 import percent
from run_batch_v3 import DEFAULT, prepare
from run_mobility_v3 import scenarios, summary
from run_scale_v3 import additions


class MobilityTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        settings = json.loads(DEFAULT.read_bytes())
        row = next(r for r in settings["cases"] if r["name"] == "reserve-10")
        req, rows = prepare(load_catalog(), settings["profiles"], row, 16)
        result = dict(assignments=rows, resultStatus="FEASIBLE", pythonCheck=dict(status="PASSED"))
        cls.record = dict(case="reserve-10", request=req, response=dict(result=result))
        cls.cfg = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
        cls.clinics = {n: cohort(cls.record, n) for n in BASE}

    def test_zero_extras_reproduce_the_protected_scale_policies(self):
        for load, clinic in self.clinics.items():
            plan = Scenario(clinic, 1, 8, False)
            old = clinic.policy(additions(BASE[load][1]))
            self.assertEqual(old.capacity, plan.fixed.capacity)
            self.assertEqual(old.priority, clinic.priority)
            event = clinic.sample(self.cfg, 3121, 12)
            expected = old.execute(event)
            d, rows, actual = plan.execute(event, profiles(clinic.plan.arrivals, 3121, 12, False))
            self.assertEqual(expected, (rows, actual))
            self.assertEqual(len(rows), load+201)
            self.assertEqual(clinic.plan.arrivals, plan.clinic.plan.arrivals)
            self.assertEqual(clinic.moves["10", "11"], 480)

    def test_paired_speed_permutation_and_independent_shocks(self):
        c = self.clinics[700]
        a = profiles(c.plan.arrivals, 37, 4, True)
        self.assertEqual(Counter(a.values()), {0: 60, 1: 30, 2: 10})
        self.assertEqual(a, profiles(self.clinics[800].plan.arrivals, 37, 4, True))
        self.assertNotEqual(a, profiles(c.plan.arrivals, 37, 5, True))
        self.assertEqual(set(profiles(c.plan.arrivals, 37, 4, False).values()), {0})
        case = Scenario(c, 3, 15, True, ("121",))
        self.assertEqual(c.sample(self.cfg, 37, 4), case.clinic.sample(self.cfg, 37, 4))
        self.assertEqual(480, c.moves["10", "11"])
        self.assertEqual(900, case.clinic.moves["10", "11"])

    def test_first_walk_crossing_and_extra_lift_use_seconds(self):
        case = Scenario(self.clinics[700], 2, 10, True)
        speeds = profiles(case.clinic.plan.arrivals, 7, 9, True)
        speeds[case.pet] = 2
        dispatch, rows, events = case.execute(empty_events(), speeds)
        # Three same-zone legs of 180s and two cross-zone legs of 660s.
        self.assertEqual(dispatch.priority[case.pet], 205*60 + 3*180 + 2*660)
        self.assertEqual(dispatch.walk[case.pet], 180)
        self.assertEqual(case.checker.travel["10", "11", 2], 660)
        self.assertEqual(case.checker.travel["10", "10", 1], 150)
        case.audit(dispatch, rows, events, speeds)
        pet_start, = [s for t, _, s, _ in rows if t == case.clinic.plan.first[case.pet]]
        self.assertEqual(pet_start, 180)
        # Pretend the same schedule had taken longer to reach registration.
        altered = [row if row[0] != case.clinic.plan.first[case.pet] else
                   (row[0], row[1], row[2]-1, row[3]-1) for row in rows]
        with self.assertRaisesRegex(ValueError, "travel violation"):
            case.audit(dispatch, altered, events, speeds)

    def test_700_must_expand_121_with_fixed_appointments(self):
        self.assertEqual(percent(breast_and_pet_bound(self.clinics[700])), "94.9957%")
        with self.assertRaises(ValueError):
            breast_and_pet_bound(self.clinics[632])

    def test_mixed_audit_and_capacity_only_changes(self):
        a, b = scenarios(self.record, ["800", "800+11+161"], [1], [8], ["mixed"])
        self.assertEqual(a.clinic.plan.arrivals, b.clinic.plan.arrivals)
        self.assertEqual(b.slots, a.slots+("11", "161"))
        sample = a.clinic.sample(self.cfg, 13, 33)
        levels = profiles(a.clinic.plan.arrivals, 13, 33, True)
        d, rows, actual = b.execute(sample, levels)
        self.assertEqual(sum(d.capacity.values()), 77)
        result = b.audit(d, rows, actual, levels)
        self.assertEqual(d.run(sample), result)
        self.assertEqual(result["finish"], max(t for *_, t in rows))
        self.assertEqual(set(actual["elevator"]) - set(sample["elevator"]), set())
        with self.assertRaises(ValueError):
            b.audit(d, rows[:-1], actual, levels)

    def test_240_is_inclusive_and_late_visitors_are_not_late_sessions(self):
        case = Scenario(self.clinics[750], 1, 8, True)
        rows = [(1, 14400, 6000, 0, 0, 0, 1, 14400, 43, 0),
                (2, 14415, 18000, 1, 0, 2, 2, 14415, 43, 60)]
        report = summary(case, 91, rows)
        self.assertEqual(report[9:12], [2, 1, 50.0])
        self.assertEqual(report[14:19], [240.25, 240.25, 2.0, 1.5, 1])
        self.assertEqual(report[21], 10.0)
        with self.assertRaises(ValueError):
            summary(case, 91, rows*2)


if __name__ == "__main__":
    unittest.main()
