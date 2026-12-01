# V2.1 Stage 07B｜OraclePlanStore 正式 API 接線設計審查（2026-11-29）

範圍：只閱讀程式碼並撰寫設計，依據 `feature/oracle-persistence` 的 7be9327。本輪沒有修改產品程式，沒有新增或啟用 Spring Bean，沒有連線 Oracle，也沒有執行 DDL、DML 或 GRANT。100 人合成展示不受影響。PR #18 不 Merge。06D-2、06B、5D-2 維持 BLOCKED。

## 0. 結論

1. **可以接線，但只限隔離測試環境。** `OraclePlanStore` 的寫入語意已在 Oracle 開發環境累計驗證 11 項，可以先用一個預設關閉、只在 `scheduler-oracle-test` 下才建立的 Bean，提供「開始檢查、完成檢查、查詢狀態」三個 API。
2. **重新排程 API 目前受阻擋。** 求解需要正式來源的 Stage 06 baseline 與 Stage 05 補充資料（`OracleStage05DraftProjection` 規定必須由可信 Supplement 提供），而 CHECKED_IN 受檢者的求解資格（D01）也尚未核定。
3. **正式環境切換受阻擋。** `OraclePlanStore` 依設計只接受 `HEALTH_CHECK_TEST`，正式 Reader／Writer 權限待 06B，正式身分與授權也尚未定案。
4. **100 人展示可以完全不受影響。** 展示服務在建構子內自行 `new InMemoryPlanStore()`，不經由 Spring 注入。它的 scope 是 `integrated-demo:<規模>`，不是數字，`OraclePlanStore` 一定拒絕，兩者在設計上不會混用。

## 1. 現況盤點

### 1.1 後端（Spring Boot）

| 元件 | 位置 | 啟用條件 | 狀態來源 | 說明 |
| --- | --- | --- | --- | --- |
| `IntegratedDemoController` | `v2/scheduling/demo` | profile `v2-local-dev` 且 `V2_SCHEDULER_INTEGRATED_ENABLED=true` | `IntegratedDemoService` | `/api/v2/scheduler-demo/integrated`：`GET /`、`POST /initial`、`/apply`、`/ws1`、`/ws2`、`/retry`；Android：`GET /mobile/directory`、`/mobile/patients/{id}`、`/mobile/stations/{id}`、`POST /mobile/ws1`、`/mobile/ws2` |
| `IntegratedDemoService` | 同上 | `@Lazy` Bean，另須 `SchedulerDemoAccess.enabled`（`V2_SCHEDULER_DEMO_ENABLED`、loopback、本機身分） | 記憶體＋內建 `InMemoryPlanStore` | 100 人展示的唯一狀態來源 |
| `SchedulerDemoConfiguration` | 同上 | 同上 | — | 建立展示 Bean；展示模式另建一個一律拒絕連線的 `DataSource`，關閉所有 JDBC 路徑 |
| `SchedulerDemoController`、`DynamicDemoController` | 同上 | 展示開關 | 各自的記憶體 | Stage 05 分析頁，不使用 PlanStore |
| `PlanStore`（介面） | `v2/scheduling/persistence` | — | — | `load`／`activate`／`start`／`complete`；Outcome 11 種；`Stale`、`Refused` |
| `InMemoryPlanStore` | 同上 | 不是 Bean | JVM 記憶體 | 同一個實例內可以重建服務，JVM 重啟後就消失 |
| `OraclePlanStore` | `v2/scheduling/oracle` | **不是 Bean**；只有 package-private 的 `forTestOwner` 工廠 | Oracle `HEALTH_CHECK_TEST` | 只接受 `HEALTH_CHECK_TEST`，scope 必須是數字的場次 ID |
| `OracleSchedulingConfiguration` | 同上 | profile `scheduler-oracle-test` 或 `scheduler-oracle-production` | — | 只建立唯讀的 `OracleSchedulingReadRepository`；用 `SCHEDULER_ORACLE_*` 建立 `DriverManagerDataSource`；兩個 profile 同時存在時拒絕啟動 |
| `OracleExecutionSnapshotService`、`OracleTrustedReadAdapter`、`OracleStage05DraftProjection` | 同上 | 不是 Bean（沒有安裝預設授權來源） | — | 06D 的唯讀投影；求解輸入需要可信 Supplement |
| V1 `Ws1Controller`、`Ws2Controller`、`NextExamController` | `ws1`、`ws2`、`next` | 一律啟用 | V1 `HEALTH_CHECK`（`spring.datasource`） | `POST /api/ws1/check`、`POST /api/ws2/complete`（消耗確認碼並完成 PATIENT_EXAM）、`GET /api/patients/{id}/next` |
| V2 唯讀 API | `v2/session`、`v2/visit`、`v2/definition` | 安全設定：`/api/v2/**` 的 GET 需要 `V2_READ` | V2 唯讀 Repository | S01–S03、02F-1、C02／V01、C04／V03、A01–A08 |
| `SessionCommandController` | `v2/session` | `SessionPreparationPolicy` | V2 寫入 Repository | `POST /api/v2/sessions`（建立草稿場次） |
| `V2ExceptionHandler` | `v2/common` | 套用在 `com.healthcheckassistant.v2` | — | 統一回傳 `{code, message, requestId, details}`；500 以上只記錄型別與 SQL 錯誤碼，不記錄 SQL 內容與參數 |

### 1.2 前端與 Android

| 用戶端 | 目前呼叫 | 已宣告但後端未實作 |
| --- | --- | --- |
| Web（`frontend/src`） | V1 `ws1/check`、`ws2/complete`、`patients/{id}/next`；V2 唯讀 API；整合展示 `/api/v2/scheduler-demo/integrated/*`（只在 DEV 建置） | `plannedEndpoints.ts`：D01 `GET /api/v2/tasks/{taskId}/executions`、D04 `POST /api/v2/tasks/{taskId}/executions`、D05 `POST /api/v2/executions/{executionId}/start`、D07 `.../complete`、D08 `.../abort`、M4 `POST /api/v2/visits/{visitId}/check-in`（全部標示 `backendImplemented: false`） |
| Android 工作人員端 | V1 `ws1`、`ws2`；V2 唯讀 API；整合展示（只在 debug 建置） | Retrofit 已宣告 D01、D04、D05、D07、D08、M4 |
| Android 受檢者端 | V1 `patients/{id}/exams`、`next`；V2 唯讀 API；整合展示（只在 debug 建置） | D01 |

**重點：** Web 與 Android 都已經按照「以 Execution ID 為主」（D04 排入 → D05 開始 → D07 完成）預留介面。`OraclePlanStore` 則是「以 Task 為主」：start 當下才建立 Execution，而且明確拒絕 `QUEUED`。兩者不一致，見決策 D-1。

## 2. 100 人合成展示的資料流與生命週期

- **資料流：** Web／Android → `IntegratedDemoController` → `IntegratedDemoService`（`synchronized` 單例）→ Python Solver 子程序（初排 `strategy.py`、重排 `dynamic_analysis.py`）→ Java 驗算 → `InMemoryPlanStore`。
- **狀態：** `NEW → INITIAL_RUNNING → INITIAL_READY/INITIAL_FAILED → ACTIVE → REPLANNING → ACTIVE/REPLAN_FAILED → COMPLETE`。
- **初排：** `POST /initial` 在背景求解 → `POST /apply`（帶版本標頭）呼叫 `store.activate`。
- **WS1（`/ws1`）：** 只做資格判斷，產生確認碼存在記憶體，不寫入 store。
- **WS2（`/ws2`）：** 同一個請求內依序呼叫 `store.start`（模擬開始時間等於排程開始時間）和 `store.complete`（模擬結束時間），成功後才更新記憶體，並自動排入重排。
- **重排：** 背景求解；成功時呼叫 `store.activate`，失敗時狀態變成 `REPLAN_FAILED`（錯誤碼 `PERSISTENCE_CONFLICT` 等），可用 `/retry` 重試。
- **重啟行為：**
  - 同一個 store 實例上重新建立服務：還原已套用的排程、已完成項目與已用確認碼。若還原時發現仍欠一次重排，狀態變成 `REPLAN_FAILED / REPLAN_INTERRUPTED`；進行中的開始維持待完成（`IntegratedDemoRestartTest` 8 項已驗證）。
  - JVM 重啟：store 是在服務建構子內建立的，所有狀態都會消失，回到 `NEW`。這符合目前「只記憶體」的設計。
  - 不保存的項目：尚未套用的候選排程、WS1 確認碼、執行中的求解。
- **與資料庫隔離：** 展示模式的 `DataSource` 一律拒絕連線。展示不讀也不寫任何 Oracle。

## 3. Spring Bean 啟用條件設計（本輪不實作）

**目標：** 預設不建立任何寫入 Oracle 的 Bean；展示模式完全不變；設定錯誤就拒絕啟動，不靜默降級。

建議新增一個設定類別（例如 `OraclePlanStoreConfiguration`），條件如下：

| 條件 | 設計 |
| --- | --- |
| Profile | 只允許 `scheduler-oracle-test`。`scheduler-oracle-production` 時不建立（加上 `forTestOwner` 本來就會拒絕 `HEALTH_CHECK`） |
| 開關 | `HC_PLANSTORE_ORACLE_ENABLED=true`（`@ConditionalOnProperty`，`matchIfMissing=false`） |
| 互斥 | 同時有 `v2-local-dev` profile 或 `V2_SCHEDULER_INTEGRATED_ENABLED=true` 時拒絕啟動（丟出例外），避免展示與 Oracle 寫入同時存在 |
| 連線 | 使用專用的 Writer 設定（例如 `SCHEDULER_ORACLE_WRITER_URL／USERNAME／PASSWORD`），不沿用 Reader 帳號。啟動時檢查 Writer 帳號不是 SYS／SYSTEM／Owner／Reader（沿用 IT Guard 的規則），並以 `SYS_CONTEXT` 確認 `CURRENT_SCHEMA` |
| 交易 | 專用的 `DataSourceTransactionManager`（Bean 名稱限定），不成為全域 `@Primary`，避免影響 V1 的 `spring.datasource` 交易 |
| Bean 型別 | 以具體型別 `OraclePlanStore` 或限定名稱提供，**不註冊為 `@Primary PlanStore`**；`IntegratedDemoService` 繼續自行建立 `InMemoryPlanStore`，不改成注入 |
| 預設行為 | 沒有開關時不建立任何新 Bean，新的 API Controller 也不存在（`@ConditionalOnBean`），回傳 404 |

**驗證方式（W1 離線）：** 用 `ApplicationContextRunner` 測試各種 profile 與開關組合：預設、只開開關、只開 profile、與展示同時開啟、production profile。確認只有「test profile 加上開關」這一組會建立 Bean，與展示同時開啟時啟動失敗，而預設啟動的 Bean 清單與現在完全相同。

## 4. API 接點設計

### 4.1 現有 API（不變）

| API | 狀態來源 | 處理 |
| --- | --- | --- |
| V1 `POST /api/ws1/check`、`POST /api/ws2/complete`、`GET /api/patients/{id}/next` | V1 `HEALTH_CHECK` | 不改，不接 `OraclePlanStore`，不做雙寫 |
| `/api/v2/scheduler-demo/integrated/*` | 記憶體 | 不改 |
| V2 唯讀 S01–S03、V01、V03、A01–A08 | V2 唯讀 Repository | 不改 |

### 4.2 建議新增（W1 實作、W2 隔離測試；需要授權）

採「以 Task 為主」的路徑，與 `OraclePlanStore` 的語意一致（見決策 D-1）：

| 編號 | 方法與路徑 | 對應 | 請求 | 回應 |
| --- | --- | --- | --- | --- |
| P1 | `GET /api/v2/sessions/{sessionId}/plan-state` | `load()` | — | `revision`、現行排程（版本、上一版、時段）、`planBasis`、已完成（開始與完成時間）、進行中、`replanPending` |
| P2 | `POST /api/v2/sessions/{sessionId}/tasks/{taskId}/start` | `start()` | 標頭 `Idempotency-Key`（不超過 64 字元）、`X-HC-State-Rev`、`X-HC-Plan-Version`；本文 `{offeringId}`（必須等於現行時段） | `{outcome, revision}` |
| P3 | `POST /api/v2/sessions/{sessionId}/tasks/{taskId}/complete` | `complete()` | 同 P2 | 同 P2 |
| P4 | `GET /api/v2/tasks/{taskId}/executions`（沿用 D01 路徑） | 由 `load()` 投影 | — | 該 Task 的 Execution 與 Event；只讀 |

- 實際時間預設取伺服器（資料庫）時鐘，轉成相對場次起點的秒數（決策 D-2）。用戶端不能指定未來時間，`OraclePlanStore` 也會以 `INVALID_TIME` 拒絕。
- `payloadHash` 由伺服器以標準化後的請求內容計算，`requestKey` 取自 `Idempotency-Key`，`actor` 取自已驗證的身分，不接受用戶端自填。
- 場次不存在時，`load()` 回傳空狀態而不是錯誤，所以 P1–P4 必須先另外查證場次存在，不存在時回 404。

### 4.3 預留，但目前受阻擋

| 編號 | 路徑 | 阻擋原因 |
| --- | --- | --- |
| P5 | `POST /api/v2/sessions/{sessionId}/replans`（伺服器求解、Java 驗算，產生候選） | Stage 06 baseline 正式來源、Stage 05 Supplement、CHECKED_IN 求解資格（D01）尚未核定 |
| P6 | `POST /api/v2/sessions/{sessionId}/plans/{version}/activate` | 依賴 P5；用戶端不能自行上傳時段，`activate` 只接受伺服器驗算過的候選 |
| D04／D05／D07／D08 | Execution 路徑 | `QUEUED` 政策未決（`OraclePlanStore` 會拒絕），中止語意未定 |
| M4 | `POST /api/v2/visits/{visitId}/check-in` | 報到需要真實的 `CHECKED_IN_AT` 與正式身分；目前沒有任何寫入 Visit 的權限 |

## 5. 錯誤與 HTTP 狀態碼對應

格式沿用 `V2ErrorResponse {code, message, requestId, details}`。

| 來源 | 結果 | HTTP | code |
| --- | --- | --- | --- |
| start／complete | `APPLIED` | 200 | —（回傳 `outcome`、`revision`） |
| start／complete | `REPLAYED` | 200 | —（`outcome=REPLAYED`，冪等重送） |
| start／complete | `KEY_REUSED` | 409 | `IDEMPOTENCY_KEY_REUSED` |
| start | `ALREADY_STARTED` | 409 | `ALREADY_STARTED` |
| start／complete | `ALREADY_COMPLETED` | 409 | `ALREADY_COMPLETED` |
| complete | `NOT_STARTED` | 409 | `NOT_STARTED` |
| start／complete | `STALE_PLAN` | 409 | `STALE_PLAN`（與展示和前端既有處理一致；用戶端需重新查詢 P1） |
| start／complete | `NOT_IN_PLAN` | 409 | `NOT_IN_PLAN` |
| start／complete | `INVALID_TIME` | 422 | `INVALID_TIME` |
| start／complete | `SESSION_NOT_OPEN` | 409 | `SESSION_NOT_OPEN` |
| start／complete | `VISIT_NOT_ELIGIBLE` | 409 | `VISIT_NOT_ELIGIBLE` |
| activate／load | `PlanStore.Stale` | 409 | `STALE_PLAN` |
| activate | `Refused(INPUT_INVALID, OFFERING_INPUT_INVALID／VISIT_NOT_ELIGIBLE／SESSION_NOT_OPEN)` | 422（SESSION_NOT_OPEN 為 409） | 沿用 issue 名稱 |
| activate | `IllegalArgumentException("Plan moves an executed task")` 等 | 422 | `PLAN_INVALID` |
| load | `Refused(DATA_INCOMPLETE, …)`、`Refused(FIXED_ASSIGNMENT_CONFLICT, …)`、`Refused(POLICY_UNRESOLVED, QUEUED_POLICY_UNRESOLVED)`、`Refused(STALE_SNAPSHOT, SOURCE_CONTENT_CHANGED)`、`Refused(INPUT_INVALID, TASK_STATUS_INVALID)` | 409 | 沿用 issue 名稱；`details` 放 status，不放資料內容 |
| 任何 | `number()` 的 `IllegalArgumentException`（ID 不是數字） | 400 | `INVALID_INPUT` |
| 任何 | 場次或 Task 不存在 | 404 | `SESSION_NOT_FOUND`、`TASK_NOT_FOUND` |
| 任何 | 未登入、沒有權限、超出受檢者或站點範圍 | 401／403 | `UNAUTHENTICATED`、`FORBIDDEN` |
| 任何 | 功能未啟用 | 404（Bean 不存在） | — |
| 任何 | `DataAccessException`、連線失敗 | 503 | `PERSISTENCE_UNAVAILABLE`（由例外處理器只記錄型別與 SQL 錯誤碼） |

**注意：** 展示服務把所有未預期的 Outcome 都當成 `STALE_PLAN`（`default` 分支）。正式 API 必須逐一對應，不能用 default 吞掉錯誤。

## 6. 避免兩個 store 同時成為同一場次的狀態來源

1. **程序層級互斥：** Oracle store 的啟用條件與展示模式互斥，同一個 JVM 裡不會同時有兩者（第 3 節）。
2. **scope 層級分離：** 展示的 scope 是 `integrated-demo:<規模>`，`OraclePlanStore.number()` 只接受數字 ID，一定拒絕；正式 API 只接受數字場次 ID，並先查證場次存在，所以展示的 scope 不可能進入 Oracle。
3. **不提供動態選擇：** 不建立「依場次選擇 store」的 registry，也不把 `PlanStore` 介面註冊為可注入的 Bean，任何程式都不能在執行時切換狀態來源。
4. **展示不改：** `IntegratedDemoService` 繼續自行建立 `InMemoryPlanStore`，不注入任何 Bean。
5. **場次狀態：** Oracle 端只接受 `MODE=LIVE` 且 `STATUS=OPEN` 的場次寫入，已在實機驗證。
6. **V1 與 V2 分離：** V1 `ws2/complete` 寫的是 V1 `HEALTH_CHECK.PATIENT_EXAM`，V2 P3 寫的是 `HEALTH_CHECK_TEST.HC_EXECUTION`。兩者不雙寫、不互相同步；正式切換時必須另外決定 V1 停用的時間點（決策 D-9）。
7. **多個後端實例：** 正確性靠 `STATE_REV` 樂觀鎖與唯一索引，已在實機驗證 4 執行緒同時寫入只成功一次。不需要也不應該加 JVM 內的鎖。

## 7. 接線限制

| 限制 | 現況 | 對接線的影響 |
| --- | --- | --- |
| CHECKED_IN 求解資格（D01） | 持久化端要求 start／complete 時 Visit 必須是 `CHECKED_IN`；初排的 Java 驗算只接受 `PLANNED`；CHECKED_IN 的動態求解待 D01 核定 | P2／P3 可以做（只寫事實）；P5／P6 重排受阻擋 |
| 報到 API（M4） | 未實作，也沒有寫入 Visit 的權限 | 隔離測試只能使用 fixture 建好的 CHECKED_IN Visit；正式流程缺少報到這一步 |
| Stage 06 baseline 正式來源 | 規則集、日曆版本、Reader View、核准依據與政策來源尚未核定（06D-3、06D-5A）；`OracleStage05DraftProjection` 必須有可信 Supplement | 伺服器端無法以 Oracle 資料產生可驗算的求解輸入，P5 受阻擋 |
| Reader View／GRANT | 只有測試 Reader `HC_SCHED_TEST_RO`（2 個唯讀 View、16 項 READ）；Writer `HC_SCHED_TEST_RW` 只存在於測試 Schema；正式權限待 06B | 只能在 `HEALTH_CHECK_TEST` 接線；正式切換受阻擋 |
| 正式 Owner | `OraclePlanStore` 建構時拒絕 `HEALTH_CHECK` | 正式切換需要修改程式，並另外審查與授權 |
| 身分與授權 | `/api/v2/**` 目前只開放 `V2_READ` 的 GET；正式身分來源、站點範圍與工作人員角色未定案 | P2／P3 需要新的安全規則（例如站點人員角色＋站點範圍）；未定案前只能在本機測試身分下使用 |
| QUEUED、中止 | 政策未決，`OraclePlanStore` 會拒絕 | D04、D08 受阻擋 |
| Stage 07A 正式驗收 | 未完成（需獨立 Instance／PDB） | W4 之前不能宣稱正式可用 |

## 8. 分階段方案

每一階段都需要另外授權，前一階段通過才能進入下一階段。

| 階段 | 內容 | 環境 | 進入條件 | 通過標準 |
| --- | --- | --- | --- | --- |
| W0 | 本設計審查 | — | — | 使用者核定決策 D-1～D-11 |
| W1 | 實作設定類別、P1–P4 Controller、錯誤對應；Bean 條件測試；以 H2 測試 Controller；預設不啟用 | 離線 | W0 核定 | 完整回歸 0 失敗；預設與展示模式的 Bean 清單不變；100 人展示回歸通過 |
| W2 | 以 HTTP 呼叫 P1–P4 的實機整合測試 | 隔離測試：`HEALTH_CHECK_TEST`，新的合成場次（例如 904400504），只用 Writer | W1 通過；新 fixture 與備份另行授權 | 冪等、版本衝突、並行、時間、錯誤對應、重啟讀回全部 PASS；寫入範圍外差異 0 |
| W3 | P5／P6 重排 API（**未開始**；下稱「重排 API 階段」，見表後說明） | 隔離測試 | D01 核定、Supplement 來源核定 | 重排保留已執行時段，Java 驗算通過，資料標示 `SYNTHETIC／NOT_PUBLISHED` |
| W4 | Stage 07A 正式驗收 | 獨立 Instance／PDB | 環境核准 | 原設計 §8 的全部條件 |
| W5 | 正式切換 | 正式環境 | 06B 解除、正式身分、正式 Owner 程式修改、DBA 核准、V1 停用計畫 | 另訂 |

**名稱說明（2026-12-01 補註）**：實際執行時，W2 之後先插入一個真實 HTTP/TCP 測試階段，文件與 commit 中稱為「W3」或「W3-B」。為避免混淆，之後一律這樣稱呼：

- **W3-HTTP**：Stage 07B W3 HTTP/TCP Oracle 實機整合驗收，**已完成**（2026-12-01，PASS，只限合成場次 904400506），見 `v2_1_stage07b_w3_closure.md`。
- **重排 API 階段**：本表原本的 W3（P5／P6 重排 API），**尚未開始**，進入條件不變。W3-HTTP 通過不代表重排 API 已完成。

本表不重新編號。

## 9. 需要你決定的架構選項

| # | 議題 | 選項 | 優點 | 缺點 | 建議 |
| --- | --- | --- | --- | --- | --- |
| D-1 | API 形式 | A：以 Task 為主（P2／P3）<br>B：以 Execution 為主（D04→D05→D07，與已宣告的用戶端一致） | A：與 `OraclePlanStore` 一致，不需要 QUEUED，現在就能做<br>B：用戶端已有宣告 | A：用戶端要新增呼叫，D 系列暫時保留<br>B：需要 QUEUED 政策與新的 store 方法，目前受阻擋 | **A**，D 系列保留，日後 QUEUED 核定後再對應 |
| D-2 | 實際時間來源 | A：伺服器（資料庫）時鐘<br>B：用戶端提供，伺服器檢查範圍 | A：不受裝置時間影響，與實機驗證一致<br>B：反映實際操作時間 | A：網路延遲會造成幾秒誤差<br>B：需要容許範圍與防竄改規則 | **A**；B 留待正式身分與裝置信任定案 |
| D-3 | 開始與完成 | A：分成兩個 API<br>B：像展示一樣在同一個請求內完成 | A：反映真實的開始時間，符合 Stage 06 契約<br>B：用戶端簡單 | A：用戶端要多一步<br>B：開始時間是假的 | **A** |
| D-4 | 版本號傳遞 | A：`X-HC-State-Rev` 標頭，衝突回 409 `STALE_PLAN`<br>B：`If-Match`／ETag，衝突回 412 | A：與展示和前端既有處理一致<br>B：符合 HTTP 標準 | A：非標準標頭<br>B：用戶端要改錯誤處理 | **A** |
| D-5 | 冪等鍵 | A：用戶端 `Idempotency-Key`＋伺服器計算 payload hash<br>B：伺服器自行產生 | A：網路重送安全<br>B：用戶端簡單 | A：用戶端要產生並保存鍵<br>B：無法辨識重送 | **A** |
| D-6 | 啟用方式 | A：`scheduler-oracle-test` profile＋`HC_PLANSTORE_ORACLE_ENABLED`<br>B：新的專用 profile | A：沿用既有的 Schema 白名單與設定<br>B：設定更獨立 | A：多一個開關<br>B：profile 組合變多 | **A**，並與展示互斥 |
| D-7 | Writer 連線 | A：專用 Writer 設定<br>B：沿用 `SCHEDULER_ORACLE_*`（Reader） | A：最小權限，讀寫分離<br>B：設定少 | A：多一組密碼<br>B：Reader 需要寫入權限，破壞隔離 | **A** |
| D-8 | 重排觸發 | A：工作人員明確下指令（P5）<br>B：完成後由伺服器自動重排（同展示） | A：可控，失敗不影響完成紀錄<br>B：體驗流暢 | A：多一步操作<br>B：伺服器要管理背景工作與失敗 | **A**（目前受阻擋，先保留設計） |
| D-9 | V1 WS1／WS2 共存 | A：完全分離，V2 另開新 API<br>B：讓 V1 API 內部改寫到 V2 | A：不影響現有 V1<br>B：用戶端不用改 | A：過渡期兩套並存<br>B：V1 與 V2 資料模型不同，風險高 | **A**；V1 停用時間點於 W5 決定 |
| D-10 | 正式 Owner 支援 | A：等 06B 解除後才修改<br>B：現在就加入 `HEALTH_CHECK` 路徑但不啟用 | A：不提早擴大範圍<br>B：日後切換較快 | A：W5 需要再改程式<br>B：出現未驗證的正式路徑 | **A** |
| D-11 | 冪等與時間錯誤的狀態碼 | `INVALID_TIME`：409 或 422；`KEY_REUSED`：409 或 422 | 422 表示請求內容本身不合法；409 表示與目前狀態衝突 | — | 見第 11 節核定結果 |

## 10. 功能狀態總表

| 功能 | 已實作 | 已測試 | 狀態 |
| --- | --- | --- | --- |
| `PlanStore` 介面與 `InMemoryPlanStore` | 是 | 離線（契約測試、InMemory 10 項） | 已完成（展示用） |
| `OraclePlanStore` load／activate／start／complete | 是 | 離線 H2 29 項；Oracle 開發環境實機累計 11 項 PASS（R1 7＋R2 4，非單次 11/11） | 已完成（只限測試 Schema） |
| B-1／B-2 資格檢查 | 是 | H2＋實機 | 已完成 |
| 100 人整合展示（記憶體） | 是 | 重啟測試 8 項、完整回歸 | 已完成，不變 |
| `OraclePlanStore` Spring Bean | 否 | — | 尚未實作（W1，需授權） |
| P1 plan-state、P2 start、P3 complete、P4 executions 查詢 | 否 | — | 尚未實作（W1／W2，需授權） |
| 錯誤與 HTTP 對應 | 否（只有本設計） | — | 尚未實作 |
| 安全規則（寫入 API） | 否 | — | 尚未實作；正式身分未定案 |
| P5 重排、P6 套用 | 否 | — | **受阻擋**（D01、Stage 06 baseline、Supplement） |
| D04／D05／D07／D08 Execution 路徑 | 否（用戶端已宣告） | — | **受阻擋**（QUEUED、中止政策） |
| M4 報到 | 否（用戶端已宣告） | — | **受阻擋**（正式身分、Visit 寫入權限） |
| 正式 Reader View／GRANT | 只有測試 Reader | 實機（測試） | **受阻擋**（06B） |
| 正式 Owner `HEALTH_CHECK` 寫入 | 否（程式明確拒絕） | — | **受阻擋**（06B、W5） |
| Stage 07A 正式驗收 | — | — | 未完成（需獨立 Instance／PDB） |

## 11. 核定結果（2026-11-29）

- D-1～D-10：採用第 9 節的建議。
- D-11 核定為：
  - 相同冪等鍵且相同請求內容：回傳原結果，`outcome=REPLAYED`，HTTP 200。
  - 相同冪等鍵但不同請求內容：HTTP 409（`IDEMPOTENCY_KEY_REUSED`）。
  - 不合法的時間：HTTP 422（`INVALID_TIME`）。
- 授權進入 W1（離線實作）；重新排程、QUEUED、取消、略過、報到不在 W1 範圍。

06D-2、06B、5D-2 維持 BLOCKED。（2026-12-01 更新：5D-2＝PASS／CLOSED，見 `v2_1_stage06d5d2_r2_closure.md`；06D-2＝PASS／CLOSED（16:15），見 `v2_1_stage06d2_closure.md`；06B 維持 BLOCKED。）

## 12. 執行進度（2026-12-01 更新）

第 8 節的分階段方案依授權逐步執行；第 10 節是設計當時（2026-11-29）的狀態，保留不改。實際進度如下：

| 階段 | 內容 | 狀態 | 紀錄 |
| --- | --- | --- | --- |
| W1 | P1–P4 API、設定、錯誤對應（預設不啟用） | 離線 PASS | commit `845c92e` |
| W2 | 寫入授權與隔離；MockMvc＋Oracle 實機整合（904400504） | **開發環境 MockMvc＋Oracle 實機整合 PASS** | `v2_1_stage07b_w2_closure.md` |
| W3-HTTP（W3 HTTP/TCP 實機整合驗收） | 真實 TCP 監聽（內嵌 Tomcat、`127.0.0.1`）＋Oracle 實機整合（904400506） | **開發環境 Oracle 真實 HTTP/TCP 實機整合 PASS** | `v2_1_stage07b_w3_http_tcp_design.md`、`v2_1_stage07b_w3_closure.md` |
| 重排 API 階段（第 8 節原 W3：P5／P6 重排 API） | 重排 | **未開始**；進入條件不變（D01、Supplement 來源核定） | — |
| W4 | Stage 07A 正式驗收（獨立 Instance／PDB） | 未開始 | — |
| W5 | 正式切換 | 未開始 | — |

說明：名稱區分見第 8 節表後的「名稱說明」。W3-HTTP 已完成；重排 API 階段尚未進行，不因 W3-HTTP 通過而視為完成。

W3-HTTP 的驗收邊界：伺服器內嵌於測試 JVM（不是獨立 jar 程序）；只用本機 loopback HTTP、未使用 TLS；實際寫入只限 904400506；Plan `W3B-V1` 由測試以 Writer 直接啟用，不經 HTTP。正式 OraclePlanStore Spring Bean 仍未啟用。06D-2、06B 維持 BLOCKED（5D-2 已於 2026-12-01 PASS／CLOSED）；PR #18 維持 Open、不 Merge。
