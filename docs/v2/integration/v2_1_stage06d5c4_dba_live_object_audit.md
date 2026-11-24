# Stage 06D-5C-4｜Oracle 測試 Schema 管理員實機唯讀核查

**`STAGE_06D5C4_DBA_AUDITED`**

2026-11-24（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `9a09f016ab9679480b69b4f4b8a2ffd59ac15e6a`，祖先檢查成功，工作樹乾淨。5C-3 的歷史紀錄為 `BLOCKED_PENDING_AUTHORIZATION`，本輪另取得限定四個物件及讀權的測試管理查核核准。Stage 06D-2 與 06B 維持 `BLOCKED`。 [5B](v2_1_stage06d5b_execution_reader_wiring.md) · [5C-1](v2_1_stage06d5c1_oracle_readiness.md) · [5C-2](v2_1_stage06d5c2_dba_object_privilege_review.md) · [5C-3](v2_1_stage06d5c3_dba_live_verification.md)

## 實機身分與範圍

使用既有本機 Oracle 19c 測試服務。Oracle 的 Database、DB Unique Name、容器及服務身分通過核對。實際 `SESSION_USER`、`CURRENT_SCHEMA` 均為 `HEALTH_CHECK_TEST`，資料庫為 `ORCL`，`ISDBA=FALSE`，無 proxy。使用者在本機 PowerShell 遮蔽提示輸入測試 Owner 憑證。探測在單一 `SET TRANSACTION READ ONLY` 交易內執行並成功 rollback。資料字典限定指定名稱，沒有查詢患者資料列或讀取正式 Schema。

## 物件部署與讀權

view 名稱以 5B Repository 的實際 SQL 為準。Owner 的 `USER_OBJECTS` 在白名單中回傳兩件，兩個 view 名稱未回傳物件。 [5B 查詢](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java)

| 目標物件 | 實際 owner／類型／狀態 | Owner 可見物件 `READ/SELECT` | Reader 有效讀權結論 |
| --- | --- | --- | --- |
| `HC_EXECUTION` | `HEALTH_CHECK_TEST`／TABLE／`VALID` | 無授予 Reader、PUBLIC 或任何其他 grantee 的物件讀權列 | 本輪確認無直接、PUBLIC 或角色物件讀權列。系統權限無法確認。5C-1 的 Reader 工作階段亦未見有效物件讀權。 |
| `HC_EXEC_EVENT` | `HEALTH_CHECK_TEST`／TABLE／`VALID` | 無授予 Reader、PUBLIC 或任何其他 grantee 的物件讀權列 | 同上。 |
| `HC_SCHED_EXEC_RO` | `NOT_DEPLOYED` 於目標 owner | 無物件及讀權列 | 目標物件未部署，Reader 無法查詢該 view。 |
| `HC_SCHED_EXEC_EVENT_RO` | `NOT_DEPLOYED` 於目標 owner | 無物件及讀權列 | 目標物件未部署，Reader 無法查詢該 view。 |

`USER_TAB_PRIVS_MADE` 對四個名稱及 `READ/SELECT` 共回傳 0 列，查核包含所有受授者。Owner 查跨帳號的 `DBA_ROLE_PRIVS` 回 `ORA-00942`，因此本輪未向 `DBA_SYS_PRIVS` 查詢角色或系統權限鏈，也未另開 Reader 會話。該錯誤來自 DBA 字典，兩個 view 的部署結論來自 Owner 自身的 `USER_OBJECTS`。本輪對基表的整體有效權限保留「無法完全確認」，不以直接授權缺失推論所有可能的權限來源。 [5C-1 Reader 查核](v2_1_stage06d5c1_oracle_readiness.md)

## 欄位與 5B 相容性

`USER_TAB_COLUMNS` 回傳 30 欄。兩張基表的欄名、欄序、型別、宣告精度、字元長度單位與可空性均符合版本庫測試 DDL。下列長度為實查的 Oracle `DATA_LENGTH`（位元組）。 [測試 V2.0 DDL](../phase-02b/health-check-test/V2000_001_tables.sql)

| 基表 | 型別／長度／精度 | 實際欄位及 NULL |
| --- | --- | --- |
| Execution | `NUMBER(19,0)`／22 | `EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID, ROW_VERSION` 必填，`OFFERING_ID` 可空。 |
| Execution | `NUMBER(10,0)`／22 | `ATTEMPT_NO` 必填。 |
| Execution | `VARCHAR2(24 CHAR)`／96，`VARCHAR2(100 CHAR)`／400 | `STATUS, SOURCE_KIND` 為 24 CHAR，`CREATED_BY` 為 100 CHAR，皆必填。 |
| Execution | `TIMESTAMP(6) WITH TIME ZONE`／13，scale 6 | `QUEUED_AT, STARTED_AT, ENDED_AT` 可空，`CREATED_AT, UPDATED_AT` 必填。 |
| Event | `NUMBER(19,0)`／22 | `EVENT_ID, TASK_ID` 必填，`EXECUTION_ID` 可空。 |
| Event | `TIMESTAMP(6) WITH TIME ZONE`／13，scale 6 | `OCCURRED_AT` 可空，`RECORDED_AT, CREATED_AT` 必填。 |
| Event | `VARCHAR2(24 CHAR)`／96，`VARCHAR2(100 CHAR)`／400 | `EVENT_TYPE, SOURCE_KIND` 為 24 CHAR，`ACTOR_REF, CREATED_BY` 為 100 CHAR，皆必填。 |
| Event | `VARCHAR2(64 CHAR)`／256，`VARCHAR2(64 BYTE)`／64，`CLOB`／4000 | `REQUEST_KEY` 為 64 CHAR，`PAYLOAD_HASH` 為 64 BYTE，皆必填。 `DETAIL_JSON` 為 CLOB，可空。 |

5B 所需基表欄位及時間精度齊備。Event 的 scope 欄位及可空的 `BOUND_EXECUTION_ID` 需由候選 view 聯結投影。兩個 view 未部署，實際 JDBC 欄位、零列查詢及 5B SQL 執行情況仍未驗證。

## 候選 view 相依與最小修復

| 物件 | 候選定義的直接依賴 | 需另行核准的最小修復 |
| --- | --- | --- |
| `HC_SCHED_EXEC_RO` | 同 owner 的 `HC_EXECUTION` 和 `HC_VISIT_EXAM`，依 Task、Visit、Session、Ruleset、Exam 聯結，`WITH READ ONLY`。 | 先部署測試 owner 的窄投影，再只對該 view 追加 Reader 物件 `READ`。 |
| `HC_SCHED_EXEC_EVENT_RO` | 同 owner 的 `HC_EXEC_EVENT`、`HC_VISIT_EXAM` 及上一個 view。依 Execution／Task 左聯結提供 `BOUND_EXECUTION_ID`，`WITH READ ONLY`。 | 在第一個 view 後部署，再只對該 view 追加 Reader 物件 `READ`。 |

兩張基表已存在，5B 路徑無需重建或給 Reader 新增基表讀權。應由測試 owner 核對相依與兩個 view 的實際欄位並確認上述最小權限。現有條件 **未達下一輪 JDBC 零列驗證門檻**。須另行核准部署與授權，再用 Reader 核對兩個 view 及 5B 的精確零列投影。若要以 Owner 的基表中繼資料搭配 Reader 的兩個 view 驗證取代 5C-1 原有四物件可讀門檻，須先核定該驗收範圍。 [候選 DDL](v2_1_stage06d5a_wiring_gap_review.md)

## 實際查核命令

以 `javac -d <暫存目錄> <暫存目錄>/AuditOwner.java` 通過編譯，經本機遮蔽提示執行 `java.exe --class-path <本機 ojdbc11-23.7.0.25.01.jar> AuditOwner.java`，暫存目錄為 Git 忽略的 `backend/target/stage06d5c4/`。查詢包含 `SYS_CONTEXT`、白名單 `USER_OBJECTS/USER_TAB_COLUMNS/USER_TAB_PRIVS_MADE` 與限 Reader 角色鏈的 `DBA_ROLE_PRIVS`。由於 view 均未部署，無實際 view 定義或相依中繼資料可查。結果為 4 個名稱完成 Owner 判定、2 個已部署、2 個未部署，30 欄對帳相符，零列 JDBC 與資料列查詢均為 0。

本輪只提交報告。未部署 view、未調權、未執行 Migration、未啟用正式 Solver 或發布。停止於 06D-5C-4。
