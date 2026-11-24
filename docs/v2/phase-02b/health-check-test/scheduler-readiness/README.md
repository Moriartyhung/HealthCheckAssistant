# ORCL 排程測試 Schema 手動安裝草案

已核對目標為 DB_NAME=ORCL、DB_UNIQUE_NAME=orcl、CON_NAME=orcl。首次建帳以 SYS、角色 SYSDBA、管理服務 SYS$USERS 執行。其餘步驟使用專用帳號與 Default 角色。連線工作階段回報 ORCL 或 SYS$USERS 均可，仍須通過資料庫、容器及身份防護。三個帳號已由使用者確認為 OPEN。2026-11-18 使用者已完成四個階段，詳見資料庫開發日誌。以下保留部署及驗收操作供日後使用。

在完整的 health-check-test 目錄保留相對路徑，使用受保護的工作副本。任何包含子腳本的入口，執行前都要設定下文的絕對根目錄。SQL Developer 每步用該帳號開啟對應檔案，按 F5 執行整份指令碼，查看指令碼輸出是否有錯，再進下一步。發現錯誤時停止。勿使用 Ctrl+Enter 逐句跳過防護。

| 階段 | 登入 | 工作 |
| --- | --- | --- |
| 01 | SYS，角色 SYSDBA（僅此階段） | 核准後把 HC_ACCOUNT_APPROVAL 設為 APPROVE_SYSDBA_CREATE_ORCL_SCHED_TEST_USERS。以安全密碼替換兩個佔位符，依下方的密碼注意事項操作。建立兩個帳號。 |
| 02 | HEALTH_CHECK_TEST | 設 HC_EXECUTION_APPROVAL 為 TEST_SCHEMA_REVIEW_APPROVED、HC_ISOLATED_CONFIRMATION 為 ONLY_HEALTH_CHECK_TEST。在工作副本設定 HC_EXPECT_DB_UNIQUE_NAME 與 HC_EXPECT_CON_NAME 為已確認的 orcl。建空的 V1 外鍵依賴與 22 張 V2 表、約束、索引及序號。預期 v2_table_count 為 22。 |
| 03 | HEALTH_CHECK_TEST | 在工作副本沿用階段 02 的四項設定，另設 HC_READ_APPROVAL 為 GRANT_SCHED_TEST_READ，僅授予排程 Repository 使用的 14 張表 READ。 |
| 04 | HC_SCHED_TEST_RO | 驗證有效系統權限、角色與物件 grants。逐表執行零列 SELECT，並要求正式表零列探測被拒絕。 |

USERS 配額 100M 作為空 Schema 與少量合成資料的起點，TEMP 須由管理者確認。reader 的 USERS 配額為 0。禁止以現有正式 owner 執行安裝，也不能匯入正式病人資料。Oracle DDL 與 GRANT 會提交各自的變更。失敗時前面完成的步驟可能已生效，應盤點實際物件及權限再決定續作。

不要將含密碼的 SQL 存在版本庫、聊天或輸出紀錄。使用受保護的本機工作副本，並注意 SQL Developer 的 SQL History 可能記下建帳語句。由管理者按本機的憑證及紀錄政策處理。若無法安全執行，先停在預覽。請使用兩個不同的密碼，長度 16 至 30 字元，以英文字母開頭，其餘使用英文字母、數字、底線或 #。這是本草案用於安全組字的限制，密碼仍須符合本機 Oracle profile 政策。

04 透過有效權限及物件 grants 驗證寫入隔離，不執行 DML，也不把唯讀交易本身視為帳號權限證據。正式探測僅測一張表，其他正式物件以 grants 查核。空資料部署只驗證物件和權限。實際排程資料驗收需要另外核准的合成資料與身份授權。

## ORA-20403 後重新執行階段 02

若測試 owner 仍為空 Schema，重新取得完整、更新後的 health-check-test 目錄，包含父層的 00_execution_guard.sql。確認 ALL_TAB_PRIVS 的該筆預期資料為 TABLE_SCHEMA、TABLE_NAME、GRANTOR 均為 HEALTH_CHECK，TYPE 為 USER，GRANTEE 為 PUBLIC，PRIVILEGE 為 INHERIT PRIVILEGES，GRANTABLE 為 NO。若欄位不同，先保留輸出並停下查證。用 HEALTH_CHECK_TEST 的 Default 角色與新工作表執行階段 02，成功後才進入 03、04。帳號已存在，從階段 02 接續。

此例外僅處理 Oracle 預設的使用者物件 grant。呼叫者權限程式仍涉及繼承風險，避免由正式帳號呼叫測試程式。共用防護會阻擋測試 owner 內的 AUTHID CURRENT_USER 程式單元。 [Oracle 19c 權限繼承](https://docs.oracle.com/en/database/oracle/oracle-database/19/dbseg/controlling-invokers-rights-privileges-procedure-calls-and-view-access.html)

## 六張空 V1 表已建立時續作

原先的相對巢狀引用在使用者的 SQL Developer 工作階段載入了非測試版防護。現行測試套件所有引用均從 HC_PHASE02B_SQL_ROOT 指向 phase-02b 下的 health-check-test 實體檔。請將變數指向實際工作副本的 phase-02b 目錄。先核對該目錄及引用檔都存在。歷史的 02_prepare_v1_DRAFT.sql 缺少獨立合成 fixture，現會在 DDL 前停止。它不適用於此空基線。

1. 用 HEALTH_CHECK_TEST、Default 角色開新的 SQL Developer 工作表，保持測試 owner 無其他操作。
2. 開啟 02_resume_v2_after_empty_v1.sql 的工作副本，設定 HC_EXECUTION_APPROVAL 為 TEST_SCHEMA_REVIEW_APPROVED、HC_ISOLATED_CONFIRMATION 為 ONLY_HEALTH_CHECK_TEST。設定兩個資料庫識別欄位，並將 HC_PHASE02B_SQL_ROOT 改為工作副本中 phase-02b 的絕對路徑。
3. 按 F5。腳本先驗證六張空表、20 欄、約束及 PK 索引，要求目前只有這六張表與六個索引。成功後執行 V2 六個 DDL 階段及 V2 唯讀驗證，最後顯示 V2_TABLE_COUNT 為 22。若出現任何錯誤或缺少完成訊息，停止並保留第一個錯誤。DDL 可能已隱含提交，先盤點物件再決定續作。
4. 階段 03 使用相同的 DEFINE HC_PHASE02B_SQL_ROOT 設定，它會以絕對路徑載入共用測試防護。階段 04 是獨立腳本，使用 HC_SCHED_TEST_RO，沒有巢狀引用。

## 已存在 28 張表時改做唯讀驗收

若續作回報 ORA-20630 且物件清單已有 28 張表，請停止重跑部署。用 HEALTH_CHECK_TEST、Default 角色開新工作表，執行 02_verify_existing_empty_deployment.sql。先在工作副本設定與階段 02 相同的四項設定及 HC_PHASE02B_SQL_ROOT，再按 F5。最後出現 PASS: EMPTY TEST SCHEMA ACCEPTED. PROCEED TO STEP 03. 且輸出無錯時，從 03 接續。若任一檢查失敗，保留第一個錯誤再查證。驗收只讀取資料字典與表筆數，不建立、刪除或修改物件。
