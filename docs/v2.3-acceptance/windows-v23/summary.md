# V2.3 排程驗收原始結果摘要

- 產生時間：2026-12-10T12:43:53.947505400Z
- CPU 邏輯核心：8；Java：17.0.20.1；作業系統：Windows 11
- 排程引擎：V2.3
- 路徑：管理端相同的 IntegratedDemoService（規則式基準、基準起始解、4 個 CP-SAT worker、Java 驗算、保底機制）

| 人數 | 次 | 策略 | 狀態 | Java 驗算 | 可套用 | 目標 | 基準 | 方案 | 改善率 | 最佳界限 | Gap | 求解秒數 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 10 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 4485／總等待 12600／最長 3330／逾時 5 人 5100 | — | — | — | — | 0.5 |
| 10 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 12600 | 11310 | 10.2% | 2820 | 75.1% | 4.8 |
| 10 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 4485 | 4410 | 1.7% | 4410 | 0.0% | 0.1 |
| 10 | 1 | MIN_MAX_WAITING_TIME | OPTIMAL | PASSED | 是 | maxWaitingSec | 3330 | 2415 | 27.5% | 2415 | 0.0% | 0.1 |
| 10 | 1 | MIN_TOTAL_TARDINESS | FEASIBLE | PASSED | 是 | totalTardinessSec | 5100 | 4710 | 7.6% | 3075 | 34.7% | 5.0 |
| 30 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6570／總等待 47640／最長 4170／逾時 0 人 0 | — | — | — | — | 0.5 |
| 30 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 47640 | 45720 | 4.0% | 0 | 100.0% | 9.8 |
| 30 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 6570 | 6420 | 2.3% | 6420 | 0.0% | 0.4 |
| 30 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 4170 | 3240 | 22.3% | 0 | 100.0% | 10.0 |
| 30 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.4 |
| 50 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6510／總等待 55725／最長 2760／逾時 0 人 0 | — | — | — | — | 0.7 |
| 50 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 55725 | 54270 | 2.6% | 0 | 100.0% | 19.8 |
| 50 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 6510 | 5850 | 10.1% | 5850 | 0.0% | 0.9 |
| 50 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2760 | 2175 | 21.2% | 0 | 100.0% | 20.0 |
| 50 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.8 |
| 100 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.0 |
| 100 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 105240 | 1.9% | 0 | 100.0% | 89.8 |
| 100 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 6825 | 11.8% | 6645 | 2.6% | 90.1 |
| 100 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2175 | 15.7% | 0 | 100.0% | 90.1 |
| 100 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 2.3 |
| 100 | 2 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 2.0 |
| 100 | 2 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 104550 | 2.5% | 0 | 100.0% | 89.8 |
| 100 | 2 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 6840 | 11.6% | 6645 | 2.9% | 90.1 |
| 100 | 2 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2145 | 16.9% | 0 | 100.0% | 90.1 |
| 100 | 2 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 2.3 |
| 100 | 3 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 7740／總等待 107250／最長 2580／逾時 6 人 1470 | — | — | — | — | 1.9 |
| 100 | 3 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 107250 | 104280 | 2.8% | 0 | 100.0% | 89.8 |
| 100 | 3 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 7740 | 6840 | 11.6% | 6645 | 2.9% | 90.1 |
| 100 | 3 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2580 | 2115 | 18.0% | 0 | 100.0% | 90.1 |
| 100 | 3 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 1470 | 0 | 100.0% | 0 | 0.0% | 2.3 |

## 求解期間三端回應（每 500 毫秒讀取管理端、工作人員、受檢者畫面）

求解器是獨立的 Python 子程序，所以「Java 程序 CPU」不含求解器本身，「系統 CPU」才反映 CP-SAT worker 的負載。

| 人數 | 次 | 比較總秒數 | 讀取次數 | 中位數 ms | P95 ms | 最大 ms | 系統 CPU 平均／最高 | Java 程序 CPU 平均／最高 |
|---|---|---|---|---|---|---|---|---|
| 10 | 1 | 17.5 | 32 | 0 | 0 | 7 | 46%／67% | 10%／71% |
| 30 | 1 | 28.7 | 54 | 0 | 0 | 0 | 70%／94% | 7%／14% |
| 50 | 1 | 51.3 | 96 | 0 | 0 | 3 | 79%／96% | 7%／12% |
| 100 | 1 | 295.8 | 550 | 0 | 0 | 3 | 80%／97% | 7%／19% |
| 100 | 2 | 284.3 | 533 | 0 | 0 | 0 | 60%／81% | 7%／10% |
| 100 | 3 | 284.2 | 533 | 0 | 0 | 0 | 60%／78% | 7%／13% |
