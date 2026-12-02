import json
from pathlib import Path
import unittest

from baseline_dispatch import dispatch


class BaselineDispatchTest(unittest.TestCase):
    def test_capacity_travel_and_precedence_use_earliest_legal_slots(self):
        visits = [{"visitId": visit, "mobilityProfile": "WALK",
                   "initialObservation": {"atSec": arrival, "locationId": "entry"}}
                  for visit, arrival in (("a", 0), ("b", 1))]
        tasks = [{"taskId": task, "visitId": visit, "examDefId": "exam", "selectionDecision": "SELECTED"}
                 for task, visit in (("a1", "a"), ("a2", "a"), ("b1", "b"))]
        candidates = [{"candidateId": task, "taskId": task, "visitId": visit, "runId": "r",
                       "offeringId": "o", "checkpointId": "station", "locationId": "room",
                       "earliestSec": 0, "latestEndSec": 30, "durationSec": 5, "resourceDemand": 1}
                      for task, visit in (("a1", "a"), ("a2", "a"), ("b1", "b"))]
        payload = {"visits": visits, "tasks": tasks, "candidates": candidates,
                   "exams": [{"examDefId": "exam", "flowRole": "NORMAL"}],
                   "travelEdges": [{"fromLocationId": origin, "toLocationId": "room",
                                    "mobilityProfile": "WALK", "selectedSec": seconds}
                                   for origin, seconds in (("entry", 2), ("room", 0))],
                   "capacityWindows": [{"checkpointId": "station", "startSec": start,
                                        "endSec": end, "capacity": 1}
                                       for start, end in ((0, 7), (10, 30))],
                   "constraints": [{"fromTaskId": "a1", "toTaskId": "a2", "fromAnchor": "END",
                                    "toAnchor": "START", "minLagSec": 8, "maxLagSec": 8}]}
        result = dispatch(payload)
        self.assertEqual("COMPLETE", result["status"])
        self.assertEqual({"a1": 2, "b1": 10, "a2": 15},
                         {row["taskId"]: row["startSec"] for row in result["assignments"]})
        payload["capacityWindows"][1]["startSec"] = 11
        incomplete = dispatch(payload)
        self.assertEqual("INCOMPLETE", incomplete["status"])
        self.assertEqual(["a2"], incomplete["unassignedTaskIds"])

    def test_bundled_fixture_is_complete_and_reproducible(self):
        fixture = (Path(__file__).resolve().parents[1] / "backend/src/main/resources"
                   / "scheduler-demo-fixtures/integrated-scale-010.json")
        payload = json.loads(fixture.read_bytes())["input"]["payload"]
        first = dispatch(payload)
        self.assertEqual("COMPLETE", first["status"])
        self.assertEqual(67, len(first["assignments"]))
        self.assertEqual(10, len(first["omissions"]))
        for key in ("visits", "tasks", "candidates", "capacityWindows", "constraints"):
            payload[key].reverse()
        self.assertEqual(first, dispatch(payload))
