# Stage 06D-5C-7｜Oracle 測試 Schema CREATE VIEW 權限修復

**`STAGE_06D5C7_CREATE_VIEW_GRANTED`**

2026-11-24（Asia/Taipei）。在 `D:\HealthCheckAssistant_V1_Latest\v2-local-review` 確認分支為 `review/v2.1-scheduler-demo`，本輪起始 HEAD 為 `4a61f2051801ed70ed4489e81e6568aa4a1dbfd0`，工作樹乾淨。Stage 06D-5C-6 已確認缺少 `CREATE VIEW`。Stage 06D-5C-5 維持 `BLOCKED`，待人工審核後才可恢復部署。Stage 06D-2 與 06B 維持 `BLOCKED`。 [06D-5C-6 診斷](v2_1_stage06d5c6_create_view_privilege_diagnosis.md) · [06D-5C-5](v2_1_stage06d5c5_test_view_deployment.md) · [06D-2](v2_1_stage06d2_oracle_test_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 執行前權限基準

5C-6 在本機 Oracle 19c（`19.3.0.0.0`）的 `orcl` 容器實測，`HEALTH_CHECK_TEST` 的有效系統權限為 `CREATE SESSION`、`CREATE TABLE` 與 `CREATE SEQUENCE`，均為直接授權，無已授予或啟用的角色。當時 `CREATE VIEW`、`CREATE ANY VIEW` 及兩個候選 View 均無紀錄。 [06D-5C-6 實測結果](v2_1_stage06d5c6_create_view_privilege_diagnosis.md)

## 使用者手動授權

使用者回報已透過 Oracle SQL Developer，以獲授權的本機 SYS 管理連線確認資料庫及 Container 均為 ORCL，並成功執行以下語句。

```sql
GRANT CREATE VIEW TO HEALTH_CHECK_TEST;
```

使用者隨後以 `HEALTH_CHECK_TEST` 重新登入，確認 `SESSION_PRIVS` 有 `CREATE VIEW` 且沒有 `CREATE ANY VIEW`。下列為另一次以測試 Owner 執行的唯讀複驗。

## 授權後唯讀複驗

使用已開啟的 SQL Developer `HEALTH_CHECK_TEST` 工作表執行一條唯讀查詢，取得下列結果。

| 查核 | 實機結果 |
| --- | --- |
| 身分 | `SESSION_USER`、`CURRENT_USER` 與 `CURRENT_SCHEMA` 均為 `HEALTH_CHECK_TEST`，`ISDBA=FALSE` |
| 資料庫及 Container | `DB_NAME=orcl`、`CON_NAME=orcl`，Oracle `19.3.0.0.0` |
| `SESSION_PRIVS` | `CREATE SESSION`、`CREATE TABLE`、`CREATE SEQUENCE`、`CREATE VIEW`，相較 5C-6 僅新增 `CREATE VIEW` |
| `USER_SYS_PRIVS` | 同上四項皆為直接授權，`ADMIN_OPTION` 均為 `NO` |
| 角色 | `SESSION_ROLES`、`USER_ROLE_PRIVS` 各 0 筆 |
| 相依基表 | `HC_EXECUTION`、`HC_VISIT_EXAM`、`HC_EXEC_EVENT` 均由 `HEALTH_CHECK_TEST` 擁有，皆為 `TABLE / VALID` |
| 候選 View 與物件授權 | `HC_SCHED_EXEC_RO`、`HC_SCHED_EXEC_EVENT_RO` 在 `USER_OBJECTS` 與 `USER_TAB_PRIVS_MADE` 的對應紀錄皆為 0 筆 |

有效系統權限清單未出現 `CREATE ANY VIEW` 或其他新增權限。本輪只查詢工作階段及資料字典，無患者資料列存取、系統權限重複授權、View DDL 或物件 `READ` 授權。

## Stage 06D-5C-5 恢復部署預檢

從原核准 Commit `d6a1ad5944359e7725bd651e3d8af8a90de59bac` 擷取 SQL 區塊，與現行 5C-5 文件的 SQL 逐字比對一致。UTF-8、LF 的 SHA-256 為 `4d8624a075ced511d28d84776bb3739b38a3e6b947bc1145dbcc46f9f86e782b`，與原部署紀錄及本機保存的核准原文一致。 [06D-5C-5 核准 SQL 與部署紀錄](v2_1_stage06d5c5_test_view_deployment.md)

| 順序 | 核准操作 | 相依物件／授權對象 |
| --- | --- | --- |
| 1 | 建立 `HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO`，含 `WITH READ ONLY` | `HC_EXECUTION`、`HC_VISIT_EXAM` |
| 2 | 建立 `HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO`，含 `WITH READ ONLY` | `HC_EXEC_EVENT`、`HC_VISIT_EXAM`、第一條建立的 `HC_SCHED_EXEC_RO` |
| 3 | 授予 `HC_SCHED_EXEC_RO` 的物件 `READ` | `HC_SCHED_TEST_RO` |
| 4 | 授予 `HC_SCHED_EXEC_EVENT_RO` 的物件 `READ` | `HC_SCHED_TEST_RO` |

待人工審核核准恢復部署。執行前以新工作階段重驗 Owner 身分、有效 `CREATE VIEW`、相依物件及候選 View 狀態，再以專用 Reader 複驗原 14 表 `READ` 基準與隔離邊界。部署時沿用核准原文與順序，任一語句失敗即停止並記錄已生效操作。部署成功後依 5C-5 驗收兩個 View 的 `VALID` 狀態、Reader 恰增兩筆不可轉授的 View `READ`，以及唯讀 JDBC 零列型別。
