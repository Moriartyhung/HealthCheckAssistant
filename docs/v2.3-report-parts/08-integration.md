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

### 8.3 回歸測試

| 項目 | 結果 |
|---|---|
| 後端完整 `mvn test`（真實求解器測試開啟，預設 V2.3 引擎） | 1,565 項：0 失敗、1 錯誤、49 略過（Oracle 等需外部環境的測試）。唯一錯誤是 `IntegratedDemoConcurrentCompletionRealFlowTest` 的測試前提：它假設「第一個開始的檢查之後，一定有另一人的下一項較晚結束」，V2.3 的計畫不符合這個假設。已改為依計畫結束時間挑選，測試目的不變，修正後單獨重跑通過 |
| 產品實際路徑驗收（`V22SchedulingAcceptanceTest`，V2.3 引擎，10／30／50／100 人） | 每個策略都 `javaValidation=PASSED`、可套用；紀錄在 `acceptance-v23/` |
| V2.3 新增 Java 測試 | `SchedulerEngineTest`、`V23ReplanProtocolRealFlowTest`（HTTP 全流程：準時完成不重排、延誤完成時帶著進行中檢查重排、Java 驗算通過、進行中檢查完成）、`V23RealizedScheduleVerificationTest`（重驗全部模擬執行排程，並驗證 5 種竄改都會被拒絕） |
| 動態相關 Java（V2.3 引擎，含多目標第二階段後重跑） | DynamicRouteAnalysisTest 29、DynamicReplanIntegrationTest 52、IntegratedDemoReplanRealFlowTest 1、V23ReplanProtocolRealFlowTest 1、V23RealizedScheduleVerificationTest 2：85 個全部通過（mvn exit 0） | |
| Python | `test_dynamic_replan_v23.py`：V2.2 的全部動態契約案例改用 V2.3 求解，結果與預期相同 |
| 前端 | `tsc -b` 通過；`vitest` 42 個檔案 372 項通過、2 項略過（新增 `V23ResearchPanel.test.tsx`、引擎欄位測試） |

| 最終驗收（2026-12-10） | 雲端完整 `mvn test`（含真實求解器）1,568 項 0 失敗；Windows 完整 1,496 項 0 失敗＋真實求解器 155 項 0 失敗；Web 374 項；Android Patient 62、Staff 67 項；三端模擬器驗收。詳見 [V2.3 最終驗收報告](V2.3_FINAL_ACCEPTANCE_REPORT.md) §5～§6 |

V2.2 引擎（`-Dscheduler.engine=V22`、`V2_SCHEDULER_ENGINE=V22`）的程式路徑沒有改變：舊的建構子仍建立 V2.2 協定，`dynamic_contract.MAX_WORKERS` 在 V2.2 程序中仍是 1。
