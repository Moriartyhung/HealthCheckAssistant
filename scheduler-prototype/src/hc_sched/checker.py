"""獨立的排程結果驗證器（不使用 OR-Tools，不讀求解器變數）。

只信任結果中每筆指派的 patientId / examCode / checkpointCode / startMin / endMin，
其餘欄位（移動、等待、偏離）全部由輸入重新計算，用來抓出模型或擷取程式的錯誤。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Iterable

from .domain import PLAN_KIND, Problem, ResultStatus, task_id_of
from .validate import validate_input

FEASIBLE_STATUSES = (ResultStatus.OPTIMAL.value, ResultStatus.FEASIBLE.value)


@dataclass
class CheckReport:
    violations: list[dict[str, Any]] = field(default_factory=list)
    soft_deviation_min: dict[str, int] = field(default_factory=dict)
    total_travel_min: int = 0
    total_wait_min: int = 0

    @property
    def ok(self) -> bool:
        return not self.violations

    def add(self, code: str, message: str, patient_id: str | None = None, task_id: str | None = None):
        self.violations.append({"code": code, "patientId": patient_id, "taskId": task_id, "message": message})

    def to_dict(self) -> dict[str, Any]:
        return {
            "ok": self.ok,
            "violations": self.violations,
            "softDeviationMin": dict(sorted(self.soft_deviation_min.items())),
            "totalTravelMin": self.total_travel_min,
            "totalWaitMin": self.total_wait_min,
        }


def iter_assignments(schedule: dict[str, Any]) -> Iterable[dict[str, Any]]:
    for p in schedule.get("patients", []):
        for t in p.get("tasks", []):
            yield {**t, "patientId": p.get("patientId")}


def check_schedule(problem: Problem, schedule: dict[str, Any]) -> CheckReport:
    rep = CheckReport()
    horizon = problem.horizon_min
    expected = {t.task_id: t for t in problem.tasks}
    got: dict[str, dict[str, Any]] = {}

    for a in iter_assignments(schedule):
        pid, exam = a.get("patientId"), a.get("examCode")
        tid = task_id_of(str(pid), str(exam))
        if tid not in expected:
            rep.add("UNEXPECTED_ASSIGNMENT", f"輸入沒有這項需求：{tid}", pid, tid)
            continue
        if tid in got:
            rep.add("DUPLICATE_ASSIGNMENT", f"同一需求出現多次：{tid}", pid, tid)
            continue
        got[tid] = a
    for tid, t in expected.items():
        if tid not in got:
            rep.add("MISSING_ASSIGNMENT", f"需求沒有被排入：{tid}", t.patient_id, tid)

    by_patient: dict[str, list[tuple[int, int, Any]]] = {}
    by_station: dict[str, list[tuple[int, int, str]]] = {}
    for tid, a in got.items():
        t = expected[tid]
        s, e, cp = a.get("startMin"), a.get("endMin"), a.get("checkpointCode")
        if not isinstance(s, int) or not isinstance(e, int):
            rep.add("TIME_INVALID", "startMin/endMin 必須是整數", t.patient_id, tid)
            continue
        cand = {c.checkpoint_code: c for c in t.candidates}
        if cp not in cand:
            rep.add("CHECKPOINT_NOT_ALLOWED", f"{cp} 不是 {t.exam_code} 的候選站點", t.patient_id, tid)
            continue
        if e - s != cand[cp].duration_min:
            rep.add("DURATION_MISMATCH", f"{cp} 需 {cand[cp].duration_min} 分，實際 {e - s}", t.patient_id, tid)
        arr = problem.arrival_offset(t.patient_id)
        if s < arr:
            rep.add("BEFORE_ARRIVAL", f"開始 {s} 早於到達 {arr}", t.patient_id, tid)
        if s < 0 or e > horizon:
            rep.add("OUTSIDE_SESSION", f"[{s},{e}) 超出場次 [0,{horizon})", t.patient_id, tid)
        by_patient.setdefault(t.patient_id, []).append((s, e, t))
        by_station.setdefault(cp, []).append((s, e, tid))

    # 受檢者流程：不重疊、移動時間、首末站
    for pid, items in by_patient.items():
        items.sort(key=lambda x: (x[0], x[1]))
        prev = None
        cursor = problem.arrival_offset(pid)
        for s, e, t in items:
            if prev is not None:
                ps, pe, pt = prev
                need = problem.travel.minutes(pt.location_code, t.location_code)
                if s < pe:
                    rep.add("PATIENT_OVERLAP", f"{pt.exam_code} 與 {t.exam_code} 時間重疊", pid, t.task_id)
                elif s < pe + need:
                    rep.add("TRAVEL_TOO_SHORT",
                            f"{pt.location_code}→{t.location_code} 需 {need} 分，只隔 {s - pe} 分", pid, t.task_id)
                rep.total_travel_min += need
                rep.total_wait_min += max(0, s - pe - need)
            else:
                rep.total_wait_min += max(0, s - cursor)
            prev = (s, e, t)
        if len(items) == len(problem.tasks_of(pid)):
            if items[0][2].flow_role != "FIRST":
                rep.add("FIRST_NOT_FIRST", f"第一站是 {items[0][2].exam_code}，應為櫃檯", pid, items[0][2].task_id)
            if items[-1][2].flow_role != "LAST":
                rep.add("LAST_NOT_LAST", f"最後一站是 {items[-1][2].exam_code}，應為後櫃檯", pid, items[-1][2].task_id)

    # 站點容量
    for cp, items in by_station.items():
        cap = problem.checkpoints[cp].capacity
        events = sorted([(s, 1) for s, _, _ in items] + [(e, -1) for _, e, _ in items], key=lambda x: (x[0], x[1]))
        load = 0
        for time, delta in events:
            load += delta
            if load > cap:
                rep.add("CAPACITY_EXCEEDED", f"站點 {cp} 在第 {time} 分有 {load} 人，容量 {cap}")
                break

    # 軟性偏離（只回報，不是違規）
    for rule in problem.soft_rules:
        if not rule.modeled:
            continue
        target = problem.session.offset_of(rule.local_time)
        total = 0
        for tid, a in got.items():
            t = expected[tid]
            if rule.applies_to(t.exam_code, t.location_code) and isinstance(a.get("endMin"), int):
                total += max(0, a["endMin"] - target)
        rep.soft_deviation_min[rule.rule_code] = total
    return rep


def check_result(raw_input: dict[str, Any], result: dict[str, Any]) -> CheckReport:
    """給 CLI／整合測試使用：從原始輸入與結果 JSON 驗證。"""
    rep = CheckReport()
    if result.get("isOfficialSchedule") is not False or result.get("planKind") != PLAN_KIND:
        rep.add("NOT_MARKED_PROTOTYPE", "結果必須標示 isOfficialSchedule=false 與 PROTOTYPE_SYNTHETIC")
    v = validate_input(raw_input)
    status = result.get("status")
    if not v.ok:
        if status != v.status.value:
            rep.add("STATUS_MISMATCH", f"輸入驗證為 {v.status.value}，結果卻是 {status}")
        if result.get("schedule") is not None:
            rep.add("SCHEDULE_ON_INVALID_INPUT", "輸入不完整或無效時不得輸出排程")
        return rep
    if result.get("inputHash") != v.problem.input_hash:
        rep.add("INPUT_HASH_MISMATCH", "結果的 inputHash 與輸入不符")
    if status in FEASIBLE_STATUSES:
        sched = result.get("schedule")
        if not isinstance(sched, dict):
            rep.add("SCHEDULE_MISSING", f"狀態 {status} 但沒有排程")
            return rep
        inner = check_schedule(v.problem, sched)
        inner.violations[:0] = rep.violations
        return inner
    if result.get("schedule") is not None:
        rep.add("SCHEDULE_ON_NON_FEASIBLE", f"狀態 {status} 不得附排程")
    return rep
