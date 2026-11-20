# HealthCheckAssistant 資料庫開發日誌

每次資料庫開發、部署、權限調整或實機驗收，請在本文末尾追加日期、環境、執行狀態、證據、結果與剩餘事項。後續更正以新條目記錄，保留歷史。帳密留在本機私有紀錄，日誌只記帳號用途與權限。

## 2026-10　Oracle Schema 與 Preparation Report

- **版本庫設計**。V1 Oracle 資料表包含病人、檢查分派及確認碼等資料。Phase 02B 分開保存 HEALTH_CHECK 正式候選 DDL 與 HEALTH_CHECK_TEST 測試 Migration，涵蓋表、鍵、約束、索引及序號。 [V1 Schema](../../database/health_check_schema.sql) · [正式候選 Migration](../v2/phase-02b/production/README.md) · [測試 Migration](../v2/phase-02b/health-check-test/README.md)
- **實際執行**。2026-10-23 人工 Oracle Preparation Report GET 回傳 HTTP 200。既有紀錄只確認可見內容，完整 JSON 尾端未核對。 [驗收紀錄](../v2/phase-02f/02_preparation_report_test_results.md)

## 2026-11　排程來源與存取隔離

- **本機／離線驗證**。F4-C 支援離線匯入合成需求。排程來源組裝與缺件驗證見 Git `dcaabcf`，唯讀 Repository 見 `5816158`。Repository 的 102 項歷史測試包含 Mock 驗證。Schema 隔離提交 `d1b124e` 的 108 項離線／Mock 測試及 Maven package 通過。這些測試未涵蓋真實 JDBC 查詢。
- **設定**。測試排程 profile 使用 HEALTH_CHECK_TEST，正式 profile 使用 HEALTH_CHECK。排程配置有獨立 DataSource，正式身分與 alias 授權目前預設拒絕。 [Oracle 就緒檢查](../v2/integration/scheduler_v02_oracle_readiness_check.md) · [連線設定](../v2/integration/scheduler_v02_oracle_connection_setup.md)

## 2026-11-17　人工唯讀盤點與測試部署草案

- **實際執行**。使用者以 HEALTH_CHECK 連線 ORCL，確認 Oracle Database 19c Enterprise Edition 19.3.0.0.0、容器及一般服務 orcl、目前 Schema HEALTH_CHECK。唯讀交易與 rollback 成功。在該帳號下可見 22 張 HC_ 表。這是物件數量證據，完整 Migration、個別欄位、約束、資料內容與部署版本仍待核對。
- **實際執行**。使用者以管理者連線唯讀查核 DBA_USERS 與表空間，確認 HEALTH_CHECK 為 OPEN，預設 USERS、暫存 TEMP。HEALTH_CHECK_TEST、HC_SCHED_TEST_RO 尚不存在。管理連線身份為 SYS AS SYSDBA，管理服務 SYS$USERS，DB_NAME 為 ORCL，DB_UNIQUE_NAME 與容器均為 orcl。USERS 為 ONLINE／PERMANENT，TEMP 為 ONLINE／TEMPORARY。
- **尚未執行**。測試草案規劃由管理者建立兩個測試帳號，再由測試 owner 建立空的 V1 外鍵依賴及 22 張 V2 表，不匯入真實病人資料。reader 授權及隔離驗證仍待完成。 [測試部署草案](../v2/phase-02b/health-check-test/scheduler-readiness/README.md)

| 帳號 | 用途與目前狀態 |
| --- | --- |
| HEALTH_CHECK | 原有 Oracle Schema owner，已人工確認可登入。目前紀錄未盤點所有 grants。 |
| HEALTH_CHECK_TEST | 規劃的測試 Schema owner。預計授予 CREATE SESSION、CREATE TABLE、CREATE SEQUENCE，並設 USERS 配額 100 MB。尚未建立。 |
| HC_SCHED_TEST_RO | 規劃的測試 reader。預計授予 CREATE SESSION 和排程查詢所需 14 張測試表的 READ，USERS 配額為 0。尚未建立。 |
| v2_test | 既有 V2 API 測試識別，現行環境配置待確認。Oracle 權限由資料庫帳號分開管理。 |

本次只新增日誌及專案外的本機帳密範本。未執行 Oracle 作業、Migration、建帳或授權。

## 2026-11-17　測試帳號建立與部署防護修正

- **實際執行**。使用者確認 HEALTH_CHECK、HEALTH_CHECK_TEST、HC_SCHED_TEST_RO 均為 OPEN。HEALTH_CHECK_TEST 已用 SQL Developer 登入，SESSION_USER 與 CURRENT_SCHEMA 均為 HEALTH_CHECK_TEST，ISDBA 為 FALSE。從 SID 改以 Service Name orcl 連線後，工作階段的 SERVICE_NAME 仍回報 SYS$USERS。
- **腳本修正**。階段 02 至 04 的服務白名單接受 ORCL 及 SYS$USERS。維持資料庫、容器、登入帳號、Schema、非 SYSDBA、最小權限與正式 Schema 隔離檢查。此次只靜態核對腳本。 [測試部署說明](../v2/phase-02b/health-check-test/scheduler-readiness/README.md)
- **尚未執行**。未部署測試表、未授予 14 項逐表 READ，未執行 reader 的實機隔離驗證。

## 2026-11-17　測試部署的 ORA-20403

- **實際結果**。階段 02 在共用防護的 ORA-20403 停止。使用者確認測試 owner 的 USER_TABLES 為 0。管理端按 HEALTH_CHECK 與測試帳號或 PUBLIC 篩查 DBA_TAB_PRIVS 為 0 筆。測試 owner 的 ALL_TAB_PRIVS 顯示 HEALTH_CHECK 對 PUBLIC 的 INHERIT PRIVILEGES，物件名稱也為 HEALTH_CHECK。使用者尚未提供 TYPE 或 GRANTABLE 的值。
- **原因與修正**。舊條件把所有符合 owner/受權者的授權一起算入。新條件僅排除對該 owner 本身的 USER 物件、由同名 owner 授予 PUBLIC、不可轉授的 INHERIT PRIVILEGES。其他物件、權限、受權者或欄位授權仍阻擋。測試 reader 對測試 owner 的同類預設 grant 採同一精確條件，14 項 READ 另限制為 TABLE。
- **風險**。INHERIT PRIVILEGES 涉及呼叫者權限程式碼。測試 owner 的共用防護新增 AUTHID CURRENT_USER 程式單元檢查。03 在授權前重用相同防護；01 與舊建帳草案的管理端檢查同步分類。管理盤點只增加欄位以便查證兩種檢視的差異。
- **尚未驗證**。本次只修改檔案與靜態檢查，未連線 Oracle，未執行 DDL、GRANT 或 REVOKE。測試表部署與逐表授權仍待原有帳號手動執行。 [Oracle 19c 權限繼承](https://docs.oracle.com/en/database/oracle/oracle-database/19/dbseg/controlling-invokers-rights-privileges-procedure-calls-and-view-access.html)

## 2026-11-17　六張空 V1 表完成，V2 續作

- **實際執行**。使用者回報階段 02 已建立 HEALTH_CHECK_TEST 的 PATIENT、CHECK_STATION、EXAM_ITEM、EXAM_PREREQUISITE、PATIENT_EXAM、CHECK_CONFIRMATION。之後巢狀引用載入與正式 owner 相符的防護，因核准條件不符出現 ORA-20000。先前成功的 DDL 可能已隱含提交。
- **已修正**。測試套件巢狀引用改用指定 phase-02b 根目錄下明確的 health-check-test 路徑。03 跟隨共用測試防護，04 無外部引用。歷史合成 V1 fixture 未隨版本庫提供，原入口改在任何 DDL 前停止。
- **待人工執行**。新續作入口先驗證六表空基線、欄位、約束與索引，且有其他物件便拒絕，再建立與驗證 V2。此次只修改檔案、靜態核對，未連線 Oracle。 [續作操作](../v2/phase-02b/health-check-test/scheduler-readiness/README.md)

## 2026-11-17　V2 物件已出現，改做部署驗收

- **實際結果**。使用者執行續作入口時收到 ORA-20630。該防護只允許六張空 V1 表及六個主鍵索引，現況已超出可續作的前置狀態。
- **人工盤點**。HEALTH_CHECK_TEST 的 USER_OBJECTS 顯示 28 TABLE（6 V1、22 V2）、111 INDEX、20 SEQUENCE、3 LOB，共 162 個物件。所提供的物件狀態均為 VALID。22 個 V2 表名與 Migration 表集合相符。表內容、欄位、約束與索引完整性仍待驗證。現有輸出不足以確認 V2 在哪一次執行時完成。
- **待人工執行**。以測試 owner 執行獨立唯讀驗收。核對 28 張空表、555 項約束、111 個索引、20 個序號、3 個 LOB 與隔離條件。完整通過後從 03 逐表授權接續。此次只調整腳本和日誌，未連線或修改 Oracle。 [部署驗收](../v2/phase-02b/health-check-test/scheduler-readiness/02_verify_existing_empty_deployment.sql)

## 2026-11-17　函數索引運算式驗收

- **實際結果**。唯讀部署驗收到 X_ED_ROLE 時回報 ORA-20112。使用者提供的 USER_IND_EXPRESSIONS 顯示 Oracle 將 FLOW_ROLE 的兩個 IN 分支儲存為 Simple CASE。第一欄畫面尾端可能截斷，修正後由驗收器直接比較字典中的完整 LONG 值。
- **已修正**。20_validate_schema_readonly.sql 逐欄比較 Migration 原式或該索引明列的 Simple CASE 等價式。X_ED_ROLE 與 X_EX_ACTIVE 共用相同的語意轉寫原則。四個單值等號 CASE 也明列對等的 Simple CASE；兩個 IS NOT NULL 索引維持原式比對。仍核對欄數、順序、表、唯一性與啟用狀態。未觀察到的其他格式仍會阻擋。
- **待人工執行**。以 HEALTH_CHECK_TEST 重新跑同一唯讀驗收入口。完整 PASS 後才進入 03。此次未連線 Oracle，未修改或重建索引。

## 2026-11-18　ORCL 測試 Schema 與排程 reader 驗收

- 使用者透過 SQL Developer 完成四個階段，包含建立 HEALTH_CHECK_TEST 與 HC_SCHED_TEST_RO、部署測試 Schema、逐表授予 READ 和 reader 驗收。環境為 Oracle 19c 19.3.0.0.0，DB_NAME 為 ORCL，DB_UNIQUE_NAME 與服務名稱為 orcl。本機使用 localhost:1521。
- 空 Schema 完整驗收通過，共 28 張表、111 個索引、20 個序號和 3 個 LOB。HC_SCHED_TEST_RO 已對 14 張指定測試表取得 READ。
- 階段 04 實際輸出為 “PASS: test SELECTs succeeded, production probe denied, no effective write grants found.” 依驗收腳本範圍，正式表使用零列探測，寫入隔離以有效權限查核。
- 本輪以已驗收環境作為 Java JDBC 測試基線。Java 實機結果待 reader 於本機輸入密碼並執行後另行記錄。 [四階段腳本](../v2/phase-02b/health-check-test/scheduler-readiness/README.md) · [Java 連線及驗證](../v2/integration/scheduler_v02_oracle_connection_setup.md)

- 版本庫草案已恢復未核准設定，並加上共用防護與必要驗收腳本的載入檢查。這些後續修改已做靜態核對，SQL Developer 的四階段實測結果採使用者本次回報。
- Java V2 排程離線測試 253 項通過，28 項因實機或 Python 測試選項未啟用而跳過。JDBC、實際 SQL 欄位、唯讀交易與空庫 DATA_INCOMPLETE 的 Oracle 驗證待以測試 reader 執行。

## 2026-11-18 15:52（台灣時間）　ORCL Java JDBC 空庫實機驗收

- 使用者在本機執行 OracleSchedulingLiveIT。Maven BUILD SUCCESS，1 項測試通過，失敗、錯誤及跳過均為 0。以本機 Surefire 報告核對四項 PASS。
- scheduler-oracle-test 以獨立 DataSource 連線 Oracle 19c ORCL，確認登入身份為 HC_SCHED_TEST_RO，查詢目標為 HEALTH_CHECK_TEST。
- Repository 的 12 組繫結參數 SQL 在實機執行成功，涵蓋 14 張空表。JDBC 欄位標籤、SQL 型別及整數欄位 scale 通過核對。這次驗收使用空表，實際資料列轉換留待合成資料階段。
- 所有 Repository 查詢重用同一個 Oracle 唯讀交易的 JDBC 連線。Oracle 拒絕在同一交易內重新設定 READ WRITE，回傳 ORA-01453。測試完成後回滾該交易。跨交易的並行提交與快照差異留待合成資料階段。
- 測試 reader 的 14 項 READ、有效系統權限、角色及欄位權限檢查通過，對 HEALTH_CHECK.HC_SESSION 的零列探測遭拒。
- 正式 Repository 的授權檢查回傳 ACCESS_DENIED。獨立測試中的固定合成 scope 回傳 DATA_INCOMPLETE、SESSION_MISSING 且 facts 為空。本次實機驗收沒有匯入資料。 [Java 驗收及下一階段方案](../v2/integration/scheduler_v02_oracle_connection_setup.md)

## 2026-11-18　Phase 02F4C 合成排程資料準備與匯入預檢

- 以 ca84627 的 Oracle JDBC 空庫驗收為基準，建立獨立合成批次 SYNTH-02F4C-R1。固定 62 筆、22 張有資料的表，涵蓋排程 Repository 12 組查詢涉及的 14 張表及 V1 外鍵、對照資料。老師規則保留於既有來源，合成數值只用於此批次。
- 交付 owner 預檢、單一 DML 交易匯入、owner 與 reader 唯讀驗收，以及完整批次清除。提交前會驗證 28 張表的筆數與雜湊，匯入及清除預設未核准，拒絕意外身份、非預期資料或有跨 Schema 影響的結構。
- 記憶體 SQLite 離線驗證通過，涵蓋由測試 DDL 轉譯的 PK／FK／CHECK／UNIQUE、產生的 DML、28 表摘要、12 組 Repository 查詢 × 3 個 scope、故意觸發 CHECK 失敗的匯入回滾、清除回滾和產物重現。Maven 排程與需求相關測試 384 項通過、0 失敗、28 項依既有設定跳過。
- 本階段未連線 Oracle 或執行匯入／清除。Oracle PL/SQL 解析、雜湊結果、非空資料列轉換與並行快照一致性待人工審核後實機驗證。 [合成資料、腳本及驗收方案](../v2/phase-02b/health-check-test/synthetic-scheduling/README.md)

## 2026-11-18　Phase 02F4C 實機匯入待預檢

- 以 5fce636 開始，重新核對 62 筆 fixture、expected.json 與 SQL 產物。Oracle 19c 交易控制已做靜態審查，本機 Listener 可連通。登入、28 表空庫狀態及實際匯入仍待以既有測試帳號逐階段確認。
- 原版 Reader SQL 僅驗證 MAIN_AB。本輪補齊 MAIN_ABC、GAP_A，合計 36 組 SQL 的筆數或雜湊斷言，空結果明確核對為 0 筆。資料來源、預期雜湊、Owner 匯入與 Owner 驗收 SQL 維持原版。
- 離線重現與回滾檢查通過。Maven 384 項通過、0 失敗、28 項跳過。實機結果會在人工執行確認後追加。 [逐階段驗收](../v2/phase-02b/health-check-test/synthetic-scheduling/README.md)

## 2026-11-18　Phase 02F4C Oracle 合成匯入實機驗收

- 使用者以 SQL Developer 完成 Oracle 19c 的四階段驗收。`01_preflight.sql` 確認既有測試 owner、有效結構及 28 張空表。`02_import.sql` 成功匯入並提交 SYNTH-02F4C-R1，共 62 筆，分布於 22 張表。
- Owner 的 `03_verify_owner.sql` 通過全部 28 張表的筆數與 SHA-256 比對。批次來源 SHA-256 為 `737C815094E645489502A26D63740C5BD2B2A123F20FE5EBC09CDC3BC6FD3957`。
- Reader 的 `04_verify_reader.sql` 通過 MAIN_AB、MAIN_ABC、GAP_A 各 12 組查詢，共 36 組，以及既有 14 表 READ 授權和正式 Schema 零列探測拒絕。四階段的 PL/SQL 程序均完成。合成批次保留於 HEALTH_CHECK_TEST。 [四階段驗收](../v2/phase-02b/health-check-test/synthetic-scheduling/README.md)

## 2026-11-18　Phase 02F4C Java 非空庫與並行快照驗收準備

- 以 d8af121 為基準加入 OracleSchedulingPopulatedIT，使用既有獨立 Reader DataSource 比對已驗收的三個 scope、36 組 Java projection 的筆數與同一份 expected.json 所載 SHA-256，並核對欄位型別、時間、版次、ID、別名、現有排程輸入記錄及缺件／拒絕行為。
- 並行觀察入口僅使用 Reader。Owner 腳本預設未核准，只允許固定合成批次的三筆既有列按舊值與固定鍵更新或回復。回復後以原版 03 重新驗證全部 28 張表的筆數與 SHA-256。
- 以 SQLite 模擬 Owner 更新與回復。重複套用與不符舊值均拒絕，故意造成第三筆失敗時前兩筆同時回滾。Maven 排程與需求離線回歸 386 項通過、0 失敗、30 項跳過。Java 非空庫實機及並行寫入未執行，並行寫入待另行核准。 [Java 驗收與回復手冊](../v2/phase-02b/health-check-test/synthetic-scheduling/java-acceptance.md)

## 2026-11-18 17:43（台灣時間）　Phase 02F4C Java 非空庫實機驗收

- 使用者執行 OracleSchedulingPopulatedIT，Maven BUILD SUCCESS。核對本機 Surefire 報告，1 項測試通過，0 失敗、0 錯誤、0 跳過。
- MAIN_AB、MAIN_ABC、GAP_A 各通過 12 組 Java projection 與排程輸入記錄驗證。正式授權回傳 ACCESS_DENIED，缺件、舊版次及讀取期間授權改變均按契約拒絕。
- 使用者已核准限定三筆合成資料的並行寫入及回復。並行驗收先以 Owner 重新核對 28 張表的原始基線，再依 READY 訊號執行核准變更。目前本輪尚無並行寫入、回復或實機結果。 [驗收與回復手冊](../v2/phase-02b/health-check-test/synthetic-scheduling/java-acceptance.md)

## 2026-11-18 17:55:06（台灣時間）　Phase 02F4C 並行快照及回復終驗

- 第一次操作在 Reader READY 之前提前提交 APPLY，未達本次並行驗收順序，列為操作偏差。使用者以 RESTORE 回復三筆，Owner 再驗收全部 28 張表的原始筆數與 SHA-256 通過，才重做測試。
- 第二次依序完成。Reader 取得原始標頭並輸出 READY 後，使用者在獨立 Owner 連線提交三筆暫時變更。核對本機 Surefire 報告，原 Oracle 唯讀交易保留全部 12 組基線查詢，新交易取得同一次提交的完整新值，舊版次重讀被拒絕。1 項通過、0 失敗、0 錯誤、0 跳過，Maven BUILD SUCCESS。
- 第二次 RESTORE 已提交三筆回復。Owner 的 03 確認全 28 張表回到原始筆數與 SHA-256。Reader 的 04 再次通過 MAIN_AB、MAIN_ABC、GAP_A 共 36 組查詢，正式 Schema 零列探測遭拒。SYNTH-02F4C-R1 的 62 筆資料保留在 HEALTH_CHECK_TEST 的 22 張表。本次 Owner 與 Reader SQL 結果依使用者回報。
- 結案離線回歸 386 項通過、0 失敗、0 錯誤、27 項依設定跳過。正式授權維持 ACCESS_DENIED。Phase 02F4C 止於人工結案審查。 [最終驗收與技術限制](../v2/phase-02f/24_phase02f4c_oracle_closeout.md)

## 2026-11-20（台灣時間）　V2.1 第四階段本機展示帳號準備

- 已在專案外的私人檔案完成查重，追加本機排程展示帳號紀錄並保留原有內容。展示使用 `v2-local-dev`、`V2_READ,V2_PREVIEW` 與固定合成情境，服務限於 `127.0.0.1:8080`。
- 待使用者在私人檔案填入至少 12 字元的測試密碼。後續啟動時以 PowerShell `Read-Host -AsSecureString` 輸入。
- 本次僅準備本機紀錄。Spring Boot、Vite、Oracle 與瀏覽器操作均待人工確認。 [第四階段驗收](../v2/integration/v2_1_stage04_scheduler_demo_acceptance.md)
