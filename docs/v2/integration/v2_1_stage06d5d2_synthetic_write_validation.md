# Stage 06D-5D-2｜Oracle 合成 Execution／Event 資料寫入

**`STAGE_06D5D2_PENDING_WRITE_APPROVAL`**

> **2026-12-01 狀態更新：5D-2＝PASS／CLOSED。** 本文件的原 SQL（`60f6f013…`）保留未執行；實際以路徑 2 的 R2 候選 SQL（`afccbd1d…`）在 `HEALTH_CHECK_TEST` 執行並驗收，使用者於 2026-12-01 14:03（Asia/Taipei）正式核准解除 5D-2 BLOCKED。見 `v2_1_stage06d5d2_r2_closure.md`。以下為 2026-11-24 當時原文。

2026-11-24（Asia/Taipei）。在 `D:\HealthCheckAssistant_V1_Latest\v2-local-review` 確認分支為 `review/v2.1-scheduler-demo`，起始 HEAD 為 `83b6106036f4902154e558d591dbdec9acdef92b`，祖先檢查通過，起始工作樹乾淨。Stage 06D-5D-1 為 `STAGE_06D5D1_DATA_AUDITED`。Stage 06D-5D、06D-2 與 06B 維持 `BLOCKED`。 [5D-1 實機查核](v2_1_stage06d5d1_synthetic_data_readiness.md) · [5D 審核](v2_1_stage06d5d_execution_event_live_integration.md) · [06D-2](v2_1_stage06d2_oracle_test_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 待人工核准的範圍

只在可還原的隔離合成副本，由 `HEALTH_CHECK_TEST` Owner 對 Session `904400501`、Ruleset `904400101`、Visit `904400601` 執行下列 7 筆變更。5D-1 查核的是限定資料範圍。執行前仍須以 02F4C 合成副本的建立證據、原清冊筆數與雜湊證實隔離，確認兩張 Execution／Event 基表全表為空、已核對的物件狀態及候選鍵沒有衝突、Session 及 Task 均符合原版本，且無其他寫入。原 SQL、值或影響範圍有任何變更時重新送審。

| 順序 | 變更 | 預期影響 | 本輪實際 |
| ---: | --- | ---: | --- |
| 1 | UPDATE Session `904400501`，列版 7 → 8、狀態版 9 → 10 | 1 | 未執行 |
| 2 | UPDATE FOLLOW Task `904400702`，`PENDING` → `IN_PROGRESS`，列版 0 → 1 | 1 | 未執行 |
| 3 | INSERT Execution `904450101`，Task `904400701`、Offering `904400311` | 1 | 未執行 |
| 4 | INSERT Execution `904450102`，Task `904400702`、Offering `904400313` | 1 | 未執行 |
| 5 | INSERT Event `904450201`，第一筆 Execution 的 `TASK_COMPLETED` | 1 | 未執行 |
| 6 | INSERT Event `904450202`，第一筆 Execution 的 `STARTED` | 1 | 未執行 |
| 7 | INSERT Event `904450203`，第二筆 Execution 的 `STARTED` | 1 | 未執行 |

## 完整待核准 SQL

以下區塊與審核 Commit `83b6106036f4902154e558d591dbdec9acdef92b` 中的 5D 報告逐字一致。SHA-256 為 `60f6f013393accf1a3170b7fd026f07e224d6cb7c16b0ef4db8ff68b593eaaa5`，取程式碼區塊內容的 UTF-8、LF，含 SQL 客戶端終止符 `/` 及最後換行。 [審核來源與交易條件](v2_1_stage06d5d_execution_event_live_integration.md)

```sql
DECLARE
  t_start CONSTANT TIMESTAMP WITH TIME ZONE :=
    TO_TIMESTAMP_TZ('2035-01-15 08:11:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
  t_end CONSTANT TIMESTAMP WITH TIME ZONE :=
    TO_TIMESTAMP_TZ('2035-01-15 08:16:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
  t_live CONSTANT TIMESTAMP WITH TIME ZONE :=
    TO_TIMESTAMP_TZ('2035-01-15 08:20:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
  t_earliest CONSTANT TIMESTAMP WITH TIME ZONE :=
    TO_TIMESTAMP_TZ('2035-01-15 08:17:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
  t_latest CONSTANT TIMESTAMP WITH TIME ZONE :=
    TO_TIMESTAMP_TZ('2035-01-15 09:45:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
  actor CONSTANT VARCHAR2(32) := 'SYNTH-06D5D-R1';
  n NUMBER;

  PROCEDURE add_event(
    p_event_id NUMBER, p_task_id NUMBER, p_execution_id NUMBER,
    p_event_kind VARCHAR2, p_event_at TIMESTAMP WITH TIME ZONE,
    p_event_key VARCHAR2, p_payload VARCHAR2
  ) IS
  BEGIN
    INSERT INTO HEALTH_CHECK_TEST.HC_EXEC_EVENT
      (EVENT_ID, TASK_ID, EXECUTION_ID, EVENT_TYPE, OCCURRED_AT, RECORDED_AT,
       SOURCE_KIND, ACTOR_REF, REQUEST_KEY, PAYLOAD_HASH, DETAIL_JSON, CREATED_AT, CREATED_BY)
    SELECT p_event_id, p_task_id, p_execution_id, p_event_kind, p_event_at, p_event_at,
           'V2', actor, p_event_key, RAWTOHEX(STANDARD_HASH(p_payload,'SHA256')), TO_CLOB(p_payload),
           p_event_at, actor
    FROM DUAL;
    IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20555,'Unexpected Event insert count'); END IF;
  END;
BEGIN
  SAVEPOINT stage06d5d_seed;
  IF SYS_CONTEXT('USERENV','SESSION_USER') <> 'HEALTH_CHECK_TEST'
     OR SYS_CONTEXT('USERENV','CURRENT_USER') <> 'HEALTH_CHECK_TEST'
     OR SYS_CONTEXT('USERENV','CURRENT_SCHEMA') <> 'HEALTH_CHECK_TEST'
     OR UPPER(SYS_CONTEXT('USERENV','DB_NAME')) <> 'ORCL'
     OR UPPER(SYS_CONTEXT('USERENV','CON_NAME')) <> 'ORCL'
     OR SYS_CONTEXT('USERENV','ISDBA') <> 'FALSE'
     OR SYS_CONTEXT('USERENV','PROXY_USER') IS NOT NULL THEN
    RAISE_APPLICATION_ERROR(-20550,'Unexpected test session');
  END IF;

  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXECUTION;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20551,'Unexpected Execution baseline'); END IF;
  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT;
  IF n <> 0 THEN RAISE_APPLICATION_ERROR(-20552,'Unexpected Event baseline'); END IF;

  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM
  WHERE TASK_ID = 904400701 AND VISIT_ID = 904400601 AND SESSION_ID = 904400501
    AND RULESET_ID = 904400101 AND EXAM_DEF_ID = 904400301 AND OCCURRENCE_NO = 1
    AND STATUS = 'COMPLETED' AND SOURCE_KIND = 'LIVE' AND ROW_VERSION = 3 AND COMPLETED_AT = t_end;
  IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20556,'Unexpected completed Task baseline'); END IF;

  UPDATE HEALTH_CHECK_TEST.HC_SESSION
  SET ROW_VERSION = 8, STATE_REV = 10, UPDATED_AT = t_live
  WHERE SESSION_ID = 904400501 AND SESSION_CODE = 'SYN-02F4C-MAIN'
    AND RULESET_ID = 904400101 AND ACTIVE_CAL_REV = 2
    AND STATUS = 'OPEN' AND ROW_VERSION = 7 AND STATE_REV = 9;
  IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20553,'Unexpected Session baseline'); END IF;

  UPDATE HEALTH_CHECK_TEST.HC_VISIT_EXAM
  SET STATUS = 'IN_PROGRESS', ROW_VERSION = 1, UPDATED_AT = t_live
  WHERE TASK_ID = 904400702 AND VISIT_ID = 904400601 AND SESSION_ID = 904400501
    AND RULESET_ID = 904400101 AND EXAM_DEF_ID = 904400302 AND OCCURRENCE_NO = 1
    AND STATUS = 'PENDING' AND SOURCE_KIND = 'LIVE' AND ROW_VERSION = 0 AND COMPLETED_AT IS NULL
    AND EARLIEST_START_AT = t_earliest AND LATEST_END_AT = t_latest;
  IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20554,'Unexpected Task baseline'); END IF;

  INSERT INTO HEALTH_CHECK_TEST.HC_EXECUTION
    (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID, OFFERING_ID,
     ATTEMPT_NO, STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, CREATED_AT, CREATED_BY, UPDATED_AT, ROW_VERSION)
  VALUES (904450101, 904400701, 904400601, 904400501, 904400101, 904400301, 904400311,
          1, 'COMPLETED', t_start, t_end, 'LIVE', t_start, actor, t_end, 2);
  IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20557,'Unexpected completed Execution insert count'); END IF;

  INSERT INTO HEALTH_CHECK_TEST.HC_EXECUTION
    (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID, OFFERING_ID,
     ATTEMPT_NO, STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, CREATED_AT, CREATED_BY, UPDATED_AT, ROW_VERSION)
  VALUES (904450102, 904400702, 904400601, 904400501, 904400101, 904400302, 904400313,
          1, 'IN_PROGRESS', t_live, NULL, 'LIVE', t_live, actor, t_live, 1);
  IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20558,'Unexpected active Execution insert count'); END IF;

  add_event(904450201,904400701,904450101,'TASK_COMPLETED',t_end,'SYN-06D5D-201',
            '{"fixture":"SYNTH-06D5D-R1","eventId":904450201,"type":"TASK_COMPLETED"}');
  add_event(904450202,904400701,904450101,'STARTED',t_start,'SYN-06D5D-202',
            '{"fixture":"SYNTH-06D5D-R1","eventId":904450202,"type":"STARTED"}');
  add_event(904450203,904400702,904450102,'STARTED',t_live,'SYN-06D5D-203',
            '{"fixture":"SYNTH-06D5D-R1","eventId":904450203,"type":"STARTED"}');

  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXECUTION;
  IF n <> 2 THEN RAISE_APPLICATION_ERROR(-20559,'Unexpected Execution total'); END IF;
  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_EXEC_EVENT;
  IF n <> 3 THEN RAISE_APPLICATION_ERROR(-20560,'Unexpected Event total'); END IF;

  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO
  WHERE SESSION_ID = 904400501 AND VISIT_ID = 904400601 AND RULESET_ID = 904400101
    AND ATTEMPT_NO = 1 AND SOURCE_KIND = 'LIVE' AND QUEUED_AT IS NULL
    AND ((EXECUTION_ID = 904450101 AND TASK_ID = 904400701 AND EXAM_DEF_ID = 904400301
          AND OFFERING_ID = 904400311 AND STATUS = 'COMPLETED' AND ROW_VERSION = 2
          AND STARTED_AT = t_start AND ENDED_AT = t_end)
      OR (EXECUTION_ID = 904450102 AND TASK_ID = 904400702 AND EXAM_DEF_ID = 904400302
          AND OFFERING_ID = 904400313 AND STATUS = 'IN_PROGRESS' AND ROW_VERSION = 1
          AND STARTED_AT = t_live AND ENDED_AT IS NULL));
  IF n <> 2 THEN RAISE_APPLICATION_ERROR(-20561,'Unexpected Execution projection'); END IF;

  SELECT COUNT(*) INTO n FROM HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO
  WHERE SESSION_ID = 904400501 AND VISIT_ID = 904400601 AND RULESET_ID = 904400101
    AND EXECUTION_ID = BOUND_EXECUTION_ID AND SOURCE_KIND = 'V2' AND RECORDED_AT = OCCURRED_AT
    AND ((EVENT_ID = 904450201 AND TASK_ID = 904400701 AND EXECUTION_ID = 904450101
          AND EVENT_TYPE = 'TASK_COMPLETED' AND OCCURRED_AT = t_end)
      OR (EVENT_ID = 904450202 AND TASK_ID = 904400701 AND EXECUTION_ID = 904450101
          AND EVENT_TYPE = 'STARTED' AND OCCURRED_AT = t_start)
      OR (EVENT_ID = 904450203 AND TASK_ID = 904400702 AND EXECUTION_ID = 904450102
          AND EVENT_TYPE = 'STARTED' AND OCCURRED_AT = t_live));
  IF n <> 3 THEN RAISE_APPLICATION_ERROR(-20562,'Unexpected Event projection or binding'); END IF;
EXCEPTION
  WHEN OTHERS THEN
    ROLLBACK TO stage06d5d_seed;
    RAISE;
END;
/
```

## 交易與 JDBC 驗收

- 寫入待獨立明確核准。本輪 Oracle 連線、SQL、影響筆數、`COMMIT` 和 `ROLLBACK` 均無執行紀錄，Session／Task 無本輪版本更新。
- 核准後使用獨立 Owner 工作階段，停用 auto-commit。每次 DML 檢查恰影響 1 筆，區塊核對 2 筆 Execution、3 筆 Event 及兩個 View 的指定投影。在同一交易確認 Session 版本 8／10、FOLLOW Task 版本 1、Event 稽核欄及 payload hash，全部通過才下達該交易的 `COMMIT`。任一條件失敗時，區塊回到 savepoint 並重新拋出錯誤，客戶端執行完整 `ROLLBACK` 並核對基準。若提交結果不明，先以新唯讀 Session 檢查狀態。 [5D 交易收尾](v2_1_stage06d5d_execution_event_live_integration.md)
- 本輪尚無 JDBC 實機投影。提交後以 `scheduler-oracle-test` 與 `HC_SCHED_TEST_RO` 在指定合成場次及既有授權範圍，驗證 2 筆 Execution、3 筆 Event，核對 Visit／Task／Offering、Event 綁定、attempt／occurrence、狀態／時間、Session／Task 版本與跨場次隔離。固定占用須有綁定到進行中 attempt 的可信合成估計及效期，預期為 `ACTUAL [1200,1800)`；已完成 attempt 只留下歷史。合成快照維持 `SYNTHETIC / NOT_PUBLISHED`。 [5B Reader 契約](v2_1_stage06d5b_execution_reader_wiring.md)
- Stage 06D-2 尚缺需求及逐次選做核定、觀測與預計結束證據、正式政策、基準計畫、人工鎖及跨來源版本／撤銷與共同讀視圖。5D 的實機寫入與 JDBC 驗收通過後，仍需逐項驗證這些來源。 [06D-2 來源缺口](v2_1_stage06d2_oracle_test_integration.md)

本階段停在人工寫入核准點，未接觸正式 Schema、執行 Migration、變更權限、啟用正式 Solver 或發布排程。
