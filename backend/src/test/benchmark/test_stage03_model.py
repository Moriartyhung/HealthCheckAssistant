"""Tests of the candidate-bound and precedence-preserving model overlay."""
from pathlib import Path
import unittest

from ortools.sat.python import cp_model
from hc_sched.v02.model import build_model, choose_scale
from hc_sched.v02.solve import solve_bytes
from hc_sched.v02.validate import validate_json


class ModelOverlayTest(unittest.TestCase):
    def test_prunes_impossible_arcs_and_preserves_f01(self):
        root = Path(__file__).resolve().parents[4]
        data = (root / "shared-contract-fixtures/hc-scheduler-0.2/F01/normal.json").read_bytes()
        envelope = validate_json(data).envelope
        built = build_model(envelope, cp_model, choose_scale(envelope, "gcd"))
        self.assertEqual(3, built.stats["routeArcs"])
        scale = built.scale.to_wire
        self.assertEqual(105, scale(built.tasks["40"].end.proto.domain[0]))
        self.assertEqual(3495, scale(list(built.tasks["40"].start.proto.domain)[-1]))
        reply = solve_bytes(data).result
        self.assertEqual(("OPTIMAL", "270", "PASSED"),
                         (reply["resultStatus"], reply["solver"]["objectiveValue"], reply["pythonCheck"]["status"]))


if __name__ == "__main__":
    unittest.main()
