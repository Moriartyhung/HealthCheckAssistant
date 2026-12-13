"""V2.3 dynamic experiment: same initial plan, same seeded disruptions, policies A / B1 / B2 / C.

usage: run_dynamic.py OUT.jsonl JOBS.jsonl     (resumable; one line per finished job)
job: {"size": "030", "scenario": "combined", "policy": "C", "wall": 3, "workers": 2, "seed": 1}
The executed schedule of every run is kept in the output so it can be re-verified (Python and Java).
"""
import json
import os
import random
import sys
import time

sys.setrecursionlimit(10000)
HERE = os.path.dirname(os.path.abspath(__file__))
FIX = os.path.join(HERE, "../../backend/src/main/resources/scheduler-demo-fixtures")
PLANS = os.path.join(HERE, "../../docs/v2.3-scheduler-experiments/dynamic-initial-plans")

from hc23.instance import from_payload  # noqa: E402
from hc23.sim import Engine, PlanRow, Scenario, check_realized, realized_metrics  # noqa: E402
from hc23 import dynamic as D  # noqa: E402

REPLAN_WALL = {"010": 5, "030": 10, "050": 20, "100": 10}     # V2.2 IntegratedDemoFixture.Cohort.replanWallSec


def initial_plan(size):
    """V2.3 MIN_MAKESPAN plan (30 s, 2 workers) of the scale fixture, computed once and stored."""
    os.makedirs(PLANS, exist_ok=True)
    path = os.path.join(PLANS, f"integrated-scale-{size}-MIN_MAKESPAN.json")
    if os.path.exists(path):
        return json.load(open(path))
    from hc_sched.v02 import canonical
    import strategy_v23
    from initial_comparison_experiment import request, with_limits
    import baseline_dispatch
    fixture = json.load(open(os.path.join(FIX, f"integrated-scale-{size}.json")))
    env = with_limits(fixture["input"], 30, 2)
    req = request(env, "MIN_MAKESPAN", fixture["visitDueSec"])
    base = baseline_dispatch.dispatch(env["payload"])["assignments"]
    reply = strategy_v23.solve(canonical.canonical_bytes({"request": req, "assignments": base}))
    result = reply["result"]
    assert result["pythonCheck"]["status"] == "PASSED"
    out = {"fixture": f"integrated-scale-{size}.json", "strategy": "MIN_MAKESPAN", "status": result["resultStatus"],
           "objective": result["solver"]["objectiveValue"], "assignments": result["assignments"]}
    json.dump(out, open(path, "w"))
    return out


def bottleneck_station(inst, rows):
    load, cap = {}, {}
    for r in rows:
        cp = r["checkpointId"]
        load[cp] = load.get(cp, 0) + r["endSec"] - r["startSec"]
    for cp in load:
        cap[cp] = max(c for _, _, c in inst.windows[cp])
    # single stations only (a pause of one station of a pooled group is a different disruption)
    pooled = {c.checkpoint_id for t in inst.tasks.values() if len(t.cands) > 1 for c in t.cands}
    return max((cp for cp in load if cp not in pooled), key=lambda cp: (load[cp] / cap[cp], cp))


def scenario(inst, rows, name, seed):
    rng = random.Random(f"{name}:{seed}:{len(inst.visits)}")
    tasks = sorted(inst.tasks)
    visits = sorted(inst.visits)
    span = max(r["endSec"] for r in rows)
    bn = bottleneck_station(inst, rows)
    sc = Scenario(name)
    if name in ("single_delay",):
        cands = sorted((r for r in rows if r["checkpointId"] == bn), key=lambda r: abs(r["startSec"] - span / 3))
        sc.delays = {cands[0]["taskId"]: 900}
    if name in ("multi_delay", "combined"):
        share = 0.15 if name == "multi_delay" else 0.08
        for t in rng.sample(tasks, max(1, int(len(tasks) * share))):
            sc.delays[t] = rng.randint(120, 600)
    if name in ("station_pause", "combined"):
        sc.pauses = [(bn, int(span * 0.25) // 15 * 15, int(span * 0.25) // 15 * 15 + 1200)]
    if name in ("late_arrival", "combined"):
        share = 0.10 if name == "late_arrival" else 0.05
        cand = [v for v in visits if inst.visits[v].arrival >= 0]
        for v in rng.sample(cand, max(1, int(len(cand) * share))):
            sc.late[v] = rng.randint(600, 1800)
    if name in ("no_show", "combined"):
        share = 0.05 if name == "no_show" else 0.03
        pool = [v for v in visits if v not in sc.late]
        sc.noshow = set(rng.sample(pool, max(1, int(len(pool) * share))))
    return sc


def policy_of(job, due):
    p, wall = job["policy"], job["wall"]
    if p == "A":
        return D.RuleShift()
    if p == "B1":
        return D.V22Integrated(wall, "MIN_MAKESPAN", due)
    if p == "B2":
        return D.V22Model(wall, "MIN_MAKESPAN", due)
    opt = D.V23Options(wall=wall, workers=job.get("workers", 2), **job.get("opts", {}))
    return D.V23Policy(opt, due, **job.get("trigger", {}))


def key(j):
    return "|".join(str(j.get(k)) for k in ("size", "scenario", "policy", "wall", "workers", "seed", "tag"))


def run(job):
    size = job["size"]
    fixture = json.load(open(os.path.join(FIX, f"integrated-scale-{size}.json")))
    inst = from_payload(fixture["input"]["payload"])
    due = fixture["visitDueSec"]
    init = initial_plan(size)
    rows = init["assignments"]
    plan = {r["taskId"]: PlanRow(r["startSec"], r["checkpointId"], r["candidateId"], r["locationId"],
                                 r["endSec"] - r["startSec"]) for r in rows}
    sc = scenario(inst, rows, job["scenario"], job["seed"])
    pol = policy_of(job, due)
    t0 = time.time()
    eng = Engine(inst, sc, plan, pol)
    realized = eng.run()
    wall = time.time() - t0
    applied = [r for r in eng.replans if r.get("applied")]
    solves = [r.get("wall", 0) for r in eng.replans]
    ch = {k: sum(c[k] for c in eng.changes) for k in ("nextStationChanged", "orderChanged", "startShiftSec",
                                                       "tasksMoved5min")}
    out = dict(job, key=key(job), scenarioFacts={"delays": sc.delays, "delaySec": sum(sc.delays.values()),
                                                 "pauses": sc.pauses, "late": sc.late, "noshow": sorted(sc.noshow)},
               metrics=realized_metrics(inst, sc, realized, due), check=check_realized(inst, sc, realized),
               replans=len(eng.replans), appliedReplans=len(applied),
               staleDiscarded=sum(1 for r in eng.replans if r.get("stale") and not r.get("applied")),
               solveSecTotal=round(sum(solves), 2), solveSecMax=round(max(solves, default=0), 2),
               solveSecMean=round(sum(solves) / len(solves), 2) if solves else 0,
               changes=ch, simWallSec=round(wall, 1), waitedForIdle=getattr(pol, "waited", None),
               replanLog=[{k: v for k, v in r.items() if k in ("at", "applied", "stale", "wall", "status", "status1",
                                                               "gain", "kept", "frozen", "tasks", "changes")}
                          for r in eng.replans][:400],
               realized=[[r["taskId"], r["startSec"], r["endSec"], r["checkpointId"]] for r in realized])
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
    for line in open(jobs_path):
        job = json.loads(line)
        if key(job) in done:
            continue
        res = run(job)
        with open(out_path, "a") as f:
            f.write(json.dumps(res) + "\n")
        m = res["metrics"]
        print(res["key"], m["makespanSec"], m["totalWaitingSec"], res["replans"], res["check"][:2], flush=True)


if __name__ == "__main__":
    main()
