"""v0.2 CP-SAT 模型（只含 HARD 限制；目標在 objective.py）。

前提：輸入已通過 validate.py（VALID），並通過 solve.py 的求解前能力檢查。

時間：以 v0.2 整數秒為準；可選擇無損 GCD 縮放（所有時間量的最大公因數 g），
模型以 g 秒為單位，擷取結果時乘回 g，精確還原為秒，沒有任何捨入。

HARD 限制
  H1 每個 SELECTED task 恰選一個 Java 提供的 candidate（不新增、不刪減 candidate）
  H2 service 區間 [start, end)：end − start = candidate.durationSec，且落在 candidate 界線內
     （candidate 界線已由 validate 證明精確等於 Visit／Task／horizon／有效時窗交集）
  H3 每個 Visit 一條精確路徑（AddCircuit，node 0 為起點 dummy）：
       - 起點 → 第一個 task：start ≥ initialObservation.atSec + travel(初始位置 → 所選位置)
       - 實際相鄰 i → j：end_i + travel(所選位置_i → 所選位置_j) ≤ start_j
       - 最後一個 task → 起點：只為封閉迴路，不加任何時間或移動
     只約束實際相鄰的兩項，不假設三角不等式；另加 NoOverlap 作為冗餘限制
  H4 同 station 依 capacityWindows 分時段容量（沒有容量時段的時間容量為 0），
     以 Cumulative + 固定占位區間表示，允許 service 跨越相鄰容量時段
  H5 HARD PRECEDENCE：anchor 差值 ≥ minLagSec，且 ≤ maxLagSec（非 null 時）
     Java 已展開的 FIRST／LAST 也以 PRECEDENCE 形式進入，這裡不另外推導
只排入 SELECTED task；UNDECIDED／EXCLUDED 不建變數、不占容量、不進路徑。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from .domain import Candidate, Envelope, Task
from .timebase import TimeScale, lossless_scale


def load_cp_model():
    """延遲匯入；未安裝 OR-Tools 時由 solve.py 回報 SOLVER_UNAVAILABLE。"""
    from ortools.sat.python import cp_model  # noqa: WPS433
    return cp_model


def time_quantities(env: Envelope) -> list[int]:
    """所有進入模型的時間量（秒）；GCD 縮放必須涵蓋每一項。"""
    p = env.payload
    sel = {t.task_id for t in p.selected_tasks()}
    vals: list[int] = [p.time.horizon_sec]
    for v in p.visits:
        vals += [v.initial_observation.at_sec]
        vals += [x for x in (v.release_sec, v.due_sec) if x is not None]
    for t in p.tasks:
        if t.task_id in sel:
            vals += [x for x in (t.earliest_start_sec, t.latest_end_sec) if x is not None]
    for c in p.candidates:
        if c.task_id in sel:
            vals += [c.earliest_sec, c.latest_end_sec, c.duration_sec]
    for w in p.capacity_windows:
        vals += [w.start_sec, w.end_sec]
    for w in p.effective_windows:
        vals += [w.start_sec, w.end_sec]
    for e in p.travel_edges:
        vals += [e.selected_sec]
    for c in p.constraints:
        vals += [c.min_lag_sec] + ([c.max_lag_sec] if c.max_lag_sec is not None else [])
    for sp in p.soft_preferences:
        vals += [sp.target_sec]
    return vals


def choose_scale(env: Envelope, mode: str = "gcd") -> TimeScale:
    if mode == "none":
        return TimeScale(1)
    if mode != "gcd":
        raise ValueError(f"unknown scale mode {mode!r}")
    return lossless_scale(time_quantities(env))


def negated(lit: Any) -> Any:
    fn = getattr(lit, "Not", None) or getattr(lit, "negated", None)
    return fn() if fn is not None else ~lit


@dataclass
class TaskVars:
    task: Task
    start: Any
    end: Any
    duration: Any
    interval: Any
    presence: dict[str, Any]                     # candidateId -> BoolVar
    location_lits: dict[str, Any]                # locationId -> BoolVar（所選 candidate 的位置）
    candidates: dict[str, Candidate]


@dataclass
class BuiltModel:
    cp: Any
    model: Any
    env: Envelope
    scale: TimeScale
    horizon: int                                  # 模型單位
    tasks: dict[str, TaskVars]
    stats: dict[str, int] = field(default_factory=dict)


def build_model(env: Envelope, cp: Any, scale: TimeScale) -> BuiltModel:
    p = env.payload
    s = scale.to_model
    m = cp.CpModel()
    H = s(p.time.horizon_sec)
    selected = p.selected_tasks()

    # ---- H1／H2 task 與 candidate ----
    tasks: dict[str, TaskVars] = {}
    station_items: dict[str, list[tuple[Any, int]]] = {}
    for t in selected:
        cands = p.candidates_of(t.task_id)
        start = m.new_int_var(0, H, f"s[{t.task_id}]")
        end = m.new_int_var(0, H, f"e[{t.task_id}]")
        durs = [s(c.duration_sec) for c in cands]
        dur = m.new_int_var(min(durs), max(durs), f"d[{t.task_id}]")
        itv = m.new_interval_var(start, dur, end, f"iv[{t.task_id}]")
        presence: dict[str, Any] = {}
        for c in cands:
            x = m.new_bool_var(f"x[{t.task_id}@{c.candidate_id}]")
            oiv = m.new_optional_interval_var(start, s(c.duration_sec), end, x,
                                              f"oiv[{t.task_id}@{c.candidate_id}]")
            m.add(start >= s(c.earliest_sec)).only_enforce_if(x)
            m.add(end <= s(c.latest_end_sec)).only_enforce_if(x)
            presence[c.candidate_id] = x
            station_items.setdefault(c.checkpoint_id, []).append((oiv, c.resource_demand))
        m.add_exactly_one(list(presence.values()))
        m.add(dur == sum(s(c.duration_sec) * presence[c.candidate_id] for c in cands))
        locs: dict[str, Any] = {}
        for loc in sorted({c.location_id for c in cands}):
            lit = m.new_bool_var(f"loc[{t.task_id}@{loc}]")
            m.add(lit == sum(presence[c.candidate_id] for c in cands if c.location_id == loc))
            locs[loc] = lit
        tasks[t.task_id] = TaskVars(t, start, end, dur, itv, presence, locs,
                                    {c.candidate_id: c for c in cands})

    # ---- H4 分時段容量 ----
    dummies = 0
    for cp_id, items in sorted(station_items.items()):
        windows = sorted((w for w in p.capacity_windows if w.checkpoint_id == cp_id), key=lambda w: w.start_sec)
        max_cap = max([w.capacity for w in windows] + [1])
        intervals = [iv for iv, _ in items]
        demands = [d for _, d in items]
        cursor = 0
        segments: list[tuple[int, int, int]] = []        # (start, end, 占位需求) 模型單位
        for w in windows:
            ws, we = s(w.start_sec), s(w.end_sec)
            if ws > cursor:
                segments.append((cursor, ws, max_cap))       # gap：關閉
            if max_cap - w.capacity > 0:
                segments.append((ws, we, max_cap - w.capacity))
            cursor = max(cursor, we)
        if cursor < H:
            segments.append((cursor, H, max_cap))
        for a, b, dem in segments:
            if b > a and dem > 0:
                intervals.append(m.new_interval_var(a, b - a, b, f"cap[{cp_id}@{a}]"))
                demands.append(dem)
                dummies += 1
        m.add_cumulative(intervals, demands, max_cap)

    # ---- H3 每 Visit 精確路徑 ----
    edges = {e.key: s(e.selected_sec) for e in p.travel_edges}
    arcs_total = 0
    for v in p.visits:
        vt = [tasks[t.task_id] for t in selected if t.visit_id == v.visit_id]
        if not vt:
            continue
        mob = v.mobility_profile
        init_loc = v.initial_observation.location_id
        at = s(v.initial_observation.at_sec)
        arcs: list[tuple[int, int, Any]] = []
        for i, a in enumerate(vt, start=1):
            first = m.new_bool_var(f"first[{v.visit_id}:{a.task.task_id}]")
            last = m.new_bool_var(f"last[{v.visit_id}:{a.task.task_id}]")
            arcs += [(0, i, first), (i, 0, last)]
            for loc, lit in a.location_lits.items():
                m.add(a.start >= at + edges[(init_loc, loc, mob)]).only_enforce_if([first, lit])
            for j, b in enumerate(vt, start=1):
                if i == j:
                    continue
                nxt = m.new_bool_var(f"next[{a.task.task_id}->{b.task.task_id}]")
                arcs.append((i, j, nxt))
                for la, lit_a in a.location_lits.items():
                    for lb, lit_b in b.location_lits.items():
                        m.add(a.end + edges[(la, lb, mob)] <= b.start).only_enforce_if([nxt, lit_a, lit_b])
        m.add_circuit(arcs)
        m.add_no_overlap([x.interval for x in vt])          # 冗餘，加強傳播
        arcs_total += len(arcs)

    # ---- H5 HARD PRECEDENCE ----
    for c in p.constraints:
        a, b = tasks[c.from_task_id], tasks[c.to_task_id]
        fa = a.start if c.from_anchor == "START" else a.end
        tb = b.start if c.to_anchor == "START" else b.end
        m.add(tb - fa >= s(c.min_lag_sec))
        if c.max_lag_sec is not None:
            m.add(tb - fa <= s(c.max_lag_sec))

    stats = {
        "selectedTasks": len(tasks),
        "candidates": sum(len(x.presence) for x in tasks.values()),
        "routeArcs": arcs_total,
        "capacityPlaceholders": dummies,
        "stations": len(station_items),
        "constraints": len(p.constraints),
        "scaleUnitSec": scale.unit,
    }
    return BuiltModel(cp, m, env, scale, H, tasks, stats)
