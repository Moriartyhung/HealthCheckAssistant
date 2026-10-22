# Phase 02C 本機靜態驗證紀錄

日期：2026-10-18。只執行本機檔案讀取、Python 文字解析及 SHA256 計算；**沒有 Oracle 連線、SQL 解析引擎編譯、SQL 執行或 Migration**。以下「通過」皆指靜態核對，不取代正式資料庫驗證。

## 基準與核對結果

基準為 Phase 02A 最終資料字典及 `07-final-design-validation.md`、原始 `checkpoint_utf8.txt`，以及 Phase 02B 正式 `production/V2000_001`～`006` 實際腳本定義。正式庫已部署數量由使用者提供，未由本任務連線驗證。

|靜態項目|結果|
|---|---|
|SQL 檔案數|7|
|來源資料|43 筆，28 類；原始 bytes 749，UTF-8 BOM、LF、無 CRLF|
|SQL 內嵌 UNISTR 解碼與來源檔|逐 bytes、實體行號、站號、名稱、分鐘及 SHA256 相符|
|11 條規則|與 07 §2.2 原文 LF 連接、無尾端換行的內容及 hash 相符|
|目標資料|RS 1／ED 28／LO 5／CP 43／OF 43／ER 28／TR 4，總計 152|
|INSERT 欄位|七表共 85 欄，欄名與正式 CREATE TABLE 定義一致，欄位／VALUES 個數一致|
|寫入目標|僅七張目標表 INSERT；無 DDL、MERGE、UPDATE、DELETE 或 V1 寫入|
|發號|七個既有 sequence NEXTVAL；只讀檔無 NEXTVAL|
|交易|匯入唯一 COMMIT 位於完整驗證後；例外 ROLLBACK、RAISE|
|重跑|匯入前拒絕既有版本；U_RS_01 的 VERSION_CODE UNIQUE 定義另作 metadata 檢查|
|HARD／SOFT|首末關 HARD；20 類中午、腹超 09:30 及五類空腹優先 SOFT|
|未知資料|MRI 優先限定 ABDOMEN；PET 位置 NULL；容量／需求／罰則等不補值；四列 HINT 無假起點或反向 EDGE|
|前置／匯入／驗證三份 manifest|共同來源、預期資料與前置程序文字相同|
|系統物件與執行依賴|無 DBA_*／V$ 引用；@@ 相對檔案存在；核准預設拒絕|
|腳本行長|最大 407 個 ASCII 字元；最大腳本 366 行，29,280 bytes|

本機獨立解析另對五種記憶體內清單篡改作拒絕檢查：來源實體行號、分鐘、MRI 改成 ANY、PET 假設 8F、移動範圍被改。五例均被靜態比較器識別；這是來源清單核對，**不是 Oracle 約束或實際 SQL 防篡改測試**。

唯讀交叉審查未發現 Critical／Important 問題，確認型別／七表範圍、152 筆清單、來源語意與單一交易結構；後續補強 U_RS_01 精確 metadata 前置檢查，再次執行靜態核對通過。審查並未驗證 Oracle 編譯或 SQL Developer 實際行為。

## 檔案 SHA256

以下為交付原始副本；人工填寫 settings 後該檔 hash 會變更，需保存審核過的執行副本。

|SQL|SHA256|
|---|---|
|00_import_driver_DRAFT.sql|3110031FBB855FB3B66BCB39C9732055D64EEB9B1BE357E694FD0328528EE703|
|01_import_settings.sql|908CBD39200E1327F8E72C1B0866CB80A9F044FF3128496E2D685FF1BAF812DD|
|02_import_guard.sql|CAE723EDF87DF7E05D90F55B5A2E3B7B354F0AC9F15D2F23A6774D0B35DABE56|
|10_precheck_readonly.sql|A781143AB42E4CCB5C2B94745E8FE6237D2963E49D62C33362972B5868DEA57F|
|20_import_teacher_draft.sql|AC38A0CFD6AE80F8FB03430529CDFF7BFD492D440CBA4125B1BB85DCA77A762F|
|30_validate_import_readonly.sql|C7762D58B0D340B208BE5064C6B27C3E3C3639534F22DFFD02CF431DF561AE35|
|40_validate_driver_readonly.sql|A951B2EC4F3D08D7F1DE7CF64A032FB29A184CD16DBFC07FA98B899F076B4808|

## 範圍完整性

對工作區排除 phase-02c 新增套件及 node_modules、target、build、dist、.gradle、.tools、.git 後的 862 個既有檔案，比較作業前後排序絕對路徑＋各檔 SHA256 的 JSON 摘要：兩次皆為 `D242219D18D87EF2D43CEF8753BBB9DF0E407275AA745AF984BC4230B086E0DC`。被納入的既有文件、來源檔與產品檔案內容未變。

## 仍未驗證

Oracle 19c 真實編譯、正式 Schema 是否與腳本完全一致、當前列與 sequence 位置、字元集轉換、標準套件權限、連線身份、資料鎖及並行寫入、SQL Developer 指令支援、實際提交／失敗回滾都尚未實測。執行時由前置檢查與逐欄驗證攔截可檢測差異，不把靜態核對視為資料庫通過。526 約束數量並非所有約束定義的完整 fingerprint。

G01 發布驗證尚未實作，故僅交付 DRAFT 定義資料。缺少場次、容量、結束時間、完整移動矩陣、PET 位置及罰則等仍不具完整排程條件；本輪到此停止，等待人工審核與執行。
