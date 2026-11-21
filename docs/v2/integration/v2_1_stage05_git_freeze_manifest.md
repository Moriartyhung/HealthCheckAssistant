# V2.1 Stage 05｜Git 定版清單

本清單基準為 `review/v2.1-scheduler-demo` 的 `a76d698eed3243e48576f71d40cb15c838616ff3`。定版前共 46 份交付檔案，包含 6 份已修改、40 份未追蹤，暫存區為空。第五階段為有條件驗收通過，人工確認 16 項，含使用者現有截圖確認的 `NOT_PUBLISHED` 標示。HTTP 409 自動化通過，人工專項維持 `PENDING_MANUAL_ACCEPTANCE`。使用者已授權依下列三組範圍提交。 [第五階段驗收報告](v2_1_stage05_dynamic_rescheduling_acceptance.md#人工驗收紀錄)

以下路徑相對於 Git 根目錄，依 A → B → C 的順序逐檔選取。已含 05F 增補的既有測試檔隨 B 的實作一同整理，C 聚焦獨立驗收工具、報告及定版資料。A 維持歷史人工報告範圍。

## A｜第四階段 Chrome 驗收補記（1 份）

建議 Commit Message 為 `docs(v2): record stage 04 Chrome acceptance recheck`。

```text
docs/v2/integration/v2_1_stage04_scheduler_demo_acceptance.md
```

## B｜第五階段動態排程、契約、展示與回歸（39 份）

建議 Commit Message 為 `feat(v2): add synthetic dynamic scheduling demo`。

```text
backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicReplanFlow.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicReplanVerifier.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicRouteAnalysis.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicRouteProjection.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/SyntheticT11Assessment.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/DynamicDemoCatalog.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/DynamicDemoController.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/DynamicDemoService.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/SchedulerDemoConfiguration.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/SchedulerDemoService.java
backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/SchedulerDemoWorker.java
backend/src/main/resources/scheduler-demo-dynamic.json
backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/DynamicReplanIntegrationTest.java
backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/DynamicRouteAnalysisTest.java
backend/src/test/java/com/healthcheckassistant/v2/scheduling/demo/DynamicDemoApiTest.java
docs/v2/integration/v2_1_stage05a_dynamic_rescheduling_contract.md
docs/v2/integration/v2_1_stage05a_open_decisions.md
docs/v2/integration/v2_1_stage05a_scenario_test_plan.md
docs/v2/integration/v2_1_stage05a_state_observation_matrix.md
docs/v2/integration/v2_1_stage05b_offline_dynamic_rescheduling.md
docs/v2/integration/v2_1_stage05c_next_station_and_metrics.md
docs/v2/integration/v2_1_stage05d_dynamic_demo_api.md
docs/v2/integration/v2_1_stage05e_admin_dynamic_demo.md
frontend/src/api/v2SchedulerDemoApi.ts
frontend/src/api/v2SchedulerDynamicDemoApi.test.ts
frontend/src/api/v2SchedulerDynamicDemoApi.ts
frontend/src/pages/admin/SchedulerTimeline.tsx
frontend/src/pages/admin/V2SchedulerDemoPage.tsx
frontend/src/pages/admin/V2SchedulerDynamicDemo.test.tsx
frontend/src/pages/admin/V2SchedulerDynamicDemo.tsx
frontend/src/pages/admin/V2SchedulerDynamicResult.tsx
frontend/src/pages/admin/v2SchedulerDemo.css
frontend/tests/scheduler-dynamic-chrome.mjs
scheduler-offline/dynamic_analysis.py
scheduler-offline/dynamic_contract.py
scheduler-offline/dynamic_replan.py
scheduler-offline/generate_dynamic_demo_fixtures.py
scheduler-offline/test_dynamic_replan.py
scheduler-offline/test_dynamic_wire.py
```

## C｜第五階段整合驗收、規模與人工定版（6 份）

建議 Commit Message 為 `test(v2): record stage 05 integration and acceptance evidence`。

```text
backend/src/test/java/com/healthcheckassistant/v2/scheduling/demo/Stage05fDynamicBenchmarkTest.java
docs/v2/integration/v2_1_stage05_dynamic_rescheduling_acceptance.md
docs/v2/integration/v2_1_stage05_git_freeze_manifest.md
docs/v2/integration/v2_1_stage05_manual_acceptance_runbook.md
scheduler-offline/test_dynamic_acceptance.py
scheduler-offline/verify_dynamic_demo_live.py
```

## 授權後的檢查順序

1. 確認操作者的逐項結果、異常複驗及照片／影片索引，另外確認 Git 提交授權。驗收證據以索引記錄，原始畫面留在版本庫外。
2. 用 `git branch --show-current`、`git rev-parse HEAD`、`git status --short --untracked-files=all`、`git diff --cached --name-only`、`git diff --check` 核對基準及範圍。若授權時工作樹已有變動，先重做清單比對。
3. 每組只對上述實際路徑使用 `git add -- <明確路徑>`。每次檢查 `git diff --cached --name-only`、`git diff --cached --stat`、`git diff --cached --check`，並閱讀暫存 diff。共用測試跟隨其引用的實作。
4. 排除 `backend/target` 的封裝、日誌、規模原始數據與本機 Python、`frontend/dist`、`node_modules`、IDE／環境設定、Chrome profile、Cookie、帳密、HAR 及驗收影像。只有版本化合成 fixture 可隨程式提交。

本次授權範圍為本分支的三組本機提交。 [人工驗收手冊](v2_1_stage05_manual_acceptance_runbook.md)
