# Stage 06D-2D｜Oracle Reader 跨 Schema 隔離實機驗證

2026-11-23（Asia/Taipei）。工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `403bb25f62a8ebe3e959bbc873c1c7d816c4970c`，祖先檢查成功且起始工作樹乾淨。已核對 06D-2B 的實機 Reader 複驗及 06D-2C 的實機缺件診斷。Stage 06B 維持 `STAGE_06B_BLOCKED`。 [06D-2B](v2_1_stage06d2b_reader_live_verification.md) · [06D-2C](v2_1_stage06d2c_live_snapshot_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 本輪授權與範圍

使用者明確核准本輪使用既有 `HC_SCHED_TEST_RO` 與 `scheduler-oracle-test`，核對 `HEALTH_CHECK_TEST` 的 14 表讀權，並僅對 `HEALTH_CHECK.HC_SESSION` 執行下列零列探測。若查詢被接受，即使結果為零列，也列為隔離異常並停止。核准不含正式帳號、正式 Profile、其他正式物件或任何資料列讀取與寫入。

```sql
SELECT 1 FROM HEALTH_CHECK.HC_SESSION WHERE 1 = 0
```

新測試入口以獨立系統屬性明確啟用，重用既有測試 Reader、工作階段、權限及欄位驗證。正向檢查和單一負向探測位於同一 Oracle 唯讀交易，結束時 rollback。憑證由使用者在本機 `Read-Host -AsSecureString` 提供，子程序結束時移除程序環境中的憑證設定。 [實機測試入口](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingCrossSchemaIsolationIT.java)

## 驗證結果

| 驗證項目 | 結果 |
| --- | --- |
| Reader 與目標環境 | 通過。實際工作階段符合本機 ORCL 的資料庫、容器與一般服務限制，`SESSION_USER`、`CURRENT_SCHEMA` 均為 `HC_SCHED_TEST_RO`，非 SYSDBA 且無 proxy。 |
| 允許範圍 | 通過。作用中的系統權限為 `CREATE SESSION`，無作用中角色。資料字典與既有 14 張測試表的逐表 READ 清單相符，且 12 組測試 Schema 零列 JDBC 投影成功，使用同一唯讀連線。 |
| 核准的跨 Schema 零列探測 | 通過。唯一的 `HEALTH_CHECK.HC_SESSION` 零列 SELECT 被 Oracle 拒絕，JDBC 錯誤碼為 `ORA-00942`。沒有取得結果列。 |
| Profile 隔離 | 離線測試檢查測試 Profile 拒絕正式 owner、拒絕混用兩個 Profile。Reader 查詢仍使用 `HEALTH_CHECK_TEST`限定名稱。實機入口在連線前要求只啟用測試 Profile，並核對既定 JDBC 目標、owner 及 Reader。 |

本次未發現 Reader 可存取核准探測的正式物件。此錯誤證明指定查詢在該工作階段無法執行，其本身無法區分物件不可見或不存在。較廣的隔離證據來自本次有效權限清單，其他正式物件未執行個別探測。

## 實際命令

```powershell
& $mvn -o -f backend/pom.xml '-Dtest=OracleSchedulingConfigurationTest,OracleSchedulingReadRepositoryTest' test
& $mvn -o -f backend/pom.xml '-Dtest=OracleSchedulingCrossSchemaIsolationIT' '-Dscheduler.oracle.crossSchemaIsolation=true' test
git diff --check
```

離線測試 18 項、Oracle 實機測試 1 項通過，兩次均 0 失敗、0 錯誤、0 跳過，Maven BUILD SUCCESS。

## Stage 06D-2 剩餘阻礙

先前尚未實測的指定物件隔離已完成。整體仍保留 `STAGE_06D2_BLOCKED`，因 06D-2C 的實機 JDBC 事實只能走缺件診斷，尚無完整的可信來源證據及版本依賴可形成動態快照。

正式 Reader、正式 Oracle 部署及權限仍待查核，Stage 06B 維持 `STAGE_06B_BLOCKED`。本輪未讀取任何正式資料列、執行資料庫寫入或變更權限，停在 06D-2D，等待人工審核。
