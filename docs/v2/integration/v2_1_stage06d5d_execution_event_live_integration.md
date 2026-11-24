# Stage 06D-5D｜Execution／Event 合成資料實機整合

**`STAGE_06D5D_BLOCKED`**

2026-11-24（Asia/Taipei）。在 `D:\HealthCheckAssistant_V1_Latest\v2-local-review` 確認分支為 `review/v2.1-scheduler-demo`，起始 HEAD 為 `e739e2451c513af2b7b2c8bb0b2c90344634763f`，祖先檢查通過，工作樹乾淨。Stage 06D-5C-5 已部署兩個唯讀 View 並通過四次 JDBC 零列驗證。本輪尚未取得針對指定合成場次的唯讀核准或寫入核准，因此未連線 Oracle。Stage 06D-2 與 06B 維持 `BLOCKED`。 [5C-5 驗收](v2_1_stage06d5c5_test_view_deployment.md) · [06D-2](v2_1_stage06d2_oracle_test_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 合成資料清冊與現況

`SYNTH-02F4C-R1` 的來源為 `synthetic:02f4c/r1`。固定來源 SHA-256 為 `737C815094E645489502A26D63740C5BD2B2A123F20FE5EBC09CDC3BC6FD3957`。02F4C 歷史結案記錄保留 62 筆合成資料，並通過 28 表的筆數與 SHA-256 核對。下列為清冊預期與當時驗收值，現行環境尚未複驗。 [預期清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json) · [固定資料來源](../phase-02b/health-check-test/synthetic-scheduling/fixture-data.mjs) · [02F4C 實機結案](../phase-02f/24_phase02f4c_oracle_closeout.md)

| 表 | 清冊筆數 | 本提案採用的合成資料 |
| --- | ---: | --- |
| `HC_SESSION` | 2 | MAIN `904400501`，Ruleset `904400101`，日曆 2，`ROW_VERSION=7`、`STATE_REV=9` |
| `HC_VISIT` | 4 | MAIN 的 `904400601`，核准讀取範圍只含該 Visit 的合成別名 `synthetic-subject-1` |
| `HC_VISIT_EXAM` | 5 | `904400701`（BASE、完成、occurrence 1、列版 3）、`904400702`（FOLLOW、待做、occurrence 1、列版 0） |
| `HC_OFFERING` | 4 | `904400311`（BASE、站點 `904400211`）、`904400313`（FOLLOW、站點 `904400212`） |
| `HC_EXECUTION` | 0 | 無已驗收的合成 attempt，缺狀態、起訖與列版證據 |
| `HC_EXEC_EVENT` | 0 | 無已驗收的合成 Execution Event，缺生命週期與完整性證據 |

## View 聯結與實機投影

- `HC_SCHED_EXEC_RO` 以 Task、Visit、Session、Ruleset、Exam 五鍵內聯結。5B Reader 再以 Visit 的單場次、同 Ruleset 與核准合成別名限定查詢。Offering 與 occurrence 需在 Reader／投影對帳，occurrence 來自 Task，`ATTEMPT_NO` 來自 Execution。
- `HC_SCHED_EXEC_EVENT_RO` 內聯結 Task 以帶出範圍，再以 Execution ID 與 Task ID 左聯結第一個 View。有效事件須核對 `EXECUTION_ID = BOUND_EXECUTION_ID` 且屬同一 Task。左聯結會保留未綁定事件，5B 對缺少綁定的 V2 狀態事件回 `DATA_INCOMPLETE / EXECUTION_EVENT_UNBOUND`。事件 ID 排序僅用於穩定讀取，時序依 `OCCURRED_AT`，並核對 `RECORDED_AT` 與捕捉時點。
- 唯一實機結果仍為 5C-5 的兩個 View 各兩次零列查詢。5D 非零列 JDBC 未執行，Execution／Event 的即時筆數、值、聯結保留、狀態、時間、版本與 ACTUAL 占用均未有實機證據。 [核准 View 定義及零列結果](v2_1_stage06d5c5_test_view_deployment.md) · [5B Reader 與證據](v2_1_stage06d5b_execution_reader_wiring.md)

## 最小合成資料提案

以 `SYNTH-06D5D-R1` 作為隔離測試情境。重用既有狀態已完成與待做的 Task，避免新增 Session、Visit、Task、Offering。提案預計新增 2 筆 Execution、3 筆 Event，並在隔離副本修改 1 筆 Task 和 1 筆 Session。原清冊包含兩張空表及原 Task、Session 摘要，因此此情境使用獨立的可還原本機測試副本。現用 02F4C 基線、原 SQL、主鍵、資料摘要及驗收測試均保留；副本完成後由權責人還原基線並核對原清冊。

| 物件 | 變更及預期關聯 |
| --- | --- |
| Execution `904450101` | Task `904400701`、Offering `904400311`、attempt 1、`COMPLETED / LIVE`、列版 2，08:11–08:16（+08:00），結束與 Task 完成時間一致 |
| Execution `904450102` | Task `904400702`、Offering `904400313`、attempt 1、`IN_PROGRESS / LIVE`、列版 1，08:20 開始，實際結束為 NULL |
| Event `904450201`、`904450202` | 同一已完成 Execution 的 `TASK_COMPLETED`（08:16）、`STARTED`（08:11），均為 `V2`，刻意讓 ID 順序與發生時序不同 |
| Event `904450203` | 進行中 Execution 的 `STARTED / V2`（08:20），三筆事件均各自綁定正確 Task 與 Execution |
| Task `904400702` | `PENDING` → `IN_PROGRESS`，列版 0 → 1，保留 occurrence 1 與已核對的時窗 |
| Session `904400501` | `ROW_VERSION` 7 → 8、`STATE_REV` 9 → 10，保留日曆 2、Ruleset 及場次範圍 |

合成事件時間均為 2035-01-15。以明確注入的合成時鐘在 08:22 捕捉，為 `904450102` 提供綁定 Offering `904400313` 的獨立估計證據，觀測 08:22、預計結束 08:30、效期至 08:24，另帶來源、方法與版本。預期進行中形成一筆 `ACTUAL`，相對 08:00 epoch 為 `[1200,1800)` 秒，使用站點 `904400212` 的 1 單位容量並落在 ALLOW 時窗。已完成 attempt 僅提供 08:11–08:16 的歷史，兩項之間符合 BASE 結束至 FOLLOW 開始至少 60 秒的規則。這組資料只涵蓋 occurrence 1，重試與多 occurrence 仍由現有離線案例覆蓋。

### 待獨立核准的資料寫入 SQL

下列 SQL 是提案。本輪未執行。未來僅由核准的 `HEALTH_CHECK_TEST` Owner 在獨立還原副本執行。讀列前由資料責任人以副本建立紀錄證明來源僅有合成批次，再以原 02F4C 清冊確認副本筆數、雜湊與測試 Schema。確認 DDL、觸發器與外鍵符合基準、該範圍無其他寫入，再使用獨立且停用 auto-commit 的工作階段。成功後核對新增與更新的筆數、時序和聯結，再依獨立寫入核准提交以供 Reader 取得。失敗則維持未提交，先查明狀態。 [02F4C Owner 驗證 SQL](../phase-02b/health-check-test/synthetic-scheduling/03_verify_owner.sql) · [測試表定義](../phase-02b/health-check-test/V2000_001_tables.sql) · [外鍵](../phase-02b/health-check-test/V2000_004_foreign_keys.sql)

```sql
DECLARE
  t_start CONSTANT TIMESTAMP WITH TIME ZONE :=
    TO_TIMESTAMP_TZ('2035-01-15 08:11:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
  t_end CONSTANT TIMESTAMP WITH TIME ZONE :=
    TO_TIMESTAMP_TZ('2035-01-15 08:16:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
  t_live CONSTANT TIMESTAMP WITH TIME ZONE :=
    TO_TIMESTAMP_TZ('2035-01-15 08:20:00 +08:00','YYYY-MM-DD HH24:MI:SS TZH:TZM');
  actor CONSTANT VARCHAR2(32) := 'SYNTH-06D5D-R1';
  n NUMBER;

  PROCEDURE add_event(
    event_id NUMBER, task_id NUMBER, execution_id NUMBER,
    event_kind VARCHAR2, event_at TIMESTAMP WITH TIME ZONE,
    event_key VARCHAR2, payload VARCHAR2
  ) IS
  BEGIN
    INSERT INTO HEALTH_CHECK_TEST.HC_EXEC_EVENT
      (EVENT_ID, TASK_ID, EXECUTION_ID, EVENT_TYPE, OCCURRED_AT, RECORDED_AT,
       SOURCE_KIND, ACTOR_REF, REQUEST_KEY, PAYLOAD_HASH, DETAIL_JSON)
    SELECT event_id, task_id, execution_id, event_kind, event_at, event_at,
           'V2', actor, event_key, RAWTOHEX(STANDARD_HASH(payload,'SHA256')), TO_CLOB(payload)
    FROM DUAL;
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
    AND STATUS = 'PENDING' AND SOURCE_KIND = 'LIVE' AND ROW_VERSION = 0 AND COMPLETED_AT IS NULL;
  IF SQL%ROWCOUNT <> 1 THEN RAISE_APPLICATION_ERROR(-20554,'Unexpected Task baseline'); END IF;

  INSERT INTO HEALTH_CHECK_TEST.HC_EXECUTION
    (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID, OFFERING_ID,
     ATTEMPT_NO, STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, CREATED_AT, CREATED_BY, UPDATED_AT, ROW_VERSION)
  VALUES (904450101, 904400701, 904400601, 904400501, 904400101, 904400301, 904400311,
          1, 'COMPLETED', t_start, t_end, 'LIVE', t_start, actor, t_end, 2);

  INSERT INTO HEALTH_CHECK_TEST.HC_EXECUTION
    (EXECUTION_ID, TASK_ID, VISIT_ID, SESSION_ID, RULESET_ID, EXAM_DEF_ID, OFFERING_ID,
     ATTEMPT_NO, STATUS, STARTED_AT, ENDED_AT, SOURCE_KIND, CREATED_AT, CREATED_BY, UPDATED_AT, ROW_VERSION)
  VALUES (904450102, 904400702, 904400601, 904400501, 904400101, 904400302, 904400313,
          1, 'IN_PROGRESS', t_live, NULL, 'LIVE', t_live, actor, t_live, 1);

  add_event(904450201,904400701,904450101,'TASK_COMPLETED',t_end,'SYN-06D5D-201',
            '{"fixture":"SYNTH-06D5D-R1","eventId":904450201,"type":"TASK_COMPLETED"}');
  add_event(904450202,904400701,904450101,'STARTED',t_start,'SYN-06D5D-202',
            '{"fixture":"SYNTH-06D5D-R1","eventId":904450202,"type":"STARTED"}');
  add_event(904450203,904400702,904450102,'STARTED',t_live,'SYN-06D5D-203',
            '{"fixture":"SYNTH-06D5D-R1","eventId":904450203,"type":"STARTED"}');
EXCEPTION
  WHEN OTHERS THEN
    ROLLBACK TO stage06d5d_seed;
    RAISE;
END;
/
```

## 拒絕與離線回歸

本輪使用 Maven 離線模式執行四組指定測試。89 項通過，失敗、錯誤、跳過各 0。原先的 Surefire 啟動未產出測試結果，改用既有 Mockito agent 並停用 manifest-only classpath 後，重跑取得下列結果。指定測試未使用 Oracle 連線。

| 離線測試 | 通過 | 核對範圍 |
| --- | ---: | --- |
| `OracleExecutionSnapshotServiceTest` | 28 | 缺來源回 `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING`，缺事件回 `EXECUTION_HISTORY_MISSING`，版本異動回 `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`，拒絕正式 Schema，合成整合為 `SYNTHETIC / NOT_PUBLISHED` |
| `OracleExecutionObservationIntegrationTest` | 24 | 開始／結束事件不完整時安全拒絕，估計、來源失效及 ACTUAL 容量約束 |
| `OfflineOracleSnapshotIntegrationTest` | 33 | 授權、來源完整性、換版與撤銷，合成快照及不發布邊界 |
| `OracleSchedulingConfigurationTest` | 4 | 測試與正式 Profile 衝突、Schema 錯配時拒絕。測試 Reader 的設定路徑仍只有 Repository |

另以 Node.js 24.11.0 執行既有 `prepare.mjs`，62 筆、22 張有資料的表、28 份表摘要、三種 scope 各 12 個 Repository 查詢，以及匯入／清除回滾與產物重現均通過。另以固定 fixture 離線核對提案的兩筆 attempt 外鍵與時間、三筆事件綁定及發生時序。5D 的 Oracle PL/SQL 與非零列 JDBC 仍待實機驗證。

## Stage 06D-2 剩餘阻礙與下一階段

1. 先取得獨立的副本資料寫入核准與本輪範圍明確的 JDBC 唯讀核准。由資料責任人確認原批次及新增資料均為合成，核對批次來源摘要、表筆數／雜湊、場次與合成別名。只在核准的 MAIN 場次、Ruleset 與 Visit 範圍讀取。寫入核准與 `HC_SCHED_TEST_RO` 的讀取核准分開。
2. 以 `scheduler-oracle-test` 建立 opt-in 實機驗收，透過既有 5B Reader 在同一唯讀交易比對 2 attempts／3 events、scope、Offering、attempt／occurrence、實際起訖、來源、列版和事件 digest。依固定合成時鐘與權威估計驗證一筆 ACTUAL、完成歷史、非發布狀態及缺件、變版和撤銷拒絕。輸出合成範圍、筆數、診斷和摘要，實機缺件由既有診斷回報。
3. 實機資料與快照取得後，仍須接上 06D-2 所缺的需求／逐次選做核定、預計結束、觀測效期、正式政策、基準計畫與人工鎖，並核對完整八類證據、11 項版本、查前查後的 scope／證據效期／撤銷世代及共同讀視圖。Oracle `ROW_VERSION` 只證明列版，事件摘要及權威的資料完整性、來源版次、依賴與撤銷仍要各自驗證。 [06D-2 來源缺口](v2_1_stage06d2_oracle_test_integration.md) · [5B 版本與證據](v2_1_stage06d5b_execution_reader_wiring.md)

本輪未修改 Oracle、執行 DML、Migration 或授權，亦未啟用正式 Solver 或發布排程。Stage 06D-5D 停止等待人工審核。
