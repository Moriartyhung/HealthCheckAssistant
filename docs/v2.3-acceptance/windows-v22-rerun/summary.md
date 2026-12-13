# V2.2 排程驗收原始結果摘要

- 產生時間：2026-12-10T13:00:00.470261600Z
- CPU 邏輯核心：8；Java：17.0.20.1；作業系統：Windows 11
- 排程引擎：V2.2
- 路徑：管理端相同的 IntegratedDemoService（規則式基準、基準起始解、4 個 CP-SAT worker、Java 驗算、保底機制）

| 人數 | 次 | 策略 | 狀態 | Java 驗算 | 可套用 | 目標 | 基準 | 方案 | 改善率 | 最佳界限 | Gap | 求解秒數 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 10 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 4485／總等待 12600／最長 3330／逾時 5 人 5100 | — | — | — | — | 0.5 |
| 10 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 12600 | 11310 | 10.2% | 987 | 91.3% | 5.1 |
| 10 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 4485 | 4410 | 1.7% | 4410 | 0.0% | 0.0 |
| 10 | 1 | MIN_MAX_WAITING_TIME | OPTIMAL | PASSED | 是 | maxWaitingSec | 3330 | 2415 | 27.5% | 2415 | 0.0% | 0.1 |
| 10 | 1 | MIN_TOTAL_TARDINESS | FEASIBLE | PASSED | 是 | totalTardinessSec | 5100 | 4710 | 7.6% | 747 | 84.1% | 5.1 |
| 30 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6570／總等待 47640／最長 4170／逾時 0 人 0 | — | — | — | — | 0.6 |
| 30 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 47640 | 46560 | 2.3% | 0 | 100.0% | 10.0 |
| 30 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 6570 | 6420 | 2.3% | 6315 | 1.6% | 10.0 |
| 30 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 4170 | 3210 | 23.0% | 0 | 100.0% | 10.0 |
| 30 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.4 |
| 50 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6510／總等待 55725／最長 2760／逾時 0 人 0 | — | — | — | — | 1.3 |
| 50 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 55725 | 55485 | 0.4% | 0 | 100.0% | 20.1 |
| 50 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 6510 | 5850 | 10.1% | 5610 | 4.1% | 20.1 |
| 50 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2760 | 2370 | 14.1% | 0 | 100.0% | 20.0 |
| 50 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.6 |
| 100 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 3.4 |
| 100 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 106544 | 0.7% | 0 | 100.0% | 90.2 |
| 100 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 7275 | 6.0% | 6405 | 12.0% | 90.1 |
| 100 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2220 | 14.0% | 0 | 100.0% | 90.1 |
| 100 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 84.7 |
| 100 | 2 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 3.3 |
| 100 | 2 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 106353 | 0.8% | 0 | 100.0% | 90.2 |
| 100 | 2 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 7485 | 3.3% | 6405 | 14.4% | 90.1 |
| 100 | 2 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2220 | 14.0% | 0 | 100.0% | 90.1 |
| 100 | 2 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 36.3 |
| 100 | 3 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.1 |
| 100 | 3 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 106215 | 1.0% | 0 | 100.0% | 90.2 |
| 100 | 3 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 7185 | 7.2% | 6405 | 10.9% | 90.1 |
| 100 | 3 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2235 | 13.4% | 0 | 100.0% | 90.1 |
| 100 | 3 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 47.3 |

## 求解期間三端回應（每 500 毫秒讀取管理端、工作人員、受檢者畫面）

求解器是獨立的 Python 子程序，所以「Java 程序 CPU」不含求解器本身，「系統 CPU」才反映 CP-SAT worker 的負載。

| 人數 | 次 | 比較總秒數 | 讀取次數 | 中位數 ms | P95 ms | 最大 ms | 系統 CPU 平均／最高 | Java 程序 CPU 平均／最高 |
|---|---|---|---|---|---|---|---|---|
| 10 | 1 | 18.1 | 33 | 0 | 0 | 5 | 47%／72% | 7%／23% |
| 30 | 1 | 41.1 | 75 | 0 | 0 | 0 | 52%／86% | 7%／17% |
| 50 | 1 | 77.7 | 131 | 0 | 0 | 1 | 46%／62% | 8%／13% |
| 100 | 1 | 377.2 | 626 | 0 | 0 | 6 | 51%／69% | 8%／21% |
| 100 | 2 | 328.2 | 547 | 0 | 0 | 0 | 52%／77% | 8%／17% |
| 100 | 3 | 336.4 | 572 | 0 | 0 | 0 | 54%／84% | 8%／14% |
