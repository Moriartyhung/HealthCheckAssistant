# Stage 06D-4E｜Baseline 與人工鎖定來源整合驗證

- 狀態 `STAGE_06D4E_OFFLINE_VALIDATED`
- 查核日期 2026-11-23（Asia/Taipei）。工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支為 `review/v2.1-scheduler-demo`。起始 HEAD 為 `20acb40f440db79f99265982fe3370c67c96b39e`，祖先檢查通過，工作樹乾淨。
- Stage 06D-4D 已離線驗收。Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。本階段使用合成來源、JDBC mock 與既有離線 Solver。 [06D-4D](v2_1_stage06d4d_execution_observation_validation.md) · [06C-1 Baseline／Lock](v2_1_stage06c_baseline_lock.md) · [Revision Vector](v2_1_stage06c_revision_vector.md) · [06D-3 規劃](v2_1_stage06d3_source_implementation_plan.md)

## 來源、既有結構與程式

| 現有或設計來源 | 可用內容 | 缺口及 Reader 現況 |
| --- | --- | --- |
| V2.0 正式 DDL 的 `HC_SESSION`、`HC_VISIT_EXAM`、`HC_OFFERING`、容量日曆表 | 場次／Ruleset／日曆、Task 主鍵和 occurrence、Offering／站點、服務時窗及容量。Reader 可讀。 | 只能對帳原指派，無核定 run、指派版本、active plan 或鎖集合。 |
| V2.0 正式 DDL 的 `HC_EXECUTION`、`HC_EXEC_EVENT` | 可承載實際 attempt、Offering、起訖及事件，作 ACTUAL 的事實基礎。 | 現有 Reader 未查兩表。06D-4D 的 Execution 資料仍由測試替身提供。需要核定的實際時間、預計結束及完整事件水位。 |
| V2.1 ERD 的 `HC_PLAN_RUN`、`HC_PLAN_CANDIDATE`、`HC_PLAN_TASK`、`HC_SESSION.ACTIVE_PLAN_RUN_ID` | 設計預留基準／候選 run 與 parent、原指派起訖及 `LOCK_KIND`。（`NONE / ACTUAL / MANUAL`） | V2.0 最終 DDL 排除這些表、欄位及 FK。設計上的 `LOCK_KIND` 亦無法單獨證明授權、解鎖歷史或完整空集合。 |
| Stage 05 與 Java 既有元件 | `SYNTHETIC_REFERENCE`、逐次 Task 指派、鎖與固定占用、`DynamicReplanFlow`、`OfflineEvidenceSnapshotValidator.SourceEvidence`、`OfflineExecutionEvidenceValidator`、`DynamicReplanVerifier`。 | 只能放行合成結果。正式基準權威、同場次 active 指標及逐次鎖定、解鎖、到期、重新核定來源仍待確認。 |

[V2.0 資料表](../phase-02b/production/V2000_001_tables.sql) · [V2.0 排除項](../phase-02b/05-final-sql-review.md) · [V2.1 ERD](../phase-02a/02-v2-schema-and-erd.md) · [Oracle Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [Stage 05 契約](v2_1_stage05a_dynamic_rescheduling_contract.md)

## 離線整合與版本綁定

新增 `OracleBaselineLockIntegrationTest`。既有 `OracleExecutionObservationIntegrationTest.Scene` 改為同 package 可重用，Execution、Observation 和 JDBC mock 仍由 06D-4D 場景提供。本批新增同場次合成權威，發布不可變基準、逐次指派、鎖定／解鎖事件及有水位的完整鎖集合。它供應 06C-2 的兩份 proof，`baseline` 依賴場次版本，`locks` 依賴精確基準 revision。基準換版時同時重新取證鎖集合。合成核定與角色只供離線測試。

基準綁 Run ID、Session、revision、Task／Visit／Exam／occurrence、Offering／站點及原計畫半開起訖。鎖事件綁本次來源角色、授權引用、run/revision、鎖 ID、作用時間及精確原指派。已通知案例由合成權威明確核定為 MANUAL，未建立通知自動鎖定的正式規則。解除指向原鎖 ID 並提升集合版。再次核定即使相同 Task、Offering 和起訖，也取得新 ID 與新版。鎖和 ACTUAL 同時存在且一致時，wire 保留兩份證據，只有一筆固定占用。

Fixture 在讀取前固定基準、鎖集合、來源摘要與預期 Hash。實際組裝時，使用既有 Java 驗證器查核 scope、版本、依賴及前後生命週期。過期、撤銷或版本更換均丟棄舊視圖。Stage 05 既有 `baselineResultHash`、`snapshotHash`、`inputHash`、`baseRevisionHash` 規則維持。 [本次整合測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleBaselineLockIntegrationTest.java) · [證據驗證](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/OfflineEvidenceSnapshotValidator.java)

## 完整性、拒絕與固定占用矩陣

| 情境 | 預期及最終結果 |
| --- | --- |
| 完整基準、已證明空鎖集 | 接受。剩餘 Task 產生可變指派。同 Exam 未選的 occurrence 2 不會套用 occurrence 1 的指派。 |
| 已通知且經合成核定，或明確人工鎖 | 均保留 `MANUAL`、原站點 72 及半開時段 `[55,75)`，無可移動的 candidate ID。 |
| Baseline 來源缺失或未核定 | `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING` 或 `SOURCE_UNAPPROVED`，無投影。 |
| 核定基準漏掉已選 Task，或鎖 Task 未納入基準 | `DATA_INCOMPLETE / BASELINE_ASSIGNMENT_MISSING`。 |
| Baseline 來源過期或已撤銷 | `STALE_SNAPSHOT / SOURCE_EVIDENCE_INACTIVE`，拒絕舊快照。 |
| 鎖集合沒有覆蓋證明／無核定角色／角色不可信 | `DATA_INCOMPLETE / SOURCE_COVERAGE_UNCONFIRMED`、`DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING`、`ACCESS_DENIED / SOURCE_AUTHORITY_MISMATCH`。 |
| 跨場次基準或鎖證據 | `ACCESS_DENIED / SOURCE_SCOPE_MISMATCH`，進投影前拒絕。 |
| occurrence 或鎖定起訖與基準不符 | `FIXED_ASSIGNMENT_CONFLICT / FIXED_FACTS_CONFLICT`。合成來源轉接先對帳，保留現有診斷。 |
| 鎖 wire revision 不一致或到有效期限 | `STALE_SNAPSHOT / STALE_SNAPSHOT`，沿用 Stage 05 比對集合版與半開時間窗的診斷。 |
| 鎖依賴已替換的基準版 | `STALE_SNAPSHOT / SOURCE_DEPENDENCY_CHANGED`。 |
| 查詢中基準替換、新增鎖、解除鎖，或解鎖後重新鎖定 | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`。以已更新的來源重用舊投影仍被拒絕。重新取證後基準與鎖版及版本 Hash 隨之更新。 |
| 解鎖與重新核定相同內容 | 重新鎖定的 Task、Offering、原時段及有效窗可相同，鎖 ID、集合版與 `baseRevisionHash` 不同。中間的完整空鎖集合可獨立驗證。 |
| 人工鎖需求 2、站點容量 1 | `FIXED_ASSIGNMENT_CONFLICT / FIXED_CAPACITY_CONFLICT`，不進 Solver。 |
| 歷史鎖或進行中人工鎖與 Execution 矛盾 | `FIXED_ASSIGNMENT_CONFLICT / FIXED_FACTS_CONFLICT`。一致的已完成歷史鎖可保留，已完成 Task 不重新排程。 |
| 同一 ACTUAL 與 MANUAL 完全一致 | 容量 1 可行。兩份證據保留，站點只有一筆 ACTUAL 占用，後繼須滿足其估計結束與 HARD 間隔。 |
| 改寫 Solver 回覆，移動已鎖定的 MANUAL 時段 | `CHECK_FAILED`，Java 獨立驗算拒絕，無收據。 |
| 完整 `SYNTHETIC_REFERENCE` 請求正式模式 | `ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE`，無投影。 |

拒絕案例均無收據或可發布候選，正常合成重排維持 `SYNTHETIC / NOT_PUBLISHED`。未變更正式 Java、Solver Hard／Soft Constraints、目標或 Hash 語意。

## 實際測試

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @("-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py", "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto", "-Dscheduler.test.python=$stub")
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleBaselineLockIntegrationTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleBaselineLockIntegrationTest,OracleExecutionObservationIntegrationTest,OracleDemandSelectionIntegrationTest,FormalSnapshotAssemblerTest,OfflineEvidenceSnapshotValidatorTest,OracleSchedulingReadRepositoryTest,OfflineOracleSnapshotIntegrationTest,OracleDynamicProjectionTest,DynamicReplanIntegrationTest,Stage05fDynamicBenchmarkTest' '-Dscheduler.dynamic.benchmark=true' test
```

| 執行範圍 | 通過 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: |
| 首輪定向 | 26 | 0 | 0 | 0 |
| 最終相關 Java 與 Stage 05 回歸 | 238 | 0 | 0 | 0 |

Stage 05 的 5／20／50 人各四種策略共 12 個動態情境，均為 CANDIDATE_READY / PASSED / NOT_PUBLISHED。 最終回歸含 28 項 Baseline／Lock 定向測試，包含補上的基準漏項及已完成歷史鎖案例。兩輪數量有重疊。

## 正式來源缺口及下一階段最小方案

- **先評估現有權威服務。** 由調度責任人核定不可變基準 run 及逐次指派，核定範圍、操作角色、通知何時具備鎖定效力、同場次鎖集合及解鎖／撤銷事件。若已有可回查的權威儲存與單調集合版本，可重用現有儲存。若欠缺，才評估 06D-3 的候選單一版次表或既有 V2.1 設計分階段落地，保存不可變版本、active 指標、事件水位及核定／撤銷。兩種持久化路徑不應為同一來源重複實作。
- **Reader 最小接線。** 先加受場次與已核定用途限制的唯讀 Java 來源接點，供應核定基準與鎖集合，並與現有 Oracle Reader 的 Task occurrence、Offering、日曆和 Execution 證據交叉核對。前後重查完整性、撤銷、依賴和共同讀視圖。無完整空集或 ACTUAL 時保留拒絕。若權威落 Oracle，由 DBA 另審受限投影及最小讀權。
- **下一階段建議。** 人工確認基準及鎖的權威角色與後端可回查性後，先做只讀來源與跨來源版本鏈的窄切片，測試核定、替換、撤銷及共同讀視圖。仍缺證據的來源維持拒絕，實機核准另行取得。Stage 06B 與 06D-2 仍為 BLOCKED。

本輪未連線 Oracle、未執行 Migration、未修改 Schema，也未新增正式鎖定、儲存或發布入口。停止於 06D-4E。
