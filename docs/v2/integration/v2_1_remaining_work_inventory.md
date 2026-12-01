# V2.1 剩餘開發盤點（2026-12-01 16:20 更新）

**依據：**
- 分支 `review/5d2-r2-path2`：`dad78dd` 時點，已包含 `main` 至 `c5afe6c` 為止的 PR #15、#16，以及 `feature/oracle-persistence` 的全部 Commit；PR #17 的兩個前端 Commit 不在本分支，前端內容另依 `main` 盤點。
- 實際程式碼與既有測試、`PROJECT_STATUS.md`、`docs/HANDOFF_TO_CLAUDE.md`、`frontend/src/api/v2/plannedEndpoints.ts`、Android／iOS 的 API 介面、Stage 07B 設計審查。

本文件只盤點，不改程式。已完成的演算法（OR-Tools 初排、動態重排、12 個動態情境、Oracle 快照整合）不列為待開發。

## A. 已完成的功能（有程式與測試）

| 功能 | 程式位置 | 驗證 |
| --- | --- | --- |
| 靜態初排：CP-SAT，四種策略（總等待、最大等待、Makespan、總延遲） | 固定原型 `scheduler-prototype`、`SchedulerDemoController` | Python 原型 481 項、Java 獨立驗算、Stage 04 人工驗收 |
| 動態重排：保留已完成與進行中的時段，Java 獨立驗算 | `scheduler-offline/dynamic_replan.py`、`DynamicReplanFlow`、`DynamicReplanVerifier` | 12 個動態情境（`Stage05fDynamicBenchmarkTest`） |
| 三角色整合展示 10／30／50／100 人：初排 → 套用 → WS1／WS2 → 自動重排、失敗保留與重試 | `IntegratedDemoController`／`IntegratedDemoService`（以 `PlanStore` 保存，預設 `InMemoryPlanStore`）、Web `pages/integrated/` | `IntegratedCohortScaleTest`、Web 測試；已合入 `main` |
| Android Patient／Staff App 串接整合展示（Debug 版） | `/integrated/mobile/*` | APK 建置；已合入 `main`（PR #16） |
| V1：受檢者查詢、下一站、管理、WS1／WS2 | `PatientController`、`NextExamController`、`Admin*`、`Ws1Controller`、`Ws2Controller` | 既有測試；Web、Android、iOS 都已串接 |
| V2 唯讀：規則與定義 A01–A08、場次 S01–S03、準備報告、Visit 列表 C02、Task 列表 C04 | `DefinitionController`、`SessionController`、`VisitReadController` | 既有測試（Visit／Task 需本機合成授權） |
| V2 場次建立（DRAFT） | `SessionCommandController` | 02E 驗收 |
| Oracle 讀取、證據閘門、Stage 05 完整草稿 | `OracleSchedulingReadRepository`、`OracleExecutionSnapshotService`、`OracleStage05DraftProjection` | 06D-6、5D-3 真實 JDBC |
| 06D-2 合成來源、兩輪讀取、完整 proof | `SyntheticSourceRegistry`、`SyntheticSnapshotAssembler` | 離線與真實 JDBC 驗收，PASS／CLOSED |

## B. 已完成但尚未串接的功能

| 功能 | 現況 | 缺少的串接 |
| --- | --- | --- |
| **P1** `GET /api/v2/sessions/{sessionId}/plan-state`、**P2** `POST …/tasks/{taskId}/start`、**P3** `POST …/tasks/{taskId}/complete`、**P4** `GET /api/v2/tasks/{taskId}/executions` | 已實作；W1 離線、W2 MockMvc＋Oracle、W3-HTTP 真實 HTTP 驗收 PASS。`OraclePlanStoreApiService` 建立在 `PlanStore` 介面上，但只有 Oracle 測試 profile 加上開關才會啟用；預設停用 | 沒有任何用戶端呼叫；本機展示 profile（`v2-local-dev`）沒有提供 |
| V2 Visit 列表 C02、Task 列表 C04 | 後端已有 | Web 的 `plannedEndpoints.ts` 標示 `frontendAvailable=false`；Android／iOS 有唯讀介面 |
| 整合展示的重排與套用 | `IntegratedDemoService` 已有重排、驗算與 `store.activate` | 沒有對外的 P5／P6 形式 API；只有展示用的 `/initial`、`/apply`、`/retry` |
| 用戶端 API 清單 | Web `plannedEndpoints.ts`、Android `StaffV2Api`、iOS 都有規劃中的路徑 | 清單已過時：D01（P4）標示「後端未實作」；Staff App 的開始與完成指向 D05／D07 路徑，不是已實作的 P2／P3 |

## C. 尚未實作的功能

| 功能 | 說明 |
| --- | --- |
| **P5** `POST /api/v2/sessions/{sessionId}/replans` | 伺服器端求解與驗算，產生候選；**未開始**。演算法與整合展示的重排已完成，缺的是 API |
| **P6** `POST /api/v2/sessions/{sessionId}/plans/{version}/activate` | 只能套用伺服器驗算過的候選；**未開始**，依賴 P5 |
| Visit 詳情 C03 `GET /api/v2/visits/{visitId}` | 後端與用戶端都沒有 |
| 登記受檢者 C01、報到 M4、排入 D04、中止 D08、結束受檢 #8、受檢者名冊 #11 | 後端沒有；Staff App 只有 `planned(...)` 佔位程式 |
| Web 使用 V2 API 的工作人員與管理端操作 | 目前 Web 三角色頁面使用展示 API，不使用 P1–P4 |
| Staff App 的 V2 開始與完成 | 佔位程式，沒有串接 |
| iOS 串接整合展示與 100 人排程 | 沒有（需要 Mac） |
| 100 人 HTTP／瀏覽器 WS1／WS2 自動化測試、峰值記憶體量測 | 沒有 |
| 重排「最少變動」目標 | 沒有（目前 100 人重排時，剩餘時段會平移） |

## D. 只涉及正式部署的功能（暫時凍結，原有正式驗收條件不取消）

- 06B：正式資料來源（正式 baseline、Supplement、D01、觀測與估計提供者、正式醫療政策），需老師或業務核定。
- Stage 07A 正式驗收（獨立 Instance／PDB）、正式 OraclePlanStore Bean 切換、V1／V2 切換時點（D-9）。
- 正式身分、scope 來源、站點人員角色與授權（目前只有本機合成授權）。
- TLS／HTTPS、Release 版部署、正式環境監控與備份。
- Oracle 環境下的 P5／P6（進入條件仍是 D01 與 Supplement 來源核定）。

## E. 100 人排程與動態排程的實際狀態

- **已完成：**
  - 10／30／50／100 人固定測試資料，初排、套用、WS1／WS2 觸發重排、失敗保留與重試。
  - Web 與兩個 Android App 共用同一份狀態。
  - 動態重排的 12 個情境全部通過。
- **已知限制：**
  - 100 人初排約 60–90 秒；重排約 12 秒，期間 WS1／WS2 回 `PLAN_NOT_ACTIVE`。
  - 只取得可行解，沒有證明是最佳解；沒有最少變動目標。
  - 100 人的 HTTP 與瀏覽器操作沒有自動化測試。
