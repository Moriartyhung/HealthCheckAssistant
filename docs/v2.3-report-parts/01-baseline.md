## 1. 比較基準與實驗環境

### 1.1 V2.2 參考數據

指導老師質疑的出發點是 Codex 獨立驗收的 100 人結果（四個數字分屬四種策略的各自最佳結果，不是同一份排程）：

| 策略 | 一般派工 | V2.2 CP-SAT |
|---|---:|---:|
| 總等待時間 | 107,250 秒 | 105,900 秒 |
| 場次完工時間 | 7,740 秒 | 6,990 秒（FEASIBLE，Gap 8.37%） |
| 最長等待時間 | 2,580 秒 | 2,160 秒 |
| 總逾期時間 | 1,470 秒 | 0 秒 |

V2.2 的一般派工（`baseline_dispatch.py`）、V2.2 求解器（`strategy.py`、`analytics_warm_start.py`、`dynamic_replan.py`）全部保留，V2.3 以新檔案並行實作，並可用 `V2_SCHEDULER_ENGINE=V22` 切回。

### 1.2 公平比較的條件

- 同一 fixture（`integrated-scale-010/030/050/100.json`、展示用 `integrated-cohort-10.json`）、同一快照雜湊、同一限制、同一指標定義（與 `SchedulingAnalyticsMetrics` 相同：等待＝到站後扣除步行時間的空檔；逾期＝最後一項結束超過 `visitDueSec`）。
- 同一請求契約 `hc-scheduler-offline/0.3`：V2.3 讀同一份請求、回傳同一份結果格式，由**同一支未修改的 Java 驗算器**（`OfflineStrategyValidator`、`SchedulerIndependentResultValidator`）與同一支 Python 檢查器驗算；目標值必須與重算值逐位相同。
- 同一硬體、同一時間預算、同一 worker 數：主要比較在雲端工作區（2 vCPU，Linux，Python 3.13，OR-Tools 9.15.6755）以 2 workers 依序執行；另在使用者電腦上的 Linux 虛擬機（4 vCPU，Intel Core Ultra 9 288V，Python 3.10，OR-Tools 9.15.6755）以 4 workers 抽測，對照 V2.2 驗收的 4-worker 設定。兩台機器的數字不混在同一張表。
- 一般派工對所有方法相同；V2.2 與 V2.3 都以通過驗算的一般派工作為起始解（V2.2 驗收時的設定）。
