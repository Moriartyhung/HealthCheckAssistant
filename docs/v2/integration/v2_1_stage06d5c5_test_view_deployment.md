# Stage 06D-5C-5｜測試 View 部署與最小 READ 授權

**`STAGE_06D5C5_PENDING_DEPLOYMENT_APPROVAL`**

2026-11-24（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `11fa0c4caaf38260bffcbf68463d1a12e777f499`，祖先檢查通過，起始工作樹乾淨。Stage 06D-2 與 06B 維持 `BLOCKED`。

## 部署前檢查

已核對 5C-4 提交、該輪本機實機輸出，以及 5A 候選 SQL 和 5B Reader 實際查詢。

| 檢查 | 證據及狀態 |
| --- | --- |
| 環境與 Owner | 5C-4 在本機 Oracle 19c `ORCL` 核對實際 `SESSION_USER` 與 `CURRENT_SCHEMA` 皆為 `HEALTH_CHECK_TEST`，唯讀交易已 rollback。本輪未重新登入。 |
| 既有基表 | 5C-4 確認 `HC_EXECUTION` 與 `HC_EXEC_EVENT` 均為 `TABLE / VALID`，分別 17／13 欄與測試 DDL 相符。 |
| 計畫部署的 view | 5C-4 的 Owner 字典確認 `HC_SCHED_EXEC_RO`、`HC_SCHED_EXEC_EVENT_RO` 均未部署。5B 查詢使用相同名稱，Event 查詢要求 `BOUND_EXECUTION_ID`。 |
| Reader | 5C-4 未見這四個物件的 `READ/SELECT` 授權。Owner 無權查 DBA 角色字典，基表整體有效權限仍保留未知。5B 執行路徑只需兩個 view 的窄讀權，既有 14 表權限沿用。 |

正式執行前仍須在新測試 Owner 工作階段重驗本機資料庫、容器、`SESSION_USER/CURRENT_SCHEMA`、兩張基表狀態、相依 `HC_VISIT_EXAM` 與兩個 view 尚未部署。若狀態與本提案不符，停止並記錄差異。 [5C-4 實機查核](v2_1_stage06d5c4_dba_live_object_audit.md) · [5A 候選定義](v2_1_stage06d5a_wiring_gap_review.md) · [5B Reader SQL](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java)

## 完整待核准 SQL

從 5A 候選定義保留既有欄位、順序、聯結和唯讀限制，為 view 與相依物件補上測試 owner 限定名稱。四條語句應依序執行。

```sql
CREATE VIEW HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO AS
SELECT e.SESSION_ID, e.RULESET_ID, e.VISIT_ID, e.TASK_ID, e.EXAM_DEF_ID,
       e.EXECUTION_ID, e.OFFERING_ID, e.ATTEMPT_NO, e.STATUS, e.QUEUED_AT,
       e.STARTED_AT, e.ENDED_AT, e.SOURCE_KIND, e.ROW_VERSION
FROM HEALTH_CHECK_TEST.HC_EXECUTION e
JOIN HEALTH_CHECK_TEST.HC_VISIT_EXAM t
  ON t.TASK_ID = e.TASK_ID AND t.VISIT_ID = e.VISIT_ID
 AND t.SESSION_ID = e.SESSION_ID AND t.RULESET_ID = e.RULESET_ID
 AND t.EXAM_DEF_ID = e.EXAM_DEF_ID
WITH READ ONLY;

CREATE VIEW HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO AS
SELECT t.SESSION_ID, t.RULESET_ID, t.VISIT_ID, t.TASK_ID, v.EVENT_ID,
       v.EXECUTION_ID, e.EXECUTION_ID AS BOUND_EXECUTION_ID, v.EVENT_TYPE,
       v.OCCURRED_AT, v.RECORDED_AT, v.SOURCE_KIND, v.PAYLOAD_HASH
FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT v
JOIN HEALTH_CHECK_TEST.HC_VISIT_EXAM t ON t.TASK_ID = v.TASK_ID
LEFT JOIN HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO e ON e.EXECUTION_ID = v.EXECUTION_ID AND e.TASK_ID = t.TASK_ID
WITH READ ONLY;

GRANT READ ON HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO TO HC_SCHED_TEST_RO;
GRANT READ ON HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO TO HC_SCHED_TEST_RO;
```

1. 第一條建立 Execution 窄投影，按 Task、Visit、Session、Ruleset、Exam 對帳既有 attempt 及起訖。
2. 第二條建立 Event 窄投影，依 Task 繫結範圍，左聯結第一個 view 提供可空的 `BOUND_EXECUTION_ID`。原始事件內容與操作者欄位未納入。
3. 第三條只授予 `HC_SCHED_TEST_RO` 讀取第一個 view 的物件 `READ`。
4. 第四條只授予同帳號讀取第二個 view 的物件 `READ`。

兩個 view 以 `WITH READ ONLY` 建立。提案未包含基表變更、基表新增授權、轉授選項、`SELECT` grant 或廣泛系統權限。Oracle DDL 與授權可能造成隱含 COMMIT。若一條語句失敗，停止後續步驟，確認並回報哪些物件或授權已生效。任何更正或補償操作須另行核准。

## 人工核准及部署結果

- **本輪部署核准尚未取得。** 5C-4 的核准限唯讀查核。須由使用者明確核准上列四條 SQL。若 SQL 有任何變更，重新送審。
- DDL 執行 0 條，GRANT 執行 0 條。兩個 view 的部署狀態仍依 5C-4 證據。本輪未使用資料庫身分或執行 Oracle SQL。
- 部署後 Owner 查核、Reader 授權查核及 JDBC 零列測試均未執行。

## 核准後驗證及後續資料門檻

1. 以 `HEALTH_CHECK_TEST` Owner 核對兩個 view 為 `VALID`，確認 Reader 新增授權恰為兩筆指定物件 `READ` 且不可轉授。對照既有權限清單，確認無新增基表權限。
2. 以 `HC_SCHED_TEST_RO`、`scheduler-oracle-test` 核對身分與生效權限，以唯讀 JDBC 交易對兩個 view 執行零列查詢，核對 5B 欄名、ID／attempt 整數型別、`TIMESTAMP(6) WITH TIME ZONE` 與 `BOUND_EXECUTION_ID`。依 5B 的實際 Reader 投影再核對零列結果。任何異常停止。此驗收限兩個 view，5C-1 歷史狀態維持。
3. 零列驗證後仍需另行核准既有或新準備的純合成 Execution／Event 批次。現有版本庫清冊預期兩張基表各零列，當前實際筆數未查。下一階段須有可對帳的 Session／Visit、Task occurrence、attempt／Offering、實際起訖、Event 以及可信版本與撤銷證據，才可做受限的非零列 JDBC 整合。現行正式求解及發布維持關閉。 [既有合成清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json)

本輪僅提交待核准部署文件。停止於 06D-5C-5，等待使用者核准。
