"""Exercise the real local web proxy, Spring API and CP-SAT; print synthetic assertions only."""
import argparse
import os
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parent))
from benchmark_demo_api import DemoClient, local_url, summarize, verify_job

EXPECTED = {"MIN_TOTAL_WAITING_TIME": "120", "MIN_MAKESPAN": "165",
            "MIN_MAX_WAITING_TIME": "90", "MIN_TOTAL_TARDINESS": "15"}


def await_job(client, started):
    deadline = time.monotonic() + 55
    while time.monotonic() < deadline:
        state = client.request(f"/jobs/{started['id']}")
        verify_job(state, started["scenarioId"], started["id"])
        if state["status"] == "COMPLETED":
            return state["results"]
        time.sleep(.25)
    raise AssertionError("job did not complete")


def assignments(row, grouping):
    return sorted((a["visitId"], a["taskId"], a["checkpointId"], a["startSec"], a["endSec"])
                  for group in row[grouping] for a in group["assignments"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", type=local_url, default="http://127.0.0.1:5173")
    args = parser.parse_args()
    user = os.getenv("V2_TEST_USERNAME")
    password = os.getenv("V2_TEST_PASSWORD")
    if not user or not password:
        parser.error("set the local test credentials in the environment")
    client = DemoClient(args.base_url, user, password)
    assert set(client.request("/strategies")) == EXPECTED.keys()
    assert len(client.request("/scenarios")) == 5
    path = "/scenarios/three-visits/comparisons"
    token = client.request("/csrf")["token"]
    try:
        client.request(path, "POST")
    except ValueError as error:
        assert str(error).endswith("HTTP 403")
    else:
        raise AssertionError("POST without the CSRF header was accepted")
    started = client.request(path, "POST", token)
    assert client.request(path, "POST", client.request("/csrf")["token"])["id"] == started["id"]
    rows = await_job(client, started)
    summarize("three-visits", rows)
    assert {row["objectiveType"]: row["objectiveValue"] for row in rows} == EXPECTED
    for row in rows:
        assert row["solverStatus"] == "OPTIMAL"
        assert assignments(row, "byVisit") == assignments(row, "byStation")
    waiting = next(row for row in rows if row["objectiveType"] == "MIN_TOTAL_WAITING_TIME")
    assert [item[1:] for item in assignments(waiting, "byStation")] == [
        ("40", "6", 90, 180), ("41", "6", 15, 45), ("42", "6", 45, 90)]
    token = client.request("/csrf")["token"]
    impossible = client.request("/scenarios/infeasible/runs/MIN_MAKESPAN", "POST", token)
    result = await_job(client, impossible)[0]
    assert result["solverStatus"] == "INFEASIBLE" and result["javaValidation"] == "NOT_RUN"
    assert result["publicationStatus"] == "NOT_PUBLISHED"
    assert not result["byVisit"] and not result["byStation"] and result["metrics"] is None
    print("PASS: local catalog, CSRF, duplicate job, common input, four optima, matching intervals, infeasible")


if __name__ == "__main__":
    main()
