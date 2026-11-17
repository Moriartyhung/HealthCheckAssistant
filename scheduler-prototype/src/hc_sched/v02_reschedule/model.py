"""實驗性重新排程的殘餘問題與 CP-SAT 模型（重用 v0.2 build_model，不改它）。

殘餘問題（residual）
  模型內 task    PENDING（可重排）＋ LOCKED（固定 candidate 與時間，仍進路徑與容量）
  固定事實       COMPLETED、IN_PROGRESS：不建變數；時間是常數
  不排入         CANCELLED：不建變數；與它相關的 HARD 限制移除，但若移除會切斷先後鏈則拒絕
  起點           每個 Visit 的路徑從 overlay.positions（目前位置與可出發時間）開始
  容量           IN_PROGRESS 在 [currentTime, expectedEnd) 的占用從容量時段扣除（與固定區間放入 Cumulative 等價）；
                 COMPLETED 只在過去，不占用未來容量
  時間           PENDING start ≥ currentTime；固定一方的 HARD 先後以常數 anchor 進入線性限制
  時間單位       一律 1 秒（不做 GCD 縮放；currentTime、鎖定與歷史時間未必有公因數）
"""
from __future__ import annotations

from collections import defaultdict
from dataclasses import dataclass, field, replace
from typing import Any

from hc_sched.v02.domain import CapacityWindow, Envelope, Observation
from hc_sched.v02.model import ORDER_ANCHORS, ModelOptions, build_model
from hc_sched.v02.timebase import TimeScale

from .contract import FIXED_STATES, Issue, Overlay


@dataclass(frozen=True)
class Fixed:
    task_id: str
    state: str
    offering_id: str
    checkpoint_id: str
    location_id: str
    start: int
    end: int
    demand: int


@dataclass
class Plan:
    env: Envelope                    # 原 base
    overlay: Overlay
    residual: Envelope               # 只供建模的內部 envelope（不是 wire）
    fixed: dict[str, Fixed]
    model_ids: set[str]              # PENDING ∪ LOCKED
    mixed: list[Any]                 # 一端固定、一端在模型內的 HARD 限制
    dropped: list[dict[str, str]]    # 因 CANCELLED 移除的限制
    issues: list[Issue] = field(default_factory=list)


def _fixed(env: Envelope, ov: Overlay) -> dict[str, Fixed]:
    offs = {o.offering_id: o for o in env.payload.offerings}
    loc = {s.checkpoint_id: s.location_id for s in env.payload.stations}
    out = {}
    for s in ov.in_state(*FIXED_STATES):
        o = offs[s.offering_id]
        out[s.task_id] = Fixed(s.task_id, s.state, o.offering_id, o.checkpoint_id, loc[o.checkpoint_id],
                               s.start_sec, s.end_sec, o.resource_demand)
    return out


def anchor(fixed: Fixed, which: str) -> int:
    return fixed.start if which == "START" else fixed.end


def _order_closure(pairs: list[tuple[str, str]], nodes: set[str]) -> dict[str, set[str]]:
    succ: dict[str, set[str]] = defaultdict(set)
    for a, b in pairs:
        succ[a].add(b)
    out = {}
    for x in nodes:
        seen, todo = set(), list(succ[x])
        while todo:
            y = todo.pop()
            if y not in seen:
                seen.add(y)
                todo.extend(succ[y])
        out[x] = seen
    return out


def residual_capacity(windows, fixed: list[Fixed], t: int) -> tuple[list[CapacityWindow], list[Issue]]:
    """從容量時段扣除 IN_PROGRESS 在 [t, end) 的占用；扣到負值表示既有占用已超過新容量。"""
    iss: list[Issue] = []
    load: dict[str, list[tuple[int, int, int]]] = defaultdict(list)
    for f in fixed:
        if f.state == "IN_PROGRESS" and f.end > t:
            load[f.checkpoint_id].append((t, f.end, f.demand))
    out: list[CapacityWindow] = []
    for w in windows:
        cuts = sorted({w.start_sec, w.end_sec} | {x for s, e, _ in load.get(w.checkpoint_id, []) for x in (s, e)
                                                 if w.start_sec < x < w.end_sec})
        for k, (a, b) in enumerate(zip(cuts, cuts[1:])):
            used = sum(d for s, e, d in load.get(w.checkpoint_id, []) if s <= a < e)
            cap = w.capacity - used
            if cap < 0:
                iss.append(Issue("INFEASIBLE", "FIXED_LOAD_EXCEEDS_CAPACITY", f"$.capacityWindows[{w.cp_window_id}]",
                                 "進行中任務的剩餘占用已超過目前容量"))
            if cap > 0:
                out.append(replace(w, cp_window_id=f"{w.cp_window_id}{k:02d}", start_sec=a, end_sec=b, capacity=cap))
    for cp, rows in load.items():                 # 進行中任務所在時段完全沒有容量時段（例如站點已關閉）
        for s, e, d in rows:
            covered = sum(min(e, w.end_sec) - max(s, w.start_sec) for w in windows
                          if w.checkpoint_id == cp and w.start_sec < e and w.end_sec > s)
            if covered < e - s:
                iss.append(Issue("INFEASIBLE", "FIXED_LOAD_EXCEEDS_CAPACITY", f"$.stations[{cp}]",
                                 "進行中任務的剩餘時間落在沒有容量的時段"))
    return out, iss


def plan(env: Envelope, ov: Overlay) -> Plan:
    p = env.payload
    t = ov.current_time
    fixed = _fixed(env, ov)
    states = ov.states
    model_ids = {tid for tid, s in states.items() if s.state in ("PENDING", "LOCKED")}
    cancelled = {tid for tid, s in states.items() if s.state == "CANCELLED"}
    issues: list[Issue] = []

    # ---- HARD 限制分類 ----
    keep, mixed, dropped = [], [], []
    for c in p.constraints:
        ends = {c.from_task_id, c.to_task_id}
        if ends & cancelled:
            dropped.append({"constraintId": c.constraint_id, "reason": "CANCELLED_TASK"})
        elif ends <= model_ids:
            keep.append(c)
        elif ends <= set(fixed):
            fa, tb = anchor(fixed[c.from_task_id], c.from_anchor), anchor(fixed[c.to_task_id], c.to_anchor)
            lag = tb - fa
            if lag < c.min_lag_sec or (c.max_lag_sec is not None and lag > c.max_lag_sec):
                issues.append(Issue("INFEASIBLE", "FIXED_HARD_VIOLATED", f"$.constraints[{c.constraint_id}]",
                                    "已發生的事實本身違反 HARD 限制"))
        else:
            mixed.append(c)
            if (c.to_task_id in fixed and c.min_lag_sec >= 0 and (c.from_anchor, c.to_anchor) in ORDER_ANCHORS):
                issues.append(Issue("INFEASIBLE", "HARD_PREDECESSOR_NOT_DONE", f"$.constraints[{c.constraint_id}]",
                                    "後續任務已開始，但必須先完成的任務尚未執行"))
    # 移除 CANCELLED 的限制不得切斷先後鏈：A ≺ X ≺ B 時，剩餘限制必須仍推得 A ≺ B
    order = [(c.from_task_id, c.to_task_id) for c in p.constraints
             if c.min_lag_sec >= 0 and (c.from_anchor, c.to_anchor) in ORDER_ANCHORS]
    nodes = {x.task_id for x in p.selected_tasks()}
    full = _order_closure(order, nodes)
    rest = _order_closure([(a, b) for a, b in order if a not in cancelled and b not in cancelled], nodes)
    for x in sorted(cancelled):
        preds = [a for a in nodes if x in full[a] and a not in cancelled]
        succs = [b for b in full[x] if b not in cancelled]
        for a in preds:
            for b in succs:
                if b not in rest[a]:
                    issues.append(Issue("UNSUPPORTED", "CANCELLED_BREAKS_PRECEDENCE_CHAIN", f"$.taskStates[{x}]",
                                        "取消任務切斷了先後鏈，後續規則待業務核定"))

    # ---- 殘餘 envelope（內部）----
    windows, cap_issues = residual_capacity(p.capacity_windows, list(fixed.values()), t)
    issues += cap_issues
    locked = {tid: s for tid, s in states.items() if s.state == "LOCKED"}
    cands = [c for c in p.candidates if c.task_id in model_ids
             and (c.task_id not in locked or c.candidate_id == locked[c.task_id].candidate_id)]
    visits = []
    for v in p.visits:
        pos = ov.positions.get(v.visit_id)
        if pos is not None:
            v = replace(v, initial_observation=Observation(pos.location_id, pos.at_sec, v.initial_observation.source))
        visits.append(v)
    tasks = tuple(x for x in p.tasks if not x.selected or x.task_id in model_ids)
    residual_payload = replace(p, tasks=tasks, candidates=tuple(cands), constraints=tuple(keep),
                               capacity_windows=tuple(windows), visits=tuple(visits))
    residual = replace(env, payload=residual_payload)
    return Plan(env, ov, residual, fixed, model_ids, mixed, dropped, issues + _locked_load(fixed, locked, cands, windows))


def _locked_load(fixed, locked, cands, windows) -> list[Issue]:
    """鎖定任務在扣除進行中占用後的容量上是否放得下（鎖定之間互相競爭時也檢查）。"""
    cmap = {c.candidate_id: c for c in cands}
    by_cp: dict[str, list[tuple[int, int, int]]] = defaultdict(list)
    for s in locked.values():
        c = cmap.get(s.candidate_id)
        if c is not None:
            by_cp[c.checkpoint_id].append((s.start_sec, s.end_sec, c.resource_demand))
    out = []
    for cp, rows in by_cp.items():
        ws = [w for w in windows if w.checkpoint_id == cp]
        pts = sorted({x for s, e, _ in rows for x in (s, e)} | {x for w in ws for x in (w.start_sec, w.end_sec)})
        for a in pts:
            used = sum(d for s, e, d in rows if s <= a < e)
            if used == 0:
                continue
            cap = next((w.capacity for w in ws if w.start_sec <= a < w.end_sec), 0)
            if used > cap:
                out.append(Issue("INFEASIBLE", "LOCKED_LOAD_EXCEEDS_CAPACITY", f"$.stations[{cp}]",
                                 "鎖定任務在目前容量下無法同時成立"))
                break
    return out


# ---------------------------------------------------------------- CP-SAT

STABILITY = ("STABILITY:TIME_SHIFT", "STABILITY:STATION_CHANGE", "STABILITY:MOVED_TASKS")
WEIGHT_KEYS = {"STABILITY:TIME_SHIFT": "timeShiftPerSec", "STABILITY:STATION_CHANGE": "stationChange",
               "STABILITY:MOVED_TASKS": "movedTask"}


@dataclass
class Built:
    bm: Any
    plan: Plan
    components: list[tuple[str, int, Any]]        # (componentId, weight, 模型運算式或常數)


def build(pl: Plan, cp: Any, options: ModelOptions | None = None) -> Built:
    ov, H = pl.overlay, pl.env.payload.time.horizon_sec
    bm = build_model(pl.residual, cp, TimeScale(1), options)
    m, t = bm.model, ov.current_time
    for tid, tv in bm.tasks.items():
        s = ov.states[tid]
        if s.state == "PENDING":
            m.add(tv.start >= t)
        else:                                             # LOCKED：candidate 已限定為唯一一個，再固定時間
            m.add(tv.start == s.start_sec)
            m.add(tv.end == s.end_sec)
    for c in pl.mixed:                                    # 一端是常數 anchor
        def a(task_id, which):
            if task_id in pl.fixed:
                return anchor(pl.fixed[task_id], which)
            tv = bm.tasks[task_id]
            return tv.start if which == "START" else tv.end
        lag = a(c.to_task_id, c.to_anchor) - a(c.from_task_id, c.from_anchor)
        m.add(lag >= c.min_lag_sec)
        if c.max_lag_sec is not None:
            m.add(lag <= c.max_lag_sec)

    comps: list[tuple[str, int, Any]] = []
    fixed_ends = [f.end for f in pl.fixed.values()]
    prefs = {sp.preference_id: sp for sp in pl.env.payload.soft_preferences}
    for oc in pl.env.payload.objective.components:
        if oc.component_id == "MAKESPAN":
            mk = m.new_int_var(max(fixed_ends, default=0), H, "makespan")
            m.add_max_equality(mk, [tv.end for tv in bm.tasks.values()] + fixed_ends)
            comps.append((oc.component_id, oc.weight, mk))
            continue
        sp = prefs[oc.component_id[len("END_BY:"):]]
        terms: list[Any] = []
        for tid in sp.task_ids:
            if tid in bm.tasks:
                late = m.new_int_var(0, max(0, H - sp.target_sec), f"late[{oc.component_id}][{tid}]")
                m.add_max_equality(late, [0, bm.tasks[tid].end - sp.target_sec])
                terms.append(late)
            elif tid in pl.fixed:
                terms.append(max(0, pl.fixed[tid].end - sp.target_sec))
        comps.append((oc.component_id, oc.weight, sum(terms) if terms else 0))

    shift, change, moved = [], [], []
    for tid, (base_cp, base_start) in sorted(ov.baseline.items()):
        if tid not in bm.tasks or ov.states[tid].state != "PENDING":
            continue                                      # 已發生、取消或鎖定：不是重排決策
        tv = bm.tasks[tid]
        sh = m.new_int_var(0, H, f"shift[{tid}]")
        m.add_abs_equality(sh, tv.start - base_start)
        ch = sum(x for cid, x in tv.presence.items() if tv.candidates[cid].checkpoint_id != base_cp)
        mv = m.new_bool_var(f"moved[{tid}]")
        m.add(sh <= H * mv)                               # 有時間變動 ⇒ moved
        m.add(ch <= mv)                                   # 換站 ⇒ moved
        m.add(sh + H * ch >= mv)                          # moved ⇒ 有時間變動或換站（moved 精確）
        shift.append(sh)
        change.append(ch)
        moved.append(mv)
    for cid in STABILITY:
        w = ov.weights[WEIGHT_KEYS[cid]]
        expr = {"STABILITY:TIME_SHIFT": shift, "STABILITY:STATION_CHANGE": change,
                "STABILITY:MOVED_TASKS": moved}[cid]
        comps.append((cid, w, sum(expr) if expr else 0))
    total = [w * e for _, w, e in comps if w]
    if total:
        m.minimize(sum(total))
    return Built(bm, pl, comps)
