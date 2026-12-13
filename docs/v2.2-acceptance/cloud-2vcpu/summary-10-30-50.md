# V2.2 排程驗收原始結果摘要

- 產生時間：2026-12-09T05:41:28.156560791Z
- CPU 邏輯核心：2；Java：21.0.13.1；作業系統：Linux
- 路徑：管理端相同的 IntegratedDemoService（規則式基準、基準起始解、4 個 CP-SAT worker、Java 驗算、保底機制）

| 人數 | 次 | 策略 | 狀態 | Java 驗算 | 可套用 | 目標 | 基準 | 方案 | 改善率 | 最佳界限 | Gap | 求解秒數 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 10 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 4485／總等待 12600／最長 3330／逾時 5 人 5100 | — | — | — | — | 0.3 |
| 10 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 12600 | 11370 | 9.8% | 721 | 93.7% | 5.033143828 |
| 10 | 1 | MIN_MAKESPAN | OPTIMAL | PASSED | 是 | makespanSec | 4485 | 4410 | 1.7% | 4410 | 0.0% | 0.034370315000000005 |
| 10 | 1 | MIN_MAX_WAITING_TIME | OPTIMAL | PASSED | 是 | maxWaitingSec | 3330 | 2415 | 27.5% | 2415 | 0.0% | 0.108876289 |
| 10 | 1 | MIN_TOTAL_TARDINESS | FEASIBLE | PASSED | 是 | totalTardinessSec | 5100 | 4710 | 7.6% | 514 | 89.1% | 5.0292549310000005 |
| 30 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6570／總等待 47640／最長 4170／逾時 0 人 0 | — | — | — | — | 0.3 |
| 30 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 47640 | 47160 | 1.0% | 0 | 100.0% | 10.015178763 |
| 30 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 6570 | 6420 | 2.3% | 6315 | 1.6% | 10.010998912 |
| 30 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 4170 | 3285 | 21.2% | 0 | 100.0% | 10.005677714 |
| 30 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.266649421 |
| 50 | 1 | GENERAL_DISPATCH | COMPLETE | PASSED | 是 | — | 整批 6510／總等待 55725／最長 2760／逾時 0 人 0 | — | — | — | — | 0.6 |
| 50 | 1 | MIN_TOTAL_WAITING_TIME | FEASIBLE | PASSED | 是 | totalWaitingSec | 55725 | 55665 | 0.1% | 0 | 100.0% | 20.036579438 |
| 50 | 1 | MIN_MAKESPAN | FEASIBLE | PASSED | 是 | makespanSec | 6510 | 5970 | 8.3% | 5610 | 6.0% | 20.052496826000002 |
| 50 | 1 | MIN_MAX_WAITING_TIME | FEASIBLE | PASSED | 是 | maxWaitingSec | 2760 | 2250 | 18.5% | 0 | 100.0% | 20.009164467 |
| 50 | 1 | MIN_TOTAL_TARDINESS | OPTIMAL | PASSED | 是 | totalTardinessSec | 0 | 0 | — | 0 | 0.0% | 0.452578087 |

## 求解期間三端回應（每 500 毫秒讀取管理端、工作人員、受檢者畫面）

| 人數 | 次 | 比較總秒數 | 讀取次數 | 中位數 ms | P95 ms | 最大 ms | 系統 CPU 平均／最高 | 本程序 CPU 平均／最高 |
|---|---|---|---|---|---|---|---|---|
| 10 | 1 | 13.7 | 27 | 0 | 4 | 8 | 89%／100% | 10%／53% |
| 30 | 1 | 33.7 | 67 | 0 | 2 | 6 | 96%／100% | 5%／54% |
| 50 | 1 | 65.6 | 131 | 0 | 0 | 8 | 96%／100% | 4%／54% |
