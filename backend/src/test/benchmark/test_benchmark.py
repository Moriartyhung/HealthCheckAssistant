from pathlib import Path
import sys
import unittest

from hc_sched.v02 import canonical
from hc_sched.v02.validate import ValidationStatus, validate_json

sys.path.insert(0, str(Path(__file__).resolve().parent))
from benchmark import SCALES, generate, read_json


class GeneratorTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        root = Path(__file__).resolve().parents[4]
        cls.template = read_json(root / "shared-contract-fixtures/hc-scheduler-0.2/F01/normal.json")

    def test_scale_and_budget_are_reproducible(self):
        for size, (stations, exams) in SCALES.items():
            with self.subTest(size=size):
                envelope = generate(self.template, "normal", size, 5)
                payload = envelope["payload"]
                self.assertEqual((size, stations, exams),
                                 tuple(len(payload[key]) for key in ("visits", "stations", "exams")))
                self.assertEqual(envelope, generate(self.template, "normal", size, 5))
                longer = generate(self.template, "normal", size, 60)
                self.assertEqual(envelope["snapshotHash"], longer["snapshotHash"])
                self.assertNotEqual(envelope["inputHash"], longer["inputHash"])
                self.assert_valid(envelope)

    def test_stress_scenarios_reach_solver(self):
        for scenario in ("clustered", "popular", "tight", "infeasible"):
            with self.subTest(scenario=scenario):
                self.assert_valid(generate(self.template, scenario, 5 if scenario == "infeasible" else 20, 5))

    def test_clustered_keeps_exam_demand_and_resources(self):
        normal = generate(self.template, "normal", 20, 5)["payload"]
        clustered = generate(self.template, "clustered", 20, 5)["payload"]
        self.assertEqual(normal["offerings"], clustered["offerings"])
        self.assertEqual(normal["capacityWindows"], clustered["capacityWindows"])
        self.assertEqual(normal["constraints"], clustered["constraints"])
        self.assertEqual([row["examDefId"] for row in normal["tasks"]],
                         [row["examDefId"] for row in clustered["tasks"]])
        self.assertGreater(max(row["releaseSec"] for row in normal["visits"]), 30)
        self.assertLessEqual(max(row["releaseSec"] for row in clustered["visits"]), 30)

    def assert_valid(self, envelope):
        report = validate_json(canonical.canonical_bytes(envelope))
        self.assertEqual(ValidationStatus.VALID, report.status, report.issues)


if __name__ == "__main__":
    unittest.main()
