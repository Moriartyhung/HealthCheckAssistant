# Stage 06D-4D｜Execution 與 Observation 來源整合驗證

- 狀態 `STAGE_06D4D_OFFLINE_VALIDATED`
- 查核日期 2026-11-23（Asia/Taipei）。工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支為 `review/v2.1-scheduler-demo`。起始 HEAD 為 `85bbe1fd80665bb9a7b842e310c08a2c77ef9330`，祖先檢查通過，工作樹乾淨。
- Stage 06D-4C 已離線驗收。Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。本次使用合成場景、JDBC mock 與既有離線 Solver。 [06D-4C](v2_1_stage06d4c_demand_selection_validation.md) · [Stage 05 狀態矩陣](v2_1_stage05a_state_observation_matrix.md) · [06C-1 設計](v2_1_stage06c_execution_observation.md) · [06D-3 規劃](v2_1_stage06d3_source_implementation_plan.md)

## 現有資料與契約

| 來源 | 欄位與既有讀取 | 排程投影與尚缺證據 |
| --- | --- | --- |
| `HC_EXECUTION` | `EXECUTION_ID`、Task／Visit／Session／Ruleset／Exam、Offering、`ATTEMPT_NO`、`STATUS`、`QUEUED_AT`、`STARTED_AT`、`ENDED_AT`、`SOURCE_KIND`、`ROW_VERSION`。現有排程 Reader 未查。 | 供應 `observations.tasks` 的 attempt、Offering、實際起訖。執行中須取得獨立、同 attempt 的預計結束。列版不足以證明集合完整或事件核定。 |
| `HC_EXEC_EVENT` | `EVENT_ID`、Task、可空 Execution ID、`EVENT_TYPE`、`OCCURRED_AT`、`RECORDED_AT`、來源類型、操作者、idempotency request key 與摘要。現有排程 Reader 未查。 | 同 Task／attempt 的 `STARTED`、`TASK_COMPLETED` 與狀態列交叉確認。記錄時間保留事件順序用途，起訖取發生時間。正式核定角色、修訂／撤銷水位與完整集合讀取仍缺。 |
| `HC_VISIT_EVENT` | `VISIT_EVENT_ID`、Visit／Ruleset、類型、`OCCURRED_AT`、位置、來源、摘要與建立欄位。Reader 只查 `ARRIVED / LOCATION_OBSERVED`。DDL 的 `SCOPE_GENERATION` 用於相容範圍異動。 | 報到與位置分別驗證。位置、觀測時點與可出發時點投影至 `observations.visits`；有效期、修訂／更正、撤銷與來源優先序另需權威證據。 |
| `HC_VISIT_EXAM`、`HC_VISIT` | Reader 與 Visit／Task 讀取 DTO 已涵蓋 Task 狀態、occurrence、完成時間及列版，以及 Visit 報到、release 與列版。 | Task 完成時間須與同 attempt 的實際結束及完成事件一致。`CHECKED_IN_AT` 可對帳到場，無法提供位置。Task 取消與 Execution 中止屬不同生命週期。 |
| 既有驗證器 | `OracleSchedulingReadRepository.Facts` 提供有範圍的資料列；`OfflineEvidenceSnapshotValidator.SourceEvidence` 及 revision vector 驗證 `executions / observations`，`OfflineExecutionEvidenceValidator` 處理歷史、出發、預計結束、固定占用及容量。 | Stage 05 保留 `fixedOccupancies` 與 `locks` 獨立待驗。Java `DynamicReplanVerifier` 獨立檢查 route、capacity、固定事實及 HARD 規則。 |

[Oracle DDL](../phase-02b/production/V2000_001_tables.sql) · [DDL 約束](../phase-02b/production/V2000_003_checks.sql) · [Oracle Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [Task DTO](../../../backend/src/main/java/com/healthcheckassistant/v2/visit/dto/TaskResponse.java) · [證據驗證器](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/OfflineExecutionEvidenceValidator.java)

## 合成整合與 Execution／事件矩陣

新增 `OracleExecutionObservationIntegrationTest`。它重用 `OfflineOracleSnapshotIntegrationTest.Sample` 的 scope、前後版本查核及 Stage 05 transport；`OracleDynamicProjectionTest` 增加 `ARRIVED` 與可取得 Reader 投影事實的測試回呼。合成權威提供同一場景的 Oracle 形狀 attempt、現場事件、估計與位置證據。前兩者經 test fixture 投影，真實的現有 Reader 路徑只經 JDBC mock 提供 Visit／Task 及 Visit Event。快照先綁合成來源摘要及兩個來源 revision，再由既有 Validator 複驗。前後查詢使用同一組受控範圍與來源，無需連線 Oracle。 [新整合測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleExecutionObservationIntegrationTest.java)

| 情境 | 預期與實測 |
| --- | --- |
| `PENDING` | 合成 attempt 集已證明無活躍執行，待做 Task 可產生可變指派。此例明確提供 Stage 05 合成契約可用的同地點移動證據。正式 Oracle 同地點動線仍待核定。 |
| `QUEUED` | 核對 `QUEUED_AT` 與 `QUEUED` 事件，不推算實際開始，回 `POLICY_UNRESOLVED / QUEUED_POLICY_UNRESOLVED`。 |
| `IN_PROGRESS` | 核對 `STARTED_AT` 與 `STARTED` 事件，保留 Task、attempt 與 Offering。實際開始 20 秒，核定估計結束 55 秒，Stage 05 將該筆保留為 `ACTUAL`。 |
| `COMPLETED` | 核對既有 Task 完成時間、attempt 結束時間與 `TASK_COMPLETED` 事件。實際起訖 20／40 秒保留為歷史，已完成 Task 未出現在新指派。 |
| `CANCELLED` | 獨立合成取消證據與原因可使 Task 退出候選。同場次這個情境回 `NO_REMAINING_TASKS`。取消後轉態規則與正式入口仍待核定。 |
| 缺 Execution 來源、開始缺列值或事件、結束缺事件或 Task 完成時間不一致 | `DATA_INCOMPLETE`，分別為 `SOURCE_EVIDENCE_MISSING`／`EXECUTION_HISTORY_MISSING`。不採記錄時間或 WS1 發碼時間填補。 |
| 結束早於開始 | `DATA_INCOMPLETE / EXECUTION_HISTORY_INVALID`，沿用歷史一致性拒絕。 |
| 缺預計結束／估計到期 | `DATA_INCOMPLETE / EXECUTION_ESTIMATE_MISSING` 或 `STALE_SNAPSHOT / EXECUTION_ESTIMATE_INACTIVE`。合成 Solver 回覆途中到期同樣丟棄。 |
| 同 Task 矛盾的兩個執行中 attempt／跨場次 attempt | `FIXED_ASSIGNMENT_CONFLICT / FIXED_FACTS_CONFLICT` 或 `ACCESS_DENIED / SOURCE_SCOPE_MISMATCH`，均於合成投影邊界拒絕。 |
| JDBC 查詢中 Execution／Observation 換版 | 以舊已承諾來源組裝後，權威再查拒絕 `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`。 |

## 位置、固定占用與 HARD 驗證

| 情境 | 預期與實測 |
| --- | --- |
| 獨立報到與位置 | `ARRIVED` 時點與 `CHECKED_IN_AT` 相符，位置則由另一筆 `LOCATION_OBSERVED` 提供，正常例為第 40 秒觀測與可出發。單有報到時回 `DATA_INCOMPLETE / OBSERVATION_MISSING`。 |
| 位置過期或撤銷 | 到 `validUntil` 即回 `STALE_SNAPSHOT / SOURCE_EVIDENCE_INACTIVE`。撤銷引用原位置事件、推進撤銷世代，讀中撤銷丟棄結果，再讀仍拒絕。 |
| 更新位置證據 | 修訂引用原位置事件，帶新來源及 revision，將可出發時間改為 58 秒。新快照綁新版本及 Hash，須等有向移動的 7 秒，後繼在第 65 秒或其後開始。 |
| 容量消耗 | 另一 Visit 在同一站競爭相同時段。容量 1 時，待做服務正好從 ACTUAL 半開占用結束的第 55 秒開始。容量 2 時可在第 51 秒開始。 |
| 固定占用超量 | 需求 2 超過站點容量 1，回 `FIXED_ASSIGNMENT_CONFLICT / FIXED_CAPACITY_CONFLICT`。 |
| 固定占用與人工鎖矛盾 | 人工鎖保留基準的第 20–40 秒，實際占用為第 20–55 秒，回 `FIXED_ASSIGNMENT_CONFLICT / FIXED_FACTS_CONFLICT`。 |
| Java 獨立檢查 HARD | 在估計結束第 50 秒的情境，改寫 Solver 回覆為第 59–79 秒。本身滿足有向移動與服務窗，仍違反 10 秒 HARD 最小間隔，Java 回 `CHECK_FAILED`。 |

正常合成流程維持 `SYNTHETIC / NOT_PUBLISHED`。所有拒絕都沒有收據或可發布候選。狀態、約束與目標維持既有規格。

## 實際測試命令與結果

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @("-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py", "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto", "-Dscheduler.test.python=$stub")
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleExecutionObservationIntegrationTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleExecutionObservationIntegrationTest,OracleDemandSelectionIntegrationTest,CatalogDemandSourceTest,FormalSnapshotAssemblerTest,OfflineEvidenceSnapshotValidatorTest,OracleSchedulingReadRepositoryTest,OfflineOracleSnapshotIntegrationTest,OracleDynamicProjectionTest,DynamicReplanIntegrationTest,Stage05fDynamicBenchmarkTest' '-Dscheduler.dynamic.benchmark=true' test
```

| 執行範圍 | 通過 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: |
| 定向初輪 | 20 | 2 | 0 | 0 |
| 定向修正後 | 24 | 0 | 0 | 0 |
| 最終相關 Java 與 Stage 05 回歸 | 223 | 0 | 0 | 0 |

初輪待做情境缺明確的同地點移動證據，另有容量測試沿用了不相關路線，讓 makespan 的平手結果無法證明容量差異。只修正 fixture，保留既有 Hard／Soft Constraints、目標與診斷。最終回歸包含定向測試，數量有重疊。Stage 05 的 5／20／50 人、四種策略共 12 個動態情境均為 CANDIDATE_READY / PASSED / NOT_PUBLISHED。

## 正式來源缺口、Reader 與下一階段

- **Reader 需要另外核定擴充。** 可重用現有授權與 Oracle 唯讀交易，在既有 Session／Visit／Task／Ruleset 範圍內，新增 `HC_EXECUTION` 與 `HC_EXEC_EVENT` 的受限讀取及 typed 投影，同時核對 Offering、Task occurrence、attempt、狀態、事件時點與列版。資料庫側的讀權與投影須由 DBA 核定。事件原始內容、操作者原始識別及真實受檢者資料無需進 Solver。既有 Visit Event 查詢可繼續支援報到及位置，另外向核定來源取得時間效期及事件水位。
- **操作入口及核定。** 認定誰可回報開始、結束、報到、位置與可出發時點，誰能發出或撤銷估計、取消、重試及修正。需要同來源可追溯事件版本、撤銷引用與完整性聲明；WS1／WS2 的舊紀錄只在其可證明範圍內使用。本輪的假資料與測試替身不構成正式驗收。
- **Baseline／Lock 進入條件。** 經人工審核後，取得同場次的基準 run／版本、逐次 Task 與指派證據，定義鎖的核定角色、事件範圍與完整性證明，包括可信空鎖集合。以已驗證的 ACTUAL 占用作對照，測試相容鎖單次計量、互斥鎖拒絕，以及基準／鎖換版使舊快照失效。正式來源及測試權限各自核定。 [06C-1 Baseline／Lock](v2_1_stage06c_baseline_lock.md)

本階段未連線正式或測試 Oracle，未執行 Migration、調整 Schema、改動正式 Reader 或建立寫入入口。停止於 06D-4D。
