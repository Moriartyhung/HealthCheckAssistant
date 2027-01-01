"""Checks of the four-hour PET ceiling under mixed walking times."""
from fractions import Fraction
import unittest

from hc23.catalog import load_catalog
from load_cases_v3 import packages
from mobility_bounds_v3 import pet_bound, pet_pair
from robust_bound_v3 import DOWNS, LATE, OVERRUN, excess, marginal, percent
from scale_capacity_bound_v3 import capacity_limits


class MobilityBoundTests(unittest.TestCase):
    def test_same_pet_package_and_reference_model(self):
        stations = load_catalog()
        self.assertEqual(len(stations), 43)
        expected = {"REGISTRATION": 300, "BLOOD_DRAW": 300, "ECG": 600, "PET": 10800, "CHECKOUT": 300}
        self.assertEqual([s.code for s in stations if s.exam_code == "PET"], ["801"])
        for s in stations:
            if s.exam_code in expected:
                self.assertEqual(s.duration_sec, expected[s.exam_code])
                self.assertEqual(s.location, None if s.exam_code == "PET" else "HC_10F")
        for n in (632, 700, 750, 800):
            pet, = [g for g in packages(stations, n + 201) if "PET" in g]
            self.assertCountEqual(pet, expected.keys())
        self.assertEqual(pet_pair(60, 480, False), capacity_limits(632)[0].actual)

    def test_integer_seconds_and_inclusive_outage_edges(self):
        # Enumerate all outage minutes directly, rather than solving the
        # latest allowable outage-start inequality used by the bound.
        normal = down = total = 0
        for late, a in LATE.items():
            for prior, b in excess(2).items():
                for over, c in OVERRUN.items():
                    start = (late + prior + 20) * 60 + 3 * 75 + 495
                    end = start + (180 + over) * 60 + 495 + 300
                    total += a * b * c
                    normal += a * b * c * (end <= 14400)
                    for minute in DOWNS:
                        paused = min(900, max(0, (minute + 15) * 60 - start))
                        down += a * b * c * (end + paused <= 14400)
        self.assertEqual(pet_pair(75, 495, False),
                         (Fraction(normal, total), Fraction(down, total * len(DOWNS))))

    def test_permutation_marginal_and_infeasible_scenarios(self):
        for same in (60, 120, 180):
            for cross in (480, 600, 720, 900):
                with self.subTest(same=same, cross=cross):
                    mixed = pet_bound(same, cross)
                    slower = pet_bound(same * 5 // 4, cross + same // 4, False)
                    slowest = pet_bound(same * 3 // 2, cross + same // 2, False)
                    standard = pet_bound(same, cross, False)
                    self.assertEqual(mixed, (6 * standard + 3 * slower + slowest) / 10)
                    self.assertEqual(mixed, marginal(pet_pair(same, cross)))
                    self.assertLessEqual(mixed, standard)
                    for ceiling in (mixed, standard):
                        self.assertEqual(ceiling >= Fraction(95, 100), (same, cross) == (60, 480))
        self.assertEqual(percent(pet_bound(60, 480)), "96.9668%")
        self.assertGreater(pet_bound(60, 510), Fraction(95, 100))
        self.assertEqual(percent(pet_bound(60, 525)), "94.5039%")
        self.assertEqual(pet_bound(120, 900), 0)

    def test_reject_fractional_walking_seconds_and_invalid_times(self):
        for pair in ((61, 480), (60.0, 480), (True, 480), (0, 600), (120, 60)):
            with self.assertRaises(ValueError):
                pet_bound(*pair)


if __name__ == "__main__":
    unittest.main()
