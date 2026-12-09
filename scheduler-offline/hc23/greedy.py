"""Fast priority list-scheduling heuristics (hybrid greedy + CP-SAT).

Used only to produce CP-SAT solution hints and the custom-LNS starting point. Every schedule is checked with
check_rows() (capacity, travel, precedence, windows) before use; an infeasible schedule is discarded.

Station model: a station (or a pooled group) with constant capacity c is c unit servers; a task takes the server
that becomes free first (non-delay list scheduling). Stations with time-varying capacity are not supported here;
then the caller falls back to the V2.2 dispatch baseline only.
"""
from __future__ import annotations

import heapq
import random
from collections import defaultdict

from .instance import Instance, _end_start_lags
from .model import constant_capacity, find_pools


def supported(inst: Instance):
    stations = {c.checkpoint_id for t in inst.tasks.values() for c in t.cands}
    if any(constant_capacity(inst, s) is None for s in stations):
        return False
    pools = find_pools(inst)
    pooled = {t for p in pools.values() for t in p["tasks"]}
    # multi-candidate tasks must be pooled (identical alternatives) for this simple server model
    return all(len(t.cands) == 1 or t.task_id in pooled for t in inst.tasks.values()) and not any(
        p.max_lag is not None or p.from_anchor != "END" or p.to_anchor != "START" for p in inst.precs)


def schedule(inst: Instance, rule: str, rng: random.Random | None = None, noise: float = 0.0):
    pools = find_pools(inst)
    pool_of = {t: k for k, p in pools.items() for t in p["tasks"]}
    servers = {}
    for k, p in pools.items():
        servers[k] = []
        for st, cap in p["stationCapacity"].items():
            servers[k] += [(0, st, i) for i in range(cap)]
    for t in inst.tasks.values():
        if t.task_id not in pool_of:
            st = t.cands[0].checkpoint_id
            if st not in servers:
                servers[st] = [(0, st, i) for i in range(constant_capacity(inst, st))]
    for k in servers:
        heapq.heapify(servers[k])
    lag = _end_start_lags(inst)
    preds = defaultdict(list)
    for (a, b), l in lag.items():
        preds[b].append((a, l))
    load = defaultdict(int)
    for t in inst.tasks.values():
        load[pool_of.get(t.task_id, t.cands[0].checkpoint_id)] += t.cands[0].duration
    cap_of = {k: len(v) for k, v in servers.items()}
    pressure = {k: load[k] / cap_of[k] for k in servers}
    succ_work = defaultdict(int)          # work of forced successors (chains towards a bottleneck)
    for (a, b) in lag:
        succ_work[a] += inst.tasks[b].cands[0].duration
    remaining = {v: sum(inst.tasks[t].cands[0].duration for t in vi.tasks) for v, vi in inst.visits.items()}
    pending = {v: set(vi.tasks) for v, vi in inst.visits.items()}
    pos = {v: (vi.arrival, vi.init_loc) for v, vi in inst.visits.items()}
    done = {}
    rows = []

    def key_of(v, t):
        ti = inst.tasks[t]
        c = ti.cands[0]
        res = pool_of.get(t, c.checkpoint_id)
        free = servers[res][0][0]
        end, loc = pos[v]
        st = max(end + inst.travel_time(v, loc, c.location_id), c.earliest, free)
        for a, l in preds[t]:
            if a not in done:
                return None
            st = max(st, done[a] + l)
        vi = inst.visits[v]
        if rule == "arrival":
            pr = (vi.arrival,)
        elif rule == "mwkr":
            pr = (-remaining[v],)
        elif rule == "bottleneck":
            pr = (-(pressure[res] + succ_work[t] / 60.0), -remaining[v])
        else:
            pr = (rng.random(),)
        if noise and rng is not None:
            st_key = st + rng.random() * noise
        else:
            st_key = st
        return (st_key, pr, v, t, st, res)

    while any(pending.values()):
        best = None
        for v, ts in pending.items():
            for t in ts:
                k = key_of(v, t)
                if k is not None and (best is None or k < best):
                    best = k
        if best is None:
            return None
        _, _, v, t, st, res = best
        ti = inst.tasks[t]
        free, station, unit = heapq.heappop(servers[res])
        st = max(st, free)
        c = next(c for c in ti.cands if c.checkpoint_id == station)
        en = st + c.duration
        heapq.heappush(servers[res], (en, station, unit))
        rows.append({"runId": c.run_id, "taskId": t, "visitId": v, "candidateId": c.candidate_id,
                     "offeringId": c.offering_id, "checkpointId": c.checkpoint_id, "locationId": c.location_id,
                     "orderNo": None, "startSec": st, "endSec": en})
        done[t] = en
        pos[v] = (en, c.location_id)
        remaining[v] -= c.duration
        pending[v].discard(t)
    by_visit = defaultdict(list)
    for r in rows:
        by_visit[r["visitId"]].append(r)
    for items in by_visit.values():
        items.sort(key=lambda r: r["startSec"])
        for i, r in enumerate(items, 1):
            r["orderNo"] = str(i)
    return rows if check_rows(inst, rows) else None


def check_rows(inst: Instance, rows):
    """Independent feasibility check (capacity windows, travel, precedence, candidate bounds)."""
    by_task = {r["taskId"]: r for r in rows}
    if by_task.keys() != inst.tasks.keys():
        return False
    for r in rows:
        c = next((c for c in inst.tasks[r["taskId"]].cands if c.candidate_id == r["candidateId"]), None)
        if c is None or r["endSec"] - r["startSec"] != c.duration or r["startSec"] < c.earliest or r["endSec"] > c.latest_end:
            return False
    by_visit = defaultdict(list)
    for r in rows:
        by_visit[r["visitId"]].append(r)
    for v, items in by_visit.items():
        vi = inst.visits[v]
        end, loc = vi.arrival, vi.init_loc
        for r in sorted(items, key=lambda r: r["startSec"]):
            if r["startSec"] < end + inst.travel_time(v, loc, r["locationId"]):
                return False
            end, loc = r["endSec"], r["locationId"]
    for p in inst.precs:
        a, b = by_task[p.frm], by_task[p.to]
        fa = a["startSec"] if p.from_anchor == "START" else a["endSec"]
        tb = b["startSec"] if p.to_anchor == "START" else b["endSec"]
        if tb - fa < p.min_lag or (p.max_lag is not None and tb - fa > p.max_lag):
            return False
    ev = defaultdict(lambda: defaultdict(int))
    for r in rows:
        ev[r["checkpointId"]][r["startSec"]] += 1
        ev[r["checkpointId"]][r["endSec"]] -= 1
    for st, e in ev.items():
        windows = inst.windows.get(st, [])
        load = 0
        for t in sorted(e):
            load += e[t]
            cap = max([c for a, b, c in windows if a <= t < b] + [0])
            if load > cap:
                return False
    return True


def metrics(inst: Instance, rows, due=None):
    by_visit = defaultdict(list)
    for r in rows:
        by_visit[r["visitId"]].append(r)
    waits, late = [], []
    for v, items in by_visit.items():
        vi = inst.visits[v]
        end, loc, w = vi.arrival, vi.init_loc, 0
        for r in sorted(items, key=lambda r: r["startSec"]):
            w += r["startSec"] - end - inst.travel_time(v, loc, r["locationId"])
            end, loc = r["endSec"], r["locationId"]
        waits.append(w)
        if due is not None:
            late.append(max(0, end - due[v]))
    return {"makespan": max(r["endSec"] for r in rows), "totalWaiting": sum(waits), "maxWaiting": max(waits),
            "totalTardiness": sum(late)}


def best_hint(inst: Instance, key: str, due, extra_rows=(), tries=12, seed=1, time_budget=6.0):
    """Best schedule for metric `key` among the deterministic rules, randomised runs and extra_rows."""
    import time
    t0 = time.perf_counter()
    cands = [r for r in extra_rows if r]
    if supported(inst):
        rng = random.Random(seed)
        for rule in ("arrival", "mwkr", "bottleneck"):
            cands.append(schedule(inst, rule))
        i = 0
        while i < tries and time.perf_counter() - t0 < time_budget:
            rule = ("arrival", "mwkr", "bottleneck", "random")[i % 4]
            cands.append(schedule(inst, rule, rng, noise=30.0))
            i += 1
    scored = [(metrics(inst, r, due)[key], n, r) for n, r in enumerate(cands) if r]
    if not scored:
        return None, []
    scored.sort(key=lambda x: (x[0], x[1]))
    return scored[0][2], [s for s, _, _ in scored]
