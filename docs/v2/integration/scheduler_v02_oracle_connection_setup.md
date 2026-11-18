# 排程 Oracle 連線設定

排程查詢使用獨立 DataSource，沿用既有 Spring JDBC 唯讀交易。獨立設定避免承接 V1 DataSource 的預設 URL 或 owner 帳號。排程 profile 未啟用時不註冊 Repository。啟用後，缺少連線設定、Schema 不符或同時啟用兩個排程 profile 會使啟動失敗。

| 排程 profile | 唯一允許的 Schema |
| --- | --- |
| scheduler-oracle-test | HEALTH_CHECK_TEST |
| scheduler-oracle-production | HEALTH_CHECK |

SQL 的表名與 JOIN 皆由同一白名單 enum 限定。請將測試 reader 配置到已核可的測試 service，且只授予測試資料表的 READ。正式 reader 使用自己的 service 與帳號。SELECT 權限應限定在所需物件，並確認帳號無跨環境授權、寫入權限或管理角色。資料庫的授權仍是跨環境隔離的一層。現行正式身份與 alias 解析維持預設拒絕。

## Windows PowerShell 設定範例

在已獲准使用的本機測試環境執行，將尖括號換成核可的資料。Password 只在本機提示輸入，並在啟動子程序後或工作結束時清除。既有應用程式 DataSource 的 DB_* 設定仍須按該環境配置。

```powershell
$env:SPRING_PROFILES_ACTIVE = 'scheduler-oracle-test'
$env:SCHEDULER_ORACLE_SCHEMA = 'HEALTH_CHECK_TEST'
$env:SCHEDULER_ORACLE_URL = 'jdbc:oracle:thin:@//<TEST_HOST>:<PORT>/<SERVICE_NAME>'
$env:SCHEDULER_ORACLE_USERNAME = '<TEST_READ_ONLY_USERNAME>'
$schedulerSecret = Read-Host 'Test Oracle reader password' -AsSecureString
try {
    $env:SCHEDULER_ORACLE_PASSWORD = [System.Net.NetworkCredential]::new('', $schedulerSecret).Password
    # 從 backend 目錄啟動已配置其餘本機設定的應用程式
    .\mvnw.cmd -o spring-boot:run
} finally {
    Remove-Item Env:SCHEDULER_ORACLE_PASSWORD -ErrorAction SilentlyContinue
    $schedulerSecret.Dispose()
}
```

如需獨立核對連線，使用已配置好的 SQL*Plus，並在本機提示輸入密碼。

```powershell
sqlplus -L '<TEST_READ_ONLY_USERNAME>@//<TEST_HOST>:<PORT>/<SERVICE_NAME>'
```

```sql
SET TRANSACTION READ ONLY;
SELECT SYS_CONTEXT('USERENV','CURRENT_SCHEMA') AS current_schema,
       SYS_CONTEXT('USERENV','ISDBA') AS is_dba
FROM dual;
SELECT owner, table_name FROM all_tables
WHERE owner IN ('HEALTH_CHECK_TEST','HEALTH_CHECK') AND table_name = 'HC_SESSION';
SELECT privilege FROM session_privs ORDER BY privilege;
ROLLBACK;
EXIT
```

CURRENT_SCHEMA 反映登入工作階段，可能是專用 reader。以限定 owner 的物件可見性和核可的 grants 核對實際讀取範圍。完整的部署與授權驗收見 [Oracle 就緒檢查](scheduler_v02_oracle_readiness_check.md)。

## ORCL 空庫 JDBC 驗收

在 Oracle 所在的 Windows 電腦開啟 PowerShell，從目前專案的 backend 目錄執行下列指令。這項測試只載入排程 Oracle 設定及 Repository，測試密碼由遮蔽提示輸入，Maven 結束即清除子程序使用的密碼環境變數。

~~~powershell
$env:SPRING_PROFILES_ACTIVE = 'scheduler-oracle-test'
$env:SCHEDULER_ORACLE_SCHEMA = 'HEALTH_CHECK_TEST'
$env:SCHEDULER_ORACLE_URL = 'jdbc:oracle:thin:@//localhost:1521/orcl'
$env:SCHEDULER_ORACLE_USERNAME = 'HC_SCHED_TEST_RO'
$schedulerSecret = Read-Host 'HC_SCHED_TEST_RO password' -AsSecureString
try {
    $env:SCHEDULER_ORACLE_PASSWORD = [System.Net.NetworkCredential]::new('', $schedulerSecret).Password
    .\mvnw.cmd -o '-Dtest=OracleSchedulingLiveIT' '-Dscheduler.oracle.live=true' test
} finally {
    Remove-Item Env:SCHEDULER_ORACLE_PASSWORD -ErrorAction SilentlyContinue
    $schedulerSecret.Dispose()
}
~~~

檢查 Maven 有執行 1 項測試且跳過數為 0。測試依序核對 Oracle 19c 工作階段、14 張空表的 12 組 Repository SQL、欄位標籤和 JDBC 型別、同一唯讀交易內的 JDBC 連線重用、14 項 READ 和正式表的零列探測。Repository 正式授權仍回傳 ACCESS_DENIED，測試專用的固定合成 scope 則應得到 DATA_INCOMPLETE、SESSION_MISSING 與空 facts。可在資料庫日誌記錄 PASS 行、測試摘要或第一個錯誤碼。欄位值轉換與並行提交下的快照驗證需有合成資料才能觀察。 [Oracle 19c SET TRANSACTION](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SET-TRANSACTION.html)

## 下一階段合成資料匯入

1. 先完成空庫 JDBC 驗收。定義版本化的固定識別碼與合成資料清單，包含 V1 外鍵依賴、規則集、站點、路徑、項目、時段、日曆版次、合成 visit、task、event 及其別名。以 DDL 約束和既有離線匯入規則驗證清單。
2. 另行核准後，透過測試 owner 將資料分批按外鍵相依順序寫入 HEALTH_CHECK_TEST。以預覽核對鍵、筆數及內容雜湊，整批在單一 DML 交易內驗證後提交。匯入工具使用固定批次鍵，驗證重跑結果和回滾後的空基線。
3. 由 HC_SCHED_TEST_RO 搭配獨立的合成 scope 驗證欄位值、時間偏移、NULL、別名遮蔽、越權與版次不符。用第二個測試連線提交一項可回復的合成變更，檢查原唯讀交易及後續新交易各自看到的版次。

Phase 02F4C 待審查的合成批次、預檢、驗收及回復方式已整理至 [Oracle 合成排程資料](../phase-02b/health-check-test/synthetic-scheduling/README.md)。
