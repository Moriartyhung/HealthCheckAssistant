"""v0.2 驗證問題與狀態代碼。

category 對應 28 §7 的 resultStatus 層：INPUT_INVALID／DATA_INCOMPLETE；
WARNING 一律 blocking=False（不再出現 WARNING 卻阻擋的情況）。
failureCode 對應 28 §7 的 failure.code（UNSUPPORTED_CONTRACT／UNSUPPORTED_CAPABILITY）。
訊息只描述欄位與規則，不回傳輸入的病人值。
"""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import Any


class Category(str, Enum):
    INPUT_INVALID = "INPUT_INVALID"
    DATA_INCOMPLETE = "DATA_INCOMPLETE"
    # 已知 HARD 事實在前處理即證明無解（HARD_WINDOW_EMPTY）；阻擋，但不是資料錯誤或缺件
    INFEASIBLE = "INFEASIBLE"
    WARNING = "WARNING"


class FailureCode(str, Enum):
    UNSUPPORTED_CONTRACT = "UNSUPPORTED_CONTRACT"
    UNSUPPORTED_CAPABILITY = "UNSUPPORTED_CAPABILITY"


class ValidationStatus(str, Enum):
    """結構驗證結論。VALID 只表示可以進入下一階段，不代表 Snapshot 可信或可發布。"""

    VALID = "VALID"
    INPUT_INVALID = "INPUT_INVALID"
    DATA_INCOMPLETE = "DATA_INCOMPLETE"
    # 28 §3.2：完整已知 HARD 界線已證明某選中 task 無可行候選；前處理無解，solveStatus=NOT_RUN
    INFEASIBLE_PREPROCESS = "INFEASIBLE_PREPROCESS"


# Python 細部代碼 → 共用 contractCode（28 §11.3 分類表，385adde）。只做命名對照，不改變 category／status。
# 未列者（例如 SOURCE_UNAPPROVED、CANDIDATE_MISSING、HARD_WINDOW_EMPTY）細部代碼即契約代碼。
# 有 failureCode 的 issue 以 failureCode（UNSUPPORTED_CONTRACT／UNSUPPORTED_CAPABILITY）為準。
CONTRACT_CODES: dict[str, str] = {
    # 解析
    "DUPLICATE_KEY": "INVALID_JSON",                    # fixture F17
    "NON_FINITE_NUMBER": "INVALID_JSON",                # fixture F22-nan
    "JSON_SYNTAX": "INVALID_JSON",
    "INVALID_UTF8": "INVALID_JSON",
    "BOM_NOT_ALLOWED": "INVALID_JSON",
    "NON_INTEGER_NUMBER": "INTEGER_LEXEME_INVALID",     # fixture F22
    "LONE_SURROGATE": "INVALID_UNICODE",
    "PAYLOAD_TOO_LARGE": "RESOURCE_LIMIT",
    "RESOURCE_LIMIT_EXCEEDED": "RESOURCE_LIMIT",
    # 結構
    "INTEGER_OUT_OF_RANGE": "VALUE_INVALID",            # fixture F22-zero-capacity
    "ID_FORMAT_INVALID": "VALUE_INVALID",
    "HASH_FORMAT_INVALID": "VALUE_INVALID",
    "TEXT_INVALID": "VALUE_INVALID",                    # fixture F22 字串
    "DECIMAL_FORMAT_INVALID": "VALUE_INVALID",
    "ENUM_INVALID": "VALUE_INVALID",
    "DUPLICATE_CAPABILITY": "VALUE_INVALID",
    "COMPLETED_SEC_NOT_ALLOWED": "VALUE_INVALID",
    "TRAVEL_SELECTION_OUT_OF_RANGE": "VALUE_INVALID",
    "LAG_RANGE_INVALID": "VALUE_INVALID",
    "CONSTRAINT_SELF_REFERENCE": "VALUE_INVALID",
    "SOFT_PREFERENCE_EMPTY": "VALUE_INVALID",
    "OBJECTIVE_OVERFLOW_RISK": "VALUE_INVALID",
    "DUPLICATE_NATURAL_KEY": "DUPLICATE_TASK_KEY",      # fixture F02
    "DUPLICATE_CANDIDATE": "DUPLICATE_ID",
    "TRAVEL_EDGE_CONFLICT": "DUPLICATE_ID",
    "PARENT_RUN_SELF": "PARENT_MISMATCH",
    "CALENDAR_REVISION_MISMATCH": "PARENT_MISMATCH",
    "REVISION_VECTOR_MISMATCH": "PARENT_MISMATCH",
    "CONSTRAINT_CROSS_VISIT": "PARENT_MISMATCH",
    "CANDIDATE_DURATION_MISMATCH": "PARENT_MISMATCH",
    "CANDIDATE_DEMAND_MISMATCH": "PARENT_MISMATCH",
    "REQUIRED_NOT_SELECTED": "SELECTION_CONFLICT",      # fixture F03
    "CANDIDATE_FOR_UNSELECTED_TASK": "SELECTION_CONFLICT",
    "CONSTRAINT_ON_UNSELECTED_TASK": "SELECTION_CONFLICT",
    "CANDIDATE_BOUNDS_NOT_INTERSECTION": "CANDIDATE_BOUNDS_INVALID",   # fixture F04
    "CANDIDATE_EMPTY_INTERVAL": "CANDIDATE_BOUNDS_INVALID",
    "DURATION_SOURCE_MISMATCH": "DURATION_MISMATCH",
    "EFFECTIVE_WINDOW_OUTSIDE_CAPACITY": "WINDOW_COVERAGE_INVALID",
    "EFFECTIVE_WINDOW_OVERLAP": "WINDOW_COVERAGE_INVALID",
    "EFFECTIVE_WINDOW_NOT_MERGED": "WINDOW_COVERAGE_INVALID",
    # 時間
    "TIMESTAMP_INVALID": "TIME_FORMAT_INVALID",
    "TIMEZONE_OFFSET_MISMATCH": "TIMEZONE_MISMATCH",    # fixture F15
    "TIMEZONE_REGION_UNKNOWN": "TIMEZONE_MISMATCH",
    "EPOCH_NOT_SESSION_START": "EPOCH_MISMATCH",
    "HORIZON_MISMATCH": "TIME_WINDOW_INVALID",
    "SESSION_WINDOW_INVALID": "TIME_WINDOW_INVALID",
    "OFFSET_OUT_OF_HORIZON": "TIME_WINDOW_INVALID",
    "INTERVAL_INVALID": "TIME_WINDOW_INVALID",
    "TICK_UNSUPPORTED": "UNSUPPORTED_CAPABILITY",
    "TIME_UNIT_UNSUPPORTED": "UNSUPPORTED_CAPABILITY",
    # 資料缺漏
    "FIELD_MISSING": "MISSING_FACT",                    # fixture F01-scenario（反例）
    "NULL_NOT_ALLOWED": "MISSING_FACT",
    "INITIAL_OBSERVATIONS_INCOMPLETE": "MISSING_FACT",
    "EFFECTIVE_WINDOW_SOURCE_MISSING": "MISSING_FACT",
}


@dataclass(frozen=True)
class Issue:
    code: str
    category: Category
    path: str
    message: str
    failure_code: FailureCode | None = None

    @property
    def blocking(self) -> bool:
        return self.category is not Category.WARNING

    @property
    def contract_code(self) -> str:
        """共用契約代碼；有 failureCode（UNSUPPORTED_CONTRACT／UNSUPPORTED_CAPABILITY）時以它為準。"""
        if self.failure_code is not None:
            return self.failure_code.value
        return CONTRACT_CODES.get(self.code, self.code)

    def to_dict(self) -> dict[str, Any]:
        return {
            "code": self.code,
            "contractCode": self.contract_code,
            "category": self.category.value,
            "blocking": self.blocking,
            "path": self.path,
            "message": self.message,
            "failureCode": None if self.failure_code is None else self.failure_code.value,
        }


def invalid(code: str, path: str, message: str, failure: FailureCode | None = None) -> Issue:
    return Issue(code, Category.INPUT_INVALID, path, message, failure)


def incomplete(code: str, path: str, message: str) -> Issue:
    return Issue(code, Category.DATA_INCOMPLETE, path, message)


def infeasible(code: str, path: str, message: str) -> Issue:
    return Issue(code, Category.INFEASIBLE, path, message)


def warning(code: str, path: str, message: str) -> Issue:
    return Issue(code, Category.WARNING, path, message)
