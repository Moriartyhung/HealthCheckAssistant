from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
from strategy import VERSION, solve_request
from hc_sched.v02.canonical import H, canonical_bytes


FIXTURE = Path(__file__).resolve().parents[1] / "backend/src/test/resources/scheduler-demo/strategy-input.json"


def request(strategy, fasting=None):
    import json
    data = dict(contractVersion=VERSION, input=json.loads(FIXTURE.read_bytes()),
                policy=dict(strategy=strategy, visitDueSec={"3": 75, "4": 450, "5": 450}, fasting=fasting))
    return canonical_bytes(dict(data, requestHash=H(data)))


class Strategies(unittest.TestCase):
    def test_malformed_envelope_has_a_closed_unpublished_reply(self):
        for raw, code in ((b"{", "JSON_SYNTAX"), (b'{"policy":null,"policy":null}', "DUPLICATE_KEY"),
                          (b"\xef\xbb\xbf{}", "BOM_NOT_ALLOWED"),
                          (b" " * 2_000_001, "PAYLOAD_TOO_LARGE")):
            with self.subTest(code=code):
                result = solve_request(raw)
                self.assertEqual(code, result["code"])
                self.assertEqual("NOT_PUBLISHED", result["publishStatus"])
                self.assertNotIn("result", result)

    def test_known_optima(self):
        answers = {"MIN_MAKESPAN": 165, "MIN_TOTAL_WAITING_TIME": 120,
                   "MIN_MAX_WAITING_TIME": 90, "MIN_TOTAL_TARDINESS": 15}
        for strategy, value in answers.items():
            with self.subTest(strategy=strategy):
                solved = solve_request(request(strategy))["result"]
                self.assertEqual("OPTIMAL", solved["resultStatus"])
                self.assertEqual(str(value), solved["solver"]["objectiveValue"])
                self.assertEqual("PASSED", solved["pythonCheck"]["status"])

    def test_teacher_priority_is_soft_and_requires_synthetic_evidence(self):
        policy = dict(strength="SOFT", weight=2, events={})
        self.assertEqual("FOOD_EVENT_MISSING", solve_request(request("MIN_MAKESPAN", policy))["code"])
        policy["events"]["3"] = dict(eventType="FOOD_INTAKE", atSec=90, sourceRef="SYN-FOOD-A")
        self.assertEqual("165", solve_request(request("MIN_MAKESPAN", policy))["result"]["solver"]["objectiveValue"])
        policy["events"]["3"]["atSec"] = 80
        result = solve_request(request("MIN_MAKESPAN", policy))["result"]
        self.assertEqual("185", result["solver"]["objectiveValue"])
        self.assertEqual("10", result["solver"]["components"][1]["value"])
        policy["strength"] = "HARD"
        self.assertEqual("UNSUPPORTED_FASTING_POLICY", solve_request(request("MIN_MAKESPAN", policy))["code"])


if __name__ == "__main__":
    unittest.main()
