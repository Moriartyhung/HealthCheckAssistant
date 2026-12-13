"""Trade-off study (report §5.4): minimise total waiting subject to makespan <= cap (epsilon constraint), and
minimise makespan subject to total waiting <= cap, on the 100-visit cohort. Research only: the four contract
strategies are unchanged; these runs use the V2.3 model with an extra constraint, exact metrics and the checker.

usage: run_pareto.py OUT.jsonl
"""
import json
import os
import sys
import time

sys.setrecursionlimit(10000)
from ortools.sat.python import cp_model  # noqa: E402

from hc23 import bounds as B  # noqa: E402
from hc23.greedy import best_hint, check_rows, metrics as gmetrics  # noqa: E402
from hc23.instance import from_payload  # noqa: E402
from hc23.model import add_metrics, build  # noqa: E402
from hc23.solve import Options, _extract, _hint, _read  # noqa: E402
from hc23.lns import lns_improve  # noqa: E402
import baseline_dispatch  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
FIX = os.path.join(HERE, "../../backend/src/main/resources/scheduler-demo-fixtures/integrated-scale-100.json")


def solve_capped(inst, due, primary, cap_metric, cap_sec, wall, hint_rows, workers=2):
    t0 = time.perf_counter()
    head, tail, _ = B.heads_tails(inst)
    b = build(inst, cp_model, 15, head_tail=(head, tail))
    met = add_metrics(inst, b, due)
    b.model.add(met[cap_metric] <= cap_sec // 15)
    b.model.minimize(met[primary])
    if hint_rows:
        _hint(b, inst, hint_rows)
    s = cp_model.CpSolver()
    s.parameters.num_workers = workers
    s.parameters.max_time_in_seconds = wall * 0.4
    st = s.solve(b.model)
    if s.status_name(st) not in ("OPTIMAL", "FEASIBLE"):
        return None, s.status_name(st)
    vals = _read(b, s)
    best = s.objective_value
    if s.status_name(st) != "OPTIMAL":
        opt = Options(wall=wall, workers=workers, seed=1)
        vals, best, _ = lns_improve(inst, b, cp_model, vals, best, opt, deadline=t0 + wall)
    rows = _extract(inst, b, vals)
    assert check_rows(inst, rows)
    return rows, s.status_name(st)


def main():
    out = sys.argv[1]
    fixture = json.load(open(FIX))
    payload = fixture["input"]["payload"]
    inst = from_payload(payload)
    due = fixture["visitDueSec"]
    base = baseline_dispatch.dispatch(payload)["assignments"]
    # candidate hints: dispatch, the greedy rules, and the stored V2.3 MIN_MAKESPAN plan (every one re-checked)
    from hc23.greedy import schedule
    plan_path = os.path.join(HERE, "../../docs/v2.3-scheduler-experiments/dynamic-initial-plans/"
                                   "integrated-scale-100-MIN_MAKESPAN.json")
    pool = [base] + [schedule(inst, r) for r in ("arrival", "mwkr", "bottleneck")]
    if os.path.exists(plan_path):
        pool.append(json.load(open(plan_path))["assignments"])
    pool = [r for r in pool if r and check_rows(inst, r)]
    done = set()
    if os.path.exists(out):
        done = {json.loads(l)["key"] for l in open(out)}
    plans = []
    for cap in (6825, 6900, 7050, 7200, 7500, 7740):
        plans.append(("totalWaiting", "makespan", cap))
    for cap in (107250, 120000, 140000, 170000, 200000):
        plans.append(("makespan", "totalWaiting", cap))
    for primary, capm, cap in plans:
        key = f"{primary}|{capm}<={cap}"
        if key in done:
            continue
        ok = [r for r in pool if gmetrics(inst, r, due)[capm] <= cap]
        hint = min(ok, key=lambda r: gmetrics(inst, r, due)[primary]) if ok else None
        rows, status = solve_capped(inst, due, primary, capm, cap, 90, hint)
        rec = {"key": key, "primary": primary, "cap": {capm: cap}, "status": status}
        if rows:
            m = gmetrics(inst, rows, due)
            rec["metrics"] = m
            rec["averageWaitingSec"] = round(m["totalWaiting"] / len(inst.visits), 1)
        with open(out, "a") as f:
            f.write(json.dumps(rec) + "\n")
        print(rec, flush=True)


if __name__ == "__main__":
    main()
