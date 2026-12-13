# V2.2 排程驗收原始結果摘要

- 產生時間：2026-12-09T05:44:23.101173161Z
- CPU 邏輯核心：2；Java：21.0.13.1；作業系統：Linux
- 路徑：管理端相同的 IntegratedDemoService（規則式基準、基準起始解、4 個 CP-SAT worker、Java 驗算、保底機制）

| 人數 | 次 | 策略 | 狀態 | Java 驗算 | 可套用 | 目標 | 基準 | 方案 | 改善率 | 最佳界限 | Gap | 求解秒數 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 100 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.9 |
| 100 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 106904 | 0.3% | 0 | 100.0% | 90.1 |
| 100 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 7185 | 7.2% | 6405 | 10.9% | 90.1 |
| 100 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2235 | 13.4% | 0 | 100.0% | 90.0 |
| 100 | 1 | MIN_TOTAL_TARDINESS | FEASIBLE | PASSED | 是 | totalTardinessSec | 1470 | 120 | 91.8% | 0 | 100.0% | 90.1 |
| 100 | 2 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.8 |
| 100 | 2 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 106572 | 0.6% | 0 | 100.0% | 90.1 |
| 100 | 2 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 7320 | 5.4% | 6405 | 12.5% | 90.1 |
| 100 | 2 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2160 | 16.3% | 0 | 100.0% | 90.0 |
| 100 | 2 | MIN_TOTAL_TARDINESS | FEASIBLE | PASSED | 是 | totalTardinessSec | 1470 | 240 | 83.7% | 0 | 100.0% | 90.1 |
| 100 | 3 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.7 |
| 100 | 3 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 106964 | 0.3% | 0 | 100.0% | 90.1 |
| 100 | 3 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 7305 | 5.6% | 6405 | 12.3% | 90.1 |
| 100 | 3 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2055 | 20.3% | 0 | 100.0% | 90.0 |
| 100 | 3 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 56.6 |

## 求解期間三端回應（每 500 毫秒讀取管理端、工作人員、受檢者畫面）

求解器是獨立的 Python 子程序，所以「Java 程序 CPU」不含求解器本身，「系統 CPU」才反映 CP-SAT worker 的負載。

| 人數 | 次 | 比較總秒數 | 讀取次數 | 中位數 ms | P95 ms | 最大 ms | 系統 CPU 平均／最高 | Java 程序 CPU 平均／最高 |
|---|---|---|---|---|---|---|---|---|
| 100 | 1 | 371.1 | 739 | 0 | 0 | 8 | 99%／100% | 4%／100% |
| 100 | 2 | 369.7 | 737 | 0 | 0 | 0 | 99%／100% | 4%／86% |
| 100 | 3 | 336.5 | 671 | 0 | 0 | 0 | 98%／100% | 3%／55% |
