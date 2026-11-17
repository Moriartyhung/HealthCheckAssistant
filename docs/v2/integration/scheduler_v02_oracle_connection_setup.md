# 排程 Oracle 連線設定

排程查詢使用獨立 DataSource，沿用既有 Spring JDBC 唯讀交易。獨立設定避免承接 V1 DataSource 的預設 URL 或 owner 帳號。排程 profile 未啟用時不註冊 Repository。啟用後，缺少連線設定、Schema 不符或同時啟用兩個排程 profile 會使啟動失敗。

| 排程 profile | 唯一允許的 Schema |
| --- | --- |
| scheduler-oracle-test | HEALTH_CHECK_TEST |
| scheduler-oracle-production | HEALTH_CHECK |

SQL 的表名與 JOIN 皆由同一白名單 enum 限定。請將測試 reader 配置到已核可的測試 service，且只授權 TEST 表的 SELECT。正式 reader 使用自己的 service 與帳號。SELECT 權限應限定在所需物件，並確認帳號無跨環境授權、寫入權限或管理角色。資料庫的授權仍是跨環境隔離的一層。現行正式身份與 alias 解析維持預設拒絕。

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
