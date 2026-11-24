# Stage 06D-5C-5｜測試 View 部署與最小 READ 授權

**`STAGE_06D5C5_TEST_VIEWS_DEPLOYED`**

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

## Stage 06D-5C-5R 恢復部署歷史

2026-11-24（Asia/Taipei）。本輪在 `D:\HealthCheckAssistant_V1_Latest\v2-local-review` 執行，分支為 `review/v2.1-scheduler-demo`，起始 HEAD 為 `7b49d4b8b4a58975656d7c5cc332053927986ba1`，祖先檢查通過，工作樹乾淨。使用者已明確核准恢復原四條 SQL。5C-7 已驗證測試 Owner 具備 `CREATE VIEW`。 [5C-7 權限修復及複驗](v2_1_stage06d5c7_create_view_grant.md)

從核准 Commit `d6a1ad5944359e7725bd651e3d8af8a90de59bac` 擷取四條 SQL，與本報告的核准區塊逐字相符。UTF-8、LF 的 SHA-256 為 `4d8624a075ced511d28d84776bb3739b38a3e6b947bc1145dbcc46f9f86e782b`。執行程式在建立 JDBC 連線前再次核對同一雜湊及語句順序。JDBC 只省略腳本分隔分號。

**該次恢復部署狀態為 `STAGE_06D5C5_BLOCKED`。** 當時未透過本機遮蔽輸入取得測試 Owner 與 Reader 的 JDBC 憑證。部署程式已編譯，雜湊與憑證檢查已離線驗證。截止該次紀錄時沒有啟動紀錄，未建立 Oracle 連線。

| 順序 | 原核准操作 | 本輪實際結果 |
| --- | --- | --- |
| 1 | 建立 `HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO` | 未執行 |
| 2 | 建立 `HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO` | 未執行 |
| 3 | 授予 `HC_SCHED_TEST_RO` 第一個 View 的 `READ` | 未執行 |
| 4 | 授予 `HC_SCHED_TEST_RO` 第二個 View 的 `READ` | 未執行 |

5C-7 當時的實機證據確認本機 ORCL 的 `HEALTH_CHECK_TEST` 具備 `CREATE VIEW`，三張相依基表皆為 `VALID`，兩個候選 View 及物件授權皆無紀錄。5C-5R 的即時部署前檢查、兩個 View 的部署後 `VALID` 查核、Reader 的既有 14 表 `READ` 與兩筆 View `READ` 差異，以及 JDBC 零列欄名及型別驗證均未執行。

當時準備的部署程式位於 Git 忽略的 `backend/target/stage06d5c5r/`。下述四條語句已由使用者透過 SQL Developer 執行。

## SQL Developer 手動部署與查核

2026-11-24（Asia/Taipei）。使用者回報已在測試環境透過 Oracle SQL Developer 成功執行本報告的四條原核准 SQL。對照原核准 Commit `d6a1ad5944359e7725bd651e3d8af8a90de59bac`，本報告的 SQL 區塊原文一致，SHA-256 為 `4d8624a075ced511d28d84776bb3739b38a3e6b947bc1145dbcc46f9f86e782b`。

| 操作 | 使用者回報的實際結果 |
| --- | --- |
| 建立 `HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO` | 成功，`OBJECT_TYPE=VIEW`、`STATUS=VALID` |
| 建立 `HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO` | 成功，`OBJECT_TYPE=VIEW`、`STATUS=VALID` |
| 授予 `HC_SCHED_TEST_RO` 對 `HC_SCHED_EXEC_RO` 的 `READ` | 成功，已確認物件 `READ` |
| 授予 `HC_SCHED_TEST_RO` 對 `HC_SCHED_EXEC_EVENT_RO` 的 `READ` | 成功，已確認物件 `READ` |
| 以 `HC_SCHED_TEST_RO` 執行兩個 View 的 `SELECT * ... WHERE 1 = 0` | 均成功，均為零列 |

使用者確認此次手動部署未修改基表或正式 Schema。

## 獨立 JDBC 驗收

使用者已明確核准在本機 ORCL 以 `scheduler-oracle-test` 與 `HC_SCHED_TEST_RO`，唯讀驗證 `HEALTH_CHECK_TEST` 兩個指定 View。第一次 JDBC 驗證使用 Service Name 格式並回傳 `ORA-01017`。將 JDBC Thin URL 改為與 SQL Developer 相同的 SID 格式 `jdbc:oracle:thin:@localhost:1521:orcl` 後，使用者以本機 PowerShell 重跑成功。驗收核對本機 `result.exit` 為 0，`result.txt` 顯示指定 Profile、Reader、Schema、SID 與 Oracle 版本 `19.3.0.0.0`。

| View | 原始欄名與順序 | Oracle 欄位型別 | 5B Reader 投影 |
| --- | --- | --- | --- |
| `HC_SCHED_EXEC_RO` | 零列成功，14 欄 | 14 欄核對通過 | 零列成功，14 欄 |
| `HC_SCHED_EXEC_EVENT_RO` | 零列成功，12 欄 | 12 欄核對通過，含可空的 `BOUND_EXECUTION_ID` | 零列成功，12 欄 |

原始欄位順序依核准 SQL 核對。Oracle 型別檢查涵蓋 `NUMBER` 的精度與小數位、`VARCHAR2` 長度與語意，以及 `TIMESTAMP(6) WITH TIME ZONE`。投影查詢依 5B 欄位順序核對欄名、型別與時間欄位的 `TO_CHAR` 轉換，查詢範圍限兩個 View。四次 JDBC 查詢皆為零列，取得的受檢者資料列為 0，唯讀交易 rollback 成功。 [5B Reader SQL](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java)

本機驗證程式與結果位於 Git 忽略的 `backend/target/stage06d5c5-jdbc-verify/`。本次結案核對既有實機日誌，並離線編譯驗證程式、確認編譯產物的 SID URL 及核對 5B 欄位順序。

## 剩餘資料與來源缺口

- 合成 Execution／Event 批次仍待另行核准。既有清冊對 `HC_EXECUTION`、`HC_EXEC_EVENT` 各預期零列，本輪未查實際筆數。非零列 JDBC 整合仍缺可對帳的 Session／Visit、Task occurrence、attempt／Offering、實際起訖、Event，以及可信版本與撤銷證據。 [既有合成清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json)
- Stage 06D-2 的實機快照整合仍缺需求與選做核定、預計結束、觀測效期、正式政策、基準計畫與人工鎖等來源證據，也仍須驗證來源版次、撤銷和同一 Oracle 讀視圖。Stage 06D-2 與 06B 維持 `BLOCKED`。 [06D-2 來源缺口](v2_1_stage06d2_oracle_test_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

本次結案僅核對實機證據及更新報告，完成後等待人工審核。未再次連線 Oracle、修改權限、執行 Migration、啟用正式 Solver 或發布排程。
