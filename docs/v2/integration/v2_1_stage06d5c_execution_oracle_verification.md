# Stage 06D-5C｜Execution／Event Oracle 實機接線驗證

- 狀態 `STAGE_06D5C_BLOCKED`
- 查核日期 2026-11-24（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `e85463fe832914581afd651ebe4f06243d58344f`，祖先檢查成功，起始工作樹乾淨。
- Stage 06D-5B 已標記 `STAGE_06D5B_OFFLINE_WIRED`。本輪已提出測試庫唯讀連線授權請求。截至本報告完成，尚未取得 06D-5C 核准，實機查核未執行。Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。 [06D-5B 接線](v2_1_stage06d5b_execution_reader_wiring.md) · [06D-2C 既有實機紀錄](v2_1_stage06d2c_live_snapshot_integration.md) · [06D-2D 既有權限紀錄](v2_1_stage06d2d_cross_schema_isolation.md)

## Oracle 來源、View 與 Reader 證據

| 物件或條件 | 版本控制中的證據 | 本輪實機狀態 |
| --- | --- | --- |
| `HEALTH_CHECK_TEST.HC_EXECUTION` | 測試 Schema 的 V2.0 驗證 SQL 預期此表存在。預期欄位包含 Execution／Task／Visit／Session／Offering、attempt、狀態、實際起訖、來源類型及 `ROW_VERSION`。歷史 14 表直接 `READ` 不含此表。 | 存在性、欄位與目前有效讀權未驗證。 |
| `HEALTH_CHECK_TEST.HC_EXEC_EVENT` | 預期欄位包含 Event／Task／Execution、`EVENT_TYPE`、`OCCURRED_AT`、`RECORDED_AT`、`SOURCE_KIND` 與 `PAYLOAD_HASH`。基表不含 `BOUND_EXECUTION_ID`。歷史 14 表直接 `READ` 不含此表。 | 存在性、欄位與目前有效讀權未驗證。 |
| `HC_SCHED_EXEC_RO`、`HC_SCHED_EXEC_EVENT_RO` | 06D-5A 僅提供候選 DDL，版控查無部署腳本中的對應 `CREATE VIEW`。06D-5B 確實查詢這兩個名稱；Event view 提供 `BOUND_EXECUTION_ID`。 | View 是否部署、有效且為唯讀，以及測試 Reader `READ` 未驗證。 |
| `HC_SCHED_TEST_RO`／`scheduler-oracle-test` | 06D-2D 曾確認 14 表直接 `READ`、`CREATE SESSION` 且未啟用角色。該清單未包含 Execution／Event 基表及兩個候選 view。 | 尚無本輪身分、有效角色或物件權限證據。 |
| 既有合成清冊 | `expected.json` 對 Execution／Event 各預期 0 列。舊清冊的非空 Visit／Task 投影只驗證當時的其他來源。 | 目前有無可用且已核准的合成 attempt／event 批次未驗證。 |

就已知的歷史授權範圍，無法完成 5B 的 Execution／Event 投影。即使另有基表讀權，現行 Java 仍查詢指定 view。若本輪核對發現 view 或權限確實欠缺，應由 DBA 另案審核測試 owner 的投影與兩個 view 的單物件 `READ`。Reader 不需要藉由直接讀取基表取得額外欄位。Reader 的 `ALL_OBJECTS` 或 `ALL_TAB_PRIVS` 沒有列，只能證明該工作階段未見物件或授權，部署存在性應由具核准可見性的 DBA 確認。 [測試 Schema 驗證 SQL](../phase-02b/health-check-test/20_validate_schema_readonly.sql) · [合成批次清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json) · [候選 view DDL](v2_1_stage06d5a_wiring_gap_review.md) · [Reader SQL](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java)

## JDBC 投影與診斷證據

| 查核 | 本輪離線結果 | 本輪實機 |
| --- | --- | --- |
| Execution ID／Task ID、occurrence／attempt、Offering | JDBC mock 中的精確字串、大整數及 Task／Offering 關聯通過。 | 未執行 |
| 狀態、實際起訖、Event 類型與時序 | Mock 驗證起訖與事件對帳、發生／記錄時間、來源類型及列版。Stage 05 對無法精確轉為整秒的時間回 `TIME_PRECISION_UNSUPPORTED`。 | 未執行 |
| Session／Visit／Task 限制及唯讀一致性 | Mock 驗證範圍 bind、越界拒絕及單一交易的呼叫結構。 | Oracle 真正的連線、唯讀交易及一致視圖未執行 |
| 權限／物件不可用及資料缺件 | 模擬 JDBC 權限錯誤回 `DATA_INCOMPLETE / EXECUTION_READ_UNAVAILABLE`。缺失來源／涵蓋與未綁定事件維持既有拒絕，撤權同時遇上 JDBC 錯誤優先回 `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`。 | 未執行 |
| 版本、過期及撤銷 | Mock 驗證來源版更換、Execution 證據撤銷、需求依賴錯配及估計到期的既有 `STALE_SNAPSHOT` 診斷。同成員重授使舊讀取失效。 | 來源版本與撤銷世代未實機驗證 |
| 求解邊界 | 正式模式拒絕。5B 合成整合正例經既有 Solver／Java 驗算維持 `SYNTHETIC / NOT_PUBLISHED`。 | 無 JDBC 快照、求解或發布 |

Mock 只用於離線回歸。未取得 JDBC 事實時，沒有以 Fixture 補齊來源。既有涵蓋、時間、角色、需求依賴及可重查撤銷證據仍是完整快照的必要條件。 [定向測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleExecutionSnapshotServiceTest.java)

## 實際測試命令與數量

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
& $mvn -o -f backend/pom.xml "-Dscheduler.dynamic.python=$py" '-Dtest=OracleExecutionSnapshotServiceTest,OracleSchedulingReadRepositoryTest,OracleSchedulingConfigurationTest,OfflineEvidenceSnapshotValidatorTest' test
```

| 本輪範圍 | 通過 | 失敗／錯誤 | 跳過 |
| --- | ---: | ---: | ---: |
| Execution 接線／Reader／Profile／證據 Validator 定向離線 | 94（28 + 14 + 4 + 48） | 0／0 | 0 |
| Oracle 實機及新增投影 | 0，未啟動 | — | — |

本次未執行任何 Oracle SQL、Migration、權限變更或正式排程。

## 繼續實機驗證的最小條件

1. 先取得 **本次** `HC_SCHED_TEST_RO`／`scheduler-oracle-test` 授權，沿用安全憑證程序。確認核准的測試端點與工作階段身分。只查資料字典中 `HEALTH_CHECK_TEST` 的四個指定物件、`SESSION_ROLES` 及相關有效讀權。已有權限才跑對應欄位零列探測。發現欠缺物件或讀權時停止該資料查詢，交由 DBA 核對及另案審核。
2. 若兩個 view 與最小讀權齊備，另核對已有合成批次是否包含 Execution／Event。只有證明該批次與核准的 Session／Visit 對應後才做非零列投影。同一 Oracle 唯讀 JDBC 交易內核對 ID、attempt、Offering、實際起訖、事件順序、來源、`ROW_VERSION` 和 scope，僅輸出計數與診斷。既有 14 表權限驗收寫死原清單，後續應另用 5C 專用驗收入口或明確核准的新白名單，避免啟動舊入口的跨 Schema 負例。
3. 測試批次若缺合成 attempt、Event 或具可信版本及撤銷能力的權威，保留缺件結果。新增合成批次或部署 view 和權限屬另一輪 DBA 核准，不在本次範圍。確認所有實機驗收條件後才能改標 `STAGE_06D5C_TEST_ORACLE_VALIDATED`。 [憑證與測試手冊](../phase-02b/health-check-test/synthetic-scheduling/java-acceptance.md) · [既有 Reader 驗收入口](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingLiveIT.java)
