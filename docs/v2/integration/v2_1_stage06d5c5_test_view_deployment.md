# Stage 06D-5C-5｜測試 View 部署與最小 READ 授權

**`STAGE_06D5C5_BLOCKED`**

2026-11-24（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `11fa0c4caaf38260bffcbf68463d1a12e777f499`，祖先檢查通過，起始工作樹乾淨。Stage 06D-2 與 06B 維持 `BLOCKED`。

## 部署前檢查

已從指定 Commit 擷取並核對 SQL 原文。兩個測試帳號均通過 Oracle 19c、本機 ORCL 服務、工作階段與目前 Schema 身分檢查，無 DBA／proxy 身分。所有檢查限測試環境。

| 檢查 | 本輪實際結果 |
| --- | --- |
| `HC_SCHED_TEST_RO` | 以 `scheduler-oracle-test` 進行同身分測試檢查。現行有效系統權限僅 `CREATE SESSION`，無生效角色或測試物件欄位授權。測試 owner 的物件讀權與原 14 表清單一致。預檢唯讀交易已 rollback。 |
| `HEALTH_CHECK_TEST` Owner | `SESSION_USER`、`CURRENT_SCHEMA` 均為 `HEALTH_CHECK_TEST`。 `HC_EXECUTION`、`HC_EXEC_EVENT` 及相依 `HC_VISIT_EXAM` 均為 `TABLE / VALID`，兩個目標 view 尚未部署，對應 view 授權清單空白。預檢唯讀交易已 rollback。 |

5C-4 的欄位證據與 5B Reader 契約仍為投影基準。 [5C-4 實機查核](v2_1_stage06d5c4_dba_live_object_audit.md) · [5A 候選定義](v2_1_stage06d5a_wiring_gap_review.md) · [5B Reader SQL](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java)

## 完整核准 SQL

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

使用者已明確核准依 `d6a1ad5944359e7725bd651e3d8af8a90de59bac` 所記錄的四條 SQL 操作，範圍限測試 Schema 與兩個 view 的物件 `READ`。以 `git show <核准 Commit>:<本文件路徑>` 擷取原 SQL 區塊，驗證四條語句及順序。UTF-8、LF 的核准 SQL 區塊 SHA-256 為 `4d8624a075ced511d28d84776bb3739b38a3e6b947bc1145dbcc46f9f86e782b`。JDBC 執行時去除腳本分隔用的分號，SQL 內容維持核准原文。

| 順序 | 語句或查核 | 實際結果 |
| --- | --- | --- |
| 1 | 建立 `HC_SCHED_EXEC_RO` | Oracle 回 `ORA-01031`（insufficient privileges），第一條即停止。 |
| 2 | 建立 `HC_SCHED_EXEC_EVENT_RO` | 未執行。 |
| 3 | 授予第一個 view 的 `READ` | 未執行。 |
| 4 | 授予第二個 view 的 `READ` | 未執行。 |
| 部署後 | View VALID、授權差異、零列 JDBC | 皆未執行。 |

成功的部署語句為 0。最後一次物件與權限證據為部署前查核。未以 rollback 認定 DDL 可撤銷，也未在錯誤後重新查詢、重試、改寫 SQL 或擴大修復。

## 實機查核方式

在 Git 忽略的 `backend/target/stage06d5c5/` 編譯 `Deploy.java`。本機 PowerShell 的 `Run-Deploy.ps1 -ExpectedHash <上列 SHA-256>` 以遮蔽提示取得兩個既有帳號的憑證，執行 `java.exe --class-path <本機快取 ojdbc11-23.7.0.25.01.jar> Deploy.java <上列 SHA-256>`。結束時清除程序內憑證。部署前對 Reader 與 Owner 各做一組測試身分與唯讀資料字典檢查，兩組皆通過並 rollback。DDL 1 次失敗，GRANT 0 次，部署後查核與零列 JDBC 均為 0 次。本輪唯讀查核及失敗的 DDL 都只接觸本機測試環境。

## 剩餘缺口及下一步

1. 由有權限的測試 DBA 查核 Owner 的有效 `CREATE VIEW` 權限及適用的測試環境 DDL 限制，確認 `ORA-01031` 的具體來源。此步須另行核定。現在沒有證據可把錯誤確定歸因於某一個缺少的授權。
2. 在另行核准的部署窗口重新核對物件狀態及部署前權限，並依核准原文執行。成功後核對兩個 view 皆為 `VALID`、Reader 權限差異恰為兩筆不可轉授的 view `READ`，並在唯讀 JDBC 交易核對兩個 view 與 5B 查詢形狀的零列型別。5C-1 歷史狀態維持。
3. 零列驗證後仍須另行核准純合成 Execution／Event 批次。版本庫既有清冊預期兩張基表各零列，本輪未查即時筆數。下一階段須有可對帳的 Session／Visit、Task occurrence、attempt／Offering、實際起訖、Event 及可信版本與撤銷證據，才可做受限的非零列 JDBC 整合。 [既有合成清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json)

本輪停止於 06D-5C-5。未修改基表、未執行其他 Migration、未啟用正式 Solver 或發布。Stage 06D-2 與 06B 維持 `BLOCKED`。
