"""V2.3 compact view of a validated v0.2 synthetic payload.

The V2.3 solver reads the same hc-scheduler-offline/0.3 request as V2.2 (same envelope, same policy, same
validation). This module only reshapes the already-validated payload into plain Python structures that the
lower-bound, model and heuristic modules share. Nothing here changes a fact of the instance.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from functools import reduce
from itertools import permutations
from math import gcd


@dataclass(frozen=True)
class Cand:
    candidate_id: str
    offering_id: str
    checkpoint_id: str
    location_id: str
    earliest: int
    latest_end: int
    duration: int
    demand: int
    run_id: str


@dataclass
class TaskInfo:
    task_id: str
    visit_id: str
    exam_def_id: str
    cands: list[Cand]

    @property
    def durations(self):
        return {c.duration for c in self.cands}

    @property
    def locations(self):
        return sorted({c.location_id for c in self.cands})


@dataclass
class VisitInfo:
    visit_id: str
    arrival: int
    init_loc: str
    mobility: str
    release: int | None
    due: int | None
    tasks: list[str] = field(default_factory=list)


@dataclass
class Prec:
    frm: str
    to: str
    from_anchor: str
    to_anchor: str
    min_lag: int
    max_lag: int | None


@dataclass
class Instance:
    horizon: int
    visits: dict[str, VisitInfo]
    tasks: dict[str, TaskInfo]
    precs: list[Prec]
    travel: dict[tuple[str, str, str], int]
    windows: dict[str, list[tuple[int, int, int]]]       # checkpoint -> [(start, end, capacity)]
    payload: dict

    def travel_time(self, visit_id, a, b):
        return self.travel[(a, b, self.visits[visit_id].mobility)]

    def time_gcd(self, extra=()):
        vals = [self.horizon, *extra]
        for v in self.visits.values():
            vals.append(v.arrival)
            vals += [x for x in (v.release, v.due) if x is not None]
        for t in self.tasks.values():
            for c in t.cands:
                vals += [c.earliest, c.latest_end, c.duration]
        for ws in self.windows.values():
            for a, b, _ in ws:
                vals += [a, b]
        vals += list(self.travel.values())
        for p in self.precs:
            vals.append(p.min_lag)
            if p.max_lag is not None:
                vals.append(p.max_lag)
        g = reduce(gcd, [abs(int(v)) for v in vals], 0)
        return max(1, g)


def from_payload(payload: dict) -> Instance:
    selected = [t for t in payload["tasks"] if t["selectionDecision"] == "SELECTED"]
    visits = {}
    for v in payload["visits"]:
        obs = v["initialObservation"]
        visits[v["visitId"]] = VisitInfo(v["visitId"], obs["atSec"], obs["locationId"], v["mobilityProfile"],
                                         v.get("releaseSec"), v.get("dueSec"))
    cands: dict[str, list[Cand]] = {}
    for c in payload["candidates"]:
        cands.setdefault(c["taskId"], []).append(Cand(
            c["candidateId"], c["offeringId"], c["checkpointId"], c["locationId"], c["earliestSec"],
            c["latestEndSec"], c["durationSec"], c["resourceDemand"], c["runId"]))
    tasks = {}
    for t in selected:
        tasks[t["taskId"]] = TaskInfo(t["taskId"], t["visitId"], t["examDefId"],
                                      sorted(cands[t["taskId"]], key=lambda c: c.candidate_id))
        visits[t["visitId"]].tasks.append(t["taskId"])
    precs = [Prec(c["fromTaskId"], c["toTaskId"], c["fromAnchor"], c["toAnchor"], c["minLagSec"], c["maxLagSec"])
             for c in payload["constraints"]
             if c["fromTaskId"] in tasks and c["toTaskId"] in tasks]
    travel = {(e["fromLocationId"], e["toLocationId"], e["mobilityProfile"]): e["selectedSec"]
              for e in payload["travelEdges"]}
    windows: dict[str, list] = {}
    for w in payload["capacityWindows"]:
        windows.setdefault(w["checkpointId"], []).append((w["startSec"], w["endSec"], w["capacity"]))
    for k in windows:
        windows[k].sort()
    visits = {k: v for k, v in visits.items() if v.tasks}
    return Instance(payload["time"]["horizonSec"], visits, tasks, precs, travel, windows, payload)


# --------------------------------------------------------------------------- per-visit route facts

def _end_start_lags(inst: Instance):
    """END->START precedences with non-negative lag (they fix the order of two tasks)."""
    lag = {}
    for p in inst.precs:
        if p.from_anchor == "END" and p.to_anchor == "START" and p.min_lag >= 0:
            lag[(p.frm, p.to)] = max(lag.get((p.frm, p.to), 0), p.min_lag)
    return lag


def route_extremes(inst: Instance, visit_id: str, max_tasks: int = 14):
    """Exact minimum route span (durations + gaps, each gap = max(travel, direct END->START lag)), minimum travel
    and maximum travel over every task order that respects the END->START precedences, ignoring all resource
    contention. Dynamic programming over (visited set, last task): O(2^n n^2) per visit.
    Return None above max_tasks so the caller can use a cheaper bound without losing tasks.
    Tasks with several candidate locations take the minimum / maximum travel over their locations.
    Returns (min_span_from_arrival, min_travel, max_travel)."""
    v = inst.visits[visit_id]
    ids = list(v.tasks)
    n = len(ids)
    if n > max_tasks:
        return None
    lag = _end_start_lags(inst)
    idx = {t: i for i, t in enumerate(ids)}
    need = [0] * n
    for (a, b) in lag:
        if a in idx and b in idx:
            need[idx[b]] |= 1 << idx[a]
    locs = [inst.tasks[t].locations for t in ids]
    dur = [min(inst.tasks[t].durations) for t in ids]

    def tmin(la, lb):
        return min(inst.travel_time(visit_id, x, y) for x in la for y in lb)

    def tmax(la, lb):
        return max(inst.travel_time(visit_id, x, y) for x in la for y in lb)

    INF = float("inf")
    full = (1 << n) - 1
    span = [[INF] * n for _ in range(1 << n)]
    trmin = [[INF] * n for _ in range(1 << n)]
    trmax = [[-INF] * n for _ in range(1 << n)]
    for j in range(n):
        if need[j] == 0:
            t0 = tmin([v.init_loc], locs[j])
            span[1 << j][j] = t0 + dur[j]
            trmin[1 << j][j] = t0
            trmax[1 << j][j] = tmax([v.init_loc], locs[j])
    for mask in range(1, full + 1):
        for i in range(n):
            if not (mask >> i) & 1 or span[mask][i] == INF and trmax[mask][i] == -INF:
                continue
            for j in range(n):
                if (mask >> j) & 1 or (need[j] & mask) != need[j]:
                    continue
                nm = mask | (1 << j)
                lo = tmin(locs[i], locs[j])
                gap = max(lo, lag.get((ids[i], ids[j]), 0))
                if span[mask][i] + gap + dur[j] < span[nm][j]:
                    span[nm][j] = span[mask][i] + gap + dur[j]
                if trmin[mask][i] + lo < trmin[nm][j]:
                    trmin[nm][j] = trmin[mask][i] + lo
                hi = tmax(locs[i], locs[j])
                if trmax[mask][i] + hi > trmax[nm][j]:
                    trmax[nm][j] = trmax[mask][i] + hi
    best_span = min(span[full])
    if best_span == INF:
        return None
    return int(best_span), int(min(trmin[full])), int(max(trmax[full]))
