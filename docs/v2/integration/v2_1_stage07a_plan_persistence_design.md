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

`JdbcPlanStore.complete(...)` 在**一個交易**中依序：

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
- 展示預設使用 `InMemoryPlanStore`，行為與先前相同；`JdbcPlanStore` 不是 Spring Bean，沒有接上任何端點。

## 3. 本批改動

| 檔案 | 內容 |
| --- | --- |
| `v2/scheduling/persistence/PlanStore.java`（新） | 介面與紀錄型別：`Slot`、`Plan`、`Completion`、`State`、`CompletionOutcome`、`Stale` |
| `v2/scheduling/persistence/InMemoryPlanStore.java`（新） | 參考實作，規則與 JDBC 版相同 |
| `v2/scheduling/persistence/JdbcPlanStore.java`（新） | 正式表加上提議的兩張表；未註冊為 Bean |
| `v2/scheduling/demo/IntegratedDemoService.java` | 可注入 `PlanStore`；套用、完成、重排都先寫入儲存再改記憶體；建構時 `restore()` |
| `backend/pom.xml` | 新增 H2（只在 test scope），作為 JDBC 測試替身 |
| 測試（新） | `PlanStoreContract`（兩種實作共用 7 項）、`InMemoryPlanStoreTest`、`JdbcPlanStoreH2Test`（再加 6 項）、`IntegratedDemoRestartTest`（5 項，另 1 項需 Python） |
| `plan-store/h2-schema.sql`（測試資源） | H2 版縮減 Schema 與合成種子列 |
| `V2100_001_plan_tables_DRAFT.sql` | 提議的 DDL 草稿，**未執行** |

## 4. 測試結果

見第 9 節（Windows Maven 執行結果）。H2 只是測試替身：它不支援函數式唯一索引（`X_EX_SUCCESS`、`X_PV_ACTIVE`），Oracle 的鎖與隔離行為也可能不同，所以 **H2 通過不代表 Oracle 驗收通過**。

## 5. 未完成項目

- 實機 Oracle 持久化驗收（NOT RUN）。
- `HC_TOKEN` 的發放與使用（WS1 → WS2 正式確認碼）。
- 把 `JdbcPlanStore` 接上正式 V2 API（需要正式 Visit／Task 資料與授權模型）。
- 100 人展示目前使用字串代碼（如 `T001`），JDBC 版只接受正式數字 ID；若要把展示寫入資料庫，必須先在隔離環境建立對應的合成 Session、Visit、Task。
- 06D-6C 列出的政策來源（規則展開、可出發條件等）仍未核定。

## 6. 實機驗收前不得宣稱的事

- 不得宣稱「已完成 Oracle 持久化」或「重啟恢復已在 Oracle 上驗證」。
- 不得把 H2 或記憶體測試結果寫成 Oracle 結果。

## 7. 正式流程中的位置

```
WS1 判斷 ──> (Stage 07B) HC_TOKEN 發放
WS2 完成 ──> JdbcPlanStore.complete  ─┐ 同一交易
                                      ├─ HC_EXECUTION / HC_EXEC_EVENT / HC_VISIT_EXAM / STATE_REV
重排     ──> Solver ─> Java 驗算 PASSED ─> JdbcPlanStore.activate ─> HC_PLAN_VERSION / HC_PLAN_SLOT
重新啟動 ──> JdbcPlanStore.load ─> baseline + 完成紀錄 ─> OracleStage05DraftProjection
```

## 8. 實機 Oracle 寫入驗證的前置條件（等待授權）

在下列條件全部成立並取得書面授權前，不在任何 Oracle 執行 DDL／DML：

1. **獨立環境**：一個專用的 PDB 或獨立 Instance（例如 `HC_PERSIST_TEST`），不與 `HEALTH_CHECK`、`HEALTH_CHECK_TEST` 共用 ORCL。目前 ORCL 是 non-CDB，因此需要另建 Instance，或改用可拋棄的容器資料庫。
2. **可還原**：寫入前以 Data Pump（`expdp`）或 RMAN 取得基準；先在空的目標上**實際還原一次並比對列數與 Hash**，證明還原可行。
3. **專用帳號**：Owner 只擁有該 Schema；應用程式帳號只拿到這 6 張表所需的 SELECT／INSERT／UPDATE 與 2 個序列。不授與任何 `ANY` 權限，也不授權 `HEALTH_CHECK*` 的物件。
4. **只用合成資料**：以 `synthetic-scheduling/02_import.sql` 同類的合成 Fixture 建立 Session、Visit、Task；不得放入正式醫療資料。
5. **執行前檢查**：連線字串、`SYS_CONTEXT('USERENV','CON_NAME')`、`CURRENT_SCHEMA` 必須與授權的目標相同，否則腳本立即中止。
6. **驗收內容**：套用 `V2100_001` 草稿 → 在 Oracle 上執行 `JdbcPlanStoreH2Test` 的同一組契約案例（另寫 Oracle IT）→ 驗證 `X_EX_SUCCESS`、`X_PV_ACTIVE` 在並行時確實阻擋 → 重新啟動應用程式後恢復 → 還原到基準並比對。
7. **紀錄**：每一步的命令、輸出與還原比對結果寫入驗收文件，再決定是否解除 BLOCKED。

## 9. Windows Maven 執行結果（離線）

- 環境：Windows、JDK 17.0.20.1（Eclipse Temurin）、Maven Wrapper。執行前清除 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`，沒有連線 Oracle。
- 腳本：`backend\target\persistence\run-persistence-check.ps1`（位於 Git 忽略的 `target`）。

| 命令（`backend` 目錄） | 測試數 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: |
| `-Dtest=InMemoryPlanStoreTest,JdbcPlanStoreH2Test,IntegratedDemoRestartTest,IntegratedMobileApiTest,IntegratedDemoApiTest,IntegratedCohortFixtureTest` | 36 | 0 | 0 | 3 |
| `mvnw.cmd -B test`（完整離線回歸，未提供 Python 屬性） | 1,307 | 0 | 0 | 102 |

| 類別 | 測試數 | 跳過 |
| --- | ---: | ---: |
| `InMemoryPlanStoreTest` | 7 | 0 |
| `JdbcPlanStoreH2Test`（H2 測試替身） | 13 | 0 |
| `IntegratedDemoRestartTest` | 6 | 1（需要 Python 的真實求解重啟案例） |

跳過的都是需要 `scheduler.dynamic.python` 的案例；**真實 Python 求解後重新啟動**的路徑本輪沒有執行。
