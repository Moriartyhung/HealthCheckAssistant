# 正式入口來源對照與本機靜態核對

> 歷史紀錄：本文件記錄首次正式入口產生時的hash／呼叫路徑。後續使用者人工填入01核准設定；本輪ORA-00942修正新增owner專用10與DBA查核紀錄，正式入口已不再呼叫上層舊10。現行差異與證據見[06](06-precheck-privilege-fix.md)，不可用下列舊hash判定目前執行副本未修改。

日期：2026-10-18。**未連線Oracle，未執行SQL／Migration。** 本輪遵照使用者明確決定：正式HEALTH_CHECK／orcl直接部署，跳過獨立測試與額外備份，記錄回復風險接受。人工執行方式見[README](README.md)。

## 1. 差異及保留範圍

只新增production目錄的10份SQL與2份Markdown。原Phase 02B共46份檔案（含原隔離guard／driver、health-check-test全套）SHA-256逐檔不變；Phase 02A、V1 DDL／seed及產品程式不修改。

| 正式檔案 | 差異 |
| --- | --- |
| 00_driver_PRODUCTION.sql | 新入口，先正式核准／固定身份→共用原10前置→重查身份→001～006 |
| 01_production_approval.sql | 四個新HC_PROD_*變數，預設拒絕；不寫入隔離／test核准變數 |
| 00_production_guard.sql | 獨立正式核准語意；固定HEALTH_CHECK／orcl／orcl、非DBA／非proxy、空值拒絕 |
| V2000_001～006 | 正式標頭comment與guard include改為00_production_guard.sql；排除comment／include後，所有執行文字與原版本完全相同 |
| 02_validate_PRODUCTION_readonly.sql | 新唯讀入口，正式核准後共用原20／30／40，不建表、不填資料 |

原10_precheck_readonly.sql、20_validate_schema_readonly.sql、30_reconcile_v1_readonly.sql、40_guard_diagnostics_readonly.sql直接以相對路徑共用，沒有覆寫或調低門檻。正式V2000副本的原SQLERROR directive會在include正式guard後設為EXIT FAILURE；guard本身沒有CONTINUE或錯誤吞掉處理。

## 2. 本機檔案檢查結果

Python／PowerShell只讀文字及hash，不將SQL送給任何引擎：

- OriginalFilesUnchanged=46、ProductionSQL=10、UnchangedDDLVersions=6、Errors=[]。
- Tables22、PK22、UK37、FK46、CHECK193、NOT_NULL228、ExplicitIndexes43、Sequences20；FK最後為F_SE_02，無V2.1建表。
- driver include順序精確為01正式核准、00正式guard、共用10前置、00正式guard、V2000_001～006。所有include存在。
- 正式SQL不含任何ISOLATED_*旗標；原隔離guard及test guard均不修改，沒有將正式核准轉成隔離值。
- 四項HC_PROD_*皆TRIM／NVL處理，預設值不能通過，operator／change ref需簡單可信ASCII識別碼。DB／container固定ORCL比較，owner固定HEALTH_CHECK。
- 新SQL沒有V1 DDL／DML、seed、DROP／GRANT／CONNECT或自動回復。六個DDL版本的表／欄／鍵／CHECK／索引／sequence執行定義全部保持。
- WHERE／CHECK中的單詞、括號及include可再做文字掃描；這不代替Oracle parser或實際環境／client驗證。權限／quota／基準筆數漂移／DDL trigger仍可能使正式執行失敗。

本輪僅解除入口核准模式阻礙，不宣稱DDL已於Oracle19c成功，亦不宣稱SQL Developer可攔截所有SP2／client錯誤。任何已提交DDL無法由ROLLBACK整批撤回；跳過測試與額外備份的風險按使用者決定記錄，不藉核准字串消除。

## 3. SHA-256

「原檔」是上層同名候選版本（若存在），僅作定義來源參考；hash不同是標頭與guard include的明列差異，不表示DDL定義改變。正式入口／防護為新增，沒有拿原隔離guard改寫覆蓋。

| 檔名 | 原檔SHA-256 | 新正式檔SHA-256 |
| --- | --- | --- |
| 00_driver_PRODUCTION.sql | —（新增正式入口／防護） | `89A7FD79AD6F3424E19FB8C400197DDF488F14ECC4A4018F63A8023D8F9821A2` |
| 00_production_guard.sql | —（新增正式入口／防護） | `ED54156D8E4C773850DA310FDA17B189E8A0E6486D95D7D0B5202FAF30F830DB` |
| 01_production_approval.sql | —（新增正式入口／防護） | `4F387B409791B99C285C89C819620DDCDFE7FF558EEB21A57E83F7E7BA2C3B4F` |
| 02_validate_PRODUCTION_readonly.sql | —（新增正式入口／防護） | `33E79D480F20F9F30F8F54DAAF4F1C82B2F825D546A0F968FEF9AAD57A6CC434` |
| V2000_001_tables.sql | `4B3F5EA21647F9470EBA4316EC752B51B405B02C5B39793690FE3779FB05722D` | `475181D03EABC54978C0EA641B615FDBD886F0EE5C03759E847E39091990A523` |
| V2000_002_keys.sql | `7A471DE064AC60C93ECDD3D902D054D97C4DD23CD085D64C70917022696CCC6A` | `EB2F18DAB4E17C971AC3BA4D0E1C79592676F48E450B16CBBCA6002D0533B256` |
| V2000_003_checks.sql | `D67FBBBC48DCEDE9D89DC41C336FAFCBED9F048AFDA4518111D05B52C417E470` | `C606026E58422C4263AD064ED1BD1C7C8686C502A6DA9FC6C08160D8DE1B8011` |
| V2000_004_foreign_keys.sql | `EFDD766F4AFD33E694C5BB1F8A4C7172A1D18E9498CC4ABF6EF335C3D31FE051` | `1418606131A74EF2991C7381C8DA15D282274C82DD7CCDB77937FA0A0C8E5A09` |
| V2000_005_indexes.sql | `1DB871AC22BE1C11B0A241CFC71B4323A11E80BF86404DF2152CD4030DBD12DA` | `FC405213533C16F0F3A797EAD112688FE9A0AAA0A41A54AB582CA98AC35DF485` |
| V2000_006_sequences.sql | `17C849DF6B61E92F739AA3367B3176A887EA05763F9F8B4F4FDD886D9934DF22` | `921ABFB2D256E685F850735EB137330F7E86F7D4C64053ADBE8DFAEC53D7A37A` |

人工修改核准設定之後，須另記執行副本hash；上列是預設拒絕模板的hash。保留本目錄與上層共享唯讀檔的相對位置，避免誤用其他版本。

## 4. 停止點

靜態檔案核對可供人工執行準備參考。沒有Oracle SELECT／DDL／DML、正式部署、Migration、備份或資料回復動作。本輪完成後停止，等待人工執行。

