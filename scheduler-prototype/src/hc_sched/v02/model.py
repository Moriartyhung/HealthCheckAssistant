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

ModelOptions（ModelOptions.baseline() 可完全回退到 v0.2 初版模型 ff80c63）
  route_dp_bound     **預設開啟**。若某 task L 在 ≺ 中晚於同 Visit 所有其他 task（例如 Java 展開的 LAST），加冗餘限制
                       end_L ≥ atSec + DP(Visit)
                     DP = 拿掉容量、時窗與 maxLag 後，依 ≺ 的所有順序與 candidate 組合中「Σ 時長 + Σ 相鄰有向移動」
                     的最小值（bitmask DP，見 route_dp_seconds）；每個可行解都滿足，因此不會刪掉任何可行解。
                     證據：容量放大 10 倍時 bound 幾乎不變，下界瓶頸在每人路徑；見 benchmarks/v02/optimization_evidence.md。
以下兩項為實驗性、預設關閉（20 人單次比較沒有穩定改善，見 benchmarks/v02/model_options.md）：
  prune_route_arcs   依同一 Visit 內 HARD PRECEDENCE 推得的嚴格先後關係 ≺（遞移閉包）刪除不可能的弧：
                       0→j     若存在 k ≺ j（j 不可能是第一項）
                       j→0     若存在 j ≺ k（j 不可能是最後一項）
                       i→j     若 j ≺ i，或存在 k 使 i ≺ k ≺ j（j 不可能緊接在 i 之後）
                     只採用必然推出先後的限制：minLag ≥ 0 且 anchor 為 END→START、START→START、END→END
                     （同一 Visit 內 service 不重疊、時長 > 0）。若 ≺ 有循環，該 Visit 不刪弧，交由限制本身證明無解。
  route_lower_bound  若某 task L 在 ≺ 中晚於同 Visit 所有其他 task（例如 Java 展開的 LAST），加冗餘限制
                       end_L ≥ atSec + Σ duration + Σ minIn(t)
                     minIn(t) = 所有仍允許的前一站（起點或其他 task）到 t 的最小移動秒數；
                     每個 task 恰有一條進入弧，因此 Σ minIn 是實際總移動的下界。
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


@dataclass(frozen=True)
class ModelOptions:
    prune_route_arcs: bool = False
    route_lower_bound: bool = False
    route_dp_bound: bool = True

    @classmethod
    def baseline(cls) -> "ModelOptions":
        """v0.2 初版模型（ff80c63）；回退用。"""
        return cls(False, False, False)

    @classmethod
    def strengthened(cls) -> "ModelOptions":
        return cls(True, True, False)

    @classmethod
    def dp_bound(cls) -> "ModelOptions":
        """目前預設：初版模型 + 每 Visit 路徑 DP 下界。"""
        return cls(False, False, True)


ORDER_ANCHORS = {("END", "START"), ("START", "START"), ("END", "END")}


def precedence_order(env: Envelope, task_ids: set[str]) -> dict[str, set[str]]:
    """回傳 before[x] = {y | x ≺ y}（遞移閉包）；只用同一 Visit、必然推出先後的 HARD PRECEDENCE。"""
    visit_of = {t.task_id: t.visit_id for t in env.payload.tasks if t.task_id in task_ids}
    succ: dict[str, set[str]] = {t: set() for t in visit_of}
    for c in env.payload.constraints:
        a, b = c.from_task_id, c.to_task_id
        if (a in visit_of and b in visit_of and visit_of[a] == visit_of[b] and c.min_lag_sec >= 0
                and (c.from_anchor, c.to_anchor) in ORDER_ANCHORS):
            succ[a].add(b)
    closure: dict[str, set[str]] = {}
    for x in succ:
        seen, todo = set(), list(succ[x])
        while todo:
            y = todo.pop()
            if y not in seen:
                seen.add(y)
                todo.extend(succ[y])
        closure[x] = seen
    return closure


def allowed_arcs(ids: list[str], before: dict[str, set[str]]) -> tuple[set[str], set[str], set[tuple[str, str]]]:
    """回傳 (可為第一項, 可為最後一項, 可緊接的 (i, j))；ids 的 ≺ 若有循環則全部允許。"""
    if any(x in before.get(x, ()) for x in ids):
        return set(ids), set(ids), {(i, j) for i in ids for j in ids if i != j}
    preceded = {j for x in ids for j in before.get(x, ()) if j in ids}
    firsts = {j for j in ids if j not in preceded}
    lasts = {j for j in ids if not (before.get(j, set()) & set(ids))}
    nexts = set()
    for i in ids:
        for j in ids:
            if i == j or i in before.get(j, ()):
                continue
            if any(k in before.get(i, ()) and j in before.get(k, ()) for k in ids):
                continue
            nexts.add((i, j))
    return firsts, lasts, nexts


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
    route_arcs: dict[str, dict[tuple[str, str], Any]] = field(default_factory=dict)   # visit -> (from, to) -> 弧（"0" 為起點）
    objective_components: list = field(default_factory=list)  # objective.build_objective 設定（ComponentVar）


def build_model(env: Envelope, cp: Any, scale: TimeScale, options: ModelOptions | None = None) -> BuiltModel:
    opt = options or ModelOptions()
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
    before = precedence_order(env, set(tasks)) if (opt.prune_route_arcs or opt.route_lower_bound
                                                     or opt.route_dp_bound) else {}
    arcs_total = pruned = bounds = dp_bounds = dp_skipped = 0
    route_arcs: dict[str, dict[tuple[str, str], Any]] = {}
    for v in p.visits:
        vt = [tasks[t.task_id] for t in selected if t.visit_id == v.visit_id]
        if not vt:
            continue
        mob = v.mobility_profile
        init_loc = v.initial_observation.location_id
        at = s(v.initial_observation.at_sec)
        ids = [x.task.task_id for x in vt]
        if opt.prune_route_arcs:
            firsts, lasts, nexts = allowed_arcs(ids, before)
        else:
            firsts, lasts, nexts = set(ids), set(ids), {(i, j) for i in ids for j in ids if i != j}
        arcs: list[tuple[int, int, Any]] = []
        named = route_arcs.setdefault(v.visit_id, {})
        for i, a in enumerate(vt, start=1):
            ai = a.task.task_id
            if ai in firsts:
                first = m.new_bool_var(f"first[{v.visit_id}:{ai}]")
                arcs.append((0, i, first))
                named[("0", ai)] = first
                for loc, lit in a.location_lits.items():
                    m.add(a.start >= at + edges[(init_loc, loc, mob)]).only_enforce_if([first, lit])
            else:
                pruned += 1
            if ai in lasts:
                last = m.new_bool_var(f"last[{v.visit_id}:{ai}]")
                arcs.append((i, 0, last))
                named[(ai, "0")] = last
            else:
                pruned += 1
            for j, b in enumerate(vt, start=1):
                if i == j:
                    continue
                if (ai, b.task.task_id) not in nexts:
                    pruned += 1
                    continue
                nxt = m.new_bool_var(f"next[{ai}->{b.task.task_id}]")
                arcs.append((i, j, nxt))
                named[(ai, b.task.task_id)] = nxt
                for la, lit_a in a.location_lits.items():
                    for lb, lit_b in b.location_lits.items():
                        m.add(a.end + edges[(la, lb, mob)] <= b.start).only_enforce_if([nxt, lit_a, lit_b])
        m.add_circuit(arcs)
        m.add_no_overlap([x.interval for x in vt])          # 冗餘，加強傳播
        arcs_total += len(arcs)
        if opt.route_lower_bound:
            bounds += _route_lower_bound(m, vt, ids, before, firsts, nexts, edges, init_loc, mob, at)
        if opt.route_dp_bound:
            last = unique_last(ids, before)
            lb = route_dp_seconds(env, v, ids, before) if last is not None else None
            if lb is None:
                dp_skipped += 1
            else:
                m.add(tasks[last].end >= s(v.initial_observation.at_sec + lb))
                dp_bounds += 1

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
        "prunedRouteArcs": pruned,
        "routeLowerBounds": bounds,
        "routeDpBounds": dp_bounds,
        "routeDpSkipped": dp_skipped,
        "capacityPlaceholders": dummies,
        "stations": len(station_items),
        "constraints": len(p.constraints),
        "scaleUnitSec": scale.unit,
    }
    return BuiltModel(cp, m, env, scale, H, tasks, stats, route_arcs)


ROUTE_DP_MAX_TASKS = 12          # 2^n 狀態；超過時該 Visit 不加 DP 下界


def unique_last(ids: list[str], before: dict[str, set[str]]) -> str | None:
    """在 ≺ 中晚於同 Visit 所有其他 task 的唯一 task；沒有或 ≺ 有循環時回 None。"""
    if any(x in before.get(x, ()) for x in ids):
        return None
    lasts = [x for x in ids if all(x in before.get(y, ()) for y in ids if y != x)]
    return lasts[0] if len(lasts) == 1 else None


def route_dp_seconds(env: Envelope, v, ids: list[str], before: dict[str, set[str]]) -> int | None:
    """單一 Visit 的最短完成時間（秒，自 initialObservation.atSec 起算）的下界。

    放寬：拿掉 station 容量、候選時窗、Visit／task 時間界線、maxLag 與正的 minLag，只保留
    「每項恰選一個 candidate（位置與時長）、依 ≺ 的先後、相鄰兩項之間的有向移動」。
    以 bitmask DP 求所有與 ≺ 一致之順序的 Σ 時長 + Σ 移動 最小值；模型中每個可行解的
    路徑都是其中一種順序，且實際完成時間 ≥ 這個值，因此是合法下界。task 數超過上限時回 None。
    """
    n = len(ids)
    if n == 0 or n > ROUTE_DP_MAX_TASKS:
        return None
    p = env.payload
    idx = {t: i for i, t in enumerate(ids)}
    opts = {t: sorted({(c.location_id, c.duration_sec) for c in p.candidates_of(t)}) for t in ids}
    need = {t: sum(1 << idx[y] for y in ids if t in before.get(y, ())) for t in ids}
    travel = {e.key: e.selected_sec for e in p.travel_edges}
    mob, init = v.mobility_profile, v.initial_observation.location_id
    best: dict[tuple[int, int, str], int] = {}
    for t in ids:
        if need[t] == 0:
            for loc, d in opts[t]:
                k = (1 << idx[t], idx[t], loc)
                best[k] = min(best.get(k, 1 << 62), travel[(init, loc, mob)] + d)
    full = (1 << n) - 1
    for mask in range(1, full + 1):
        for j in range(n):
            if not mask >> j & 1:
                continue
            for loc in {l for l, _ in opts[ids[j]]}:
                cur = best.get((mask, j, loc))
                if cur is None:
                    continue
                for u in ids:
                    bit = 1 << idx[u]
                    if mask & bit or (need[u] & ~mask):
                        continue
                    for l2, d in opts[u]:
                        k = (mask | bit, idx[u], l2)
                        val = cur + travel[(loc, l2, mob)] + d
                        if val < best.get(k, 1 << 62):
                            best[k] = val
    ends = [val for (mask, _, _), val in best.items() if mask == full]
    return min(ends) if ends else None


def _route_lower_bound(m, vt, ids, before, firsts, nexts, edges, init_loc, mob, at) -> int:
    """唯一的 ≺ 最晚 task L：end_L ≥ at + Σ duration + Σ minIn。回傳加入的限制數（0 或 1）。"""
    others = set(ids)
    last = [x for x in vt if (others - {x.task.task_id}) <= {y for y in ids if x.task.task_id in before.get(y, ())}]
    if len(last) != 1 or any(x in before.get(x, ()) for x in ids):
        return 0
    by_id = {x.task.task_id: x for x in vt}
    travel_lb = 0
    for j in ids:
        cand = []
        if j in firsts:
            cand += [edges[(init_loc, lj, mob)] for lj in by_id[j].location_lits]
        for i in ids:
            if (i, j) in nexts:
                cand += [edges[(li, lj, mob)] for li in by_id[i].location_lits for lj in by_id[j].location_lits]
        travel_lb += min(cand) if cand else 0
    m.add(last[0].end >= at + sum(x.duration for x in vt) + travel_lb)
    return 1
