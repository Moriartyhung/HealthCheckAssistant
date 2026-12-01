# V2.1 A1｜API 契約對齊修改清單（待 PR #18 Merge 後執行）

狀態：`PREPARED / NOT_STARTED`（2026-12-01 16:30，Asia/Taipei）。本文件只列出修改內容，沒有修改任何用戶端程式。依據是 `review/5d2-r2-path2` 的實際程式碼。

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
