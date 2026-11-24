# Stage 06D-6A｜個人需求與逐次選做的正式對帳接線

- 狀態 `STAGE_06D6A_OFFLINE_MAVEN_VERIFIED`：Java 離線 Maven 驗收完成（Windows，基準 Commit `a68d1b523fa59867703792c1bc3a860b5255ac52`）。Stage 05 的 12 個動態情境 **NOT RUN**。此狀態只涵蓋本批 Java 離線接線，不代表 Stage 06 完成。
- 日期 2026-11-24（Asia/Taipei）。工作區為交接快照 `HCA-stage06`（宣稱來源：原負責人 `review/v2.1-scheduler-demo` 的 `27f6b947…`；快照本身無法驗證該 Commit），獨立根提交，分支 `feature/stage06-trusted-source-wiring`，無 remote。
- Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。本輪沒有 Oracle 連線、DDL、DML、Migration、GRANT 或 Solver／發布變更。 [06D-5A](v2_1_stage06d5a_wiring_gap_review.md) · [06D-5B](v2_1_stage06d5b_execution_reader_wiring.md) · [06D-4C](v2_1_stage06d4c_demand_selection_validation.md)

## 缺口與本批範圍

06D-4C 的需求／選做對帳（核定清冊 ↔ Oracle Task ↔ 逐次決策 ↔ 承諾摘要）原本只存在測試 fixture `OracleDemandSelectionIntegrationTest.DemandFixture.reconcile`，正式程式沒有對應元件。Reader 因此一直回報 `DEMAND_AND_SELECTION_EVIDENCE_MISSING`。本批把該邏輯移入正式程式，並讓 4C 既有整合測試改用正式實作。

| 元件 | 改動 |
| --- | --- |
| `registration/DemandSource` | 新增 `default Resolution check(Query)` 與 `Resolution` record。預設實作只包裝 `resolve()`，沒有可用的核定 catalog hash，下游一律視為缺件。既有 `resolve()` 與呼叫端不變。 |
| `registration/CatalogDemandSource` | 覆寫 `check()`，直接回傳既有 `inspect()` 的拒絕碼與 registry 核定的 `approvedCatalogHash`。不增加 registry 讀取、不改任何驗證條件。 |
| `scheduling/oracle/OracleDemandSelectionReconciler`（新） | 以同一唯讀交易取得的 `OracleSchedulingReadRepository.Facts`，加上注入的 `DemandSource` 與 `SelectionSource`（逐次決策唯讀 port），逐 Visit 對帳。輸出 Task→決策、需求版次與承諾摘要。無預設權威、無 Spring 自動接線、無 HTTP 入口。 |
| `OracleDemandSelectionIntegrationTest`（4C） | fixture 不再自帶對帳邏輯，改為只提供合成 port，並呼叫正式 reconciler。原 11 個情境與期望值不變。 |
| `OracleDemandSelectionReconcilerTest`（新） | 24 個案例（含 12 組拒絕碼對映），直接建構 `Facts`，不使用 Mockito。 |

## 對帳規則

1. **授權先行**：所有要求的受檢者須在 grant alias 內，否則 `ACCESS_DENIED / SUBJECT_SCOPE_MISMATCH`；pinned `demands` 證據的 scope 須同場次／Ruleset，否則 `ACCESS_DENIED / SOURCE_SCOPE_MISMATCH`。兩者都在任何來源讀取前判定。
2. **涵蓋**：每個讀到的 Visit 都須有對應的需求請求，反之亦然；Visit 外的 Task 不得被略過；需求總數須等於 pinned coverage 的 `memberCount`。否則 `DATA_INCOMPLETE / SOURCE_COVERAGE_UNCONFIRMED` 或 `INPUT_INVALID / TASK_DEMAND_MISMATCH`。
3. **清冊版次綁定**：catalog reference 一律以 pinned 版次組成（`demand:<manifest>/r<pinned>/entry-NNNN`），呼叫端無法替換為新版。回傳版次、場次、Ruleset、受檢者、`rulesetRowVersion` 逐項核對。
4. **Task 精確對應**：以 `(examCode, occurrenceNo, variantCode, required, earliestStartAt, latestEndAt)` 一對一對應核定清冊；缺漏、重複、variant 不符、Visit occurrence ≠ 1 皆 `INPUT_INVALID / TASK_DEMAND_MISMATCH`。
5. **逐次決策**：每個清冊項目都要有 `SELECTED` 或 `NOT_SELECTED` 的明確決策，具 evidence ref、版次等於需求版次；不以 `REQUIRED=N` 推定。缺件為 `DATA_INCOMPLETE / SELECTION_EVIDENCE_MISSING`。決策的 Task 不符、多出清冊外的決策，或必要項目被標為 `NOT_SELECTED`，皆為 `INPUT_INVALID / TASK_DEMAND_MISMATCH`。
6. **承諾摘要**：`hash({catalogHash, choices[{taskId, decision, evidenceRef, revision}]})`，使用契約既有的 canonical JSON hash，依 Visit 再依清冊順序排列。須等於 pinned `demands.digest`，否則 `STALE_SNAPSHOT / SOURCE_CONTENT_CHANGED`。單一受檢者時與 4C fixture 原公式產生相同位元組（已實測兩種建構方式的 hash 相等）。

`CatalogDemandSource` 拒絕碼對映：`SOURCE_NOT_APPROVED`→`DATA_INCOMPLETE/DEMAND_UNAPPROVED`；`SOURCE_REVOKED`→`STALE_SNAPSHOT/SOURCE_EVIDENCE_INACTIVE`；`SOURCE_SUPERSEDED`、`SOURCE_GENERATION_CHANGED`、`SOURCE_EVIDENCE_CHANGED`→`STALE_SNAPSHOT/SOURCE_VERSION_CHANGED`；`HASH_MISMATCH`、`SOURCE_EVIDENCE_MISMATCH`→`STALE_SNAPSHOT/SOURCE_CONTENT_CHANGED`；`SOURCE_CONTEXT_MISMATCH`、`DEMAND_SOURCE_MISMATCH`→`ACCESS_DENIED/SOURCE_SCOPE_MISMATCH`；其餘→`DATA_INCOMPLETE/SOURCE_EVIDENCE_MISSING`。

五個既有拒絕狀態與 11 項 revision vector、三個 Hash 的語意未變更。

## 測試

### Windows Maven 驗收（正式結果）

- 環境：Windows、JDK 17.0.20.1（Eclipse Temurin）、Maven Wrapper 3.9.11（`backend/mvnw.cmd`）。執行前清除 `DB_URL`、`DB_PASSWORD`、`SPRING_PROFILES_ACTIVE` 等變數，不連線 Oracle。
- 驗收基準 Commit：`a68d1b523fa59867703792c1bc3a860b5255ac52`。
- 首輪（`aac75c2`）三個命令均在 `testCompile` 失敗：4C 測試呼叫了 `OfflineOracleSnapshotIntegrationTest` 內 private 巢狀類別的方法。`a68d1b5` 只修改該測試建立授權 alias 的方式（+3／−1 行），正式程式與期望值未變。

| 命令（`backend` 目錄） | 測試數 | 通過 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: | ---: |
| `mvnw.cmd -B -Dtest=OracleDemandSelectionReconcilerTest test` | 24 | 24 | 0 | 0 | 0 |
| `mvnw.cmd -B "-Dtest=OracleDemandSelectionReconcilerTest,OracleDemandSelectionIntegrationTest,OracleExecutionSnapshotServiceTest,OracleSchedulingReadRepositoryTest,OfflineEvidenceSnapshotValidatorTest" test` | 129 | 127 | 0 | 0 | 2 |
| `mvnw.cmd -B test`（完整 Java 離線回歸，未提供 Python 屬性） | 1,222 | 1,130 | 0 | 0 | 92 |
| Stage 05 的 12 個動態情境 | — | — | — | — | **NOT RUN** |

92 個跳過全部受 `scheduler.*.python`／benchmark 系統屬性控制（Python 相關的 6 個類別全數跳過，其餘分布在 Oracle／Demo 類別）。相關整合測試的 2 個跳過是 4C 需 Solver 的正例（兩組參數，Surefire 計 1）與 `OracleExecutionSnapshotServiceTest` 的 1 個 Solver 案例。4C 其餘 14 項通過，其中「讀取中換版」與「撤銷」情境會先讓正式 reconciler 對帳成功，於 Maven 下實際驗證了承諾摘要與 4C 原公式一致。總數與 06D-5B 的 1,269 不可直接比較：該數字是帶 Python 屬性執行的結果。

### 開發環境的輔助檢查

開發環境無法連到 Maven Central。曾以 JDK 21 `javac -Xlint:all` 編譯正式程式（Spring 只用 repo 外的編譯 stub），並以 repo 外的最小 JUnit shim 執行新單元測試（24／0／0），另做 mutation 檢查。這些只是輔助，不取代上表結果。

### Stage 05 動態回歸（未執行）

需要依 [scheduler-offline/README](../../../scheduler-offline/README.md) 從固定原型 `daed618` 加上 `stage03b-model.patch`、`stage03c-hooks.patch` 重建，並準備 64 位元 CPython 3.14／3.13 與原型鎖定依賴（ortools 9.15.6755）。快照不含原本的 `backend/target/stage03c`。完成前一律記為 NOT RUN。

## 尚缺與阻塞

- 正式核定的登記／套餐清冊權威、逐次選做決策權威、其 issuer、撤銷與完整性證明都未提供。本批只有 port 與合成測試替身，**沒有任何合成資料被當作正式來源**；正式模式仍由上游 `Mode.FORMAL` 拒絕。
- Reconciler 尚未接入 `OracleExecutionSnapshotService` 或其他服務。`executions.dependencies.demands` 目前只比對 manifest 內的版次，尚未比對「實際對帳通過」的版次（見下一批）。
- Facts→Stage 05 draft 的投影（06D-1）仍只存在 `OracleDynamicProjectionTest.project`，正式程式沒有對應元件。
- 現有 catalog 只支援每受檢者 Visit occurrence 1；多 Visit 策略待場務核定。
- 實機：Execution／Event View 非零列、5D-2 七筆寫入、可還原隔離副本，都維持原阻塞。

## 下一批建議

1. 在 `OracleExecutionSnapshotService` 以額外 opt-in 建構參數接入 reconciler：同一交易的 Facts 先通過需求對帳，`executions.dependencies.demands` 必須等於實際對帳的版次，`NOT_SELECTED` 的 Task 不得產生 ACTUAL 占用。保留原建構子的行為與既有測試。
2. 將 06D-1 的 Facts→Stage 05 draft 投影從測試移入正式程式（例如 `OracleSnapshotProjection`），讓測試只提供 JDBC 替身。
3. 兩者完成後，Reader 的 `DEMAND_AND_SELECTION_EVIDENCE_MISSING` 才能改由實際對帳結果決定，不在本批改動。
