# 30／50／100 人暖啟動對照

執行時間（台灣）為 2026-12-02 20:56:58 至 2026-12-02 21:04:53。JDK 17.0.12，Python／OR-Tools 3.14.0 9.15.6755，Windows 11 10.0／amd64、Intel Core i7-12700H。

暖啟動沿用各規模的固定 fixture 與 Java 驗算過的一般派工。對照讀取上一輪的冷啟動原始紀錄。同一規模兩組輸入雜湊、快照、截止時間、目標、限制、seed、worker 及計分相同。提示不另加約束。各條件執行一次，固定 seed 1 與單一 worker，牆鐘預算依 fixture 為 10／20／90 秒。

## 一般派工

| 人數 | 指派數 | Java／硬限制 | 總等待 | 平均等待 | 最長等待 | 場次完工 | 人均健檢 | 總移動 | 人均移動 | 總逾期 | 逾期人數 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 30 | 192 | PASSED／PASSED | 47,640 | 1,588 | 4,170 | 6,570 | 3,727.5 | 14,160 | 472 | 0 | 0 |
| 50 | 329 | PASSED／PASSED | 55,725 | 1,114.5 | 2,760 | 6,510 | 3,270.6 | 22,530 | 450.6 | 0 | 0 |
| 100 | 632 | PASSED／PASSED | 107,250 | 1,072.5 | 2,580 | 7,740 | 3,132.45 | 45,150 | 451.5 | 1,470 | 6 |

## 逐次求解結果

時間為秒。改善率以驗算通過的一般派工為比較基準。基準為零或未取得可用解時留空。

| 人數 | 預算 | 目標 | 方式 | 求解狀態 | 目標值 | 最佳界限 | 相對差距 | 實際耗時 | Java／硬限制 | 改善率 | 保底來源 | 保底目標 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 30 | 10 | 總等待 | 冷啟動 | FEASIBLE | 91,786 | 0 | 100.00% | 10.01 | PASSED／PASSED | -92.67% | GENERAL_DISPATCH | 47,640 |
| 30 | 10 | 總等待 | 暖啟動 | FEASIBLE | 47,640 | 0 | 100.00% | 10.007 | PASSED／PASSED | 0.00% | CP_SAT | 47,640 |
| 30 | 10 | 場次完工 | 冷啟動 | FEASIBLE | 6,735 | 6,315 | 6.24% | 10.03 | PASSED／PASSED | -2.51% | GENERAL_DISPATCH | 6,570 |
| 30 | 10 | 場次完工 | 暖啟動 | FEASIBLE | 6,570 | 6,315 | 3.88% | 10.006 | PASSED／PASSED | 0.00% | CP_SAT | 6,570 |
| 30 | 10 | 最長等待 | 冷啟動 | FEASIBLE | 5,205 | 0 | 100.00% | 10.002 | PASSED／PASSED | -24.82% | GENERAL_DISPATCH | 4,170 |
| 30 | 10 | 最長等待 | 暖啟動 | FEASIBLE | 4,170 | 0 | 100.00% | 10.002 | PASSED／PASSED | 0.00% | CP_SAT | 4,170 |
| 30 | 10 | 總逾期 | 冷啟動 | FEASIBLE | 424 | 0 | 100.00% | 10.007 | PASSED／PASSED | — | GENERAL_DISPATCH | 0 |
| 30 | 10 | 總逾期 | 暖啟動 | OPTIMAL | 0 | 0 | 0.00% | 0.23 | PASSED／PASSED | — | CP_SAT | 0 |
| 50 | 20 | 總等待 | 冷啟動 | FEASIBLE | 198,900 | 0 | 100.00% | 20.016 | PASSED／PASSED | -256.93% | GENERAL_DISPATCH | 55,725 |
| 50 | 20 | 總等待 | 暖啟動 | FEASIBLE | 55,725 | 0 | 100.00% | 20.024 | PASSED／PASSED | 0.00% | CP_SAT | 55,725 |
| 50 | 20 | 場次完工 | 冷啟動 | FEASIBLE | 8,220 | 5,610 | 31.75% | 20.008 | PASSED／PASSED | -26.27% | GENERAL_DISPATCH | 6,510 |
| 50 | 20 | 場次完工 | 暖啟動 | FEASIBLE | 6,510 | 5,610 | 13.82% | 20.009 | PASSED／PASSED | 0.00% | CP_SAT | 6,510 |
| 50 | 20 | 最長等待 | 冷啟動 | UNKNOWN | — | — | — | 20.002 | NOT_RUN／NOT_RUN | — | GENERAL_DISPATCH | 2,760 |
| 50 | 20 | 最長等待 | 暖啟動 | FEASIBLE | 2,760 | 0 | 100.00% | 20.004 | PASSED／PASSED | 0.00% | CP_SAT | 2,760 |
| 50 | 20 | 總逾期 | 冷啟動 | FEASIBLE | 333 | 0 | 100.00% | 20.01 | PASSED／PASSED | — | GENERAL_DISPATCH | 0 |
| 50 | 20 | 總逾期 | 暖啟動 | OPTIMAL | 0 | 0 | 0.00% | 0.422 | PASSED／PASSED | — | CP_SAT | 0 |
| 100 | 90 | 總等待 | 冷啟動 | FEASIBLE | 288,945 | 0 | 100.00% | 90.034 | PASSED／PASSED | -169.41% | GENERAL_DISPATCH | 107,250 |
| 100 | 90 | 總等待 | 暖啟動 | FEASIBLE | 107,250 | 0 | 100.00% | 90.072 | PASSED／PASSED | 0.00% | CP_SAT | 107,250 |
| 100 | 90 | 場次完工 | 冷啟動 | FEASIBLE | 9,165 | 6,405 | 30.11% | 90.015 | PASSED／PASSED | -18.41% | GENERAL_DISPATCH | 7,740 |
| 100 | 90 | 場次完工 | 暖啟動 | FEASIBLE | 7,740 | 6,405 | 17.25% | 90.014 | PASSED／PASSED | 0.00% | CP_SAT | 7,740 |
| 100 | 90 | 最長等待 | 冷啟動 | UNKNOWN | — | — | — | 90.008 | NOT_RUN／NOT_RUN | — | GENERAL_DISPATCH | 2,580 |
| 100 | 90 | 最長等待 | 暖啟動 | FEASIBLE | 2,580 | 0 | 100.00% | 90.008 | PASSED／PASSED | 0.00% | CP_SAT | 2,580 |
| 100 | 90 | 總逾期 | 冷啟動 | UNKNOWN | — | — | — | 90.022 | NOT_RUN／NOT_RUN | — | GENERAL_DISPATCH | 1,470 |
| 100 | 90 | 總逾期 | 暖啟動 | FEASIBLE | 1,470 | 0 | 100.00% | 90.021 | PASSED／PASSED | 0.00% | CP_SAT | 1,470 |

原始紀錄由離線實驗輸出目錄保留。每筆保存原始 CP-SAT 回應、Java 驗算、共同指標、站點利用率與個別保底指派。

## 重跑

初始化既有 Python 排程環境後，從 backend 目錄執行 Maven 測試 `SchedulingAnalyticsExperimentTest#runLargeWarmAgainstArchivedCold`。提供 `scheduler.strategy.python`、`scheduler.analytics.experiment=true`、`scheduler.analytics.coldArchive` 與 `scheduler.analytics.output` 參數。每次執行建立新目錄，冷啟動封存只讀。
