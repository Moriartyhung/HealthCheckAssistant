# V2.1 剩餘開發盤點（2026-12-01）

依據：`review/5d2-r2-path2`（含 `main` 至 `c5afe6c` 與 `feature/oracle-persistence`）的實際程式碼與既有測試、`PROJECT_STATUS.md`、`docs/HANDOFF_TO_CLAUDE.md`、`frontend/src/api/v2/plannedEndpoints.ts`、Stage 07B 設計審查。本文件只盤點，不改程式。已完成的演算法不列為待開發。

## 1. 已完成的排程功能（有程式與測試）

| 功能 | 位置 | 驗證 |
| --- | --- | --- |
| 靜態初排（CP-SAT 原型，四種策略：總等待、最大等待、Makespan、總延遲） | `scheduler-prototype`（固定原型）、`SchedulerDemoController`、Stage 04 展示頁 | Python 原型 481 項、Java 獨立驗算；Stage 04 人工驗收 |
| 動態重排（`hc-scheduler-dynamic/0.1`，保留已完成與進行中的時段，Java 獨立驗算） | `scheduler-offline/dynamic_replan.py`、`DynamicReplanFlow`、`DynamicReplanVerifier` | Stage 05 的 12 個動態情境（`Stage05fDynamicBenchmarkTest`）、scheduler-offline 單元測試 |
| 三角色整合展示：10／30／50／100 人；初排 → 套用 → WS1／WS2 → 自動重排 | `IntegratedDemoController`／`IntegratedDemoService`、Web `integrated/`、`tools/Start-IntegratedSchedulingDemo.ps1` | `IntegratedCohortScaleTest`（100 人，約 6 分鐘，需 `-Dscheduler.cohort.python`）、Web 整合測試；已合入 `main`（PR #15、#16、#17） |
| Android 兩個 App 串接整合展示（Debug 限定） | `HealthCheckPatientAndroid`、`HealthCheckStaffAndroid`；後端 `/integrated/mobile/*` | APK 建置；已合入 `main`（PR #16） |
| Oracle 讀取與證據閘門（Facts → Stage 05 草稿） | `OracleSchedulingReadRepository`、`OracleExecutionSnapshotService`、`OracleStage05DraftProjection` | 06D-6A／6B／6C 離線測試；5D-3 真實 JDBC |
| 06D-2 Option 1 合成來源與共同讀視圖 | `SyntheticSourceRegistry`、`SyntheticSnapshotAssembler` | 離線與真實 JDBC 驗收（見 06D-2 文件） |
| Plan-Store P1–P4（Oracle 寫入事實） | `OraclePlanStoreApiController`（預設不啟用） | W1 離線、W2 MockMvc＋Oracle、W3-HTTP 真實 HTTP 驗收 PASS |

## 2. P1–P6 API 實作狀態

| API | 路徑 | 狀態 |
| --- | --- | --- |
| P1 | `GET /api/v2/sessions/{sessionId}/plan-state` | 已實作並驗收（W1／W2／W3-HTTP），**預設不啟用**；正式 OraclePlanStore Bean 未啟用 |
| P2 | `POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start` | 同上（冪等、版本衝突、CSRF） |
| P3 | `POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete` | 同上 |
| P4 | `GET /api/v2/tasks/{taskId}/executions` | 同上（唯讀） |
| P5 | `POST /api/v2/sessions/{sessionId}/replans` | **未開始**。重排演算法本身已完成（§1），缺的是伺服器端 API，以及正式 baseline／Supplement 來源與 D01 核定；06D-2 結案後，合成範圍的資料投影已具備 |
| P6 | `POST /api/v2/sessions/{sessionId}/plans/{version}/activate` | **未開始**，依賴 P5 |

## 3. 用戶端尚未串接的功能

| 用戶端 | 已串接 | 尚未串接 |
| --- | --- | --- |
| Web | V1 管理與 WS1／WS2；V2 規則（A01–A08）、場次（S01–S03、準備報告）；Stage 04／05 展示；三角色整合展示 | V2 Visit／Task 列表的後端已有（C02／C04），但 `frontendAvailable=false`；Visit 詳情（C03）、登記（C01）、報到（M4）、排入／開始／完成／中止（D04／D05／D07／D08）的**後端也尚未實作**；P1–P4 沒有任何用戶端呼叫。`plannedEndpoints.ts` 中 D01 仍標示「後端未實作」，但 P4 已實作，清單需要更新 |
| Patient App（Android） | V1 查詢；100 人整合展示（Debug） | V2 正式查詢；Release 版不含展示 |
| Staff App（Android） | V1 WS1／WS2；100 人整合展示（Debug）；V2 唯讀（場次／Visit／Task／Execution） | 報到、開始、完成仍是 `planned(...)` 佔位，等後端實作 |
| iOS（Patient／Staff） | V1 查詢與 WS1／WS2；V2 只有 In-Memory Demo | 沒有串接整合展示與 100 人排程（需 Mac 建置與驗證） |

## 4. 100 人排程與展示的完成狀態

- **已完成：**
  - 10／30／50／100 人固定 fixture、初排、套用、WS1／WS2 觸發重排、失敗保留與重試。
  - Web 三角色頁面、兩個 Android Debug App 串接。
- **已知限制**（`HANDOFF` A 節）：
  - 100 人初排約 60–90 秒；重排約 12 秒，期間 WS1／WS2 回 `PLAN_NOT_ACTIVE`。
  - 只取得 FEASIBLE（未證明最佳）；沒有「最少變動」目標，所以每次重排時間會平移。
  - 100 人的 HTTP／瀏覽器層 WS1／WS2 沒有自動化測試；峰值記憶體與輪詢回應大小沒有量測。

## 5. 12 月 16 日展示（建議，最終由專題負責人決定）

**必要**（都屬驗證與排練，不需要新演算法）：

1. 在展示機上以 `main` 重建環境（Initialize-SyntheticScheduler、10 人與 100 人後端、Web、兩個 Debug APK），完整排練一次「初排 → 套用 → App WS1／WS2 → 重排換版」。
2. 補做 100 人 HTTP／瀏覽器 WS1／WS2 的人工驗收紀錄，並量測展示機上的初排與重排時間；必要時以 30／50 人作為現場備案。
3. 準備展示說明：結果是 `SYNTHETIC / NOT_PUBLISHED`；100 人是可行解；重排期間會暫停；Oracle 部分以 06D-2／W3-HTTP 的驗收文件作為證據，不做現場寫入。
4. 決定 PR #18（`feature/oracle-persistence`）與 `review/5d2-r2-path2` 是否在展示前合入，或展示一律以 `main` 為準。

**非必要**（可展示時口頭說明）：Stage 05 獨立分析頁、06D-2 真實 JDBC 結果（以文件呈現）、iOS。

## 6. 可延後至正式部署的工作

- P5／P6 重排 API，以及 Web／App 的重排操作。
- 正式身分與 scope 來源、站點人員角色、正式授權（目前只有本機合成授權）。
- 06B 與正式資料來源：正式 baseline、Supplement、D01、觀測與估計提供者、正式醫療政策（需老師或業務核定）。
- 啟用正式 OraclePlanStore Bean；Stage 07A 獨立 Instance／PDB 驗收；V1／V2 切換時點（D-9）。
- V2 現場寫入 API（登記、報到、排入、開始、完成、中止）與用戶端串接；Visit 詳情 GET。
- Release 版 HTTPS 部署、iOS 串接、最少變動目標、100 人效能與記憶體量測。
