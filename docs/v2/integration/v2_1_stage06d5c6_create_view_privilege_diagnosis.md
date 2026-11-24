# Stage 06D-5C-6｜Oracle CREATE VIEW 權限診斷

**`STAGE_06D5C6_CAUSE_IDENTIFIED`**

2026-11-24（Asia/Taipei）。在 `D:\HealthCheckAssistant_V1_Latest\v2-local-review` 確認分支為 `review/v2.1-scheduler-demo`，起始 HEAD 為 `f7e4cd72f4127f9521f58bf8d27e2b604060c98e`，祖先檢查通過，起始 Git 工作樹乾淨。Stage 06D-5C-5、06D-2 與 06B 皆為 `BLOCKED`。 [5C-5 部署紀錄](v2_1_stage06d5c5_test_view_deployment.md) · [06D-2](v2_1_stage06d2_oracle_test_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 實際登入身分

以 JDBC 連線至前次使用的本機 ORCL，使用 `HEALTH_CHECK_TEST` 登入。在唯讀交易內查詢 `SYS_CONTEXT`，並以 JDBC metadata 取得資料庫版本。

| 項目 | 實際值 |
| --- | --- |
| `SESSION_USER` | `HEALTH_CHECK_TEST` |
| `CURRENT_USER` | `HEALTH_CHECK_TEST` |
| `CURRENT_SCHEMA` | `HEALTH_CHECK_TEST` |
| `CON_NAME`、`DB_NAME`、`DB_UNIQUE_NAME`、`SERVICE_NAME` | 均為 `orcl` |
| Oracle 版本 | Oracle Database 19c Enterprise Edition，Release `19.0.0.0.0`，Version `19.3.0.0.0` |
| `ISDBA`、`PROXY_USER` | `FALSE`、`NULL` |

## 系統權限與角色

| 查詢 | 實際結果 |
| --- | --- |
| `SESSION_PRIVS` | 3 筆，為 `CREATE SEQUENCE`、`CREATE SESSION`、`CREATE TABLE` |
| `SESSION_PRIVS` 篩選 `CREATE VIEW`、`CREATE ANY VIEW` | 0 筆 |
| `USER_SYS_PRIVS` | 上述 3 項均直接授予 `HEALTH_CHECK_TEST`，`ADMIN_OPTION` 均為 `NO` |
| `USER_ROLE_PRIVS` | 0 筆 |
| `SESSION_ROLES` | 0 筆 |
| `ROLE_SYS_PRIVS` 篩選 `CREATE VIEW`、`CREATE ANY VIEW` | 0 筆 |

此 Session 沒有直接授予或經已啟用角色取得的建 View 權限。

## 相依物件

`ALL_OBJECTS` 依 Owner 及物件名稱查核，結果如下。

| Owner | 物件 | 類型 | 狀態 |
| --- | --- | --- | --- |
| `HEALTH_CHECK_TEST` | `HC_EXECUTION` | `TABLE` | `VALID` |
| `HEALTH_CHECK_TEST` | `HC_VISIT_EXAM` | `TABLE` | `VALID` |
| `HEALTH_CHECK_TEST` | `HC_EXEC_EVENT` | `TABLE` | `VALID` |

`HC_EXECUTION` 與 `HC_VISIT_EXAM` 是第一條 View 的兩張基表。兩個候選 View 名稱 `HC_SCHED_EXEC_RO`、`HC_SCHED_EXEC_EVENT_RO` 在該 Owner 下均無物件紀錄，`USER_TAB_PRIVS_MADE` 也無對應的物件授權。

## 前次失敗與權限判讀

5C-5 以測試 Owner 的 JDBC 連線完成預檢及唯讀交易 rollback，接著以同一連線透過 `Statement.execute` 送出第一條 `CREATE VIEW HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO`。Oracle 回傳 `ORA-01031`，後續三條語句未執行。Owner 預檢記錄了登入身分與物件狀態，當時未記錄 Owner 的有效系統權限。 [5C-5 部署紀錄](v2_1_stage06d5c5_test_view_deployment.md)

Oracle 19c 允許直接執行的 DDL 使用已啟用角色所提供的 `CREATE VIEW` 系統權限。具 definer’s rights 的具名 PL/SQL 中，一般工作階段角色不參與權限檢查。View 若參照他人擁有的物件，其 Owner 需要參照物件所需的直接權限。對於本案，應先核對兩張基表的實際所有權，再核對執行者的有效建 View 權限。 [Oracle 19c CREATE VIEW](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/CREATE-VIEW.html) · [Oracle 19c 角色與 DDL](https://docs.oracle.com/en/database/oracle/oracle-database/19/dbseg/user-roles.html)

現行同一測試資料庫和 Owner 缺少建立自有 Schema View 所需的 `CREATE VIEW`，亦無 `CREATE ANY VIEW`。這是可由唯讀證據確認的阻塞，足以解釋 5C-5 的 `ORA-01031`。兩張基表均由該 Owner 持有且有效，因此這條 View 定義無需他人授予基表讀權。5C-5 的失敗工作階段未留存 Owner 權限快照，本次結論以現行授權與前次執行紀錄交叉判讀。

## 最小修復與 DBA 核准

由測試 DBA 明確核准並透過既有授權流程，對本機 ORCL 的測試 Owner 直接授予單一系統權限。以下為待核准 SQL。

```sql
GRANT CREATE VIEW TO HEALTH_CHECK_TEST;
```

授權範圍為建立自有 Schema 的 View，無轉授選項。這項授權與 5C-5 原四條部署 SQL 分別核准。如果新 Session 已確認有效 `CREATE VIEW` 而部署仍遭拒，應先保留錯誤證據並由 DBA 審查適用的 DDL 安全政策或觸發器，待核准後再處置。本次查核所需字典可由 Owner 讀取，無需額外 DBA 權限。

## 重試 Stage 06D-5C-5 的必要條件

1. 完成測試 DBA 的權限處置與明確核准。以新 JDBC Session 重新驗證本機 ORCL 的 `SESSION_USER`、`CURRENT_USER` 及 `CURRENT_SCHEMA` 皆為 `HEALTH_CHECK_TEST`，且 `SESSION_PRIVS` 有 `CREATE VIEW`。如採直接授權，同時從 `USER_SYS_PRIVS` 核對。
2. 重新確認三張相依表的所有權及有效狀態、兩個目標 View 和相關授權的當下狀態，以及 Reader 的既有最小權限與隔離邊界。
3. 另行取得測試部署窗口與原四條 SQL 的執行核准，核對 SQL 原文及 SHA-256。遇到錯誤即停止後續語句並記錄實際生效的操作。部署成功後，確認兩個 View 均為 `VALID`，Reader 新增權限恰為兩筆不可轉授的 View `READ`，並完成唯讀 JDBC 零列型別驗證。 [5C-5 的 SQL 與驗收條件](v2_1_stage06d5c5_test_view_deployment.md)

## 執行範圍

僅以測試 Owner 連線，查詢工作階段、資料字典及版本，唯讀交易已 rollback。無患者資料列查詢、DDL、GRANT、REVOKE、Migration 或帳號角色變更。未重試第一條 `CREATE VIEW`，未登入正式庫，亦未啟用 Solver 或發布。
