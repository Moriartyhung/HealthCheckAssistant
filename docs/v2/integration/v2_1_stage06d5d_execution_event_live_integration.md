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

### 寫入前最終審核與待核准 SQL

5D-1 本機日誌確認合成批次與兩筆 Task 來源關聯符合基準，指定範圍的基表及兩個 View 各為零列，候選主鍵、attempt／狀態及 request key 的衝突各為零。13 項受查約束皆為 `ENABLED / VALIDATED`，`X_EX_ACTIVE`、`X_EX_SUCCESS` 均為 `VALID / UNIQUE`。限定範圍實測與副本寫入前的全表空白檢查各有獨立證據。 [5D-1 實機查核](v2_1_stage06d5d1_synthetic_data_readiness.md)

| 目標 | 預期影響 | 審核條件 |
| --- | ---: | --- |
| `HC_SESSION` | UPDATE 1 | 鎖定精確場次與 Ruleset、`OPEN`、原列版 7／狀態版 9／日曆 2，只更新兩項版本及稽核時間 |
| `HC_VISIT_EXAM` | UPDATE 1 | FOLLOW Task 須屬指定 Visit、場次、Ruleset、Exam，處於 `PENDING`，occurrence 1、列版 0、原時窗且未完成。BASE Task 保持原 `COMPLETED` 及列版 3 |
| `HC_EXECUTION` | INSERT 2 | `F_EX_01` 五鍵綁 Task，`F_EX_02` 三鍵綁 Offering。兩筆使用不同主鍵與 Task，各自 attempt 1，符合 `U_EX_01` 和活動／成功唯一索引。兩筆 `QUEUED_AT` 留空。完成列有實際起訖，進行中列的實際結束留空 |
| `HC_EXEC_EVENT` | INSERT 3 | 每筆均以 `F_EE_01` 綁 Task 並依 `F_EE_02` 綁同 Task 的 Execution。三筆主鍵及 `U_EE_01` 組合均不同，來源 `V2`，固定實際發生／記錄時間，payload 有 SHA-256；明列 `CREATED_AT` 與 `CREATED_BY` |

固定占用契約要求 FOLLOW Task 和其唯一有效 attempt 均為 `IN_PROGRESS`，存在唯一 V2 `STARTED` 事件，`ENDED_AT` 保留 NULL。獨立估計綁同 attempt 和 Offering，08:22 觀測，08:30 預計結束，08:24 前有效，Execution proof 效期不得晚於估計效期。使用 08:22 的合成時鐘時，預期只產出 FOLLOW 的一筆 `ACTUAL [1200,1800)`。BASE 以同 attempt 的 V2 `STARTED` 和 `TASK_COMPLETED` 核對實際起訖，完成時間等於 Task 完成時間，僅留下歷史。SQL 本身只寫入資料庫事實，獨立估計與完整來源 proof 仍須由既有測試入口提供。 [Execution 狀態投影](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleExecutionProjection.java)

僅待獨立核准後由 `HEALTH_CHECK_TEST` Owner 在可還原的隔離副本執行。先以副本建立紀錄確認只有合成來源，依 02F4C 原清冊核對筆數及雜湊，並確認結構、約束、觸發器與其他寫入均符合隔離前置條件。在獨立工作階段停用 auto-commit。區塊共預期 7 筆影響，每次 DML 明確檢查一筆，最後核對全表筆數與兩個 View 的指定投影及事件綁定。區塊不含 `COMMIT`。 [02F4C Owner 驗證 SQL](../phase-02b/health-check-test/synthetic-scheduling/03_verify_owner.sql) · [測試表定義](../phase-02b/health-check-test/V2000_001_tables.sql) · [外鍵](../phase-02b/health-check-test/V2000_004_foreign_keys.sql)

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

**交易收尾。** 任何保護條件、約束、影響筆數或投影驗證失敗，區塊回到 `stage06d5d_seed` 並重新拋出錯誤。客戶端收到錯誤、執行中斷或後續人工核對不符時，以該獨立工作階段執行完整 `ROLLBACK`，並核對原 Session／Task 版本及兩張空表。成功返回後，Owner 在同一交易核對 Session 列版／狀態版為 8／10、FOLLOW Task 列版為 1、Event 稽核欄及 payload hash。取得批准的提交指令後才提交供另一條 Reader 連線查驗。提交結果不明時以新唯讀 Session 先查狀態，避免重跑。若已提交而後驗失敗，停止並依核准的副本還原方案恢復基線。

## 拒絕與離線回歸

本輪使用 Maven 離線模式執行四組指定測試。89 項通過，失敗、錯誤、跳過各 0。原先的 Surefire 啟動未產出測試結果，改用既有 Mockito agent 並停用 manifest-only classpath 後，重跑取得下列結果。指定測試未使用 Oracle 連線。

| 離線測試 | 通過 | 核對範圍 |
| --- | ---: | --- |
| `OracleExecutionSnapshotServiceTest` | 28 | 缺來源回 `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING`，缺事件回 `EXECUTION_HISTORY_MISSING`，版本異動回 `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`，拒絕正式 Schema，合成整合為 `SYNTHETIC / NOT_PUBLISHED` |
| `OracleExecutionObservationIntegrationTest` | 24 | 開始／結束事件不完整時安全拒絕，估計、來源失效及 ACTUAL 容量約束 |
| `OfflineOracleSnapshotIntegrationTest` | 33 | 授權、來源完整性、換版與撤銷，合成快照及不發布邊界 |
| `OracleSchedulingConfigurationTest` | 4 | 測試與正式 Profile 衝突、Schema 錯配時拒絕。測試 Reader 的設定路徑仍只有 Repository |

另以 Node.js 24.11.0 執行既有 `prepare.mjs`，62 筆、22 張有資料的表、28 份表摘要、三種 scope 各 12 個 Repository 查詢，以及匯入／清除回滾與產物重現均通過。另以固定 fixture 離線核對提案的兩筆 attempt 外鍵與時間、三筆事件綁定及發生時序。5D 的 Oracle PL/SQL 與非零列 JDBC 仍待實機驗證。

5D-1 最終審核以既有 V2.0 SQLite 記憶體模型套用修正提案的 DML 與筆數檢查，重現 7 筆影響、13 個相關鍵約束的資料關聯、兩個 View 的 2／3 列投影、Event 建立者與時間。成功情境 rollback 恢復原版本與兩張空表。另模擬 FOLLOW Task 版本漂移，條件更新命中 0 列並回滾先前的 Session 更新。Oracle PL/SQL 與獨立 Reader 非零列驗收仍須等寫入核准。

## Stage 06D-2 剩餘阻礙與下一階段

1. 先取得獨立的副本資料寫入核准與本輪範圍明確的 JDBC 唯讀核准。由資料責任人確認原批次及新增資料均為合成，核對批次來源摘要、表筆數／雜湊、場次與合成別名。只在核准的 MAIN 場次、Ruleset 與 Visit 範圍讀取。寫入核准與 `HC_SCHED_TEST_RO` 的讀取核准分開。
2. 以 `scheduler-oracle-test` 建立 opt-in 實機驗收，透過既有 5B Reader 在同一唯讀交易比對 2 attempts／3 events、scope、Offering、attempt／occurrence、實際起訖、來源、列版和事件 digest。依固定合成時鐘與權威估計驗證一筆 ACTUAL、完成歷史、非發布狀態及缺件、變版和撤銷拒絕。輸出合成範圍、筆數、診斷和摘要，實機缺件由既有診斷回報。
3. 實機資料與快照取得後，仍須接上 06D-2 所缺的需求／逐次選做核定、預計結束、觀測效期、正式政策、基準計畫與人工鎖，並核對完整八類證據、11 項版本、查前查後的 scope／證據效期／撤銷世代及共同讀視圖。Oracle `ROW_VERSION` 只證明列版，事件摘要及權威的資料完整性、來源版次、依賴與撤銷仍要各自驗證。 [06D-2 來源缺口](v2_1_stage06d2_oracle_test_integration.md) · [5B 版本與證據](v2_1_stage06d5b_execution_reader_wiring.md)

本輪未修改 Oracle、執行 DML、Migration 或授權，亦未啟用正式 Solver 或發布排程。Stage 06D-5D 停止等待人工審核。
