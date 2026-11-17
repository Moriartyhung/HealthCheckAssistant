"""貪婪初始排程（CP-SAT solution hint 的來源；預設不使用）。

用途：單一搜尋 worker 時，CP-SAT 的初始解與改善速度很差（benchmarks/v02）。這裡用可解釋的
list scheduling 產生一組完整排程，交給 CP-SAT 作為 hint；hint 只影響搜尋起點，不改任何限制或目標，
最佳化證據（bestBound、狀態）仍完全來自 CP-SAT，結果仍經獨立 checker。

演算法（全部整數秒；不讀模型變數）
  1. Visit 依 (releaseSec, visitId) 依序處理；每個 Visit 的 task 依 HARD PRECEDENCE 拓撲順序挑選：
     在「前置 task 都已排入」的 task 中，挑最早可完成者（同時間比 taskId）。
  2. 對每個 candidate 求最早可行開始時間：
       ≥ 目前位置出發時間 + 有向移動、≥ candidate.earliestSec、≥ 已排前置 task 的 anchor + minLag，
       且 [start, start+duration) 在 station 每一時點都滿足 已占用 + demand ≤ 該時段容量，
       end ≤ candidate.latestEndSec。
     候選開始時間只需檢查下界、station 既有區間的結束點與容量時段起點（最早可行點必為其一）。
  3. maxLag 不在挑選時強制；若違反，該排程只是不可行的 hint，CP-SAT 仍會自行修正或忽略。
找不到可行開始時間的 task 不給 hint（部分 hint）。
"""
from __future__ import annotations

from dataclasses import dataclass, field

from .domain import Candidate, Envelope

ORDER_ANCHORS = {("END", "START"), ("START", "START"), ("END", "END")}


@dataclass
class GreedySchedule:
    chosen: dict[str, Candidate] = field(default_factory=dict)      # taskId -> candidate
    start: dict[str, int] = field(default_factory=dict)             # taskId -> startSec
    order: dict[str, list[str]] = field(default_factory=dict)       # visitId -> taskIds（時間順序）
    unplaced: list[str] = field(default_factory=list)

    def end(self, tid: str) -> int:
        return self.start[tid] + self.chosen[tid].duration_sec


class _Station:
    def __init__(self, windows):
        self.windows = sorted((w.start_sec, w.end_sec, w.capacity) for w in windows)
        self.busy: list[tuple[int, int, int]] = []                  # (start, end, demand)

    def cap_at(self, t: int) -> int:
        for s, e, c in self.windows:
            if s <= t < e:
                return c
        return 0

    def fits(self, t: int, d: int, demand: int) -> bool:
        pts = {t}
        pts |= {s for s, e, _ in self.busy if t < s < t + d}
        pts |= {s for s, e, _ in self.windows if t < s < t + d}
        for p in pts:
            used = sum(dm for s, e, dm in self.busy if s <= p < e)
            if used + demand > self.cap_at(p):
                return False
        return True

    def earliest(self, lo: int, d: int, demand: int, hi_end: int) -> int | None:
        cands = sorted({lo} | {e for _, e, _ in self.busy if e > lo} | {s for s, _, _ in self.windows if s > lo})
        for t in cands:
            if t + d > hi_end:
                return None
            if self.fits(t, d, demand):
                return t
        return None


def greedy_schedule(env: Envelope) -> GreedySchedule:
    p = env.payload
    selected = [t for t in p.selected_tasks()]
    sel_ids = {t.task_id for t in selected}
    stations = {}
    for c in p.candidates:
        if c.checkpoint_id not in stations:
            stations[c.checkpoint_id] = _Station(w for w in p.capacity_windows if w.checkpoint_id == c.checkpoint_id)
    travel = {e.key: e.selected_sec for e in p.travel_edges}
    incoming: dict[str, list] = {}
    preds: dict[str, set[str]] = {t: set() for t in sel_ids}
    for k in p.constraints:
        if k.from_task_id in sel_ids and k.to_task_id in sel_ids:
            incoming.setdefault(k.to_task_id, []).append(k)
            if k.min_lag_sec >= 0 and (k.from_anchor, k.to_anchor) in ORDER_ANCHORS:
                preds[k.to_task_id].add(k.from_task_id)

    out = GreedySchedule()
    for v in sorted(p.visits, key=lambda v: (v.release_sec or 0, int(v.visit_id))):
        todo = sorted((t for t in selected if t.visit_id == v.visit_id), key=lambda t: int(t.task_id))
        if not todo:
            continue
        loc, now = v.initial_observation.location_id, v.initial_observation.at_sec
        mob = v.mobility_profile
        out.order[v.visit_id] = []
        remaining = {t.task_id: t for t in todo}
        while remaining:
            ready = [t for tid, t in remaining.items()
                     if not (preds[tid] & set(remaining))] or list(remaining.values())   # 有循環時退回全部
            best = None
            for t in ready:
                for c in p.candidates_of(t.task_id):
                    lo = max(now + travel[(loc, c.location_id, mob)], c.earliest_sec)
                    for k in incoming.get(t.task_id, []):
                        if k.from_task_id in out.start:
                            anchor = out.start[k.from_task_id] if k.from_anchor == "START" else out.end(k.from_task_id)
                            need = anchor + k.min_lag_sec
                            lo = max(lo, need if k.to_anchor == "START" else need - c.duration_sec)
                    st = stations[c.checkpoint_id].earliest(lo, c.duration_sec, c.resource_demand, c.latest_end_sec)
                    if st is None:
                        continue
                    key = (st + c.duration_sec, int(t.task_id), int(c.candidate_id))
                    if best is None or key < best[0]:
                        best = (key, t, c, st)
            if best is None:                                  # 剩下的都找不到可行時間：部分 hint
                out.unplaced += sorted(remaining)
                break
            _, t, c, st = best
            out.chosen[t.task_id], out.start[t.task_id] = c, st
            stations[c.checkpoint_id].busy.append((st, st + c.duration_sec, c.resource_demand))
            out.order[v.visit_id].append(t.task_id)
            loc, now = c.location_id, st + c.duration_sec
            del remaining[t.task_id]
    return out


def apply_hint(bm, comps, sched: GreedySchedule) -> int:
    """把貪婪排程寫成 CP-SAT hint（模型單位）；回傳 hint 的變數數。只呼叫 add_hint，不加任何限制。"""
    m, s = bm.model, bm.scale.to_model
    n = 0
    values: dict[int, int] = {}
    for tid, tv in bm.tasks.items():
        if tid not in sched.chosen:
            continue
        c = sched.chosen[tid]
        st, en = s(sched.start[tid]), s(sched.end(tid))
        hints = [(tv.start, st), (tv.end, en), (tv.duration, s(c.duration_sec))]
        hints += [(x, int(cid == c.candidate_id)) for cid, x in tv.presence.items()]
        hints += [(lit, int(loc == c.location_id)) for loc, lit in tv.location_lits.items()]
        for var, val in hints:
            m.add_hint(var, val)
            values[id(var)] = val
            n += 1
    for vid, ids in sched.order.items():
        arcs = bm.route_arcs.get(vid, {})
        if len(ids) != len([t for t in bm.tasks.values() if t.task.visit_id == vid]):
            continue                                          # 該 Visit 不完整，不給路徑 hint
        used = {("0", ids[0]), (ids[-1], "0")} | set(zip(ids, ids[1:]))
        for key, lit in arcs.items():
            m.add_hint(lit, int(key in used))
            n += 1
    if not sched.unplaced:
        for c in comps:
            if c.component_id == "MAKESPAN":
                m.add_hint(c.expr, max(s(sched.end(t)) for t in sched.start))
                n += 1
            else:
                for tid, late in c.terms:
                    target = _target(bm, c.component_id)
                    m.add_hint(late, max(0, s(sched.end(tid)) - target))
                    n += 1
    return n


def _target(bm, component_id: str) -> int:
    pid = component_id[len("END_BY:"):]
    sp = next(x for x in bm.env.payload.soft_preferences if x.preference_id == pid)
    return bm.scale.to_model(sp.target_sec)


def schedule_runner(sched_factory=greedy_schedule):
    """測試／診斷用 runner：不呼叫 CP-SAT，直接把貪婪排程當成解回傳，讓 solve.py 的擷取與獨立 checker
    驗證這組排程本身是否可行。狀態固定回報 FEASIBLE、objective 與 bound 為 None（不宣稱任何最佳化品質）。"""
    from .solve import SolverRun

    def run(cp, bm):
        sched = sched_factory(bm.env)
        if sched.unplaced:
            return SolverRun("UNKNOWN", None, None, None, 0.0, None)
        s = bm.scale.to_model
        table: dict[int, int] = {}
        for tid, tv in bm.tasks.items():
            c = sched.chosen[tid]
            table[id(tv.start)] = s(sched.start[tid])
            table[id(tv.end)] = s(sched.end(tid))
            for cid, x in tv.presence.items():
                table[id(x)] = int(cid == c.candidate_id)
        return SolverRun("FEASIBLE", lambda v: table[id(v)], None, None, 0.0, None)
    return run
