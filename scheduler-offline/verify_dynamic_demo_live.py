"""Replay the shipped Stage 05D catalog through the real local Vite and Spring Boot API."""
import argparse
import os
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
from benchmark_demo_api import DemoClient, local_url


CASES = {
    "routine": {
        "after-first": "CANDIDATE_READY",
        "manual-lock": "CANDIDATE_READY",
        "in-progress": "CANDIDATE_READY",
        "capacity-drop": "CANDIDATE_READY",
        "late-arrival": "CANDIDATE_READY",
    },
    "edge-cases": {
        "missing-location": "DATA_INCOMPLETE",
        "queue-policy": "POLICY_UNRESOLVED",
        "occupancy-conflict": "FIXED_ASSIGNMENT_CONFLICT",
        "infeasible": "INFEASIBLE",
        "expired-observation": "STALE_SNAPSHOT",
    },
}
STRATEGY = "MIN_MAKESPAN"
VERSION_HEADERS = {
    "baselineRunId": "X-HC-Scheduler-Baseline-Run",
    "baselineRevision": "X-HC-Scheduler-Baseline-Revision",
    "snapshotHash": "X-HC-Scheduler-Snapshot",
}


def assert_http_error(status, request):
    try:
        request()
    except ValueError as error:
        assert str(error).endswith(f"HTTP {status}"), str(error)
    else:
        raise AssertionError(f"expected HTTP {status}")


def completed(client, started):
    path = f"/dynamic/jobs/{started['id']}"
    deadline = time.monotonic() + 20
    while time.monotonic() < deadline:
        job = client.request(path)
        for field in ("id", "scenarioId", "stepId", "visitAlias", "strategy", "version",
                      "observationRevision", "policyRevision", "publicationStatus"):
            assert job[field] == started[field], field
        if job["status"] == "COMPLETED":
            return job["result"]
        assert job["status"] == "RUNNING" and job["result"] is None
        time.sleep(.15)
    raise AssertionError(f"job did not finish for {started['stepId']}")


def interval(stop):
    return tuple(stop[field] for field in ("taskId", "occurrenceNo", "offeringId", "checkpointId", "startSec", "endSec"))


def assert_candidate(step, result, version):
    assert result["javaValidation"] == "PASSED"
    assert result["solverStatus"] in {"FEASIBLE", "OPTIMAL"}
    comparison = result["comparison"]
    baseline = comparison["baseline"]
    candidate = comparison["candidate"]
    assert baseline["runId"] == version["baselineRunId"]
    assert baseline["revision"] == version["baselineRevision"]
    assert comparison["versions"] == {
        **version, "candidateRunId": candidate["runId"], "candidateRevision": candidate["revision"],
    }
    assert candidate["feasible"] and candidate["metrics"] is not None
    assert result["candidateNext"]["versions"] == comparison["versions"]
    for plan in (baseline, candidate):
        assert sorted(interval(a) for group in plan["byVisit"] for a in group["assignments"]) == sorted(
            interval(a) for group in plan["byStation"] for a in group["assignments"])
    changes = comparison["changes"]
    if step == "after-first":
        assert any(row["occurrenceNo"] == 1 and row["status"] == "COMPLETED_SINCE_BASELINE"
                   and row["after"] is None for row in changes)
        assert any(row["occurrenceNo"] == 2 and row["after"]["checkpointId"] == "S1"
                   for row in changes if row["after"] is not None)
    elif step == "manual-lock":
        locked = [row for row in changes if row["reason"] == "MANUAL_LOCK"]
        assert locked and all(interval(row["before"]) == interval(row["after"]) for row in locked)
    elif step == "in-progress":
        fixed = [row["after"] for row in changes if row["reason"] == "FIXED_EXECUTION_OBSERVATION"]
        assert fixed and interval(fixed[0])[-3:] == ("S1", 20, 70)
        assert all(row["after"]["startSec"] >= 85 for row in changes if row["taskId"] == "B")
    elif step == "capacity-drop":
        assert not baseline["feasible"] and not comparison["metricsComparable"]
        assert any("CAPACITY" in issue["code"] for issue in baseline["issues"])
    elif step == "late-arrival":
        assert not baseline["feasible"]
        assert all(row["after"]["startSec"] >= 90 for row in changes if row["taskId"] == "B")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", type=local_url, default="http://127.0.0.1:5173")
    options = parser.parse_args()
    user, password = os.getenv("V2_TEST_USERNAME"), os.getenv("V2_TEST_PASSWORD")
    if not user or not password:
        parser.error("set the local synthetic credentials in the environment")
    client = DemoClient(options.base_url, user, password)
    guest = DemoClient(options.base_url, user, password)
    guest.headers.pop("Authorization")
    catalog = {scene["id"]: {step["id"]: step for step in scene["steps"]}
               for scene in client.request("/dynamic/scenarios")}
    assert catalog.keys() == CASES.keys()
    job_ids = set()
    for scene, steps in CASES.items():
        assert catalog[scene].keys() == steps.keys()
        for step_id, expected in steps.items():
            step = catalog[scene][step_id]
            version = {key: step[key] for key in VERSION_HEADERS}
            client.headers.update({header: version[key] for key, header in VERSION_HEADERS.items()})
            client.headers["X-HC-Scheduler-Visit"] = step["visitAliases"][0]
            path = f"/scenarios/{scene}/replans/{step_id}/{STRATEGY}"
            if step_id == "after-first":
                assert_http_error(403, lambda: client.request(path, "POST"))
                client.request("/csrf")
                assert_http_error(403, lambda: client.request(path, "POST", "invalid-token"))
                client.headers[VERSION_HEADERS["snapshotHash"]] = "0" * 64
                assert_http_error(409, lambda: client.request(path, "POST", client.request("/csrf")["token"]))
                client.headers[VERSION_HEADERS["snapshotHash"]] = version["snapshotHash"]
            started = client.request(path, "POST", client.request("/csrf")["token"])
            assert started["result"] is None and started["version"] == version
            assert started["publicationStatus"] == "NOT_PUBLISHED"
            assert started["id"] not in job_ids, "different snapshots reused one job"
            job_ids.add(started["id"])
            if step_id == "after-first":
                assert_http_error(401, lambda: guest.request(f"/dynamic/jobs/{started['id']}"))
                assert client.request(path, "POST", client.request("/csrf")["token"])["id"] == started["id"]
            result = completed(client, started)
            assert result["outcome"] == expected, (step_id, result["outcome"])
            assert result["publicationStatus"] == "NOT_PUBLISHED"
            if expected == "CANDIDATE_READY":
                assert_candidate(step_id, result, version)
            else:
                assert all(result[field] is None for field in ("comparison", "candidateNext", "baselineNext", "t11"))
            if step_id == "infeasible":
                assert result["solverStatus"] == "INFEASIBLE"
            print(f"{scene}/{step_id} {result['outcome']} solver={result['solverStatus']} Java={result['javaValidation']}")
    print("PASS 10 real scenarios, missing/invalid CSRF 403, snapshot conflict 409, anonymous poll 401, versioned job reuse")


if __name__ == "__main__":
    main()
