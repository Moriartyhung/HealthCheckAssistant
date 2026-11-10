"""HealthCheckAssistant V2.1 OR-Tools 原型的領域模型。

所有時間在模型內部以「距場次開始的分鐘數」表示（0 = 場次 startLocal）。
本模組只定義資料結構與共用小工具，不做驗證；驗證集中在 validate.py。

注意：本原型只接受 dataClass=SYNTHETIC 的合成資料，輸出不是正式排程。
"""
from __future__ import annotations

import hashlib
import json
import re
from dataclasses import dataclass, field
from enum import Enum
from typing import Any, Mapping

SCHEMA_VERSION_INPUT = "hc-sched-input/0.1"
SCHEMA_VERSION_RESULT = "hc-sched-result/0.1"
DATA_CLASS_SYNTHETIC = "SYNTHETIC"
OBJECTIVE_POLICY_PROTOTYPE = "PROTOTYPE_ONLY"
PLAN_KIND = "PROTOTYPE_SYNTHETIC"
SYNTHETIC_ID_PREFIX = "SYN-"

VARIANTS = ("UNKNOWN", "GENERAL", "ABDOMEN")
FLOW_ROLES = ("FIRST", "NORMAL", "LAST")
EXAM_KINDS = ("EXAM", "SERVICE")
SOFT_RULE_KINDS = ("LOCAL_END_PREF", "PRIORITY_PREF")
MODELED_SOFT_RULE_KINDS = ("LOCAL_END_PREF",)

_TIME_RE = re.compile(r"^([01]\d|2[0-3]):([0-5]\d)$")


class ResultStatus(str, Enum):
    """結果狀態。前兩項表示未呼叫求解器。"""

    INPUT_INVALID = "INPUT_INVALID"          # 格式錯誤、重複或衝突資料
    DATA_INCOMPLETE = "DATA_INCOMPLETE"      # 缺少必要資料，不得求解
    SOLVER_UNAVAILABLE = "SOLVER_UNAVAILABLE"  # 未安裝 OR-Tools
    OPTIMAL = "OPTIMAL"
    FEASIBLE = "FEASIBLE"                    # 有可行解，但未證明最優
    INFEASIBLE = "INFEASIBLE"                # 已證明無解
    UNKNOWN = "UNKNOWN"                      # 時限內找不到解，也未證明無解
    MODEL_INVALID = "MODEL_INVALID"


class IssueCategory(str, Enum):
    INPUT_INVALID = "INPUT_INVALID"
    DATA_INCOMPLETE = "DATA_INCOMPLETE"
    WARNING = "WARNING"


@dataclass(frozen=True)
class Issue:
    code: str
    category: IssueCategory
    path: str
    message: str

    @property
    def blocking(self) -> bool:
        return self.category is not IssueCategory.WARNING

    def to_dict(self) -> dict[str, Any]:
        return {
            "code": self.code,
            "category": self.category.value,
            "blocking": self.blocking,
            "path": self.path,
            "message": self.message,
        }


@dataclass(frozen=True)
class Session:
    session_id: str
    date: str | None
    timezone: str
    start_local: str
    end_local: str

    @property
    def start_abs_min(self) -> int:
        return parse_hhmm(self.start_local)

    @property
    def horizon_min(self) -> int:
        return parse_hhmm(self.end_local) - self.start_abs_min

    def offset_of(self, hhmm: str) -> int:
        """把當地 HH:MM 轉成距場次開始的分鐘數。"""
        return parse_hhmm(hhmm) - self.start_abs_min

    def local_of(self, offset_min: int) -> str:
        return format_hhmm(self.start_abs_min + offset_min)


@dataclass(frozen=True)
class ExamDef:
    exam_code: str
    name: str
    kind: str
    flow_role: str
    fasting_preferred: bool = False
    # None = 對所有 variant 套用；"ABDOMEN" = 只對腹部 variant 套用（MRI）。
    fasting_variant: str | None = None


@dataclass(frozen=True)
class Checkpoint:
    checkpoint_code: str
    name: str
    exam_code: str
    duration_min: int
    capacity: int
    location_code: str
    source_line: int | None = None


@dataclass(frozen=True)
class Travel:
    same_location_min: int
    # (from_location, to_location) -> 分鐘；有向，不自動推對稱。
    edges: Mapping[tuple[str, str], int]

    def minutes(self, from_loc: str, to_loc: str) -> int:
        if from_loc == to_loc:
            return self.same_location_min
        return self.edges[(from_loc, to_loc)]


@dataclass(frozen=True)
class SoftRule:
    rule_code: str
    kind: str
    local_time: str | None
    location_code: str | None
    exam_codes: tuple[str, ...]

    @property
    def modeled(self) -> bool:
        return self.kind in MODELED_SOFT_RULE_KINDS

    def applies_to(self, exam_code: str, location_code: str) -> bool:
        if self.exam_codes and exam_code not in self.exam_codes:
            return False
        if self.location_code is not None and location_code != self.location_code:
            return False
        return True


@dataclass(frozen=True)
class Demand:
    exam_code: str
    variant: str = "UNKNOWN"


@dataclass(frozen=True)
class Patient:
    patient_id: str
    arrival_local: str
    demands: tuple[Demand, ...]


@dataclass(frozen=True)
class ObjectiveWeights:
    """PROTOTYPE_ONLY 權重；不是正式核定的最佳化政策。"""

    makespan: int = 1
    total_flow: int = 0
    waiting: int = 1
    soft_rules: Mapping[str, int] = field(default_factory=dict)


@dataclass(frozen=True)
class SolverParams:
    max_time_sec: float = 10.0
    num_workers: int = 8
    random_seed: int = 0
    max_deterministic_time: float | None = None


@dataclass(frozen=True)
class Task:
    """一位受檢者的一項檢查需求（同類多站共用一個 task）。"""

    task_id: str
    patient_id: str
    exam_code: str
    variant: str
    flow_role: str
    location_code: str
    candidates: tuple[Checkpoint, ...]
    fasting_preferred: bool

    @property
    def min_duration(self) -> int:
        return min(c.duration_min for c in self.candidates)

    @property
    def max_duration(self) -> int:
        return max(c.duration_min for c in self.candidates)


@dataclass(frozen=True)
class Problem:
    scenario_id: str
    input_hash: str
    session: Session
    exam_defs: Mapping[str, ExamDef]
    checkpoints: Mapping[str, Checkpoint]
    travel: Travel
    soft_rules: tuple[SoftRule, ...]
    patients: tuple[Patient, ...]
    tasks: tuple[Task, ...]
    objective: ObjectiveWeights
    solver: SolverParams

    @property
    def horizon_min(self) -> int:
        return self.session.horizon_min

    def tasks_of(self, patient_id: str) -> list[Task]:
        return [t for t in self.tasks if t.patient_id == patient_id]

    def arrival_offset(self, patient_id: str) -> int:
        for p in self.patients:
            if p.patient_id == patient_id:
                return self.session.offset_of(p.arrival_local)
        raise KeyError(patient_id)


def is_hhmm(value: Any) -> bool:
    return isinstance(value, str) and bool(_TIME_RE.match(value))


def parse_hhmm(value: str) -> int:
    m = _TIME_RE.match(value)
    if not m:
        raise ValueError(f"時間格式必須為 HH:MM：{value!r}")
    return int(m.group(1)) * 60 + int(m.group(2))


def format_hhmm(abs_min: int) -> str:
    return f"{abs_min // 60:02d}:{abs_min % 60:02d}"


def canonical_hash(obj: Any) -> str:
    """穩定的 SHA-256（排序鍵、UTF-8），供輸入／結果追溯。"""
    data = json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(data.encode("utf-8")).hexdigest()


def task_id_of(patient_id: str, exam_code: str) -> str:
    return f"{patient_id}#{exam_code}"
