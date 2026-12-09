"""V2.3 initial-scheduling experiment runner (one JSON line per run).

Engines: dispatch (baseline_dispatch.py), v22 (strategy.py cold), v22warm (analytics_warm_start.py with the
dispatch baseline as hint), v23 / v23warm (strategy_v23.py; options via --opt k=v). Every result is re-scored with
the SchedulingAnalyticsMetrics definitions and re-checked by the prototype checker inside the pipelines.

PYTHONPATH must contain <prototype>/src, scheduler-offline and scheduler-v23.
"""
import argparse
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

STRATEGIES = ["MIN_TOTAL_WAITING_TIME", "MIN_MAKESPAN", "MIN_MAX_WAITING_TIME", "MIN_TOTAL_TARDINESS"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("fixture")
    ap.add_argument("--engines", default="v23warm")
    ap.add_argument("--strategies", default=",".join(STRATEGIES))
    ap.add_argument("--wall", type=int, nargs="+", default=[90])
    ap.add_argument("--workers", type=int, nargs="+", default=[2])
    ap.add_argument("--seeds", type=int, nargs="+", default=[1])
    ap.add_argument("--opt", nargs="*", default=[], help="V23 env options, e.g. V23_SECONDARY_SHARE=0.25")
    ap.add_argument("--label", default="")
    args = ap.parse_args()
    for kv in args.opt:
        k, v = kv.split("=", 1)
        os.environ[k] = v
    fixture = json.load(open(args.fixture))
    base_env, due = fixture["input"], fixture["visitDueSec"]
    payload = base_env["payload"]
    t0 = time.time()
    dispatched = baseline_dispatch.dispatch(payload)
    base_rows = dispatched["assignments"]
    base_metrics = metrics(payload, due, base_rows)
    print(json.dumps({"kind": "baseline", "label": args.label, "fixture": os.path.basename(args.fixture),
                      "status": dispatched["status"], "seconds": round(time.time() - t0, 2),
                      "metrics": base_metrics}), flush=True)
    for wall in args.wall:
        for workers in args.workers:
            for seed in args.seeds:
                env = with_limits(base_env, wall, workers)
                if seed != 1:
                    env["payload"]["run"]["solverLimits"]["randomSeed"] = seed
                    env = with_limits(env, wall, workers)
                for strategy in args.strategies.split(","):
                    req = request(env, strategy, due)
                    for engine in args.engines.split(","):
                        t1 = time.time()
                        if engine == "v22":
                            reply = strategy_mod.solve_request(canonical.canonical_bytes(req))
                        elif engine == "v22warm":
                            reply = analytics_warm_start.solve_experiment(
                                canonical.canonical_bytes({"request": req, "assignments": base_rows}))
                        elif engine == "v23":
                            reply = strategy_v23.solve(canonical.canonical_bytes(req))
                        elif engine == "v23warm":
                            reply = strategy_v23.solve(canonical.canonical_bytes({"request": req,
                                                                                  "assignments": base_rows}))
                        else:
                            raise SystemExit(engine)
                        out = {"kind": "solve", "label": args.label, "fixture": os.path.basename(args.fixture),
                               "engine": engine, "strategy": strategy, "wall": wall, "workers": workers,
                               "seed": seed, "seconds": round(time.time() - t1, 2), "code": reply.get("code"),
                               "opts": args.opt}
                        result = reply.get("result")
                        if result:
                            sv = result["solver"]
                            out.update(status=result.get("resultStatus"), objective=sv.get("objectiveValue"),
                                       bound=sv.get("bestBound"), gap=sv.get("relativeGap"),
                                       pythonCheck=result["pythonCheck"]["status"])
                            rows = result.get("assignments") or []
                            if rows:
                                m = metrics(payload, due, rows)
                                out["metrics"] = m
                                out["score"] = m[SCORE[strategy]]
                                out["baselineScore"] = base_metrics[SCORE[strategy]]
                                out["objectiveMatches"] = str(m[SCORE[strategy]]) == str(sv.get("objectiveValue"))
                        print(json.dumps(out), flush=True)


if __name__ == "__main__":
    main()
