# V2.2 排程驗收原始結果摘要

- 產生時間：2026-12-09T06:25:11.415952300Z
- CPU 邏輯核心：8；Java：17.0.20.1；作業系統：Windows 11
- 路徑：管理端相同的 IntegratedDemoService（規則式基準、基準起始解、4 個 CP-SAT worker、Java 驗算、保底機制）

| 人數 | 次 | 策略 | 狀態 | Java 驗算 | 可套用 | 目標 | 基準 | 方案 | 改善率 | 最佳界限 | Gap | 求解秒數 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 10 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 4485／總等待 12600／最長 3330／逾時 5 人 5100 | — | — | — | — | 0.6 |
| 10 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 12600 | 11310 | 10.2% | 958 | 91.5% | 5.1 |
| 10 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 4485 | 4410 | 1.7% | 4410 | 0.0% | 0.0 |
| 10 | 1 | MIN_MAX_WAITING_TIME | OPTIMAL | PASSED | 是 | maxWaitingSec | 3330 | 2415 | 27.5% | 2415 | 0.0% | 0.1 |
| 10 | 1 | MIN_TOTAL_TARDINESS | FEASIBLE | PASSED | 是 | totalTardinessSec | 5100 | 4710 | 7.6% | 722 | 84.7% | 5.1 |
| 30 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6570／總等待 47640／最長 4170／逾時 0 人 0 | — | — | — | — | 0.6 |
| 30 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 47640 | 46560 | 2.3% | 0 | 100.0% | 10.0 |
| 30 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 6570 | 6420 | 2.3% | 6315 | 1.6% | 10.0 |
| 30 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 4170 | 3195 | 23.4% | 0 | 100.0% | 10.0 |
| 30 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.2 |
| 50 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6510／總等待 55725／最長 2760／逾時 0 人 0 | — | — | — | — | 0.7 |
| 50 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 55725 | 55320 | 0.7% | 0 | 100.0% | 20.1 |
| 50 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 6510 | 5850 | 10.1% | 5610 | 4.1% | 20.0 |
| 50 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2760 | 2025 | 26.6% | 0 | 100.0% | 20.0 |
| 50 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.4 |
| 100 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.0 |
| 100 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 105956 | 1.2% | 0 | 100.0% | 90.2 |
| 100 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 6990 | 9.7% | 6405 | 8.4% | 90.1 |
| 100 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2130 | 17.4% | 0 | 100.0% | 90.1 |
| 100 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 46.0 |
| 100 | 2 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.1 |
| 100 | 2 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 105660 | 1.5% | 0 | 100.0% | 90.2 |
| 100 | 2 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 6990 | 9.7% | 6405 | 8.4% | 90.1 |
| 100 | 2 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2130 | 17.4% | 0 | 100.0% | 90.1 |
| 100 | 2 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 59.1 |
| 100 | 3 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.1 |
| 100 | 3 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 105720 | 1.4% | 0 | 100.0% | 90.2 |
| 100 | 3 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 6990 | 9.7% | 6405 | 8.4% | 90.1 |
| 100 | 3 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2160 | 16.3% | 0 | 100.0% | 90.1 |
| 100 | 3 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 62.2 |

## 求解期間三端回應（每 500 毫秒讀取管理端、工作人員、受檢者畫面）

求解器是獨立的 Python 子程序，所以「Java 程序 CPU」不含求解器本身，「系統 CPU」才反映 CP-SAT worker 的負載。

| 人數 | 次 | 比較總秒數 | 讀取次數 | 中位數 ms | P95 ms | 最大 ms | 系統 CPU 平均／最高 | Java 程序 CPU 平均／最高 |
|---|---|---|---|---|---|---|---|---|
| 10 | 1 | 18.8 | 33 | 0 | 0 | 9 | 60%／86% | 8%／23% |
| 30 | 1 | 39.7 | 74 | 0 | 0 | 0 | 67%／88% | 8%／19% |
| 50 | 1 | 70.2 | 130 | 0 | 0 | 0 | 65%／89% | 8%／14% |
| 100 | 1 | 329.3 | 607 | 0 | 0 | 0 | 71%／91% | 8%／20% |
| 100 | 2 | 342.7 | 634 | 0 | 0 | 0 | 67%／96% | 7%／12% |
| 100 | 3 | 345.6 | 633 | 0 | 0 | 0 | 70%／95% | 8%／13% |
