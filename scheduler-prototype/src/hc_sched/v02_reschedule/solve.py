"""實驗性重新排程入口：base（v0.2 input bytes）＋ overlay → hc-reschedule-result/0.1-experimental。

流程：base 以 v0.2 validate_json＋precheck 驗證（不放寬）→ overlay 結構與一致性 → 殘餘問題與已知事實檢查
→ CP-SAT → 擷取 → 獨立 checker。結果永遠 NOT_PUBLISHED、isOfficialSchedule=false，不是 v0.2 result。

resultStatus
  OPTIMAL／FEASIBLE   checker 通過才附 assignments／preserved
  CHECK_FAILED        checker 不通過；不附排程
  INFEASIBLE          CP-SAT 證明無解（solveStatus=INFEASIBLE），或已知事實違反 HARD（solveStatus=NOT_RUN）
  UNKNOWN／MODEL_INVALID／SOLVER_UNAVAILABLE
  INPUT_INVALID／DATA_INCOMPLETE／UNSUPPORTED   base 或 overlay 不合格、業務規則未定
"""
from __future__ import annotations

from dataclasses import dataclass, field
from decimal import Decimal
from typing import Any, Callable

from hc_sched.v02.checker import GAP_FORMULA, gap_string
from hc_sched.v02.issues import ValidationStatus
from hc_sched.v02.model import ModelOptions, load_cp_model
from hc_sched.v02.solve import SolverRun, _TERMINATION, decimal_text, precheck, run_cp_sat
from hc_sched.v02.validate import validate_json

from . import checker as rc
from .contract import EXPERIMENTAL_CONTRACT, RESULT_CONTRACT, FIXED_STATES, check_consistency, parse_overlay
from .model import build, plan

_RANK = ("INPUT_INVALID", "DATA_INCOMPLETE", "UNSUPPORTED", "INFEASIBLE")


@dataclass
class Outcome:
    result: dict[str, Any]
    diagnostics: list[dict[str, Any]] = field(default_factory=list)


def _base(env, overlay, overlay_raw) -> dict[str, Any]:
    try:
        import ortools
        version = ortools.__version__
    except ImportError:
        version = "UNAVAILABLE"
    return {
        "experimentalContract": RESULT_CONTRACT,
        "inputContract": EXPERIMENTAL_CONTRACT,
        "dataClass": "SYNTHETIC",
        "baseInputHash": env.input_hash if env is not None else None,
        "overlayHash": overlay.overlay_hash if overlay is not None else None,
        "currentTimeSec": overlay.current_time if overlay is not None else
        (overlay_raw.get("currentTimeSec") if isinstance(overlay_raw, dict) else None),
        "resultStatus": None,
        "solver": {"engine": "CP-SAT", "engineVersion": version, "solveStatus": "NOT_RUN",
                   "terminationReason": "NOT_STARTED", "objectiveValue": None, "bestBound": None,
                   "relativeGap": None, "gapFormula": GAP_FORMULA, "components": [], "wallTimeSec": None},
        "preserved": [], "assignments": [], "omissions": [], "droppedConstraints": [],
        "stability": None,
        "pythonCheck": {"status": "NOT_RUN", "violations": []},
        "issues": [],
        "publishStatus": "NOT_PUBLISHED",
        "isOfficialSchedule": False,
    }


def _status_from(issues) -> str | None:
    cats = {i.category for i in issues}
    return next((c for c in _RANK if c in cats), None)


def reschedule(base_bytes: bytes, overlay_obj: Any, *, cp_loader: Callable[[], Any] = load_cp_model,
               runner: Callable[[Any, Any], SolverRun] = run_cp_sat, options: ModelOptions | None = None,
               tamper: Callable[[dict[str, Any]], None] | None = None) -> Outcome:
    diags: list[dict[str, Any]] = []
    rep = validate_json(base_bytes)
    env = rep.envelope
    ov, ov_issues = parse_overlay(overlay_obj)
    r = _base(env, ov, overlay_obj)
    if env is None or rep.status is not ValidationStatus.VALID:
        r["resultStatus"] = "INPUT_INVALID" if env is None else {
            ValidationStatus.INPUT_INVALID: "INPUT_INVALID", ValidationStatus.DATA_INCOMPLETE: "DATA_INCOMPLETE",
            ValidationStatus.INFEASIBLE_PREPROCESS: "INFEASIBLE"}[rep.status]
        r["issues"] = [{"category": "BASE", "code": i.code, "path": i.path} for i in rep.issues if i.blocking][:50]
        return Outcome(r, diags)
    pre = precheck(env)
    issues = [*ov_issues]
    if pre:
        r["resultStatus"] = "INPUT_INVALID"
        r["issues"] = [{"category": "BASE", "code": i.code, "path": i.path} for i in pre]
        return Outcome(r, diags)
    if ov is not None:
        issues += check_consistency(env, ov)
    status = _status_from(issues)
    if status is None and ov is not None:
        pl = plan(env, ov)
        issues += pl.issues
        status = _status_from(issues)
    r["issues"] = [i.to_dict() for i in issues][:100]
    if status is not None:
        r["resultStatus"] = status
        return Outcome(r, diags)

    try:
        cp = cp_loader()
    except ImportError:
        r["resultStatus"] = "SOLVER_UNAVAILABLE"
        return Outcome(r, diags)
    built = build(pl, cp, options)
    diags.append({"stage": "model", "code": "MODEL_BUILT", "stats": built.bm.stats})
    run = runner(cp, built.bm)
    if run.status_name not in _TERMINATION:
        raise RuntimeError(f"未知的 CP-SAT 狀態 {run.status_name!r}")
    sv = r["solver"]
    sv["solveStatus"], sv["terminationReason"] = run.status_name, _TERMINATION[run.status_name]
    sv["wallTimeSec"] = decimal_text(run.wall_time)
    r["droppedConstraints"] = sorted(pl.dropped, key=lambda d: d["constraintId"])
    if run.status_name not in ("OPTIMAL", "FEASIBLE"):
        r["resultStatus"] = run.status_name
        return Outcome(r, diags)

    # ---- 擷取（只在這裡讀模型變數）----
    asg = []
    for tid, tv in built.bm.tasks.items():
        chosen = [cid for cid, x in tv.presence.items() if run.value(x) == 1]
        c = tv.candidates[chosen[0]]
        asg.append({"taskId": tid, "state": ov.states[tid].state, "visitId": c.visit_id, "candidateId": c.candidate_id,
                    "offeringId": c.offering_id, "checkpointId": c.checkpoint_id, "locationId": c.location_id,
                    "orderNo": None, "startSec": run.value(tv.start), "endSec": run.value(tv.end)})
    by_visit: dict[str, list] = {}
    for a in asg:
        by_visit.setdefault(a["visitId"], []).append(a)
    for items in by_visit.values():
        items.sort(key=lambda a: (a["startSec"], a["endSec"]))
        for i, a in enumerate(items, start=1):
            a["orderNo"] = str(i)
    asg.sort(key=lambda a: (a["visitId"], int(a["orderNo"])))
    facts = rc.fixed_facts(env, ov)
    preserved = [{k: f[k] for k in ("taskId", "state", "offeringId", "checkpointId", "locationId", "startSec", "endSec")}
                 for _, f in sorted(facts.items())]
    omissions = [{"taskId": t.task_id, "reason": f"OPTIONAL_{t.selection_decision}"}
                 for t in env.payload.tasks if not t.selected]
    omissions += [{"taskId": s.task_id, "reason": "CANCELLED"} for s in ov.in_state("CANCELLED")]
    r.update(assignments=asg, preserved=preserved, omissions=sorted(omissions, key=lambda o: int(o["taskId"])))

    whole = {**{a["taskId"]: a for a in asg}, **facts}
    exact = rc.recompute(env, ov, whole)
    total = sum(wv for *_, wv in exact)
    sv["components"] = [{"componentId": c, "value": str(v), "weight": str(w), "weightedValue": str(wv)}
                        for c, v, w, wv in exact]
    sv["objectiveValue"] = str(total)
    r["stability"] = rc.stability(ov, {t: a for t, a in whole.items()
                                       if t in ov.states and ov.states[t].state == "PENDING"})
    objective_error = False
    if run.objective_value is not None:
        solver_obj = Decimal(repr(run.objective_value))
        if solver_obj != total:
            slack = solver_obj > total and run.status_name == "FEASIBLE"
            objective_error = not slack
            diags.append({"stage": "objective", "code": "SOLVER_OBJECTIVE_SLACK" if slack else "SOLVER_OBJECTIVE_DIFFERS",
                          "solverObjective": decimal_text(solver_obj), "recomputed": str(total)})
    if run.best_bound is not None:
        bound = Decimal(repr(run.best_bound))
        sv["bestBound"] = decimal_text(bound)
        sv["relativeGap"] = gap_string(Decimal(total), bound)
    r["resultStatus"] = run.status_name
    if tamper is not None:
        tamper(r)
    report = rc.check(env, ov, r)
    if objective_error:
        report.add("OBJECTIVE_MISMATCH", "CP-SAT 回報的目標值低於重算值，或 OPTIMAL 時不一致")
    r["pythonCheck"] = {"status": "PASSED" if report.passed else "FAILED", "violations": report.codes()}
    diags += [{"stage": "checker", **v} for v in report.violations]
    if not report.passed:
        r.update(resultStatus="CHECK_FAILED", assignments=[], preserved=[], stability=None)
    return Outcome(r, diags)


__all__ = ["reschedule", "Outcome", "FIXED_STATES"]
