# HEALTH_CHECK_TEST — Phase 02B 人工測試套件

日期：2026-10-18（Asia/Taipei）。**本輪只產生文件與SQL，未連線Oracle、未執行SQL、未建立帳號／Schema。** 既有Oracle 19c中使用獨立HEALTH_CHECK_TEST，保留正式HEALTH_CHECK與上層全部檔案。

2026-11-18 完成的四階段空庫流程見 [排程測試 Schema 手動安裝](scheduler-readiness/README.md)。本頁保留歷史設計。歷史合成 V1 fixture 未隨庫提供，相關 02 入口在 DDL 前停止。執行有巢狀引用的腳本時，須先將 HC_PHASE02B_SQL_ROOT 設為同一工作副本的 phase-02b 絕對路徑。

## 檔案與界線

| 檔案 | 用途／執行者 |
| --- | --- |
| [00-preparation-plan.md](00-preparation-plan.md) | 準備計畫、約束及裁決 |
| [01-owner-dependency-and-validation.md](01-owner-dependency-and-validation.md) | 原12SQL依賴、映射差異／hash、本機靜態核對結果 |
| [admin/00_inventory_readonly.sql](admin/00_inventory_readonly.sql) | DBA唯讀盤點版本、DB／PDB、tablespace、權限、DDL triggers；不查正式業務表 |
| [admin/01_admin_settings_DRAFT.sql](admin/01_admin_settings_DRAFT.sql)、[admin/00_admin_guard.sql](admin/00_admin_guard.sql) | DBA執行設定／身份防護，預設NOT_AUTHORIZED／UNSET |
| [admin/02_create_test_user_DRAFT.sql](admin/02_create_test_user_DRAFT.sql) | DBA建立固定名稱test帳號與最小權限；預設拒絕 |
| [01_test_settings_DRAFT.sql](01_test_settings_DRAFT.sql)、[00_execution_guard.sql](00_execution_guard.sql) | test owner設定／防護；預設拒絕，不能由正式owner執行 |
| [02_prepare_v1_DRAFT.sql](02_prepare_v1_DRAFT.sql) | test owner建置V1的人工入口，僅適用全新空Schema |
| [11_v1_schema_TEST.sql](11_v1_schema_TEST.sql)、歷史 12_v1_fixture_TEST.sql（未收錄） | 自有V1六表及38列合成fixture；絕不SELECT正式表 |
| [00_driver_DRAFT.sql](00_driver_DRAFT.sql) | test owner執行V2的人工入口：前置→001～006；不含建帳號、seed或清理 |
| [10_precheck_readonly.sql](10_precheck_readonly.sql) | 自有V1欄位／筆數／約束及新物件名稱檢查 |
| [V2000_001_tables.sql](V2000_001_tables.sql)～[V2000_006_sequences.sql](V2000_006_sequences.sql) | 原6個版本的test owner映射副本，沒有V2資料 |
| [20_validate_schema_readonly.sql](20_validate_schema_readonly.sql) | 詳細驗證22個V2空表、欄／鍵／CHECK／索引／sequence |
| [03_capture_v1_before_DRAFT.sql](03_capture_v1_before_DRAFT.sql)、[04_validate_after_DRAFT.sql](04_validate_after_DRAFT.sql) | 單次F5載入settings再擷取before／after驗收，避免跨次執行變數遺失 |
| [30_reconcile_v1_readonly.sql](30_reconcile_v1_readonly.sql) | V1前後逐列key／row hash與完整metadata證據 |
| [40_guard_diagnostics_readonly.sql](40_guard_diagnostics_readonly.sql) | 部分G01～G08診斷，空表0不證明服務守衛有效 |
| [50_validate_test_isolation_readonly.sql](50_validate_test_isolation_readonly.sql) | 28表、555約束、20sequence、FK全部同owner的總體驗證 |
| [admin/99_drop_test_user_DRAFT.sql](admin/99_drop_test_user_DRAFT.sql) | DBA人工清理範本，會刪除整個test Schema；預設拒絕且不被任何driver呼叫 |
| [02-test-result-template.md](02-test-result-template.md) | 人工執行紀錄、驗收與清理清單 |

全部業務物件固定HEALTH_CHECK_TEST；無CONNECT、DB link、synonym、CTAS、Data Pump REMAP_SCHEMA或跨Schema業務查詢。原12份SQL的副本同名但置於本目錄，上層正式候選草案不覆寫。只有metadata檢查字串會提及HEALTH_CHECK，用於拒絕正式授權或錯誤帳號，不讀其業務表。

這是**同一既有database／PDB內的Schema分隔**，不代表另建隔離database。共享CPU／儲存與database triggers仍可能產生外部影響；DBA未排除相關DDL／logon triggers副作用、PUBLIC物件／欄授權及代理登入風險前，不能執行。腳本不自動撤權或停用trigger。測試帳號不得設定proxy CONNECT THROUGH，不得掛正式應用或使用正式連線池。

## V1結構與fixture來源

邏輯結構依專案[database/health_check_schema.sql](../../../../database/health_check_schema.sql)及02A V1字典重寫成owner明確的最小DDL；保留型別／BYTE／預設／PK／FK／3個業務CHECK。移除匯出檔的USERS tablespace／storage／segment實體參數，改用DBA核可的test預設tablespace。這不是從正式Schema匯出或CTAS複製，不能當作正式庫metadata已相符的證據。

原seed只有2病人／8任務／0核對碼，本包**不執行原seed**。合成fixture使用TP／TS／TE／TEST_CODE前綴與ASCII測試姓名，固定2000-01-01測試時刻；V1 08:00～09:00僅為測試窗，不是老師或正式營運資料。3個COMPLETED任務、9個PENDING，9碼含1個已用及同一任務多個未用碼，均為測試案例，不代表真實病歷。

| 表 | 預期fixture筆數 |
| --- | --- |
| PATIENT | 3 |
| CHECK_STATION | 5 |
| EXAM_ITEM | 5 |
| EXAM_PREREQUISITE | 4 |
| PATIENT_EXAM | 12 |
| CHECK_CONFIRMATION | 9 |

38列是刻意對齊前置檢查的合成基線，**筆數相同不代表資料與正式庫相同**。V1四個單欄PK利用PK隱含非空，其他14欄顯式NN，加3個業務CHECK，預期C=17；合計P6／R6／C17。Oracle實測若不符即停，不增加／移除約束湊數。V2保持22張空表，不填老師未知容量、關站時間、路徑或歷史開始時間。

## SQL Developer 人工操作順序

以下全部由人工後續操作，**本輪不執行**。先將整個資料夾複製成受控的本機執行副本，保留admin相對路徑；只在副本填設定與密碼，重新記錄hash。不要混用上層正式候選腳本。SQL Developer連線標籤建議清楚命名「DBA—TEST準備」與「HEALTH_CHECK_TEST—僅測試」，關閉正式owner worksheet。

1. 使用已核可的PDB管理員建立專用DBA worksheet；不是HEALTH_CHECK登入，不以CURRENT_SCHEMA偽裝owner，不在CDB$ROOT／PDB$SEED執行。先人工確認連線服務，再以唯讀身份查詢：
   ~~~sql
   SELECT SYS_CONTEXT('USERENV','SESSION_USER') AS ACTOR,
          SYS_CONTEXT('USERENV','DB_UNIQUE_NAME') AS DB_UNIQUE_NAME,
          SYS_CONTEXT('USERENV','CON_NAME') AS CON_NAME FROM DUAL;
   ~~~
   將確認的DB／PDB填入工作副本admin設定；HC_ADMIN_ACTION先用INVENTORY_TEST，F5執行admin/00_inventory_readonly.sql。DBA核對19c／compatible／MAX_STRING_SIZE／block size／NLS、核可永久／TEMP tablespace及有限quota，審閱相關trigger body與副作用。既有HEALTH_CHECK_TEST若存在，先停下盤點，不能自動覆蓋或當作可丟棄環境。

2. 在工作副本admin/01_admin_settings_DRAFT.sql改HC_ADMIN_ACTION=CREATE_TEST_OWNER，DB／PDB仍固定核可值。於admin/02_create_test_user_DRAFT.sql填HC_TEST_TABLESPACE、HC_TEST_TEMP、HC_TEST_QUOTA與新測試密碼。quota例如100M僅為可選測試儲存上限，須DBA自行核可；不是站點容量。模板接受簡單大寫tablespace identifier及有限M/G quota；密碼模板接受16～30位英數／底線／#且字母起首，亦須符合實際profile，未知profile不自行放寬。只在受保護副本填密碼，勿提交版本庫／公開spool；F5執行一次，完成後刪去副本中的密碼。
   只授CREATE SESSION、CREATE TABLE、CREATE SEQUENCE及quota，不給DBA、RESOURCE、SELECT_CATALOG_ROLE、UNLIMITED TABLESPACE或任何ANY privilege。任何失敗均先檢查局部已提交結果，不盲重跑。

3. 新建**一般使用者**HEALTH_CHECK_TEST連線（Role=Default，不是SYSDBA），相同核可PDB／service，測試自己的密碼。以第一步唯讀查詢確認SESSION_USER=HEALTH_CHECK_TEST；本包也強制CURRENT_SCHEMA同名且ISDBA=FALSE。不得開正式Schema連線或設定proxy登入。

4. 在工作副本01_test_settings_DRAFT.sql填：
   ~~~sql
   DEFINE HC_EXECUTION_APPROVAL = TEST_SCHEMA_REVIEW_APPROVED
   DEFINE HC_ISOLATED_CONFIRMATION = ONLY_HEALTH_CHECK_TEST
   DEFINE HC_EXPECT_DB_UNIQUE_NAME = 已由DBA核實的值
   DEFINE HC_EXPECT_CON_NAME = 已由DBA核實的值
   ~~~
   範例中的中文說明不是實際SQL參數，須替換。這些旗標只批准test owner，**不宣稱整個既有database與正式環境隔離**。預設檔案仍NOT_AUTHORIZED／NOT_CONFIRMED／UNSET。

5. 用test連線，在全新空owner **F5 Run Script**執行02_prepare_v1_DRAFT.sql，依序guard→11六表DDL→12合成INSERT／最後COMMIT→10前置檢查。不要Ctrl+Enter單句跳過guard，不單獨選取CREATE／INSERT。預期V1 counts與P6/R6/C17通過，新V2物件尚不存在。11遇任何既有物件即停，12僅允許六表空且沒有HC_表，不具有seed冪等性。

6. 新test session，F5執行03_capture_v1_before_DRAFT.sql（同次載入settings再呼叫30），保存「before」輸出。自此至after完成不連應用、不手改資料。必要時保存可還原的test基線，38列輸出／hash不是完整備份。原SQL名中的REPORTED_COUNT在test版只作fixture預期數，不是本輪正式庫觀測。

7. 新test session F5執行00_driver_DRAFT.sql。順序：settings→guard→10前置→001建22表→002 PK/UK→003 CHECK→004 FK（F_SE_02最後）→005索引→006 sequence。入口不包含V1 seed或清理，不會切換應用、發token或產生V2資料。

8. 新test session，F5執行04_validate_after_DRAFT.sql（同次載入settings再依序執行20、30（after）、40、50）。需要精確對比before／after的key hash、row hash、default、約束與索引metadata，不能只看筆數。保存完整Script Output／錯誤／client與環境版本；使用[結果範本](02-test-result-template.md)，本輪所有實際執行欄均未執行。

SQL Developer用F5 Script模式；若子腳本路徑無法解析，**停止**，不要刪去guard繼續。建議在worksheet以指向執行副本的絕對路徑作入口，例如`@"D:/.../health-check-test/00_driver_DRAFT.sql"`再F5；確認每個include均從同一副本載入，並提高Script Output的max rows／max lines以免驗證輸出截斷；before／after入口在同次F5載入設定，不依賴不同F5之間保留substitution variables。首輪實測需確認該版本的Script Runner支援。任何SP2／client script錯誤也視為失敗，WHENEVER SQLERROR不能攔截所有client錯誤。[Oracle SQL Developer Script Runner說明](https://docs.oracle.com/en/database/oracle/sql-developer/24.3/rptug/sql-developer-concepts-usage.html)

## 預期驗收與失敗處理

全部28表屬test owner；V1 38列不變；V2 22表全0。V2獨立統計22PK／37UK／46FK／193 CHECK／228 NN；合併V1為P28／U37／R52／C438＝555約束。20個sequence未消耗，43個顯式索引正常（Oracle自動PK/UK/LOB索引不硬編總數）。所有FK的R_OWNER=HEALTH_CHECK_TEST；沒有V2.1三表／ACTIVE_PLAN_RUN_ID／DB link／private synonym／test trigger或額外role。

先證明空表可編譯／metadata與UTC虛擬欄符合，再另規劃正負例／競爭／回復測試；目前空表檢查不代表G01～G08已實作，也不是正式Migration驗收。錯owner測試僅在test session使用未批准／空設定確認guard拒絕，**不要為了負例登入正式owner跑DDL**。

DDL之前與成功之後可能隱含COMMIT，SQLERROR的ROLLBACK不能撤回已建表／已建帳號。失敗即停、保留spool／物件盤點，禁止盲重跑、MERGE修補或用正式owner完成未竟步驟。[Oracle COMMIT](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/COMMIT.html)

## 清理方案（獨立人工決策，不在Migration內）

預設保留測試結果。需要清空重做時，先保存spool／hash／必要test備份，核實test owner完全可丟棄；斷開所有test連線，不自動kill session。DBA另開工作副本，核實同一DB／PDB，將admin action明確改成DROP_TEST_OWNER後，才人工F5執行admin/99_drop_test_user_DRAFT.sql。此範本只含固定名稱HEALTH_CHECK_TEST的DROP USER CASCADE，從不列入任何setup／migration include。

清理guard會拒絕活躍test session、其他owner的FK／依賴／synonym。CASCADE可能移除跨Schema引用，所以有任何外部依賴就停止，**不可為了清理修改正式Schema**；沒有自動disable、revoke或kill。DB級DDL trigger仍須DBA先確認，Oracle DDL不能ROLLBACK復原。[Oracle刪除帳號限制](https://docs.oracle.com/en/database/oracle/oracle-database/19/dbseg/dropping-user-accounts.html)

人工清理後用admin唯讀inventory確認DBA_USERS無HEALTH_CHECK_TEST、DBA_OBJECTS無該owner物件，保存結果；若需再測，重新審核建立新test帳號。不要把「刪除SQL檔案」當資料庫回復，也不要直接使用原正式版本作清理。

本輪停止在**檔案準備／靜態核對**；等待人工執行。未提供的DB／PDB、tablespace、quota、密碼、profile、trigger與實際編譯結果皆尚未驗證。

