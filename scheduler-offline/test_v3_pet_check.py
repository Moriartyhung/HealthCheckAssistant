"""Independent checks of PET pre-opening clocks, split coverage and profile-dependent travel."""
from copy import copy
import json
import unittest

from check_pet_v3 import check
from disruptions_v3 import empty_events
from hc23.catalog import load_catalog
from mobility_v3 import Scenario, cohort, profiles
from run_batch_v3 import DEFAULT, prepare


class PetCheckTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        config = json.loads(DEFAULT.read_bytes())
        case = next(row for row in config["cases"] if row["name"] == "reserve-10")
        req, rows = prepare(load_catalog(), config["profiles"], case, 16)
        result = dict(assignments=rows, resultStatus="FEASIBLE", pythonCheck=dict(status="PASSED"))
        cls.c = cohort(dict(case="reserve-10", request=req, response=dict(result=result)), 632)
        cls.pet, = [v for v, code in cls.c.keys.values() if code == "PET"]
        cls.ids = {code: t for t, (v, code) in cls.c.keys.items() if v == cls.pet}
        cls.capacity = cls.c.audit.capacity

    def solo(self, release, speed, late=0, blood_over=0, pause=0):
        rows = []
        now = release + late
        for code, station, minutes, move in (("REGISTRATION", "11", 5, 2), ("BLOOD_DRAW", "171", 5, 2),
                                             ("ECG", "191", 10, 2), ("PET", "801", 180, 10),
                                             ("CHECKOUT", "141", 5, 10)):
            start = now + 60*move + speed*30
            now = start + 60*minutes
            if code == "BLOOD_DRAW":
                now += blood_over
            if code == "PET":
                now += pause
            rows.append((self.ids[code], station, start, now))
        return rows

    def test_negative_times_with_main_clock_outage(self):
        events = dict(empty_events(), late={self.pet: 60}, overrun={self.ids["BLOOD_DRAW"]: 120},
                      outages=[("801", 1800, 2700)])
        for early in (900, 1800, 2700):
            rows = self.solo(-early, 2, 60, 120, 900)
            stats = check(self.c, {self.pet: -early}, {self.pet: 2}, self.capacity, events, reversed(rows))
            self.assertEqual(stats, dict(finish=236*60+180+900-early, late_visits=0, wait=900))
            with self.assertRaises(ValueError):
                check(self.c, {self.pet: -early}, {self.pet: 2}, self.capacity, events,
                      self.solo(-early, 2, 60, 120, 0))
        self.assertEqual(events["outages"], [("801", 1800, 2700)])

    def test_shifted_deadline_is_inclusive(self):
        for delta in (0, 1):
            rows = self.solo(-900, 0)
            t, s, _, _ = rows[-1]
            rows[-1] = (t, s, 14100+delta, 14400+delta)
            out = check(self.c, {self.pet: -900}, {self.pet: 0}, self.capacity, empty_events(), rows)
            self.assertEqual((out["finish"], out["late_visits"]), (14400+delta, delta))

    def test_travel_and_release_validation(self):
        for t, speed in ((0, 0), (-900, 1), (-900, 3), (-45, 0)):
            with self.assertRaises(ValueError):
                check(self.c, {self.pet: t}, {self.pet: speed}, self.capacity, empty_events(), self.solo(-900, 0))
        with self.assertRaises(ValueError):
            check(self.c, {}, {}, self.capacity, empty_events(), [])

    def test_full_rebook_and_split_must_cover_their_own_tasks(self):
        case = Scenario(self.c, 2, 10, True)
        levels = profiles(self.c.plan.arrivals, 1, 1, True)
        arrivals = self.c.plan.arrivals.copy()
        first = next(v for v, t in arrivals.items() if not t and v != self.pet)
        last = next(v for v, t in arrivals.items() if t == 5400)
        arrivals[first], arrivals[last] = arrivals[last], arrivals[first]
        case.clinic.plan = copy(case.clinic.plan)
        case.clinic.plan.arrivals = arrivals
        d, rows, events = case.execute(empty_events(), levels)
        out = check(self.c, arrivals, levels, d.capacity, events, rows)
        self.assertEqual(out["finish"], max(r[-1] for r in rows))
        # Force the first wave, including PET, into one eligible registration
        # desk at the same time. This exceeds its parallel service capacity.
        first_wave = {self.c.plan.first[v] for v, time in arrivals.items() if time == 0}
        overlap = [(t, "11", 180, 480) if t in first_wave else (t, s, start, end)
                   for t, s, start, end in rows]
        with self.assertRaisesRegex(ValueError, "capacity exceeded"):
            check(self.c, arrivals, levels, d.capacity, events, overlap)
        with self.assertRaises(ValueError):
            check(self.c, self.c.plan.arrivals, levels, d.capacity, events, rows)

        main = {v: t for v, t in arrivals.items() if v != self.pet}
        other = [r for r in rows if r[0] not in self.ids.values()]
        both = dict(events, late={self.pet: 60}, overrun={self.ids["PET"]: 60})
        self.assertEqual(check(self.c, main, levels, d.capacity, both, other),
                         check(self.c, main, levels, d.capacity, events, other))
        for wrong in (other[:-1], rows, other + other[:1]):
            with self.assertRaises(ValueError):
                check(self.c, main, levels, d.capacity, events, wrong)
        with self.assertRaises(ValueError):
            check(self.c, arrivals, levels, d.capacity, events, other)
        del main[first]
        with self.assertRaises(ValueError):
            check(self.c, main, levels, d.capacity, events, other)


if __name__ == "__main__":
    unittest.main()
