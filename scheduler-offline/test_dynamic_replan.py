"""Replayable, synthetic-only scenarios for the 05A matrix."""
import argparse
from copy import deepcopy
from datetime import datetime, timedelta
import json
from pathlib import Path
import sys
import unittest

from hc_sched.v02.canonical import H

sys.path.insert(0, str(Path(__file__).resolve().parent))
from dynamic_contract import VERSION, PROFILE, REVISIONS


def rehash(request):
    payload = request["payload"]
    baseline = payload["baseline"]
    baseline["baselineResultHash"] = H(baseline["assignments"])
    request["snapshotHash"] = H(dict(snapshotProfile=PROFILE, baseline=baseline, facts=payload["facts"]))
    request["inputHash"] = H({key: value for key, value in request.items() if key != "inputHash"})
    return request


def encode(request):
    return json.dumps(request, separators=(",", ":"), ensure_ascii=True).encode("ascii")


def fixture(case, strategy="MIN_MAKESPAN"):
    epoch = datetime.fromisoformat("2026-11-21T08:00:00+08:00")
    time = dict(epochAt=epoch.isoformat(), timezoneRegion="Asia/Taipei", horizonSec=180)
    revisions = dict.fromkeys(REVISIONS.split(), "1")
    session = "SYN-SESSION"
    facts = dict(dataClass="SYNTHETIC", capturedAt=(epoch + timedelta(seconds=40)).isoformat(), time=time,
                 replanAtSec=40, sessionId=session, rulesetRevision="1", calendarRevision="1", visits=[], tasks=[],
                 observations=dict(visits=[], tasks=[]), fixedOccupancies=[], locks=[], offerings=[],
                 capacityWindows=[], offerWindows=[], travelEdges=[], constraints=[], revisionVector=revisions,
                 sources=[dict(kind=kind, sourceRef=f"SYN-{kind}", revision="1",
                               contentHash=H(kind), sessionId=session, validFromSec=0, validUntilSec=180,
                               complete=True, revocationRef=f"SYN-NOT-REVOKED-{kind}") for kind in revisions])
    baseline = dict(baselineRunId="SYN-BASE", baselineRevision="1", baselineKind="SYNTHETIC_REFERENCE",
                    sessionId=session, time=time, assignments=[])
    payload = dict(executionMode="DYNAMIC_REPLAN", baseline=baseline, facts=facts,
                   effectiveOfferWindows=[], candidates=[],
                   run=dict(runId="SYN-REPLAN", parentRunId="SYN-BASE", capabilities=["DYNAMIC_REPLAN"],
                            solverLimits=dict(wallTimeSec=5, numWorkers=1, randomSeed=7)),
                   strategy=strategy, objectivePolicy=dict(visitDueSec={}, acceptFeasible=True))

    def visit(visit_id, observed=40, release=0, available=None, location="L1"):
        facts["visits"].append(dict(visitId=visit_id, subjectRef=f"SYN-{visit_id}", mobilityProfile="WALK",
                                    releaseSec=release, deadlineSec=180))
        facts["observations"]["visits"].append(dict(visitId=visit_id, observedAtSec=observed,
                                                   availableAtSec=observed if available is None else available,
                                                   locationId=location))
        payload["objectivePolicy"]["visitDueSec"][visit_id] = 110

    def task(task_id, visit_id, exam, offering, start, duration, status="PENDING", occurrence=1):
        value = dict(taskId=task_id, visitId=visit_id, examDefId=exam, occurrenceNo=occurrence, status=status,
                     variantCode="GENERAL", required=True, selectionDecision="SELECTED", earliestSec=0, latestEndSec=180)
        facts["tasks"].append(value)
        baseline["assignments"].append(slot(task_id, offering, start, start + duration))
        return value

    def offer(offer_id, exam, station, duration=20, start=0, end=180):
        facts["offerings"].append(dict(offeringId=offer_id, examDefId=exam, checkpointId=f"S{station}",
                                      locationId=f"L{station}", durationSec=duration, resourceDemand=1))
        facts["offerWindows"].append(dict(offeringId=offer_id, startSec=start, endSec=end))

    def slot(task_id, offering, start, end):
        return dict(taskId=task_id, offeringId=offering, startSec=start, endSec=end)

    def cap(station, start=0, end=180, capacity=1):
        facts["capacityWindows"].append(dict(checkpointId=f"S{station}", startSec=start, endSec=end, capacity=capacity))

    def observe(task_id, observed, actual_start=None, actual_end=None, expected=None, offering=None, reason=None):
        facts["observations"]["tasks"].append(dict(taskId=task_id, attemptId=f"ATT-{task_id}" if offering else None,
                observedAtSec=observed, actualStartSec=actual_start, actualEndSec=actual_end,
                expectedEndSec=expected, offeringId=offering, reason=reason))

    def manual(task_id, offering, start, end):
        row = slot(task_id, offering, start, end)
        facts["fixedOccupancies"].append(dict(row, lockKind="MANUAL"))
        facts["locks"].append(dict(row, baselineRunId="SYN-BASE", lockRevision="1", validFromSec=0, validUntilSec=180))

    def hard(left="A", right="B"):
        facts["constraints"].append(dict(fromTaskId=left, toTaskId=right, fromAnchor="END", toAnchor="START",
                                         minLagSec=10, maxLagSec=None))

    if case in {"S01", "S11", "S11_DUPLICATE", "S01_OLD_POSITION"}:
        visit("V1", observed=39 if case == "S01_OLD_POSITION" else 40)
        same_exam = case.startswith("S11")
        offer("O1", "E1", 1)
        offer("O2", "E1" if same_exam else "E2", 2)
        cap(1)
        cap(2)
        task("A", "V1", "E1", "O1", 20, 20, "COMPLETED")
        task("B", "V1", "E1" if same_exam else "E2", "O2", 55, 20,
             occurrence=2 if case == "S11" else 1)
        observe("A", 40, 20, 40, offering="O1")
        hard()
    elif case in {"S02", "S08"}:
        visit("V1")
        visit("V2")
        offer("O1", "E1", 1)
        offer("O2", "E2", 2)
        cap(1)
        cap(2)
        task("A", "V1", "E1", "O1", 20, 20, "IN_PROGRESS")
        task("B", "V1", "E2", "O2", 55, 20)
        task("C", "V2", "E1", "O1", 40, 20)
        observe("A", 40, 20, expected=70 if case == "S02" else None, offering="O1")
        facts["fixedOccupancies"].append(dict(slot("A", "O1", 20, 70), lockKind="ACTUAL"))
    elif case == "S03":
        visit("V1")
        offer("O1", "E1", 1)
        offer("OA", "E1", 2)
        offer("O2", "E2", 2)
        cap(1)
        cap(2)
        task("A", "V1", "E1", "O1", 45, 20)
        task("B", "V1", "E2", "O2", 80, 20)
        manual("B", "O2", 80, 100)
    elif case.startswith("S04"):
        visit("V1")
        visit("V2")
        offer("O1", "E1", 1, duration=40)
        offer("O2", "E2", 1)
        offer("O3", "E2", 2)
        cap(1, 0, 60, 2)
        cap(1, 60, 180, 1)
        cap(2)
        task("A", "V1", "E1", "O1", 40, 40)
        task("B", "V2", "E2", "O2", 50, 20)
        manual("A", "O1", 40, 80)
        if case == "S04_FIXED_CONFLICT":
            manual("B", "O2", 50, 70)
    elif case.startswith("S05"):
        facts["replanAtSec"] = 65
        facts["capturedAt"] = (epoch + timedelta(seconds=65)).isoformat()
        visit("V1", 65, 80, location=None if case == "S05_MISSING_LOCATION" else "L1")
        offer("O2", "E2", 2)
        cap(2)
        task("B", "V1", "E2", "O2", 80 if case == "S05_LOCK_CONFLICT" else 60, 20)
        if case == "S05_LOCK_CONFLICT":
            manual("B", "O2", 80, 100)
    elif case.startswith("S07") or case == "S06":
        visit("V1")
        offer("O1", "E1", 1)
        offer("O2", "E2", 2)
        cap(1)
        cap(2)
        status = {"S06": "QUEUED", "S07_SKIPPED": "SKIPPED"}.get(case, "CANCELLED")
        task("A", "V1", "E1", "O1", 40, 20, status)
        task("B", "V1", "E2", "O2", 75, 20)
        observe("A", 40, reason="SYN-DECISION")
        if case != "S07_NO_DEPENDENCY":
            hard()
    elif case in {"S09", "S10", "S10_NATIVE"}:
        visit("V1")
        offer("O1", "E1", 1, start=40, end={"S10": 50, "S10_NATIVE": 60}.get(case, 180))
        cap(1)
        task("A", "V1", "E1", "O1", 40, 20)
        if case == "S09":
            facts["sources"][6]["validUntilSec"] = 40
        if case == "S10_NATIVE":
            visit("V2")
            task("B", "V2", "E1", "O1", 40, 20)
    elif case == "OBJECTIVES":
        facts["replanAtSec"] = 0
        facts["capturedAt"] = epoch.isoformat()
        cap(1)
        for task_id, duration, baseline_start, available in (("A", 90, 0, 0), ("B", 30, 90, 15),
                                                            ("C", 45, 120, 15)):
            visit(task_id, observed=0, release=available, available=available)
            offer(task_id, task_id, 1, duration)
            task(task_id, task_id, task_id, task_id, baseline_start, duration)
        payload["objectivePolicy"]["visitDueSec"] = {"A": 75, "B": 180, "C": 180}
    else:
        raise ValueError(f"Unknown scenario: {case}")

    for origin in ("L1", "L2"):
        for destination in ("L1", "L2"):
            seconds = 0 if origin == destination else 15
            if case.startswith("S05") and origin != destination:
                seconds = 25
            facts["travelEdges"].append(dict(fromLocationId=origin, toLocationId=destination, mobilityProfile="WALK",
                                             selectedSec=seconds))
    payload["effectiveOfferWindows"] = deepcopy(facts["offerWindows"])
    fixed_ids = {row["taskId"] for row in facts["fixedOccupancies"]}
    visits = {row["visitId"]: row for row in facts["visits"]}
    offers = {row["offeringId"]: row for row in facts["offerings"]}
    for task_row in facts["tasks"]:
        if task_row["status"] != "PENDING" or task_row["taskId"] in fixed_ids:
            continue
        for window in facts["offerWindows"]:
            offering = offers[window["offeringId"]]
            if offering["examDefId"] != task_row["examDefId"]:
                continue
            earliest = max(window["startSec"], facts["replanAtSec"], visits[task_row["visitId"]]["releaseSec"])
            latest = window["endSec"]
            if earliest + offering["durationSec"] <= latest:
                payload["candidates"].append(dict(candidateId=f"C-{task_row['taskId']}-{offering['offeringId']}",
                    taskId=task_row["taskId"], offeringId=offering["offeringId"], earliestSec=earliest, latestEndSec=latest))
    return rehash(dict(contractVersion=VERSION, hashProfile="JCS-SHA256", correlationId=f"SYN-{case}",
                       snapshotId=f"SYN-SNAPSHOT-{case}", payload=payload))


class DynamicReplanCases(unittest.TestCase):
    def test_scenarios(self):
        from dynamic_replan import solve
        expected = {
            "S01":"CANDIDATE_READY", "S01_OLD_POSITION":"DATA_INCOMPLETE", "S02":"CANDIDATE_READY",
            "S03":"CANDIDATE_READY", "S04":"CANDIDATE_READY", "S04_FIXED_CONFLICT":"FIXED_ASSIGNMENT_CONFLICT",
            "S05":"CANDIDATE_READY", "S05_MISSING_LOCATION":"DATA_INCOMPLETE",
            "S05_LOCK_CONFLICT":"FIXED_ASSIGNMENT_CONFLICT", "S06":"POLICY_UNRESOLVED",
            "S07":"POLICY_UNRESOLVED", "S07_SKIPPED":"POLICY_UNRESOLVED", "S07_NO_DEPENDENCY":"CANDIDATE_READY",
            "S08":"DATA_INCOMPLETE", "S09":"STALE_SNAPSHOT", "S10":"INFEASIBLE",
            "S10_NATIVE":"INFEASIBLE", "S11":"CANDIDATE_READY", "S11_DUPLICATE":"INPUT_INVALID",
        }
        for case, outcome in expected.items():
            with self.subTest(case=case):
                result = solve(encode(fixture(case)))
                self.assertEqual(outcome, result["outcome"])
                self.assertEqual("NOT_PUBLISHED", result["publicationStatus"])
                assignments = {row["taskId"]: row for row in result["assignments"]}
                if outcome != "CANDIDATE_READY":
                    self.assertFalse(assignments)
                if case == "S01":
                    self.assertEqual({"B"}, assignments.keys())
                    self.assertGreaterEqual(assignments["B"]["startSec"], 55)
                elif case == "S02":
                    self.assertEqual((20, 70, "ACTUAL"), tuple(assignments["A"][key]
                                     for key in ("startSec", "endSec", "lockKind")))
                    self.assertGreaterEqual(assignments["B"]["startSec"], 85)
                    self.assertGreaterEqual(assignments["C"]["startSec"], 70)
                elif case == "S03":
                    self.assertEqual((80, 100, "MANUAL"), tuple(assignments["B"][key]
                                     for key in ("startSec", "endSec", "lockKind")))
                elif case == "S04":
                    self.assertEqual((40, 80), (assignments["A"]["startSec"], assignments["A"]["endSec"]))
                    self.assertTrue(assignments["B"]["checkpointId"] != "S1" or
                                    assignments["B"]["endSec"] <= 60 or assignments["B"]["startSec"] >= 80)
                elif case == "S05":
                    self.assertGreaterEqual(assignments["B"]["startSec"], 90)
                elif case in {"S10", "S10_NATIVE"}:
                    self.assertEqual("NOT_RUN" if case == "S10" else "INFEASIBLE", result["solverStatus"])
                elif case == "S11":
                    self.assertEqual({"B"}, assignments.keys())
                    self.assertEqual(2, assignments["B"]["occurrenceNo"])

    def test_all_dynamic_objectives(self):
        from dynamic_replan import solve
        expected = {"MIN_TOTAL_WAITING_TIME": 120, "MIN_MAKESPAN": 165,
                    "MIN_MAX_WAITING_TIME": 90, "MIN_TOTAL_TARDINESS": 15}
        for strategy, optimum in expected.items():
            with self.subTest(strategy=strategy):
                result = solve(encode(fixture("OBJECTIVES", strategy)))
                self.assertEqual("CANDIDATE_READY", result["outcome"])
                self.assertEqual("OPTIMAL", result["solverStatus"])
                route = {row["taskId"]: row for row in result["assignments"]}
                waits = [route["A"]["startSec"], route["B"]["startSec"] - 15, route["C"]["startSec"] - 15]
                scores = {"MIN_TOTAL_WAITING_TIME": sum(waits),
                          "MIN_MAKESPAN": max(row["endSec"] for row in route.values()),
                          "MIN_MAX_WAITING_TIME": max(waits),
                          "MIN_TOTAL_TARDINESS": max(0, route["A"]["endSec"] - 75)}
                self.assertEqual(optimum, scores[strategy])

    def test_directional_and_same_location_edges_are_explicit(self):
        from dynamic_replan import solve
        for case, left, right in (("S01", "L1", "L2"), ("S02", "L1", "L1")):
            with self.subTest(case=case):
                request = fixture(case)
                facts = request["payload"]["facts"]
                facts["travelEdges"] = [edge for edge in facts["travelEdges"]
                                        if (edge["fromLocationId"], edge["toLocationId"]) != (left, right)]
                result = solve(encode(rehash(request)))
                self.assertEqual("DATA_INCOMPLETE", result["outcome"])
                self.assertEqual([], result["assignments"])


if __name__ == "__main__":
    if "--emit" in sys.argv:
        parser = argparse.ArgumentParser()
        parser.add_argument("--emit", required=True)
        parser.add_argument("--strategy", default="MIN_MAKESPAN")
        args = parser.parse_args()
        sys.stdout.buffer.write(encode(fixture(args.emit, args.strategy)))
    else:
        unittest.main()
