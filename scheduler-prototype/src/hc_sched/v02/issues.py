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


# Python 細部代碼 → 共用契約代碼（shared-contract-fixtures/hc-scheduler-0.2 manifest 與 Java 實作所用詞彙）。
# 28 號文件尚未列出完整代碼表；這裡只做命名對照，不改變任何 category／status。
# 「fixture」= 已由共用 fixture 驗證；「java-src」= 依 Java 2f38ee9 原始碼推定，尚無 fixture。
CONTRACT_CODES: dict[str, str] = {
    "DUPLICATE_KEY": "INVALID_JSON",                    # fixture F17
    "NON_FINITE_NUMBER": "INVALID_JSON",                # fixture F22-nan
    "JSON_SYNTAX": "INVALID_JSON",                      # java-src
    "NON_INTEGER_NUMBER": "INTEGER_LEXEME_INVALID",     # fixture F22
    "LONE_SURROGATE": "INVALID_UNICODE",                # java-src
    "DUPLICATE_NATURAL_KEY": "DUPLICATE_TASK_KEY",      # fixture F02
    "REQUIRED_NOT_SELECTED": "SELECTION_CONFLICT",      # fixture F03
    "TIMEZONE_OFFSET_MISMATCH": "TIMEZONE_MISMATCH",    # fixture F15
    "TIMESTAMP_INVALID": "TIME_FORMAT_INVALID",         # java-src
    "EPOCH_NOT_SESSION_START": "EPOCH_MISMATCH",        # java-src
    "INTEGER_OUT_OF_RANGE": "VALUE_INVALID",            # fixture F22-zero-capacity
    "ID_FORMAT_INVALID": "VALUE_INVALID",               # java-src（schema pattern）
    "HASH_FORMAT_INVALID": "VALUE_INVALID",             # java-src（schema pattern）
    "TEXT_INVALID": "VALUE_INVALID",                    # java-src（schema length）
    "DECIMAL_FORMAT_INVALID": "VALUE_INVALID",          # java-src（schema pattern）
    "FIELD_MISSING": "MISSING_FACT",                    # java-src（schema required）
    "NULL_NOT_ALLOWED": "MISSING_FACT",                 # java-src（schema null）
    "INITIAL_OBSERVATIONS_INCOMPLETE": "MISSING_FACT",  # java-src
    "RESOURCE_LIMIT_EXCEEDED": "RESOURCE_LIMIT",        # java-src
    "DURATION_SOURCE_MISMATCH": "DURATION_MISMATCH",    # java-src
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
