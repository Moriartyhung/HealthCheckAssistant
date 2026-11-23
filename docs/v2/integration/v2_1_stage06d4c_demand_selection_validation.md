# Stage 06D-4C｜個人檢查需求與選做決策來源整合

- 狀態 `STAGE_06D4C_OFFLINE_VALIDATED`
- 查核日期 2026-11-23（Asia/Taipei）。工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支為 `review/v2.1-scheduler-demo`。起始 HEAD 為 `d00e568e37c902aac824fc5687d190a2c26bc473`，祖先檢查通過，工作樹乾淨。
- Stage 06D-4B 已完成。Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。本階段使用合成清冊、記憶體 registry、JDBC mock 和既有離線 Solver。 [06D-4B](v2_1_stage06d4b_authorization_evidence_validation.md) · [06D-3](v2_1_stage06d3_source_implementation_plan.md) · [06C-1 來源契約](v2_1_stage06c_source_contract.md)

## 現有需求與 Task 投影

| 來源 | 可用欄位與現有語意 | 正式缺口 |
| --- | --- | --- |
| `HC_VISIT` | `VISIT_ID`、場次、Ruleset、受檢者、Visit occurrence 及 `ROW_VERSION`。Reader 以授權場次／受檢者過濾、屏蔽受檢者鍵並使用 alias。 | Visit occurrence 與檢查 occurrence 各有獨立語意。既有列版無法證明完整需求清冊或其核定者。 |
| `HC_VISIT_EXAM` | `TASK_ID` 是主鍵（`NUMBER(19,0)`，投影為精確字串）。`(VISIT_ID, EXAM_DEF_ID, OCCURRENCE_NO)` 唯一，允許同一 Exam 的不同 occurrence。`REQUIRED=Y/N` 表示必做／選做；`VARIANT_CODE` 是逐次檢查值，DDL 允許 `UNKNOWN / GENERAL / ABDOMEN`。另有 Task 狀態、時間限制及列版。 | `REQUIRED=N` 不提供選擇或取消決策，Task 狀態也無法代替選做回覆。variant 須由核定逐次需求與適用決策確認，單一值或 `UNKNOWN` 不足以證明適用性。 |
| `HC_EXAM_DEF` | `EXAM_DEF_ID` 主鍵和 `(RULESET_ID, EXAM_CODE)` 唯一鍵。Reader 可取得字典代碼，供核定需求的 Exam code 與 Task 的 Exam ID 對帳。 | 字典無個別受檢者的 variant、選做或清冊完整性。 |
| `DemandSource`、`CatalogDemandSource` | 驗證批次／revision、場次、Ruleset、受檢者、資料和清冊 Hash、核定 registry 及前後世代。需求列可帶 Exam code、occurrence、variant、required 與硬時窗。 | 預設接點 unavailable。既有 catalog 接點以單批每人一個 Visit occurrence（`1`）為範圍。本輪驗證同次 Visit 內的多次檢查。核定角色、個人完整性、選做與有效期由外層權威證據補齊，正式供應者待核定。 |
| Stage 05 動態／v0.2 初排 | 動態 Task 有 `required`、`selectionDecision` 及 variant，決策只有 `SELECTED / NOT_SELECTED`。未選仍保留 Task 與證據，排除於候選。v0.2 初排使用 `EXCLUDED / UNDECIDED`，且已選選做項目以初排的 evidence ref 驗證。 | 兩種 wire profile 各自沿用。登記清冊讀取 ref 含 `/`，Stage 05 識別碼不接受此字元。測試以受控的 wire ref 綁清冊版本及摘要，登記用原始 ref 留在 Java。 |

[資料表](../phase-02b/production/V2000_001_tables.sql) · [鍵](../phase-02b/production/V2000_002_keys.sql) · [查核約束](../phase-02b/production/V2000_003_checks.sql) · [CatalogDemandSource](../../../backend/src/main/java/com/healthcheckassistant/v2/registration/CatalogDemandSource.java) · [Oracle Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [Stage 05 契約](v2_1_stage05a_dynamic_rescheduling_contract.md)

## 離線接點與決策矩陣

新增 `OracleDemandSelectionIntegrationTest`，重用 `OfflineOracleSnapshotIntegrationTest` 的 06D-4B 合成授權、Manifest、Verifier 與既有 Solver adapter。擴充 `OracleDynamicProjectionTest` 以讀取合成 Exam 字典、控制 Task rows 並接受同一份需求核定所提供的選做結果。正式 Reader 繼續回診斷，只有測試可使用核定替身組裝 Stage 05 輸入。

同一合成核定清冊經真正的 `CatalogDemandSource` 驗證後，測試以既有 Reader 投影的 Visit、Exam 字典與 Task 對帳。逐項比較完整的 occurrence、variant、required、硬時窗與精確 Task 綁定，任何多筆、漏筆或錯配均拒絕。授權側先建立受檢者與 Visit alias 的關聯，越界無法讀取清冊。核定摘要同時綁清冊 pin 與逐次決策的 Task、決策 ref、版次，並與 Stage 06C-2 `demands` 的來源識別、核定角色、效期、覆蓋水位及撤銷世代一起驗證。組裝前後以既有 Validator 重讀證據；整合正例由既有合成 Solver 與 Java 獨立驗算。

| 所驗證的情境 | 預期及最終結果 |
| --- | --- |
| 必做且已完成 | 保留 `required=true / SELECTED / COMPLETED`、Task ID 與 occurrence。保留歷史及基準，沒有新的指派。 |
| 選做、已選、待做 | `required=false / SELECTED / PENDING`，只對其分配一次，保留精確字串 Task ID 和 occurrence 1。 |
| 同 Exam 的 occurrence 2 未選 | `required=false / NOT_SELECTED / PENDING`，保持獨立 Task 與決策證據，不產生新指派。未選與 Task 取消各有自己的狀態。 |
| 選做尚未決定 | 即使 `REQUIRED=N`，缺逐次決策回 `DATA_INCOMPLETE / SELECTION_EVIDENCE_MISSING`。 |
| 另一次合成核定採 `ABDOMEN` | 已選 Task 的 ID 與 occurrence 不變，Oracle 和核定清冊一致時 variant 保留到 wire。只有 Oracle 值被換時回 `INPUT_INVALID / TASK_DEMAND_MISMATCH`。 |
| Reader 遺漏或重複 occurrence | `INPUT_INVALID / TASK_DEMAND_MISMATCH`，沿用 Assembler 的結構錯配診斷。 |
| 缺核定、缺覆蓋或缺來源 | 證據回 `DATA_INCOMPLETE`，細項為 `SOURCE_UNAPPROVED`、`SOURCE_COVERAGE_UNCONFIRMED` 或 `SOURCE_EVIDENCE_MISSING`。Catalog registry 未核准則為 `DEMAND_UNAPPROVED`。 |
| 到期或選做決策撤銷 | `STALE_SNAPSHOT / SOURCE_EVIDENCE_INACTIVE`。讀取中撤銷丟棄結果，重試於讀取清冊前拒絕。 |
| 核定後編輯清冊或決策 | `STALE_SNAPSHOT / SOURCE_CONTENT_CHANGED`。重算清冊 Hash 仍無法通過已核定的 pin。 |
| 讀取中需求升版 | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`，舊讀取失效。 |
| 混用其他場次或讀取他人需求 | `ACCESS_DENIED / SOURCE_SCOPE_MISMATCH` 或 `SUBJECT_SCOPE_MISMATCH`，未呼叫清冊 registry。 |
| 以完整合成來源請求正式模式 | `ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE`，未投影。 |

拒絕案例無收據、沒有進入合成 transport 或發布。兩個 variant 正例均為 `SYNTHETIC / CANDIDATE_READY / PASSED / NOT_PUBLISHED`。Java 生產程式、Stage 05 的 Solver 約束和目標均維持。 [新整合測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleDemandSelectionIntegrationTest.java) · [06D-1 整合](v2_1_stage06d1_offline_snapshot_integration.md)

## 實際測試

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @("-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py", "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto", "-Dscheduler.test.python=$stub")
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleDemandSelectionIntegrationTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleDemandSelectionIntegrationTest,CatalogDemandSourceTest,CatalogRegistrationPlannerTest,DemandCatalogRevisionGuardTest,PatientDemandCatalogIntegrationTest,PatientDemandImporterTest,FormalSnapshotAssemblerTest,OfflineEvidenceSnapshotValidatorTest,OracleSchedulingReadRepositoryTest,OfflineOracleSnapshotIntegrationTest,OracleDynamicProjectionTest,DynamicReplanIntegrationTest,Stage05fDynamicBenchmarkTest' '-Dscheduler.dynamic.benchmark=true' test
```

| 執行範圍 | 通過 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: |
| 定向初輪 | 12 | 3 | 0 | 0 |
| 定向修正後 | 16 | 0 | 0 | 0 |
| 最終需求、證據、Oracle mock 與 Stage 05 動態回歸 | 234 | 0 | 0 | 0 |

初輪兩個 Solver 正例因 fixture 誤用登記 ref 作 wire ref 而遭拒絕，另有一案因缺覆蓋測試沿用未核定狀態而先回缺核定。修正 fixture 及測試隔離，原有驗證條件維持。最終回歸含本階段的定向測試，數量有重疊。最終回歸的動態規模實測包含 5／20／50 人各四種策略，12／12 為 CANDIDATE_READY / PASSED / NOT_PUBLISHED。

## 正式缺口與 Execution／Observation 進入條件

- **目前無需新表。** 優先核定登記／套餐清冊擁有者、選做受理角色、需求版本與逐次決策撤銷的權威。若已有能回查歷史及完整性、核定版本與撤銷世代的服務，可沿用 `DemandCatalogAccess`、`DemandSource` 與證據外框，新增唯讀服務轉接。正式流程還需確認多 Visit occurrence 及清冊／Task 寫入一致性。只有權威儲存無法滿足後才評估 06D-3 候選持久化。
- **下一批須先人工核定。** 確認可採信的 LIVE attempt、實際起訖、進行中估計結束、位置與可出發觀測，並界定遲報、更正、撤銷及與 Task 的對應。先用離線替身驗證既有 `HC_EXECUTION / HC_EXEC_EVENT / HC_VISIT_EVENT` 投影、效期、固定占用和版本。實機讀權另走 DBA 核准。
- 這次未連線正式或測試 Oracle，也未執行 Migration。不存在正式需求寫入、Solver 接入或發布；本階段停在 06D-4C。 [06C Execution 與 Observation](v2_1_stage06c_execution_observation.md) · [06D-3 六階段](v2_1_stage06d3_source_implementation_plan.md)
