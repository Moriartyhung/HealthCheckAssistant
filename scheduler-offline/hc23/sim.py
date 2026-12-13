"""Reproducible synthetic execution simulator for dynamic scheduling experiments (V2.3 §6).

One engine executes every policy, so policies differ only in the plans they hand to it:
  * a task never starts before its planned start (the plan is an appointment), never before its patient is free
    and has walked there (travel), never before its forced predecessors end (+ lag), and only on a free unit of a
    station that is open;
  * a patient follows the current plan's order of their own remaining tasks;
  * a station serves, among the patients waiting for it whose planned start has come, the earliest planned one
    (skip-ahead repair: a patient who is not there does not block the queue).
Policy A keeps the initial plan (rule-based right shift + skip-ahead repair). Policies B and C replace the plan at
their trigger points; a replan sees only facts revealed so far and its solve time passes on the simulated clock.

Disruptions (all revealed only when they happen):
  delay(task, extra)          the service lasts extra seconds longer; revealed at its nominal end
  pause(station, start, end)  no new service starts at the station in [start, end); running services finish
  late(visit, extra)          the patient arrives extra seconds late; revealed (with the new ETA) at planned arrival
  noshow(visit)               the patient never comes; revealed 600 s after the planned arrival
"""
from __future__ import annotations

import copy
import heapq
import time
from collections import defaultdict
from dataclasses import dataclass, field

NOSHOW_GRACE = 600


@dataclass
class Scenario:
    name: str
    delays: dict = field(default_factory=dict)        # taskId -> extra seconds
    pauses: list = field(default_factory=list)        # (checkpointId, start, end)
    late: dict = field(default_factory=dict)          # visitId -> extra seconds
    noshow: set = field(default_factory=set)


@dataclass
class PlanRow:
    start: int
    checkpoint: str
    candidate: str
    location: str
    duration: int


class State:
    """Everything known at the current simulated time."""

    def __init__(self, inst, plan: dict[str, PlanRow]):
        self.inst = inst
        self.now = 0
        self.plan = dict(plan)
        self.plan_version = 0
        self.fact_version = 0
        self.done = {}                    # task -> (start, end, checkpoint, location)
        self.running = {}                 # task -> [start, expected_end, checkpoint, location, unit]
        self.cancelled = set()            # tasks of no-show patients
        self.pv_free = {v: vi.arrival for v, vi in inst.visits.items()}     # patient free / arrival time
        self.pv_loc = {v: vi.init_loc for v, vi in inst.visits.items()}
        self.eta = {v: vi.arrival for v, vi in inst.visits.items()}         # known arrival time
        self.arrived = set()
        self.noshow = set()
        self.pauses_known = []            # (checkpoint, start, end)
        self.units_busy = defaultdict(dict)   # checkpoint -> unit -> busy-until
        self.events = []                  # log
        self.completions = 0

    def pending(self):
        return [t for t in self.inst.tasks if t not in self.done and t not in self.running and t not in self.cancelled]


def capacity_at(inst, checkpoint, t):
    return max([c for a, b, c in inst.windows.get(checkpoint, []) if a <= t < b] + [0])


class Engine:
    def __init__(self, inst, scenario: Scenario, plan, policy, *, horizon_guard=None):
        self.inst = inst
        self.sc = scenario
        self.st = State(inst, plan)
        self.policy = policy
        self.preds = defaultdict(list)
        for p in inst.precs:
            if p.from_anchor == "END" and p.to_anchor == "START":
                self.preds[p.to].append((p.frm, p.min_lag))
        self.pending_plan = None          # (apply_at, plan, base_fact_version)
        self.replans = []
        self.changes = []

    # ------------------------------------------------------------ helpers
    def paused(self, cp, t):
        return any(c == cp and a <= t < b for c, a, b in self.st.pauses_known)

    def ready_time(self, task, row):
        """Earliest time the task could start for its patient (ignoring the station)."""
        st, inst = self.st, self.inst
        v = inst.tasks[task].visit_id
        if v in st.noshow:
            return None
        base = max(st.pv_free[v], st.eta[v]) if v not in st.arrived else st.pv_free[v]
        if v not in st.arrived and v in self.sc.noshow:
            return None                     # never arrives (the engine knows the truth, the planner does not)
        travel = inst.travel_time(v, st.pv_loc[v], row.location)
        t = base + travel
        for a, lag in self.preds[task]:
            if a in st.done:
                t = max(t, st.done[a][1] + lag)
            else:
                return None
        return t

    def next_task_of(self, v):
        rem = [t for t in self.inst.visits[v].tasks if t in self.st.plan and t not in self.st.done
               and t not in self.st.running and t not in self.st.cancelled]
        if not rem:
            return None
        return min(rem, key=lambda t: (self.st.plan[t].start, t))

    def free_unit(self, cp, t):
        cap = capacity_at(self.inst, cp, t)
        busy = self.st.units_busy[cp]
        for u in range(cap):
            if busy.get(u, -1) <= t:
                return u
        return None

    # ------------------------------------------------------------ main loop
    def run(self, max_time=40000):
        st, inst, sc = self.st, self.inst, self.sc
        reveal = []                       # (time, kind, payload)
        for task, extra in sc.delays.items():
            reveal.append((None, "delay", task))          # time known when the task starts
        for cp, a, b in sc.pauses:
            reveal.append((a, "pause", (cp, a, b)))
        for v, extra in sc.late.items():
            reveal.append((inst.visits[v].arrival, "late", v))
        for v in sc.noshow:
            reveal.append((inst.visits[v].arrival + NOSHOW_GRACE, "noshow", v))
        timed = sorted([r for r in reveal if r[0] is not None], key=lambda r: (r[0], r[1], str(r[2])))
        ti = 0
        t = 0
        while t < max_time:
            st.now = t
            # 1) completions at t
            for task, r in sorted(st.running.items()):
                if r[1] <= t:
                    st.done[task] = (r[0], r[1], r[2], r[3])
                    v = inst.tasks[task].visit_id
                    st.pv_free[v] = r[1]
                    st.pv_loc[v] = r[3]
                    del st.running[task]
                    st.completions += 1
                    self.policy.on_event(self, "complete", task)
            # 3) timed reveals
            while ti < len(timed) and timed[ti][0] <= t:
                _, kind, payload = timed[ti]
                ti += 1
                self.reveal(kind, payload, t)
            # 4) overrun reveals (at the nominal end of a delayed running task)
            for task, r in st.running.items():
                if task in sc.delays and not r[5] and t >= r[6]:
                    r[5] = True
                    st.fact_version += 1
                    st.events.append((t, "delay", task, sc.delays[task]))
                    self.policy.on_event(self, "delay", task)
            # 5) apply a finished replan
            if self.pending_plan and self.pending_plan[0] <= t:
                self.apply_plan(t)
            # 6) policy tick (may start a solve)
            self.policy.tick(self, t)
            if self.pending_plan and self.pending_plan[0] <= t:
                self.apply_plan(t)
            # 7) arrivals
            for v in inst.visits:
                if v not in st.arrived and v not in sc.noshow:
                    arr = inst.visits[v].arrival + sc.late.get(v, 0)
                    if arr <= t:
                        st.arrived.add(v)
                        st.pv_free[v] = max(st.pv_free[v], arr)
            # 8) starts
            self.start_tasks(t)
            if not st.pending() and not st.running:
                break
            t = self.next_time(t, timed, ti)
        return self.result()

    def reveal(self, kind, payload, t):
        st = self.st
        st.fact_version += 1
        if kind == "pause":
            st.pauses_known.append(payload)
        elif kind == "late":
            v = payload
            st.eta[v] = self.inst.visits[v].arrival + self.sc.late[v]
        elif kind == "noshow":
            v = payload
            if v in st.arrived:
                return
            st.noshow.add(v)
            for task in self.inst.visits[v].tasks:
                if task not in st.done and task not in st.running:
                    st.cancelled.add(task)
        st.events.append((t, kind, payload))
        self.policy.on_event(self, kind, payload)

    def start_tasks(self, t):
        st, inst = self.st, self.inst
        progress = True
        while progress:
            progress = False
            # patients' next tasks whose planned time has come and who are ready
            waiting = defaultdict(list)
            for v in inst.visits:
                if v in st.noshow or v not in st.arrived:
                    continue
                if any(inst.tasks[x].visit_id == v for x in st.running):
                    continue
                task = self.next_task_of(v)
                if task is None:
                    continue
                row = st.plan[task]
                rt = self.ready_time(task, row)
                if rt is None or rt > t or row.start > t:
                    continue
                waiting[row.checkpoint].append((row.start, task, v, row))
            for cp, queue in waiting.items():
                if self.paused(cp, t):
                    continue
                for _, task, v, row in sorted(queue):
                    u = self.free_unit(cp, t)
                    if u is None:
                        break
                    dur = row.duration
                    extra = self.sc.delays.get(task, 0)
                    end = t + dur + extra
                    st.units_busy[cp][u] = end
                    # [start, actual_end, checkpoint, location, unit, overrun_revealed, nominal_end]
                    st.running[task] = [t, end, cp, row.location, u, extra == 0, t + dur]
                    progress = True

    def next_time(self, t, timed, ti):
        st = self.st
        cands = []
        for r in st.running.values():
            cands.append(r[1])
            if not r[5]:
                cands.append(r[6])
        if ti < len(timed):
            cands.append(timed[ti][0])
        if self.pending_plan:
            cands.append(self.pending_plan[0])
        for v in self.inst.visits:
            if v not in st.arrived and v not in self.sc.noshow:
                cands.append(self.inst.visits[v].arrival + self.sc.late.get(v, 0))
        for task in st.pending():
            row = st.plan.get(task)
            if row is None:
                continue
            rt = self.ready_time(task, row)
            if rt is not None:
                cands.append(max(rt, row.start))
        for cp, a, b in st.pauses_known:
            cands.append(b)
        nxt = self.policy.next_wakeup(self, t)
        if nxt is not None:
            cands.append(nxt)
        later = [c for c in cands if c > t]
        if not later:
            return t + 15
        return min(later)

    # ------------------------------------------------------------ plan replacement
    def submit_plan(self, t_ready, plan, base, info):
        self.pending_plan = (t_ready, plan, base, info)

    def apply_plan(self, t):
        t_ready, plan, base, info = self.pending_plan
        self.pending_plan = None
        st = self.st
        stale = self.policy.is_stale(self, base)
        info["stale"] = stale
        info["appliedAt"] = t
        if stale:
            info["applied"] = False
            self.replans.append(info)
            self.policy.on_event(self, "stale", None)
            return
        old = st.plan
        new = dict(old)
        for task, row in plan.items():
            if task in st.done or task in st.running or task in st.cancelled:
                continue
            new[task] = row
        info["applied"] = True
        info["changes"] = plan_changes(self.inst, st, old, new)
        self.changes.append(info["changes"])
        st.plan = new
        st.plan_version += 1
        self.replans.append(info)

    def result(self):
        st, inst = self.st, self.inst
        rows = []
        for task, (s, e, cp, loc) in st.done.items():
            rows.append({"taskId": task, "visitId": inst.tasks[task].visit_id, "startSec": s, "endSec": e,
                         "checkpointId": cp, "locationId": loc})
        return rows


def plan_changes(inst, st, old, new):
    """Changes a replan makes for patients still in the system: next station, order, start shift."""
    next_changed = order_changed = 0
    shift = 0
    moved = 0
    for v, vi in inst.visits.items():
        rem = [t for t in vi.tasks if t not in st.done and t not in st.running and t not in st.cancelled]
        if not rem:
            continue
        o = sorted(rem, key=lambda t: (old[t].start, t))
        n = sorted(rem, key=lambda t: (new[t].start, t))
        if old[o[0]].checkpoint != new[n[0]].checkpoint or o[0] != n[0]:
            next_changed += 1
        if o != n:
            order_changed += 1
        for t in rem:
            d = abs(new[t].start - old[t].start)
            shift += d
            if d >= 300:
                moved += 1
    return {"nextStationChanged": next_changed, "orderChanged": order_changed, "startShiftSec": shift,
            "tasksMoved5min": moved}


def realized_metrics(inst, sc: Scenario, rows, due):
    by_visit = defaultdict(list)
    for r in rows:
        by_visit[r["visitId"]].append(r)
    waits, late = [], []
    for v, items in by_visit.items():
        vi = inst.visits[v]
        end = vi.arrival + sc.late.get(v, 0)
        loc = vi.init_loc
        w = 0
        for r in sorted(items, key=lambda r: r["startSec"]):
            w += r["startSec"] - end - inst.travel_time(v, loc, r["locationId"])
            end, loc = r["endSec"], r["locationId"]
        waits.append(w)
        late.append(max(0, end - due[v]))
    return {"makespanSec": max(r["endSec"] for r in rows), "totalWaitingSec": sum(waits),
            "averageWaitingSec": round(sum(waits) / max(1, len(waits)), 1), "maxWaitingSec": max(waits),
            "totalTardinessSec": sum(late), "tardyVisits": sum(1 for x in late if x > 0),
            "servedVisits": len(by_visit), "servedTasks": len(rows)}


def check_realized(inst, sc: Scenario, rows):
    """Python check of the executed schedule against the realized facts (Java repeats it independently)."""
    problems = []
    by_task = {r["taskId"]: r for r in rows}
    expected = {t for t, ti in inst.tasks.items() if ti.visit_id not in sc.noshow}
    if by_task.keys() != expected:
        problems.append("COVERAGE")
    for r in rows:
        ti = inst.tasks[r["taskId"]]
        dur = next(c.duration for c in ti.cands if c.checkpoint_id == r["checkpointId"])
        if r["endSec"] - r["startSec"] != dur + sc.delays.get(r["taskId"], 0):
            problems.append(f"DURATION {r['taskId']}")
    by_visit = defaultdict(list)
    for r in rows:
        by_visit[r["visitId"]].append(r)
    for v, items in by_visit.items():
        vi = inst.visits[v]
        end, loc = vi.arrival + sc.late.get(v, 0), vi.init_loc
        for r in sorted(items, key=lambda r: r["startSec"]):
            if r["startSec"] < end + inst.travel_time(v, loc, r["locationId"]):
                problems.append(f"TRAVEL {r['taskId']}")
            end, loc = r["endSec"], r["locationId"]
    for p in inst.precs:
        if p.frm in by_task and p.to in by_task:
            if by_task[p.to]["startSec"] - by_task[p.frm]["endSec"] < p.min_lag:
                problems.append(f"PRECEDENCE {p.to}")
    ev = defaultdict(lambda: defaultdict(int))
    for r in rows:
        ev[r["checkpointId"]][r["startSec"]] += 1
        ev[r["checkpointId"]][r["endSec"]] -= 1
        for cp, a, b in sc.pauses:
            if cp == r["checkpointId"] and a <= r["startSec"] < b:
                problems.append(f"PAUSE {r['taskId']}")
    for cp, e in ev.items():
        load = 0
        for t in sorted(e):
            load += e[t]
            if load > capacity_at(inst, cp, t):
                problems.append(f"CAPACITY {cp}@{t}")
    return problems
