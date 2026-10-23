# V2.0 前端完整交付摘要

日期：2026-10-23（Asia/Taipei）
分支：`feature/v2-complete-frontend`（基準 main `8771afb`，含 PR #2、#3、#4）
範圍：只修改 `frontend/`、`mobile-app/`、`docs/v2/`。沒有修改 Java、Oracle Schema、Migration 或後端權限設定。

API 分類：

- **A 類**：後端已實作，前端直接依正式契約串接。
- **B 類**：後端尚未實作。前端完成畫面、驗證、介面與合成測試，呼叫前即回「功能尚未開放」，**不產生任何假成功**。
- **C 類**：Android 沒有可信的身分認證。只完成架構，`NoTrustedV2Auth` 一律回傳 null，不把本機 HTTP Basic 開放給實機。

## 1. 已完成並可正式運作

| 端 | 功能 | API |
|---|---|---|
| Web | V2 場次列表、詳情、開場條件（既有） | A：S01、S02、S03 |
| Web | 準備缺件診斷（Preparation Report）：按「查看缺件診斷」才查詢；PASS／BLOCKED／UNKNOWN／NOT_EVALUATED 顯示為 通過／未通過／無法判斷／尚未評估；未知值顯示「尚待確認(X)」；sourceRef 只以純文字顯示 | A：02F-1 |
| Web | 正式模式 `/admin/v2/visits/*`：讀取場次、檢查定義、站點、服務（真實 GET）；本機 Basic 登入、登出與 pagehide 清除憑證；不使用任何 Demo 資料 | A：S01、A01–A08 |
| Web | 統一錯誤處理 `V2ApiError`：401／403／404／409／422／500／網路中斷／功能未開放，各有中文標題與說明；只保留安全的錯誤碼與 UUID requestId | — |
| Android 兩端 | Repository／Retrofit 架構移到 `main`，Release 也能編譯；`V2Error` 對應 401／403／404／409／422／5xx／離線 | A：S01、S02、規則查詢（需可信認證後才會實際呼叫） |
| 全部 | V1 功能（QR、WS1、WS2、V1 管理頁）保留不變 | — |

## 2. 畫面已完成，等待後端 API

這些功能在 Demo 模式（Web `npm run dev:demo` 的 `/demo/v2`、Android Debug 版的 V2 Demo）可以完整操作。正式模式則顯示「功能尚未開放」，不會呼叫 API，也不會回傳假成功。

| 端 | 功能 | 等待的 API |
|---|---|---|
| Web | 受檢者列表：搜尋、狀態篩選、分頁（每頁 10 筆）、載入中／空資料／錯誤 | C02／V01 |
| Web | 登記表單：場次選擇（DRAFT 禁止）、受檢者（名冊無法取得時改手動輸入，≤ 20 bytes）、檢查需求與 variantCode | C01／W03、受檢者名冊（#11） |
| Web | 受檢者詳情：必做／選做分區、各項目的執行紀錄、進度 | C03、C04、D01 |
| Web | 站點作業：排入、開始、完成、中止（需確認並填原因）；防止重複送出；409 衝突顯示 | D04、D05、D07、D08 |
| Patient | 場次資訊、基本資料、必做／選做分區、進度與提醒；載入中、離線、空資料、錯誤與重試 | V01、C04、D01、名冊 |
| Staff | 站點選擇與資訊、待處理項目、狀態顯示；報到、排入、開始、完成、中止；確認對話框與防重複送出；403、場次未開放、409 衝突 | M4、D04、D05、D07、D08 |

Android Debug Demo 有「情境」切換：Patient 為 正常／無資料／網路離線／權限不足／伺服器錯誤／正式 API；Staff 為 正常／權限不足／衝突／網路離線／伺服器錯誤／正式 API。「正式 API」情境會顯示認證尚未提供（C 類）。

## 3. 待決策事項（前端沒有自行核定）

- FIRST／LAST 首末服務的補齊規則。
- 中止後 Task 的狀態、重試方式與 attemptNo 規則。
- 完成條件與結束受檢（FINISHED）的 API。
- 進度（progress）的計算方式與是否放在 DTO。
- Visit 是否附 patientName、受檢者名冊來源（#11）。
- 「先登記再開場」與「只有 OPEN 可登記」的衝突。Demo 目前禁止 DRAFT 登記。
- Android 的可信身分認證與站點身分。
- 依站點查詢待處理項目的 API（#9）。
- `demandSourceRef` 在 Schema 中沒有對應欄位。

以上規則在 Demo 中的做法只是暫定，詳見 `docs/v2/android/01_web_android_dto_diff.md` 第 4 節。

## 4. DTO／契約

- 新增共用列舉與欄位清單：`docs/v2/contracts/v2-enums.json`。Web（`contract.test.ts`）與兩個 Android App（`V2ContractTest`）都用這份檔案比對型別與欄位，也會解析 `docs/v2/phase-02f/examples` 目錄下的 JSON 範例。
- 所有 ID、revision、occurrenceNo、attemptNo 一律使用十進位字串。Web 已從 number 改為 string。
- Visit 不含 patientName（Web 已移除）。
- SOLVER_NOT_IMPLEMENTED 的 severity 統一為 `BLOCKER`。
- Web 的執行紀錄改成依 task 查詢（`listExecutions(taskId)`），與 Android 及 D01 一致。

## 5. 測試結果

| 項目 | 結果 |
|---|---|
| React `npm test` | 22 個檔案、150 個測試全部通過（最後一次修改後重跑） |
| React `npm run build` | 成功 |
| Patient `assembleDebug testDebugUnitTest compileReleaseKotlin` | BUILD SUCCESSFUL，21 個測試通過 |
| Staff `assembleDebug testDebugUnitTest compileReleaseKotlin` | BUILD SUCCESSFUL，27 個測試通過 |

測試涵蓋：

- DTO 一致性
- DRAFT 禁止登記
- 403、404、409、422、500
- 空資料
- 網路中斷
- 未實作端點不送出請求
- Demo 與正式模式隔離（isolation test）
- Release 版不含 Demo（`V2DemoEntry.AVAILABLE=false`）
- V1 既有測試

整個流程不需要 Oracle。

手動驗收（2026-10-23）：

- 網頁 Demo（`npm run dev:demo`）：搜尋與篩選、DRAFT 阻擋登記、登記流程、必做／選做分區、排入／開始／完成／中止（含確認與原因必填）、連按不重複送出、跨站衝突訊息、375px 手機寬度皆正常；全程 `/api/` 請求數為 0。
- 正式頁 `/admin/v2/visits` 在 Demo 模式下停用，不顯示 Demo 資料。
- Android 模擬器（Patient）：V1 主畫面保留；必做／選做分區、進度與提醒、網路離線（含重試）、權限不足 403 皆正常。
- Android 模擬器（Staff）：V1 掃描與 WS1 主畫面保留；DRAFT 停用所有站點操作；完成檢查前有確認對話框；資料衝突 409 顯示錯誤，資料不被改動。

## 6. 需要後端提供的 API

| 優先 | ID | 方法與路徑 | 用途 |
|---|---|---|---|
| 1 | C02／V01 | GET `/api/v2/sessions/{sessionId}/visits` | 受檢者列表 |
| 1 | C03／V02 | GET `/api/v2/visits/{visitId}` | 受檢者詳情 |
| 1 | C04／V03 | GET `/api/v2/visits/{visitId}/tasks` | 檢查項目 |
| 1 | D01 | GET `/api/v2/tasks/{taskId}/executions` | 執行紀錄 |
| 2 | C01／W03 | POST `/api/v2/sessions/{sessionId}/visits` | 登記受檢者 |
| 2 | M4 | POST `/api/v2/visits/{visitId}/check-in` | 報到 |
| 2 | D04 | POST `/api/v2/tasks/{taskId}/executions` | 排入站點 |
| 2 | D05 | POST `/api/v2/executions/{executionId}/start` | 開始檢查 |
| 2 | D07 | POST `/api/v2/executions/{executionId}/complete` | 完成檢查 |
| 2 | D08 | POST `/api/v2/executions/{executionId}/abort` | 中止檢查 |
| 3 | #11 | 未規劃 | 受檢者名冊 |
| 3 | #8 | 未規劃 | 結束受檢 |
| 3 | #9 | 未規劃 | 依站點查詢待處理項目 |
| 3 | — | 未規劃 | Android 可信認證（C 類） |

前端的端點清單集中在 `frontend/src/api/v2/plannedEndpoints.ts`。後端完成某個端點後，只要把它改為 `implemented: true`，並在 `httpVisitRepository.ts` 補上呼叫即可。

## 7. 待正式後端整合

以下事項來自 PR #5 的 Codex 審查。本輪**沒有啟用**任何尚未開放的功能，也沒有修改 Java 或 Oracle。

| 項目 | 現況 | 後端開放後前端要做的事 |
|---|---|---|
| Visit／Task 正式 API | 前端仍回「功能尚未開放」（`plannedEndpoints.ts` 中 `implemented: false`） | 依正式 DTO 接入 `httpVisitRepository.ts` |
| Web 獨立 `listTasks` | 目前 `getVisit` 一次回傳 Visit 與 tasks（Demo 用） | 對應 C04 `GET /api/v2/visits/{visitId}/tasks`，在 `VisitRepository` 新增獨立 `listTasks(visitId)` |
| Android 集合的父資源識別 | 集合只保留項目本身 | 回傳集合時保留父資源 ID（例如 tasks 所屬的 visitId、executions 所屬的 taskId），避免跨受檢者混用 |
| patientId 查詢與授權 | Patient App 以 patientId 查詢只用於 Demo | 不能把 patientId 當成身分證明；正式查詢必須搭配可信身分授權（C 類） |
| 權限與資料範圍 | 前端只做顯示層限制 | 正式查詢需符合 `V2_READ`、`V2_VISIT_READ`；DRAFT 場次需 `V2_PREVIEW`；並套用伺服器端的資料範圍限制。前端只負責顯示 403 與範圍外 404，不自行判斷權限 |

### 已修正：正式場次查詢的分頁（PR #5 Codex P2）

- `VisitRepository.listSessions(page)` 回傳後端的 `items`、`total`、`page`、`size`，不再固定第 0 頁。
- 新增 `getSession(sessionId)`：網址指定的場次不在目前頁面時，以單筆查詢載入。
- 場次選單新增「上一頁場次／下一頁場次」；翻頁不會改變已選場次。
- 網址指定的場次查不到時顯示錯誤，**不會默默改選其他場次**。
- 認證、DRAFT 限制與錯誤處理維持不變。
