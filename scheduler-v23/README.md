# V2.3 排程研究：實驗程式

產品用的 V2.3 求解器在 `scheduler-offline/`（`hc23/` 套件、`strategy_v23.py`、`dynamic_replan_v23.py`、
`dynamic_analysis_v23.py`），與 V2.2 的 `strategy.py`、`analytics_warm_start.py`、`dynamic_replan.py` 並存。
這個資料夾只放研究與重現用的程式；原始紀錄在 `docs/v2.3-scheduler-experiments/`，報告在
`docs/V2.3_SCHEDULER_RESEARCH_REPORT.md`。

## 環境

```bash
# Git 根目錄；PYTHONPATH = 已準備的原型 + scheduler-offline + scheduler-v23
export PYTHONPATH=<prototype>/scheduler-prototype/src:scheduler-offline:scheduler-v23
```

`<prototype>` 用 `tools/Initialize-SyntheticScheduler.ps1` 準備（固定 `daed618` + 03B/03C patch，OR-Tools 9.15.6755）。

## 程式

| 程式 | 用途 |
|---|---|
| `experiments/run_jobs.py OUT JOBS` | 初排實驗佇列（可中斷續跑）：一般派工、V2.2（`v22warm`）、V2.3（`v23warm`） |
| `experiments/run_initial.py` | 單次初排比較（命令列參數版） |
| `experiments/run_dynamic.py OUT JOBS` | 動態實驗佇列（A／B1／B2／C），保存每次的實際執行排程 |
| `experiments/run_pareto.py OUT` | 完工與總等待的取捨（ε 限制） |
| `experiments/lower_bounds.py OUT` | 解析下界（B1、B2、B3） |
| `experiments/lb_joint.py FIXTURE WALL auto` | 較強的放鬆下界（身體測量→血壓→心電圖鏈） |
| `experiments/model_stats.py OUT` | V2.2 與 V2.3 的模型規模 |
| `experiments/summarize.py DIR` | 從原始紀錄產生報告表格 |

研究用的環境變數（產品不設定）：`V23_GREEDY`、`V23_LNS`、`V23_POOLING`、`V23_SCALE`、`V23_TIGHTEN`、
`V23_PRUNE`、`V23_LB_CUT`、`V23_TIEBREAK`、`V23_SECONDARY_SHARE`、`V23_DIAGNOSTICS_STDERR`。

## Java 驗算

- 初排：V2.3 的回覆走與 V2.2 相同的 `OfflineStrategyValidator`／`SchedulerIndependentResultValidator`
  （`V22InitialComparisonTest` 等真實求解器測試預設使用 V2.3；`-Dscheduler.engine=V22` 改跑 V2.2）。
- 動態：`dynamic_replan_v23.py` 的回覆走 `DynamicReplanFlow`／`DynamicReplanVerifier`（`DynamicReplanIntegrationTest`）。
- 模擬的實際執行排程：`V23RealizedScheduleVerificationTest` 讀 `docs/v2.3-scheduler-experiments/dynamic.jsonl` 獨立重驗。
