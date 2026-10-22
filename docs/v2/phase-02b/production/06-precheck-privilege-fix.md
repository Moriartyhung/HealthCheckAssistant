# ORA-00942 前置檢查權限修正與下一次操作

日期：2026-10-18（Asia/Taipei）。本輪只修訂SQL／文件，**未連線Oracle、未執行SELECT、DDL、DML或Migration**。來源為使用者提供的SQL Developer錯誤及本機腳本；實際修正是否可在該庫通過，仍待人工執行。

## 1. 根因、影響及查核範圍

人工回報：Oracle19c，HEALTH_CHECK／HEALTH_CHECK、DB_UNIQUE_NAME=orcl、CON_NAME=orcl、ISDBA=FALSE；原10第18行V$PARAMETER發生ORA-00942。正式入口當時include上層../10_precheck_readonly.sql，該檔假定owner可讀系統動態視圖。這是權限前提錯置，不能透過刪除錯誤查詢就冒稱參數已確認。

ORA-00942也可能表示物件／synonym解析問題，單憑訊息無法證明授權完整狀態；本輪沒有連線檢查實際grants。修正不要求一般帳號持有這些管理員視圖的權限，因此一併消除該依賴，不自動GRANT。

已遞迴檢查正式部署與驗證兩個入口的全部include，包含六個V2000及共用20／30／40：

| 系統物件／檔案 | 原狀態與處理 |
| --- | --- |
| V$PARAMETER（原10） | 使用者已回報該查詢ORA-00942；移入獨立管理員唯讀查核，保留compatible、max_string_size、db_block_size三項 |
| V$VERSION（原10） | 本環境是否已授權未重查；不能假定所有一般owner皆可讀。移管理員查核，一般owner沿用DBMS_DB_VERSION常數檢查及顯示版本 |
| DATABASE_PROPERTIES（原10） | 不再把該系統view的讀權當owner前提；原兩個字元集property查核移管理員，一般owner改用NLS_DATABASE_PARAMETERS並要求兩項都有值 |
| production guard及V2000_001～006 | SYS_CONTEXT／USER_OBJECTS／USER_CONSTRAINTS等，無DBA_／V$查詢；DDL定義完全不變 |
| 共用20_validate_schema_readonly.sql | USER_TABLES／TAB_COLS／TAB_COLUMNS／CONSTRAINTS／CONS_COLUMNS／INDEXES／IND_COLUMNS／IND_EXPRESSIONS／SEQUENCES；無DBA_／V$，不修改 |
| 共用30_reconcile_v1_readonly.sql | 自有V1表、USER_TAB_COLUMNS／CONSTRAINTS／CONS_COLUMNS／INDEXES／IND_COLUMNS／IND_EXPRESSIONS；無DBA_／V$，不修改 |
| 共用40_guard_diagnostics_readonly.sql | 自有V2／V1表與SYS_CONTEXT，無DBA_／V$，不修改 |

[Oracle V$PARAMETER](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/V-PARAMETER.html)為session有效初始化參數，不能用USER_*視圖或session NLS值假裝替代；[NLS_DATABASE_PARAMETERS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/NLS_DATABASE_PARAMETERS.html)提供資料庫永久NLS參數，所以字元集改用該一般字典。若該環境額外限制一般字典讀權，新查詢也會停止，不吞ORA-00942或填假結果。

上層原隔離候選10仍原封保留，且含其舊系統view依賴；**正式入口已不再使用它**。不得在重新部署時誤跑舊入口／舊10。health-check-test全套亦未改動。

## 2. 實際修改檔案

### 修改

- [00_driver_PRODUCTION.sql](00_driver_PRODUCTION.sql)：include01及新增04→正式guard與05查核紀錄gate→本目錄新10→再次guard→001～006。
- [00_production_guard.sql](00_production_guard.sql)：原正式核准／owner／orcl／非DBA身份檢查保留；再include05，所有六個DDL版本開始前也必須有DBA紀錄。
- [02_validate_PRODUCTION_readonly.sql](02_validate_PRODUCTION_readonly.sql)：載入新增04及既有正式guard後才執行原20／30／40。
- [README.md](README.md)：更新正式路徑、DBA分工、下一次操作及未驗證限制。
- [03-source-hashes-and-validation.md](03-source-hashes-and-validation.md)：標示首次入口hash／路徑為歷史紀錄，現行以本文為準。

### 新增

- [10_precheck_readonly.sql](10_precheck_readonly.sql)：正式owner專用副本，無DBA_／V$／DATABASE_PROPERTIES查詢；保留所有原有六表數量／20欄／鍵／P6R6C17／名稱防重跑及版本門檻。
- [admin/10_environment_review_readonly.sql](admin/10_environment_review_readonly.sql)：獨立DBA或已授權catalog reader執行，不能以HEALTH_CHECK／HEALTH_CHECK_TEST或其CURRENT_SCHEMA冒充。固定orcl／orcl，唯讀收集版本／三個參數／兩字元集／owner quota與權限／適用DDL trigger及HC_物件；三參數或兩字元集少值就報錯，不印通過。
- [04_admin_review_confirmation.sql](04_admin_review_confirmation.sql)：DBA實際查核後由人工填錄，初始NOT_VERIFIED／UNSET。
- [05_admin_review_guard.sql](05_admin_review_guard.sql)：缺status／reviewer／evidence／合法UTC時間，或change ref不等本次HC_PROD_CHANGE_REF就拒絕，包含空值分支。
- 本文件。

使用者已填妥的01_production_approval.sql**本輪未改、不重設其值**；所有六個正式V2000檔及原版本、V1來源資料與程式、共用20／30／40均不改。相對本輪開始的58個既有Phase02B檔案，有5個上述SQL／文件變更，另外53個hash不變。新增四份SQL與本文。

## 3. 管理員必須實際確認，不能只改旗標

1. 管理員用核可的**獨立管理連線**連到相同orcl／orcl，人工F5執行admin/10_environment_review_readonly.sql，保存完整輸出、錯誤及最上方實際UTC時間。沒有任何owner入口會include該檔，也不要求替HEALTH_CHECK加SELECT_CATALOG_ROLE／SELECT ANY DICTIONARY／DBA等廣泛權限。
2. 必須確認：BANNER／版本符合19c基準；compatible適合本DDL；max_string_size實際值；db_block_size及索引鍵可行性；資料庫字元集與BYTE／CHAR語意；HEALTH_CHECK實際quota／有效權限；相關schema／database DDL trigger的body及副作用。沒有row不等於有quota，直接grant清單不等於全部有效role權限，必須由管理員解讀，不能僅看最後PROMPT。
3. 任何查詢失敗／輸出缺值／尚未判讀都保留NOT_VERIFIED，正式owner入口會報-20731停止。管理員輸出只表示已收集，不會自動生成已通過的owner設定。
4. 實際查核與審核完成後，在04人工填：
   ~~~sql
   DEFINE HC_DBA_REVIEW_STATUS = REVIEWED_FOR_HEALTH_CHECK_ORCL
   DEFINE HC_DBA_REVIEWER_REF = 實際管理員ASCII識別碼
   DEFINE HC_DBA_EVIDENCE_REF = 已保存查核輸出的ASCII紀錄編號
   DEFINE HC_DBA_CHANGE_REF = 與01的HC_PROD_CHANGE_REF完全相同
   DEFINE HC_DBA_REVIEWED_AT_UTC = 管理員輸出實際YYYY-MM-DDTHH24:MI:SSZ時間
   ~~~
   中文是占位說明，必須換成實際值。reviewer與evidence長度1～100、僅簡單ASCII ID，不放引號／SQL／密碼。時間必須是實際查核UTC時間，不使用預填的當日或現在時間冒充。
5. 這是**人工證據紀錄，並非機器簽章或自動證明DBA真的執行過**。同一維護窗保留輸出並由操作者核對；目標／參數／grant／DDL trigger或部署change ref變動時，須重新確認，不沿用失效紀錄。沒有重新要求獨立測試或額外備份；使用者先前的風險接受保持。

## 4. 下一次執行步驟

1. 先檢視前次Script Output，確認是否有任何V2000開始執行。只知道第18行失敗，不能憑此保證client沒有繼續；管理員腳本也會列出既有HC_物件。若已留下物件，先停止並盤點，不刪表或盲重跑。
2. 依上節由管理員獨立完成唯讀查核；未完成前不要填REVIEWED。
3. 在本次受控執行副本保留01原核准設定，填04實際紀錄，核對所有include及新hash。
4. 新HEALTH_CHECK一般連線、無未提交業務DML、同一停寫維護窗／單executor，以**F5 Run Script**執行production/00_driver_PRODUCTION.sql，不是上層00_driver_DRAFT.sql。此路徑使用production/10，不再呼叫../10。
5. 新前置會確認owner可見的NLS資訊與版本，再完整檢查原V1基準；任何不符皆EXIT FAILURE。全部前置與DBA紀錄通過後，才001～006。不能改基準湊數，不跳過前置或移除gate。
6. 建置完仍以production/02_validate_PRODUCTION_readonly.sql驗證，沿用同一經核對的01／04；新入口只用一般owner可見資料字典與自有資料表。此步仍尚未執行，不宣稱Migration通過。

## 5. 停錯、靜態驗證與限制

- 新前置、DBA唯讀檔、04／05及正式driver／guard均採WHENEVER SQLERROR／OSERROR EXIT FAILURE ROLLBACK；原20／30／40已有SQLERROR EXIT。Oracle／PLSQL錯誤在支援指令的client會停止；沒有WHEN OTHERS吞錯或ORA-00942自動視為成功。
- SQL Developer可能無法攔截所有SP2／client命令／include錯誤；保存並檢查完整輸出，任何錯誤立即中止。不支援EXIT的client不能當作可靠自動停錯環境，不能僅看PROMPT繼續。
- 本機回歸掃描修正前失敗：正式include樹出現DATABASE_PROPERTIES、V$VERSION、V$PARAMETER，且沒有DBA紀錄gate。修正後3項測試全通過：兩個owner入口的完整include樹無DBA_／V$／GV$／DATABASE_PROPERTIES；兩入口先載入預設未驗證的04；每次production guard必查05。管理員查核不在owner include樹中。
- 完整性掃描退出碼0：ProtectedFilesUnchanged=53、V2000ProductionDefinitionsUnchanged=6、OriginalPrecheckGateCalls=38、AllOriginalErrorGatesRetained=true、Errors=[]。新增一般字典的兩個非空字元集驗證也未省略。
- 靜態比對不是Oracle解析／編譯／權限實測；不能宣稱ORA-00942在正式庫已消失。DBA輸出、owner實際讀權與成功建表仍須人工補證。本輪沒有Oracle查詢或Migration。
- DDL隱含COMMIT及跳過測試／額外備份的回復風險保持，不新增V1修改／清理／授權／還原SQL，不改22表定義。

## 6. 修改前後SQL SHA-256

前為本輪開始時的實際檔案（包含使用者先前填寫的核准），後為本次修正版本；不是部署已執行證據。

| SQL | 修改前 | 修改後 |
| --- | --- | --- |
| 00_driver_PRODUCTION.sql | `89A7FD79AD6F3424E19FB8C400197DDF488F14ECC4A4018F63A8023D8F9821A2` | `70893224CAD9AC8E62156785BBC28BA3E434F5C8A7563AAFC2686FA87CC79817` |
| 00_production_guard.sql | `ED54156D8E4C773850DA310FDA17B189E8A0E6486D95D7D0B5202FAF30F830DB` | `63A9354533887F1EDB695E4849BF1AD7F1B8B64E35C4CAED86F8366997352E40` |
| 02_validate_PRODUCTION_readonly.sql | `33E79D480F20F9F30F8F54DAAF4F1C82B2F825D546A0F968FEF9AAD57A6CC434` | `4AF8ECF802BF36EBB3314ED8785C8D347A7ECFFCCE2622273C65313796BBCF41` |
| 10_precheck_readonly.sql | 新增 | `D8E3AF9E5D005F85961D7FDB776A921D6199ECBDD809CE97227D7F22A6D6BAEF` |
| 04_admin_review_confirmation.sql | 新增 | `50877083499CF4D46FAFE25C64C4A40147CC3A15116D4DF55BE663473F4D53D7` |
| 05_admin_review_guard.sql | 新增 | `065E87D89E31AC2AE2FDCE57FB06805231FCEC1F8CA7E7465450623E20C04CCE` |
| admin/10_environment_review_readonly.sql | 新增 | `E3D63BAA741236F74360A92E53CF06C94188604249A75892DEED8E9032A73936` |

原01核准設定及六個V2000的hash保持本輪開始狀態。04之後由人工填入實際紀錄時，必須另記執行副本hash，本表對04只代表初始NOT_VERIFIED模板。

完成本輪檔案修正後停止，等待人工確認。

