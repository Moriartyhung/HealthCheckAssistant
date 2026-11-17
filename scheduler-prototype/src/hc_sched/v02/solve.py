"""v0.2 求解入口：input bytes → 驗證 → 求解前能力檢查 → CP-SAT → 擷取 → 獨立 checker → result JSON。

result 依共用 schema/result.schema.json（stage1 子集）：failure 一律 null、issues 與 pythonCheck.violations
一律 []、terminationEvidence 一律 null；詳細問題代碼只放在 diagnostics（由 CLI 寫到 stderr）。

狀態（28 §7）
  OPTIMAL／FEASIBLE   checker 通過才附 assignments；acceptanceStatus=PENDING_JAVA_VALIDATION
  CHECK_FAILED        保留原始 solveStatus，assignments=[]，pythonCheck=FAILED，acceptanceStatus=REJECTED
  INFEASIBLE          CP-SAT 證明無解；或 validate 前處理 HARD_WINDOW_EMPTY（solveStatus=NOT_RUN）
  UNKNOWN             terminationReason=UNSPECIFIED（CP-SAT 沒有可靠停止原因，不推定 TIME_LIMIT）
  MODEL_INVALID       terminationReason=MODEL_REJECTED
  INPUT_INVALID／DATA_INCOMPLETE／SOLVER_UNAVAILABLE   solveStatus=NOT_RUN、terminationReason=NOT_STARTED
publishStatus 永遠 NOT_PUBLISHED、isOfficialSchedule 永遠 false、javaValidation 永遠 NOT_RUN。
"""
from __future__ import annotations

import time
from dataclasses import dataclass, field
from decimal import Decimal
from typing import Any, Callable

from . import CONTRACT_VERSION, HASH_PROFILE, canonical
from .checker import GAP_FORMULA, check_result, covers, gap_string, recompute_components
from .domain import Envelope
from .issues import Category, Issue, ValidationStatus
from .hint import apply_hint, greedy_schedule
from .model import BuiltModel, ModelOptions, build_model, choose_scale, load_cp_model
from .objective import ObjectiveOverflow, build_objective
from .validate import SyntheticSelectionEvidence, validate_json

EXIT_OK = 0             # 產生完整 result（不代表 Java 驗收通過）
EXIT_INTERNAL = 1       # 程序異常，stdout 不輸出
EXIT_UNBINDABLE = 2     # 輸入無法綁定成 result（無法解析或缺 envelope／run），stdout 不輸出

_STATUS_FROM_VALIDATION = {
    ValidationStatus.INPUT_INVALID: "INPUT_INVALID",
    ValidationStatus.DATA_INCOMPLETE: "DATA_INCOMPLETE",
    ValidationStatus.INFEASIBLE_PREPROCESS: "INFEASIBLE",
}
_TERMINATION = {
    "OPTIMAL": "PROVEN_OPTIMAL",
    "INFEASIBLE": "PROVEN_INFEASIBLE",
    "MODEL_INVALID": "MODEL_REJECTED",
    "FEASIBLE": "UNSPECIFIED",
    "UNKNOWN": "UNSPECIFIED",
}


@dataclass
class SolveOutcome:
    result: dict[str, Any] | None
    exit_code: int
    diagnostics: list[dict[str, Any]] = field(default_factory=list)


@dataclass(frozen=True)
class SolveStrategy:
    """不改模型限制與目標的求解策略（預設全部關閉＝與 9ca1866 相同）。

    greedy_hint  以 hint.greedy_schedule 的完整排程作為 CP-SAT solution hint；
                 只影響搜尋起點，bestBound 與狀態仍完全由 CP-SAT 證明，結果仍經獨立 checker。
    """
    greedy_hint: bool = False


@dataclass
class SolverRun:
    """CP-SAT 的原始回覆（擷取後不再讀取模型變數）。"""
    status_name: str
    value: Callable[[Any], int] | None
    objective_value: float | None
    best_bound: float | None
    wall_time: float | None
    deterministic_time: float | None


def run_cp_sat(cp: Any, bm: BuiltModel) -> SolverRun:
    lim = bm.env.payload.run.solver_limits
    solver = cp.CpSolver()
    prm = solver.parameters
    prm.max_time_in_seconds = float(lim.wall_time_sec)
    prm.num_workers = lim.num_workers
    prm.random_seed = lim.random_seed
    prm.log_search_progress = False           # stdout 只能有 result JSON
    if lim.max_deterministic_time is not None:
        prm.max_deterministic_time = float(Decimal(lim.max_deterministic_time))
    code = solver.solve(bm.model)
    name = str(solver.status_name(code))
    has = name in ("OPTIMAL", "FEASIBLE")
    det = None
    resp = getattr(solver, "response_proto", None)
    resp = resp() if callable(resp) else resp
    if resp is not None and hasattr(resp, "deterministic_time"):
        det = float(resp.deterministic_time)
    return SolverRun(
        status_name=name,
        value=(lambda x: int(solver.value(x))) if has else None,
        objective_value=float(_attr(solver, "objective_value", "ObjectiveValue")) if has else None,
        best_bound=float(_attr(solver, "best_objective_bound", "BestObjectiveBound")) if has else None,
        wall_time=_float_or_none(_attr(solver, "wall_time", "WallTime")),
        deterministic_time=det,
    )


def _attr(obj: Any, *names: str) -> Any:
    for n in names:
        if hasattr(obj, n):
            v = getattr(obj, n)
            return v() if callable(v) else v
    return None


def _float_or_none(v: Any) -> float | None:
    return None if v is None else float(v)


def decimal_text(x: float | int | Decimal | None) -> str | None:
    """非負十進位字串（不用科學記號），保留 float 的精確 shortest repr，不額外捨入。"""
    if x is None:
        return None
    d = x if isinstance(x, Decimal) else Decimal(repr(x)) if isinstance(x, float) else Decimal(x)
    if d == d.to_integral_value():
        return str(int(d))
    return format(d.normalize(), "f")


# --------------------------------------------------------------------------- result 組裝

def _base_result(env: Envelope) -> dict[str, Any]:
    p = env.payload
    raw_payload = env.raw["payload"]
    return {
        "contractVersion": CONTRACT_VERSION,
        "correlationId": env.correlation_id,
        "snapshotId": env.snapshot_id,
        "inputHash": env.input_hash,
        "run": {
            "sessionId": p.run.session_id,
            "rulesetId": p.run.ruleset_id,
            "runId": p.run.run_id,
            "calRev": p.calendar.cal_rev,
            "baseStateRev": p.session.state_rev,
            "baseRevisionHash": canonical.base_revision_hash(raw_payload["revisionVector"]),
            "parentRunId": p.run.parent_run_id,
        },
        "resultStatus": None,
        "solver": {
            "solveStatus": "NOT_RUN",
            "terminationReason": "NOT_STARTED",
            "engine": "CP-SAT",
            "engineVersion": _ortools_version(),
            "objectiveValue": None,
            "bestBound": None,
            "relativeGap": None,
            "gapFormula": GAP_FORMULA,
            "components": [],
            "diagnostics": {
                "wallTimeSec": None,
                "deterministicTime": None,
                "limits": raw_payload["run"]["solverLimits"],
                "terminationEvidence": None,
            },
        },
        "pythonCheck": {"status": "NOT_RUN", "violations": []},
        "javaValidation": {"status": "NOT_RUN"},
        "acceptanceStatus": "PENDING_JAVA_VALIDATION",
        "publishStatus": "NOT_PUBLISHED",
        "assignments": [],
        "omissions": [{"taskId": t.task_id, "reason": f"OPTIONAL_{t.selection_decision}"}
                      for t in p.tasks if not t.selected],
        "failure": None,
        "issues": [],
        "isOfficialSchedule": False,
        "hashProfile": HASH_PROFILE,
        "snapshotHash": env.snapshot_hash,
    }


def _ortools_version() -> str:
    try:
        import ortools
        return str(getattr(ortools, "__version__", "unknown"))
    except ImportError:
        return "UNAVAILABLE"


# --------------------------------------------------------------------------- 求解前能力檢查

def precheck(env: Envelope) -> list[Issue]:
    """validate 之外、求解器能力與 Java 獨立驗收界線的對齊（拒絕，不忽略）。"""
    p = env.payload
    out: list[Issue] = []
    exams = {e.exam_def_id: e for e in p.exams}
    for i, v in enumerate(p.visits):
        if v.status != "PLANNED":
            out.append(Issue("VISIT_STATUS_UNSUPPORTED", Category.INPUT_INVALID, f"$.payload.visits[{i}].status",
                             "INITIAL_PENDING_ONLY 求解只接受 PLANNED Visit（與 Java 驗收界線一致）",
                             _unsupported()))
    selected = p.selected_tasks()
    for t in selected:
        e = exams[t.exam_def_id]
        if e.fasting_mode != "NONE" or e.min_fast_sec is not None:
            out.append(Issue("FASTING_RULE_UNSUPPORTED", Category.INPUT_INVALID, "$.payload.exams",
                             f"task {t.task_id} 的 exam 需要空腹規則；模型尚未支援，不得忽略", _unsupported()))
    if not p.objective.components:
        out.append(Issue("OBJECTIVE_EMPTY", Category.INPUT_INVALID, "$.payload.objective.components",
                         "沒有目標分量", _unsupported()))
    for sp in p.soft_preferences:
        if len(set(sp.task_ids)) != len(sp.task_ids):
            out.append(Issue("SOFT_PREFERENCE_DUPLICATE_TASK", Category.INPUT_INVALID,
                             f"$.payload.softPreferences[{sp.preference_id}]", "END_BY taskIds 重複", _unsupported()))
    # FIRST／LAST 必須由 Java 展開為 END→START PRECEDENCE，涵蓋同 Visit 所有 SELECTED task
    fwd: dict[str, list[str]] = {}
    rev: dict[str, list[str]] = {}
    for k in p.constraints:
        if k.from_anchor == "END" and k.to_anchor == "START":
            fwd.setdefault(k.from_task_id, []).append(k.to_task_id)
            rev.setdefault(k.to_task_id, []).append(k.from_task_id)
    for t in selected:
        role = exams[t.exam_def_id].flow_role
        if role == "NORMAL":
            continue
        ids = [x.task_id for x in selected if x.visit_id == t.visit_id]
        if not covers(t.task_id, ids, fwd if role == "FIRST" else rev):
            out.append(Issue("FIRST_LAST_UNEXPANDED", Category.INPUT_INVALID, "$.payload.constraints",
                             f"task {t.task_id}（{role}）沒有展開成涵蓋同 Visit 所有 task 的 PRECEDENCE"))
    return out


def _unsupported():
    from .issues import FailureCode
    return FailureCode.UNSUPPORTED_CAPABILITY


# --------------------------------------------------------------------------- 主流程

def _component_evidence(run: SolverRun, comps: list, exact: list, g: int) -> dict[str, Any]:
    """逐分量比較 CP-SAT 解中的目標變數值與依指派精確重算的值。

    evaluated=True 且 mismatches=[] 代表回傳解的每個目標變數都已精確等於重算值，差異只在 CP-SAT 的
    objective_value（presolve 空間的放鬆目標）；evaluated=False 代表 runner 無法對運算式取值。"""
    exact_by = {cid: v for cid, v, *_ in exact}
    mismatches = []
    for c in comps:
        try:
            model_value = int(c.expr) if isinstance(c.expr, int) else int(run.value(c.expr))
        except Exception:  # noqa: BLE001 — 替身 runner 可能無法對運算式取值
            return {"evaluated": False, "mismatches": []}
        if model_value * g != exact_by[c.component_id]:
            mismatches.append({"componentId": c.component_id, "solverValue": str(model_value * g),
                               "recomputed": str(exact_by[c.component_id])})
    return {"evaluated": True, "mismatches": mismatches}


def solve_bytes(data: bytes, *, selection_evidence: SyntheticSelectionEvidence | None = None,
                cp_loader: Callable[[], Any] = load_cp_model, scale_mode: str = "gcd",
                runner: Callable[[Any, BuiltModel], SolverRun] = run_cp_sat,
                tamper: Callable[[dict[str, Any]], None] | None = None,
                model_options: ModelOptions | None = None,
                strategy: SolveStrategy | None = None) -> SolveOutcome:
    """tamper 只供測試故障注入：在 checker 之前改動擷取的結果，用來證明 checker 失敗時不會回傳可接受排程。"""
    diags: list[dict[str, Any]] = []
    rep = validate_json(data, selection_evidence=selection_evidence)
    diags += [{"stage": "validate", **i.to_dict()} for i in rep.issues]
    env = rep.envelope
    if env is None:
        return SolveOutcome(None, EXIT_UNBINDABLE, diags)
    result = _base_result(env)
    if rep.status is not ValidationStatus.VALID:
        result["resultStatus"] = _STATUS_FROM_VALIDATION[rep.status]
        return SolveOutcome(result, EXIT_OK, diags)

    pre = precheck(env)
    diags += [{"stage": "precheck", **i.to_dict()} for i in pre]
    if pre:
        result["resultStatus"] = "INPUT_INVALID"
        return SolveOutcome(result, EXIT_OK, diags)

    try:
        cp = cp_loader()
    except ImportError as exc:
        diags.append({"stage": "solver", "code": "ORTOOLS_NOT_INSTALLED", "message": type(exc).__name__})
        result["resultStatus"] = "SOLVER_UNAVAILABLE"
        result["solver"]["engineVersion"] = "UNAVAILABLE"
        return SolveOutcome(result, EXIT_OK, diags)

    scale = choose_scale(env, scale_mode)
    t0 = time.perf_counter()
    bm = build_model(env, cp, scale, model_options)
    try:
        comps = build_objective(bm)
    except ObjectiveOverflow as exc:
        diags.append({"stage": "objective", "code": "OBJECTIVE_OVERFLOW_RISK", "message": str(exc)})
        result["resultStatus"] = "INPUT_INVALID"
        return SolveOutcome(result, EXIT_OK, diags)
    diags.append({"stage": "model", "code": "MODEL_BUILT", "stats": bm.stats,
                  "buildSec": round(time.perf_counter() - t0, 6)})
    if (strategy or SolveStrategy()).greedy_hint:
        t1 = time.perf_counter()
        sched = greedy_schedule(env)
        hinted = apply_hint(bm, comps, sched)
        greedy_obj = None
        if not sched.unplaced:
            asg = {tid: {"endSec": sched.end(tid)} for tid in sched.start}
            greedy_obj = str(sum(w for *_, w in recompute_components(env, asg)))
        diags.append({"stage": "strategy", "code": "GREEDY_HINT", "hintedVariables": hinted,
                      "unplacedTasks": len(sched.unplaced), "greedyObjective": greedy_obj,
                      "hintSec": round(time.perf_counter() - t1, 6)})

    run = runner(cp, bm)
    if run.status_name not in _TERMINATION:
        raise RuntimeError(f"未知的 CP-SAT 狀態 {run.status_name!r}")      # 不悄悄映射成 UNKNOWN
    sv = result["solver"]
    sv["solveStatus"] = run.status_name
    sv["terminationReason"] = _TERMINATION[run.status_name]
    sv["diagnostics"]["wallTimeSec"] = decimal_text(run.wall_time)
    sv["diagnostics"]["deterministicTime"] = decimal_text(run.deterministic_time)
    if run.status_name == "MODEL_INVALID":
        diags.append({"stage": "solver", "code": "MODEL_INVALID",
                      "message": str(_attr(bm.model, "validate", "Validate"))})
    if run.status_name not in ("OPTIMAL", "FEASIBLE"):
        result["resultStatus"] = run.status_name
        return SolveOutcome(result, EXIT_OK, diags)

    # ---- 擷取（之後不再讀取模型變數） ----
    g = scale.unit
    assignments = []
    for tid, tv in bm.tasks.items():
        chosen = [cid for cid, x in tv.presence.items() if run.value(x) == 1]
        c = tv.candidates[chosen[0]]
        assignments.append({
            "runId": c.run_id, "taskId": tid, "visitId": c.visit_id, "candidateId": c.candidate_id,
            "offeringId": c.offering_id, "checkpointId": c.checkpoint_id, "locationId": c.location_id,
            "orderNo": None, "startSec": scale.to_wire(run.value(tv.start)),
            "endSec": scale.to_wire(run.value(tv.end)),
        })
        if len(chosen) != 1:
            diags.append({"stage": "extract", "code": "CANDIDATE_CHOICE_NOT_UNIQUE", "taskId": tid})
    by_visit: dict[str, list[dict]] = {}
    for a in assignments:
        by_visit.setdefault(a["visitId"], []).append(a)
    for items in by_visit.values():
        items.sort(key=lambda a: (a["startSec"], a["endSec"]))
        for i, a in enumerate(items, start=1):
            a["orderNo"] = str(i)
    assignments.sort(key=lambda a: (a["visitId"], int(a["orderNo"])))

    asg = {a["taskId"]: a for a in assignments}
    exact = recompute_components(env, asg)
    total = sum(w for *_, w in exact)
    sv["components"] = [{"componentId": cid, "value": str(v), "weight": str(w), "weightedValue": str(wv)}
                        for cid, v, w, wv in exact]
    sv["objectiveValue"] = str(total)
    # CP-SAT 回報值與「依指派精確重算」的比較：
    #   相等                 正常
    #   回報 > 重算且 FEASIBLE  presolve 可能把只出現在目標的 max 等式放鬆為 ≥，回報值帶 slack；
    #                         指派本身有效，objectiveValue 一律用重算值，只記診斷（benchmark N=20 none 實測 +1 秒）
    #   回報 < 重算，或 OPTIMAL 時不相等  模型低估目標或狀態矛盾 → 不可接受
    solver_obj = Decimal(repr(run.objective_value)) * g if run.objective_value is not None else None
    objective_error = False
    if solver_obj is not None and solver_obj != total:
        slack = solver_obj > total and run.status_name == "FEASIBLE"
        objective_error = not slack
        diags.append({"stage": "objective", "code": "SOLVER_OBJECTIVE_SLACK" if slack else "SOLVER_OBJECTIVE_DIFFERS",
                      "solverObjective": decimal_text(solver_obj), "recomputed": str(total),
                      "componentEvidence": _component_evidence(run, comps, exact, g)})
    if run.best_bound is not None:
        bound = Decimal(repr(run.best_bound)) * g
        sv["bestBound"] = decimal_text(bound)
        sv["relativeGap"] = gap_string(Decimal(total), bound)
    result["assignments"] = assignments
    result["resultStatus"] = run.status_name

    if tamper is not None:
        tamper(result)
    report = check_result(env, result)
    if objective_error:
        report.add("OBJECTIVE_MISMATCH", "CP-SAT 回報的目標值低於重算值，或 OPTIMAL 時不一致")
    diags += [{"stage": "checker", **v} for v in report.violations]
    if report.passed:
        result["pythonCheck"]["status"] = "PASSED"
        return SolveOutcome(result, EXIT_OK, diags)
    result["resultStatus"] = "CHECK_FAILED"
    result["pythonCheck"]["status"] = "FAILED"
    result["acceptanceStatus"] = "REJECTED"
    result["assignments"] = []
    return SolveOutcome(result, EXIT_OK, diags)
