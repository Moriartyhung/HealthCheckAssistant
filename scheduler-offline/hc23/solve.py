"""V2.3 solve pipeline: same request / reply contract as V2.2 strategy.py (hc-scheduler-offline/0.3), same
validation, same Python checker and same exact evaluator (strategy.Policy.evaluate), different CP-SAT model and
search. Java verifies the reply exactly as it verifies V2.2.
"""
from __future__ import annotations

import time
from dataclasses import dataclass, field
from decimal import Decimal
from math import gcd
from typing import Any

from hc_sched.v02 import canonical
from hc_sched.v02.checker import check_result, gap_string
from hc_sched.v02.solve import _base_result, decimal_text, precheck
from hc_sched.v02.validate import ValidationStatus, validate_json

from . import bounds as B
from .instance import from_payload
from .model import PRIMARY, add_metrics, build, fasting_term

ENGINE_TAG = "V2.3"

# Secondary objective used only after the primary phase, with the primary held at (or below) its value.
SECONDARY = {"MIN_MAKESPAN": "totalWaiting", "MIN_TOTAL_TARDINESS": "totalWaiting",
             "MIN_TOTAL_WAITING_TIME": "makespan", "MIN_MAX_WAITING_TIME": "totalWaiting"}


@dataclass
class Options:
    wall: float = 90.0                 # total wall budget (s) for all CP-SAT phases
    workers: int = 4
    seed: int = 1
    pooling: bool = True
    scale: bool = True
    tighten: bool = True
    prune_arcs: bool = True
    lb_cut: bool = True                # objective >= proven analytic lower bound (makespan only, valid cut)
    secondary_share: float = 0.0       # 0 = pure single objective; e.g. 0.25 = last 25% on the secondary
    hint_rows: list | None = None
    lns_rounds: int = -1               # 1 = custom LNS after the main phase, 0 = off, -1 = auto
    lns_main_share: float = 0.4        # share of the primary budget given to the plain CP-SAT phase before LNS
    log: bool = False
    tiebreak: bool = False             # lexicographic tie-break for min-max objectives (see solve_core); off: §5.3
    greedy: bool = True                # hybrid: best of fast priority heuristics (and the given hint) as hint
    greedy_tries: int = 12
    extra_params: dict = field(default_factory=dict)


@dataclass
class Run:
    status: str
    values: dict
    objective: float | None
    bound: float | None
    wall: float
    phases: list


def scale_unit(inst, policy):
    g = inst.time_gcd(list(policy.due.values()) + list(policy.fasting_cutoffs.values()))
    return g


def _hint(b, inst, rows):
    """Full solution hint from assignment rows (seconds): starts, arcs, completions."""
    s = lambda x: x // b.g
    by_task = {r["taskId"]: r for r in rows}
    m = b.model
    hinted = set()

    def h(var, val):
        if isinstance(var, bool) or isinstance(var, int):
            return
        try:
            idx = var.index
        except AttributeError:
            return
        if idx in hinted:
            return
        hinted.add(idx)
        m.add_hint(var, int(val))

    routes = {}
    for tid, tv in b.tasks.items():
        r = by_task[tid]
        h(tv.start, s(r["startSec"]))
        if not isinstance(tv.dur, int):
            h(tv.dur, s(r["endSec"] - r["startSec"]))
        for cid, x in tv.presence.items():
            h(x, cid == r["candidateId"])
        for loc, ll in tv.loc_lits.items():
            if ll is not True:
                h(ll, loc == r["locationId"])
        routes.setdefault(tv.visit_id, []).append((r["startSec"], tid))
    for vid, arcs in b.arcs.items():
        order = [None] + [t for _, t in sorted(routes[vid])] + [None]
        active = set(zip(order, order[1:]))
        for fa, fb, lit in arcs:
            h(lit, (fa, fb) in active)
        h(b.completion[vid], s(max(by_task[t]["endSec"] for t in inst.visits[vid].tasks)))


def _complete_hint(b, cp_model, rows, opt):
    """Turn the start-time hint into a hint for EVERY model variable: solve a copy with the starts fixed to the
    hint (a fast propagation, at most 2 s, 1 worker), then hint all variables with that solution. CP-SAT then
    starts from a complete, feasible assignment instead of having to repair a partial one (min-max objectives
    otherwise sometimes returned UNKNOWN within 5 s, report §9). The search space is unchanged."""
    by_task = {r["taskId"]: r for r in rows}
    sub = b.model.clone()
    for tid, tv in b.tasks.items():
        sub.add(sub.get_int_var_from_proto_index(tv.start.index) == by_task[tid]["startSec"] // b.g)
    s = cp_model.CpSolver()
    s.parameters.max_time_in_seconds = 2.0
    s.parameters.num_workers = 1
    if s.status_name(s.solve(sub)) not in ("OPTIMAL", "FEASIBLE"):
        return False
    values = s.response_proto.solution
    b.model.clear_hints()
    for i, v in enumerate(values):
        b.model.add_hint(b.model.get_int_var_from_proto_index(i), int(v))
    b.stats["completeHint"] = True
    return True


def _params(solver, opt: Options, wall: float):
    p = solver.parameters
    p.max_time_in_seconds = max(0.1, wall)
    p.num_workers = opt.workers
    p.random_seed = opt.seed
    p.log_search_progress = opt.log
    for k, v in opt.extra_params.items():
        setattr(p, k, v)


def solve_core(inst, policy, opt: Options, cp_model):
    """Build + solve. Returns (Built, Run, assignment-rows-in-seconds or None, model stats)."""
    t0 = time.perf_counter()
    g = scale_unit(inst, policy) if opt.scale else 1
    ht = None
    if opt.tighten:
        head, tail, _ = B.heads_tails(inst)
        ht = (head, tail)
    b = build(inst, cp_model, g, pooling=opt.pooling, tighten=opt.tighten, prune_arcs=opt.prune_arcs, head_tail=ht)
    met = add_metrics(inst, b, policy.due)
    key = PRIMARY[policy.strategy]
    primary = met[key]
    food = fasting_term(inst, b, policy.fasting_cutoffs) if policy.fasting_cutoffs else 0
    objective = primary + policy.fasting_weight * food if policy.fasting_weight else primary
    lb_seconds = None
    if opt.lb_cut and key == "makespan" and not policy.fasting_weight:
        lb_seconds = B.analytic_bounds(inst)["makespanAnalytic"]
        b.model.add(met["makespan"] >= -(-lb_seconds // g))     # ceil(lb/g): valid, makespan is a multiple of g
    # Lexicographic tie-break (opt.tiebreak): minimise M*objective + secondary with M > max(secondary), so the
    # optimum of the objective is unchanged; the secondary only orders equal-objective schedules and gives the
    # search a gradient on min-max plateaus. Reported values and bounds are converted back to the objective.
    tie_m = None
    if opt.tiebreak and key in ("maxWaiting", "makespan") and not policy.fasting_weight:
        secondary = met["totalWaiting"] if key == "maxWaiting" else sum(b.completion.values())
        tie_m = b.H * len(inst.visits) + 1
        b.model.minimize(tie_m * objective + secondary)
    else:
        b.model.minimize(objective)
    hint_rows = opt.hint_rows
    if opt.greedy:
        from .greedy import best_hint
        metric = {"makespan": "makespan", "totalWaiting": "totalWaiting", "maxWaiting": "maxWaiting",
                  "totalTardiness": "totalTardiness"}[key]
        best, scores = best_hint(inst, metric, policy.due if key == "totalTardiness" else None,
                                 extra_rows=[opt.hint_rows] if opt.hint_rows else [], tries=opt.greedy_tries,
                                 seed=opt.seed, time_budget=min(8.0, 0.08 * opt.wall))
        if best is not None:
            hint_rows = best
            b.stats["greedyScores"] = scores[:5]
    if hint_rows:
        _hint(b, inst, hint_rows)
        # only for max waiting with a short budget: there the partial hint could leave CP-SAT without a solution;
        # with 90 s the partial hint gave the better results (report §9)
        if key == "maxWaiting" and opt.wall < 60:
            _complete_hint(b, cp_model, hint_rows, opt)
    b.stats["buildSec"] = round(time.perf_counter() - t0, 3)
    b.stats["analyticLowerBoundSec"] = lb_seconds

    phases = []
    solver = cp_model.CpSolver()
    budget = opt.wall - (time.perf_counter() - t0)
    first = budget * (1 - opt.secondary_share)
    # auto (-1): custom LNS only where it helped in the V2.3 experiments (total waiting, report §5.3)
    use_lns = opt.lns_rounds > 0 or (opt.lns_rounds < 0 and key == "totalWaiting")
    if use_lns:
        first *= opt.lns_main_share
    _params(solver, opt, first)
    code = solver.solve(b.model)
    name = solver.status_name(code)
    phases.append({"phase": "primary", "status": name, "wall": round(solver.wall_time, 3),
                   "objective": solver.objective_value if name in ("OPTIMAL", "FEASIBLE") else None,
                   "bound": solver.best_objective_bound if name in ("OPTIMAL", "FEASIBLE") else None})
    if name not in ("OPTIMAL", "FEASIBLE"):
        return b, Run(name, {}, None, None, solver.wall_time, phases), None
    best_obj, best_bound = solver.objective_value, solver.best_objective_bound
    if tie_m is not None:
        best_obj = float(solver.value(objective))
        best_bound = float(int(solver.best_objective_bound) // tie_m)     # floor: still a valid lower bound
    b.stats["tiebreak"] = tie_m is not None
    values = _read(b, solver)
    status = name

    # ---- custom LNS on the primary objective (optional) ----
    if use_lns:
        from .lns import lns_improve
        values, best_obj, lns_log = lns_improve(inst, b, cp_model, values, best_obj, opt,
                                                deadline=t0 + opt.wall * (1 - opt.secondary_share))
        phases.append({"phase": "lns", **lns_log})
        if best_obj > best_bound:
            status = "FEASIBLE"

    # ---- secondary phase: primary held at its value, minimise the secondary metric ----
    if opt.secondary_share and status != "INFEASIBLE":
        sec = met[SECONDARY[policy.strategy]]
        b.model.clear_hints()
        b.model.clear_objective()
        b.model.add(objective <= int(round(best_obj)))
        _hint_from_values(b, values)
        b.model.minimize(sec)
        rest = opt.wall - (time.perf_counter() - t0)
        s2 = cp_model.CpSolver()
        _params(s2, opt, rest)
        c2 = s2.solve(b.model)
        n2 = s2.status_name(c2)
        phases.append({"phase": "secondary", "metric": SECONDARY[policy.strategy], "status": n2,
                       "wall": round(s2.wall_time, 3),
                       "objective": s2.objective_value if n2 in ("OPTIMAL", "FEASIBLE") else None})
        if n2 in ("OPTIMAL", "FEASIBLE"):
            values = _read(b, s2)
            best_obj = s2.value(objective) if not isinstance(objective, int) else 0
    if status == "OPTIMAL" and best_obj != best_bound:
        status = "FEASIBLE"
    if status == "FEASIBLE" and abs(best_obj - best_bound) < 1e-9:
        status = "OPTIMAL"
    rows = _extract(inst, b, values)
    return b, Run(status, values, best_obj, best_bound, time.perf_counter() - t0, phases), rows


def _read(b, solver):
    vals = {}
    for tid, tv in b.tasks.items():
        vals[("s", tid)] = solver.value(tv.start)
        vals[("e", tid)] = solver.value(tv.end)
        for cid, x in tv.presence.items():
            vals[("x", tid, cid)] = solver.value(x)
    for vid, arcs in b.arcs.items():
        for fa, fb, lit in arcs:
            vals[("a", vid, fa, fb)] = solver.value(lit)
        vals[("C", vid)] = solver.value(b.completion[vid])
    return vals


def _hint_from_values(b, values):
    m = b.model
    for tid, tv in b.tasks.items():
        m.add_hint(tv.start, values[("s", tid)])
        for cid, x in tv.presence.items():
            m.add_hint(x, values[("x", tid, cid)])
    for vid, arcs in b.arcs.items():
        for fa, fb, lit in arcs:
            m.add_hint(lit, values[("a", vid, fa, fb)])
        m.add_hint(b.completion[vid], values[("C", vid)])


def color_pool(intervals, station_caps, precolored=()):
    """Greedy interval colouring (start order, earliest-free colour). Returns task -> station.
    Peak load <= sum(capacities) guarantees success (interval graphs are perfect). `precolored` are fixed
    occupancies (station, endSec) that all start at the replan time, i.e. before every interval to colour."""
    slots = []
    for st, cap in station_caps.items():
        slots += [st] * cap
    free_at = [None] * len(slots)          # end time of the interval currently using the slot
    for st, end in precolored:
        i = next(i for i, x in enumerate(slots) if x == st and free_at[i] is None)
        free_at[i] = end
    out = {}
    for start, end, tid in sorted(intervals):
        for i, busy in enumerate(free_at):
            if busy is None or busy <= start:
                free_at[i] = end
                out[tid] = slots[i]
                break
        else:
            raise RuntimeError("pool colouring failed: capacity exceeded")
    return out


def _extract(inst, b, values, blocks=None):
    g = b.g
    rows = []
    pooled = {}
    for tid, tv in b.tasks.items():
        if tv.pool:
            pooled.setdefault(tv.pool, []).append((values[("s", tid)] * g, values[("e", tid)] * g, tid))
    station_of = {}
    for key, ivs in pooled.items():
        pre = [(st, e) for st in b.pools[key]["stations"] for _, e in (blocks or {}).get(st, [])]
        station_of.update(color_pool(ivs, b.pools[key]["stationCapacity"], pre))
    for tid, tv in b.tasks.items():
        t = inst.tasks[tid]
        if tv.pool:
            c = next(c for c in t.cands if c.checkpoint_id == station_of[tid])
        elif len(t.cands) == 1:
            c = t.cands[0]
        else:
            c = next(c for c in t.cands if values[("x", tid, c.candidate_id)] == 1)
        rows.append({"runId": c.run_id, "taskId": tid, "visitId": t.visit_id, "candidateId": c.candidate_id,
                     "offeringId": c.offering_id, "checkpointId": c.checkpoint_id, "locationId": c.location_id,
                     "orderNo": None, "startSec": values[("s", tid)] * g, "endSec": values[("e", tid)] * g})
    by_visit = {}
    for r in rows:
        by_visit.setdefault(r["visitId"], []).append(r)
    for items in by_visit.values():
        items.sort(key=lambda r: (r["startSec"], r["endSec"]))
        for i, r in enumerate(items, start=1):
            r["orderNo"] = str(i)
    rows.sort(key=lambda r: (r["visitId"], int(r["orderNo"])))
    return rows


def solve_validated(base_bytes: bytes, policy, opt: Options, selection_evidence=None):
    """Mirror of hc_sched.v02.solve.solve_bytes for the V2.3 model. Returns (result dict, diagnostics)."""
    from ortools.sat.python import cp_model
    diags = []
    rep = validate_json(base_bytes, selection_evidence=selection_evidence)
    env = rep.envelope
    result = _base_result(env)
    if rep.status is not ValidationStatus.VALID:
        result["resultStatus"] = "INPUT_INVALID"
        return result, diags
    pre = precheck(env)
    if pre:
        diags += [i.to_dict() for i in pre]
        result["resultStatus"] = "INPUT_INVALID"
        return result, diags
    inst = from_payload(env.raw["payload"])
    lim = env.payload.run.solver_limits
    opt.wall = float(lim.wall_time_sec) if opt.wall is None else opt.wall
    b, run, rows = solve_core(inst, policy, opt, cp_model)
    diags.append({"stage": "model", "engine": ENGINE_TAG, "stats": b.stats, "phases": run.phases})
    sv = result["solver"]
    sv["solveStatus"] = run.status
    sv["terminationReason"] = "PROVEN_OPTIMAL" if run.status == "OPTIMAL" else (
        "PROVEN_INFEASIBLE" if run.status == "INFEASIBLE" else
        "MODEL_REJECTED" if run.status == "MODEL_INVALID" else "UNSPECIFIED")
    sv["diagnostics"]["wallTimeSec"] = decimal_text(round(run.wall, 6))
    if rows is None:
        result["resultStatus"] = run.status
        return result, diags
    asg = {r["taskId"]: r for r in rows}
    exact = policy.evaluate(env, asg)
    total = sum(w for *_, w in exact)
    sv["components"] = [{"componentId": cid, "value": str(v), "weight": str(w), "weightedValue": str(wv)}
                        for cid, v, w, wv in exact]
    sv["objectiveValue"] = str(total)
    solver_obj = Decimal(repr(run.objective)) * b.g
    if solver_obj != total:
        diags.append({"stage": "objective", "code": "SOLVER_OBJECTIVE_DIFFERS",
                      "solverObjective": decimal_text(solver_obj), "recomputed": str(total)})
    bound = Decimal(repr(run.bound)) * b.g
    if bound > Decimal(total):           # impossible for a correct model; never hidden by clamping
        diags.append({"stage": "objective", "code": "BOUND_ABOVE_OBJECTIVE", "bound": decimal_text(bound)})
    sv["bestBound"] = decimal_text(bound)
    sv["relativeGap"] = gap_string(Decimal(total), bound)
    if run.status == "OPTIMAL" and Decimal(total) != bound:
        sv["solveStatus"] = "FEASIBLE"
        sv["terminationReason"] = "UNSPECIFIED"
    result["assignments"] = rows
    result["resultStatus"] = sv["solveStatus"]
    report = check_result(env, result, evaluate=policy.evaluate)
    if solver_obj != total:
        report.add("OBJECTIVE_MISMATCH", "CP-SAT objective differs from the exact recomputation")
    diags += [{"stage": "checker", **v} for v in report.violations]
    if report.passed:
        result["pythonCheck"]["status"] = "PASSED"
    else:
        result["resultStatus"] = "CHECK_FAILED"
        result["pythonCheck"]["status"] = "FAILED"
        result["acceptanceStatus"] = "REJECTED"
        result["assignments"] = []
    return result, diags
