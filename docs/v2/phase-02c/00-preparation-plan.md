# Phase 02C 正式資料匯入準備計畫

> For agentic workers：本輪只新增SQL與文件，不連線Oracle、不執行匯入或Schema操作；完成本套件後停止，等待人工確認。

**Goal:** 依checkpoint原始43筆與02A老師11條規則，準備七張V2定義表的DRAFT匯入。

**Architecture:** 固定來源hash與版本鍵；INSERT-only，用七個既有sequence發號。單一匿名區塊完成前置、全部INSERT、逐欄驗證後才COMMIT；任何例外ROLLBACK並RAISE。重跑同版拒絕，不MERGE覆寫。

**Tech Stack:** Oracle19c、SQL Developer F5；本輪僅本機檔案工具及靜態Python檢查。

**Spec:** checkpoint_utf8.txt、02A最終字典及07、02B production/V2000_001～006；實際建表結果依使用者人工回報，未由本任務查驗。

## 限制與審查焦點

不改V1／V2 Schema／產品程式，不建立V2.1。僅七張定義表；不新增場次、日曆、task、token、legacy映射或假capacity／demand／EDGE。RS一律DRAFT，未實作G01不可冒充發布。MRI腹部優先只套ABDOMEN，PET位置NULL。來源編碼／BOM／換行、同版與並行重跑、交易中client錯誤及sequence不可rollback皆須留證。

## 工作與待執行事項

- [x] 核對來源／hash／43站28類及正式Schema欄位／CHECK（僅檔案靜態核對）。
- [x] 生成七表152列清單、前置、原子匯入及事後逐欄驗證SQL。
- [x] 核對所有寫入目標、型別／FK／未知值、重跑與交易失敗路徑，記錄靜態證據。
- [ ] 人工核可來源、內部代碼與執行副本；SQL Developer手動執行（本輪不做）。

Ruling：RS.SOURCE_HASH保存原始UTF-8檔bytes hash（本檔含BOM、採LF，無CRLF），RULES_TEXT保存07§2.2十一條原文（LF連接、無末尾換行）；兩hash另衍生版本鍵，避免規則不同共用版本。SOURCE_REF保存兩來源與hash。

Ruling：只建5個已知Location、4列HINT。FROM_LOCATION_ID／MOBILITY_PROFILE都NULL；PET不建假地點。11F／7F／8F建物未知；10F「健檢中心」不推測為建築物名。
