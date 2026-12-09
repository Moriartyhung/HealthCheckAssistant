# HealthCheckAssistant V2.3 排程核心重構與最佳化研究報告

- 分支：`feature/v2-3-scheduler-optimization`（自 `9c872da` 分出；V2.2、PR #21、`main`、tag `v2.1-semester-demo` 均未修改）
- 範圍：初始排程數學模型與求解架構、理論下界、動態重排（觸發、穩定性、效能）、合成事件模擬、系統整合與回歸
- 不在範圍：正式 Oracle 資料（未連線、未修改）、合併 `main`、修改既有 tag
- 原始資料：`docs/v2.3-scheduler-experiments/`（每一筆實驗一行 JSON，表格全部由 `scheduler-v23/experiments/summarize.py` 從原始紀錄產生）
