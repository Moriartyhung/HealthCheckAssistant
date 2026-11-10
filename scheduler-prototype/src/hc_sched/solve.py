"""求解入口：驗證 → 建模 → CP-SAT → 結構化結果 → checker 複驗。

輸入不完整（DATA_INCOMPLETE）或無效（INPUT_INVALID）時不呼叫求解器。
INFEASIBLE / UNKNOWN / MODEL_INVALID 時 schedule 一律為 null，不輸出任何偽造排程。
"""
from __future__ import annotations

import time
from typing import Any, Callable

from .checker import check_schedule
from .domain import (
    OBJECTIVE_POLICY_PROTOTYPE, PLAN_KIND, SCHEMA_VERSION_RESULT, Problem, ResultStatus,
)
from .model import BuiltModel, build_model, load_cp_model
from .objective import build_objective
from .validate import validate_input

DISCLAIMER = ("原型輸出：僅使用合成資料與合成假設（容量 1、移動時間、08:00–17:00 等），"
              "權重為 PROTOTYPE_ONLY；不是正式排程，不得用於真實受檢者。")

_STATUS_BY_NAME = {
    "OPTIMAL": ResultStatus.OPTIMAL,
    "FEASIBLE": ResultStatus.FEASIBLE,
    "INFEASIBLE": ResultStatus.INFEASIBLE,
    "MODEL_INVALID": ResultStatus.MODEL_INVALID,
    "UNKNOWN": ResultStatus.UNKNOWN,
}


def _attr(obj: Any, *names: str) -> Any:
    """相容 property／method 兩種 API。"""
    for n in names:
        if hasattr(obj, n):
            v = getattr(obj, n)
            return v() if callable(v) else v
    return None


def _value(solver: Any, expr: Any) -> int:
    if isinstance(expr, int):
        return expr
    return int(solver.value(expr))


def _base(raw: Any, issues: list[dict[str, Any]]) -> dict[str, Any]:
    return {
        "schemaVersion": SCHEMA_VERSION_RESULT,
        "planKind": PLAN_KIND,
        "isOfficialSchedule": False,
        "disclaimer": DISCLAIMER,
        "scenarioId": raw.get("scenarioId") if isinstance(raw, dict) else None,
        "inputHash": None,
        "status": None,
        "issues": issues,
        "solver": None,
        "objective": None,
        "schedule": None,
        "metrics": None,
        "checker": None,
        "timing": {},
    }


def solve(raw: dict[str, Any], *, cp_loader: Callable[[], Any] = load_cp_model) -> dict[str, Any]:
    t0 = time.perf_counter()
    rep = validate_input(raw)
    res = _base(raw, [i.to_dict() for i in rep.issues])
    res["timing"]["validateSec"] = round(time.perf_counter() - t0, 4)
    if not rep.ok:
        res["status"] = rep.status.value
        return res
    problem = rep.problem
    res["inputHash"] = problem.input_hash

    try:
        cp = cp_loader()
    except ImportError as exc:
        res["status"] = ResultStatus.SOLVER_UNAVAILABLE.value
        res["issues"].append({"code": "ORTOOLS_NOT_INSTALLED", "category": "WARNING", "blocking": True,
                              "path": "solver", "message": f"無法匯入 OR-Tools：{exc}"})
        return res

    t1 = time.perf_counter()
    bm = build_model(problem, cp)
    comps = build_objective(bm)
    res["timing"]["buildSec"] = round(time.perf_counter() - t1, 4)

    solver = cp.CpSolver()
    prm = solver.parameters
    prm.max_time_in_seconds = problem.solver.max_time_sec
    prm.num_workers = problem.solver.num_workers
    prm.random_seed = problem.solver.random_seed
    if problem.solver.max_deterministic_time is not None:
        prm.max_deterministic_time = problem.solver.max_deterministic_time

    t2 = time.perf_counter()
    code = solver.solve(bm.model)
    res["timing"]["solveSec"] = round(time.perf_counter() - t2, 4)
    name = str(solver.status_name(code))
    status = _STATUS_BY_NAME.get(name, ResultStatus.UNKNOWN)
    res["status"] = status.value

    try:
        import ortools
        ortools_version = getattr(ortools, "__version__", "unknown")
    except ImportError:  # 測試用的替代 loader
        ortools_version = "unknown"
    has_solution = status in (ResultStatus.OPTIMAL, ResultStatus.FEASIBLE)
    res["solver"] = {
        "engine": "OR-Tools CP-SAT",
        "ortoolsVersion": ortools_version,
        "statusName": name,
        "wallTimeSec": _attr(solver, "wall_time", "WallTime"),
        "objectiveValue": _attr(solver, "objective_value", "ObjectiveValue") if has_solution else None,
        "bestObjectiveBound": _attr(solver, "best_objective_bound", "BestObjectiveBound") if has_solution else None,
        "params": {
            "maxTimeSec": problem.solver.max_time_sec,
            "numWorkers": problem.solver.num_workers,
            "randomSeed": problem.solver.random_seed,
            "maxDeterministicTime": problem.solver.max_deterministic_time,
        },
        "modelStats": bm.stats,
    }
    if status is ResultStatus.MODEL_INVALID:
        msg = _attr(bm.model, "validate", "Validate")
        res["issues"].append({"code": "MODEL_INVALID", "category": "INPUT_INVALID", "blocking": True,
                              "path": "model", "message": str(msg)})
    if status is ResultStatus.INFEASIBLE:
        res["issues"].append({"code": "NO_FEASIBLE_SCHEDULE", "category": "WARNING", "blocking": True,
                              "path": "model", "message": "在合成假設與 HARD 限制下已證明無解；未產生排程"})
    if status is ResultStatus.UNKNOWN:
        res["issues"].append({"code": "SOLVER_TIME_LIMIT", "category": "WARNING", "blocking": True,
                              "path": "solver", "message": "時限內未找到可行解，也未證明無解；未產生排程"})
    if not has_solution:
        res["timing"]["totalSec"] = round(time.perf_counter() - t0, 4)
        return res

    res["objective"] = {
        "policy": OBJECTIVE_POLICY_PROTOTYPE,
        "note": "權重僅供原型比較，不是正式核定的最佳化政策",
        "components": [
            {"name": c.name, "weight": c.weight, "value": _value(solver, c.expr),
             "weighted": c.weight * _value(solver, c.expr)}
            for c in comps
        ],
    }
    schedule = extract_schedule(problem, bm, solver)
    res["schedule"] = schedule
    chk = check_schedule(problem, schedule)
    res["checker"] = chk.to_dict()
    res["metrics"] = {
        "patients": len(problem.patients),
        "tasks": len(problem.tasks),
        "makespanMin": max(p["finishMin"] for p in schedule["patients"]),
        "makespanLocal": problem.session.local_of(max(p["finishMin"] for p in schedule["patients"])),
        "totalFlowMin": sum(p["flowMin"] for p in schedule["patients"]),
        "totalWaitMin": sum(p["waitMin"] for p in schedule["patients"]),
        "totalTravelMin": sum(p["travelMin"] for p in schedule["patients"]),
        "softDeviationMin": chk.soft_deviation_min,
    }
    res["timing"]["totalSec"] = round(time.perf_counter() - t0, 4)
    return res


def extract_schedule(problem: Problem, bm: BuiltModel, solver: Any) -> dict[str, Any]:
    session = problem.session
    modeled = [r for r in problem.soft_rules if r.modeled]
    patients_out = []
    for p in problem.patients:
        rows = []
        for t in problem.tasks_of(p.patient_id):
            tv = bm.tasks[t.task_id]
            chosen = [c for c, x in tv.presence.items() if int(solver.value(x)) == 1]
            rows.append((int(solver.value(tv.start)), int(solver.value(tv.end)), t, chosen))
        rows.sort(key=lambda r: (r[0], r[1]))
        arr = bm.arrival[p.patient_id]
        prev_end, prev_loc = arr, None
        tasks_out, travel_sum, wait_sum, service = [], 0, 0, 0
        for order, (s, e, t, chosen) in enumerate(rows, start=1):
            travel = 0 if prev_loc is None else problem.travel.minutes(prev_loc, t.location_code)
            wait = s - prev_end - travel
            dev = {r.rule_code: max(0, e - session.offset_of(r.local_time))
                   for r in modeled if r.applies_to(t.exam_code, t.location_code)}
            tasks_out.append({
                "orderNo": order,
                "taskId": t.task_id,
                "examCode": t.exam_code,
                "examName": problem.exam_defs[t.exam_code].name,
                "flowRole": t.flow_role,
                "variant": t.variant,
                "checkpointCode": chosen[0] if len(chosen) == 1 else None,
                "checkpointName": problem.checkpoints[chosen[0]].name if len(chosen) == 1 else None,
                "locationCode": t.location_code,
                "startMin": s,
                "endMin": e,
                "startLocal": session.local_of(s),
                "endLocal": session.local_of(e),
                "durationMin": e - s,
                "travelBeforeMin": travel,
                "waitBeforeMin": wait,
                "fastingPreferred": t.fasting_preferred,
                "softDeviationMin": dev,
            })
            travel_sum += travel
            wait_sum += max(0, wait)
            service += e - s
            prev_end, prev_loc = e, t.location_code
        finish = rows[-1][1]
        patients_out.append({
            "patientId": p.patient_id,
            "arrivalLocal": p.arrival_local,
            "arrivalMin": arr,
            "finishMin": finish,
            "finishLocal": session.local_of(finish),
            "flowMin": finish - arr,
            "serviceMin": service,
            "travelMin": travel_sum,
            "waitMin": wait_sum,
            "tasks": tasks_out,
        })
    return {
        "timeUnit": "MINUTE_FROM_SESSION_START",
        "sessionId": session.session_id,
        "sessionDate": session.date,
        "timezone": session.timezone,
        "sessionStartLocal": session.start_local,
        "sessionEndLocal": session.end_local,
        "patients": patients_out,
    }
