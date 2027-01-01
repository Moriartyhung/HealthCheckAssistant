"""Regression tests for PET preopening and independent-session upper bounds."""
from fractions import Fraction
import unittest

from mobility_bounds_v3 import pet_bound
from pet_bounds_v3 import EARLY, _fitting_starts, _main_workload, pet_ceiling, strict_ceiling
from robust_bound_v3 import COUNT, DOWNS, LATE, OVERRUN, excess, percent


class PetCeilingTests(unittest.TestCase):
    def test_reference_and_separate_session(self):
        for level in (0, 1, 2):
            self.assertEqual(pet_ceiling(level=level),
                             pet_bound(120 + 30*level, 600 + 30*level, mixed=False))
        self.assertEqual(pet_ceiling(), pet_bound(120, 600))
        self.assertEqual(pet_ceiling(clock="separate"), pet_ceiling())
        self.assertEqual(percent(pet_ceiling(clock="separate")), "85.9961%")
        # The slowest visitor's minimum trip is 236 minutes. Even the smallest
        # possible late arrival alone makes the appointment deadline impossible.
        self.assertLess(pet_ceiling(level=2), Fraction(85, 100))

    def test_contact_at_outage_edges_is_allowed(self):
        # First possible PET end at 180 means the last outage can be missed.
        self.assertEqual(_fitting_starts(180*60, 20*60, 0), 1)
        self.assertEqual(_fitting_starts(180*60+1, 20*60, 0), 0)
        # A last possible PET start at 45 also permits the first outage.
        self.assertEqual(_fitting_starts(180*60, 45*60-1, 1), 2)
        self.assertEqual(_fitting_starts(180*60, 45*60-1, 0), 1)
        self.assertEqual(_fitting_starts(180*60, 45*60, -1), 0)
        self.assertEqual(_fitting_starts(180*60, 45*60, 900), len(DOWNS))

    def test_brute_force_early_45_with_both_clocks(self):
        # Half-minute ticks for the 1.25x visitor. Explicitly try PET as the
        # first or last test against each possible 15-minute interruption.
        success = [0, 0]
        total = 0
        for delay, a in LATE.items():
            start = -90 + 2*delay + 5 + 10 + 21
            for other, b in excess(2).items():
                last = start + 30 + 2*other + 10
                for over, c in OVERRUN.items():
                    duration = 360 + 2*over
                    end = last + duration + 21 + 10
                    weight = a*b*c
                    total += weight * COUNT * len(DOWNS)
                    for i, deadline in enumerate((480, 390)):
                        if end > deadline:
                            continue
                        success[i] += weight * (COUNT-1) * len(DOWNS)
                        for minute in DOWNS:
                            down = 2*minute
                            delay_first = 0 if start + duration <= down else min(30, max(0, down+30-start))
                            delay_last = 0 if last + duration <= down else min(30, max(0, down+30-last))
                            if end + min(delay_first, delay_last) <= deadline:
                                success[i] += weight
        for k, clock in enumerate(("main", "first")):
            self.assertEqual(pet_ceiling(45, clock=clock, level=1), Fraction(success[k], total))

    def test_main_and_strict_deadlines_are_different(self):
        self.assertEqual([percent(pet_ceiling(t)) for t in EARLY],
                         ["85.9961%", "99.6961%", "99.9994%", "100.0000%"])
        self.assertLess(pet_ceiling(30), 1)
        for t in EARLY:
            ceiling = pet_ceiling(t, clock="appointment")
            self.assertEqual(pet_ceiling(t, clock="first"), ceiling)
            self.assertLess(ceiling, Fraction(95, 100))
            for n in (632, 700, 750, 800):
                self.assertLessEqual(strict_ceiling(n, t), ceiling)
        self.assertEqual(_main_workload(800), (209*60, 10, 8))
        self.assertEqual(percent(strict_ceiling(800, 30)), "7.4594%")
        for n in (700, 750, 800):
            self.assertEqual(strict_ceiling(n, 45), 0)
        self.assertGreater(strict_ceiling(632, 45), 0)

    def test_unsupported_scenarios(self):
        for advance in (-15, 1, 15.0, False, 60):
            with self.assertRaises(ValueError):
                pet_ceiling(advance)
        with self.assertRaises(ValueError):
            pet_ceiling(early_min=15, clock="separate")
        with self.assertRaises(ValueError):
            pet_ceiling(level=3)
        with self.assertRaises(ValueError):
            strict_ceiling(833, 30)


if __name__ == "__main__":
    unittest.main()
