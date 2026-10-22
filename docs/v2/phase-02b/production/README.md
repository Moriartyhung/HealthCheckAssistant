# V2.0 正式部署人工入口：HEALTH_CHECK／orcl

日期：2026-10-18（Asia/Taipei）。狀態：**只產生檔案，未連線Oracle，未執行任何SQL／Migration**。

**最新修正：**前次由使用者人工執行時，上層前置檢查的V$PARAMETER發生ORA-00942。正式入口現改用本目錄的[一般帳號前置檢查](10_precheck_readonly.sql)；DBA／V$查核移到[管理員唯讀腳本](admin/10_environment_review_readonly.sql)，以[04管理員查核紀錄](04_admin_review_confirmation.sql)及[05查核防護](05_admin_review_guard.sql)保留未驗證即停的條件。詳見[06修正紀錄與下一次操作](06-precheck-privilege-fix.md)。本次修正本身仍未連線或執行SQL。

使用者已明確決定在現有Oracle 19c的HEALTH_CHECK直接建置，跳過獨立測試環境及額外備份流程，接受因此產生的資料回復風險。本入口記錄並落實該決定；不再要求先跑health-check-test，也不另加備份前置條件。這不等於本輪已驗證實際編譯或可回復性。

## 正式入口與固定目標

人工執行入口：[00_driver_PRODUCTION.sql](00_driver_PRODUCTION.sql)。核准設定：[01_production_approval.sql](01_production_approval.sql)。防護：[00_production_guard.sql](00_production_guard.sql)。

正式guard固定要求：

| 項目 | 必須符合 |
| --- | --- |
| SESSION_USER／CURRENT_SCHEMA | HEALTH_CHECK／HEALTH_CHECK |
| DB_UNIQUE_NAME／CON_NAME | orcl／orcl（忽略大小寫比較） |
| ISDBA | FALSE |
| PROXY_USER | NULL，避免以代理登入繞過身份理解 |

以上五項環境資訊來自使用者SQL Developer人工確認，非本任務連線觀測；proxy欄仍在執行時檢查。owner與DB／container不由核准變數切換；本包不能拿去部署其他目標。orcl名稱不是全球唯一識別，人工仍須核對原核可連線的host／service。

原上層[隔離入口](../00_driver_DRAFT.sql)及[隔離guard](../00_execution_guard.sql)、health-check-test套件全部保留不動。正式guard不設定或接受任何隔離／test核准旗標。六份正式V2000副本只改comment標頭及guard include，所有DDL、PK／UK／FK／CHECK、索引、sequence定義與原候選一致。

## 人工必填設定

在受控執行副本的01_production_approval.sql填寫，保留來源模板預設拒絕：

~~~sql
DEFINE HC_PROD_APPROVAL = DEPLOY_V2_HEALTH_CHECK_ORCL
DEFINE HC_PROD_RISK_ACK = SKIP_TEST_AND_EXTRA_BACKUP_ACCEPTED
DEFINE HC_PROD_OPERATOR_REF = 操作者ASCII識別碼
DEFINE HC_PROD_CHANGE_REF = 本次部署ASCII紀錄編號
~~~

中文是說明，必須換成實際值；operator可用英數、底線、點、@、連字號，change ref可用英數、底線、點、冒號、連字號，長度各1～100。不得填密碼、引號或SQL文字。這些是可信操作者的明確核准紀錄，不是抵抗任意惡意SQL*Plus substitution輸入的安全API。

初始模板預設分別為NOT_AUTHORIZED、NOT_ACKNOWLEDGED、UNSET、UNSET；使用者已手動填入的01設定在本次修正中原封保留，不再重設或宣稱其仍為初始預設。新增04管理員查核紀錄仍預設NOT_VERIFIED／UNSET，未經實際DBA查核及人工填錄就停止。空字串／空白也拒絕。每次人工修改執行副本須保存其hash；不要修改原隔離guard來讓正式入口通過。

## SQL Developer操作順序

1. 保存本目錄及上層唯讀前置／驗證檔，維持相對位置；確認使用本次核可的正式副本，不能混入health-check-test或改用原隔離入口。
2. 關閉正式應用／其他writer或取得可控停寫維護窗，只允許一個操作者執行Migration；這是防止前置快照漂移及並行DDL，不是額外備份流程。使用全新HEALTH_CHECK一般連線，沒有未提交業務DML，不用SYSDBA／proxy／CURRENT_SCHEMA偽裝。
3. 先請DBA以獨立管理員連線人工執行admin/10_environment_review_readonly.sql，核對同一orcl／orcl的版本、compatible／max_string_size／db_block_size、字元集、quota／權限與適用DDL trigger，保留完整結果；失敗／缺值／未審核不得標示通過。確認結果適合本次建表後，依06說明填寫04的reviewer／evidence／UTC時間及與01相同的change ref。01已填的正式核准保留。入口同次include01與04，不依賴不同F5之間保留substitution variables。不向HEALTH_CHECK授予廣泛目錄權限，也不重新要求獨立測試或額外備份。
4. 開啟正式入口檔，選定已核實的HEALTH_CHECK／orcl連線，使用**F5 Run Script**，不可Ctrl+Enter單句執行或選取CREATE跳過guard。也可在worksheet用本機絕對路徑作入口後F5，例如：
   ~~~sql
   @"D:/HealthCheckAssistant_V1_Latest/docs/v2/phase-02b/production/00_driver_PRODUCTION.sql"
   ~~~
   範例路徑指向本工作區；若使用另存的執行副本，須改成該副本的絕對路徑。@@路徑解析失敗就停止，不刪掉include繼續。
5. 入口先載入01正式核准與04 DBA紀錄→正式身份guard及05紀錄檢查→輸出五項環境資訊→本目錄一般帳號10_precheck_readonly.sql→再次guard→V2000_001、002、003、004、005、006。全部22表先建立，再PK／UK、CHECK、FK（最後F_SE_02關閉SE→CA循環）、索引、sequence。沒有seed／匯入DML、V2.1表、應用切流或清理。不得再從正式入口呼叫舊的../10_precheck_readonly.sql；舊檔只作原隔離候選保留。
6. 保存完整Script Output並核對所有ORA／PLS／SP2／SQLcl／Script Runner錯誤，不能只看最後PROMPT。任一錯誤立即停止，不手動跳到下一檔，不原封重跑，也不自動刪重建。
7. 建表結束後，使用全新同一目標連線，以[02_validate_PRODUCTION_readonly.sql](02_validate_PRODUCTION_readonly.sql)作F5入口，載入相同正式核准後執行既有20／30／40唯讀驗證。此入口只適用V2尚未填資料的初始空Schema；不表示資料已遷移或服務守衛已實作。若有事前對帳輸出，需逐列／metadata比較；只有事後counts不能證明正式資料完整未變。本輪沒有新增強制備份或事前資料擷取程序。

## 停錯限制與尚存風險

正式driver／guard及新owner前置使用WHENEVER SQLERROR與OSERROR的EXIT FAILURE ROLLBACK；每個DDL階段先重查正式guard與DBA紀錄，並保留原物件存在即停防護。六個版本開始時原有SQLERROR設定會被正式guard重新設為固定FAILURE。共用20／30／40驗證保留其既有SQLERROR EXIT設定，同樣在支援的client中停止後續。管理員腳本完全獨立，不被owner入口include，也不自動產生已通過的紀錄。

**SQL Developer Script Runner可能無法攔截所有客戶端錯誤，尤其SP2／不支援的命令／include失敗。WHENEVER SQLERROR不能保證捕捉這些錯誤。** 若目前版本不能可靠遵守EXIT，不能假稱本入口已具備自動全停保證；改用確認支援這些指令的SQL*Plus／SQLcl執行同一正式入口，或人工立即中止，不能繞過guard／忽略錯誤。[Oracle WHENEVER SQLERROR](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqpug/WHENEVER-SQLERROR.html)

Oracle DDL在執行前及成功後的隱含COMMIT使局部成功永久化；ROLLBACK不能撤回已建立的表／約束／索引／sequence，也不能代替備份還原。[Oracle COMMIT](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/COMMIT.html) 使用者已接受跳過測試與額外備份後的回復風險；本包沒有提供自動DROP、回寫V1、撤銷或已驗證的還原方案。

新owner precheck完整保留V1六表筆數3／5／5／4／12／9、20欄、P6/R6/C17及候選名稱尚未存在等檢查；不符就停止，不能硬改基準。DBA／V$物件只在獨立管理員腳本查核；owner使用一般字典，若環境額外撤銷其讀權也會停止，不自動GRANT。實際quota、既有物件／DDL trigger、Oracle19c編譯／負例仍須實測，管理員紀錄不是這些未做測試的通過證據。

Schema／database DDL trigger或外部writer仍可能產生副作用，靜態無V1 DDL／DML不等於實際正式資料已被驗證無變化。新FK日後填入資料也可能限制V1刪除行為。沒有容量、日曆、完整移動路徑等資料仍不能啟用相應現場／排程功能。

這些風險不被核准旗標消除；本輪僅解除「正式入口缺少獨立核准語意」的阻礙。完成檔案準備後停止，等待人工執行。

