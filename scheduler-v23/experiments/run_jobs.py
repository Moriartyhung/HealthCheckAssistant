"""Resumable experiment queue: each job is one (fixture, engine, strategy, wall, workers, seed) solve.
A job whose key already appears in the output file is skipped, so the queue survives a restart.

usage: run_jobs.py OUT.jsonl JOBS.jsonl
"""
import json
import os
import sys
import time

sys.setrecursionlimit(10000)
from hc_sched.v02 import canonical  # noqa: E402

import analytics_warm_start  # noqa: E402
import baseline_dispatch  # noqa: E402
import strategy as strategy_mod  # noqa: E402
import strategy_v23  # noqa: E402
from initial_comparison_experiment import SCORE, metrics, request, with_limits  # noqa: E402

FIX = os.path.join(os.path.dirname(__file__), "../../backend/src/main/resources/scheduler-demo-fixtures")


def key(j):
    return "|".join(str(j[k]) for k in ("fixture", "engine", "strategy", "wall", "workers", "seed", "tag"))


def run(job, cache):
    fx = job["fixture"]
    if fx not in cache:
        fixture = json.load(open(os.path.join(FIX, fx)))
        payload = fixture["input"]["payload"]
        rows = baseline_dispatch.dispatch(payload)["assignments"]
        cache[fx] = (fixture, rows, metrics(payload, fixture["visitDueSec"], rows))
    fixture, base_rows, base_metrics = cache[fx]
    env = with_limits(fixture["input"], job["wall"], job["workers"])
    if job["seed"] != 1:
        env["payload"]["run"]["solverLimits"]["randomSeed"] = job["seed"]
        env = with_limits(env, job["wall"], job["workers"])
    due = fixture["visitDueSec"]
    req = request(env, job["strategy"], due)
    for k, v in job.get("env", {}).items():
        os.environ[k] = v
    t1 = time.time()
    e = job["engine"]
    if e == "v22":
        reply = strategy_mod.solve_request(canonical.canonical_bytes(req))
    elif e == "v22warm":
        reply = analytics_warm_start.solve_experiment(canonical.canonical_bytes({"request": req,
                                                                                 "assignments": base_rows}))
    elif e == "v23":
        reply = strategy_v23.solve(canonical.canonical_bytes(req))
    else:
        reply = strategy_v23.solve(canonical.canonical_bytes({"request": req, "assignments": base_rows}))
    for k in job.get("env", {}):
        os.environ.pop(k, None)
    out = dict(job, key=key(job), seconds=round(time.time() - t1, 2), code=reply.get("code"),
               baselineMetrics=base_metrics)
    result = reply.get("result")
    if result:
        sv = result["solver"]
        out.update(status=result.get("resultStatus"), objective=sv.get("objectiveValue"), bound=sv.get("bestBound"),
                   gap=sv.get("relativeGap"), pythonCheck=result["pythonCheck"]["status"],
                   solverWallSec=sv["diagnostics"].get("wallTimeSec"))
        rows = result.get("assignments") or []
        if rows:
            m = metrics(fixture["input"]["payload"], due, rows)
            out["metrics"] = m
            out["score"] = m[SCORE[job["strategy"]]]
            out["baselineScore"] = base_metrics[SCORE[job["strategy"]]]
            out["objectiveMatches"] = str(m[SCORE[job["strategy"]]]) == str(sv.get("objectiveValue"))
    return out


def main():
    out_path, jobs_path = sys.argv[1], sys.argv[2]
    done = set()
    if os.path.exists(out_path):
        for line in open(out_path):
            try:
                done.add(json.loads(line)["key"])
            except (ValueError, KeyError):
                pass
    cache = {}
    for line in open(jobs_path):
        job = json.loads(line)
        job.setdefault("tag", "")
        if key(job) in done:
            continue
        res = run(job, cache)
        with open(out_path, "a") as f:
            f.write(json.dumps(res) + "\n")
        print(res["key"], res.get("score"), res.get("status"), flush=True)


if __name__ == "__main__":
    main()
