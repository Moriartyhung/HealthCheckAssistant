## 8. 系統整合

### 8.1 修改內容

| 層 | 檔案 | 內容 |
|---|---|---|
| Python（新） | `scheduler-offline/hc23/`（`instance`、`model`、`bounds`、`greedy`、`lns`、`solve`、`sim`、`dynamic`） | V2.3 模型、下界、混合貪婪、LNS、求解流程、模擬器與動態策略 |
| Python（新） | `strategy_v23.py` | 與 `strategy.py`／`analytics_warm_start.py` 相同的 `hc-scheduler-offline/0.3` 契約；兩種輸入（一般請求或含基準起始解）都接受 |
| Python（新） | `dynamic_replan_v23.py`、`dynamic_analysis_v23.py` | 與 V2.2 相同的 `hc-scheduler-dynamic/0.1` 契約與前置檢查（`read_problem`）；V2.3 模型、暖啟動、穩定性階段、1～8 workers |
| Python（小改） | `dynamic_contract.py` | `MAX_WORKERS` 常數（V2.2 維持 1；只有 V2.3 的程序提高） |
| Java | `SchedulerEngine`（新）、`SchedulerDemoConfiguration` | `V2_SCHEDULER_ENGINE`（`V23` 預設／`V22`）、`V2_SCHEDULER_REPLAN_WORKERS`（預設 2） |
| Java | `IntegratedDemoService`、`IntegratedDemoFixture` | V2.3 重排協定：偏差 ≥120 秒才重排；進行中的檢查以 ACTUAL 固定佔用送入重排、保留原時段；V2.2 協定完全保留 |
| Java | `InitialPlanComparison` | 每列回報 `engine` |
| Java | `DynamicReplanFlow` | 重排 worker 數上限 1→8（執行參數，不是場次事實） |
| Java 驗算器 | `OfflineStrategyValidator`、`SchedulerIndependentResultValidator`、`DynamicReplanVerifier` | **未修改**；V2.3 結果必須通過與 V2.2 完全相同的驗算 |
| 前端 | `v2OneClickApi.ts`、`initialComparisonModel.ts`、`InitialComparisonPanel.tsx` | 讀取並顯示「排程引擎：V2.3」 |
| 前端（新） | `V23ResearchPanel.tsx`、`public/v23-research-summary.json` | 分析頁的「V2.3 排程核心研究成果」（下界、100 人三次、動態比較；資料由原始紀錄產生） |
| 啟動器 | `tools/Start-IntegratedSchedulingDemo.ps1` | `-Engine V23|V22`、`-ReplanWorkers` |

Staff App、Patient App 不需要修改：它們讀取的計畫版本、下一站、確認碼流程與 API 形狀都沒有變；V2.3 只改變「計畫內容」與「何時重排」。

### 8.2 安全與既有保護

- 三端資料同步、角色權限、一鍵登入限制、排程版本、已完成紀錄、STALE_PLAN／REPLAYED 等既有機制都沒有修改。
- 重排期間若有新的觀測（完成），結果照舊視為過期丟棄並重新排入（V2.2 的並行安全規則保留）。
- 進行中的檢查保留原時段：`computeReplan` 對進行中的檢查使用原計畫時段，`store.activate` 因此不會看到被移動的已開始工作。
- Java 驗算器沒有放寬：初排仍逐位重算目標值與 Gap；動態仍逐列驗證候選範圍、固定佔用、路徑、容量。`V23ReplanProtocolRealFlowTest` 走 HTTP 驗證整個流程。

<!-- REGRESSION -->
