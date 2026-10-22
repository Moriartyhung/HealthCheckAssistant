# 重跑防護、失敗處理與回復判讀

## 版本與並行

版本鍵同時取決於原始 checkpoint bytes 的 SHA256 與 11 條規則正文 SHA256；兩者的來源與推導見 `01-source-manifest.md`。相同版本只允許新增一次。前置檢查及匯入區塊均要求該 VERSION_CODE 不存在，無論既有版本為 DRAFT、APPROVED 或部分資料，都拒絕匯入；不使用 MERGE 覆寫、不自動略過既有版本，也不自動刪除重建。

先查不存在不能防止競爭。前置檢查另外確認正式 `U_RS_01` 為 HC_RULESET.VERSION_CODE 的非延遲、啟用且已驗證 UNIQUE 約束。兩工作階段同時通過存在性檢查時，第一筆 RULESET INSERT 的 UNIQUE 約束負責阻擋重複；另一筆可能等待後失敗，其交易回滾。這不保證整個期間其他工作階段不會改動資料，仍應單一操作者且避免定義資料的並行寫入。

版本鍵或來源需變更時，應重新產生與審核整套清單及驗證，不得只手改鍵以繞過重跑防護。正式匯入副本僅填人工核准與真實操作者識別。

## 原子交易及停止條件

20 的單一匿名 PL/SQL 區塊包含來源驗證、再次前置、全部 152 筆 INSERT、逐欄驗證；全部通過才在區塊最後執行唯一 COMMIT。例外處理為 ROLLBACK、RAISE。SQL 內沒有 DDL、中途提交、自治交易或逐筆吞掉錯誤。核對失敗不可作為整批成功。使用全新專用工作階段，避免 ROLLBACK／COMMIT 影響其他未完成交易。

入口及子腳本皆配置 `WHENEVER SQLERROR EXIT FAILURE ROLLBACK` 與 `WHENEVER OSERROR EXIT FAILURE ROLLBACK`。但 SQL Developer F5 對 SQL*Plus 指令的支援依版本而異，SQL*Plus 的 SQLERROR 本身也不攔截所有 SP2／用戶端命令錯誤。因此不能宣稱入口能保證攔截所有客戶端錯誤：人工必須完整檢閱輸出，檔案缺失或異常即停止；不得手動跳到後續 INSERT。所有寫入與提交集中單一區塊，降低多檔案分段交易的風險。

只讀前置及事後驗證使用 READ ONLY 交易並 ROLLBACK，不執行 NEXTVAL。sequence 遞增不受交易回滾保護，即使整批 INSERT 回滾仍可能留下號碼缺口，這是 Oracle 正常行為；不得重設 sequence 或補造 ID。匯入前 sequence 小於等於現存 MAX(PK) 時停止，修復需另外審核，不在本套件 ALTER。

## 發生異常後

|觀察|人工處理|
|---|---|
|核准、環境、來源或 Schema 前置失敗|停止；保存輸出，釐清差異。不能刪除檢查或改成通過。尚未開始本套件 INSERT|
|區塊內 INSERT／驗證失敗且 ROLLBACK、錯誤正常返回|整批本交易列應回滾；sequence 可有缺口。仍須新連線確認版本不存在，再修正原因並審核，才可重新執行入口|
|網路斷線、用戶端中止或 COMMIT 結果不明|不要推定成功或已回滾。先以新連線 40 驗證。全量通過才可確認已提交；版本不存在或部分／不一致須保存證據並另行調查，不能直接重跑或自動清理|
|再次匯入顯示版本存在|執行 40 核對；存在性只代表不能重複新增，不代表既有資料完整或來源正確|
|提交後 40 失敗|停止後續發布／排程；保存錯誤及輸出。調查來源、環境、實際資料與並行修改；本套件不提供自動 DELETE／UPDATE 修補|

沒有提交收據可由「區塊已驗證、即將 COMMIT」的文字替代。即使入口最後 PROMPT 出現，也必須新工作階段驗證持久化結果。若需要撤回已提交版本，必須另行提出針對該版本的依賴／使用情況調查及人工審核回復方案；本輪不產生刪除現行定義或回復 V1 的 SQL。未要求新增額外備份流程，也不能因此宣稱已提交 DML 可以 ROLLBACK 撤回。

## DRAFT 與未知資料

G01 及相關發布守衛尚未實作，RULESET 保持 DRAFT，APPROVED_AT／APPROVED_BY 為 NULL。不建立場次、日曆或排程就緒標記；人工核准匯入不等於核准發布。空腹建議不把 FASTING_MODE 設成臨床 REQUIRED；一般 MRI 不整類套腹部優先。未知容量、需求、結束時間、罰則、PET 位置均不補值；四列 TRAVEL_TIME 為 HINT，起點與移動型態未知，不生成 EDGE 或反向矩陣。

## Oracle 官方語義參考

- [CREATE SEQUENCE：交易回滾與號碼缺口](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/CREATE-SEQUENCE.html)
- [WHENEVER SQLERROR：SQL*Plus 命令錯誤不屬 SQL 錯誤攔截範圍](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqpug/WHENEVER-SQLERROR.html)
- [UTL_I18N：STRING_TO_RAW 與預設權限模型](https://docs.oracle.com/en/database/oracle/oracle-database/19/arpls/UTL_I18N.html)
- [STANDARD_HASH：來源 SHA256](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/STANDARD_HASH.html)
