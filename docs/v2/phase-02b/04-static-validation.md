# Phase 02B 靜態驗證與隔離驗證待辦

日期：2026-10-18。**僅讀取／產生本機草案，沒有Oracle連線或任何SQL執行。** 靜態掃描不是Oracle parser、編譯、資料一致性或正式Schema驗證。

本文件保留首次草案核對紀錄；最終審查及最新差異／hash見[05](05-final-sql-review.md)。本次補上保留字／client行長檢查，修正首次掃描未發現的未引號MODE與超長行，並拆分驗證區塊；12份SQL數不變，Markdown增加05為6份。

## 檔案範圍與來源

本輪只新增本目錄的5份Markdown與12份SQL。依02A資料字典、最終約束登錄及ERD映射；保留V1六表，22新表合計28表。不建立V2.1三張表、ACTIVE_PLAN_RUN_ID、seed、遷移DML或應用程式改造。

本機原有檔案在新增草案前後以路徑＋SHA-256清單比對，排除phase-02b及node_modules/target/build/dist/.gradle/.tools/.git。基準799檔，清單摘要：
`C69A0486EA6E34F4209DAC25D6FF4DF712DD2F06515F381A9F3816D736D17A01`。
這是檔案範圍證據，與Oracle是否相同無關。

## 靜態核對結果

| 項目 | 預期／草案結果 |
| --- | --- |
| CREATE TABLE | 22，全部HEALTH_CHECK.HC_* |
| 可見欄位 | 291（02A本階段289＋2 UTC虛擬欄） |
| PK／普通UK／FK | 22／37／46 |
| CHECK／具名NOT NULL | 193／228；Oracle C合計421，新約束526 |
| 顯式索引 | 條件唯一8＋FK前導35；不以此限制Oracle自動支援索引總數 |
| sequence | 20；不呼叫NEXTVAL |
| 驗證登錄 | 291欄、526約束、43顯式索引、20 sequence |
| FK循環 | CA→SE先建立，F_SE_02（SE→CA）最後建立 |
| 執行預設 | NOT_AUTHORIZED／NOT_CONFIRMED／UNSET，拒絕DDL |
| 未授權SQL | 無DML、DROP/TRUNCATE、GRANT/REVOKE、trigger或產品變更 |
| 重跑 | 已存在物件即停止，沒有吞錯或存在即skip |

用本機Python讀取文字，核對欄位／型別／必填、鍵欄序、FK父鍵及型別、來源約束對應、識別字長度、重名、quote／括號平衡、include目標與驗證清單覆蓋；只分析字串，不把SQL交給資料庫。兩個時間唯一鍵以UTC虛擬欄映射，是已明列的D01差異，須人工核可。

## 獨立只讀審查與修正

| 發現 | 實際修正／複查 |
| --- | --- |
| 空替代變數產生Oracle NULL，guard可能不拒絕 | 四個替代值均TRIM／NVL；實際DB identity缺失也拒絕。空字串／空白／UNSET不可當作核可。旗標仍非隔離證明或權限系統 |
| token遺漏LEGACY_CODE1來源FK | 加F_TK_04→CHECK_CONFIRMATION.CODE1；同步stage guard、precheck、verifier及物件清單至46FK／526約束；U_TK_02已提供索引 |
| V1 metadata對帳只存default長度／索引名稱 | 加DATA_DEFAULT、USER_IND_COLUMNS欄序及USER_IND_EXPRESSIONS，增加LONG輸出長度；需保護spool且檢查未截斷 |
| token診斷INNER JOIN漏掉不存在來源 | 改LEFT JOIN及明確來源不存在判斷 |
| metadata比較遇NULL可能略過拒絕 | verifier對FK目標／索引欄位與expression採NVL後比較 |

獨立審查複查以上修正未發現剩餘Critical／Important；逐表HC_TOKEN摘要FK數亦已同步為4。這仍屬檔案審查，沒有Oracle驗證效力。

## 必須另行授權的隔離測試

1. DBA核實測試副本、PDB、DB_UNIQUE_NAME、19c相容性、catalog讀取權限、tablespace／quota與還原能力，停止所有writer。人工回報六表筆數3/5/5/4/12/9、P6/R6/C17不能代替完整metadata。
2. 新session執行10與30保存前置證據；任何來源差異先停止。本輪沒有做這些查詢。
3. 驗證預設拒絕、空／空白／錯誤批准值、空／UNSET／錯誤DB identity、錯owner、DBA登入都在DDL前停止。替代值只接受可信管理者填寫的簡單旗標／identifier；SQL*Plus substitution不是不可信輸入的安全介面。
4. 核可launch副本後按001→006編譯；新session跑20與30，所有新增表0列、V1逐列hash／metadata前後一致。未測試版本或metadata差異不得靠放寬assertion直接放行。
5. **另批測試fixtures**驗證每個PK/UK/FK/CHECK正負例、複合FK部分NULL、條件唯一索引、同一UTC時刻不同offset、日曆循環及非空後的限制。此包不含fixture DML。
6. 特別驗證虛擬欄回報型別／SYS_EXTRACT_UTC可用性、CHECK與CASE在catalog的文字正規化、sequence初值／未消耗狀態。Oracle若改寫expression而verifier拒絕，先人工確認語意與證據，不能直接忽略。
7. 模擬中段DDL失敗與重跑拒絕；已成功DDL及DDL前提交不能ROLLBACK撤回。依03的備份還原流程另行授權回復並核對V1。
8. 後續服務實作才可驗證G01～G08跨列／跨表／並行交易、唯一writer、日曆發布、真正站點授權與CAS；40只是部分診斷，空表零筆不能證明即時守衛有效。

NUMBER(p,0)會在儲存時按scale處理數值；CHECK檢查的是儲存值，不能保證原始輸入沒有小數。後續輸入契約須驗證整數與界線，並在隔離測試涵蓋小數／溢位。容量、結束時間、完整移動矩陣仍待確認，不填預設假值。歷史開始時間不造假，搬移與adapter切流不在本包內。

## 結論

可提交人工審核並規劃另行授權的隔離驗證；**未取得正式部署資格，也未執行隔離測試**。Oracle實際版本、全量metadata、DDL編譯、constraint行為、效能、並行與還原能力均未由本輪驗證。完成草案後停止等待人工審核。

