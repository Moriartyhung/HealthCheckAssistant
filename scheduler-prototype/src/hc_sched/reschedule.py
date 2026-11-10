"""重新排程（第一階段未實作）。

規劃方向（尚未核定，不得視為已支援功能）：
  - 已完成／進行中的 task 以 LOCK_KIND=ACTUAL 固定
  - 未開始 task 最早從「現在」開始
  - 以上一版解答作 hint，並加入「與原計畫差異」的穩定性懲罰
  - 事件：站點暫停、受檢者遲到／離開、新增受檢者
"""
from __future__ import annotations

from typing import Any

STATUS_NOT_IMPLEMENTED = "RESCHEDULE_NOT_IMPLEMENTED"


def reschedule(previous_result: dict[str, Any], events: list[dict[str, Any]]) -> dict[str, Any]:
    return {
        "status": STATUS_NOT_IMPLEMENTED,
        "isOfficialSchedule": False,
        "schedule": None,
        "message": "第一階段只支援靜態排程；重新排程留待下一階段",
    }
