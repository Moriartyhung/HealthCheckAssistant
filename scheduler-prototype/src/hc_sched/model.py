"""建立 CP-SAT 模型（只含 HARD 限制；SOFT 偏好在 objective.py）。

時間單位：分鐘，0 = 場次開始。每個 task 一組 start/end/duration；
每個候選站點一個 optional interval，presence 布林恰好一個為真（同類擇一）。

HARD 限制：
  H1 同類多站擇一：add_exactly_one(presence)
  H2 受檢者同時只做一項，且相鄰兩項之間至少有移動時間：成對排序布林 + 冗餘 no_overlap
  H3 站點同時服務人數 ≤ 容量：capacity=1 用 no_overlap，>1 用 cumulative
  H4 首站 FIRST（櫃檯）、末站 LAST（後櫃檯）：直接的先後不等式（含移動時間）
  H5 不早於到達時間：start ≥ arrival
  H6 不超過場次：end ≤ horizon（變數值域）
未知 MRI variant 不改變任何 HARD 限制，也不會被當成 ABDOMEN。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from .domain import Problem, Task


def load_cp_model():
    """延遲匯入，未安裝 OR-Tools 時由 solve.py 回報 SOLVER_UNAVAILABLE。"""
    from ortools.sat.python import cp_model  # noqa: WPS433
    return cp_model


def negated(lit: Any) -> Any:
    """相容不同版本的布林反相 API。"""
    fn = getattr(lit, "Not", None) or getattr(lit, "negated", None)
    if fn is not None:
        return fn()
    return ~lit


@dataclass
class TaskVars:
    task: Task
    start: Any
    end: Any
    duration: Any
    interval: Any
    presence: dict[str, Any]


@dataclass
class BuiltModel:
    cp: Any
    model: Any
    problem: Problem
    tasks: dict[str, TaskVars]
    finish: dict[str, Any]           # patientId -> LAST task 的 end
    service: dict[str, Any]          # patientId -> 檢查時間總和（線性式）
    arrival: dict[str, int]
    stats: dict[str, int] = field(default_factory=dict)


def build_model(problem: Problem, cp: Any = None) -> BuiltModel:
    cp = cp or load_cp_model()
    m = cp.CpModel()
    horizon = problem.horizon_min
    travel = problem.travel

    tasks: dict[str, TaskVars] = {}
    station_intervals: dict[str, list[Any]] = {}
    arrival = {p.patient_id: problem.arrival_offset(p.patient_id) for p in problem.patients}

    for t in problem.tasks:
        arr = arrival[t.patient_id]
        s = m.new_int_var(0, horizon, f"s[{t.task_id}]")
        e = m.new_int_var(0, horizon, f"e[{t.task_id}]")             # H6
        d = m.new_int_var(t.min_duration, t.max_duration, f"d[{t.task_id}]")
        itv = m.new_interval_var(s, d, e, f"iv[{t.task_id}]")
        m.add(s >= arr)                                               # H5
        presence: dict[str, Any] = {}
        for c in t.candidates:
            x = m.new_bool_var(f"x[{t.task_id}@{c.checkpoint_code}]")
            oiv = m.new_optional_interval_var(s, c.duration_min, e, x,
                                              f"oiv[{t.task_id}@{c.checkpoint_code}]")
            presence[c.checkpoint_code] = x
            station_intervals.setdefault(c.checkpoint_code, []).append(oiv)
        m.add_exactly_one(list(presence.values()))                    # H1
        m.add(d == sum(c.duration_min * presence[c.checkpoint_code] for c in t.candidates))
        tasks[t.task_id] = TaskVars(t, s, e, d, itv, presence)

    # H3 站點容量
    for code, ivs in sorted(station_intervals.items()):
        cap = problem.checkpoints[code].capacity
        if len(ivs) <= cap:
            continue
        if cap == 1:
            m.add_no_overlap(ivs)
        else:
            m.add_cumulative(ivs, [1] * len(ivs), cap)

    # H2 / H4 受檢者流程
    finish: dict[str, Any] = {}
    service: dict[str, Any] = {}
    order_literals = 0
    for p in problem.patients:
        ts = [tasks[t.task_id] for t in problem.tasks_of(p.patient_id)]
        first = next(v for v in ts if v.task.flow_role == "FIRST")
        last = next(v for v in ts if v.task.flow_role == "LAST")
        normals = [v for v in ts if v is not first and v is not last]

        def tr(a: TaskVars, b: TaskVars) -> int:
            return travel.minutes(a.task.location_code, b.task.location_code)

        for v in normals + [last]:
            m.add(first.end + tr(first, v) <= v.start)
        for v in normals:
            m.add(v.end + tr(v, last) <= last.start)
        for i in range(len(normals)):
            for j in range(i + 1, len(normals)):
                a, b = normals[i], normals[j]
                lit = m.new_bool_var(f"before[{a.task.task_id}<{b.task.task_id}]")
                m.add(a.end + tr(a, b) <= b.start).only_enforce_if(lit)
                m.add(b.end + tr(b, a) <= a.start).only_enforce_if(negated(lit))
                order_literals += 1
        m.add_no_overlap([v.interval for v in ts])                   # 冗餘，加強傳播
        finish[p.patient_id] = last.end
        service[p.patient_id] = sum(v.duration for v in ts)

    stats = {
        "patients": len(problem.patients),
        "tasks": len(tasks),
        "candidateIntervals": sum(len(v.presence) for v in tasks.values()),
        "orderLiterals": order_literals,
        "stations": len(station_intervals),
    }
    return BuiltModel(cp, m, problem, tasks, finish, service, arrival, stats)
