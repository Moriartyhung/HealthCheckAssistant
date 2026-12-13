## 10. 原始資料、重現方式與一鍵啟動

### 10.1 原始資料（`docs/v2.3-scheduler-experiments/`）

| 檔案 | 內容 |
|---|---|
| `initial-matrix.jsonl` | 第一輪：5 個情境 × 3 種預算 × 4 策略 × V2.2／V2.3，以及 100 人 90 秒三次 |
| `initial-quiet.jsonl` | 無其他負載時重跑的 100 人 90 秒三次（報告主表）、V2.3 短預算重跑 `r2` |
| `initial-r3.jsonl` | 最長等待在完整起始解修正後的重跑 |
| `initial-extra.jsonl` | 消融、1 worker、展示用 10 人情境（`integrated-cohort-10`） |
| `device-4vcpu.jsonl` | 使用者電腦上 Linux 虛擬機（4 vCPU）的 4-worker 抽測 |
| `lower-bounds.json`、`lower-bound-joint.jsonl` | §4 的下界與聯合放鬆 |
| `model-size.json` | V2.2／V2.3 模型規模 |
| `pareto.jsonl` | §6 的取捨研究 |
| `dynamic.jsonl` | §7 的每一次模擬：方法、事件事實、指標、重排紀錄、**實際執行排程**（Java 測試會逐筆重驗） |
| `dynamic-device-workers.jsonl` | 1／2／4／8 workers 的動態抽測（4 vCPU） |
| `dynamic-initial-plans/` | 動態實驗共用的初始計畫 |
| `acceptance-v23/` | 產品實際路徑（`IntegratedDemoService`＋Java 驗算）的 10／30／50／100 人驗收紀錄 |

每一行都帶 `key`（情境｜引擎｜策略｜預算｜workers｜seed｜標記），表格由 `scheduler-v23/experiments/summarize.py` 從這些檔案產生，沒有手動修改的數字。

### 10.2 重現

```bash
# 準備固定版本的原型與 OR-Tools 9.15.6755（Windows：tools/Initialize-SyntheticScheduler.ps1）
export PYTHONPATH=<prototype>/scheduler-prototype/src:scheduler-offline:scheduler-v23
python scheduler-v23/experiments/run_jobs.py out.jsonl jobs.jsonl        # 初排（jobs 一行一個設定）
python scheduler-v23/experiments/run_dynamic.py dyn.jsonl dyn-jobs.jsonl  # 動態
python scheduler-v23/experiments/lower_bounds.py lb.json
python scheduler-v23/experiments/summarize.py docs/v2.3-scheduler-experiments
```

Java（Windows）：

```powershell
cd backend
.\mvnw.cmd test "-Dscheduler.dynamic.python=<runtime>\venv\Scripts\python.exe"            # 真實求解器測試預設跑 V2.3
.\mvnw.cmd test "-Dscheduler.dynamic.python=<python>" "-Dscheduler.engine=V22"            # 同一批測試改跑 V2.2
.\mvnw.cmd test "-Dtest=V23RealizedScheduleVerificationTest"                              # 重驗動態實驗的每一份實際排程
```

### 10.3 一鍵啟動與展示

```powershell
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -OneClick                 # V2.3（預設）
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -OneClick -Engine V22     # 切回 V2.2 對照
```

展示建議順序：

1. 管理端「健檢排程」按「產生排程比較」：每張方案卡片會顯示「排程引擎：V2.3」、目標值、相對一般派工的改善、求解狀態與 Java 驗算結果。「技術追溯」表的 Best Bound 欄，場次完工會顯示可證明下界 6,645。
2. 分析頁最下方按「顯示 V2.3 研究成果」：下界與最佳解、100 人三次、動態事件比較（資料來自原始紀錄）。
3. 工作人員依計畫開始與完成檢查：完成時間與計畫相差不到 2 分鐘時，狀態維持「依目前計畫」；相差較多時自動重排，其他進行中的檢查不受影響。
