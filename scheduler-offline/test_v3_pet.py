"""Regression tests for speed-aware booking and PET session accounting."""
from collections import Counter
import json
import unittest
from unittest.mock import patch

from check_pet_v3 import check
from disruptions_v3 import HERE, empty_events
from hc23.catalog import load_catalog
from mobility_v3 import BASE, Scenario, cohort, profiles
from pet_v3 import EARLY, SPLIT, Study, book
from run_batch_v3 import DEFAULT, prepare
from run_pet_v3 import summary


class PetStudyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        settings = json.loads(DEFAULT.read_bytes())
        case = next(row for row in settings["cases"] if row["name"] == "reserve-10")
        req, rows = prepare(load_catalog(), settings["profiles"], case, 16)
        result = dict(assignments=rows, resultStatus="FEASIBLE", pythonCheck=dict(status="PASSED"))
        record = dict(case="reserve-10", request=req, response=dict(result=result))
        cls.clinics = {n: cohort(record, n) for n in BASE}
        cls.cfg = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]

    def test_fixed_zero_replays_mobility_and_demand_exactly(self):
        for load, clinic in self.clinics.items():
            with self.subTest(load=load):
                study = Study(clinic, 0, "fixed")
                previous = Scenario(clinic, 2, 10, True)
                levels = profiles(clinic.plan.arrivals, 17, 3, True)
                sample = clinic.sample(self.cfg, 17, 3)
                old, expected, actual = previous.execute(sample, levels)
                arrivals, policy, rows, events = study.schedule(sample, levels)
                self.assertEqual(arrivals, clinic.plan.arrivals)
                self.assertEqual(policy.capacity, old.capacity)
                self.assertEqual((rows, events), (expected, actual))
                prior = previous.observe(sample, 17, 3)
                obs = study.observe(self.cfg, 17, 3)
                self.assertEqual(obs[3:6], (prior[1], prior[2], prior[8]))
                self.assertEqual((obs[2], obs[6], obs[7]), (prior[7], 0, prior[6]))

    def test_only_pet_moves_under_fixed_booking(self):
        c = self.clinics[632]
        before = c.plan.arrivals.copy()
        levels = profiles(before, 47, 1, True)
        for minutes in EARLY:
            study = Study(c, minutes, "fixed")
            times, _, _, _ = study.schedule(empty_events(), levels)
            self.assertEqual(times, {**before, study.pet: -60*minutes})
            _, other, pet_end, span, *_ = study.observe(self.cfg, 47, 1)
            self.assertEqual(span, max(other, pet_end) + 60*minutes)
        self.assertEqual(c.plan.arrivals, before)

    def test_booking_depends_on_known_speed_only_when_enabled(self):
        study = Study(self.clinics[700], 15, "open-mix3")
        c, pet = study.main, study.pet
        levels = profiles(c.plan.arrivals, 27, 2, True)
        standard = dict.fromkeys(levels, 0)
        waves = {600*i: 10 for i in range(9)}
        waves.update({5400: 9, -900: 1})
        for rule in ("mix0", "mix3", "open-mix3", "due170", "open-due180"):
            with self.subTest(rule=rule):
                speed = book(c, pet, 15, rule, levels, study.slots)
                blind = book(c, pet, 15, "blind-"+rule, levels, study.slots)
                self.assertEqual(blind, book(c, pet, 15, rule, standard, study.slots))
                self.assertEqual(set(speed), set(levels))
                self.assertEqual(Counter(speed.values()), waves)
                self.assertEqual(speed[pet], -900)
                self.assertNotEqual(speed, blind)
        times, policy, _, _ = study.schedule(empty_events(), levels)
        fast = {v for v, code in c.keys.values() if code == "BREAST_US" and not levels[v]}
        self.assertGreaterEqual(sum(times[v] == 0 for v in fast), 3)
        self.assertEqual(policy.capacity["121"], 1)
        other = c.sample(self.cfg, 36, 7)
        self.assertEqual(study.schedule(other, levels)[0], times)

    def test_split_uses_distinct_outage_and_shared_visits_and_capacity(self):
        c = self.clinics[700]
        study = Study(c, SPLIT, "open-mix3", ("121",))
        self.assertEqual(len(study.main.middle), 99)
        self.assertEqual(set(study.solo.middle), {study.pet})
        self.assertNotIn(study.pet, study.main.middle)
        self.assertEqual(study.main.counts + study.solo.counts, c.counts)
        sessions = []

        def capture(clinic, arrivals, levels, capacity, events, rows):
            metrics = check(clinic, arrivals, levels, capacity, events, rows)
            sessions.append((arrivals, levels, capacity, events, {t for t, *_ in rows}, metrics))
            return metrics

        with patch("pet_v3.check", side_effect=capture):
            row = study.observe(self.cfg, 73, 4)
        main, solo = sessions
        self.assertEqual(len(main[0]), 99)
        self.assertEqual(solo[0], {study.pet: 0})
        self.assertEqual(main[1], solo[1])
        self.assertEqual(main[2], solo[2])
        self.assertEqual((sum(main[2].values()), main[2]["121"]), (71, 2))
        for key in ("late", "overrun"):
            self.assertEqual(main[3][key], solo[3][key])
        self.assertEqual(main[3]["outages"], c.sample(self.cfg, 73, 4)["outages"])
        self.assertEqual(solo[3]["outages"], c.sample(self.cfg, "73/separate", 4)["outages"])
        self.assertNotEqual(main[3]["outages"], solo[3]["outages"])
        self.assertEqual(len(solo[4]), 5)
        self.assertFalse(main[4] & solo[4])
        self.assertEqual(main[4] | solo[4], set(c.keys))
        self.assertEqual(row[1:3], (main[5]["finish"], solo[5]["finish"]))
        self.assertEqual(row[3], row[1]+row[2])
        self.assertEqual(row[4], main[5]["wait"] + solo[5]["wait"])

    def test_main_and_appointment_deadlines_are_distinct_and_inclusive(self):
        c = self.clinics[750]
        times = [(13500, 13500), (14400, 13501), (14401, 13499), (14000, 14401)]
        rows = [(i, a, b, max(a, b)+900, 6000, 43, 3, 0)
                for i, (a, b) in enumerate(times, start=1)]
        study = Study(c, 15, "due135")
        early = summary(study, 19, rows)
        self.assertEqual(early[7:10], [4, 2, 50.0])
        self.assertEqual(early[12:16], [75.0, 75.0, 50.0, 25.0])
        self.assertEqual(early[17], (14401+900)/60)
        self.assertEqual(early[20], 1.0)
        separate = [(i, a, b, a+b, *rest) for i, a, b, _, *rest in rows]
        split = summary(Study(c, SPLIT, "due135"), 19, separate)
        self.assertEqual(split[7:10], [4, 2, 50.0])
        self.assertEqual(split[12:16], [75.0, 75.0, 75.0, ""])
        with self.assertRaises(ValueError):
            summary(study, 19, separate)
        with self.assertRaises(ValueError):
            summary(study, 19, rows*2)

    def test_invalid_booking_and_capacity_requests(self):
        clinic = self.clinics[632]
        study = Study(clinic, 30, "fixed")
        levels = profiles(clinic.plan.arrivals, 4, 12, True)
        for rule in ("unknown", "due0", "mix10", "open-", "blind-mix-1"):
            with self.subTest(rule=rule), self.assertRaises(ValueError):
                book(study.main, study.pet, 30, rule, levels)
        with self.assertRaises(ValueError):
            Study(clinic, 10, "fixed")
        with self.assertRaises(ValueError):
            Study(clinic, 15, "fixed", ("999",))


if __name__ == "__main__":
    unittest.main()
