# Phase 02C：V2.0 正式定義資料匯入套件

本輪只產生 SQL 與文件，未連線 Oracle、未執行 SQL。Phase 02B 正式建表完成的 22 表、20 sequence、526 約束及 V1 六表共 38 筆，依使用者人工回報；本套件不重建 Schema，也未自行驗證正式庫現況。所有規則以 **DRAFT** 保存，尚未具備發布或完整排程條件。

## 檔案及用途

|檔案|用途|
|---|---|
|`00_import_driver_DRAFT.sql`|正式匯入入口，先前置檢查，再執行單一交易匯入|
|`01_import_settings.sql`|人工填寫核准與真實操作者識別，預設拒絕|
|`02_import_guard.sql`|固定 HEALTH_CHECK／orcl／orcl、非 DBA、非 proxy 環境守衛|
|`10_precheck_readonly.sql`|唯讀來源、Schema、約束、索引、sequence、版本存在性檢查|
|`20_import_teacher_draft.sql`|單一匿名 PL/SQL 區塊：再次前置檢查、INSERT、逐欄核對、COMMIT|
|`30_validate_import_readonly.sql`|匯入後獨立唯讀逐欄驗證|
|`40_validate_driver_readonly.sql`|匯入後唯讀驗證入口|
|`00-preparation-plan.md`|範圍與實作決策|
|`01-source-manifest.md`|43 站、28 類、位置、規則、移動提示及來源 hash 清單|
|`02-rerun-and-failure.md`|重跑、並行、交易失敗及恢復判讀|
|`03-static-validation.md`|本輪已執行的本機靜態檢查證據與限制|

## 匯入範圍與依賴

|資料表|此版本預期新增筆數|
|---|---:|
|HC_RULESET|1|
|HC_EXAM_DEF|28|
|HC_LOCATION|5|
|HC_CHECKPOINT|43|
|HC_OFFERING|43|
|HC_EXAM_RULE|28|
|HC_TRAVEL_TIME|4|
|合計|152|

這些是本次版本的筆數，不假定正式庫其他版本為空。執行順序：RULESET → EXAM_DEF → LOCATION → 每站 CHECKPOINT、OFFERING（43 組）→ EXAM_RULE → TRAVEL_TIME。使用既有 SQ_RS、SQ_ED、SQ_LO、SQ_CP、SQ_OF、SQ_ER、SQ_TR 發號；實際 ID 不固定。版本鍵為 `TCHR2026_608BA873D2379FB0B04A`。

寫入僅限這七表；不建立場次、受檢任務、日曆、legacy 對照、Migration batch 或 V2.1 排程資料。老師站號／名稱／分鐘依原檔保留，類別正規化及 HARD／SOFT、MRI 腹部變體、PET 未知位置請逐項審閱來源清單。

## SQL Developer 人工執行順序

1. 人工核閱本套件與 `01-source-manifest.md`，確認內部代碼、來源檔與正式 DDL 的版本。原檔為 UTF-8 BOM、LF 換行，SHA256 應為 `0460494096178B1E0A3D86339E76EC534E9E16BE7344DA1B05EB341ECD67E0D6`。可在 PowerShell 以 `Get-FileHash -LiteralPath 'D:\HealthCheckAssistant_V1_Latest\docs\v2\reference\checkpoint_utf8.txt' -Algorithm SHA256` 核對；不要重存來源檔而改變 BOM／換行。
2. 保留本套件原始副本，在完整執行副本的 `01_import_settings.sql` 填 `HC_IMPORT_APPROVAL = IMPORT_TEACHER_DRAFT_HEALTH_CHECK_ORCL`，以及 `HC_IMPORT_OPERATOR_REF = 實際操作者識別`。操作者欄須使用 1～100 字元 ASCII 英數或 `_ . @ -`，不可使用 UNSET、空值、引號或替代變數符號。不得填虛構人員；後續驗證保持同一原匯入者識別。此核准僅允許 DRAFT 匯入，不是 G01 發布核准。
3. 使用全新、專用的 HEALTH_CHECK 連線／工作階段，確認 SESSION_USER、CURRENT_SCHEMA 為 HEALTH_CHECK，DB_UNIQUE_NAME、CON_NAME 為 orcl，ISDBA FALSE，無 proxy，也沒有其他待提交業務交易。一次只由一位操作者匯入，執行期間不要由其他工具改寫這七張定義表。套件不替其他工作階段加上應用程式寫入鎖。
4. 可先以 **F5／執行指令碼（Run Script）** 執行 `10_precheck_readonly.sql`。它以唯讀交易檢查後 ROLLBACK，且不消耗 sequence。錯誤或缺少套件權限都須停止處理，不要略過檢查、補授廣泛權限或改成通過。
5. 重新開啟專用工作階段，以 F5 執行 `00_import_driver_DRAFT.sql`。整個副本維持相同資料夾結構，讓 `@@` 正確找到同目錄腳本。不要以 Ctrl+Enter 分段／選取 INSERT 執行；設定檔會由入口內部載入，不依賴先前 F5 留下的替代變數。入口會再次執行 10，20 區塊內也會在任何 NEXTVAL／INSERT 前再次檢查。
6. 保存完整 Script Output，檢查所有 ORA、PLS、SP2、檔案開啟及用戶端錯誤。入口末尾 PROMPT 或「COMMIT is next」不是完成憑證。若中斷、錯誤或提交結果不明，依 `02-rerun-and-failure.md` 判讀，不要盲目重跑。
7. 成功返回後，以全新專用工作階段 F5 執行 `40_validate_driver_readonly.sql`，確認本版本 152 筆及每個來源值、關聯、未知值、審計欄位皆符合。它內部執行 30 的唯讀驗證；保留同一原匯入者設定及輸出，作為提交後驗收證據。

**不要再次執行 Phase 02B 建表入口或其「首次部署資料須為空」驗證。** 匯入後資料不為空是預期行為，Phase 02C 應使用本套件 30／40 驗證。現有版本已存在時匯入一律拒絕；如需確認已成功的版本，只執行 40。

## 驗收與待確認事項

匯入驗收要求：新工作階段逐欄核對通過、版本為 DRAFT、核准欄位仍空、七表各版本筆數符合上表，且無部分資料。SQL 不更新 V1；本輪未在正式庫核對 V1 38 筆或其他程式的並行變動。

G01 發布守衛、日曆／規則發布驗證及後續服務流程尚未實作；不可將本版本改標 APPROVED。容量、資源需求、營業結束時間、SOFT 罰則、完整站對站路徑、移動起點／反向時間、PET 位置、一般 MRI 的腹部適用性仍待確認。08:00 是已知開始時間；中午前及腹超 09:30 前是建議完成時間，不是自行設定的關站時間。沒有建立足夠資料的健檢場次，不能宣稱可完整排程。

本套件僅使用 USER_*、SYS_CONTEXT、Oracle 19c 標準函式／套件，不查 DBA_*／V$，不要求 HEALTH_CHECK 額外取得廣泛系統權限。如環境撤銷標準套件權限，交由管理員釐清後重新審核。Oracle 實際編譯、權限、字元集、資料及 SQL Developer 版本的執行行為仍未驗證；本輪完成後停止，等待人工確認。
