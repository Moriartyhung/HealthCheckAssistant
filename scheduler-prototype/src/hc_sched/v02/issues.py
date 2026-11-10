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

    def to_dict(self) -> dict[str, Any]:
        return {
            "code": self.code,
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
