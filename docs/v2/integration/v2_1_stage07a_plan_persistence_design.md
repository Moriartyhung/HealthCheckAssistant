# Stage 07A｜排程與完成事件的持久化設計（離線實作）

- 狀態 `STAGE_07A_OFFLINE_ONLY`：已完成設計、`PlanStore` 介面、記憶體版與 JDBC 版實作，以及 H2 測試替身驗證。**沒有連線 Oracle，也沒有執行任何 DDL、DML 或 GRANT。實機 Oracle 持久化驗收：NOT RUN。**
- 分支 `feature/oracle-persistence`，起點 `main`（`cc7caad`，含 PR #16）。
- 06D-2、06B、5D-2 維持 BLOCKED；SYNTHETIC／NOT_PUBLISHED 與正式發布限制不變；Python Solver 與 Java 驗算未修改。
- `HEALTH_CHECK` 與 `HEALTH_CHECK_TEST` 共用同一個 ORCL，尚未證明彼此隔離，也尚未證明可以還原。任何實機寫入都要等第 8 節的條件成立並取得授權。

## 1. 現況盤點

| 項目 | 現況 |
| --- | --- |
| Schema | `docs/v2/phase-02b/V2000_00*.sql` 共 22 張 V2 表（加 V1 6 張＝28 張）。執行面已有 `HC_VISIT_EXAM`（Task，含 `STATUS`、`ROW_VERSION`）、`HC_EXECUTION`（`X_EX_ACTIVE`／`X_EX_SUCCESS` 唯一索引）、`HC_EXEC_EVENT`（`U_EE_01 (REQUEST_KEY, TASK_ID, EVENT_TYPE)`）、`HC_TOKEN`、`HC_SESSION.STATE_REV`。 |
| 排程結果 | **沒有**任何表保存 Solver 產生的指派或排程版本。 |
| 讀取與投影 | `OracleSchedulingReadRepository`、`OracleDemandSelectionReconciler`（06D-6A）、`OracleExecutionProjection`（06D-6B）、`OracleStage05DraftProjection`（06D-6C）已能把 Oracle 列投影成 Stage 05 Draft，但規則展開、可出發時間、baseline 等政策仍需明確注入（`Supplement`）。 |
| 寫入 | 只有 `SessionWriteRepository`（建立 DRAFT Session）。沒有 Task／Execution／Event 的寫入元件。 |
| 100 人展示 | `IntegratedDemoService` 使用 Fixture 與記憶體狀態；展示模式刻意停用 JDBC。重新啟動後狀態全部消失。 |

## 2. 六個問題的回答

### Q1 Oracle 的 Session、Visit、Exam、Station、Rule 如何投影成 Solver Draft

沿用既有元件，不另寫第二套投影：

1. `OracleSchedulingReadRepository` 在同一個唯讀交易中讀出 Session、Ruleset、Calendar、Visit、Task、Offering、時窗、動線與規則（Facts）。
2. `OracleDemandSelectionReconciler` 決定每個 Task 是 `SELECTED` 或 `NOT_SELECTED`。
3. 有執行紀錄時，由 `OracleExecutionSnapshotService`／`OracleExecutionProjection` 驗證歷史與 ACTUAL。
4. `OracleStage05DraftProjection.project(...)` 輸出 `hc-scheduler-dynamic/0.1` Draft，`prepare()` 交給既有的 `DynamicReplanFlow`。

仍缺的正式來源（規則展開、可出發條件、位置觀測選擇、動線選值、baseline／鎖、政策底稿）維持 fail-closed，沒有核定前不推定。Stage 07A 新增的是第 4 步要用的 **baseline**：上一個已套用的排程現在可以從 `HC_PLAN_SLOT` 讀回（Q4）。

### Q2 WS1／WS2 完成事件、Task 狀態與排程版本如何持久化

`OraclePlanStore.start(...)` 與 `complete(...)` 在**一個交易**中依序：

1. `SELECT … FROM HC_SESSION … FOR UPDATE`：鎖住該 Session，同一 Session 的所有寫入排隊。
2. 以 `REQUEST_KEY` 查 `HC_EXEC_EVENT`（TASK_COMPLETED）：同鍵、同 Task、同 `PAYLOAD_HASH` → `REPLAYED`（不寫）；同鍵但內容不同 → `KEY_REUSED`。
3. 鎖住 `HC_VISIT_EXAM` 列；已是 `COMPLETED` → `ALREADY_COMPLETED`。
4. 比對 `STATE_REV` 與目前 `ACTIVE` 排程版本；不符 → `STALE_PLAN`。該 Task 的站點與時段必須和 `HC_PLAN_SLOT` 一致，否則 `NOT_IN_PLAN`。
5. 有進行中的 `HC_EXECUTION`（QUEUED／IN_PROGRESS）就把它改成 `COMPLETED`，否則新增一筆 `COMPLETED`（`ATTEMPT_NO`＝最大值＋1）。
6. 新增 `HC_EXEC_EVENT`（`TASK_COMPLETED`、`SOURCE_KIND='V2'`、`DETAIL_JSON` 記錄排程版本與預定結束秒數）。
7. 以 `ROW_VERSION` 條件更新 `HC_VISIT_EXAM` 為 `COMPLETED`；影響列數不是 1 就整筆回滾。
8. `HC_SESSION.STATE_REV + 1`。

排程版本由 `activate(...)` 寫入：鎖 Session → 確認 `STATE_REV` 與 parent 版本 → 舊 `ACTIVE` 改 `SUPERSEDED` → 新增 `HC_PLAN_VERSION`（ACTIVE）與 `HC_PLAN_SLOT` → `STATE_REV + 1`。只接受 `JAVA_VALIDATION='PASSED'` 的計畫；已完成的 Task 若出現在新計畫，站點與時段必須和完成時相同。

WS1 確認碼（code1）在展示中當作 `REQUEST_KEY`。正式路徑應使用 `HC_TOKEN`（`TOKEN_HASH`、`USED_AT`），由 Stage 07B 接上，本批不寫 `HC_TOKEN`。

### Q3 Spring Boot 重新啟動後如何恢復

`PlanStore.load(scope)` 回傳 `State(revision, active, planRevision, completions)`。`IntegratedDemoService` 在建構時呼叫 `restore()`：

| 儲存狀態 | 恢復後 |
| --- | --- |
| 沒有排程、沒有完成 | `NEW` |
| 有完成但沒有排程 | 啟動失敗（`IllegalStateException`） |
| 排程含 Fixture 不存在的 Task 或 Offering | 啟動失敗 |
| 全部完成 | `COMPLETE` |
| 最後一次完成晚於排程（`revision > planRevision`） | `REPLAN_FAILED / REPLAN_INTERRUPTED`：不顯示舊的下一站，管理者按「重試重排」 |
| 其他 | `ACTIVE`，沿用原排程版本、指派與完成紀錄；用過的確認碼仍回 `CODE_ALREADY_USED` |

不保存、重啟後需重做的項目：尚未套用的候選排程（重新產生）、WS1 確認碼（重新判斷）、正在執行的求解（重試）。

### Q4 是否已有可重用的排程持久化結構

沒有。`HC_EXECUTION`／`HC_EXEC_EVENT`／`HC_VISIT_EXAM` 足以記錄「做了什麼」，但沒有地方記錄「排了什麼」。最小擴充只加兩張表（`docs/v2/phase-02b/health-check-test/plan-persistence/V2100_001_plan_tables_DRAFT.sql`，**草稿，未執行**）：

| 表 | 欄位重點 | 約束 |
| --- | --- | --- |
| `HC_PLAN_VERSION` | `PLAN_VERSION`（PK）、`SESSION_ID`、`PARENT_VERSION`、`RUN_ID`、`SOLVER_STATUS`、`JAVA_VALIDATION`、`STATUS`、`STATE_REV` | `SOLVER_STATUS IN ('OPTIMAL','FEASIBLE')`、`JAVA_VALIDATION='PASSED'`、`X_PV_ACTIVE`：每個 Session 最多一個 ACTIVE |
| `HC_PLAN_SLOT` | `PLAN_VERSION`、`TASK_ID`、`OFFERING_ID`、`START_SEC`、`END_SEC` | PK `(PLAN_VERSION, TASK_ID)`；FK 到 `HC_VISIT_EXAM`、`HC_OFFERING` |

既有表不改欄位、不改約束。`HC_SESSION.STATE_REV` 直接作為整個 Session 的樂觀鎖版本。秒數以 `HC_SESSION.STARTS_AT` 為基準，與 Solver 契約相同。

### Q5 如何防止重複完成或覆寫

| 風險 | 防護 |
| --- | --- |
| 同一請求重送（網路重試、雙擊） | `REQUEST_KEY`＋`PAYLOAD_HASH` → `REPLAYED`，不新增列；資料庫 `U_EE_01` 再擋一次 |
| 確認碼被拿去完成別的 Task | 同鍵不同內容 → `KEY_REUSED` |
| 兩個站同時完成同一 Task | Session 列鎖序列化；後到者看到 `COMPLETED` → `ALREADY_COMPLETED`；`X_EX_SUCCESS` 保證每個 Task 只有一筆成功的 Execution |
| 依舊版排程完成 | `STATE_REV`／`ACTIVE` 版本不符 → `STALE_PLAN` |
| 重排結果覆蓋較新的狀態 | `activate` 檢查 `STATE_REV` 與 parent 版本，不符丟出 `Stale`；展示記為 `PERSISTENCE_CONFLICT` |
| 寫到一半失敗 | 單一交易，任何一步失敗全部回滾（H2 測試以刪除序列模擬） |
| 新排程改動已完成的 Task | 拒絕（`IllegalArgumentException`） |
| 舊路徑（Legacy WS2、匯入）完成的 Task | 讀不到 V2 完成事件 → `load` fail-closed |

### Q6 如何維持 Python、Java 驗算與 Web／Android API 契約

- Python Solver、`hc-scheduler-dynamic/0.1` 契約、三個 Hash、Java 驗算器：**未修改**。只有驗算通過的計畫才能寫入（`PlanStore.Plan` 建構時強制 `PASSED`）。
- Web 與 Android 使用的 `/api/v2/scheduler-demo/integrated/**`：路徑、回應欄位、錯誤代碼都沒有變。重複送出仍回 `CODE_ALREADY_USED`，舊版本仍回 `STALE_PLAN`。新增的狀態代碼只有 `errorCode` 的兩個值：`REPLAN_INTERRUPTED` 與 `PERSISTENCE_CONFLICT`。前端原本就會把未知代碼原樣顯示。
- 展示預設使用 `InMemoryPlanStore`，行為與先前相同；`OraclePlanStore` 不是 Spring Bean，沒有接上任何端點。

## 3. 本批改動

| 檔案 | 內容 |
| --- | --- |
| `v2/scheduling/persistence/PlanStore.java`（新） | 介面與紀錄型別：`Slot`、`Plan`、`Completion`、`State`、`CompletionOutcome`、`Stale` |
| `v2/scheduling/persistence/InMemoryPlanStore.java`（新） | 參考實作，規則與 JDBC 版相同 |
| `v2/scheduling/oracle/OraclePlanStore.java`（新） | 正式表加上提議的兩張表；未註冊為 Bean |
| `v2/scheduling/demo/IntegratedDemoService.java` | 可注入 `PlanStore`；套用、完成、重排都先寫入儲存再改記憶體；建構時 `restore()` |
| `backend/pom.xml` | 新增 H2（只在 test scope），作為 JDBC 測試替身 |
| 測試（新） | `PlanStoreContract`（兩種實作共用 7 項）、`InMemoryPlanStoreTest`、`OraclePlanStoreH2Test`（再加 6 項）、`IntegratedDemoRestartTest`（5 項，另 1 項需 Python） |
| `plan-store/h2-schema.sql`（測試資源） | H2 版縮減 Schema 與合成種子列 |
| `V2100_001_plan_tables_DRAFT.sql` | 提議的 DDL 草稿，**未執行** |

## 4. 測試結果

見第 9 節（Windows Maven 執行結果）。H2 只是測試替身：它不支援函數式唯一索引（`X_EX_SUCCESS`、`X_PV_ACTIVE`），Oracle 的鎖與隔離行為也可能不同，所以 **H2 通過不代表 Oracle 驗收通過**。

## 5. 未完成項目

- 實機 Oracle 持久化驗收（NOT RUN）。
- `HC_TOKEN` 的發放與使用（WS1 → WS2 正式確認碼）。
- 把 `OraclePlanStore` 接上正式 V2 API（需要正式 Visit／Task 資料與授權模型）。
- 100 人展示目前使用字串代碼（如 `T001`），JDBC 版只接受正式數字 ID；若要把展示寫入資料庫，必須先在隔離環境建立對應的合成 Session、Visit、Task。
- 06D-6C 列出的政策來源（規則展開、可出發條件等）仍未核定。

## 6. 實機驗收前不得宣稱的事

- 不得宣稱「已完成 Oracle 持久化」或「重啟恢復已在 Oracle 上驗證」。
- 不得把 H2 或記憶體測試結果寫成 Oracle 結果。

## 7. 正式流程中的位置

```
WS1 判斷 ──> (Stage 07B) HC_TOKEN 發放
WS2 完成 ──> OraclePlanStore.complete  ─┐ 同一交易
                                      ├─ HC_EXECUTION / HC_EXEC_EVENT / HC_VISIT_EXAM / STATE_REV
重排     ──> Solver ─> Java 驗算 PASSED ─> OraclePlanStore.activate ─> HC_PLAN_VERSION / HC_PLAN_SLOT
重新啟動 ──> OraclePlanStore.load ─> baseline + 完成紀錄 ─> OracleStage05DraftProjection
```

## 8. 實機 Oracle 寫入驗證的前置條件（等待授權）

在下列條件全部成立並取得書面授權前，不在任何 Oracle 執行 DDL／DML：

1. **獨立環境**：一個專用的 PDB 或獨立 Instance（例如 `HC_PERSIST_TEST`），不與 `HEALTH_CHECK`、`HEALTH_CHECK_TEST` 共用 ORCL。目前 ORCL 是 non-CDB，因此需要另建 Instance，或改用可拋棄的容器資料庫。
2. **可還原**：寫入前以 Data Pump（`expdp`）或 RMAN 取得基準；先在空的目標上**實際還原一次並比對列數與 Hash**，證明還原可行。
3. **專用帳號**：Owner 只擁有該 Schema；應用程式帳號只拿到這 6 張表所需的 SELECT／INSERT／UPDATE 與 2 個序列。不授與任何 `ANY` 權限，也不授權 `HEALTH_CHECK*` 的物件。
4. **只用合成資料**：以 `synthetic-scheduling/02_import.sql` 同類的合成 Fixture 建立 Session、Visit、Task；不得放入正式醫療資料。
5. **執行前檢查**：連線字串、`SYS_CONTEXT('USERENV','CON_NAME')`、`CURRENT_SCHEMA` 必須與授權的目標相同，否則腳本立即中止。
6. **驗收內容**：套用 `V2100_001` 草稿 → 在 Oracle 上執行 `OraclePlanStoreH2Test` 的同一組契約案例（另寫 Oracle IT）→ 驗證 `X_EX_SUCCESS`、`X_PV_ACTIVE` 在並行時確實阻擋 → 重新啟動應用程式後恢復 → 還原到基準並比對。
7. **紀錄**：每一步的命令、輸出與還原比對結果寫入驗收文件，再決定是否解除 BLOCKED。

## 9. Windows Maven 執行結果（離線）

- 環境：Windows、JDK 17.0.20.1（Eclipse Temurin）、Maven Wrapper。執行前清除 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`，沒有連線 Oracle。
- 腳本：`backend\target\persistence\run-persistence-check.ps1`（位於 Git 忽略的 `target`）。

| 命令（`backend` 目錄） | 測試數 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: |
| `-Dtest=InMemoryPlanStoreTest,OraclePlanStoreH2Test,IntegratedDemoRestartTest,IntegratedMobileApiTest,IntegratedDemoApiTest,IntegratedCohortFixtureTest` | 36 | 0 | 0 | 3 |
| `mvnw.cmd -B test`（完整離線回歸，未提供 Python 屬性） | 1,307 | 0 | 0 | 102 |

| 類別 | 測試數 | 跳過 |
| --- | ---: | ---: |
| `InMemoryPlanStoreTest` | 7 | 0 |
| `OraclePlanStoreH2Test`（H2 測試替身） | 13 | 0 |
| `IntegratedDemoRestartTest` | 6 | 1（需要 Python 的真實求解重啟案例） |

跳過的都是需要 `scheduler.dynamic.python` 的案例；**真實 Python 求解後重新啟動**的路徑本輪沒有執行。

## 10. Stage 07A-2：PR #18 審查後的接線修正（離線）

PR #18 審查指出四個與 Stage 06 的接線缺口，本節記錄處理方式。仍未連線 Oracle，沒有 DDL／DML／GRANT。06D-2、06B、5D-2 維持 BLOCKED。

| # | 缺口 | 處理 |
| --- | --- | --- |
| 1 | Schema 寫死 `HEALTH_CHECK` | `JdbcPlanStore` 移到 `v2.scheduling.oracle` 並改名為 `OraclePlanStore`。所有 SQL 用 `@OWNER@.` 佔位，由既有的 `OracleSchedulingSchema` 代入。唯一的工廠 `forTestOwner(...)` 走 `OracleSchedulingSchema.forEnvironment(profile, owner)` 白名單；建構時只接受 `HEALTH_CHECK_TEST`，`HEALTH_CHECK`（含正式 profile）一律拒絕。H2 中另放一個誘餌 `HEALTH_CHECK` Schema，測試確認它從未被寫入。 |
| 2 | Execution／Event 契約 | WS2 拆成兩步：`start(...)` 寫 `IN_PROGRESS` Execution（`STARTED_AT`＝實際開始）與 V2 `STARTED` 事件；`complete(...)` 關閉同一筆 Execution（`ENDED_AT`＝實際結束）並寫 V2 `TASK_COMPLETED` 事件，`HC_VISIT_EXAM.COMPLETED_AT = ENDED_AT`。排程預計時段只存在 `HC_PLAN_SLOT`，不再當作實際時間。沒有開始就完成回 `NOT_STARTED`；結束不晚於開始、或時間晚於資料庫時鐘（`SYSTIMESTAMP`），一律回 `INVALID_TIME`，不能預填未來的完成歷史。寫出的形狀與 `OracleExecutionProjection` 的檢查一致：每筆 Execution 恰有一個 STARTED、一個 TASK_COMPLETED，`OCCURRED_AT` 等於 Execution 時間，`RECORDED_AT >= OCCURRED_AT`。 |
| 3 | COMPLETED Task 缺 Execution／Event | `load()` 依 Stage 06 代碼拒絕，不推定、不修補：缺 Execution 或缺任一事件 → `DATA_INCOMPLETE / EXECUTION_HISTORY_MISSING`；`SOURCE_KIND` 不是 `LIVE` → 同上；事件時間與 Execution 不符 → 同上；`QUEUED` → `POLICY_UNRESOLVED / QUEUED_POLICY_UNRESOLVED`；`PENDING` 卻有未中止的 Execution → `FIXED_ASSIGNMENT_CONFLICT`。另附唯讀診斷 `plan-persistence/10_completed_without_history_readonly.sql`（只有 SELECT）。**合法的合成基線重建流程**（等待授權，不在現有資料上修補）：在通過第 8 節條件的隔離環境中，從合成 Fixture 重新匯入 Session／Visit／Task，只把 Task 留在 `PENDING`，再透過 `start`／`complete` 以實際（已發生的）時間產生歷史；舊的不一致資料保持原狀，作為拒絕案例保存。 |
| 4 | `load()` 一致性 | 讀取在唯讀交易中進行。正式工廠使用 Stage 06 的 `OracleSchedulingReadRepository.readOnlyTransaction`（Oracle `SET TRANSACTION READ ONLY`，所有 SELECT 共用一個快照）。另外在交易開頭與結尾各讀一次 `STATE_REV`；兩者不同表示中間有提交，整次讀取作廢並重試（最多 3 次，之後丟 `Stale`）。每個寫入都在同一交易中遞增 `STATE_REV`，所以這個檢查在沒有快照的資料庫上也成立。排程版本另存 `CONTENT_HASH`，讀回時重算，不符 → `STALE_SNAPSHOT / SOURCE_CONTENT_CHANGED`。 |

### 第 5 項：Stage 06 所需的 baseline、來源版本與可信證據

| Stage 06 需要 | 本分支能提供 | 仍缺 |
| --- | --- | --- |
| `Supplement.baselineAssignments` | 目前 ACTIVE 排程的 `HC_PLAN_SLOT`（含版本、parent、`CONTENT_HASH`），以及每筆執行對應的排程版本 | 排程表沒有 Reader View 與授權：`HC_SCHED_TEST_RO` 無法在 Stage 06 的同一個唯讀交易中讀到它，所以 baseline 還不能與 Facts 綁在同一個快照（需要新增 View 與 GRANT，屬於被阻擋的 DDL） |
| 來源版本（revision vector） | `HC_PLAN_VERSION.STATE_REV` 與 `BASIS_COMPLETED` | 沒有記錄計畫是依哪一組 ruleset／calendar 版本求解的；`baselineKind` 只能維持 `SYNTHETIC_REFERENCE` |
| 可信證據（approval／attestation） | `JAVA_VALIDATION='PASSED'` 約束、內容 Hash | 沒有正式的來源核准機制；`visitDueSec`、規則展開、可出發條件等 06D-6C 已列的政策仍無正式來源 |

結論：本分支**沒有**把 `OraclePlanStore` 的資料接到 `OracleStage05DraftProjection.Supplement`，也沒有自行產生 baseline 證據。接上之前需要：(a) 排程表的 Reader View 與 GRANT；(b) 計畫記錄求解時的 revision vector；(c) 正式的 baseline 核准來源。三者都需要 Oracle 端授權或政策決定。

### 測試（Windows Maven，離線）

| 類別 | 測試數 | 失敗 | 跳過 |
| --- | ---: | ---: | ---: |
| `InMemoryPlanStoreTest`（共用契約） | 10 | 0 | 0 |
| `OraclePlanStoreH2Test`（共用契約 10 ＋ Owner、Stage 06 形狀、未來時間、回滾、並行、讀取重試、缺件拒絕等 13） | 23 | 0 | 0 |
| `IntegratedDemoRestartTest` | 8 | 0 | 1（需 Python） |
| `OracleSchedulingReadRepositoryTest`、`OracleExecutionSnapshotServiceTest`（既有 Stage 06） | 42 | 0 | 1 |
| 合計（含展示 API／Mobile／Fixture） | 93 | 0 | 4 |

完整 Python／Java 回歸結果見第 11 節。

## 11. Stage 07A-2 完整回歸（Windows，離線，含 Python）

腳本 `backend\target\cohort100\run-cohort100.ps1 -Full`（stage06 venv、固定原型、清除 `DB_*` 環境變數），基準 Commit `b5dbf1a`。

| 步驟 | 結果 |
| --- | --- |
| Python fixtures 檢查、離線單元測試、原型 pytest、Stage 03、replan probe | 全部 exit 0 |
| 100 人排程 Maven 測試 | 16 項，0 失敗 |
| 完整 Maven 回歸 | 1,394 項，0 失敗，3 略過（`SyntheticCpsatBenchmarkTest` 1、`IntegratedCohortScaleTest` 2，需另外的基準設定） |
| 前端測試與建置 | exit 0 |

`IntegratedDemoRestartTest` 8 項（含真實 Python 求解後重啟）、`OraclePlanStoreH2Test` 23 項、`InMemoryPlanStoreTest` 10 項全部通過。Oracle 實機驗收仍為 NOT RUN。

## 12. Stage 07A-3：B-1／B-2 資格檢查與 Oracle IT 準備（離線）

依 2026-11-28 接線前唯讀檢查（`stage7-wiring/WIRING_PRECHECK.md`，DBID 1755570891）的決定實作。未連線 Oracle，沒有 DDL／DML／GRANT，`OraclePlanStore` 仍不是 Spring Bean。06D-2、06B、5D-2 維持 BLOCKED。

### 規則

| 項目 | activate | start | complete |
| --- | --- | --- | --- |
| 場次 | `MODE='LIVE'` 且 `STATUS='OPEN'`（C_SE_09 的可寫狀態），DRAFT／CLOSED／ARCHIVED 拒絕 | 同左 | 同左 |
| Offering（B-1） | 每個時段的 Offering 必須存在，且 `RULESET_ID`／`EXAM_DEF_ID` 與該 Task 相同（對應正式 F_EX_02）；在寫入任何列之前檢查 | 時段必須在已驗證的 ACTIVE 計畫中 | 同左，且與開始時的 Execution Offering 相同 |
| Visit（B-2） | 尚未執行的 Task：Visit 為 `PLANNED` 或 `CHECKED_IN`（V2 Visit 列舉中非終態者；`FINISHED`／`CANCELLED`／`ARCHIVED` 不能再排）。已開始或已完成的 Task 保留原時段，不因 Visit 後來結束而阻擋重排 | Visit 必須 `CHECKED_IN`（報到需真實 `CHECKED_IN_AT`，見 phase-02e/05） | Visit 仍須 `CHECKED_IN`；並須恰有一筆 V2 `STARTED` 事件，且 `OCCURRED_AT` 等於該 Execution 的 `STARTED_AT` |

Visit 狀態依據：V2 共用列舉 `PLANNED／CHECKED_IN／FINISHED／CANCELLED／ARCHIVED`（phase-02f/08、C_VI_08）；初排驗算只接受 PLANNED，CHECKED_IN 的求解支援仍待 D01 核定（stage05a open decisions）。本規則只限制**持久化**可接受的狀態，不代表 CHECKED_IN 已可求解。

同一請求的重送（相同 request key 與 payload hash）在任何狀態下仍回 `REPLAYED`，不寫入。

### 拒絕代碼

| 位置 | 結果 | 來源 |
| --- | --- | --- |
| activate | `Refused(INPUT_INVALID, OFFERING_INPUT_INVALID)` | 沿用（Stage 05 投影的 Offering 檢查代碼） |
| activate | `Refused(INPUT_INVALID, SESSION_NOT_OPEN)` | 沿用代碼名（registration `SESSION_NOT_OPEN`） |
| activate | `Refused(INPUT_INVALID, VISIT_NOT_ELIGIBLE)` | **新增** |
| start／complete | `Outcome.SESSION_NOT_OPEN` | **新增 Outcome**，名稱沿用 registration 代碼 |
| start／complete | `Outcome.VISIT_NOT_ELIGIBLE` | **新增 Outcome** |
| complete | `Outcome.NOT_STARTED`（STARTED 歷史缺漏、來源不是 V2，或時間與 Execution 不符） | 沿用 |

`InMemoryPlanStore`（合成展示）沒有場次、Visit 與 Offering 目錄，不會回傳新的兩個 Outcome；`IntegratedDemoService` 的 `default` 分支把未預期的 Outcome 視為 `STALE_PLAN` 衝突。

### 測試

- `OraclePlanStoreH2Test` 新增 6 項：Offering 錯配（他項目、不存在）、DRAFT／CLOSED 拒絕三種寫入（重送仍 REPLAYED）、start 需 CHECKED_IN（PLANNED／FINISHED／CANCELLED／ARCHIVED 拒絕）、complete 時 Visit 已取消、STARTED 事件時間或來源不符、已結束 Visit 的已執行時段不阻擋重排。H2 測試替身補上 `HC_SESSION.MODE/STATUS`、`HC_VISIT`、`HC_OFFERING`。
- `OraclePlanStoreItGuardTest`（離線）：IT 只在 `-Dhc.planstore.oracle-it=scheduler-oracle-test` 且 `SCHEDULER_ORACLE_*` 指向 `HC_SCHED_TEST_RW` 時連線；拒絕 SYS／SYSTEM／Owner／Reader／SYSDBA；目標必須是 DBID 1755570891、未使用過的 OPEN 場次 904400503（Task 904400711–719 全部 PENDING、無歷史）；場次時窗以資料庫時鐘判斷；實際時間由資料庫時鐘往回至少 2 秒產生。
- `OraclePlanStoreOracleIT`：**NOT RUN**。預設停用；檔名以 IT 結尾，一般 `mvn test` 不會選到。依序涵蓋：既有 904400501／502 被拒且不變、Offering 錯配、啟用後重啟讀回、PLANNED Visit 不能開始、未來時間、冪等與 Stage 06 形狀、版本衝突、交易中途失敗回滾、四執行緒並行只成功一次、X_EX_ACTIVE／X_EX_SUCCESS／X_PV_ACTIVE 在 Oracle 上擋下重複（嘗試在必定回滾的交易內進行）、重排保留已執行時段與重啟恢復。只寫 904400503，一次性使用，不清理。H2 的通過**不是** Oracle 的通過。

### 草稿（未執行）

- `V2100_002_writer_grants_DRAFT.sql`：`HC_SCHED_TEST_RW`，CREATE SESSION；6 張表的 SELECT 與必要的 INSERT／欄位 UPDATE、`HC_VISIT`／`HC_OFFERING` SELECT、`SQ_EX`／`SQ_EE` SELECT；無 DELETE、無 ANY、無轉授、無配額、無 HEALTH_CHECK。密碼於執行時隱藏輸入。
- `20_fixture_904400503_DRAFT.sql`：以 HEALTH_CHECK_TEST 建立 OPEN 場次 904400503（時窗取執行時資料庫時鐘：開始＝現在減 10 分鐘，取整分；結束＝開始加 12 小時）、行事曆版本 1、Visit 611／612（CHECKED_IN）與 613（PLANNED）、Task 711–719（PENDING）。不建立任何 Execution 或事件；提交前確認 904400501／502 未變。

### 第一次 Oracle 實機寫入前仍缺

1. 授權並套用 `V2100_001`（HEALTH_CHECK_TEST，2 表 3 索引）。
2. 授權並建立 Writer（`V2100_002`）。
3. 授權並建立 904400503 合成場次（`20_fixture`）。
4. 寫入前匯出新基準（含上述三項），記錄 SHA-256。
5. 授權後以 Writer 執行 `OraclePlanStoreOracleIT`，並唯讀確認 904400501／502、V1 快照、HC_RESTORE_DRILL 未變。

即使上述全部通過，仍只是同一 ORCL 上的開發驗證；§8 的獨立 Instance／PDB 條件未符合，正式驗收門檻不放寬。
