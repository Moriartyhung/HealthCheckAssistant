"""Checks of per-visitor A2 time budgets; no locally saved benchmark needed."""
from fractions import Fraction
from itertools import permutations
import json
import unittest

from disruptions_v3 import FLOORS
from hc23.catalog import load_catalog
from run_batch_v3 import DEFAULT, prepare
from scale_bounds_v3 import bounds, probability, shortest, visit_budgets
from scale_v3 import ScaleClinic


class IndividualBudgetTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        config = json.loads(DEFAULT.read_bytes())
        original = next(c for c in config["cases"] if c["name"] == "reserve-10")
        req, rows = prepare(load_catalog(), config["profiles"], original, 16)
        result = dict(assignments=rows, resultStatus="FEASIBLE", pythonCheck=dict(status="PASSED"))
        cls.record = dict(case="reserve-10", request=req, response=dict(result=result))

    def test_shortest_walk_and_possible_unknown_floor_detours(self):
        self.assertEqual(shortest({"10"}, 5), (5, 0))
        self.assertEqual(shortest({"10", "11", "12"}, 10), (31, 3))
        self.assertEqual(shortest({"10", "11", "14"}, 10), (31, 1))
        self.assertEqual(shortest({"10", "11", "14", "15"}, 10), (38, 0))
        # Even a detour through an unknown zone to avoid a five-minute lift
        # cannot beat the combined bound. Count the initial walk as well.
        middle = ("10", "11", "12", "14", "14")
        base, lifts = shortest(set(middle), len(middle) + 2)
        for sequence in set(permutations(middle)):
            route = ("10", "10", *sequence, "10")
            travel = 0
            for a, b in zip(route, route[1:]):
                travel += 1 if a == b else 8
                if a != b and a in FLOORS and b in FLOORS:
                    travel += 5
            self.assertGreaterEqual(travel, base + 5 * lifts)

    def test_inclusive_deadline_and_independent_delays(self):
        self.assertEqual(probability(2, 1, -1), 0)
        self.assertEqual(probability(2, 1, 0), Fraction(85, 100) * Fraction(9, 10)**2 / 2)
        self.assertEqual(probability(2, 1, 30), 1)
        self.assertEqual(probability(0, 0, 5), Fraction(190, 220))

    def test_original_800_impossible_even_without_queues_outages_or_lifts(self):
        clinic = ScaleClinic(self.record, 800)
        visits = visit_budgets(clinic)
        for v in ("1053", "1077", "1081"):
            self.assertEqual((visits[v].earliest_finish, visits[v].exams), (224, 8))
            self.assertEqual(visits[v].ideal, probability(8, 0, 16))
        self.assertLess(probability(8, 0, 16)**3, Fraction(95, 100))
        result = bounds(clinic)
        self.assertAlmostEqual(float(result["ideal"]), 0.9111324871595587)
        self.assertAlmostEqual(float(result["causal"]), 0.7779904990875057)

    def test_rebooking_removes_individual_obstruction_but_cannot_guarantee_success(self):
        clinic = ScaleClinic(self.record, 800, roster="long-first")
        result = bounds(clinic)
        self.assertGreater(result["causal"], Fraction(95, 100))
        self.assertLess(result["causal"], result["ideal"])
        self.assertLess(result["ideal"], 1)
        clinic.moves["10", "11"] += 60
        with self.assertRaises(ValueError):
            bounds(clinic)


if __name__ == "__main__":
    unittest.main()
