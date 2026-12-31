"""Necessary slot counts for expanded loads, no replay file or solver run required."""
import unittest

from robust_bound_v3 import ceiling, envelopes, marginal, percent
from scale_capacity_bound_v3 import capacity_limits, minimum_slots


class ScaleCapacityTests(unittest.TestCase):
    def test_700_joint_bound_even_with_early_arrivals(self):
        bounds = capacity_limits(700)
        self.assertEqual(percent(dict(envelopes(bounds))[69]), "94.8882%")
        minimum, viable = minimum_slots(bounds)
        self.assertEqual(70, minimum)
        required = {"42", "51", "61", "71", "91", "111", "131"}
        self.assertEqual({frozenset(x) for x in viable},
                         {frozenset(required | {s}) for s in ("81", "121")})
        self.assertTrue(all(ceiling(bounds, x) >= 0.95 for x in viable))

    def test_coronary_ct_and_busy_stations_have_to_expand(self):
        for load, previous_cap in [(750, "33.9959%"), (800, "0.0000%")]:
            with self.subTest(load=load):
                bounds = capacity_limits(load)
                self.assertEqual(percent(dict(envelopes(bounds))[71]), previous_cap)
                minimum, viable = minimum_slots(bounds)
                self.assertEqual(minimum, 72)
                self.assertEqual(len(viable), 1)
                self.assertEqual(set(viable[0]), {"42", "51", "61", "71", "81", "91", "111", "121", "131", "402"})
                ct = next(item for item in bounds[1] if item.station == "402")
                self.assertEqual(marginal(ct.actual), 0)

    def test_arrivals_in_seconds_and_permuted_visit_keys(self):
        times = [600 * (i // 10) for i in range(100)]
        as_map = {str(1000 + i): times[i] for i in reversed(range(100))}
        self.assertEqual(capacity_limits(700, times), capacity_limits(700, as_map))
        # Shifting the entire session's first wave to minute 20 makes even PET alone too long.
        self.assertEqual(minimum_slots(capacity_limits(700, [1200] * 100)), (None, []))

    def test_bad_arrival_vectors_are_not_silently_reordered(self):
        for invalid in ([0] * 99, {"1000": 60}, [False] * 100, [-1] * 100):
            with self.assertRaises(ValueError):
                capacity_limits(700, invalid)


if __name__ == "__main__":
    unittest.main()
