# Stage 06D-5B｜單場次授權與 Execution／Event 唯讀接線實作

- 狀態 `STAGE_06D5B_OFFLINE_WIRED`
- 查核日期 2026-11-23（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `2bf4e5903b2440ce7eaddb60ddf83a5e351f0afb`，祖先檢查成功，工作樹乾淨。
- Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。本輪沒有 Oracle 連線、DDL、Migration、資料寫入或 Reader 調權。 [06D-5A](v2_1_stage06d5a_wiring_gap_review.md) · [06D-4D](v2_1_stage06d4d_execution_observation_validation.md)

## Java 元件與接線範圍

| 元件 | 改動 |
| --- | --- |
| `OracleSchedulingReadRepository` | 原 `read()` 及 14 表範圍沿用。新增同 package 的 `readExecution`，透過既有 `readOnlyTransaction` 於同一交易取得既有場次／Visit／Task Oracle 事實與兩個 Execution 投影。Java 再核對 Session／Ruleset／Visit／Task 及 attempt 綁定。 |
| `OracleExecutionSnapshotService` | 接受明確注入的既有 `VisitScopeResolver` 與新的唯讀 `TrustedSource` port。要求已認證 principal、單場次與排程讀取用途，查詢前後重讀授權與證據。入口限 `HEALTH_CHECK_TEST` schema 與合成模式。沒有預設權威、Spring 自動接線、HTTP 入口或正式活化設定。 |
| `OracleExecutionProjection` | 用綁定來源摘要的 Execution、Event、Task 與估計產生 Stage 05 `observations.tasks`、`fixedOccupancies`。只在 scope、專用版本、來源 ref／摘要、場次時間及 Task 對帳通過時產生合成 draft 副本。完整快照仍由既有 06C-2 路徑查核全部來源及 Hash。 |
| `OfflineEvidenceSnapshotValidator` | 提供 Execution 讀取所需的部分 grant 與 proof 預檢，與完整快照共用既有核定、權威、效期、完整性及依賴檢查。完整流程的檢查順序維持。 |
| `OracleExecutionSnapshotServiceTest` | 使用 JDBC mock、固定合成授權及來源，驗證交易範圍、事件、證據、拒絕與完整合成 Stage 05 交接。 |

5A 所列現行 Reader 只有 alias map，現有設定也沒有可信排程授權供應者。這次以明確注入的服務擴充讀取，保留既有 alias-only 路徑與預設拒絕。兩個候選唯讀 view 是後續部署相依，來源依 5A 所述的基表，這次以 JDBC mock 驗證查詢形狀。正式及測試資料庫的物件與權限仍待實機核對。 [Repository](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [Service](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleExecutionSnapshotService.java) · [Projection](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleExecutionProjection.java) · [06C-2 Validator](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/OfflineEvidenceSnapshotValidator.java)

## Reader 查詢與投影

| 資料 | 查詢與驗證 | Stage 05 對應 |
| --- | --- | --- |
| `HC_EXECUTION` 經 `HC_SCHED_EXEC_RO` | 以 Session、Ruleset、授權 Visit 限定讀取，核對回傳 Task、Exam 與 occurrence，保留精確字串 ID、attempt 編號、Offering、狀態、來源原類型、Oracle 列版及起訖／排隊。 | 歷史和固定占用以確切 Task、attempt 與 Offering 綁定。 |
| `HC_EXEC_EVENT` 經 `HC_SCHED_EXEC_EVENT_RO` | 同一交易，以相同授權條件讀取事件 ID、Task／Execution、`BOUND_EXECUTION_ID`、類型、`OCCURRED_AT/RECORDED_AT`、來源與 payload digest。無法連結的 V2 狀態事件不提供起訖。 | LIVE attempt 搭配對應 V2 事件，使用發生時間。記錄時點須在發生後且在快照捕捉時點前或相同。事件 ID 順序不當成時間順序。 |
| `HC_VISIT_EXAM` 與外部證據 | 核對 Task 狀態與 `COMPLETED_AT`。預計結束由權威輸入，含 attempt、Offering、觀測時點、expected end、效期、來源與估計方法。取消／略過須另附終止決策。 | 實際起訖與預計結束各有獨立欄位。進行中可形成 ACTUAL。已完成只留歷史。既有互斥占用拒絕，一致的 MANUAL／ACTUAL 不重複占用。 |

SQL 保留 `FF6` 與 offset，ID 以字串保留精度。進入 Stage 05 時沿用既有精確整秒轉換，拒絕相對 epoch 無法精確表達的時間。首批只接受 LIVE 搭配可對帳的 V2 事件；其他歷史來源待核定。缺估計時不使用 Offering 秒數推算。執行證據的有效期不得晚於任何適用估計的有效期，確保完整流程仍會在求解前後失效。 [V2.0 資料表](../phase-02b/production/V2000_001_tables.sql) · [Stage 05 契約](v2_1_stage05a_dynamic_rescheduling_contract.md)

## 授權、版本與情境矩陣

服務先使用 resolver 和排程專用 grant 核對 principal、場次、Ruleset 及允許的受檢者與 alias。交易內核對 Oracle header 版本。交易後重新查核同一 principal、範圍、grant 版及 scope proof／撤銷世代，再查核來源時效、Execution 依賴的需求版與內容承諾。權威須為撤權與重新核發推進版本。即使成員及別名相同，進行中的舊讀取仍會拒絕。Execution digest 綁已核對的 Task、attempt、事件、估計與終止決策，保留 Stage 05 既有三個 Hash。

| 情境 | 預期與最終結果 |
| --- | --- |
| 單場次、授權受檢者、已完成與待做 | 一個唯讀交易。開始與結束取實際事件，完成與 Task 完成時間一致。待做不產生 ACTUAL。 |
| Task／occurrence／多 attempt、事件按 ID 逆時序 | 精確大整數 ID，保留 attempt 與 occurrence，來源及記錄時間可核對。已證實停止的舊 attempt 不覆蓋後續完成。 |
| 跨場次、跨受檢者、越權回傳列或正式模式 | `ACCESS_DENIED`。無初始授權時零查詢。跨 Visit／Task／Execution 列保留 scope 診斷。 |
| 讀中撤權、同成員重授、撤權同時遇到 JDBC 錯誤 | `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`。權限拒絕優先。 |
| 來源缺失、涵蓋不足、已核准 view 尚不可讀 | `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING`、`SOURCE_COVERAGE_UNCONFIRMED` 或 `EXECUTION_READ_UNAVAILABLE`。檢查以 mock 模擬，未確認實際部署／權限。 |
| Execution 換版、撤銷、舊需求依賴或無對應摘要 | `STALE_SNAPSHOT`，分別保留 `SOURCE_VERSION_CHANGED`、`SOURCE_EVIDENCE_INACTIVE`、`SOURCE_DEPENDENCY_CHANGED` 或 `SOURCE_CONTENT_CHANGED`。 |
| 缺開始、完成不一致、事件時序／來源不符、未綁事件 | `DATA_INCOMPLETE`，保留歷史缺件／無效、未能連結事件的診斷。 |
| 缺估計、缺估計方法或執行證據有效期超過估計證據 | `DATA_INCOMPLETE / EXECUTION_ESTIMATE_MISSING`。到預計結束時間回 `STALE_SNAPSHOT / EXECUTION_ESTIMATE_INACTIVE`。 |
| 兩筆活動 attempt、互斥事件或 ACTUAL slot 矛盾 | `FIXED_ASSIGNMENT_CONFLICT / FIXED_FACTS_CONFLICT`。 |
| `QUEUED`、`CANCELLED` | 排隊維持 `POLICY_UNRESOLVED / QUEUED_POLICY_UNRESOLVED`。取消需另有核定終止證據，缺件時拒絕。 |
| JDBC 小數秒無法精確轉為 Stage 05 整秒 | 保留來源字串，轉換時回 `TIME_PRECISION_UNSUPPORTED`。 |
| 合成進行中正例 | 既有完整 Validator 和 Solver 回 `CANDIDATE_READY / PASSED / NOT_PUBLISHED`，保留 `SYNTHETIC`、第 20–55 秒的 ACTUAL 及後繼 HARD 間隔。 |

[定向測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleExecutionSnapshotServiceTest.java)

## 實際測試

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @("-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py", "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto", "-Dscheduler.test.python=$stub")
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleExecutionSnapshotServiceTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleExecutionSnapshotServiceTest,OracleSchedulingReadRepositoryTest,OfflineEvidenceSnapshotValidatorTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dscheduler.dynamic.benchmark=true' test
```

初次單一定向命令在 Reader 方法尚未實作時止於 test compile。擴充 Validator 後的首輪合併命令發現缺少 `List` import，補齊後相同命令的兩輪分別通過 87 與 90 項。初兩次編譯失敗均未執行測試。

| 執行範圍 | 通過 | 失敗／錯誤 | 跳過 |
| --- | ---: | ---: | ---: |
| 最終定向與既有 Reader／證據回歸 | 90（含新接線 28） | 0／0 | 0 |
| Java 完整離線回歸，含 Stage 05 動態 | 1,269 | 0／0 | 1 |

兩輪驗證數有重疊。Stage 05 的 5／20／50 人各四種策略共 12 個情境，均為 CANDIDATE_READY / PASSED / NOT_PUBLISHED。完整回歸唯一跳過的是既有選用靜態效能基準 SyntheticCpsatBenchmarkTest。

## 正式缺口、06D-2 與下一批建議

正式場次授權、可信 Execution 事件及估計／終止權威、完整性與不可重用版本仍未提供。兩個候選 view 的部署、測試 Reader 讀權及真正唯讀交易的擴充路徑尚未實機驗證。Stage 06D-2 的技術前置已有 Java 接線，但仍須另行取得本次測試庫授權及 DBA 核准，確認合成批次、實際 JDBC、全部八類證據與 11 項版本，完成端對端合成驗收。Stage 06B 保持 BLOCKED。

下一批先核定登記清冊與逐次選做權威。以現有 `DemandSource/CatalogDemandSource` 對帳場次、Visit、occurrence、variant、Task 與已選／未選，再把實際核定需求版與 Execution proof 的依賴綁定。保留缺件、撤銷、換版及跨範圍回歸。若需 Oracle 部署、測試 seed 或增加權限，另案核准。停止於 06D-5B。
