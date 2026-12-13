"""V2.3 dynamic replan: same hc-scheduler-dynamic/0.1 wire, preflight (dynamic_contract.read_problem) and reply
shape as dynamic_replan.py, so Java's DynamicReplanFlow / DynamicReplanVerifier verify it unchanged. Only the
model and search differ (V2.3 model: pooled identical stations, time grid, head/tail domains, pruned routes,
completion tied to the last arc; warm start from the verified baseline; up to 8 workers; optional multi-objective stability phase).

Time grid. g is the gcd of every structural quantity (durations, travel, lags, capacity-window bounds, manual
slots, horizon). Release-type times that are not on the grid (replan time, patient availability, end of a service
in progress) are rounded UP and deadline-type times DOWN. This only removes start times, never adds one, so every
returned plan satisfies the original constraints; because of that restriction a plan is reported OPTIMAL only when
no time had to be rounded (otherwise FEASIBLE with the proven bound of the restricted model withheld).
"""
from collections import defaultdict
from functools import reduce
from math import gcd
import json
import os
from pathlib import Path
import sys
import time

if __name__ == "__main__":
    sys.path.insert(0, str(Path(__file__).resolve().parent))

import dynamic_contract
from dynamic_contract import HASH_PROFILE, MAX_BYTES, VERSION, ReplanError, envelopes, fixed_anchor, read_problem
from hc_sched.v02.canonical import CanonicalError, H
from hc_sched.v02.timebase import TimeError

from hc23.instance import Cand, Instance, Prec, TaskInfo, VisitInfo
from hc23.model import PRIMARY, add_metrics, build
from hc23 import bounds as B

MAX_WORKERS = 8
STABILITY_SHARE = float(os.environ.get("V23_DYNAMIC_STABILITY_SHARE", "0.3"))


def _grid(problem, manual):
    vals = [problem.horizon]
    vals += [o["durationSec"] for o in problem.offerings.values()]
    vals += list(problem.edges.values())
    for c in problem.constraints:
        vals.append(c["minLagSec"])
        if c["maxLagSec"] is not None:
            vals.append(c["maxLagSec"])
    for segs in problem.capacity.values():
        for a, b, _ in segs:
            vals += [a, b]
    for row in manual.values():
        vals += [row["startSec"], row["endSec"]]
    return max(1, reduce(gcd, [abs(int(v)) for v in vals], 0))


def to_instance(problem):
    """Remaining problem as a V2.3 Instance + fixed blocks. Returns (inst, blocks, g, exact, meta)."""
    manual = {t: r for t, r in problem.fixed.items() if r["lockKind"] == "MANUAL"}
    actual = {t: r for t, r in problem.fixed.items() if r["lockKind"] == "ACTUAL"}
    g = _grid(problem, manual)
    rounded = []

    def up(x):
        y = -(-int(x) // g) * g
        if y != x:
            rounded.append(x)
        return y

    def down(x):
        y = (int(x) // g) * g
        if y != x:
            rounded.append(x)
        return y

    cutoff = problem.cutoff
    tasks_by_visit = defaultdict(list)
    for t in list(problem.candidates) + list(manual):
        tasks_by_visit[problem.tasks[t]["visitId"]].append(t)
    running = {problem.tasks[t]["visitId"]: t for t in actual}
    visits = {}
    for v, ts in tasks_by_visit.items():
        if v in running:
            r = actual[running[v]]
            anchor, loc = r["endSec"], problem.offerings[r["offeringId"]]["locationId"]
        else:
            obs = problem.visit_observations[v]
            anchor, loc = obs["availableAtSec"], obs["locationId"]
        visits[v] = VisitInfo(v, up(anchor), loc, problem.visits[v]["mobilityProfile"], None, None, list(ts))
    bounds_in = defaultdict(list)   # task -> [(kind, toAnchor, value)] from a completed / running predecessor
    precs = []
    movable = set(problem.candidates) | set(manual)
    for c in problem.constraints:
        a, b = c["fromTaskId"], c["toTaskId"]
        if a in movable and b in movable:
            precs.append(Prec(a, b, c["fromAnchor"], c["toAnchor"], c["minLagSec"], c["maxLagSec"]))
        elif b in movable:
            base = (actual[a]["startSec"] if c["fromAnchor"] == "START" else actual[a]["endSec"]) if a in actual \
                else fixed_anchor(problem, a, c["fromAnchor"])
            bounds_in[b].append(("min", c["toAnchor"], base + c["minLagSec"]))
            if c["maxLagSec"] is not None:
                bounds_in[b].append(("max", c["toAnchor"], base + c["maxLagSec"]))
        # a constraint into a completed or running task was already checked by read_problem

    def cand_bounds(t, dur, lo, hi):
        for kind, anchor, value in bounds_in[t]:
            if kind == "min":
                lo = max(lo, value - (dur if anchor == "END" else 0))
            else:
                hi = min(hi, value + (dur if anchor == "START" else 0))
        return lo, hi
    tasks = {}
    for t, rows in problem.candidates.items():
        info = problem.tasks[t]
        cands = []
        for r in rows:
            o = problem.offerings[r["offeringId"]]
            lo, hi = cand_bounds(t, o["durationSec"], max(r["earliestSec"], cutoff), r["latestEndSec"])
            cands.append(Cand(r["candidateId"], r["offeringId"], o["checkpointId"], o["locationId"], up(lo), down(hi),
                              o["durationSec"], o["resourceDemand"], ""))
        cands = [c for c in cands if c.earliest + c.duration <= c.latest_end]
        if not cands:
            raise ReplanError("INFEASIBLE", "HARD_WINDOW_EMPTY")
        tasks[t] = TaskInfo(t, info["visitId"], info["examDefId"], cands)
    for t, r in manual.items():
        o = problem.offerings[r["offeringId"]]
        tasks[t] = TaskInfo(t, problem.tasks[t]["visitId"], problem.tasks[t]["examDefId"],
                            [Cand("MANUAL:" + t, r["offeringId"], o["checkpointId"], o["locationId"], r["startSec"],
                                  r["endSec"], r["endSec"] - r["startSec"], o["resourceDemand"], "")])
    # every directed edge a route may use must be a trusted fact (same check as dynamic_replan.add_route)
    for v, vi in visits.items():
        locs = [sorted({c.location_id for c in tasks[t].cands}) for t in vi.tasks]
        pairs = [(vi.init_loc, l) for ls in locs for l in ls]
        pairs += [(a, b) for i, la in enumerate(locs) for j, lb in enumerate(locs) if i != j for a in la for b in lb]
        if any((a, b, vi.mobility) not in problem.edges for a, b in pairs):
            raise ReplanError("DATA_INCOMPLETE")
    windows = {cp: [(a, b, amt) for a, b, amt in segs] for cp, segs in problem.capacity.items()}
    blocks = defaultdict(list)
    for t, r in actual.items():
        cp = problem.offerings[r["offeringId"]]["checkpointId"]
        demand = problem.offerings[r["offeringId"]]["resourceDemand"]
        for _ in range(demand):
            blocks[cp].append((down(max(cutoff, r["startSec"])), up(r["endSec"])))
    inst = Instance(problem.horizon, visits, tasks, precs, dict(problem.edges), windows, {})
    return inst, dict(blocks), g, not rounded, {"manual": manual, "actual": actual}


def optimize(problem, *, workers=None):
    from ortools.sat.python import cp_model
    from hc23.solve import _extract, _hint, _read
    t0 = time.perf_counter()
    limits = problem.run["solverLimits"]
    inst, blocks, g, exact, meta = to_instance(problem)
    head, tail, _ = B.heads_tails(inst)
    b = build(inst, cp_model, g, head_tail=(head, tail), blocks=blocks)
    due = {v: problem.due[v] for v in inst.visits if v in problem.due}
    met = add_metrics(inst, b, due)
    primary = met[PRIMARY[problem.strategy]]
    b.model.minimize(primary)
    # warm start: the verified baseline, shifted uniformly past the replan time (V2.2's hint, on the V2.3 model)
    pending = [t for t in problem.candidates if t in problem.baseline]
    hinted = False
    if pending and len(pending) == len(problem.candidates):
        shift = max(0, inst.horizon and (min(c.earliest for t in pending for c in inst.tasks[t].cands)
                                         - min(problem.baseline[t]["startSec"] for t in pending)))
        rows = []
        for t in inst.tasks:
            if t in meta["manual"]:
                r = meta["manual"][t]
                c = inst.tasks[t].cands[0]
                rows.append({"taskId": t, "startSec": r["startSec"], "endSec": r["endSec"],
                             "candidateId": c.candidate_id, "locationId": c.location_id})
                continue
            slot = problem.baseline[t]
            c = next((c for c in inst.tasks[t].cands if c.offering_id == slot["offeringId"]), inst.tasks[t].cands[0])
            s = -(-(slot["startSec"] + shift) // g) * g
            rows.append({"taskId": t, "startSec": s, "endSec": s + c.duration, "candidateId": c.candidate_id,
                         "locationId": c.location_id})
        _hint(b, inst, rows)
        hinted = True
    solver = cp_model.CpSolver()
    p = solver.parameters
    wall = float(limits["wallTimeSec"])
    p.num_workers = int(workers or limits["numWorkers"])
    p.random_seed = int(limits["randomSeed"])
    p.max_time_in_seconds = max(0.5, wall * (1 - STABILITY_SHARE) - (time.perf_counter() - t0))
    code = solver.solve(b.model)
    name = solver.status_name(code)
    if name == "INFEASIBLE":
        return ("INFEASIBLE", "INFEASIBLE", "PROVEN_INFEASIBLE", []) if exact else \
            ("UNKNOWN", "UNKNOWN", "UNSPECIFIED", [])
    if name == "UNKNOWN":
        return "UNKNOWN", "UNKNOWN", "UNSPECIFIED", []
    if name == "MODEL_INVALID":
        return "SOLVER_ERROR", "MODEL_INVALID", "MODEL_REJECTED", []
    vals = _read(b, solver)
    proven = name == "OPTIMAL" and exact
    rest = wall - (time.perf_counter() - t0)
    if STABILITY_SHARE and rest > 0.3 and hinted and not proven:
        # stability: same or better primary; then less waiting and least total shift from the baseline plan
        m = b.model
        best = int(round(solver.objective_value))
        m.clear_objective()
        m.clear_hints()
        m.add(primary <= best)
        devs = []
        for t, tv in b.tasks.items():
            if t in problem.baseline and t not in meta["manual"]:
                d = m.new_int_var(0, b.H, "")
                m.add_abs_equality(d, tv.start - problem.baseline[t]["startSec"] // g)
                devs.append(d)
        # multi-objective phase (report §7.5 "多目標"): with the primary held, least total waiting first, then the
        # least shift from the verified plan (weight 10 per grid unit of waiting against 1 per unit of shift)
        m.minimize(10 * met["totalWaiting"] + sum(devs))
        for t, tv in b.tasks.items():
            m.add_hint(tv.start, vals[("s", t)])
        s2 = cp_model.CpSolver()
        s2.parameters.num_workers = p.num_workers
        s2.parameters.random_seed = p.random_seed
        s2.parameters.max_time_in_seconds = rest
        if s2.status_name(s2.solve(m)) in ("OPTIMAL", "FEASIBLE"):
            vals = _read(b, s2)
    rows = _extract(inst, b, vals, blocks)
    status = "OPTIMAL" if proven else "FEASIBLE"
    by_visit = defaultdict(list)
    for r in rows:
        t = r["taskId"]
        lock = "MANUAL" if t in meta["manual"] else "NONE"
        by_visit[r["visitId"]].append({
            "taskId": t, "visitId": r["visitId"], "occurrenceNo": problem.tasks[t]["occurrenceNo"],
            "candidateId": None if lock == "MANUAL" else r["candidateId"], "offeringId": r["offeringId"],
            "checkpointId": r["checkpointId"], "startSec": r["startSec"], "endSec": r["endSec"], "orderNo": 0,
            "lockKind": lock})
    for t, r in meta["actual"].items():
        o = problem.offerings[r["offeringId"]]
        by_visit[problem.tasks[t]["visitId"]].append({
            "taskId": t, "visitId": problem.tasks[t]["visitId"], "occurrenceNo": problem.tasks[t]["occurrenceNo"],
            "candidateId": None, "offeringId": r["offeringId"], "checkpointId": o["checkpointId"],
            "startSec": r["startSec"], "endSec": r["endSec"], "orderNo": 0, "lockKind": "ACTUAL"})
    assignments = []
    for v in sorted(by_visit):
        route = sorted(by_visit[v], key=lambda r: (r["startSec"], r["endSec"]))
        for i, r in enumerate(route, 1):
            r["orderNo"] = i
        assignments += route
    return "CANDIDATE_READY", status, "PROVEN_OPTIMAL" if proven else "UNSPECIFIED", assignments


def solve(raw: bytes) -> dict:
    result = dict.fromkeys(("correlationId", "snapshotId", "snapshotHash", "inputHash", "baseRevisionHash",
                            "baselineRunId", "baselineRevision", "runId"))
    result.update(contractVersion=VERSION, hashProfile=HASH_PROFILE, publicationStatus="NOT_PUBLISHED")
    previous = dynamic_contract.MAX_WORKERS
    dynamic_contract.MAX_WORKERS = MAX_WORKERS
    try:
        request = envelopes(raw)
        payload = request["payload"]
        baseline = payload["baseline"]
        result.update({key: request[key] for key in ("correlationId", "snapshotId", "snapshotHash", "inputHash")})
        result.update(baselineRunId=baseline["baselineRunId"], baselineRevision=baseline["baselineRevision"])
        if isinstance(payload["run"], dict):
            result["runId"] = payload["run"].get("runId")
        if "revisionVector" in payload["facts"]:
            result["baseRevisionHash"] = H(payload["facts"]["revisionVector"])
        problem = read_problem(request)
        if problem.candidates or problem.fixed:
            outcome, status, reason, assignments = optimize(problem)
        else:
            outcome, status, reason, assignments = "NO_REMAINING_TASKS", "NOT_RUN", "NOT_STARTED", []
    except ReplanError as error:
        outcome, status, reason, assignments = str(error), "NOT_RUN", error.reason, []
        if str(error) == "INFEASIBLE" and error.reason == "HARD_WINDOW_EMPTY":
            outcome, status = "INFEASIBLE", "NOT_RUN"
    except (TimeError, CanonicalError, RecursionError):
        outcome, status, reason, assignments = "INPUT_INVALID", "NOT_RUN", "NOT_STARTED", []
    finally:
        dynamic_contract.MAX_WORKERS = previous
    result.update(outcome=outcome, solverStatus=status, terminationReason=reason, assignments=assignments)
    return result


if __name__ == "__main__":
    reply = solve(sys.stdin.buffer.read(MAX_BYTES + 1))
    print(json.dumps(reply, ensure_ascii=True, separators=(",", ":"), allow_nan=False))
