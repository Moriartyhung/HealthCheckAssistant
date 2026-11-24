# Stage 06D-6C｜Facts → Stage 05 Draft 投影移入正式元件

- 狀態 `STAGE_06D6C_OFFLINE_MAVEN_VERIFIED`：Java 離線 Maven 驗收完成（Windows，基準 Commit `bbf0bdd2ee5638efd779d73dc65a0429ee5e20b8`）。Stage 05 的 12 個動態情境 **NOT RUN**。此狀態只涵蓋本批 Java 離線投影，不代表 Stage 06 完成。
- 日期 2026-11-24（Asia/Taipei）。分支 `feature/stage06-trusted-source-wiring`，起點 `1bf34f7`（06D-6B 驗收文件）。
- Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。本輪沒有 Oracle 連線、DDL、DML、Migration、GRANT、Solver 或發布變更。 [06D-1](v2_1_stage06d1_offline_snapshot_integration.md) · [06D-6A](v2_1_stage06d6a_demand_selection_wiring.md) · [06D-6B](v2_1_stage06d6b_execution_demand_gate.md)

## 原投影規則的檢查結果

06D-1 的投影只存在測試 `OracleDynamicProjectionTest.project()`。逐行核對後，它混合了兩類內容：

| 類別 | 內容 | 本批處理 |
| --- | --- | --- |
| 由 Oracle 列直接決定 | `time`（Session 起訖與時區）、`sessionId`、`rulesetRevision`／`calendarRevision`、revision vector 的 session／ruleset／calendar、各 source 列的 `sessionId`／`revision`、`visits`、`tasks`、位置觀測的時點與地點、`offerings`（含站點位置）、`capacityWindows`、ALLOW 扣除 BLOCK 的 `offerWindows`、單一核定值的 `travelEdges` | 移入正式 `OracleStage05DraftProjection`，規則與輸出位元組不變。 |
| 無 Oracle 來源或未核定政策 | 示範 envelope 底稿（run、strategy、policies、locks、其餘 sources 欄位等）、逐 occurrence 規則展開、報到後可出發時間、baseline 指派、`visitDueSec`、寫死的 execution 歷史 | 正式元件**不推定**；必須由明確注入的 `Supplement` 提供，缺少即拒絕。06D-1 情境的這些合成決策移到測試輔助類別 `OracleDynamicProjectionFixture`。寫死的 execution 歷史仍只在測試。 |

Stage 05 `hc-scheduler-dynamic/0.1` 契約、Solver、三個 Hash、11 項 revision vector 與五個拒絕狀態都沒有修改。

## 改動

| 檔案 | 改動 |
| --- | --- |
| `OracleStage05DraftProjection`（新） | `project(Facts, Result, Supplement)`：以 06D-6A 對帳結果填入每個 Task 的 `selectionDecision`，只寫 Oracle 決定的區段。`project(OracleExecutionProjection, Supplement)`：只接受 06D-6B 已啟用需求閘門的讀取，使用該讀取**同一交易的 Facts 與同一份對帳結果**，再套用其已驗證的 execution 歷史與 ACTUAL。`prepare(draft)`：呼叫既有 `DynamicReplanFlow.prepare`。 |
| `OracleExecutionProjection` | 保存讀取時的 Facts，並提供同 package 的 `demand()`、`facts()` 取用；公開 API 不變。 |
| `OracleDynamicProjectionTest` | `project()` 改為委派給 `OracleDynamicProjectionFixture`（正式元件＋合成補充資料＋寫死的 execution 歷史）。所有測試與 `preparedSnapshot` 簽章不變。 |
| `OracleDynamicProjectionFixture`（新，測試） | 06D-1 情境的合成補充資料：示範底稿、規則展開（第一條 HARD 規則接在前兩個 occurrence）、可出發時間＝觀測時間、baseline 與 `visitDueSec`。不使用 Mockito。 |
| `OracleExecutionDemandWiringTest` | Fixture 改為同 package 可見，並補上投影所需的關聯列（站點、容量、時窗、動線、規則、位置事件）。這些關聯不在 execution digest 內，06D-6B 的 15 個案例不受影響（已重跑）。 |
| `OracleStage05DraftProjectionTest`（新） | 8 個案例：成功（含 `prepare`）、版本一致、底稿不被修改、只接受啟用閘門的 execution 讀取、需求承諾綁定、NOT_SELECTED 不得有固定占用、缺件拒絕、未核定政策與不合法列拒絕。 |

## Fail-closed 規則

- 沒有對帳結果、Task 缺少決策 → `DATA_INCOMPLETE / SELECTION_EVIDENCE_MISSING`；對帳結果含不存在的 Task → `INPUT_INVALID / TASK_DEMAND_MISMATCH`。
- 底稿不是 `SYNTHETIC`／`SYNTHETIC_REFERENCE` → `ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE`；缺底稿 → `DATA_INCOMPLETE / SNAPSHOT_EVIDENCE_MISSING`；缺 baseline 或 `visitDueSec` → `DATA_INCOMPLETE / BASELINE_ASSIGNMENT_MISSING`；source 列的 kind 在 revision vector 中沒有版次 → `DATA_INCOMPLETE / SOURCE_VERSION_MISSING`。
- 未核定政策 → `POLICY_UNRESOLVED`：缺規則展開（`RULE_EXPANSION_UNRESOLVED`）、可出發時間無法決定（`DEPARTURE_POLICY_UNRESOLVED`）、同一 Visit 有多筆位置觀測（`OBSERVATION_POLICY_UNRESOLVED`）、動線最小值不等於最大值（`TRAVEL_SELECTION_UNRESOLVED`）。
- 時間：非整秒 → `INPUT_INVALID / TIME_PRECISION_UNSUPPORTED`；超出 Session 範圍 → `INPUT_INVALID / TIME_WINDOW_INVALID`。
- 時窗：同一 offering 的 ALLOW 重疊、BLOCK 不在任一 ALLOW 內、未知種類、起訖顛倒 → `INPUT_INVALID / OFFER_WINDOW_INVALID`。
- 規則展開產生的 HARD 約束只要指向非 `SELECTED` 的 Task → `INPUT_INVALID / CONSTRAINT_ON_UNSELECTED_TASK`（沿用 Stage 05 驗證器的既有代碼）。
- 任何 `fixedOccupancies` 或 `locks` 指向非 `SELECTED` 的 Task（不論來自底稿或 execution）→ `FIXED_ASSIGNMENT_CONFLICT / FIXED_FACTS_CONFLICT`。06D-6B 閘門本身也拒絕 NOT_SELECTED 的執行。
- execution 路徑：未啟用需求閘門的讀取 → `DATA_INCOMPLETE / SELECTION_EVIDENCE_MISSING`；底稿中的 demands 承諾與對帳結果不符 → 06D-6B 的 `STALE_SNAPSHOT / SOURCE_CONTENT_CHANGED`。

## 測試

### 開發環境輔助檢查（非 Maven）

- JDK 21 `javac -Xlint:all` 編譯正式程式（Spring 以 repo 外的編譯 stub 代替）：0 錯誤、0 警告。修改後的 `OracleDynamicProjectionTest` 以 repo 外的 Mockito 編譯 stub 完成型別檢查，只出現原本就有的 varargs 警告。
- **與原測試投影逐位元組比對**：把改動前的 `project()` 原樣抽出，用與 `preparedSnapshot` 相同的 JDBC 列，比對新舊輸出。預設、4C ABDOMEN variant、全部選做、第二項執行中等 4 個情境，JSON 樹、序列化位元組、`DynamicReplanFlow.prepare` 後的位元組全部相同。刻意修改正式元件的一個輸出值時，4 個情境都被判為不同。
- 以 repo 外的最小 JUnit shim 執行：`OracleStage05DraftProjectionTest` 8／0／0、`OracleExecutionDemandWiringTest` 15／0／0、`OracleDemandSelectionReconcilerTest` 24／0／0。
- Mutation 檢查：分別拿掉「NOT_SELECTED 固定占用」「約束指向未選」「動線範圍」「多筆位置觀測」「多餘選擇」「ALLOW 重疊」等檢查，各自至少有 1 項測試失敗。「BLOCK 必須恰有一個宿主」與「execution 必須已啟用閘門」兩項拿掉後沒有測試失敗：前者因 ALLOW 不重疊已保證宿主唯一，後者因下一步缺對帳結果仍以相同代碼拒絕，屬於等價的雙重檢查。

### Windows Maven 驗收（正式結果）

- 環境：Windows、JDK 17.0.20.1（Eclipse Temurin）、Maven Wrapper 3.9.11。執行前清除 Oracle 相關環境變數，不連線 Oracle。
- 驗收基準 Commit：`bbf0bdd2ee5638efd779d73dc65a0429ee5e20b8`，執行時工作樹乾淨。
- 腳本：`backend\target\acceptance-tools\run-06d6c-acceptance.ps1 -SkipStage05`（位於 Git 忽略的 `target`）。

| 命令（`backend` 目錄） | 測試數 | 通過 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: | ---: |
| `mvnw.cmd -B "-Dtest=OracleStage05DraftProjectionTest,OracleExecutionDemandWiringTest,OracleDemandSelectionReconcilerTest" test` | 47 | 47 | 0 | 0 | 0 |
| 相關 9 個類別（加上 `OracleDynamicProjectionTest`、`OfflineOracleSnapshotIntegrationTest`、`OracleDemandSelectionIntegrationTest`、`OracleExecutionSnapshotServiceTest`、`OracleSchedulingReadRepositoryTest`、`OfflineEvidenceSnapshotValidatorTest`） | 188 | 180 | 0 | 0 | 8 |
| `mvnw.cmd -B test`（完整 Java 離線回歸，未提供 Python 屬性） | 1,245 | 1,153 | 0 | 0 | 92 |

| 類別 | 測試數 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: |
| `OracleStage05DraftProjectionTest` | 8 | 0 | 0 | 0 |
| `OracleDynamicProjectionTest` | 3 | 0 | 0 | 1 |
| `OfflineOracleSnapshotIntegrationTest` | 33 | 0 | 0 | 5 |
| `OracleExecutionDemandWiringTest`（06D-6B） | 15 | 0 | 0 | 0 |
| `OracleDemandSelectionReconcilerTest` | 24 | 0 | 0 | 0 |
| `OracleDemandSelectionIntegrationTest` | 15 | 0 | 0 | 1 |
| `OracleExecutionSnapshotServiceTest` | 28 | 0 | 0 | 1 |

與 06D-6B 驗收（1,237／1,145／92）相比，總數與通過數各增加 8，正好是新增的 `OracleStage05DraftProjectionTest`；跳過數不變。06D-1 投影的既有使用者跳過數與 06D-6A 驗收時相同，跳過的都是需要 Solver／Python 的案例（例如 `solvesOnlyTheProjectedSyntheticRequest`），因此**投影交給實際 Solver 的路徑在本輪沒有執行**。

### Stage 05 動態回歸

**NOT RUN**。需依 [scheduler-offline/README](../../../scheduler-offline/README.md) 重建固定原型 `daed618` 與 64 位元 CPython 3.14／3.13、ortools 9.15.6755 後另行執行；完成前不得記為通過。

## 剩餘阻礙

- 規則展開、可出發條件、位置觀測選擇、動線範圍選值、baseline／鎖、政策與 envelope 底稿仍沒有正式權威來源；正式元件對它們一律拒絕或要求明確注入，測試用的只是 06D-1 合成決策。
- 寫死的 execution 歷史仍只存在 06D-1 測試；正式路徑只接受 06D-6B 已驗證的 execution 讀取。
- 正式 Solver 與發布維持關閉；本元件沒有 Spring Bean、HTTP 入口或預設權威。
- 實機 JDBC、5D-2 寫入、可還原隔離副本維持阻塞；06D-2、06B 維持 BLOCKED。
