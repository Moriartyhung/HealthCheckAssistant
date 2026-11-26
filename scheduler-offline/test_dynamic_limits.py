"""Explicit size and time ceilings of the synthetic dynamic contract (100-visit integrated cohort)."""
from copy import deepcopy
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from dynamic_contract import MAX_BYTES, MAX_CANDIDATES, MAX_TASKS, MAX_VISITS, MAX_WALL_TIME_SEC
from dynamic_replan import solve
from test_dynamic_replan import encode, fixture, rehash


def with_visits(request, total):
    request = deepcopy(request)
    facts = request["payload"]["facts"]
    template, observed = facts["visits"][0], facts["observations"]["visits"][0]
    while len(facts["visits"]) < total:
        visit_id = f"VX{len(facts['visits'])}"
        facts["visits"].append(dict(template, visitId=visit_id, subjectRef=f"SYN-{visit_id}"))
        facts["observations"]["visits"].append(dict(observed, visitId=visit_id))
    return rehash(request)


class DynamicLimitCases(unittest.TestCase):
    def test_ceilings_are_explicit(self):
        self.assertEqual((MAX_BYTES, MAX_VISITS, MAX_TASKS, MAX_CANDIDATES, MAX_WALL_TIME_SEC),
                         (2_000_000, 100, 800, 2_000, 30))

    def test_hundred_visits_are_accepted_and_one_more_is_rejected(self):
        self.assertEqual("CANDIDATE_READY", solve(encode(with_visits(fixture("S01"), MAX_VISITS)))["outcome"])
        self.assertEqual("INPUT_INVALID", solve(encode(with_visits(fixture("S01"), MAX_VISITS + 1)))["outcome"])

    def test_wall_time_ceiling(self):
        for seconds, outcome in ((MAX_WALL_TIME_SEC, "CANDIDATE_READY"), (MAX_WALL_TIME_SEC + 1, "INPUT_INVALID"),
                                 (0, "INPUT_INVALID")):
            request = fixture("S01")
            request["payload"]["run"]["solverLimits"]["wallTimeSec"] = seconds
            with self.subTest(seconds=seconds):
                self.assertEqual(outcome, solve(encode(rehash(request)))["outcome"])

    def test_oversized_request_is_rejected_before_solving(self):
        reply = solve(b" " * (MAX_BYTES + 1))
        self.assertEqual(("INPUT_INVALID", "NOT_RUN", []),
                         (reply["outcome"], reply["solverStatus"], reply["assignments"]))


if __name__ == "__main__":
    unittest.main()
