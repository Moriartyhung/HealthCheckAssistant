# Stage 06D-2B｜Oracle 測試 Reader 實機複驗

2026-11-22（Asia/Taipei）。工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`，起始 HEAD 為 `ad9ff9153947507b75c0259028d7d612af2918bc`，工作樹乾淨。現有 Windows Oracle 資料庫與 Listener 服務均在運行。 [06D-2 阻礙紀錄](v2_1_stage06d2_oracle_test_integration.md)

## 本次核准與執行邊界

使用者於本輪明確核准以既有 `HC_SCHED_TEST_RO`，透過 `scheduler-oracle-test` 連接 `HEALTH_CHECK_TEST`。核准範圍包含資料字典、既有 14 表讀權、測試 Schema 的零列 JDBC 投影、固定合成批次及唯讀交易。本輪沒有跨 Schema 探測核准。

沿用既有手冊的 `Read-Host -AsSecureString`，由使用者在本機 PowerShell 輸入現有憑證。憑證只在執行程序內交給既有 JDBC 設定，程序結束時清除。測試搬用既有唯讀與固定批次驗收，新增 `scheduler.oracle.populated.testSchemaOnly=true` 分支以限制查核範圍。該分支查詢資料字典及明確限定測試 Schema 的 SQL，沿用 Oracle `SET TRANSACTION READ ONLY`，避開舊路徑的跨 Schema 探測及需要外部寫入的並行案例。 [既有手冊](../phase-02b/health-check-test/synthetic-scheduling/java-acceptance.md) · [本次驗收入口](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingPopulatedIT.java)

## 實際驗證結果

| 項目 | 本輪結果 |
| --- | --- |
| Oracle 連線、登入與目前 Schema | 通過。Oracle JDBC 回報主版本 19；工作階段驗證符合本機 ORCL、SESSION_USER 與 CURRENT_SCHEMA 均為 `HC_SCHED_TEST_RO`、非 SYSDBA、無 proxy。查詢的資料物件明確限定 `HEALTH_CHECK_TEST`。 |
| 14 表有效讀權 | 通過。作用中的系統權限為 `CREATE SESSION`，無作用中角色；資料字典確認 14 張測試表逐表 `READ`、不可轉授。查核範圍內無欄級授權或額外表權限。 |
| Schema、必要欄位與 JDBC 型別 | 通過本次 Reader 範圍。12 組零列 JDBC 查詢覆蓋 14 表。比對欄名、VARCHAR／CHAR／NUMERIC 及整數 scale，包括 Session、Ruleset、Calendar 與 Task 的版本欄位。本輪未做全 Schema DDL／約束逐項比對。 |
| 字串 ID、時區、時間精度及 occurrence | 通過。MAIN_AB、MAIN_ABC、GAP_A 各 12 組 Java 投影與固定批次摘要一致。既有資料的數值 ID 轉為十進位字串、時間 offset 與六位小數、occurrence 及合成 alias 均獲驗證。既有批次未涵蓋大於 JavaScript 安全整數的實際資料列。 |
| 半開區間、有向 EDGE 及場次／Ruleset／日曆關係 | 通過。現行 active 日曆與場次、Ruleset 版本對應預期。兩小時容量窗與 1,800 秒 BLOCK 時窗的 JDBC 時間符合既有資料；以 JDBC 值在 Java 驗證開端包含、關閉端排除。兩筆 EDGE 的相反方向及不同秒值均獲核對，HINT 未進 EDGE 投影。 |
| Oracle 唯讀交易 | 通過。Oracle 強制唯讀交易完成 12 組零列查詢，驗證 Spring 的唯讀交易旗標且所有查詢共享同一 JDBC 連線，交易以 rollback 結束。本輪沒有寫入或並行 writer 測試。 |
| 跨 Schema 探測 | 未獲額外核准，本輪未執行。 |
| 正式求解及寫入 | 本輪不在核准範圍。 |

## 實際命令與測試數

```powershell
& $mvn -o -f backend/pom.xml test-compile
& $mvn -o -f backend/pom.xml '-Dtest=OracleSchedulingPopulatedIT' '-Dscheduler.oracle.populated=true' '-Dscheduler.oracle.populated.testSchemaOnly=true' test
```

最終 `test-compile` 通過。實機 Maven exit 0，1 項通過、0 失敗、0 錯誤、0 跳過。測試亦確認缺件、舊版本和模擬 scope 撤銷遭拒，正式 Reader 維持 `ACCESS_DENIED`。初次編譯發現測試輔助方法的 JDBC 型別簽名過窄，改用既有介面後通過；該次未發起資料庫連線。

## 驗收狀態與未驗證項目

- **Stage 06D-2。** 測試 Reader 的連線與讀權阻礙已解除。整體仍維持 `STAGE_06D2_BLOCKED`，因跨 Schema 實機隔離與以 JDBC 事實完成動態快照驗證仍缺本輪證據。
- **Stage 06B。** 維持 `STAGE_06B_BLOCKED`。正式 Schema、正式 Reader、資料與授權未在本輪使用或驗證。 [06B 報告](v2_1_stage06b_oracle_readonly_verification.md)
- 本次僅核對既有部署及所核准的讀取路徑。跨 Schema 實際拒絕、並行 writer 的一致性，以及把實機 JDBC 輸出接入完整 06D-1 動態快照均不在本輪證據範圍。正式來源的核定與完整性仍須另行驗證。
