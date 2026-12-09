"""V2.3 CP-SAT model for the same v0.2 synthetic scheduling problem as V2.2 (same HARD constraints H1-H5,
same four objectives, same waiting / makespan / tardiness definitions).

Reformulations — each one is proven exact in docs/V2.3_SCHEDULER_RESEARCH_REPORT.md §3 (no feasible schedule
is removed, no objective value changes):

  R1  Lossless time scaling. Every time quantity of the instance and of the policy is a multiple of g (15 s in
      the synthetic cohorts). Mapping every start to g*floor(start/g) keeps a feasible schedule feasible and
      never increases any of the four objectives, so the optimum in units of g equals the optimum in seconds
      and every solution maps back exactly (x g).
  R2  Pooled interchangeable stations. Stations that are the only, mutually identical candidates of the same
      tasks (same location, duration, time bounds, unit demand) and have constant capacity over the horizon
      are one cumulative resource with the summed capacity; the concrete station is restored after solving by
      greedy interval colouring (interval graphs are perfect, so peak load <= capacity guarantees a colouring).
  R3  Single-location tasks have constant location literals: the travel of an arc is a constant, so the
      V2.2 "trip" auxiliary booleans disappear and travel is linear in the arc literals.
  R4  Domain tightening with heads and tails (earliest start ignoring other visits, least time needed after).
  R5  Arc pruning with the transitive closure of END->START precedences: an arc b->a is impossible when a must
      precede b, and a->b is impossible when some c must lie between them.
  R6  Visit completion C_v is tied to the arc into the depot (C_v = end_j if j is last), replacing the V2.2
      max-witness booleans; the session maximum uses AddMaxEquality.
  R7  Optional valid cut: objective >= a proven lower bound (bounds.py). It removes no feasible schedule.
"""
from __future__ import annotations

from collections import defaultdict
from dataclasses import dataclass, field
from typing import Any

from .instance import Instance, _end_start_lags


@dataclass
class TaskVar:
    task_id: str
    visit_id: str
    start: Any
    end: Any
    dur: Any                    # int (fixed) or IntVar
    interval: Any
    presence: dict[str, Any]    # candidateId -> literal (only for non-pooled multi-candidate tasks)
    loc_lits: dict[str, Any]    # locationId -> literal or True
    pool: str | None            # pool key if pooled


@dataclass
class Built:
    model: Any
    g: int
    H: int
    tasks: dict[str, TaskVar]
    completion: dict[str, Any]
    arcs: dict[str, list[tuple[str | None, str | None, Any]]]
    travel_expr: dict[str, Any]
    wait: dict[str, Any] = field(default_factory=dict)
    objective: Any = None
    pools: dict[str, dict] = field(default_factory=dict)
    stats: dict[str, int] = field(default_factory=dict)
    primary: Any = None
    metrics: dict[str, Any] = field(default_factory=dict)


# --------------------------------------------------------------------------- R2 pooling detection

def constant_capacity(inst: Instance, checkpoint: str):
    ws = inst.windows.get(checkpoint, [])
    if not ws:
        return None
    caps = {c for _, _, c in ws}
    if len(caps) != 1:
        return None
    cursor = 0
    for a, b, _ in sorted(ws):
        if a > cursor:
            return None
        cursor = max(cursor, b)
    return caps.pop() if ws[0][0] <= 0 and cursor >= inst.horizon else None


def find_pools(inst: Instance, exclude=()):
    """Pool key -> {stations, capacity, location, duration}. Only pools proven interchangeable (R2).
    Stations in `exclude` (e.g. a station with a known pause) are never pooled."""
    by_set = defaultdict(list)
    for t in inst.tasks.values():
        stations = tuple(sorted(c.checkpoint_id for c in t.cands))
        if len(stations) > 1 and len(set(stations)) == len(stations):
            by_set[stations].append(t)
    users = defaultdict(set)              # station -> the station-sets of tasks that may use it
    for t in inst.tasks.values():
        st = tuple(sorted(c.checkpoint_id for c in t.cands))
        for c in t.cands:
            users[c.checkpoint_id].add(st)
    pools = {}
    for stations, tasks in by_set.items():
        if any(users[s] != {stations} for s in stations) or set(stations) & set(exclude):
            continue                      # another task uses only part of the stations: not interchangeable
        caps = [constant_capacity(inst, s) for s in stations]
        if any(c is None for c in caps):
            continue
        ok = True
        for t in tasks:
            sig = {(c.location_id, c.duration, c.earliest, c.latest_end, c.demand) for c in t.cands}
            if len(sig) != 1 or next(iter(sig))[4] != 1:
                ok = False
                break
        if not ok:
            continue
        key = "+".join(stations)
        pools[key] = {"stations": list(stations), "capacity": sum(caps),
                      "stationCapacity": dict(zip(stations, caps)), "tasks": [t.task_id for t in tasks]}
    return pools


# --------------------------------------------------------------------------- precedence closure (R5)

def precedence_closure(inst: Instance):
    lag = _end_start_lags(inst)
    succ = defaultdict(set)
    for a, b in lag:
        succ[a].add(b)
    closure = defaultdict(set)
    for t in inst.tasks:
        stack, seen = list(succ[t]), set()
        while stack:
            x = stack.pop()
            if x in seen:
                continue
            seen.add(x)
            stack.extend(succ[x])
        closure[t] = seen
    return closure


# --------------------------------------------------------------------------- builder

def build(inst: Instance, cp_model, g: int, *, pooling=True, tighten=True, prune_arcs=True,
          head_tail=None, upper_completion: int | None = None, redundant_no_overlap=True, blocks=None,
          no_pool=()):
    """Build the HARD part of the model in units of g. Returns Built (objective added by objectives.py).

    blocks: checkpoint -> [(startSec, endSec)] fixed unit occupancies (dynamic replans: services in progress and
    paused units); a pooled resource receives the blocks of its stations."""
    s = lambda x: x // g                                   # exact: every quantity is a multiple of g (R1)
    m = cp_model.CpModel()
    H = s(inst.horizon)
    blocks = blocks or {}
    pools = find_pools(inst, exclude=no_pool) if pooling else {}
    pooled_task = {t: k for k, p in pools.items() for t in p["tasks"]}
    if head_tail is not None and tighten:
        head, tail = head_tail
    else:
        head, tail = {}, {}

    tasks: dict[str, TaskVar] = {}
    station_items: dict[str, list[tuple[Any, int]]] = defaultdict(list)
    pool_items: dict[str, list[Any]] = defaultdict(list)
    n_bool = 0
    for tid, t in inst.tasks.items():
        cands = t.cands
        lo = max(min(c.earliest for c in cands), head.get(tid, 0))
        hi_end = min(max(c.latest_end for c in cands), inst.horizon - tail.get(tid, 0))
        if upper_completion is not None:
            hi_end = min(hi_end, upper_completion - tail.get(tid, 0))
        durs = sorted({c.duration for c in cands})
        lo_s = s(lo)
        hi_s = s(hi_end) - s(durs[0])
        if hi_s < lo_s:            # keep the model consistent; CP-SAT will prove infeasibility
            hi_s = lo_s
        start = m.new_int_var(lo_s, hi_s, f"s{tid}")
        if len(durs) == 1:
            d = s(durs[0])
            end = start + d
            itv = m.new_fixed_size_interval_var(start, d, f"i{tid}")
            dur = d
        else:
            dur = m.new_int_var(s(durs[0]), s(durs[-1]), f"d{tid}")
            end_v = m.new_int_var(lo_s + s(durs[0]), s(hi_end), f"e{tid}")
            itv = m.new_interval_var(start, dur, end_v, f"i{tid}")
            end = end_v
        presence, loc_lits = {}, {}
        if tid in pooled_task:
            key = pooled_task[tid]
            pool_items[key].append(itv)
            loc_lits[cands[0].location_id] = True
        elif len(cands) == 1:
            c = cands[0]
            station_items[c.checkpoint_id].append((itv, c.demand))
            loc_lits[c.location_id] = True
            m.add(start >= s(c.earliest))
            m.add(end <= s(c.latest_end))
        else:
            for c in cands:
                x = m.new_bool_var(f"x{tid}@{c.candidate_id}")
                n_bool += 1
                oiv = m.new_optional_fixed_size_interval_var(start, s(c.duration), x, f"o{tid}@{c.candidate_id}")
                m.add(start >= s(c.earliest)).only_enforce_if(x)
                m.add(end <= s(c.latest_end)).only_enforce_if(x)
                if len(durs) > 1:
                    m.add(dur == s(c.duration)).only_enforce_if(x)
                presence[c.candidate_id] = x
                station_items[c.checkpoint_id].append((oiv, c.demand))
            m.add_exactly_one(list(presence.values()))
            locs = sorted({c.location_id for c in cands})
            for loc in locs:
                if len(locs) == 1:
                    loc_lits[loc] = True
                else:
                    lit = m.new_bool_var(f"loc{tid}@{loc}")
                    n_bool += 1
                    m.add(lit == sum(presence[c.candidate_id] for c in cands if c.location_id == loc))
                    loc_lits[loc] = lit
        tasks[tid] = TaskVar(tid, t.visit_id, start, end, dur, itv, presence, loc_lits, pooled_task.get(tid))

    # ---- H4 capacity ----
    dummies = 0
    for cp_id, items in sorted(station_items.items()):
        ws = sorted(inst.windows.get(cp_id, []))
        const = constant_capacity(inst, cp_id)
        ivs = [iv for iv, _ in items]
        dem = [d for _, d in items]
        for a, b in blocks.get(cp_id, []):
            if s(b) > s(a):
                ivs.append(m.new_fixed_size_interval_var(s(a), s(b) - s(a), f"blk{cp_id}@{a}"))
                dem.append(1)
        if const is not None:
            cap = const
        else:
            cap = max([w[2] for w in ws] + [1])
            cursor = 0
            segs = []
            for a, b, c in ws:
                a_s, b_s = s(a), s(b)
                if a_s > cursor:
                    segs.append((cursor, a_s, cap))
                if cap - c > 0:
                    segs.append((a_s, b_s, cap - c))
                cursor = max(cursor, b_s)
            if cursor < H:
                segs.append((cursor, H, cap))
            for a, b, dd in segs:
                if b > a and dd > 0:
                    ivs.append(m.new_fixed_size_interval_var(a, b - a, f"cap{cp_id}@{a}"))
                    dem.append(dd)
                    dummies += 1
        if all(d == 1 for d in dem) and cap == 1:
            m.add_no_overlap(ivs)
        else:
            m.add_cumulative(ivs, dem, cap)
    for key, ivs in pool_items.items():
        cap = pools[key]["capacity"]
        for st in pools[key]["stations"]:
            for a, b in blocks.get(st, []):
                if s(b) > s(a):
                    ivs.append(m.new_fixed_size_interval_var(s(a), s(b) - s(a), f"blk{st}@{a}"))
        if cap == 1:
            m.add_no_overlap(ivs)
        else:
            m.add_cumulative(ivs, [1] * len(ivs), cap)

    # ---- H3 routes (circuit), R5, R6 ----
    lag = _end_start_lags(inst)
    closure = precedence_closure(inst) if prune_arcs else {t: {b for (a, b) in lag if a == t} for t in inst.tasks}
    has_pred = {b for (_, b) in lag}
    has_succ = {a for (a, _) in lag}
    completion, arcs_by_visit, travel_expr = {}, {}, {}
    n_arcs = 0
    for vid, v in inst.visits.items():
        vt = [tasks[t] for t in v.tasks]
        ids = [x.task_id for x in vt]
        at = s(v.arrival)
        C = m.new_int_var(max(at, 0), H, f"C{vid}")
        completion[vid] = C
        arcs, legs = [], []
        firsts = [x for x in ids if x not in has_pred] or ids
        lasts = [x for x in ids if x not in has_succ] or ids
        idx = {t: i + 1 for i, t in enumerate(ids)}
        for a in vt:
            m.add(C >= a.end)
            if a.task_id in firsts:
                lit = m.new_bool_var(f"f{a.task_id}")
                arcs.append((0, idx[a.task_id], lit, None, a.task_id))
                for loc, ll in a.loc_lits.items():
                    tt = s(inst.travel_time(vid, v.init_loc, loc))
                    cond = [lit] + ([] if ll is True else [ll])
                    m.add(a.start >= at + tt).only_enforce_if(cond)
                    legs.append((cond, tt))
            if a.task_id in lasts:
                lit = m.new_bool_var(f"l{a.task_id}")
                arcs.append((idx[a.task_id], 0, lit, a.task_id, None))
                m.add(C == a.end).only_enforce_if(lit)
            for b in vt:
                if a is b or a.task_id in closure[b.task_id]:
                    continue
                if prune_arcs and any(b.task_id in closure[c] for c in closure[a.task_id]):
                    continue           # some c must lie between a and b: b cannot follow a directly
                lit = m.new_bool_var(f"n{a.task_id}>{b.task_id}")
                arcs.append((idx[a.task_id], idx[b.task_id], lit, a.task_id, b.task_id))
                for la, lla in a.loc_lits.items():
                    for lb, llb in b.loc_lits.items():
                        tt = s(inst.travel_time(vid, la, lb))
                        cond = [lit] + ([] if lla is True else [lla]) + ([] if llb is True else [llb])
                        m.add(a.end + tt <= b.start).only_enforce_if(cond)
                        legs.append((cond, tt))
        m.add_circuit([(i, j, lit) for i, j, lit, _, _ in arcs])
        n_arcs += len(arcs)
        arcs_by_visit[vid] = [(fa, fb, lit) for _, _, lit, fa, fb in arcs]
        if redundant_no_overlap and len(vt) > 1:
            m.add_no_overlap([x.interval for x in vt])
        # travel_v as a linear expression (exact): single literal legs are linear; multi-literal legs get an
        # exact AND literal.
        terms = []
        for cond, tt in legs:
            if not tt:
                continue
            if len(cond) == 1:
                terms.append(tt * cond[0])
            else:
                y = m.new_bool_var("")
                n_bool += 1
                m.add_bool_and(cond).only_enforce_if(y)
                m.add_bool_or([c.Not() for c in cond]).only_enforce_if(y.Not())
                terms.append(tt * y)
        travel_expr[vid] = sum(terms) if terms else 0

    # ---- H5 precedence ----
    for p in inst.precs:
        a, b = tasks[p.frm], tasks[p.to]
        fa = a.start if p.from_anchor == "START" else a.end
        tb = b.start if p.to_anchor == "START" else b.end
        m.add(tb - fa >= s(p.min_lag))
        if p.max_lag is not None:
            m.add(tb - fa <= s(p.max_lag))

    stats = {"tasks": len(tasks), "pools": len(pools), "pooledTasks": len(pooled_task), "routeArcs": n_arcs,
             "capacityPlaceholders": dummies, "unitSec": g, "horizonUnits": H, "auxBools": n_bool}
    return Built(m, g, H, tasks, completion, arcs_by_visit, travel_expr, pools=pools, stats=stats)


# --------------------------------------------------------------------------- objectives

def visit_work(inst: Instance, b: Built, vid: str):
    """Sum of service durations of the visit (model units, expression when durations vary)."""
    return sum(b.tasks[t].dur for t in inst.visits[vid].tasks)


def add_metrics(inst: Instance, b: Built, due: dict[str, int]):
    """Exact metric expressions in model units: makespan, waiting_v, total/max waiting, tardiness."""
    m, s = b.model, (lambda x: x // b.g)
    out = {}
    mk = m.new_int_var(0, b.H, "makespan")
    m.add_max_equality(mk, list(b.completion.values()))
    out["makespan"] = mk
    waits = {}
    for vid, v in inst.visits.items():
        w = m.new_int_var(0, b.H, f"w{vid}")
        m.add(w == b.completion[vid] - s(v.arrival) - visit_work(inst, b, vid) - b.travel_expr[vid])
        waits[vid] = w
    b.wait = waits
    out["totalWaiting"] = sum(waits.values())
    mx = m.new_int_var(0, b.H, "maxWait")
    m.add_max_equality(mx, list(waits.values()))
    out["maxWaiting"] = mx
    if due:
        lates = []
        for vid in inst.visits:
            if vid not in due:
                continue
            late = m.new_int_var(0, b.H, f"late{vid}")
            m.add_max_equality(late, [0, b.completion[vid] - s(due[vid])])
            lates.append(late)
        out["totalTardiness"] = sum(lates)
    b.metrics = out
    return out


PRIMARY = {"MIN_MAKESPAN": "makespan", "MIN_TOTAL_WAITING_TIME": "totalWaiting",
           "MIN_MAX_WAITING_TIME": "maxWaiting", "MIN_TOTAL_TARDINESS": "totalTardiness"}


def fasting_term(inst: Instance, b: Built, cutoffs: dict[str, int]):
    m, s = b.model, (lambda x: x // b.g)
    terms = []
    for tid, cutoff in cutoffs.items():
        late = m.new_int_var(0, b.H, f"food{tid}")
        m.add_max_equality(late, [0, b.tasks[tid].end - s(cutoff)])
        terms.append(late)
    return sum(terms) if terms else 0
