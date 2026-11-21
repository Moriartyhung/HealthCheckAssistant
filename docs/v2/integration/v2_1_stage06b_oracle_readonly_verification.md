# V2.1 Stage 06B｜Oracle 正式環境唯讀核對

**`STAGE_06B_BLOCKED`**。文件盤點、SQL 文字預檢及離線回歸已完成。未找到本次核准的正式專用 Reader 連線與 DBA 授權證據，因此未對 Oracle 執行 SQL。歷史上的正式 owner 觀察與測試 Reader 驗收均保留各自的證據範圍。

| 標記 | 本報告採用的判斷 |
| --- | --- |
| `VERIFIED` | 本階段以核准連線直接在正式 Oracle 查證，並有可追溯證據。本輪沒有此類項目。 |
| `DOCUMENTED_ONLY` | 有 DDL、版本庫程式、部署文件或歷史紀錄支持，尚未比對本次正式實機。 |
| `UNVERIFIED` | 未取得足以判定的證據，例如是否存在正式讀取帳號、資料覆蓋率或觀測是否可信。 |
| `BLOCKED` | 指定的實機步驟因本次授權或連線條件不足而未執行。 |

## 1. Git 與執行環境

- 核對日期為 2026-11-21（Asia/Taipei）。工作目錄為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支為 `review/v2.1-scheduler-demo`。盤點前 HEAD 為 `f4ed85935d5b9e2937053c4ce0510fcf3cdc11cd`，祖先檢查 exit 0，工作樹乾淨。
- 基準提交保留 Stage 05 的合成契約及 06A-2 驗收。核對既有 Java 完整回歸證據為 1,089 通過、0 失敗、1 跳過。本階段另外重跑 Java 定向回歸及 Python Stage 05 離線套件，結果見第 6 節。 [Stage 05 驗收](v2_1_stage05_dynamic_rescheduling_acceptance.md) · [06A-2 驗收](v2_1_stage06a_offline_snapshot_validation.md)
- 本機可辨識 SQL*Plus、SQLcl 與 TNS 探測工具。僅以工具名稱及環境變數名稱檢查可用性，未取得 `SCHEDULER_ORACLE_*` 或其他已核准的正式 Reader 設定。既有連線手冊提供測試 Reader 的設定流程，正式部署包記錄的是 owner 建置流程。未使用 owner、應用帳號、測試帳號或其他連線替代正式 Reader。 [連線設定](scheduler_v02_oracle_connection_setup.md) · [正式部署入口說明](../phase-02b/production/README.md)

## 2. 正式 Oracle 部署與結構差異矩陣

2026-11-17 歷史紀錄由使用者透過 owner 在 Oracle 19c 觀察 22 張 `HC_*` 表，並完成唯讀交易及 rollback。該次觀察未提供本階段所需的逐欄、約束、索引、權限與資料覆蓋證據。正式包為人工部署的 `V2000_001`～`006`。靜態比對忽略註解與 include 後，六份正式 SQL 的定義與上層候選一致。 [歷史盤點](../../database/DATABASE_DEV_LOG.md) · [正式 DDL](../phase-02b/production/V2000_001_tables.sql) · [部署來源對照](../phase-02b/production/03-source-hashes-and-validation.md)

| 核對面向 | 文件基準 | 正式差異判定及待取證 |
| --- | --- | --- |
| Schema 與表集合 | `DOCUMENTED_ONLY`。owner 為 `HEALTH_CHECK`，DDL 22 張 HC 表。 | `BLOCKED`。核對目標 DB／PDB、owner 存在、完整表清單與額外／缺少的表。Reader 看不到物件時，由 DBA 區分不可見與不存在。 |
| 欄位、型別、NULL、預設值 | `DOCUMENTED_ONLY`。228 個具名 NOT NULL，DDL 含 `NUMBER(p,s)`、BYTE／CHAR 字元長度、`TIMESTAMP(6) WITH TIME ZONE`、CLOB 與 UTC 虛擬欄位。 | `BLOCKED`。按表與欄逐筆比對順序、型別、精度、字元語意、NULL、預設與虛擬欄位，記錄所有差異。 |
| PK／UNIQUE／FK／CHECK | `DOCUMENTED_ONLY`。22 PK、37 UNIQUE、46 FK、193 條獨立 CHECK。Oracle 字典中具名 NOT NULL 也可能歸入 C 類，應另分類。 | `BLOCKED`。核對欄位順序、FK 的 owner／父欄與刪除規則、CHECK 完整運算式、啟用／驗證／可延遲狀態。 |
| 索引及序號 | `DOCUMENTED_ONLY`。43 個顯式索引，20 個序號。 | `BLOCKED`。另辨識 PK／UNIQUE 或 LOB 生成索引；核對唯一性、欄位順序、函數運算式及有效狀態，序號核對定義。 |
| 版本欄位與外鍵 | `DOCUMENTED_ONLY`。場次、日曆、Ruleset、Visit、Task、Execution 有版本欄位；場次的 active calendar 有同場次、同 Ruleset 的複合 FK。 | `BLOCKED`。比對版本欄位與約束；版本變更是否由所有寫入來源一致推進仍為 `UNVERIFIED`。 |
| 部署、資料匯入與計畫表 | `DOCUMENTED_ONLY`。正式入口手動執行六段 DDL；`HC_MIG_BATCH` 是資料轉換批次結構。V2.0 排除 `HC_PLAN_RUN`、`HC_PLAN_CANDIDATE`、`HC_PLAN_TASK` 與 `ACTIVE_PLAN_RUN_ID`。 | `UNVERIFIED`。需 DBA 提供實際 change ref、執行副本摘要、各段輸出及 post-check，並核對同一 DB／PDB。資料匯入批次需另行核對。 |

現有 `02_validate_PRODUCTION_readonly.sql` 是初始空 V2 Schema 的驗收入口，含部署核准及空庫假設。第 7 節準備了適用於未知是否已填資料的查核方式。 [既有空庫驗收入口](../phase-02b/production/02_validate_PRODUCTION_readonly.sql) · [正式驗收適用範圍](../phase-02b/production/README.md)

## 3. Reader 權限矩陣

| 項目 | 現有依據 | 正式證據狀態與最小需求 |
| --- | --- | --- |
| 獨立帳號 | 設定要求獨立的排程 DataSource 與 Oracle Thin URL，schema 由 profile 白名單決定。 | `UNVERIFIED`。DBA 確認專用正式 Reader、指定 service 與登入方式，具 `CREATE SESSION`。不以 owner 或管理帳號作為應用 Reader。 |
| 正式 Reader 必要物件 | Reader SQL 與測試版逐表 `READ` 腳本靜態比對為同一組 **14 表**，見下列清單。 | `BLOCKED`。由 DBA 核定正式 `HEALTH_CHECK` 逐表 `READ`。只有確有需要且經 DBA 核准時才採逐表 `SELECT`，並另確認鎖定及存取邊界。 |
| Execution／Execution Event | V2.0 DDL 有兩張表，現有 Reader 關係與測試 Reader grant 無這兩張。 | `BLOCKED`。若 DBA 核准 Stage 06B 檢查，可由 DBA 輸出 metadata 與隱私安全彙總；後續 Adapter 若確需讀取，再獨立審核這兩張表的逐表 `READ`。 |
| 寫入與越權 | 歷史 `HC_SCHED_TEST_RO` 驗收過測試表 READ，正式 Schema 零列探測遭拒。 | `UNVERIFIED`。DBA 應核對直接、PUBLIC、巢狀與可啟用角色的有效權限、欄級授權與可轉授。排除不必要的 DML、DDL、ANY 系統權限、跨環境物件權限及可代寫的程序入口。以字典查核代替試寫。 |
| Profile 與授權 | `scheduler-oracle-test` 僅接受 `HEALTH_CHECK_TEST`，`scheduler-oracle-production` 僅接受 `HEALTH_CHECK`。衝突 profile 在離線測試遭拒絕。應用正式 scope 仍預設拒絕。 | Profile 行為為 `DOCUMENTED_ONLY` 加離線測試；正式資料庫層隔離為 `BLOCKED`。由 DBA 比對有效授權，分別用已核准的兩個帳號執行零列隔離探測。 |

現行 14 表為 `HC_SESSION`、`HC_RULESET`、`HC_CAL_REV`、`HC_VISIT`、`HC_VISIT_EXAM`、`HC_VISIT_EVENT`、`HC_CHECKPOINT`、`HC_LOCATION`、`HC_EXAM_DEF`、`HC_OFFERING`、`HC_CP_WINDOW`、`HC_OFFER_WINDOW`、`HC_TRAVEL_TIME`、`HC_EXAM_RULE`。Reader 使用 `HC_VISIT.PATIENT_ID` 在庫內限制已授權範圍，應用收到合規結果時以不透明 alias 代替識別欄位。資料庫物件授權與應用的逐場次／受檢者授權都需要獨立驗證。 [測試版逐表授權](../phase-02b/health-check-test/scheduler-readiness/03_grant_reader.sql) · [Oracle Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java)

## 4. 排程資料來源可用性矩陣

下列所有欄位與 Reader 查詢均以版本庫為 `DOCUMENTED_ONLY`；實際物件／欄位與權限探測為 `BLOCKED`；正式資料完整性一律為 `UNVERIFIED`。表可讀也須取得核定的範圍與完整性聲明。

| 資料類別 | DDL 欄位與版本／來源 | 現行 Reader | 尚須查證的完整性／正式缺口 |
| --- | --- | --- | --- |
| `HC_SESSION` | `SESSION_ID`、`RULESET_ID`、起訖、時區、狀態、`ACTIVE_CAL_REV`、`STATE_REV`、`ROW_VERSION`。 | 查詢 | 場次適格、起訖可轉精確整秒及 active 日曆同場次。所有相關變更是否推進狀態版。 |
| `HC_VISIT` | `VISIT_ID`、場次、Ruleset、occurrence、流程／狀態、到場順序、報到／放行／截止、mobility、`ROW_VERSION`。 | 依授權範圍查詢 | 報到、時間與狀態一致性，正式 scope、alias、撤銷及完整人員範圍。 |
| `HC_VISIT_EXAM` | `TASK_ID`、Visit／Exam／occurrence、variant、required、狀態、時限、完成時刻、`SOURCE_KIND`、`ROW_VERSION`。 | 經 Visit 範圍查詢 | 核定需求逐次對應、選做佐證、已選範圍與執行事實一致性。 |
| `HC_EXECUTION` | `EXECUTION_ID`、Task／Visit、Offering、attempt、狀態、排隊／起訖時刻、`SOURCE_KIND`、`ROW_VERSION`。 | 未納入 | 每筆執行中 Task 有唯一可信 attempt、有效 Offering 與開始時刻，另須預計結束及效期。 |
| `HC_EXEC_EVENT` | Event／Task／Execution 識別、事件型別、發生／記錄時點、`SOURCE_KIND`、`REQUEST_KEY`、`PAYLOAD_HASH`。 | 未納入 | 事件集合完整性、狀態對應、更正／撤銷及修訂水位。記錄鍵和摘要各自可供追溯，仍缺事件集合版本。 |
| `HC_CHECKPOINT` | 站點 ID、Ruleset、位置 ID、`SOURCE_REF`。 | 查詢 | 每個啟用站點有可用位置與確認過的站點目錄。 |
| `HC_OFFERING` | Offering、Ruleset、Exam、站點、`DURATION_SEC`、`RESOURCE_DEMAND`、`SOURCE_REF`。 | 查詢 | 核定時長與容量單位，缺值、共享或獨立容量限制的佐證。 |
| `HC_CP_WINDOW` | Session／Ruleset／`CAL_REV`、站點、起訖、`CAPACITY`、`SOURCE_REF`。 | 依 active 日曆查詢 | 適用範圍內的缺口、重疊及關站證據，容量變動時間與固定占用衝突政策。 |
| `HC_OFFER_WINDOW` | Session／Ruleset／`CAL_REV`、Offering、`WINDOW_KIND`、起訖、`SOURCE_REF`。 | 依 active 日曆查詢 | ALLOW／BLOCK 裁切後是否涵蓋必要服務，空集合及時窗完整性證據。 |
| `HC_TRAVEL_TIME` | Ruleset、有方向的起迄位置、mobility、`RECORD_KIND`、`MIN_SEC`／`MAX_SEC`、`SOURCE_REF`。 | 只查 EDGE | 各首站及轉站必要有向路徑與取值政策。同位置 EDGE 受 DDL 限制，須另核定正式處置。 |
| `HC_RULESET` | `VERSION_CODE`、狀態、核定時刻、`SOURCE_REF`／`SOURCE_HASH`、`ROW_VERSION`。 | 要求 `APPROVED` | 適用與核定有效範圍、撤銷證據，及與獨立動態政策版次的關聯。 |
| `HC_EXAM_RULE` | Ruleset、規則類別／variant、前後 Exam、錨點、lag、強度、權重、`SOURCE_REF`。 | 查詢 | 規則展開至已選 Task occurrence 的一致性和例外處置，FIRST／LAST 與 HARD 錨點證據。 |
| `HC_VISIT_EVENT` | Event／Visit、Ruleset、發生時間、位置、`SCOPE_GENERATION`、`REQUEST_KEY`、`PAYLOAD_HASH`、`SOURCE_REF`。 | 只查 ARRIVED／LOCATION_OBSERVED | 發生與取得時點、來源角色、觀測效期、撤銷及可出發狀態；進食／空腹事件目前未投影。 |
| `HC_CAL_REV`、`HC_LOCATION`、`HC_EXAM_DEF` | 日曆版、`PUBLISHED_AT`、`CONTENT_HASH`、`ROW_VERSION`；位置及檢查定義依 Ruleset。 | 查詢 | 核定的 active 日曆內容、站點位置與 Exam 定義涵蓋率，且全數對應同版 Ruleset。 |

## 5. 版本與快照一致性

- **結構與交易為 `DOCUMENTED_ONLY`。** Repository 比對 Ruleset ID、場次 `ROW_VERSION`／`STATE_REV`、`ACTIVE_CAL_REV`、日曆與 Ruleset 的 `ROW_VERSION`，要求 `APPROVED` 和 `PUBLISHED`。Spring 設定 `REQUIRES_NEW` 並啟用強制唯讀，對應 Oracle `SET TRANSACTION READ ONLY`，且在交易前後比對 scope。02F4C 的同一交易多表快照由測試 Schema 的歷史並行案例佐證。 [02F4C 快照驗收](../phase-02f/24_phase02f4c_oracle_closeout.md)
- **正式同一交易測試為 `BLOCKED`。** 待核准後以同一專用 Reader、單一唯讀交易核對版本標頭及跨表彙總，結束後 rollback。自然營運變更的證據如有需要，由 DBA 以獨立唯讀觀察取得。
- **完整可信版本鏈為 `UNVERIFIED`。** Stage 05 `revisionVector` 涵蓋基準、場次、Ruleset、日曆、需求、執行、觀測、鎖、動線、政策及 scope。Oracle 版次、事件摘要與一次交易無法證明外部來源的版本、完整性、效期和撤銷已綁定。 [Stage 05 契約](v2_1_stage05a_dynamic_rescheduling_contract.md)

## 6. 實際執行的離線驗證

| 驗證 | 結果 |
| --- | --- |
| Java 定向回歸 | 94 通過、0 失敗、0 錯誤、0 跳過。涵蓋 profile／schema、Reader、投影、權限與撤權、Formal Assembler、動態求解與版本拒絕、Demo 安全。 |
| Python Stage 05 離線回歸 | 10 通過、0 失敗、0 跳過；動態 Fixture generator `--check` 一致。 |
| DDL 文字比對 | 六份正式與候選定義相符；計數及最小 14 表清單見第 2、3 節。初次 FK 計數的單行模式漏掉分行定義，改計 `FOREIGN KEY (` 定義行並確認 46 項。待執行 SQL 的文字預檢涵蓋 4 個唯讀區塊、43 條語句及 16 組零列欄位探測，零列投影欄位均與 DDL 相符。 |
| 正式 Oracle SQL | 0 次。測試未啟用 Oracle IT 或正式 profile。 |

```powershell
git branch --show-current
git rev-parse HEAD
git merge-base --is-ancestor f4ed85935d5b9e2937053c4ce0510fcf3cdc11cd HEAD
git --no-optional-locks status --porcelain
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
& $mvn -o -f backend/pom.xml "-Dscheduler.dynamic.python=$py" "-Dscheduler.strategy.python=$py" "-Dscheduler.cpsat.python=$py" "-Dscheduler.cpsat.prototype=$proto" "-Dscheduler.test.python=$stub" '-Dtest=OracleSchedulingConfigurationTest,OracleSchedulingReadRepositoryTest,OracleDynamicProjectionTest,OracleSchedulingFixtureTest,FormalSnapshotAssemblerTest,DynamicReplanIntegrationTest,SchedulerDemoSecurityTest' test
& $py -B -m unittest discover -s scheduler-offline
& $py -B scheduler-offline/generate_dynamic_demo_fixtures.py --check
rg -n '^\s*FOREIGN KEY\s*\(' docs/v2/phase-02b/production/V2000_004_foreign_keys.sql --count
git diff --check
```

## 7. DBA 待執行的唯讀 SQL 預檢

下列 SQL 已作文字檢查，**尚未送入 Oracle**。在已核准的全新連線分段執行。先核對環境與身分；不符即停止。僅保留結構、權限、診斷及已核准的彙總結果。若 Reader 的字典可見性不足，由 DBA 使用現有權限出具證據。

### 7.1 身分與字典

```sql
SET TRANSACTION READ ONLY;

SELECT SYS_CONTEXT('USERENV','DB_UNIQUE_NAME') AS db_unique_name,
       SYS_CONTEXT('USERENV','CON_NAME') AS con_name,
       SYS_CONTEXT('USERENV','SERVICE_NAME') AS service_name,
       SYS_CONTEXT('USERENV','SESSION_USER') AS session_user,
       SYS_CONTEXT('USERENV','CURRENT_SCHEMA') AS current_schema,
       SYS_CONTEXT('USERENV','ISDBA') AS is_dba,
       SYS_CONTEXT('USERENV','PROXY_USER') AS proxy_user
FROM dual;

SELECT username FROM all_users WHERE username = 'HEALTH_CHECK';
SELECT COUNT(*) AS visible_hc_table_count FROM all_tables
WHERE owner = 'HEALTH_CHECK' AND SUBSTR(table_name, 1, 3) = 'HC_';
SELECT table_name FROM all_tables
WHERE owner = 'HEALTH_CHECK' AND SUBSTR(table_name, 1, 3) = 'HC_'
ORDER BY table_name;
SELECT table_name, column_id, column_name, data_type, data_length,
       data_precision, data_scale, char_length, char_used, nullable,
       virtual_column, data_default
FROM all_tab_cols
WHERE owner = 'HEALTH_CHECK' AND hidden_column = 'NO'
  AND SUBSTR(table_name, 1, 3) = 'HC_';

SELECT table_name, constraint_name, constraint_type, status, validated,
       deferrable, deferred, r_owner, r_constraint_name, delete_rule,
       index_owner, index_name, search_condition
FROM all_constraints
WHERE owner = 'HEALTH_CHECK' AND SUBSTR(table_name, 1, 3) = 'HC_';
SELECT table_name, constraint_name, position, column_name
FROM all_cons_columns
WHERE owner = 'HEALTH_CHECK' AND SUBSTR(table_name, 1, 3) = 'HC_'
ORDER BY table_name, constraint_name, position;

SELECT index_name, table_name, index_type, uniqueness, status, funcidx_status
FROM all_indexes
WHERE table_owner = 'HEALTH_CHECK' AND SUBSTR(table_name, 1, 3) = 'HC_';
SELECT index_name, table_name, column_position, column_name, descend
FROM all_ind_columns
WHERE table_owner = 'HEALTH_CHECK' AND SUBSTR(table_name, 1, 3) = 'HC_';
SELECT index_name, table_name, column_position, column_expression
FROM all_ind_expressions
WHERE table_owner = 'HEALTH_CHECK' AND SUBSTR(table_name, 1, 3) = 'HC_';
SELECT sequence_name, min_value, max_value, increment_by, cycle_flag, order_flag, cache_size
FROM all_sequences
WHERE sequence_owner = 'HEALTH_CHECK' AND SUBSTR(sequence_name, 1, 3) = 'HC_';

ROLLBACK;
```

以能保留 LONG 完整內容的客戶端核對 CHECK、預設與函數索引運算式。必要時由 DBA 補齊 FK 參照的鍵欄位與不可見的物件，交叉比對部署執行紀錄。 [Oracle 19c ALL_TAB_COLS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_TAB_COLS.html) · [ALL_CONSTRAINTS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_CONSTRAINTS.html) · [ALL_IND_EXPRESSIONS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_IND_EXPRESSIONS.html)

### 7.2 權限與零列探測

在核准的 Reader 上以新唯讀交易檢查有效系統權限與目前啟用的角色；DBA 另用既有管理連線核對 `DBA_ROLE_PRIVS`、`DBA_SYS_PRIVS`、`DBA_TAB_PRIVS`、`DBA_COL_PRIVS`，遞迴檢查可啟用角色、PUBLIC、其他 Schema 及不必要的可執行物件。下列零列探測逐條記錄結果；測試 Schema 的探測如意外成功，應視為隔離異常。Execution／Execution Event 在目前排程帳號的探測結果只能代表對該帳號的可見性；兩表的結構與彙總由已獲核准的 DBA 範圍查證。 [Oracle 19c ALL_TAB_PRIVS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_TAB_PRIVS.html) · [ALL_COL_PRIVS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_COL_PRIVS.html)

```sql
SET TRANSACTION READ ONLY;
SELECT privilege FROM session_privs ORDER BY privilege;
SELECT role FROM session_roles ORDER BY role;
SELECT table_schema, table_name, grantee, privilege, grantable
FROM all_tab_privs
WHERE grantee IN (SYS_CONTEXT('USERENV','SESSION_USER'), 'PUBLIC')
   OR grantee IN (SELECT role FROM session_roles);
SELECT table_schema, table_name, column_name, grantee, privilege, grantable
FROM all_col_privs
WHERE grantee IN (SYS_CONTEXT('USERENV','SESSION_USER'), 'PUBLIC')
   OR grantee IN (SELECT role FROM session_roles);

SELECT session_id, ruleset_id, starts_at, ends_at, timezone_region, active_cal_rev, state_rev, row_version
FROM HEALTH_CHECK.HC_SESSION WHERE 1=0;
SELECT ruleset_id, version_code, status, source_ref, source_hash, approved_at, row_version FROM HEALTH_CHECK.HC_RULESET WHERE 1=0;
SELECT session_id, cal_rev, ruleset_id, status, published_at, content_hash, row_version FROM HEALTH_CHECK.HC_CAL_REV WHERE 1=0;
SELECT visit_id, session_id, ruleset_id, occurrence_no, status, arrival_seq, checked_in_at, release_at, due_at, row_version
FROM HEALTH_CHECK.HC_VISIT WHERE 1=0 AND patient_id IS NOT NULL;
SELECT task_id, visit_id, session_id, ruleset_id, exam_def_id, occurrence_no, required, status, completed_at, row_version
FROM HEALTH_CHECK.HC_VISIT_EXAM WHERE 1=0;
SELECT visit_event_id, visit_id, event_type, occurred_at, location_id, scope_generation, payload_hash, source_ref
FROM HEALTH_CHECK.HC_VISIT_EVENT WHERE 1=0;
SELECT checkpoint_id, ruleset_id, location_id, source_ref FROM HEALTH_CHECK.HC_CHECKPOINT WHERE 1=0;
SELECT location_id, ruleset_id, location_code FROM HEALTH_CHECK.HC_LOCATION WHERE 1=0;
SELECT exam_def_id, ruleset_id, flow_role, fasting_mode FROM HEALTH_CHECK.HC_EXAM_DEF WHERE 1=0;
SELECT offering_id, exam_def_id, checkpoint_id, duration_sec, resource_demand, source_ref FROM HEALTH_CHECK.HC_OFFERING WHERE 1=0;
SELECT session_id, cal_rev, ruleset_id, checkpoint_id, opens_at, closes_at, capacity FROM HEALTH_CHECK.HC_CP_WINDOW WHERE 1=0;
SELECT session_id, cal_rev, ruleset_id, offering_id, window_kind, opens_at, closes_at FROM HEALTH_CHECK.HC_OFFER_WINDOW WHERE 1=0;
SELECT from_location_id, to_location_id, mobility_profile, record_kind, min_sec, max_sec FROM HEALTH_CHECK.HC_TRAVEL_TIME WHERE 1=0;
SELECT rule_type, applies_variant, from_exam_id, to_exam_id, from_anchor, to_anchor, min_lag_sec, max_lag_sec, strength
FROM HEALTH_CHECK.HC_EXAM_RULE WHERE 1=0;
ROLLBACK;
```

以獨立連線執行跨環境零列探測。正式 Reader 對 `HEALTH_CHECK_TEST.HC_SESSION`、測試 Reader 對 `HEALTH_CHECK.HC_SESSION`，預期不可見或被拒；核對 DBA 字典以排除測試物件本身未部署的可能。兩個探測各用 `SELECT 1 FROM <對側限定表> WHERE 1=0`。原始錯誤以不含憑證與資料明細的方式保存。

若 DBA 核准額外兩表的結構探測，在該核准連線執行以下零列查詢。

```sql
SET TRANSACTION READ ONLY;
SELECT execution_id, task_id, session_id, visit_id, offering_id, attempt_no, status,
       queued_at, started_at, ended_at, source_kind, row_version
FROM HEALTH_CHECK.HC_EXECUTION WHERE 1=0;
SELECT event_id, task_id, execution_id, event_type, occurred_at, recorded_at,
       source_kind, request_key, payload_hash
FROM HEALTH_CHECK.HC_EXEC_EVENT WHERE 1=0;
ROLLBACK;
```

### 7.3 來源完整性及快照

以下是核准單場次的彙總範例。`:approved_session` 僅以已核准場次作本機 bind，依 DBA 設定的隱私下限提供彙總，避免列出小樣本或範圍外資料。第 4 節列出的其他檢查按同一方式執行。Oracle 唯讀交易只覆蓋同一次資料庫讀取。

```sql
SET TRANSACTION READ ONLY;

SELECT COUNT(*) AS scoped_sessions,
       COUNT(CASE WHEN s.starts_at IS NULL OR s.ends_at IS NULL THEN 1 END) AS missing_session_time,
       COUNT(CASE WHEN c.cal_rev IS NULL OR c.status <> 'PUBLISHED' THEN 1 END) AS missing_published_calendar,
       COUNT(CASE WHEN r.ruleset_id IS NULL OR r.status <> 'APPROVED' THEN 1 END) AS missing_approved_ruleset
FROM HEALTH_CHECK.HC_SESSION s
LEFT JOIN HEALTH_CHECK.HC_CAL_REV c ON c.session_id = s.session_id
  AND c.ruleset_id = s.ruleset_id AND c.cal_rev = s.active_cal_rev
LEFT JOIN HEALTH_CHECK.HC_RULESET r ON r.ruleset_id = s.ruleset_id
WHERE s.session_id = :approved_session;

SELECT COUNT(*) AS scoped_tasks,
       COUNT(CASE WHEN t.status = 'IN_PROGRESS' THEN 1 END) AS active_tasks,
       COUNT(CASE WHEN t.status = 'COMPLETED' AND t.completed_at IS NULL THEN 1 END) AS missing_completion
FROM HEALTH_CHECK.HC_VISIT_EXAM t
WHERE t.session_id = :approved_session;

-- DBA only, within the separately approved Execution scope.
SELECT COUNT(*) AS scoped_attempts,
       COUNT(CASE WHEN e.status = 'IN_PROGRESS'
         AND (e.started_at IS NULL OR e.offering_id IS NULL) THEN 1 END) AS missing_active_facts
FROM HEALTH_CHECK.HC_EXECUTION e
WHERE e.session_id = :approved_session;

SELECT s.state_rev, s.row_version AS session_row_version, s.active_cal_rev,
       c.row_version AS calendar_row_version, r.row_version AS ruleset_row_version
FROM HEALTH_CHECK.HC_SESSION s
JOIN HEALTH_CHECK.HC_RULESET r ON r.ruleset_id = s.ruleset_id
LEFT JOIN HEALTH_CHECK.HC_CAL_REV c ON c.session_id = s.session_id
  AND c.ruleset_id = s.ruleset_id AND c.cal_rev = s.active_cal_rev
WHERE s.session_id = :approved_session;

ROLLBACK;
```

## 8. 阻礙與 Stage 06C 進入條件

1. DBA 提供本次批准的正式唯讀執行方式、限定目標與範圍，及可核實的部署相符、權限和隔離證據。正式 Schema、grant、欄位、約束、索引及資料可用性的實機核對，目前皆未完成。
2. 正式來源責任人確認 scope 與 alias、需求／選做、觀測、Execution 預計結束、日曆／容量、動線與政策的核定、版本、完整性及撤銷。基準排程、人工鎖與其空集合的完備性須有可信來源。
3. 依核准範圍確認正式唯讀一致快照與跨來源版本契約，處理重大結構與權限差異，再由使用者決定是否進入 06C。本階段保留正式求解拒絕及合成 `NOT_PUBLISHED`。
