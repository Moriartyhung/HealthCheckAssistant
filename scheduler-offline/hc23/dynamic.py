"""Dynamic replanning policies for the simulator (V2.3 §5–§6).

A  RuleShift      keep the initial plan; the engine right-shifts and lets stations skip absent patients.
B1 V22Integrated  V2.2 integrated-service protocol: a replan after every completion, started only when no service
                  is in progress, V2.2 dynamic model (dynamic_replan.optimize), 1 worker; a replan that finishes
                  after any newer observation (completion or disruption) is discarded and owed again.
B2 V22Model       V2.2 dynamic model and budget, every completion triggers, in-progress services fixed (the dynamic
                  contract supports it), result applied even if completions happened while solving.
C  V23            event-driven (disruptions, threshold), merged within a short window, single solving slot; V2.3
                  model (pooling, scaling, warm start from the projected current plan, multi-worker), frozen near-term
                  tasks, lexicographic stability (primary within tolerance, then least disruption), and a plan is only
                  applied when it beats the projected current plan by a minimum margin.
"""
from __future__ import annotations

import copy
import math
import time
from collections import defaultdict
from dataclasses import dataclass, replace

from .instance import Cand, Instance, Prec, TaskInfo, VisitInfo, _end_start_lags
from .sim import Engine, PlanRow, Scenario

G = 15


def ceil_g(x, g=G):
    return -(-int(x) // g) * g


# --------------------------------------------------------------------------- state snapshot

def known_end(r):
    """Expected end of a running service as known now (nominal until an overrun is revealed)."""
    return r[1] if r[5] else r[6]


def active_visits(engine: Engine):
    st, inst = engine.st, engine.inst
    out = {}
    for v, vi in inst.visits.items():
        if v in st.noshow:
            continue
        rem = [t for t in vi.tasks if t not in st.done and t not in st.running and t not in st.cancelled]
        run = [t for t in vi.tasks if t in st.running]
        if not rem:
            continue
        if run:
            r = st.running[run[0]]
            avail, loc = known_end(r), r[3]
        elif v in st.arrived:
            avail, loc = st.pv_free[v], st.pv_loc[v]
        else:
            avail, loc = st.eta[v], vi.init_loc
        out[v] = (avail, loc, rem)      # may lie in the past: the walk to the next station started then
    return out


def project(engine: Engine):
    """Execute the current plan forward with only the facts known now (no future disruption). Returns
    task -> (start, end, checkpoint, location) for every pending task, or None if it does not finish."""
    clone = copy.copy(engine)
    clone.st = copy.deepcopy(engine.st)
    clone.sc = Scenario("projection", pauses=list(engine.st.pauses_known),
                        late={v: engine.st.eta[v] - engine.inst.visits[v].arrival for v in engine.inst.visits
                              if v not in engine.st.arrived},
                        noshow=set(engine.st.noshow))
    for task, r in clone.st.running.items():          # truth hidden: running services end as known now
        r[1] = known_end(r)
        r[5] = True
    clone.st.units_busy = defaultdict(dict)
    for task, r in clone.st.running.items():
        clone.st.units_busy[r[2]][r[4]] = r[1]
    clone.policy = _Silent()
    clone.pending_plan = None
    clone.replans, clone.changes = [], []
    before = set(clone.st.done)
    start = clone.st.now
    _run_from(clone, start)
    out = {}
    for task, (s, e, cp, loc) in clone.st.done.items():
        if task not in before:
            out[task] = (s, e, cp, loc)
    return out


class _Silent:
    accept_stale = True

    def on_event(self, *a):
        pass

    def tick(self, *a):
        pass

    def next_wakeup(self, *a):
        return None

    def is_stale(self, *a):
        return False


def _run_from(engine, t0):
    """Engine.run starting at t0 (state already advanced)."""
    st, inst, sc = engine.st, engine.inst, engine.sc
    t = t0
    for _ in range(100000):
        for task, r in sorted(st.running.items()):
            if r[1] <= t:
                st.done[task] = (r[0], r[1], r[2], r[3])
                v = inst.tasks[task].visit_id
                st.pv_free[v] = r[1]
                st.pv_loc[v] = r[3]
                del st.running[task]
        for v in inst.visits:
            if v not in st.arrived and v not in sc.noshow:
                arr = inst.visits[v].arrival + sc.late.get(v, 0)
                if arr <= t:
                    st.arrived.add(v)
                    st.pv_free[v] = max(st.pv_free[v], arr)
        engine.start_tasks(t)
        if not st.pending() and not st.running:
            return
        t = engine.next_time(t, [], 0)


# --------------------------------------------------------------------------- V2.3 replan

@dataclass
class V23Options:
    wall: float = 3.0
    workers: int = 2
    freeze_sec: int = 300            # tasks projected to start within this horizon keep their slot
    tolerance: float = 0.0           # phase 2 may give up this share of the primary for stability
    stability_share: float = 0.35    # share of the budget for the stability phase
    min_gain_sec: int = 60           # apply only if the primary improves by at least this (or fixes infeasibility)
    strategy: str = "MIN_MAKESPAN"
    seed: int = 1
    # V2.3 multi-objective variant: with the primary held, phase 2 also minimises total waiting (weight 10 per
    # model unit against 1 per unit of start shift); a plan is then also applied when it cuts the projected total
    # waiting by at least wait_gain_share (report §7.5)
    secondary: str | None = None
    wait_gain_share: float = 0.03


def sub_instance(engine: Engine, proj, freeze_until):
    """Remaining problem at engine.st.now as a v0.2-shaped Instance (times rounded UP to the 15 s grid:
    a later release is always realisable, so every plan of the sub-instance is executable)."""
    st, inst = engine.st, engine.inst
    now = ceil_g(st.now)
    act = active_visits(engine)
    visits, tasks = {}, {}
    lag = _end_start_lags(inst)
    preds = defaultdict(list)
    for (a, b), l in lag.items():
        preds[b].append((a, l))
    frozen = {}
    for v, (avail, loc, rem) in act.items():
        vi = inst.visits[v]
        visits[v] = VisitInfo(v, ceil_g(avail), loc, vi.mobility, None, None, list(rem))
        for t in rem:
            ti = inst.tasks[t]
            lo = now
            for a, l in preds[t]:
                if a in st.done:
                    lo = max(lo, st.done[a][1] + l)
                elif a in st.running:
                    lo = max(lo, known_end(st.running[a]) + l)
            lo = ceil_g(lo)
            cands = [replace(c, earliest=max(c.earliest, lo)) for c in ti.cands]
            if t in proj and proj[t][0] < freeze_until:
                ps, pe, cp, ploc = proj[t]
                s0 = max(ceil_g(ps), lo)
                interchangeable = len({(c.location_id, c.duration) for c in ti.cands}) == 1
                keep = ti.cands if interchangeable else [c for c in ti.cands if c.checkpoint_id == cp]
                cands = [replace(c, earliest=s0, latest_end=s0 + c.duration) for c in keep]
                frozen[t] = cp
            tasks[t] = TaskInfo(t, v, ti.exam_def_id, cands)
    precs = [p for p in inst.precs if p.frm in tasks and p.to in tasks]
    sub = Instance(inst.horizon, visits, tasks, precs, inst.travel, inst.windows, inst.payload)
    # unit blocks: services in progress, then known pauses per unit
    blocks = defaultdict(list)
    busy_units = defaultdict(dict)
    for task, r in st.running.items():
        end = ceil_g(known_end(r))
        if end > now:
            blocks[r[2]].append((now, end))
        busy_units[r[2]][r[4]] = end
    no_pool = set()
    for cp, a, b in st.pauses_known:
        if b <= now:
            continue
        no_pool.add(cp)
        cap = max([c for _, _, c in inst.windows.get(cp, [])] + [0])
        for u in range(cap):
            s = max(a, busy_units[cp].get(u, now), now)
            s = ceil_g(s)
            e = ceil_g(b)
            if e > s:
                blocks[cp].append((s, e))
    return sub, dict(blocks), no_pool, frozen


def v23_replan(engine: Engine, opt: V23Options, due):
    from ortools.sat.python import cp_model
    from .model import PRIMARY, add_metrics, build
    from .solve import _extract, _read
    from . import bounds as B
    t0 = time.perf_counter()
    st = engine.st
    proj = {t: x for t, x in project(engine).items() if t not in st.running}
    now = ceil_g(st.now)
    sub, blocks, no_pool, frozen = sub_instance(engine, proj, now + opt.freeze_sec)
    if not sub.tasks:
        return None, {"reason": "NO_TASKS"}
    head, tail, _ = B.heads_tails(sub)
    b = build(sub, cp_model, G, head_tail=(head, tail), blocks=blocks, no_pool=no_pool)
    met = add_metrics(sub, b, {v: due[v] for v in sub.visits})
    primary = met[PRIMARY[opt.strategy]]
    b.model.minimize(primary)
    # warm start: the projected current plan (rounded up to the grid)
    hs = {t: ceil_g(proj[t][0]) for t in sub.tasks if t in proj}
    if len(hs) == len(sub.tasks):
        from .solve import _hint
        rows = []
        for t, s in hs.items():
            _, e, cp, loc = proj[t]
            c = next((c for c in sub.tasks[t].cands if c.checkpoint_id == cp), sub.tasks[t].cands[0])
            rows.append({"taskId": t, "startSec": s, "endSec": s + c.duration, "candidateId": c.candidate_id,
                         "locationId": c.location_id})
        _hint(b, sub, rows)
    proj_score = _score(sub, proj, opt.strategy, due) if len(proj) == len(sub.tasks) else None
    solver = cp_model.CpSolver()
    p = solver.parameters
    p.num_workers = opt.workers
    p.random_seed = opt.seed
    p.max_time_in_seconds = max(0.2, opt.wall * (1 - opt.stability_share) - (time.perf_counter() - t0))
    code = solver.solve(b.model)
    name = solver.status_name(code)
    info = {"status1": name, "frozen": len(frozen), "tasks": len(sub.tasks), "projScore": proj_score}
    if name not in ("OPTIMAL", "FEASIBLE"):
        info["wall"] = time.perf_counter() - t0
        return None, info
    best = solver.objective_value
    info["primary"] = best * G
    vals = _read(b, solver)
    # phase 2: least disruption with the primary held (within tolerance)
    rest = opt.wall - (time.perf_counter() - t0)
    if opt.stability_share and rest > 0.2:
        m = b.model
        m.clear_objective()
        m.clear_hints()
        m.add(primary <= int(math.floor(best * (1 + opt.tolerance))))
        devs = []
        for t, s in hs.items():
            d = m.new_int_var(0, b.H, "")
            m.add_abs_equality(d, b.tasks[t].start - s // G)
            devs.append(d)
        nxt = []
        for v, arcs in b.arcs.items():
            old_first = min((t for t in sub.visits[v].tasks if t in hs), key=lambda t: hs[t], default=None)
            for fa, fb, lit in arcs:
                if fa is None and fb == old_first:
                    nxt.append(lit)
        stability = sum(devs) + 40 * sum(1 - x for x in nxt)
        if opt.secondary == "totalWaiting":
            m.minimize(10 * met["totalWaiting"] + stability)
        else:
            m.minimize(stability)
        for t, tv in b.tasks.items():
            m.add_hint(tv.start, vals[("s", t)])
        s2 = cp_model.CpSolver()
        s2.parameters.num_workers = opt.workers
        s2.parameters.random_seed = opt.seed
        s2.parameters.max_time_in_seconds = rest
        c2 = s2.solve(m)
        info["status2"] = s2.status_name(c2)
        if s2.status_name(c2) in ("OPTIMAL", "FEASIBLE"):
            vals = _read(b, s2)
            info["primary"] = s2.value(primary) * G
    rows = _extract(sub, b, vals, blocks)
    info["wall"] = time.perf_counter() - t0
    plan = {r["taskId"]: PlanRow(r["startSec"], r["checkpointId"], r["candidateId"], r["locationId"],
                                 r["endSec"] - r["startSec"]) for r in rows}
    gain = None if proj_score is None else proj_score - info["primary"]
    info["gain"] = gain
    wait_ok = False
    if opt.secondary == "totalWaiting" and proj_score is not None:
        proj_wait = _score(sub, proj, "MIN_TOTAL_WAITING_TIME", due)
        new_wait = _score(sub, {r["taskId"]: (r["startSec"], r["endSec"], r["checkpointId"], r["locationId"])
                                for r in rows}, "MIN_TOTAL_WAITING_TIME", due)
        info["waitGain"] = proj_wait - new_wait
        wait_ok = proj_wait - new_wait >= max(300, opt.wait_gain_share * proj_wait) and gain >= 0
    if gain is not None and gain < opt.min_gain_sec and not wait_ok and not _needs_repair(engine, proj):
        info["kept"] = True
        return None, info
    return plan, info


def _needs_repair(engine, proj):
    """True when the projected current plan leaves a pending task unexecutable (e.g. a no-show freed nothing but
    a paused station blocks the planned order) — then any valid plan is applied regardless of the gain."""
    return len(proj) < len(engine.st.pending())


def _score(sub, proj, strategy, due):
    by_visit = defaultdict(list)
    for t, (s, e, cp, loc) in proj.items():
        if t in sub.tasks:
            by_visit[sub.tasks[t].visit_id].append((s, e, loc))
    if strategy == "MIN_MAKESPAN":
        return max(e for items in by_visit.values() for _, e, _ in items)
    waits, late = [], []
    for v, items in by_visit.items():
        vi = sub.visits[v]
        end, loc, w = vi.arrival, vi.init_loc, 0
        for s, e, l in sorted(items):
            w += s - end - sub.travel_time(v, loc, l)
            end, loc = e, l
        waits.append(w)
        late.append(max(0, end - due[v]))
    return {"MIN_TOTAL_WAITING_TIME": sum(waits), "MIN_MAX_WAITING_TIME": max(waits),
            "MIN_TOTAL_TARDINESS": sum(late)}[strategy]


# --------------------------------------------------------------------------- V2.2 replan (dynamic_replan model)

def v22_replan(engine: Engine, wall: int, strategy: str, due):
    import dynamic_replan as V22
    from dynamic_contract import Problem
    st, inst = engine.st, engine.inst
    now = int(st.now)
    t0 = time.perf_counter()
    offerings = {}
    for t in inst.tasks.values():
        for c in t.cands:
            offerings[c.offering_id] = {"offeringId": c.offering_id, "examDefId": t.exam_def_id,
                                        "checkpointId": c.checkpoint_id, "locationId": c.location_id,
                                        "durationSec": c.duration, "resourceDemand": c.demand}
    tasks = {t: {"visitId": ti.visit_id, "examDefId": ti.exam_def_id, "occurrenceNo": 1} for t, ti in inst.tasks.items()}
    visits = {v: {"mobilityProfile": vi.mobility, "releaseSec": 0, "deadlineSec": inst.horizon}
              for v, vi in inst.visits.items()}
    act = active_visits(engine)
    fixed, history, cands, obs = {}, {}, {}, {}
    for t, (s, e, cp, loc) in st.done.items():
        history[t] = {"actualStartSec": s, "actualEndSec": e}
    run_by_station = defaultdict(list)
    for t, r in st.running.items():
        off = next(c.offering_id for c in inst.tasks[t].cands if c.checkpoint_id == r[2])
        fixed[t] = {"taskId": t, "offeringId": off, "startSec": r[0], "endSec": max(known_end(r), now + 1),
                    "lockKind": "ACTUAL"}
        run_by_station[r[2]].append(max(known_end(r), now + 1))
    lag = _end_start_lags(inst)
    preds = defaultdict(list)
    for (a, b), l in lag.items():
        preds[b].append((a, l))
    for v, (avail, loc, rem) in act.items():
        if not any(inst.tasks[x].visit_id == v for x in st.running):
            obs[v] = {"locationId": loc, "availableAtSec": int(avail)}
        for t in rem:
            cands[t] = [{"candidateId": c.candidate_id, "offeringId": c.offering_id,
                         "earliestSec": max(c.earliest, now), "latestEndSec": c.latest_end}
                        for c in inst.tasks[t].cands]
    # visits whose only remaining work is in progress need no route
    capacity = {}
    for cp, ws in inst.windows.items():
        segs = []
        pauses = sorted((a, b) for c, a, b in st.pauses_known if c == cp and b > now)
        cursor = 0
        for a, b in pauses:
            a = max(a, now)
            if a > cursor:
                segs.append((cursor, a, ws[0][2]))
            # during the pause only services already running continue
            ends = sorted(e for e in run_by_station[cp] if a < e)
            points = [a] + [e for e in ends if e < b] + [b]
            for x, y in zip(points, points[1:]):
                k = sum(1 for e in run_by_station[cp] if e > x)
                if y > x and k > 0:
                    segs.append((x, y, k))
            cursor = b
        if cursor < inst.horizon:
            segs.append((cursor, inst.horizon, ws[0][2]))
        capacity[cp] = [s for s in segs if s[1] > s[0]]
    constraints = []
    for p in inst.precs:
        if p.to in cands:
            constraints.append({"fromTaskId": p.frm, "toTaskId": p.to, "fromAnchor": p.from_anchor,
                                "toAnchor": p.to_anchor, "minLagSec": p.min_lag, "maxLagSec": p.max_lag})
    baseline = {t: {"offeringId": next(c.offering_id for c in inst.tasks[t].cands
                                       if c.checkpoint_id == row.checkpoint),
                    "startSec": row.start, "endSec": row.start + row.duration}
                for t, row in st.plan.items()}
    problem = Problem(tasks, visits, offerings, capacity, obs, history, fixed, cands, dict(inst.travel),
                      constraints, inst.horizon, now,
                      {"solverLimits": {"wallTimeSec": wall, "numWorkers": 1, "randomSeed": 1}},
                      strategy, dict(due), baseline)
    try:
        outcome, status, reason, rows = V22.optimize(problem)
    except Exception as exc:          # a V2.2 model failure keeps the current plan
        return None, {"status": "ERROR", "error": type(exc).__name__, "wall": time.perf_counter() - t0}
    info = {"status": status, "wall": time.perf_counter() - t0, "tasks": len(cands)}
    if outcome != "CANDIDATE_READY":
        return None, info
    plan = {}
    for r in rows:
        if r["taskId"] in cands:
            off = offerings[r["offeringId"]]
            cid = next(c.candidate_id for c in inst.tasks[r["taskId"]].cands if c.offering_id == r["offeringId"])
            plan[r["taskId"]] = PlanRow(r["startSec"], off["checkpointId"], cid, off["locationId"],
                                        r["endSec"] - r["startSec"])
    return plan, info


# --------------------------------------------------------------------------- policies

class RuleShift:
    name = "A"

    def on_event(self, engine, kind, payload):
        pass

    def tick(self, engine, t):
        pass

    def next_wakeup(self, engine, t):
        return None

    def is_stale(self, engine, base):
        return False


class V22Integrated:
    """B1: faithful V2.2 integrated-service protocol."""
    name = "B1"

    def __init__(self, wall, strategy, due):
        self.wall, self.strategy, self.due = wall, strategy, due
        self.owed = False
        self.waited = 0

    def on_event(self, engine, kind, payload):
        if kind in ("complete", "delay", "pause", "late", "noshow"):
            self.owed = True

    def tick(self, engine, t):
        if not self.owed or engine.pending_plan:
            return
        if engine.st.running:
            self.waited += 1
            return
        self.owed = False
        engine.st.now = t
        plan, info = v22_replan(engine, self.wall, self.strategy, self.due)
        info.update(at=t, base=(engine.st.fact_version, engine.st.completions))
        if plan is None:
            info["applied"] = False
            engine.replans.append(info)
            return
        engine.submit_plan(t + math.ceil(info["wall"]), plan, info["base"], info)

    def next_wakeup(self, engine, t):
        return None

    def is_stale(self, engine, base):
        stale = base != (engine.st.fact_version, engine.st.completions)
        if stale:
            self.owed = True
        return stale


class V22Model(V22Integrated):
    """B2: V2.2 model and budget, every completion triggers, in-progress fixed, applied even if completions
    happened while solving (only disruptions make it stale)."""
    name = "B2"

    def tick(self, engine, t):
        if not self.owed or engine.pending_plan:
            return
        self.owed = False
        engine.st.now = t
        plan, info = v22_replan(engine, self.wall, self.strategy, self.due)
        info.update(at=t, base=engine.st.fact_version)
        if plan is None:
            info["applied"] = False
            engine.replans.append(info)
            return
        engine.submit_plan(t + math.ceil(info["wall"]), plan, info["base"], info)

    def is_stale(self, engine, base):
        return False


class V23Policy:
    name = "C"

    def __init__(self, opt: V23Options, due, *, merge_sec=60, delay_threshold=120):
        self.opt, self.due = opt, due
        self.merge_sec, self.delay_threshold = merge_sec, delay_threshold
        self.trigger_at = None
        self.dirty = False

    def on_event(self, engine, kind, payload):
        if kind == "delay" and engine.sc.delays.get(payload, 0) < self.delay_threshold:
            return                                   # small overruns are absorbed by the right shift
        if kind in ("delay", "pause", "late", "noshow", "stale"):
            if engine.pending_plan:
                self.dirty = True
            elif self.trigger_at is None:
                self.trigger_at = engine.st.now + self.merge_sec

    def tick(self, engine, t):
        engine.st.now = t
        if engine.pending_plan is None and self.dirty:
            self.dirty = False
            self.trigger_at = t + self.merge_sec if self.trigger_at is None else self.trigger_at
        if self.trigger_at is None or t < self.trigger_at or engine.pending_plan:
            return
        self.trigger_at = None
        plan, info = v23_replan(engine, self.opt, self.due)
        info.update(at=t, base=engine.st.fact_version)
        if plan is None:
            info["applied"] = False
            engine.replans.append(info)
            return
        engine.submit_plan(t + math.ceil(info["wall"]), plan, info["base"], info)

    def next_wakeup(self, engine, t):
        return self.trigger_at

    def is_stale(self, engine, base):
        stale = base != engine.st.fact_version
        if stale:
            self.dirty = True                         # apply (the engine keeps every action legal), then replan
        return False
