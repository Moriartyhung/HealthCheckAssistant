"""Stage 05F checks at the fixed synthetic observation boundary."""
import unittest

from dynamic_replan import solve
from test_dynamic_replan import encode, fixture, rehash


class DynamicAcceptanceTest(unittest.TestCase):
    def test_s08_reports_expired_observation_before_missing_remaining_time(self):
        request = fixture("S08")
        incomplete = solve(encode(request))
        self.assertEqual(incomplete["outcome"], "DATA_INCOMPLETE")
        self.assertEqual(incomplete["assignments"], [])

        facts = request["payload"]["facts"]
        observations = next(source for source in facts["sources"] if source["kind"] == "observations")
        observations["validUntilSec"] = facts["replanAtSec"]
        expired = solve(encode(rehash(request)))
        self.assertEqual(expired["outcome"], "STALE_SNAPSHOT")
        self.assertEqual(expired["solverStatus"], "NOT_RUN")
        self.assertEqual(expired["assignments"], [])
