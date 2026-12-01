# Stage 06D-5D-2 R2｜路徑 2 候選 SQL（Session 範圍前置檢查）審核資料

**`STAGE_06D5D2_R2_CANDIDATE_PENDING_REVIEW`**（2026-12-01 更新：已核准並執行，5D-2＝PASS／CLOSED，見 `v2_1_stage06d5d2_r2_closure.md`）。2026-12-01（Asia/Taipei）。5D-2 維持 **BLOCKED**；本文件只是待審核的候選版本，**未執行**。本輪沒有連線 Oracle，沒有 DML、DDL、GRANT、Data Pump、備份或還原。

- 原已審核 SQL：`v2_1_stage06d5d2_synthetic_write_validation.md` 內的程式碼區塊，SHA-256 `60f6f013393accf1a3170b7fd026f07e224d6cb7c16b0ef4db8ff68b593eaaa5`（原文保留，不覆蓋、不修改）。
- R2 候選 SQL：`docs/v2/phase-02b/health-check-test/stage06d5d2/5D2_R2_scoped_seed_CANDIDATE_DRAFT.sql`，SHA-256 **`afccbd1dc1e3650dd5729c348295c969897557a16057b1256fe5c8ef1ca83d27`**（檔案位元組：UTF-8、LF、含結尾 `/` 與最後換行；計算方式與原 SQL 相同）。
- 決策依據：使用者 2026-12-01 選擇路徑 2（沿用現有 ORCL／`HEALTH_CHECK_TEST`，修改前置檢查，建立新的待審核版本）。

## 1. 修改原因

原 SQL 開頭要求 `HC_EXECUTION`、`HC_EXEC_EVENT` **全表為 0**（-20551／-20552），提交前再要求全表恰為 2／3 列（-20559／-20560）。這是在「測試 Schema 只有 02F4C 合成資料、沒有任何執行紀錄」時寫的。之後經個別授權，Stage 07A R1／R2（904400503）、07B W2（904400504）、W3-HTTP（904400506）在同一個 Schema 合法寫入了 Execution 與 Event（W3-HTTP 結束時為 9／18 列，見 `v2_1_stage07b_w3_closure.md`）。原 SQL 在現況會在第一個檢查停止（回到 savepoint、不寫入），5D-2 無法完成。

依規定**不得**以清理其他場次資料來滿足前置條件，所以改為檢查 904400501 範圍。

## 2. 新舊 SQL Diff

七筆 DML、資料庫／Schema／帳號身分檢查、Session／Task 基準條件、View 投影檢查、`SAVEPOINT`／`ROLLBACK TO`／`RAISE` 全部**逐字不變**。只有下列差異（原 6 行刪除，新增 70 行）：

```diff
--- 原 SQL（5D-2，SHA-256 60f6f013…eaaa5）
+++ R2 候選 SQL（SHA-256 afccbd1d…ca83d27）
@@ -11,6 +11,38 @@
     TO_TIMESTAMP_TZ('2035-01-15 09:45:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
   actor CONSTANT VARCHAR2(32) := 'SYNTH-06D5D-R1';
   n NUMBER;
+  -- 5D-2 R2 (path 2): the baseline is checked inside session 904400501 only; rows of other sessions are protected.
+  exec_total_before NUMBER;
+  event_total_before NUMBER;
+  outside_before VARCHAR2(400);
+  FUNCTION outside_fingerprint RETURN VARCHAR2 IS
+    -- count:hash-sum of every row outside the 5D-2 scope in the four tables this block writes
+    f_ses VARCHAR2(80); f_task VARCHAR2(80); f_exec VARCHAR2(80); f_event VARCHAR2(80);
+  BEGIN
+    SELECT COUNT(*) || ':' || NVL(SUM(ORA_HASH(SESSION_ID || '|' || STATUS || '|' || ROW_VERSION || '|' || STATE_REV
+             || '|' || TO_CHAR(UPDATED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM'))), 0)
+      INTO f_ses FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID <> 904400501;
+    SELECT COUNT(*) || ':' || NVL(SUM(ORA_HASH(TASK_ID || '|' || SESSION_ID || '|' || STATUS || '|' || ROW_VERSION
+             || '|' || TO_CHAR(COMPLETED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM')
+             || '|' || TO_CHAR(UPDATED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM'))), 0)
+      INTO f_task FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM WHERE SESSION_ID <> 904400501;
+    SELECT COUNT(*) || ':' || NVL(SUM(ORA_HASH(EXECUTION_ID || '|' || TASK_ID || '|' || SESSION_ID || '|' || STATUS
+             || '|' || ATTEMPT_NO || '|' || ROW_VERSION
+             || '|' || TO_CHAR(STARTED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM')
+             || '|' || TO_CHAR(ENDED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM')
+             || '|' || TO_CHAR(UPDATED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM'))), 0)
+      INTO f_exec FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE SESSION_ID <> 904400501;
+    SELECT COUNT(*) || ':' || NVL(SUM(ORA_HASH(e.EVENT_ID || '|' || e.TASK_ID || '|' || e.EXECUTION_ID || '|'
+             || e.EVENT_TYPE || '|' || e.REQUEST_KEY || '|' || e.PAYLOAD_HASH
+             || '|' || TO_CHAR(e.OCCURRED_AT, 'YYYY-MM-DD HH24:MI:SS.FF6 TZH:TZM'))), 0)
+      INTO f_event FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT e
+      WHERE CASE
+              WHEN e.TASK_ID IN (SELECT t.TASK_ID FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM t WHERE t.SESSION_ID = 904400501) THEN 1
+              WHEN e.EXECUTION_ID IS NOT NULL AND e.EXECUTION_ID IN
+                   (SELECT x.EXECUTION_ID FROM HEALTH_CHECK_TEST.HC_EXECUTION x WHERE x.SESSION_ID = 904400501) THEN 1
+              ELSE 0 END = 0;
+    RETURN 'S' || f_ses || '/T' || f_task || '/X' || f_exec || '/E' || f_event;
+  END;

   PROCEDURE add_event(
     p_event_id NUMBER, p_task_id NUMBER, p_execution_id NUMBER,
@@ -39,10 +71,28 @@
     RAISE_APPLICATION_ERROR(-20550,'Unexpected test session');
   END IF;

-  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXECUTION;
-  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20551,'Unexpected Execution baseline'); END IF;
-  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT;
-  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20552,'Unexpected Event baseline'); END IF;
+  -- R2: empty baseline inside session 904400501 (was: whole tables empty)
+  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE SESSION_ID = 904400501;
+  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20551,'Unexpected Execution baseline in session 904400501'); END IF;
+  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT e
+  WHERE e.TASK_ID IN (SELECT t.TASK_ID FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM t WHERE t.SESSION_ID = 904400501)
+     OR (e.EXECUTION_ID IS NOT NULL AND e.EXECUTION_ID IN
+         (SELECT x.EXECUTION_ID FROM HEALTH_CHECK_TEST.HC_EXECUTION x WHERE x.SESSION_ID = 904400501));
+  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20552,'Unexpected Event baseline in session 904400501'); END IF;
+  -- R2: whole-table key and request-key collisions for every new row (the empty tables used to imply this)
+  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE EXECUTION_ID IN (904450101, 904450102);
+  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20563,'Execution id already used'); END IF;
+  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT WHERE EVENT_ID IN (904450201, 904450202, 904450203);
+  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20564,'Event id already used'); END IF;
+  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT
+  WHERE REQUEST_KEY IN ('SYN-06D5D-201', 'SYN-06D5D-202', 'SYN-06D5D-203');
+  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20565,'Event request key already used'); END IF;
+  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE TASK_ID IN (904400701, 904400702);
+  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20566,'Execution already present for task 701 or 702'); END IF;
+  -- R2: protect every row outside the scope; totals and fingerprint are compared again before the block ends
+  SELECT COUNT(*) INTO exec_total_before FROM HEALTH_CHECK_TEST.HC_EXECUTION;
+  SELECT COUNT(*) INTO event_total_before FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT;
+  outside_before := outside_fingerprint;

   SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM
   WHERE TASK_ID = 904400701 AND VISIT_ID = 904400601 AND SESSION_ID = 904400501
@@ -86,10 +136,18 @@
   add_event(904450203,904400702,904450102,'STARTED',t_live,'SYN-06D5D-203',
             '{"fixture":"SYNTH-06D5D-R1","eventId":904450203,"type":"STARTED"}');

+  -- R2: two Executions and three Events added in the scope, nothing else (was: whole-table totals 2 and 3)
+  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXECUTION WHERE SESSION_ID = 904400501;
+  IF n <> 2 THEN RAISE_APPLICATION_ERROR(-20559,'Unexpected Execution total in session 904400501'); END IF;
   SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXECUTION;
-  IF n <> 2 THEN RAISE_APPLICATION_ERROR(-20559,'Unexpected Execution total'); END IF;
+  IF n <> exec_total_before + 2 THEN RAISE_APPLICATION_ERROR(-20559,'Unexpected Execution total'); END IF;
+  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT WHERE EVENT_ID IN (904450201, 904450202, 904450203);
+  IF n <> 3 THEN RAISE_APPLICATION_ERROR(-20560,'Unexpected Event total in session 904400501'); END IF;
   SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT;
-  IF n <> 3 THEN RAISE_APPLICATION_ERROR(-20560,'Unexpected Event total'); END IF;
+  IF n <> event_total_before + 3 THEN RAISE_APPLICATION_ERROR(-20560,'Unexpected Event total'); END IF;
+  IF outside_fingerprint <> outside_before THEN
+    RAISE_APPLICATION_ERROR(-20567,'Rows outside session 904400501 changed');
+  END IF;

   SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO
   WHERE SESSION_ID = 904400501 AND VISIT_ID = 904400601 AND RULESET_ID = 904400101
```

| 項目 | 原 SQL | R2 候選 |
| --- | --- | --- |
| Execution 空白基準 | 全表 0（-20551） | `SESSION_ID = 904400501` 範圍 0（-20551） |
| Event 空白基準 | 全表 0（-20552） | 綁定 904400501 的 Task 或 Execution 的 Event 為 0（-20552） |
| 新 ID 衝突 | 由全表空白隱含 | **全表**檢查：Execution 904450101／102（-20563）、Event 904450201–203（-20564）、Event request key `SYN-06D5D-201`–`203`（-20565）、Task 701／702 已有任何 Execution（-20566） |
| 提交前總數 | 全表恰 2／3（-20559／-20560） | 範圍內恰 2／3，**且**全表＝執行前＋2／＋3（-20559／-20560） |
| 非目標資料保護 | 由全表空白隱含 | DML 前後各取一次「範圍外」指紋：4 張寫入表中 904400501 以外的所有列（列數＋ORA_HASH 總和）；不一致回 -20567 |

新增的錯誤碼 -20563～-20567 都在原有的 `EXCEPTION` 區段內處理：回到 savepoint 並重新拋出，客戶端完整 `ROLLBACK`。

## 3. 風險分析

| 風險 | 說明 | 緩解 |
| --- | --- | --- |
| 隔離等級降低 | 原設計假設整個 Schema 只有 5D-2 的資料；R2 與其他場次（503、504、506 的開發驗證資料）共用表、序列與 View | 範圍外指紋（交易內）＋SYSDBA 目錄比對（交易外，SHA-256）＋排他寫入窗口；第 7 節列出無法取代的條件 |
| View 投影受其他場次影響 | 兩個 View 的驗證都以 `SESSION_ID = 904400501` 與指定 ID 過濾，不受其他場次影響 | 原條件不變 |
| ORA_HASH 碰撞 | 指紋是 32 位元雜湊總和，屬交易內的快速防護，不是密碼學證明 | 交易外以 SHA-256 目錄比對作為正式證據 |
| 指紋看不到未提交的他人寫入 | 交易內查詢只看到已提交資料 | 排他寫入窗口；寫入前後 session／job 盤點 |
| 尚未在 Oracle 編譯 | 本輪不得連線 Oracle，新增的函式與查詢未經實際編譯 | 匿名區塊的編譯錯誤發生在執行前，不會寫入；但若編譯失敗，需修正後重新送審（新 SHA） |
| Owner 寫入 | 沿用原設計：以 `HEALTH_CHECK_TEST` Owner 執行，不是最小權限 Writer | 原設計決定，不在本次修改；若改用最小權限 Writer，執行身分會改變，需另行設計與審核 |
| 與 `OraclePlanStore` 的關係 | 904400501 沒有 Plan；這七筆是直接 DML，不經 `OraclePlanStore`，也不會產生 Plan 或 Slot | 5D-2 只驗證 Reader 投影；不可把它當成 `OraclePlanStore` 寫入的證據 |

## 4. 更新後的寫入前置條件

1. **核准**：權責人核准 R2 候選 SQL（SHA-256 `afccbd1d…ca83d27`）、目標（現有 ORCL non-CDB／`HEALTH_CHECK_TEST`）與 Schema 級隔離的接受（見第 7 節）。原 SQL 的核准不能代替。
2. **目標識別**：Owner 新唯讀工作階段的 `DB_NAME`、`CON_NAME`、`SESSION_USER`、`CURRENT_SCHEMA`、`ISDBA=FALSE`、`PROXY_USER` 為 NULL；DBID 與既有驗收紀錄一致。
3. **基準狀態**（唯讀 SYSDBA 目錄＋狀態查詢）：目錄與 W3-HTTP 結束時相同（30 張表、185 列，目錄雜湊與 `test-catalog-after-w3b` 相同；若之後有經授權的變更，以最新結案紀錄為準）；Execution 9、Event 18、SQ_EX 10、SQ_EE 19。
4. **5D-1 範圍重驗**：Session 904400501 `OPEN`／`ROW_VERSION 7`／`STATE_REV 9`／`ACTIVE_CAL_REV 2`；Task 904400701 `COMPLETED`／列版 3／`COMPLETED_AT` 2035-01-15 08:16；Task 904400702 `PENDING`／列版 0／時間窗 08:17–09:45；904400501 範圍內 Execution 0、Event 0；兩個 View `VALID`。
5. **ID 無衝突**：Execution 904450101／102、Event 904450201–203、request key `SYN-06D5D-201`–`203` 全表不存在。
6. **其他場次不變**：904400502–506 的場次列、503／504／506 的歷史摘要與 W3-HTTP 結案相同。
7. **R7 備份與還原演練**：見第 5 節，必須先 PASS。
8. **排他寫入窗口**：停止 W2／W3 測試、100 人展示（若連此庫）、其他 Writer 與排程作業；寫入前盤點 session 與 job。
9. **SQL 核對**：執行前重新計算檔案 SHA-256 等於核准值。
10. **權限與備份不變**：Reader／Writer 權限、V1 `HEALTH_CHECK` 快照、R1–R6 與 5D3 R01 匯出檔雜湊與既有紀錄相同。

任一條件不符：不寫入，停止並回報。

## 5. R7 備份與還原演練計畫（本輪不執行）

| 步驟 | 內容 | 通過條件 |
| --- | --- | --- |
| R7-1 前置 | 同 R6 的檢查：目錄雜湊、30 表／185 列、V1 快照、還原演練 Schema、既有 6 份匯出檔雜湊；R7 檔名不存在 | 全部相符 |
| R7-2 匯出 | `expdp` 參數檔沿用 R6 模式：`SCHEMAS=HEALTH_CHECK_TEST`、`DUMPFILE=HC_TEST_PRE5D2_R7.DMP`、`FLASHBACK_TIME=SYSTIMESTAMP`、`EXCLUDE=STATISTICS`、`REUSE_DUMPFILES=NO`；密碼以互動輸入，不寫入檔案 | 30 表、185 列，逐表比對差異 0；記錄 dump SHA-256 |
| R7-3 演練 | 以既有 R4 程序（`DBMS_DATAPUMP`）把 R7 匯入可拋棄的演練 Schema（`REMAP_SCHEMA`，不覆蓋 `HEALTH_CHECK_TEST`）；補建索引的處理同 R4 | 列數、物件定義與 R7 匯出時的目錄相同；演練 Schema 鎖定 |
| R7-4 收尾 | 演練後確認 `HEALTH_CHECK_TEST`、V1、既有匯出檔都未改變 | 差異 0 |

說明：5D-3 規定不能以「備份存在」代替演練；R4 是另一份備份的演練，所以 R7 需要自己的演練或明確核准沿用 R4 程序的理由。演練 Schema 名稱、位置與保存期限需在核准時指定。

## 6. 完整寫入與驗收步驟（核准後才執行）

1. 前置（唯讀）：第 4 節 1–10 項；輸出存在本機驗收資料夾，不提交 Git。
2. R7 匯出與還原演練（第 5 節）。
3. 再次唯讀確認狀態與 R7 之後相同（沒有其他寫入）。
4. Owner 獨立工作階段，關閉 auto-commit，執行 R2 候選區塊。
5. 區塊成功結束（尚未提交）：在**同一工作階段**唯讀查詢：904400501 範圍 Execution 2、Event 3；Session 8／10；Task 702 `IN_PROGRESS`／列版 1；Event 稽核欄與 payload hash；全表總數 11／21。
6. 全部相符才 `COMMIT`；任何不符 `ROLLBACK`。
7. 提交後（新工作階段，唯讀）：SYSDBA 目錄比對——除 `HC_SESSION`、`HC_VISIT_EXAM`、`HC_EXECUTION`、`HC_EXEC_EVENT` 的資料列外差異 0；資料列總數 185→190；序列不變；V1、其他場次、權限、匯出檔不變。
8. Reader 驗收（`scheduler-oracle-test`＋`HC_SCHED_TEST_RO`，唯讀，範圍另核）：JDBC 讀到 2／3 列；Visit／Task／Offering、Event 綁定、attempt／occurrence、狀態與時間、版本、跨場次隔離正確。
9. 固定占用：以合成測試規格（`v2_1_synthetic_source_spec_for_review.md` §4）的估計值驗證 `ACTUAL [1200,1800)`；沒有核定估計時，此項記為未驗證，5D-2 不得宣稱完整 PASS。
10. 結案文件；5D-2 是否解除 BLOCKED 由人工判斷。

**停止與回復**：區塊內任一檢查失敗會回到 savepoint 並拋錯，客戶端 `ROLLBACK`，再以新唯讀工作階段確認基準未變。提交結果不明時停止，先判斷是「原基準」還是「七筆全生效」，不補寫、不重送。已提交但驗收失敗時不手動修補，由 R7 依已演練的程序還原（只限 `HEALTH_CHECK_TEST`），並重做目錄、權限、View 驗收。

### 6.1 七筆 DML 逐筆驗收規格

所有時間為合成的 2035-01-15（+08:00）；操作者 `SYNTH-06D5D-R1`。「交易內」＝區塊成功後、`COMMIT` 前在同一 Owner 工作階段查詢；「提交後」＝新的唯讀工作階段（Owner 或 SYSDBA），Reader 投影另見第 8 列。

| # | DML | 執行前（必須成立） | 執行後（必須成立） | 區塊內防護 |
| ---: | --- | --- | --- | --- |
| 1 | UPDATE `HC_SESSION` 904400501 | `SESSION_CODE='SYN-02F4C-MAIN'`、Ruleset 904400101、`ACTIVE_CAL_REV=2`、`OPEN`、`ROW_VERSION=7`、`STATE_REV=9` | `ROW_VERSION=8`、`STATE_REV=10`、`UPDATED_AT=08:20`；其他欄位不變 | 影響筆數≠1 → -20553 |
| 2 | UPDATE `HC_VISIT_EXAM` 904400702 | Visit 601、Exam 302、occurrence 1、`PENDING`、`LIVE`、`ROW_VERSION=0`、`COMPLETED_AT` NULL、時間窗 08:17–09:45 | `IN_PROGRESS`、`ROW_VERSION=1`、`UPDATED_AT=08:20`；`COMPLETED_AT` 仍為 NULL | 影響筆數≠1 → -20554 |
| 3 | INSERT `HC_EXECUTION` 904450101 | 全表無此 ID（-20563）；Task 701 無任何 Execution（-20566）；Task 701 `COMPLETED`、列版 3、`COMPLETED_AT=08:16`（-20556） | Task 701、Visit 601、Exam 301、Offering 311、attempt 1、`COMPLETED`、08:11–08:16、`LIVE`、`ROW_VERSION=2` | 影響筆數≠1 → -20557 |
| 4 | INSERT `HC_EXECUTION` 904450102 | 全表無此 ID；Task 702 無任何 Execution | Task 702、Exam 302、Offering 313、attempt 1、`IN_PROGRESS`、`STARTED_AT=08:20`、`ENDED_AT` NULL、`ROW_VERSION=1` | 影響筆數≠1 → -20558 |
| 5 | INSERT `HC_EXEC_EVENT` 904450201 | 全表無此 ID（-20564）、無 request key `SYN-06D5D-201`（-20565） | Task 701、Execution 904450101、`TASK_COMPLETED`、發生＝記錄＝08:16、來源 `V2`、`PAYLOAD_HASH`＝SHA-256(payload) | 影響筆數≠1 → -20555 |
| 6 | INSERT `HC_EXEC_EVENT` 904450202 | 同上（`SYN-06D5D-202`） | Task 701、Execution 904450101、`STARTED`、08:11 | 同上 |
| 7 | INSERT `HC_EXEC_EVENT` 904450203 | 同上（`SYN-06D5D-203`） | Task 702、Execution 904450102、`STARTED`、08:20 | 同上 |
| 合計 | 交易內 | — | 501 範圍 Execution 2、Event 3；全表 Execution＝前＋2、Event＝前＋3；`HC_SCHED_EXEC_RO` 2 列、`HC_SCHED_EXEC_EVENT_RO` 3 列（綁定一致、`RECORDED_AT=OCCURRED_AT`）；範圍外指紋相同 | -20559～-20562、-20567 |
| 提交後 | 唯讀 | — | 同上結果仍成立；SYSDBA 目錄只在 4 張表的資料列有差異；總列數 185→190；SQ_EX／SQ_EE 不變（10／19）；V1、其他場次、權限、匯出檔不變 | 不符 → 第 6 節回復程序 |
| Reader | 唯讀（另核） | — | `HC_SCHED_TEST_RO` 經 `scheduler-oracle-test` 讀到 2 attempts／3 events，Visit／Task／Offering、attempt／occurrence、狀態與時間、版本、跨場次隔離正確；固定占用 `ACTUAL [1200,1800)` 需合成估計（合成規格 §4） | 不符 → 5D-2 維持 BLOCKED |

## 7. Schema／Session 層級隔離的限制

- 隔離邊界是「同一 Schema 內的場次」，不是獨立的資料庫或 PDB；表、序列、View、統計資料與 Owner 帳號都和 503、504、506 的開發驗證資料共用。
- 5D-3 的 B 方案（專用 PDB 或獨立 Instance、空白建置、全表空白）**沒有**達成；本次以場次範圍與範圍外差異驗證取代，需權責人明確接受。
- 交易內指紋只能偵測已提交的變化；排他寫入要靠窗口與盤點，不是資料庫強制。
- 目標辨識用 `DB_NAME`／`CON_NAME`＝`ORCL`，在 non-CDB 上無法以容器識別；需加上 DBID 與既有建立紀錄交叉核對。

**仍無法取代的正式驗收條件**：

- 5D-3 B 方案的獨立、可還原、排他的合成環境（若權責人或安全契約要求）。
- Stage 07A 正式驗收（獨立 Instance／PDB）。
- 06D-2 完整快照驗收（八類來源、11 項版本、共同讀視圖、撤銷；見合成測試規格 §6）。
- 06B 正式環境唯讀核對與任何正式資料來源。

5D-2、06D-2、06B 維持 **BLOCKED**；正式 OraclePlanStore 未啟用。

## 8. 一次性授權核定表（B＋C）

核准時請逐項勾選，並填入核准人與日期。任何一項不核准，5D-2 不執行；核准本表**不等於**執行授權以外的事項（不解除 06D-2、06B，不啟用正式 OraclePlanStore）。

**B｜5D-2 R2 寫入（由你以資料庫負責人身分核准；若團隊分工要求，另請專案負責人確認）**

- [ ] B1 接受路徑 2：沿用現有 ORCL（non-CDB）／`HEALTH_CHECK_TEST`，接受 Schema／場次層級隔離及第 7 節的限制
- [ ] B2 核准 R2 候選 SQL，SHA-256 `afccbd1dc1e3650dd5729c348295c969897557a16057b1256fe5c8ef1ca83d27`（原 SQL `60f6f013…eaaa5` 保留，不再使用）
- [ ] B3 寫入範圍：只限第 6.1 節七筆、4 張表、904400501／904400601／904400101
- [ ] B4 寫入前置條件第 4 節 1–10 項
- [ ] B5 R7 匯出（`HC_TEST_PRE5D2_R7.DMP`）與還原演練（第 5 節），演練 Schema 名稱：＿＿＿＿＿
- [ ] B6 排他寫入窗口：日期時間＿＿＿＿＿，期間停止的服務與測試：＿＿＿＿＿
- [ ] B7 停止與回復程序（第 6 節）
- [ ] B8 提交後 Reader 唯讀驗收範圍（第 6.1 節最後一列）
- [ ] B9 若 R2 SQL 在 Oracle 編譯失敗：不修改就重試，修正後重新送審

**C｜合成來源（`v2_1_synthetic_source_spec_for_review.md`，SYNTHETIC_TEST_ONLY）**

- [ ] C1 D01 合成版本 `D01-SYN-R1`（§1）——開發者核定
- [ ] C2 Supplement `SUPP-SYN-501-R1`（§2）——開發者核定（真實規則待老師／業務）
- [ ] C3 合成 baseline `BASELINE-SYN-501-R1` 與空鎖集 `LOCK-SYN-501-R1`（§3）——開發者核定
- [ ] C4 進行中 Task 估計 `EST-SYN-501-R1`：08:22 觀測、08:30 預計結束、08:24 前有效（§4）——開發者核定
- [ ] C5 八類來源與 11 項版本對應（§5）——開發者核定
- [ ] C6 確認 §7 中「需老師／業務」八項尚未核定，正式語意不採用本規格的合成值

核准人：＿＿＿＿＿　日期：＿＿＿＿＿

5D-2、06D-2、06B 維持 **BLOCKED**，直到執行與驗收完成並經人工判斷。
