"""實驗性動態重新排程（hc-reschedule/0.1-experimental；SYNTHETIC 原型）。

不是 v0.2 正式契約的一部分：不放寬 v0.2 parser、不修改共用 schema、結果永遠 NOT_PUBLISHED。
契約差異提案：scheduler-prototype/docs/dynamic_rescheduling_contract_proposal.md。
"""
from .contract import EXPERIMENTAL_CONTRACT, RESULT_CONTRACT  # noqa: F401
