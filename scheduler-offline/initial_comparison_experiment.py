"""V2.2 scheduler improvement experiment: the integrated initial comparison outside Java.

Same fixture, policy (strategy, visitDueSec, fasting=None) and waiting/makespan/tardiness definitions as
SchedulingAnalyticsComparison / SchedulingAnalyticsMetrics, and the same scripts the backend runs
(baseline_dispatch.py, strategy.py for a cold start, analytics_warm_start.py with the dispatch baseline
as CP-SAT solution hint). Only run.solverLimits (wall time, workers) and the hint vary; the synthetic facts
and their snapshotHash stay unchanged. Output: one JSON line per run. Results are measurements on one
machine: with more than one worker CP-SAT is not deterministic under a wall-time limit.

Example (repository root, PYTHONPATH = <prepared prototype>/src;scheduler-offline):
  python scheduler-offline/initial_comparison_experiment.py \
      backend/src/main/resources/scheduler-demo-fixtures/integrated-scale-100.json --wall 30 60 90 --workers 1 4
"""
import argparse
import copy
import json
import sys
import time

sys.setrecursionlimit(10000)

from hc_sched.v02 import canonical  # noqa: E402
from hc_sched.v02.validate import validate_json  # noqa: E402

import analytics_warm_start  # noqa: E402
import baseline_dispatch  # noqa: E402
import strategy as strategy_mod  # noqa: E402

STRATEGIES = ["MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN", "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS"]


def with_limits(envelope, wall, workers):
    env = copy.deepcopy(envelope)
    limits = env["payload"]["run"]["solverLimits"]
    limits["wallTimeSec"] = wall
    limits["numWorkers"] = workers
    for _ in range(2):  # snapshotHash first, then inputHash over it
        report = validate_json(canonical.canonical_bytes(env))
        env["snapshotHash"] = report.computed["snapshotHash"]
        env["inputHash"] = report.computed["inputHash"]
    assert validate_json(canonical.canonical_bytes(env)).status.name == "VALID"
    return env


def request(envelope, strategy, due):
    req = {"contractVersion": strategy_mod.VERSION, "input": envelope,
           "policy": {"strategy": strategy, "fasting": None, "visitDueSec": due}}
    req["requestHash"] = canonical.H(req)
    return req


def metrics(payload, due, rows):
    """SchedulingAnalyticsMetrics semantics: waiting = gaps after arrival minus travel, per visit."""
    visits = {v["visitId"]: v for v in payload["visits"]}
    edges = {(e["fromLocationId"], e["toLocationId"], e["mobilityProfile"]): e["selectedSec"]
             for e in payload["travelEdges"]}
    routes = {}
    for row in rows:
        routes.setdefault(row["visitId"], []).append(row)
    waits, late = [], []
    for visit_id, route in routes.items():
        visit = visits[visit_id]
        obs = visit["initialObservation"]
        end, loc = obs["atSec"], obs["locationId"]
        wait = 0
        for row in sorted(route, key=lambda r: r["startSec"]):
            wait += row["startSec"] - end - edges[(loc, row["locationId"], visit["mobilityProfile"])]
            end, loc = row["endSec"], row["locationId"]
        waits.append(wait)
        late.append(max(0, end - due[visit_id]))
    return {
        "makespanSec": max(r["endSec"] for r in rows),
        "totalWaitingSec": sum(waits),
        "averageWaitingSec": round(sum(waits) / len(waits), 2),
        "maxWaitingSec": max(waits),
        "tardyVisits": sum(1 for x in late if x > 0),
        "totalTardinessSec": sum(late),
    }


SCORE = {"MIN_TOTAL_WAITING_TIME": "totalWaitingSec", "MIN_MAKESPAN": "makespanSec",
         "MIN_MAX_WAITING_TIME": "maxWaitingSec", "MIN_TOTAL_TARDINESS": "totalTardinessSec"}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("fixture")
    ap.add_argument("--strategies", default=",".join(STRATEGIES))
    ap.add_argument("--wall", type=int, nargs="+", default=[90])
    ap.add_argument("--workers", type=int, nargs="+", default=[1])
    ap.add_argument("--mode", nargs="+", default=["cold", "warm"])
    ap.add_argument("--label", default="")
    args = ap.parse_args()
    fixture = json.load(open(args.fixture))
    base_env, due = fixture["input"], fixture["visitDueSec"]
    payload = base_env["payload"]

    t0 = time.time()
    dispatched = baseline_dispatch.dispatch(payload)
    base_rows = dispatched["assignments"]
    base_metrics = metrics(payload, due, base_rows)
    print(json.dumps({"kind": "baseline", "label": args.label, "status": dispatched["status"],
                      "seconds": round(time.time() - t0, 2), "metrics": base_metrics}), flush=True)

    for wall in args.wall:
        for workers in args.workers:
            env = with_limits(base_env, wall, workers)
            for strategy in args.strategies.split(","):
                req = request(env, strategy, due)
                for mode in args.mode:
                    t0 = time.time()
                    if mode == "warm":
                        reply = analytics_warm_start.solve_experiment(
                            canonical.canonical_bytes({"request": req, "assignments": base_rows}))
                    else:
                        reply = strategy_mod.solve_request(canonical.canonical_bytes(req))
                    elapsed = round(time.time() - t0, 2)
                    out = {"kind": "solve", "label": args.label, "strategy": strategy, "mode": mode,
                           "wall": wall, "workers": workers, "seconds": elapsed, "code": reply.get("code")}
                    result = reply.get("result")
                    if result:
                        solver = result["solver"]
                        out.update(status=solver["solveStatus"], termination=solver.get("terminationReason"),
                                   objective=solver.get("objectiveValue"), bound=solver.get("bestBound"),
                                   gap=solver.get("relativeGap"), resultStatus=result.get("resultStatus"))
                        rows = result.get("assignments") or []
                        if rows:
                            m = metrics(payload, due, rows)
                            out["metrics"] = m
                            key = SCORE[strategy]
                            out["score"] = m[key]
                            out["baselineScore"] = base_metrics[key]
                            out["objectiveMatches"] = str(m[key]) == str(solver.get("objectiveValue"))
                    print(json.dumps(out), flush=True)


if __name__ == "__main__":
    main()
