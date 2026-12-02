# V2.1 A1｜API 契約對齊修改清單（待 PR #18 Merge 後執行）

狀態：`DONE / PASS`（2026-12-02 20:06 驗收，分支 `feature/v2-api-alignment`，以 `main`＝`d89b8bf` 為基礎；實作 commit `2f3896f`）。第 1–8 節是執行前的清單（2026-12-01 16:30 準備）；實際結果與差異見第 9 節。

原則：
- 只把已存在的後端 API 接到正確的路徑與格式。
- 尚未實作的 API 保持「待完成」：不送出請求、不假裝成功，介面上的操作停用並清楚標示。
- C01、C03、M4、D04、D08、#8、#11 屬 V2.1 待完成功能（2026-12-01 16:25 決定），可依展示時程延後，不得標示為取消。

## 1. 後端實際契約（P1–P4）

| ID | 方法與路徑 | 請求 | 回應 | 啟用條件（A1 時點） |
| --- | --- | --- | --- | --- |
| P1 | `GET /api/v2/sessions/{sessionId}/plan-state` | — | `PlanStateResponse {sessionId, revision, epochAt, active{version, parentVersion, runId, solverStatus, javaValidation, slots[{taskId, offeringId, startSec, endSec}]}, planBasis, replanPending, completed[ExecutionView], inProgress[ExecutionView]}`；標頭 `X-HC-State-Rev` | 只有 `scheduler-oracle-test` profile 加上 `HC_PLANSTORE_ORACLE_ENABLED=true`；**本機展示 profile 要到 A2 才提供** |
| P2 | `POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start` | **沒有本文**（帶本文會被拒絕）；標頭 `Idempotency-Key`（最多 64 字）、`X-HC-State-Rev`、`X-HC-Plan-Version`；CSRF token 取自 `GET /api/v2/plan-store/csrf` | `CommandResponse {sessionId, taskId, outcome, revision, actualSec}` | 同上；需要角色 `ROLE_V2_READ`＋`ROLE_V2_EXECUTION_WRITE` |
| P3 | `POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete` | 同 P2 | 同 P2 | 同 P2 |
| P4 | `GET /api/v2/tasks/{taskId}/executions` | — | `TaskExecutionsResponse {taskId, sessionId, revision, status, executions[ExecutionView{taskId, status, planVersion, plannedSlot, startedSec, completedSec}]}` | 同 P1 |

注意：
- 設計審查（第 8 節）原本寫 P2／P3 本文帶 `{offeringId}`，但實作是**無本文**，時段取自現行計畫、時間取自伺服器。A1 以實作為準。
- P2／P3 以 **taskId** 為鍵，不是 executionId；開始前不會有 executionId。

## 2. Web（`frontend/src`）

| 位置 | 現況 | 修改 |
| --- | --- | --- |
| `api/v2/plannedEndpoints.ts` `listExecutions`（D01） | 路徑正確，但 `backendImplemented: false` | 改為 `true`，註明 P4；`frontendAvailable` 在 A2 完成前維持 `false` |
| 同檔 `startExecution`（D05）、`completeExecution`（D07） | 指向 `POST /api/v2/executions/{executionId}/start`、`…/complete`，後端沒有這兩個路徑 | 改為 P2／P3 的實際路徑與 taskId 鍵；`backendImplemented: true`；`frontendAvailable` 在 A2 前維持 `false` |
| 同檔新增 `planState`（P1） | 沒有 | 新增項目：`GET /api/v2/sessions/{sessionId}/plan-state` |
| 同檔 `getVisit`（C03）、`createVisit`（C01）、`checkIn`（M4）、`queueTask`（D04）、`abortExecution`（D08）、`finishVisit`（#8）、`patients`（#11） | `backendImplemented: false` | 保留 `false`，`note` 加上「V2.1 待完成（未取消）」；不改成已實作 |
| 同檔 `listVisits`（C02）、`listTasks`（C04） | 後端已有；`frontendAvailable: false` | 維持不變（需要可信 scope，展示 profile 的授權在 A2 決定） |
| `api/v2/httpVisitRepository.ts` | 所有寫入與 `listExecutions` 都回 `unavailable(...)` | 新增 `startTask(sessionId, taskId, stateRev, planVersion)`、`completeTask(...)`、`planState(sessionId)` 的 HTTP 實作（含 `Idempotency-Key`、CSRF、`X-HC-State-Rev` 與版本衝突錯誤對應）；在 `frontendAvailable=false` 時仍回 `unavailable`。`startExecution`／`completeExecution`（executionId）移除，或改為轉接 taskId 版本 |
| `api/v2/visitRepository.ts`（介面） | 以 executionId 開始與完成 | 介面改成 taskId 版本；新增 P1 型別 `PlanState`、`ExecutionView` |
| `pages/v2/visit/StationPage.tsx`、`VisitDetailPage.tsx`、`VisitRegisterPage.tsx` | 按鈕會呼叫未實作的方法，再顯示錯誤 | 依 `V2_ENDPOINTS[*].frontendAvailable` 停用按鈕並顯示「待完成」；開始／完成改呼叫 taskId 版本（A2 後啟用） |
| `pages/admin/V2VisitsPage.tsx` | 列出所有 `frontendAvailable=false` 的項目 | 不需改程式；確認清單文字顯示「待完成」 |
| 測試 `api/v2/contract.test.ts`、`httpVisitRepository.test.ts`、`VisitWorkspace.test.tsx` | 依舊路徑 | 更新：P1–P4 路徑與格式；未實作項目不送請求；停用狀態 |

三角色整合展示頁（`pages/integrated/`）目前使用展示 API（`/api/v2/scheduler-demo/integrated/*`），A1 不動，改接 V2 API 是 W1 的工作。

## 3. Android Staff App（`mobile-app/HealthCheckStaffAndroid`）

| 位置 | 現況 | 修改 |
| --- | --- | --- |
| `v2/data/remote/StaffV2Api.kt` `start`／`complete` | `POST api/v2/executions/{executionId}/start`、`…/complete`，本文 `CommandRequest`／`CompleteRequest` | 改為 `POST api/v2/sessions/{sessionId}/tasks/{taskId}/start`、`…/complete`，**不帶本文**，加入 `Idempotency-Key`、`X-HC-State-Rev`、`X-HC-Plan-Version`、CSRF 標頭；回應型別 `CommandResponse` |
| 同檔 `listExecutions` | 路徑正確；回應型別 `V2Page<V2Execution>` | 回應改為 `TaskExecutionsResponse`（P4 實際格式） |
| 同檔新增 `planState` | 沒有 | `GET api/v2/sessions/{sessionId}/plan-state` |
| 同檔 `checkIn`（M4）、`queueTask`（D04）、`abort`（D08） | 介面宣告了後端不存在的路徑 | 保留宣告並加註「V2.1 待完成」，或移到 `planned` 區；不得被呼叫 |
| `v2/data/remote/RemoteStaffV2Repository.kt` | `listVisits`、`listTasks`、`listExecutions`、`startExecution`、`completeExecution` 全是 `planned(...)` | `listExecutions`、開始、完成改為實作（taskId 版本，A2 後在展示 profile 可用）；`listVisits`／`listTasks` 依授權決定；`checkIn`／`queueTask`／`abortExecution`／`listPatients` 維持 `planned(...)`，訊息改為「V2.1 待完成」 |
| `v2/data/StaffV2Repository.kt`（介面） | executionId 版本 | 改成 taskId 版本，新增 `planState` |
| UI（站點操作畫面） | 呼叫 planned 方法後顯示 NotImplemented | 未實作的按鈕停用並標示「待完成」 |
| 測試 `VisitTaskReadContractTest.kt` 等 | 舊契約 | 新增 P1–P4 契約測試；未實作的方法不送請求 |

Debug 版的 100 人整合展示入口（`src/debug/.../IntegratedDemoClient.kt`）不動。

## 4. Android Patient App（`mobile-app/HealthCheckPatientAndroid`）

| 位置 | 現況 | 修改 |
| --- | --- | --- |
| `v2/data/remote/PatientV2Api.kt` `listExecutions` | 回應型別 `V2Page<V2Execution>` | 改為 `TaskExecutionsResponse` |
| `v2/data/remote/RemotePatientV2Repository.kt` | `findVisits`、`listTasks`、`listExecutions` 丟出 NotImplemented；`listPatients` 未規劃 | `listExecutions` 改為實作（A2 後可用）；`listPatients` 改標「V2.1 待完成（#11）」；`findVisits`／`listTasks` 依授權決定 |
| 測試 | 舊契約 | P4 格式契約測試 |

## 5. iOS（`ios-app/HealthCheckCore`，低優先，需要 Mac 驗證）

| 位置 | 現況 | 修改 |
| --- | --- | --- |
| `V2/StaffV2Repository.swift` | `listExecutions`、`checkIn`、`queueTask`、`startExecution`、`completeExecution`、`abortExecution` 都是 `planned(...)`，指向舊路徑 | 文字改為實際路徑（P2／P3／P4）；介面改 taskId 版本；實作留到 iOS 串接階段；`checkIn`／`queueTask`／`abortExecution` 標示「V2.1 待完成」 |
| `V2/PatientV2Repository.swift` | `listExecutions` 未實作 | 同上，路徑與格式改為 P4 |
| `V2/V2Models.swift` | `V2Execution` 舊格式 | 新增 `ExecutionView`／`TaskExecutionsResponse`／`PlanStateResponse` |

## 6. `mobile-app/openapi.json`

只有 V1 的 5 個路徑（`/api/ws1/check`、`/api/ws2/complete`、`/api/patients/{patientId}/next`、`/api/patients/{patientId}/exams`、`/api/admin/progress`）。新增 P1–P4 的路徑、標頭與回應 schema，並註明「需要 Plan-Store profile；A2 起本機展示 profile 也提供」。不收錄尚未實作的路徑。

## 7. 不在 A1 範圍

- 讓 P1–P4 在本機展示 profile 可用（A2）、P5／P6（A3）。
- Web 三角色頁面與 App 主流程改接 V2 API（W1、M1、M2）。
- C01、C03、M4、D04、D08、#8、#11 的後端實作：V2.1 待完成，A3 之後排程。

## 8. A1 驗收標準

- Web：`npm test`、`npm run build` 通過；契約測試涵蓋 P1–P4 的路徑、標頭與格式。
- Android：兩個 App 的單元測試通過，Debug APK 建置成功。
- iOS：修改只限路徑文字與型別；沒有 Mac 時列為「未驗證」。
- 搜尋三個用戶端，沒有任何可被觸發的呼叫指向後端不存在的路徑；未實作的操作一律停用，並標示「待完成」。

## 9. A1 執行結果（2026-12-01）

### 9.1 修改前後對照

| 項目 | 修改前 | 修改後 | 狀態 |
| --- | --- | --- | --- |
| P1 計畫狀態 | 三個用戶端都沒有 | `GET /api/v2/sessions/{sessionId}/plan-state`（Web `planState`、Android `planState`、iOS `V2PlanStoreEndpoints.planState`、OpenAPI） | 後端已實作，尚未啟用 |
| P4 執行紀錄（D01） | 路徑正確；標示「後端未實作」；Android 回應型別 `V2Page<V2Execution>` | 標示後端已實作；回應型別改為 `TaskExecutionsResponse`（Web `TaskExecutions`、Android／iOS `V2TaskExecutions`） | 後端已實作，尚未啟用 |
| P2 開始（D05） | `POST /api/v2/executions/{executionId}/start`（後端不存在），Android 帶本文 `CommandRequest` | `POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start`，無本文，標頭 `Idempotency-Key`、`X-HC-State-Rev`、`X-HC-Plan-Version`（可省略）、`X-HC-V2-CSRF`（Android 另送回 CSRF cookie） | 後端已實作，尚未啟用 |
| P3 完成（D07） | `POST /api/v2/executions/{executionId}/complete`（後端不存在），Android 帶本文 `CompleteRequest` | `POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete`，標頭同 P2 | 後端已實作，尚未啟用 |
| P2／P3 CSRF | 沒有 | `GET /api/v2/plan-store/csrf` | 後端已實作，尚未啟用 |
| C02 Visit 列表、C04 Task 列表 | Android 回「後端尚未提供」 | Android 改回「後端已提供，App 尚未啟用」；Web 不變 | 後端已實作，尚未啟用 |
| C01、C03、M4、D04、D08、#8、#11 | 「後端尚未實作」／「未規劃」 | 一律標示「V2.1 待完成（未取消）」；Web 正式模式按鈕停用並列出原因；Android／iOS 不送請求 | 尚未實作（V2.1 待完成） |
| `mobile-app/openapi.json` | 只有 V1 的 5 個路徑 | 新增 P1–P4 與 CSRF 共 5 個路徑、標頭與回應 schema；註明需要 Plan-Store profile；不收錄未實作路徑 | — |

Web 端點登錄表（`plannedEndpoints.ts`）新增 `endpointStatus()`，把每個端點歸為三種狀態之一：已開放、後端已實作但尚未啟用、尚未實作（V2.1 待完成）。管理頁的清單與各頁的「待完成」提示都用同一份資料。

### 9.2 與第 2–6 節清單不同的地方

- **Web `VisitRepository` 沒有加 `planState`。** P1–P4 的 HTTP 實作放在新的 `api/v2/planStoreApi.ts`（`createPlanStoreClient`）；`createHttpVisitRepository` 可選擇接收這個 client，`startTask`／`completeTask` 會轉交給它。畫面要讀 P1 時在 W1 接上。
- **Demo 保留以 executionId 操作的站點流程。** 共用介面只有 taskId 版本（`startTask`／`completeTask`）；Web 與 Android 的 Demo Repository 另外保留 `startExecution`／`completeExecution`，只供 Demo 與其測試使用。Demo 不需要 guard。
- **`listExecutions` 保留 Demo 格式。** Web 與 Android 的 `listExecutions` 仍回 Demo 站點流程的草案格式；正式 P4 格式另由 `taskExecutions`（Android）與 `planStoreApi.taskExecutions`（Web）提供。兩種格式的轉換留到 W1、M1、M2。
- **Android 以 `planStoreEnabled` 參數把關。** 預設為 `false`，A2 前一律回 `V2Error.NotEnabled`，不送請求；新增 `V2Error.NotEnabled` 與 `V2Error.InvalidResponse`。另外，Android 沒有 CookieJar，P2／P3 改為從 CSRF 回應的 `Set-Cookie` 取出 `HC_V2_PLANSTORE_CSRF`，再以 `Cookie` 標頭送回。
- **Android 畫面沒有改。** 正式模式在沒有可信認證時，第一步就回 `AuthUnavailable`，到不了站點按鈕；只有 Debug 版 Demo 畫面改呼叫 taskId 版本。正式畫面的停用與標示，在 App 改接 V2 API（M1、M2）時處理。
- **iOS 只做新增，不改既有 protocol requirement。** 新增 `V2PlanStore.swift`（型別與路徑常數）；taskId 版本的方法放在 protocol extension，一律丟出 `notImplemented`；並更新錯誤訊息裡的路徑文字。沒有 Mac 環境，所以**未驗證**。

### 9.3 驗收

- 不連線 Oracle，不重跑 5D-2、06D-2、W1–W3-HTTP；沒有修改後端程式；正式 OraclePlanStore 維持停用。
- 掃描三個用戶端：已經沒有以 executionId 開始或完成檢查的路徑。Android `StaffV2Api` 仍保留 M4、D04、D08 的宣告，但沒有任何程式呼叫。
- 驗收結果（2026-12-02 20:06，Windows，離線；commit `2f3896f`）：

  | 項目 | 結果 |
  | --- | --- |
  | Web `npm test` | 30 個測試檔全數通過；287 通過、1 略過（原本就略過）、0 失敗。其中 `planStoreApi.test.ts` 17、`contract.test.ts` 5（含 OpenAPI 對齊）、`isolation.test.ts` 11、`VisitWorkspace.test.tsx` 14 |
  | Web `npm run build` | 通過（`tsc -b` 與 `vite build`） |
  | Staff App | 單元測試 56 通過、0 失敗（其中 `PlanStoreContractTest` 10）；Debug APK 35,974,437 bytes；Release（unsigned）編譯通過 |
  | Patient App | 單元測試 42 通過、0 失敗（其中 `PlanStoreExecutionsContractTest` 3）；Debug APK 11,679,797 bytes；Release（unsigned）編譯通過 |
  | 路徑掃描 | 以 executionId 開始或完成檢查的路徑：0 |
  | 範圍檢查 | 只修改用戶端與本文件；`backend/` 沒有任何修改 |
  | iOS | 未建置（沒有 macOS／Xcode），列為**未驗證** |

- 第一次和第二次執行各發現測試或編譯錯誤（測試檔缺少右括號、Demo 引用了含 HTTP 實作的模組、OpenAPI 比對沒有區分方法、JUnit 測試方法不是 void、TypeScript 型別收窄、測試把「未取消」誤判為「取消」），修正後第三次執行全部通過；修正都已包含在 `2f3896f`。

### 9.4 A2 的準備情況

- 用戶端已就緒：A2 只要把 Web 的 `frontendAvailable`（`planState`、`listExecutions`、`planStoreCsrf`、`startTask`、`completeTask`）以及 Android 的 `planStoreEnabled` 打開，就會走第 9.1 節的實際契約，不需要再改請求格式。
- 後端要做的事：
  - `OraclePlanStoreApiController`、`OraclePlanStoreApiService`、`PlanStoreDirectory` 目前都是 `oracle` package 內的 package-private 類別，並綁定 `scheduler-oracle-test` profile 與 `HC_PLANSTORE_ORACLE_ENABLED`。A2 要讓 `v2-local-dev` 也能用，但不能改變 Oracle profile 的行為。
  - 要提供展示用的 `PlanStoreDirectory`：場次與 Task 取自整合展示資料，時間取自展示時鐘。
  - `IntegratedDemoService` 目前在內部直接 `new InMemoryPlanStore()`，要改成共用同一個實例。
  - 要為 `PlanStoreWriteSecurityConfiguration` 提供展示 profile 版本：沿用同一組 CSRF cookie 與標頭，以及本機合成身分。
- 啟用 P1–P4 時要一併確認：Android 模擬器經 `10.0.2.2` 連到主機時，後端看到的來源位址必須仍是 loopback，才能通過 P2／P3 的本機限制。

