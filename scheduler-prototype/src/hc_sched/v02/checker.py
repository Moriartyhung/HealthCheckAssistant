"""v0.2 獨立結果 checker（不讀 CP-SAT 變數，只看輸入 Envelope 與結果 JSON）。

驗證項目與 Java SchedulerIndependentResultValidator（9b29836）同一解讀，代碼沿用 Java：
  RESULT_BINDING_MISMATCH       envelope／run／revision／solverLimits echo、assignment 與 candidate 綁定
  BASE_REVISION_HASH_MISMATCH   run.baseRevisionHash ≠ H(payload.revisionVector)
  RESULT_NOT_ACCEPTED           狀態組合不能進入驗收（例如非 FEASIBLE／OPTIMAL 卻有 assignment）
  ASSIGNMENT_COVERAGE           SELECTED task 恰一筆 assignment；不可多出
  OMISSION_MISMATCH             非 SELECTED task 恰一筆 OPTIONAL_<decision> omission，且沒有 assignment
  ASSIGNMENT_WINDOW             時長、candidate 界線，以及由原始 Visit／Task／有效時窗重算的 L／U
  ASSIGNMENT_ORDER              orderNo 依各 Visit 開始時間 1..n
  VISIT_OVERLAP                 同 Visit 不重疊（半開區間）
  INITIAL_TRAVEL_INSUFFICIENT   首站：start ≥ atSec + travel(初始位置 → 位置)
  ADJACENT_TRAVEL_INSUFFICIENT  只檢查實際相鄰兩項的有向移動
  STATION_CAPACITY_EXCEEDED     依 capacityWindows 分時段掃描，同刻先移除結束負載
  HARD_PRECEDENCE               anchor 差值落在 [minLag, maxLag]
  FIRST_LAST_ORDER／FIRST_LAST_UNEXPANDED  FIRST／LAST 位置及已展開 END→START 限制的涵蓋
  OBJECTIVE_MISMATCH            分量、權重、加權值、總值與 gap 重算
checker 通過只是附帶證據，不是授權；Java 仍須獨立驗收。
"""
from __future__ import annotations

from collections import defaultdict, deque
from dataclasses import dataclass, field
from decimal import ROUND_HALF_EVEN, Decimal
from typing import Any

from . import CONTRACT_VERSION, HASH_PROFILE, canonical
from .domain import Envelope

GAP_FORMULA = "ABS_OBJ_BOUND_OVER_MAX_1_ABS_OBJ"
ACCEPTABLE_STATUSES = ("FEASIBLE", "OPTIMAL")


@dataclass
class CheckReport:
    violations: list[dict[str, str]] = field(default_factory=list)

    @property
    def passed(self) -> bool:
        return not self.violations

    def add(self, code: str, detail: str) -> None:
        self.violations.append({"code": code, "detail": detail})

    def codes(self) -> set[str]:
        return {v["code"] for v in self.violations}


def gap_string(objective: Decimal, bound: Decimal) -> str:
    """28 §7：abs(obj − bound) / max(1, abs(obj))，12 位 HALF_EVEN（只用於顯示 gap）。"""
    g = abs(objective - bound) / max(Decimal(1), abs(objective))
    return format(g.quantize(Decimal("1e-12"), rounding=ROUND_HALF_EVEN), "f")


def _dec(v: Any) -> Decimal | None:
    if v is None:
        return None
    if not isinstance(v, str):
        raise ValueError("not a decimal string")
    return Decimal(v)


def check_result(env: Envelope, result: dict[str, Any]) -> CheckReport:
    rep = CheckReport()
    try:
        _check(env, result, rep)
    except (KeyError, TypeError, ValueError, ArithmeticError) as exc:
        rep.add("RESULT_BINDING_MISMATCH", f"結果結構不完整或型別錯誤：{type(exc).__name__}")
    return rep


def _check(env: Envelope, r: dict[str, Any], rep: CheckReport) -> None:
    p = env.payload
    # ---- envelope／run／revision 綁定 ----
    for k, v in (("contractVersion", CONTRACT_VERSION), ("hashProfile", HASH_PROFILE),
                 ("correlationId", env.correlation_id), ("snapshotId", env.snapshot_id),
                 ("snapshotHash", env.snapshot_hash), ("inputHash", env.input_hash)):
        if r.get(k) != v:
            rep.add("RESULT_BINDING_MISMATCH", f"{k} 與輸入不符")
    run = r["run"]
    for k, v in (("runId", p.run.run_id), ("sessionId", p.run.session_id), ("rulesetId", p.run.ruleset_id),
                 ("parentRunId", p.run.parent_run_id), ("baseStateRev", p.session.state_rev),
                 ("calRev", p.calendar.cal_rev)):
        if run.get(k) != v:
            rep.add("RESULT_BINDING_MISMATCH", f"run.{k} 與輸入不符")
    if run.get("baseRevisionHash") != canonical.base_revision_hash(env.raw["payload"]["revisionVector"]):
        rep.add("BASE_REVISION_HASH_MISMATCH", "run.baseRevisionHash 與 revisionVector 重算值不符")
    solver = r["solver"]
    if solver["diagnostics"]["limits"] != env.raw["payload"]["run"]["solverLimits"]:
        rep.add("RESULT_BINDING_MISMATCH", "diagnostics.limits 必須逐欄 echo solverLimits")
    if r.get("publishStatus") != "NOT_PUBLISHED" or r.get("isOfficialSchedule") is not False:
        rep.add("RESULT_NOT_ACCEPTED", "結果不得宣稱發布或正式排程")

    status = r["resultStatus"]
    assignments = r["assignments"]
    if status not in ACCEPTABLE_STATUSES:
        if assignments:
            rep.add("RESULT_NOT_ACCEPTED", f"{status} 不得附 assignment")
        return
    if status != solver["solveStatus"]:
        rep.add("RESULT_NOT_ACCEPTED", "resultStatus 與 solveStatus 不一致")
    reason = solver["terminationReason"]
    if not (reason == "UNSPECIFIED" or (status == "OPTIMAL" and reason == "PROVEN_OPTIMAL")):
        rep.add("RESULT_NOT_ACCEPTED", "可行結果的 terminationReason 只能是 UNSPECIFIED 或 PROVEN_OPTIMAL")

    tasks = {t.task_id: t for t in p.tasks}
    cands = {c.candidate_id: c for c in p.candidates}
    visits = {v.visit_id: v for v in p.visits}
    exams = {e.exam_def_id: e for e in p.exams}
    windows = {(w.offering_id, w.window_no): w for w in p.effective_windows}
    by_task: dict[str, list[dict]] = defaultdict(list)
    for a in assignments:
        by_task[a["taskId"]].append(a)
    om_by_task: dict[str, list[dict]] = defaultdict(list)
    for o in r["omissions"]:
        om_by_task[o["taskId"]].append(o)

    # ---- 涵蓋與 omission ----
    for tid in set(by_task) | set(om_by_task):
        if tid not in tasks:
            rep.add("ASSIGNMENT_COVERAGE", "assignment／omission 指向未知 task")
    for t in p.tasks:
        got, om = by_task.get(t.task_id, []), om_by_task.get(t.task_id, [])
        if t.selected:
            if len(got) != 1 or om:
                rep.add("ASSIGNMENT_COVERAGE", f"SELECTED task {t.task_id} 必須恰一筆 assignment 且無 omission")
        elif got or len(om) != 1 or om[0].get("reason") != f"OPTIONAL_{t.selection_decision}":
            rep.add("OMISSION_MISMATCH", f"非 SELECTED task {t.task_id} 必須恰一筆 OPTIONAL_{t.selection_decision}")

    # ---- 綁定、時窗 ----
    good: list[tuple[dict, Any]] = []
    for a in assignments:
        c = cands.get(a.get("candidateId"))
        t = tasks.get(a.get("taskId"))
        if c is None or t is None or not t.selected:
            rep.add("RESULT_BINDING_MISMATCH", "assignment 的 candidate／task 不存在或未選中")
            continue
        for k, v in (("runId", c.run_id), ("taskId", c.task_id), ("visitId", c.visit_id),
                     ("offeringId", c.offering_id), ("checkpointId", c.checkpoint_id),
                     ("locationId", c.location_id)):
            if a.get(k) != v:
                rep.add("RESULT_BINDING_MISMATCH", f"assignment.{k} 與 candidate {c.candidate_id} 不符")
        st, en = a["startSec"], a["endSec"]
        if type(st) is not int or type(en) is not int:
            rep.add("ASSIGNMENT_WINDOW", "startSec／endSec 必須是整數")
            continue
        v = visits[t.visit_id]
        w = windows[(c.offering_id, c.window_no)]
        lo = max(0, w.start_sec, *(x for x in (v.release_sec, t.earliest_start_sec) if x is not None))
        hi = min(p.time.horizon_sec, w.end_sec, *(x for x in (v.due_sec, t.latest_end_sec) if x is not None))
        if not (en > st and en - st == c.duration_sec and st >= c.earliest_sec and en <= c.latest_end_sec
                and st >= lo and en <= hi):
            rep.add("ASSIGNMENT_WINDOW", f"task {t.task_id} 的時間不在合法時窗或時長不符")
        good.append((a, c))

    # ---- 路徑：順序、重疊、首站、相鄰移動 ----
    travel = {e.key: e.selected_sec for e in p.travel_edges}
    routes: dict[str, list[tuple[dict, Any]]] = defaultdict(list)
    for a, c in good:
        routes[c.visit_id].append((a, c))
    for vid, route in routes.items():
        v = visits[vid]
        route.sort(key=lambda x: (x[0]["startSec"], x[0]["endSec"]))
        prev_end, prev_loc = v.initial_observation.at_sec, v.initial_observation.location_id
        for i, (a, c) in enumerate(route):
            if a.get("orderNo") != str(i + 1):
                rep.add("ASSIGNMENT_ORDER", f"visit {vid} 的 orderNo 不連續或與時間順序不一致")
            if i and a["startSec"] < prev_end:
                rep.add("VISIT_OVERLAP", f"visit {vid} 的 task 時間重疊")
            need = travel.get((prev_loc, c.location_id, v.mobility_profile))
            if need is None or a["startSec"] - prev_end < need:
                rep.add("INITIAL_TRAVEL_INSUFFICIENT" if i == 0 else "ADJACENT_TRAVEL_INSUFFICIENT",
                        f"visit {vid} 第 {i + 1} 項移動時間不足或缺有向邊")
            prev_end, prev_loc = a["endSec"], c.location_id

    # ---- station 分時段容量 ----
    caps: dict[str, list] = defaultdict(list)
    for w in p.capacity_windows:
        caps[w.checkpoint_id].append(w)
    loads: dict[str, dict[int, int]] = defaultdict(lambda: defaultdict(int))
    for a, c in good:
        loads[c.checkpoint_id][a["startSec"]] += c.resource_demand
        loads[c.checkpoint_id][a["endSec"]] -= c.resource_demand
    for cp_id, ev in loads.items():
        changes: dict[int, int] = {}
        for w in sorted(caps.get(cp_id, []), key=lambda x: x.start_sec):
            changes.setdefault(w.end_sec, 0)
            changes[w.start_sec] = w.capacity
        load = cap = 0
        for point in sorted(set(ev) | set(changes)):
            load += ev.get(point, 0)
            cap = changes.get(point, cap)
            if load > cap:
                rep.add("STATION_CAPACITY_EXCEEDED", f"station {cp_id} 在第 {point} 秒超過容量")
                break

    # ---- HARD PRECEDENCE ----
    asg = {a["taskId"]: a for a, _ in good}
    for k in p.constraints:
        fa, tb = asg.get(k.from_task_id), asg.get(k.to_task_id)
        if fa is None or tb is None:
            rep.add("HARD_PRECEDENCE", f"限制 {k.constraint_id} 的 task 沒有指派")
            continue
        lag = tb["startSec" if k.to_anchor == "START" else "endSec"] - fa["startSec" if k.from_anchor == "START" else "endSec"]
        if lag < k.min_lag_sec or (k.max_lag_sec is not None and lag > k.max_lag_sec):
            rep.add("HARD_PRECEDENCE", f"限制 {k.constraint_id} 的間隔 {lag} 秒不符")

    # ---- FIRST／LAST ----
    fwd: dict[str, list[str]] = defaultdict(list)
    rev: dict[str, list[str]] = defaultdict(list)
    for k in p.constraints:
        if k.from_anchor == "END" and k.to_anchor == "START":
            fwd[k.from_task_id].append(k.to_task_id)
            rev[k.to_task_id].append(k.from_task_id)
    for vid, route in routes.items():
        ids = [a["taskId"] for a, _ in route]
        for i, tid in enumerate(ids):
            role = exams[tasks[tid].exam_def_id].flow_role
            if role == "NORMAL":
                continue
            first = role == "FIRST"
            if i != (0 if first else len(ids) - 1):
                rep.add("FIRST_LAST_ORDER", f"visit {vid} 的 {role} task 不在路徑{'首' if first else '尾'}")
            if not covers(tid, ids, fwd if first else rev):
                rep.add("FIRST_LAST_UNEXPANDED", f"visit {vid} 的 {role} task 沒有展開涵蓋所有指派的 END→START 限制")

    # ---- 目標重算 ----
    _check_objective(env, solver, asg, rep)


def covers(tid: str, ids: list[str], edges: dict[str, list[str]]) -> bool:
    seen, todo = set(), deque([tid])
    while todo:
        x = todo.popleft()
        if x not in seen:
            seen.add(x)
            todo.extend(edges.get(x, []))
    return all(i in seen for i in ids)


def recompute_components(env: Envelope, asg: dict[str, dict]) -> list[tuple[str, int, int, int]]:
    """回傳 (componentId, value, weight, weightedValue)，全部精確整數秒。"""
    p = env.payload
    prefs = {sp.preference_id: sp for sp in p.soft_preferences}
    out = []
    for comp in p.objective.components:
        if comp.component_id == "MAKESPAN":
            value = max((a["endSec"] for a in asg.values()), default=0)
        else:
            sp = prefs[comp.component_id[len("END_BY:"):]]
            value = sum(max(0, asg[t]["endSec"] - sp.target_sec) for t in sp.task_ids if t in asg)
        out.append((comp.component_id, value, comp.weight, value * comp.weight))
    return out


def _check_objective(env: Envelope, solver: dict, asg: dict[str, dict], rep: CheckReport) -> None:
    expected = recompute_components(env, asg)
    got = {c["componentId"]: c for c in solver["components"]}
    if set(got) != {e[0] for e in expected} or len(got) != len(solver["components"]):
        rep.add("OBJECTIVE_MISMATCH", "目標分量集合與輸入不一致")
        return
    total = 0
    for cid, value, weight, weighted in expected:
        g = got[cid]
        if (g["value"], g["weight"], g["weightedValue"]) != (str(value), str(weight), str(weighted)):
            rep.add("OBJECTIVE_MISMATCH", f"分量 {cid} 重算不符")
        total += weighted
    if solver["objectiveValue"] != str(total):
        rep.add("OBJECTIVE_MISMATCH", "objectiveValue 與重算總值不符")
    if solver["gapFormula"] != GAP_FORMULA:
        rep.add("OBJECTIVE_MISMATCH", "gapFormula 不支援")
    bound, gap = _dec(solver["bestBound"]), solver["relativeGap"]
    if bound is None:
        if gap is not None:
            rep.add("OBJECTIVE_MISMATCH", "沒有 bestBound 時 relativeGap 必須為 null")
        return
    obj = Decimal(total)
    if obj - bound < 0 or (solver["solveStatus"] == "OPTIMAL" and obj != bound):
        rep.add("OBJECTIVE_MISMATCH", "bestBound 與 objective 的關係不合法（MINIMIZE：bound ≤ objective；OPTIMAL 必須相等）")
    if gap is None or Decimal(gap) != Decimal(gap_string(obj, bound)):
        rep.add("OBJECTIVE_MISMATCH", "relativeGap 與公式重算不符")
