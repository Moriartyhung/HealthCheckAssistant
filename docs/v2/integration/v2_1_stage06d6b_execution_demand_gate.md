# Stage 06D-6B｜Execution 唯讀投影接入需求／選做對帳

- 狀態 `STAGE_06D6B_OFFLINE_MAVEN_VERIFIED`：Java 離線 Maven 驗收完成（Windows，基準 Commit `e28b95a9d2b15950087c1616c481703296313f73`）。Stage 05 的 12 個動態情境 **NOT RUN**。此狀態只涵蓋本批 Java 離線接線，不代表 Stage 06 完成。
- 日期 2026-11-24（Asia/Taipei）。分支 `feature/stage06-trusted-source-wiring`，起點 `ce5fb03`（06D-6A 驗收文件）。
- Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。本輪沒有 Oracle 連線、DDL、DML、Migration、GRANT、Solver 或發布變更。 [06D-6A](v2_1_stage06d6a_demand_selection_wiring.md) · [06D-5B](v2_1_stage06d5b_execution_reader_wiring.md)

## 既有資料流檢查

`OracleExecutionSnapshotService.read()` 的順序：授權與證據預檢 → `OracleSchedulingReadRepository.readExecution()`（一筆唯讀交易，同時取得 Header、Visit、Task 與 Execution／Event）→ 讀後重查授權與證據 → `OracleExecutionProjection.project()`。

可以安全接入的理由：

- `readExecution()` 回傳的 `base().facts()` 和 attempts／events 來自同一筆唯讀交易，reconciler 可以直接使用這份 Facts，不需要再讀 Oracle。
- `ReadEvidence.aliases()` 是 grant 授權的 patient→alias 對照；manifest 內已有 pinned 的 `demands` 證據（`verifyExecutionReadEvidence` 要求必須存在且涵蓋完整）。
- 唯一缺少的是「每位受檢者對應哪一個清冊項目」。這以新的受信任唯讀 port `DemandEntrySource` 提供，不從呼叫端參數推得，也沒有預設實作。

不需要修改 Stage 05 契約、11 項 revision vector、三個 Hash 或五個拒絕狀態的語意。

## 改動

| 檔案 | 改動 |
| --- | --- |
| `OracleExecutionSnapshotService` | 新增 `DemandEntrySource` port 與 `DemandVerification(reconciler, entries)`。原 5 參數建構子不變（行為與 06D-5B 相同）；新增 6 參數建構子，`DemandVerification` 不可為 null。啟用時在讀取交易之後、讀後重查之前，以同一份 Facts 呼叫 06D-6A 的 `OracleDemandSelectionReconciler`；再要求 `executions.dependencies.demands` 等於實際對帳通過的版次。 |
| `OracleExecutionProjection` | `project()` 新增可帶對帳結果的多載（原簽章保留）。有對帳結果時：`NOT_SELECTED` 的 Task 若有進行中的 attempt、或狀態為 `IN_PROGRESS`／`QUEUED`，一律拒絕，不產生 ACTUAL；任何 Task 缺少決策即拒絕。`applyTo()` 另外要求 draft 的 `demands` 來源列（版次、`contentHash`）、`revisionVector.demands` 與每個 Task 的 `selectionDecision` 與對帳結果完全一致。新增 `demandsReconciled()` 查詢。 |
| `OracleExecutionDemandWiringTest`（新） | 15 個案例，JDBC 以 `java.lang.reflect.Proxy` 替身（不使用 Mockito），全部為合成資料。 |

## 拒絕順序

1. 既有預檢：非 `SYNTHETIC` 模式、非測試 Schema、授權／證據失效 → 讀取前拒絕。`executions.dependencies.demands` 與 `demands` 證據版次不同 → 既有 validator 於讀取前回 `STALE_SNAPSHOT / SOURCE_DEPENDENCY_CHANGED`，不開交易、不讀清冊。
2. 讀取交易後執行對帳，失敗先暫存。
3. 讀後重查授權：授權變動一律 `ACCESS_DENIED` 優先；對帳本身的 `ACCESS_DENIED`（例如 `SUBJECT_SCOPE_MISMATCH`）也排在來源換版之前。
4. 讀前讀後證據不同 → `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`。對帳放在重查之前，對帳期間任何 pinned 來源變動都會在這一步被攔下。
5. 其餘對帳失敗原樣拋出（`DATA_INCOMPLETE`、`INPUT_INVALID`、`STALE_SNAPSHOT`），不會產生投影。
6. 投影時 `NOT_SELECTED` 執行中 → `FIXED_ASSIGNMENT_CONFLICT / FIXED_FACTS_CONFLICT`（與 Stage 05 驗證器「`IN_PROGRESS` 必須為 `SELECTED` 且有固定占用」一致）。

版次綁定說明：reconciler 一律以 pinned `demands` 版次查清冊，而既有 validator 已在讀取前要求 `executions.dependencies.demands` 等於該版次。因此 Service 內「實際對帳版次 = 執行證據依賴版次」的檢查在現行流程下不會被觸發，屬於防禦性檢查；實際有作用的是「權威清冊回傳版次與 pinned 版次不同即拒絕」（已有測試）。

## 測試

### 開發環境輔助檢查（非 Maven）

JDK 21 `javac -Xlint:all` 編譯正式程式（Spring 以 repo 外的編譯 stub 代替）沒有錯誤或警告。以 repo 外的最小 JUnit shim 執行：`OracleExecutionDemandWiringTest` 15／0／0，`OracleDemandSelectionReconcilerTest` 24／0／0。Mutation 檢查：分別移除「NOT_SELECTED 不得執行」「draft 對帳一致性」「對帳 ACCESS_DENIED 優先」「整個對帳呼叫」，各自至少有 1 項測試失敗。移除版次綁定檢查不會使任何測試失敗，原因見上節。

### Windows Maven 驗收（正式結果）

- 環境：Windows、JDK 17.0.20.1（Eclipse Temurin）、Maven Wrapper 3.9.11。執行前清除 Oracle 相關環境變數，不連線 Oracle。
- 驗收基準 Commit：`e28b95a9d2b15950087c1616c481703296313f73`，執行時工作樹乾淨。
- 腳本：`backend\target\acceptance-tools\run-06d6b-acceptance.ps1 -SkipStage05`（位於 Git 忽略的 `target`）。

| 命令（`backend` 目錄） | 測試數 | 通過 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: | ---: |
| `mvnw.cmd -B "-Dtest=OracleExecutionDemandWiringTest,OracleDemandSelectionReconcilerTest" test` | 39 | 39 | 0 | 0 | 0 |
| `mvnw.cmd -B "-Dtest=OracleExecutionDemandWiringTest,OracleDemandSelectionReconcilerTest,OracleDemandSelectionIntegrationTest,OracleExecutionSnapshotServiceTest,OracleSchedulingReadRepositoryTest,OfflineEvidenceSnapshotValidatorTest" test` | 144 | 142 | 0 | 0 | 2 |
| `mvnw.cmd -B test`（完整 Java 離線回歸，未提供 Python 屬性） | 1,237 | 1,145 | 0 | 0 | 92 |
| Stage 05 的 12 個動態情境 | — | — | — | — | **NOT RUN** |

與 06D-6A 驗收（1,222／1,130／92）相比，總數與通過數各增加 15，正好是新增的 `OracleExecutionDemandWiringTest`；跳過數不變，全部受 `scheduler.*.python`／benchmark 屬性控制。走原建構子的 `OracleExecutionSnapshotServiceTest` 仍為 28 項、0 失敗、1 跳過（Solver 案例），相容行為未改變。

## 未變更與尚缺

- 沒有任何 Spring Bean、HTTP 入口或預設權威；`DemandEntrySource`、`DemandSource`、`SelectionSource` 在正式環境都沒有實作。合成替身只存在測試。
- 既有 06D-5B 測試走原建構子，行為不變；新閘門需呼叫端明確選用。
- Facts→Stage 05 draft 投影（06D-1）仍只存在測試，本批未處理。
- 正式登記清冊、逐次選做、清冊項目對照的權威與撤銷證明仍缺；實機 Execution／Event 非零列、5D-2 寫入與可還原隔離副本維持阻塞。
