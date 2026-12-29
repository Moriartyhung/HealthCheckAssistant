"""Valid lower bounds for the four V2.2/V2.3 objectives (MIN_MAKESPAN, MIN_TOTAL_WAITING_TIME,
MIN_MAX_WAITING_TIME, MIN_TOTAL_TARDINESS), independent of any CP-SAT search on the full model.

Notation (all in seconds). For task j of visit v: p_j duration, r_j head (earliest possible start ignoring
every other visit), q_j tail (least time that must still pass after j ends before v can finish, from forced
successors). a_v arrival, P_v total duration, Tmax_v the largest possible travel of v over every precedence-
respecting order. waiting_v := C_v - a_v - P_v - travel_v (same definition as SchedulingAnalyticsMetrics).

Facts used (each is a relaxation of the original problem, therefore gives a valid bound):
  (B1) Person bound: C_v >= a_v + a lower bound on route span (enumerate orders without contention,
       or relax the choice of predecessor independently for each task above the enumeration budget).
  (B2) Resource-group energy bound: a group G (stations whose tasks can only use stations of G) never runs more
       than m_G = sum of its maximum capacities at once, so for every subset S of its tasks
       Cmax >= min_{j in S} r_j + ceil(sum_{j in S} p_j / m_G) + min_{j in S} q_j.
  (B3) Exact single-group relaxation Pm|r_j,q_j|Cmax solved by CP-SAT (only that group's capacity kept).
  (B4) Waiting: C_v >= end_j + q_j and travel_v <= Tmax_v give waiting_v >= end_j - d_j with
       d_j = a_v + max(P_v) + Tmax_v - q_j, and waiting_v >= 0. Keeping only resource capacities (no routes,
       no person no-overlap) gives a relaxation of the full problem; CP-SAT's proven bound on that relaxation
       is therefore a valid lower bound on the total (or maximum) waiting of the original problem.
  (B5) Tardiness: >= 0; equal to 0 when a schedule with zero tardiness exists (then it is optimal).
Every bound below says which of these it uses.
"""
from __future__ import annotations

from collections import defaultdict
from math import ceil

from .instance import Instance, VisitInfo, _end_start_lags, route_extremes


def heads_tails(inst: Instance):
    lag = _end_start_lags(inst)
    succ, pred = defaultdict(list), defaultdict(list)
    for (a, b), l in lag.items():
        succ[a].append((b, l))
        pred[b].append((a, l))
    p = {t: min(ti.durations) for t, ti in inst.tasks.items()}

    def trav(v, la, lb):
        return min(inst.travel_time(v, a, b) for a in la for b in lb)

    head, tail = {}, {}

    def h(t):
        if t in head:
            return head[t]
        ti = inst.tasks[t]
        v = inst.visits[ti.visit_id]
        best = max(min(c.earliest for c in ti.cands), v.arrival + trav(v.visit_id, [v.init_loc], ti.locations))
        for a, l in pred[t]:
            best = max(best, h(a) + p[a] + max(l, trav(v.visit_id, inst.tasks[a].locations, ti.locations)))
        head[t] = best
        return best

    def q(t):
        if t in tail:
            return tail[t]
        ti = inst.tasks[t]
        best = 0
        for b, l in succ[t]:
            best = max(best, max(l, trav(ti.visit_id, ti.locations, inst.tasks[b].locations)) + p[b] + q(b))
        tail[t] = best
        return best

    for t in inst.tasks:
        h(t)
        q(t)
    return head, tail, p


def resource_groups(inst: Instance):
    """Connected components of the task-station graph; capacity = sum of each station's maximum capacity."""
    parent = {}

    def find(x):
        parent.setdefault(x, x)
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    for t in inst.tasks.values():
        cps = sorted({c.checkpoint_id for c in t.cands})
        for cp in cps[1:]:
            parent[find(cp)] = find(cps[0])
        find(cps[0])
    groups = defaultdict(lambda: {"stations": set(), "tasks": []})
    for t in inst.tasks.values():
        g = find(t.cands[0].checkpoint_id)
        groups[g]["tasks"].append(t.task_id)
        groups[g]["stations"] |= {c.checkpoint_id for c in t.cands}
    out = []
    for g in groups.values():
        cap = sum(max([w[2] for w in inst.windows.get(s, [])] + [0]) for s in g["stations"])
        out.append({"stations": sorted(g["stations"]), "tasks": g["tasks"], "capacity": cap})
    return sorted(out, key=lambda g: g["stations"])


def energy_bound(tasks, head, tail, p, m):
    if not tasks or m <= 0:
        return 0
    best = max(head[t] + p[t] + tail[t] for t in tasks)
    rs = sorted({head[t] for t in tasks})
    qs = sorted({tail[t] for t in tasks})
    for R in rs:
        for Q in qs:
            work = sum(p[t] for t in tasks if head[t] >= R and tail[t] >= Q)
            if work:
                best = max(best, R + ceil(work / m) + Q)
    return best


def erd_makespan(tasks, head, p, m):
    """Exact optimum of P|r_j, p_j = p|Cmax (all tails 0): earliest-release-date list scheduling (report §4.2).
    Proof: in any schedule relabel equal-length jobs into release order by swapping (stays feasible); then the
    k-th start satisfies t_k >= max(r_k, t_{k-m} + p), which ERD meets with equality, so ERD is never later."""
    import heapq
    free = [0] * m
    mk = 0
    for t in sorted(tasks, key=lambda t: head[t]):
        f = heapq.heappop(free)
        s = max(f, head[t])
        heapq.heappush(free, s + p[t])
        mk = max(mk, s + p[t])
    return mk


def _relaxed_travel_bounds(inst: Instance, visit: VisitInfo):
    """Each task has exactly one incoming leg, from arrival or a different task.

    Allowing those legs to be chosen independently relaxes the route, so sums of the
    per-task minima/maxima bound travel even with directed edges and alternative sites.
    """
    locations = {t: inst.tasks[t].locations for t in visit.tasks}
    lower = upper = 0
    for tid, destinations in locations.items():
        origins = {visit.init_loc}
        for other, sites in locations.items():
            if other != tid:
                origins.update(sites)
        times = [inst.travel_time(visit.visit_id, a, b) for a in origins for b in destinations]
        lower += min(times)
        upper += max(times)
    return lower, upper


def visit_facts(inst: Instance):
    out = {}
    for vid, v in inst.visits.items():
        P = sum(min(inst.tasks[t].durations) for t in v.tasks)
        route = route_extremes(inst, vid)
        if route is None:
            tmin, tmax = _relaxed_travel_bounds(inst, v)
            span = P + tmin  # ignore extra precedence gaps, never mandatory service
        else:
            span, tmin, tmax = route
        out[vid] = {"arrival": v.arrival, "minSpan": span, "minTravel": tmin, "maxTravel": tmax, "work": P}
    return out


def analytic_bounds(inst: Instance):
    head, tail, p = heads_tails(inst)
    vf = visit_facts(inst)
    person = max(f["arrival"] + f["minSpan"] for f in vf.values())
    groups = resource_groups(inst)
    per_group = []
    for g in groups:
        eb = energy_bound(g["tasks"], head, tail, p, g["capacity"])
        row = {"stations": g["stations"], "capacity": g["capacity"], "tasks": len(g["tasks"]),
               "work": sum(p[t] for t in g["tasks"]), "energyBound": eb, "erdBound": None}
        if g["capacity"] > 0 and len({p[t] for t in g["tasks"]}) == 1 and not any(tail[t] for t in g["tasks"]):
            row["erdBound"] = erd_makespan(g["tasks"], head, p, g["capacity"])
        per_group.append(row)
    best = max([person] + [g["energyBound"] for g in per_group] + [g["erdBound"] or 0 for g in per_group])
    return {"personBound": person, "groups": per_group, "makespanAnalytic": best}


def _cp():
    from ortools.sat.python import cp_model
    return cp_model


def exact_group_makespan(inst: Instance, group, head, tail, p, wall=20.0, workers=2):
    """(B3) Pm|r_j,q_j|Cmax on one resource group (cumulative, capacity m). Returns (status, value, bound)."""
    cp = _cp()
    m = cp.CpModel()
    H = inst.horizon + max(tail.values(), default=0)
    ivs, ends = [], []
    for t in group["tasks"]:
        s = m.new_int_var(head[t], H, f"s{t}")
        ivs.append(m.new_fixed_size_interval_var(s, p[t], f"i{t}"))
        ends.append(s + p[t] + tail[t])
    mk = m.new_int_var(0, H + max(tail.values(), default=0), "mk")
    for e in ends:
        m.add(mk >= e)
    m.add_cumulative(ivs, [1] * len(ivs), group["capacity"])
    m.minimize(mk)
    solver = cp.CpSolver()
    solver.parameters.max_time_in_seconds = wall
    solver.parameters.num_workers = workers
    st = solver.solve(m)
    return solver.status_name(st), solver.objective_value, solver.best_objective_bound


def waiting_relaxation(inst: Instance, kind: str, wall=60.0, workers=2, groups_only=None):
    """(B4) Joint relaxation keeping only resource-group capacities (+ heads, forced precedences).

    kind = 'total' or 'max'. Returns (status, incumbent of the relaxation, proven bound) — the proven bound is
    a valid lower bound of the original objective.
    """
    cp = _cp()
    head, tail, p = heads_tails(inst)
    vf = visit_facts(inst)
    lag = _end_start_lags(inst)
    m = cp.CpModel()
    H = inst.horizon
    start = {t: m.new_int_var(head[t], H - p[t] - tail[t] if H - p[t] - tail[t] >= head[t] else head[t], f"s{t}")
             for t in inst.tasks}
    for (a, b), l in lag.items():
        ti = inst.tasks[a]
        gap = max(l, min(inst.travel_time(ti.visit_id, x, y) for x in ti.locations for y in inst.tasks[b].locations))
        m.add(start[b] >= start[a] + p[a] + gap)
    for g in resource_groups(inst):
        if groups_only is not None and not set(g["stations"]) & set(groups_only):
            continue
        ivs = [m.new_fixed_size_interval_var(start[t], p[t], f"i{t}") for t in g["tasks"]]
        m.add_cumulative(ivs, [1] * len(ivs), g["capacity"])
    waits = []
    for vid, v in inst.visits.items():
        w = m.new_int_var(0, H, f"w{vid}")
        f = vf[vid]
        # Subtract an upper bound: a longer candidate can fill time that looks like waiting.
        max_work = sum(max(inst.tasks[t].durations) for t in v.tasks)
        for t in v.tasks:
            d = f["arrival"] + max_work + f["maxTravel"] - tail[t]
            m.add(w >= start[t] + p[t] - d)
        waits.append(w)
    if kind == "total":
        m.minimize(sum(waits))
    else:
        mx = m.new_int_var(0, H, "mx")
        for w in waits:
            m.add(mx >= w)
        m.minimize(mx)
    solver = cp.CpSolver()
    solver.parameters.max_time_in_seconds = wall
    solver.parameters.num_workers = workers
    st = solver.solve(m)
    return solver.status_name(st), solver.objective_value, solver.best_objective_bound
