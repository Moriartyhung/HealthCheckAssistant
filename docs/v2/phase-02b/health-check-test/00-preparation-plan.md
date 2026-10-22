# HEALTH_CHECK_TEST 測試環境準備計畫

> For agentic workers：本輪只產生檔案，不連線或執行SQL；人工執行須依README逐步核對。使用者已指定本輪完成可人工執行的準備套件，無須再為檔案產生另設批准步驟。

**Goal:** 在既有19c的獨立HEALTH_CHECK_TEST建立自有V1基線及V2.0空表測試版本。

**Architecture:** 原12份SQL原封保留；另產同檔名的owner映射副本。DBA帳號建立／清理與test owner建表分離，所有執行預設拒絕。V1採本機DDL的邏輯結構與明確標記的合成fixture，完全不從正式庫查取資料。

**Tech Stack:** Oracle 19c／SQL Developer F5 Script；本輪僅本機檔案工具與Python靜態核對。

**Spec:** 使用者本輪八項要求、02A最終字典／07及02B最終SQL審查。產物限本新目錄。

## Global Constraints

- 不修改原SQL、V1原件、02A或產品程式；禁止自動執行任何SQL。
- 所有業務DDL／DML／FK／驗證資料來源固定HEALTH_CHECK_TEST；不得CONNECT、DB link、synonym或CTAS讀正式表。
- test帳號只有CREATE SESSION／TABLE／SEQUENCE及明確quota，不給ANY、DBA或目錄讀取role。
- teacher未知容量、路徑、關站資料不填入V2；合成V1測試資料不冒充老師或正式資料。

## Review Focus

錯owner／空DB身份旗標須拒絕；既有test帳號／局部建表不可盲重跑；PUBLIC／role授權及DDL trigger副作用待DBA核對；C=17依PK隱含非空與14個顯式NN分別檢查；測試清理絕不放進migration driver。

## 工作與證據

- [x] 掃描原12SQL所有owner／catalog／guard依賴並留hash。
- [x] 產生映射副本、測試guard、V1自有結構與3/5/5/4/12/9合成fixture。
- [x] 產生預設拒絕的DBA建立／清理範本及F5操作／驗收說明。
- [x] 本機核對owner、FK、數量、fixture完整性、include及原件hash，登錄結果。
- [ ] 人工核可DB／PDB／tablespace／quota／密碼及DDL trigger；人工執行（本輪不做）。

Ruling：本機seed只有2名病人、8項任務且沒有核對碼，不能假稱符合人工回報。另造可辨識TEST_*的合成fixture補足測試基線，原seed不改，無正式資料匯出。

Ruling：test owner不授catalog權限；原precheck中的V$VERSION／V$PARAMETER移至DBA唯讀盤點，test版使用DBMS_DB_VERSION及自有catalog，實際compatible等由DBA保存證據。
