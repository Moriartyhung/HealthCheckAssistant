# HEALTH_CHECK_TEST owner依賴、映射與靜態驗證

日期：2026-10-18。**沒有Oracle連線、SQL執行或Migration；以下結果只代表本機檔案檢查。** 原12份SQL及上層6份文件保留，所有新產物只在health-check-test目錄。

## 1. 原12份SQL owner依賴盤點

下列次數為原檔全文中完整HEALTH_CHECK單字的字面出現數，含comment／literal，不冒充SQL AST或實際存取次數。USER_ catalog同樣依賴登入owner，不能僅替換CREATE TABLE前綴。

| 原檔 | owner字面次數 | 依賴及測試映射 |
| --- | --- | --- |
| 00_driver_DRAFT.sql | 0 | 原本間接include正式版；test改載入test settings及本目錄guard／六版本，預設拒絕。 |
| 00_execution_guard.sql | 2 | 原owner／CURRENT_SCHEMA文字硬編碼；test精確鎖HEALTH_CHECK_TEST，拒proxy／DBA／role／額外system privilege／正式物件grant／DB link／synonym／trigger／跨owner FK。 |
| 10_precheck_readonly.sql | 10 | 六次固定業務SELECT及USER_ catalog是owner綁定；全部映射test，先guard，V$版本／parameter查詢移到admin inventory，fixture counts不冒充正式資料。 |
| 20_validate_schema_readonly.sql | 40 | USER_ catalog依session，FK R_OWNER literal及22個空表COUNT需映射；291欄／526約束／43索引／20sequence登錄保留，先test guard。 |
| 30_reconcile_v1_readonly.sql | 21 | 業務表、owner輸出及session／schema literal全映射test，先guard，逐列hash與metadata策略不變。 |
| 40_guard_diagnostics_readonly.sql | 34 | 所有JOIN及owner literal映射test，先guard；不提供跨Schema資料來源。 |
| V2000_001_tables.sql | 23 | 22個CREATE TABLE的owner映射test；291欄含MODE引用與UTC虛擬欄保持。 |
| V2000_002_keys.sql | 60 | 全部ALTER TABLE映射test，PK／UK名稱與欄序保持。 |
| V2000_003_checks.sql | 194 | 193個ALTER TABLE映射test；CHECK內容／NULL分支保持。 |
| V2000_004_foreign_keys.sql | 93 | child與parent REFERENCES全部映射test，含自有V1六表父鍵；46FK與F_SE_02最後保持。 |
| V2000_005_indexes.sql | 87 | CREATE INDEX與ON table兩邊映射test；8條件唯一／35 FK前導索引內容保持。 |
| V2000_006_sequences.sql | 21 | 20個CREATE SEQUENCE映射test；發號參數保持，無NEXTVAL。 |

映射策略：先對原檔完整owner單字轉成HEALTH_CHECK_TEST，確保DDL、REFERENCES、業務SELECT、R_OWNER、session及schema literal一致；相對include固定落在本套件，不跳回正式版本。constraint／index／sequence名稱在不同owner可重用，不擅自改名而破壞驗證清單。

六個V2000版本除測試標頭與owner映射外相同。四個原唯讀檔另加test guard；precheck移走需要catalog權限的V$VERSION／V$PARAMETER到DBA唯讀檔。新driver以本目錄settings／guard載入，沒有連線命令或登入密碼。新的guard中HEALTH_CHECK字串只用於檢查／拒絕正式授權，不是正式表查詢。

## 2. 安全界線與尚未驗證

test owner只有CREATE SESSION／CREATE TABLE／CREATE SEQUENCE與有限quota，無role／ANY／正式物件grant。guard比對session與current schema、非DBA／非proxy、DB_UNIQUE_NAME／CON_NAME、旗標，並檢查SESSION_PRIVS／SESSION_ROLES、可見的正式owner物件／欄授權、DB links／private synonyms／triggers與跨owner FK。原上層guard不能拿來代替本套件。

新V1 DDL全部明列test owner，六個FK也只指向test自有表。V2新FK含原本PATIENT、CHECK_STATION、EXAM_ITEM、CHECK_CONFIRMATION引用，都已變成test owner的獨立表，不依賴正式Schema。沒有SELECT正式表、CTAS、database link、CREATE SYNONYM或CONNECT命令。

[Oracle 19c ALL_TAB_PRIVS](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_TAB_PRIVS.html)涵蓋可見的使用者／role／PUBLIC grants；另檢查[欄位授權](https://docs.oracle.com/en/database/oracle/oracle-database/19/refrn/ALL_COL_PRIVS_RECD.html)。這些防護不能憑空排除DBA、database triggers、代理授權與其他外部writer；DBA必須先盤點適用trigger body／權限／proxy設定及共享資源影響。若發現正式grant或未排除外部副作用，先停止，不能藉由自動撤銷正式權限來通過。

DB／PDB、tablespace／TEMP、quota、profile／密碼及Oracle實際metadata都未知，所以所有執行設定仍UNSET／NOT_AUTHORIZED，沒有硬填環境值。清理範本只准固定test owner，且先檢查其他Schema的FK、依賴、synonym與所有instance test session；仍須人工核可且不被driver include。

## 3. V1基線與資料裁決

本機database/health_check_schema.sql的六表20個欄位／型別逐欄對照通過。預設PATIENT_EXAM.STATUS='PENDING'、CHECK_CONFIRMATION.CREATED_AT=SYSTIMESTAMP保留；其餘PK／FK／三個CHECK邏輯保留。實體storage／tablespace匯出細節不搬入測試帳號，由test預設tablespace承接；不能當正式匯出還原。

14個顯式NOT NULL＋3個業務CHECK為預期C17，六個PK／六個FK另計；四個單欄PK的隱含非空不另加具名C。實際Oracle約束數仍須人工執行10確認，不符合即停止。

本機原seed不足人工回報筆數，改用獨立合成38列：PATIENT3、CHECK_STATION5、EXAM_ITEM5、EXAM_PREREQUISITE4、PATIENT_EXAM12、CHECK_CONFIRMATION9。已用純Python資料檢查鍵唯一、FK父列存在、前置不自指、完成狀態／時間分支相符及已用碼不早於建立時間；這不是Oracle INSERT已成功。

fixture明確以TEST文字及TP／TS／TE代碼標示；固定2000年時間與08:00～09:00窗只為V1測試，絕不填入V2 teacher ruleset。沒有正式資料或站點容量／未知路徑／V2結束時間seed，也沒有將歷史開始時間造出來。

## 4. 本機靜態驗證證據

本機只用Python／PowerShell讀寫檔案，未啟動SQL Developer／SQL*Plus或Oracle driver。核對命令退出碼0：

- 24份SQL：原12份映射副本＋12份準備／設定／驗證／admin輔助SQL；無自動執行器。
- V1SourceTables=6、V1ColumnsMatched=20、Errors=[]。
- V1Tables=6、V1ExplicitNN=14、V1BusinessCHECK=3、FixtureRows=38；3/5/5/4/12/9皆一致，鍵／關係／狀態／時間檢查Errors=[]。
- V2Tables=22、PK=22、UK=37、FK=46、CHECK=193、NN=228、ExplicitIndexes=43、Sequences=20。
- 全部業務SQL無正式owner限定參照；沒有CONNECT（階層查詢CONNECT BY不是登入命令）、DB link／synonym／CTAS。所有include存在且解析在本套件內。非admin檔案沒有GRANT／DROP／CREATE USER。
- CREATE USER／GRANT只在admin建立範本；DROP USER只在admin清理範本，目標固定HEALTH_CHECK_TEST。setup／migration／驗證入口皆不include admin目錄。
- 正式候選12SQL及上層6文件hash不變；未改02A、reference、V1原DDL／seed或Spring Boot／Web／Android。
- 最終完整性核對：OriginalFilesUnchanged=18、SQLHashesVerified=24、SQLFiles=24、MarkdownFiles=4、BrokenLinks=[]、Errors=[]；最大輸入行633字元，最大受檢PL/SQL區段415行／32727 UTF-8 bytes，低於本套件採用的500行／40000 bytes保守掃描界線，仍非client實測。
- Phase 02B以外799個受檢原有檔案（排除既定build／dependency目錄）的path＋SHA-256摘要仍為`C69A0486EA6E34F4209DAC25D6FF4DF712DD2F06515F381A9F3816D736D17A01`，與既有基準一致。Oracle的語法、編譯、C17及555總約束、實際guard、Script Runner相對路徑／設定生命週期、備份／清理行為一律仍未實測。

預期人工執行結果為自有V1六表＋22個V2空表＝28表，P28／U37／R52／C438＝555約束、20sequence。20詳細assert與50總體驗證都通過、V1 before／after逐列hash及metadata完全相同後，才能稱「空表Migration驗證通過」。仍不代表現場、adapter、雙寫互斥或G01～G08交易規則已實作。

## 5. 原12份SQL與測試映射副本SHA-256

| 檔案 | 原候選（不變） | test副本 |
| --- | --- | --- |
| 00_driver_DRAFT.sql | `9C7E9E8FC1C3DF3B8F741406B56FD4BAED22353A2A3CD66D672D141540FF4E21` | `DEDABCCEC671BF8C73AEFBD6AC480C9ABF371FECBE0814C66A3B9C8F43439068` |
| 00_execution_guard.sql | `F0523F9989E08D3BA4E9D3255EDBFA500A43253A0CF3F4A16B13FDEA344E956A` | `0876EE036A2376462365F9E56432ADBF047CD54FBC7A5C7AA0500436A1CF45D2` |
| 10_precheck_readonly.sql | `6A3D907B33916BB6102840ED5034CBE4FF8DC62056BE5303FFFDC477798C6772` | `3E3ADF1D10514AD895876EBC41E7348186D3C58C9237E106D4BCD74DAA44E89E` |
| 20_validate_schema_readonly.sql | `5E3A7354AC31BD9817B8758D00820154FDE6C786A7D5BEF488863224B1A08F85` | `88AD771082F7182CA1BC600F7DA1D660356F6B19285C3E4BB1E07BDCE205140A` |
| 30_reconcile_v1_readonly.sql | `801A8EE71A3D45AF5529CFF57D647D1C433973A3F6111EDA7A404B6E323D870C` | `A0D301D4AB379B67005BC81F69987E176A96586BBDBD903FB174843E13CADE28` |
| 40_guard_diagnostics_readonly.sql | `FDF33531589456B2021F659CFD63EEA16C0011776B1E9D545C8988F1AE574400` | `A79B71CDD4B08DFA7336F68DA004CD965AA6B020DBB1E766338444497BA33C89` |
| V2000_001_tables.sql | `4B3F5EA21647F9470EBA4316EC752B51B405B02C5B39793690FE3779FB05722D` | `9209B4E88799BD2F5A679BBC5D74FB9999125C330009BC9811CEFAEC24EEAFDE` |
| V2000_002_keys.sql | `7A471DE064AC60C93ECDD3D902D054D97C4DD23CD085D64C70917022696CCC6A` | `EFF728ED492FFE45615D42AE8E386C6BFE693F2CE36FDA699FC55F651BC90C7F` |
| V2000_003_checks.sql | `D67FBBBC48DCEDE9D89DC41C336FAFCBED9F048AFDA4518111D05B52C417E470` | `83E1368991A47175191E539CC11964F22C398281EA510DA7F3BDD0A9A6A17142` |
| V2000_004_foreign_keys.sql | `EFDD766F4AFD33E694C5BB1F8A4C7172A1D18E9498CC4ABF6EF335C3D31FE051` | `CF5D574FE619BD5B6BF8A8B8DDCEC12EC0B77C01451BEA1280F3ACF3B1D0DC2B` |
| V2000_005_indexes.sql | `1DB871AC22BE1C11B0A241CFC71B4323A11E80BF86404DF2152CD4030DBD12DA` | `D271CAA7C35B86255056A18046CBCF3E47799D906570AA49E9C0C21C89F92CAE` |
| V2000_006_sequences.sql | `17C849DF6B61E92F739AA3367B3176A887EA05763F9F8B4F4FDD886D9934DF22` | `6ADB0037AFC680589D382A70447F5224A43DDA2BCC2D3BB7ABAD8A82EFE7C44A` |

## 6. 額外SQL SHA-256

| 新輔助SQL | SHA-256 |
| --- | --- |
| 01_test_settings_DRAFT.sql | `BB349B5228D4C5B2A349E1A07EF4D471CD6D83AC08AEAE96DF9B3A7C655A6FEA` |
| 02_prepare_v1_DRAFT.sql | `705BA3AFB89B54945669D45B0139166DCA85D444B51688F202C4CA93EF7BB976` |
| 03_capture_v1_before_DRAFT.sql | `37AC2D6055EA81512AE60B48ED657FA5A546426976E625699FCC8E5AABE1A222` |
| 04_validate_after_DRAFT.sql | `42458CF2692B29F70A79446AD8C64487C62C59BD8FE78D7608A9A06647508CB6` |
| 11_v1_schema_TEST.sql | `E39C7066E80B44BA0DF0B5F2E694B2E030287A99442032E7D1BEAFAA9C7A7555` |
| 12_v1_fixture_TEST.sql | `D6ECA8084AB00AF1828B4F0807CBE8B507A21B505A0D694F56487D7A0C97AE40` |
| 50_validate_test_isolation_readonly.sql | `265A15E98F3BE2D9E507B7B7D1EEB573DDF33CDF1417D754DFB42E0AE373BB33` |
| admin/00_admin_guard.sql | `A66F8968D73D4E9B99488E7B0DE25252AF49C50F95C2032D179799AA3ECE5ADB` |
| admin/00_inventory_readonly.sql | `D4F51B74FC530CE2C45B786E9A45AE4590AA8F16AA8B7E8271997008E9D02002` |
| admin/01_admin_settings_DRAFT.sql | `B6CA782966947AD7D7F5BC88E24E286A73DD70F08716FACA01F51BE67EE2515A` |
| admin/02_create_test_user_DRAFT.sql | `11F278F8716B41A59783B3C47B7BB529174B420FA58D5219358CB4421B2BE744` |
| admin/99_drop_test_user_DRAFT.sql | `7D099D526F94E9D3A8E2C880AFE2F5183E97EABF047CE776609C083C52508BC1` |

工作副本的settings／admin action／帳密／DB識別值一旦人工修改，必須另記工作副本hash與核可，不可宣稱與上列預設拒絕版相同。此清單不是Migration版本已在Oracle執行的證據。

## 7. 結論

測試套件可交人工審查與依README操作；**本輪尚未建立HEALTH_CHECK_TEST、未執行V1匯入、V2建表、對帳或清理**。執行前須核可test帳號／權限／PDB及DDL trigger影響。完成檔案準備後停止，等待人工執行。

