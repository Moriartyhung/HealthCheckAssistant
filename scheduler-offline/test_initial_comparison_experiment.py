"""The warm start reproduces the backend comparison on the ten-visit cohort with several workers."""
import json
from pathlib import Path
import unittest

from hc_sched.v02 import canonical

import analytics_warm_start
import baseline_dispatch
from initial_comparison_experiment import SCORE, STRATEGIES, metrics, request, with_limits

FIXTURE = Path(__file__).resolve().parents[1] / "backend/src/main/resources/scheduler-demo-fixtures/integrated-cohort-10.json"


class InitialComparisonExperimentTest(unittest.TestCase):
    def test_hinted_multi_worker_runs_match_java_scores_and_never_lose_to_the_baseline(self):
        fixture = json.loads(FIXTURE.read_text(encoding="utf-8"))
        envelope, due = fixture["input"], fixture["visitDueSec"]
        payload = envelope["payload"]
        rows = baseline_dispatch.dispatch(payload)["assignments"]
        base = metrics(payload, due, rows)
        tuned = with_limits(envelope, 5, 4)
        self.assertEqual(envelope["snapshotHash"], tuned["snapshotHash"], "only the run parameters change")
        self.assertNotEqual(envelope["inputHash"], tuned["inputHash"])
        for strategy in STRATEGIES:
            req = request(tuned, strategy, due)
            reply = analytics_warm_start.solve_experiment(
                canonical.canonical_bytes({"request": req, "assignments": rows}))
            solver = reply["result"]["solver"]
            self.assertIn(solver["solveStatus"], {"OPTIMAL", "FEASIBLE"}, strategy)
            measured = metrics(payload, due, reply["result"]["assignments"])
            key = SCORE[strategy]
            self.assertEqual(str(measured[key]), solver["objectiveValue"], strategy)
            self.assertLessEqual(measured[key], base[key], strategy)
            self.assertEqual(4, solver["diagnostics"]["limits"]["numWorkers"])


if __name__ == "__main__":
    unittest.main()
