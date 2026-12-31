"""Checks of the necessary A2 conditions. No solver or prior schedules needed."""
from fractions import Fraction
import json
from itertools import product
import unittest

from hc23.catalog import load_catalog
from robust_bound_v3 import (DOWNS, LATE, Limit, ceiling, chances, envelopes, excess, first_arrival,
                             limits, marginal, percent)
from run_batch_v3 import DEFAULT, prepare


class RobustBoundTests(unittest.TestCase):
    def test_first_is_actual_earliest_not_necessarily_first_booked(self):
        times = first_arrival({"a": 10, "b": 20, "c": 40})
        expected = {}
        for i, j in product(LATE, repeat=2):
            key = min(10 + i, 20 + j)
            expected[key] = expected.get(key, 0) + LATE[i] * LATE[j]
        self.assertEqual(times, expected)
        self.assertEqual(sum(times.values()), 220 ** 2)

    def test_closure_at_window_edges_and_exact_deadline(self):
        # Cross-check against explicit window subtraction, including outage before work.
        for start, work in ((17, 200), (32, 200), (47, 180), (50, 184)):
            normal, outage = chances({start: 1}, excess(2), work, 234)
            good = 0
            for down in DOWNS:
                blocked = max(0, down + 15 - max(start, down))
                for extra, weight in excess(2).items():
                    if start + work + extra + blocked <= 234:
                        good += weight
            self.assertEqual(outage, Fraction(good, len(DOWNS) * 50 ** 2))
            self.assertLessEqual(outage, normal)
        self.assertEqual(chances({50: 1}, {0: 1}, 184, 234)[0], 1)

    def test_shared_lateness_is_not_treated_as_independent(self):
        half = Fraction(1, 2)
        sure = (Fraction(1), Fraction(1))
        pet = Limit("801", frozenset(["pet"]), sure, sure)
        a = Limit("41", frozenset(["same"]), (half, half), sure)
        b = Limit("71", frozenset(["same"]), (half, half), sure)
        c = Limit("51", frozenset(["other"]), (half, half), sure)
        self.assertEqual(ceiling((pet, [a, b])), half)
        self.assertEqual(ceiling((pet, [a, c])), half ** 2)

    def test_uniform_single_outage_is_mixed_after_conditioning(self):
        # Each of two stations fails if hit, but the same trial cannot hit both.
        sure = (Fraction(1), Fraction(1))
        pet = Limit("801", frozenset(["pet"]), sure, sure)
        stations = [Limit(code, frozenset([code]), (Fraction(1), Fraction(0)), sure)
                    for code in ("41", "71")]
        self.assertEqual(ceiling((pet, stations)), Fraction(41, 43))
        self.assertEqual(ceiling((pet, stations), ("41", "41")), Fraction(42, 43))
        self.assertEqual(percent(Fraction(1, 3)), "33.3334%")

    def test_reserve_roster_ceilings(self):
        config = json.loads(DEFAULT.read_bytes())
        original = next(c for c in config["cases"] if c["name"] == "reserve-10")
        req, rows = prepare(load_catalog(), config["profiles"], original, 16)
        result = dict(assignments=rows, resultStatus="FEASIBLE", pythonCheck=dict(status="PASSED"))
        bounds = limits(dict(case="reserve-10", request=req, response=dict(result=result)))
        pet, items = bounds
        ent = next(item for item in items if item.station == "41")
        self.assertEqual(ent.users, {"1097", "1034", "1062", "1096"})
        self.assertEqual(percent(marginal(ent.actual)), "93.0296%")
        self.assertEqual(percent(marginal(pet.actual)), "98.3859%")
        # Retaining ENT alone suffices to exclude every allocation that leaves it unchanged.
        self.assertLess(marginal(ent.actual), Fraction(95, 100))
        maxima = dict(envelopes(bounds))
        self.assertEqual(percent(maxima[62]), "90.8860%")
        self.assertEqual(maxima[63], ceiling(bounds, ["41"]))
        self.assertEqual(percent(maxima[63]), "97.6815%")
        self.assertEqual(maxima[73], marginal(pet.actual))
        self.assertEqual(list(maxima.values()), sorted(maxima.values()))


if __name__ == "__main__":
    unittest.main()
