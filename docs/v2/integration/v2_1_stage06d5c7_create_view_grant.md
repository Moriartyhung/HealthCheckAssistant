# Stage 06D-5C-7｜Oracle 測試 Schema CREATE VIEW 權限修復

**`STAGE_06D5C7_PENDING_DBA_APPROVAL`**

2026-11-24（Asia/Taipei）。在 `D:\HealthCheckAssistant_V1_Latest\v2-local-review` 確認分支為 `review/v2.1-scheduler-demo`，起始 HEAD 為 `0d77d7b22cd8c1c7e7e798cf7d6feb0f35f0064f`，祖先檢查通過，起始工作樹乾淨。Stage 06D-5C-6 為 `STAGE_06D5C6_CAUSE_IDENTIFIED`。Stage 06D-5C-5、06D-2 與 06B 維持 `BLOCKED`。 [06D-5C-6 診斷](v2_1_stage06d5c6_create_view_privilege_diagnosis.md) · [06D-5C-5](v2_1_stage06d5c5_test_view_deployment.md) · [06D-2](v2_1_stage06d2_oracle_test_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 執行前權限基準

5C-6 實測本機 Oracle 19c（`19.3.0.0.0`），`CON_NAME` 為 `orcl`。該次 `SESSION_USER`、`CURRENT_USER` 與 `CURRENT_SCHEMA` 均為 `HEALTH_CHECK_TEST`。其 `SESSION_PRIVS` 僅有 `CREATE SESSION`、`CREATE TABLE` 與 `CREATE SEQUENCE`，三項皆為直接授權，無已授予或啟用的角色。該次查核確認欠缺 `CREATE VIEW` 和 `CREATE ANY VIEW`，兩個候選 View 均無物件紀錄。取得 DBA 核准後仍須重新確認即時權限。 [06D-5C-6 實測結果](v2_1_stage06d5c6_create_view_privilege_diagnosis.md)

## DBA 核准與執行結果

本輪未取得具合法授權管理權限的 DBA 明確核准。先前的核准限於 5C-6 的唯讀診斷。本輪未建立 Oracle 連線，實際執行 SQL 為 0 條，授權、View、基表及正式 Schema 均無本輪變更。執行後驗證尚待核准與實際變更。

唯一候選 SQL，待 DBA 明確核准。

```sql
GRANT CREATE VIEW TO HEALTH_CHECK_TEST;
```

## 核准後的執行與驗證條件

1. 取得具合法授權管理權限的測試 DBA 對上述單一語句的明確核准。執行前確認實際連線為本機 Oracle 19c 與 `orcl` 容器、授權對象為 `HEALTH_CHECK_TEST`，並核對執行身分依法具備授予該系統權限的能力。
2. 交叉核對測試 Owner 的直接授權、目前 Session 的有效權限與適用角色，並查核兩個候選 View 的物件狀態。若已有 `CREATE VIEW`，記錄來源及當下狀態，跳過重複授權。
3. 如即時查核確認缺少 `CREATE VIEW`，由具授權管理權限的執行帳號依核准原文執行一次，記錄 Oracle 結果。
4. 授權成功後以 `HEALTH_CHECK_TEST` 重新登入。在新 Session 以 `SESSION_PRIVS` 和 `USER_SYS_PRIVS` 確認新增的是直接授予、無轉授選項的 `CREATE VIEW`。與執行前基準比對，確認無 `CREATE ANY VIEW`、其他新增系統權限或角色。核對 `HC_SCHED_EXEC_RO`、`HC_SCHED_EXEC_EVENT_RO` 仍未部署，並以測試基表 metadata 及本次 SQL 執行紀錄確認變更範圍。

## 後續 View 部署的進入條件

在另行核准的測試部署窗口，重新驗證 Owner 身分、有效 `CREATE VIEW`、三張相依表的所有權與有效狀態、兩個候選 View 及其物件授權狀態，並確認 Reader 的既有最小權限與隔離邊界。部署需另行核准 Stage 06D-5C-5 的四條 SQL 並核對原文與雜湊。5C-7 的授權修復完成後，部署仍屬獨立階段。 [06D-5C-5 部署及驗收條件](v2_1_stage06d5c5_test_view_deployment.md)
