> V2.3 說明：本檔由 `V22SchedulingAcceptanceTest`（產品實際路徑 `IntegratedDemoService`＋Java 驗算）在 V2.3 引擎下產生（`SchedulerTestEngine` 預設 V2.3：`strategy_v23.py`、`dynamic_analysis_v23.py`；測試以舊建構子建立服務，所以方案列內部的 `engine` 欄位顯示 V2.2，但實際執行的是 V2.3 腳本）。雲端工作區 2 vCPU、產品預設 4 workers、每情境一次。

# V2.2 排程驗收原始結果摘要

- 產生時間：2026-12-09T15:55:01.520637146Z
- CPU 邏輯核心：2；Java：21.0.13.1；作業系統：Linux
- 路徑：管理端相同的 IntegratedDemoService（規則式基準、基準起始解、4 個 CP-SAT worker、Java 驗算、保底機制）

| 人數 | 次 | 策略 | 狀態 | Java 驗算 | 可套用 | 目標 | 基準 | 方案 | 改善率 | 最佳界限 | Gap | 求解秒數 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 10 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 4485／總等待 12600／最長 3330／逾時 5 人 5100 | — | — | — | — | 0.2 |
| 10 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 12600 | 11310 | 10.2% | 2160 | 80.9% | 4.8 |
| 10 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 4485 | 4410 | 1.7% | 4410 | 0.0% | 0.1 |
| 10 | 1 | MIN_MAX_WAITING_TIME | OPTIMAL | PASSED | 是 | maxWaitingSec | 3330 | 2415 | 27.5% | 2415 | 0.0% | 0.1 |
| 10 | 1 | MIN_TOTAL_TARDINESS | FEASIBLE | PASSED | 是 | totalTardinessSec | 5100 | 4710 | 7.6% | 2730 | 42.0% | 5.0 |
| 30 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6570／總等待 47640／最長 4170／逾時 0 人 0 | — | — | — | — | 0.4 |
| 30 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 47640 | 45780 | 3.9% | 0 | 100.0% | 9.8 |
| 30 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 6570 | 6420 | 2.3% | 6420 | 0.0% | 0.6 |
| 30 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 4170 | 3165 | 24.1% | 0 | 100.0% | 10.0 |
| 30 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.7 |
| 50 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6510／總等待 55725／最長 2760／逾時 0 人 0 | — | — | — | — | 0.7 |
| 50 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 55725 | 54255 | 2.6% | 0 | 100.0% | 19.8 |
| 50 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 6510 | 5850 | 10.1% | 5850 | 0.0% | 1.9 |
| 50 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2760 | 2055 | 25.5% | 0 | 100.0% | 20.0 |
| 50 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 1.3 |
| 100 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 3.8 |
| 100 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 105930 | 1.2% | 0 | 100.0% | 89.8 |
| 100 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 6825 | 11.8% | 6645 | 2.6% | 90.0 |
| 100 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2145 | 16.9% | 0 | 100.0% | 90.1 |
| 100 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 5.2 |

## 求解期間三端回應（每 500 毫秒讀取管理端、工作人員、受檢者畫面）

求解器是獨立的 Python 子程序，所以「Java 程序 CPU」不含求解器本身，「系統 CPU」才反映 CP-SAT worker 的負載。

| 人數 | 次 | 比較總秒數 | 讀取次數 | 中位數 ms | P95 ms | 最大 ms | 系統 CPU 平均／最高 | Java 程序 CPU 平均／最高 |
|---|---|---|---|---|---|---|---|---|
| 10 | 1 | 12.9 | 26 | 0 | 0 | 1 | 89%／100% | 7%／47% |
| 30 | 1 | 25.1 | 50 | 0 | 2 | 10 | 89%／100% | 5%／44% |
| 50 | 1 | 49.1 | 98 | 0 | 0 | 0 | 89%／100% | 5%／34% |
| 100 | 1 | 287.7 | 573 | 0 | 0 | 44 | 95%／100% | 4%／57% |
