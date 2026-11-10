"""hc-scheduler/0.2-proposal 契約層（第一階段：解析、Hash、時間、結構驗證）。

規範來源：docs/v2/integration/28_scheduler_unified_contract_proposal.md
（origin/feature/v2-phase02f4c-demand-import @ d605519f0167d4fde1a410ee259e7bec2c2715f8）。

本套件只處理 JSON → 嚴格解析 → Domain → Hash／時間驗證 → 結構驗證；
不含 v0.2 求解模型、checker 或 solve，也不改動 v0.1 原型。
Python 不生成正式 ID、不宣告 Snapshot 可信、不發布排程。
"""
from __future__ import annotations

CONTRACT_VERSION = "hc-scheduler/0.2-proposal"
HASH_PROFILE = "JCS-SHA256-V1"
SNAPSHOT_PROFILE = "hc-scheduler-facts/0.2"
SPEC_COMMIT = "d605519f0167d4fde1a410ee259e7bec2c2715f8"

__all__ = ["CONTRACT_VERSION", "HASH_PROFILE", "SNAPSHOT_PROFILE", "SPEC_COMMIT"]
