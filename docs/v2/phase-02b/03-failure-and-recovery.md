# 備份、失敗處理與回復說明

本文件沒有可執行清理／回復SQL；所有操作皆待另行核可，正式庫本輪禁止執行。草案日期2026-10-18。

## 1. Oracle映射差異與依據

### D01：TSTZ的UNIQUE映射

Oracle不允許TIMESTAMP WITH TIME ZONE欄位直接成為UNIQUE的一部分。02A的CW／OW唯一鍵包含OPENS_AT，因此草案各加一個技術性虛擬欄OPENS_AT_UTC，運算為SYS_EXTRACT_UTC(OPENS_AT)，唯一鍵改用該UTC TIMESTAMP；原OPENS_AT仍保留時區。不同offset但相同瞬間應撞同一唯一鍵，而非以牆鐘字串比較。[Oracle constraint限制](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/constraint.html)、[SYS_EXTRACT_UTC](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SYS_EXTRACT_UTC.html)

這是新增兩個衍生欄位的明列映射，沒有改02A文件或填假資料。隔離庫必須驗證虛擬欄型別／nullable、UTC語意、key碰撞、Oracle版本支援；未編譯前不得標示相容性通過。若不接受映射，先停止並回設計審核，不悄悄刪除UNIQUE。

### D02：排程欄位延後

HC_PLAN_RUN、HC_PLAN_CANDIDATE、HC_PLAN_TASK與SE.ACTIVE_PLAN_RUN_ID及其FK皆不建立。SE.MODE約束只檢查本階段存在的ACTIVE_CAL_REV；沒有建dummy parent或nullable fake reference讓DDL過關。

### D03：CHECK與索引

Oracle CHECK會接受TRUE或UNKNOWN，故各條件分支必須用IS NOT NULL明確要求欄位。193條CHECK與228條NN共同實作單列規格；普通CHECK不能處理跨列重疊、不可變版本、服務授權身份或交易鎖序。[Oracle CHECK語意](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/constraint.html)

CW／OW先有UTC虛擬鍵；PK／UK讓Oracle建立或重用支援索引，不另重複CREATE同名索引。35個FK索引採「所有FK欄位須是既有普通索引完整前導欄位」的保守規則去重；不將CASE索引視為一般FK支援。是否需再精簡、全表資料量與鎖等待／效能都待隔離實測，不宣稱35個已是最佳調校。CLOB還可能有Oracle自動LOB索引，不以固定總索引數驗收。

### D04：驗證保守失敗

Schema驗證比較欄位型別、precision/scale、CHAR/BYTE、NULL、default／virtual，及實際鍵欄序／父鍵／CHECK文字。CHECK／CASE文字只正規化字串常數之外的空白／引號／識別字大小寫；Oracle可能把IN改寫OR或以不同形式序列化虛擬表達式，遇差異一律停止並人工語意覆核，不能自動忽略。DBMS_METADATA／LONG等細節也須在真實19c相容隔離庫確認。空表診斷全0不構成G01～G08即時守衛已存在的證據。

## 2. DDL隱含COMMIT的限制

最終審查新增物理語法規格：SE／CS欄名MODE在Oracle保留字清單中，統一以大寫雙引號`"MODE"`宣告／引用，catalog名稱仍為MODE、型別與語意不變。詳見[05修正紀錄](05-final-sql-review.md)。後續服務SQL也須引用該識別字，本輪不修改服務。

SQL*Plus的SP2客戶端錯誤不屬Oracle SQLERROR，不能宣稱WHENEVER SQLERROR可攔截所有script錯誤。前置超長行已拆短，驗證匿名區塊已分批；未來必須使用已核可版本client並檢查完整spool，任何SP2／SQLcl script錯誤立即停止且不得當作成功。實際client相容性仍須隔離測試。

草案沒有V1 DDL／DML，但未知的schema/database DDL trigger可能產生外部副作用。DBA須在測試前唯讀盤點啟用的DDL triggers、相依項與權限；本輪未讀正式庫，也未證明該庫無trigger副作用。不得自動disable或修改既有trigger來繞過審查。

Oracle會在語法有效的DDL執行前隱含提交，即使該DDL後來報錯；成功DDL之後也會提交。因此不能把六個檔案包進BEGIN／ROLLBACK就宣稱原子Migration。[Oracle COMMIT官方文件](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/COMMIT.html)

重要後果：

- V2000_001第10張表失敗，前9張可能已持久存在；後續constraint失敗也不會撤回前面的表／鍵。
- DDL開始前session若有其他未提交DML，第一次DDL可能把它提交；所以DDL只能用全新、無業務DML的專用隔離session。
- WHENEVER SQLERROR EXIT ... ROLLBACK只停止後續並回滾尚未提交的交易，不能回復已提交DDL。
- 名稱已存在不代表定義正確，不能吞ORA-00955／constraint重複錯誤後繼續。driver／各階段都fail-closed。

## 3. 後續執行前的備份與證據

由DBA另行取得核可，在不影響正式資料的隔離環境準備：

1. 記錄CDB/PDB、DB_UNIQUE_NAME、owner、Oracle/compatible版本、NLS字元集、時區、MAX_STRING_SIZE、DB_BLOCK_SIZE、tablespace／quota及CREATE TABLE/SEQUENCE權限。不要為了跑草案自動GRANT或使用SYSDBA。
2. 使用核可的一致備份／export或可還原snapshot，含V1資料、metadata、權限、sequence／trigger與環境識別，記錄實際SCN／時間和檔案hash。僅CSV row count不是完整備份。
3. 實際還原成隔離副本並核對六表COUNT／PK／FK／C、欄位與逐列hash；停下副本所有writer。在單一停寫窗口擷取30腳本前後結果與metadata。
4. 保存核可SQL檔案hash、launch副本參數／hash、操作者、開始／結束時間、每個statement／階段spool。敏感hash與metadata限制存取，勿公開病歷／token；hash不是匿名化。

本輪沒有備份、沒有SCN、沒有還原演練，也沒有連線驗證。使用者的筆數回報是來源證據，不是本包備份。

## 4. 失敗處理矩陣

| 狀態 | 立即處理 | 禁止事項 |
| --- | --- | --- |
| guard／唯讀前置檢查失敗 | 不進DDL；核對DB identity、人工基準、schema差異與權限 | 不改基準湊數、不自動grant、不把正式庫當副本 |
| 部分建表／鍵／CHECK／FK已提交 | 停止，保存spool、物件／constraint／index現況，DBA逐項比對已提交步驟 | 不盲跑driver、不吞錯、不刪重建既有表 |
| 循環FK建立失敗 | 確認CA/SE兩父UK欄序、型別與VALIDATED；尚未有資料時仍不自動disable／drop | 不插假session／calendar解決DDL依賴 |
| UTC虛擬欄或CHECK／CASE編譯差異 | 保留錯誤與實際Oracle metadata，回審核調整物理映射或驗證器，建立新核可版本 | 不取消唯一性或略過NULL條件讓SQL勉強通過 |
| V1筆數／逐列hash／metadata有任何變化 | 停止驗收，隔離所有writer、調查外部寫入／資料庫觸發器與操作；依備份由DBA處理 | 不自動以舊快照MERGE回寫或DELETE補回預期筆數 |
| 有測試／業務資料進新表 | 空schema驗證不再適用；保存所有資料與來源，另審遷移計畫 | 不用DROP/CASCADE/TRUNCATE做「rollback」 |

重複執行防護不是並行Migration mutex；只允許一個核可executor。兩個executor同時通過existence check仍可能競爭，所以須維護窗／外部排程鎖與操作者責任，不以本包宣稱零競爭。

## 5. 回復策略

目前沒有修改Oracle，因此本輪沒有需要或允許執行的資料庫回復。

未來隔離庫若只產生部分空新物件，優先從已驗證的baseline重建整個隔離副本（DBA另行授權），或在保存證據後產生明確的續行計畫；本包不提供刪表SQL。確需物件級撤銷時，DBA必須先確認物件屬本批、資料皆空、無外部依賴、備份可還原、owner/DB/PDB正確，再另簽核反向依賴腳本，不能從本草案自動推導刪除權限。

已完成本批22張空表也不會切流：應用仍維持V1，沒有新增服務／寫入；但若日後填入引用V1的visit／mapping，新FK可能改變V1刪除行為。資料遷移、adapter與現場啟用仍須另案授權與02A的三分流／回復門檻；進階資料出現後不能直接回舊JAR或壓平舊PK。

## 6. 能否進隔離驗證

可以提交人工審核並準備隔離驗證；尚未執行，也不是自動批准。最低門檻：核可D01～D04映射、確認真實版本及metadata、建立可還原隔離副本、停止writer、核對前置結果及完整backup、核可專用連線與launch副本。之後另行授權才可測試DDL編譯、正負例／NULL漏洞、跨offsetUTC唯一性、中斷重跑與回復。正式Migration仍不具備放行條件。
