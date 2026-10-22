# V2.0 Oracle Migration SQL 草案執行計畫

> For agentic workers：本輪只製作草案，不執行計畫中的 Oracle 操作。後續實作／執行方式與隔離環境須另經人工核可；不得自動分派或執行 Migration。

**Goal:** 將 Phase 02A Final 的22張新增表及完整宣告式約束轉為可審核的Oracle SQL；不改V1六表，不建立V2.1三表。

**Architecture:** 建表、鍵、CHECK、FK、索引、sequence分為不可變版本步驟；兩個日期唯一鍵使用UTC衍生虛擬欄位映射Oracle限制。預設拒絕執行，重跑採fail-closed，不吞掉物件已存在錯誤。

**Tech Stack:** Oracle SQL／SQL*Plus或SQLcl Script模式。草案按Oracle 19c語法編寫；實際版本尚待核對，不能宣稱已於19c或正式庫編譯。

**Spec:** [02A資料字典](../phase-02a/02-v2-schema-and-erd.md)、[02A完整約束](../phase-02a/07-final-design-validation.md)、[02A遷移策略](../phase-02a/03-migration-and-compatibility.md)。Phase 02A檔案本輪不修改。

## Global Constraints

- 使用者人工確認owner=HEALTH_CHECK，六表存在，筆數3/5/5/4/12/9，P=6/R=6/C=17。這是人工回報，不是本次工具連線驗證。
- 僅新增phase-02b文件與SQL；禁止連線執行DDL／DML／Migration、禁止修改產品程式。
- 22張新增表、20個ID sequence；不建立遷移版本歷史第23表，不使用identity或自動發號trigger；應用未改造前不呼叫NEXTVAL。
- 無seed、無資料搬移DML、無容量／結束時間／路徑假值、無DELETE/TRUNCATE/DROP清理腳本。
- V2.1的表、ACTIVE_PLAN_RUN_ID欄位與相關FK全部延後。

## Review Focus

1. TSTZ不能直接作Oracle UNIQUE：CW/OW的時間鍵改以SYS_EXTRACT_UTC虛擬TIMESTAMP欄位，隔離庫須編譯／跨offset同時刻驗證。
2. CHECK接受UNKNOWN：所有需要必填的狀態分支明列IS NOT NULL，不能只寫IN或比較式。
3. 部分DDL已提交／重跑：物件存在一律停止，沒有忽略ORA-00955／自動刪重建；隔離演練中斷後先核對而非重跑driver。
4. 循環FK：先全表與PK/UK，再一般FK，最後SESSION→CAL_REV；無V2.1父表引用。
5. V1保存：同一停寫窗口先後比較六表COUNT與逐列KEY_HASH/ROW_HASH及metadata；只有總筆數相同不算資料未改。

## 草案製作與未來執行的分界

- [x] 讀取最終字典與約束，確認22表、V2.1排除項、人工回報證據界線。
- [x] 產生版本SQL、前置／驗證／對帳草案與物件清單。
- [x] 完成檔案靜態核對並登錄結果（僅本機檔案，不連線；見04）。
- [ ] 人工審查SQL及Oracle映射差異，核可隔離測試目標／權限／備份（後續）。
- [ ] 新連線唯讀盤點、隔離執行與負例／回復演練（後續，未執行）。

## Migration版本與執行順序（均未執行）

1. 建立並還原隔離副本，記錄PDB／DB_UNIQUE_NAME／SESSION_USER／CURRENT_SCHEMA；核可連線及備份，停止所有測試副本writer。
2. 新唯讀session執行前置檢查與六表對帳，保存輸出及檔案SHA-256；核對V1欄位、鍵順序、有效約束及來源counts。C=17要看SEARCH_CONDITION_VC分辨NOT NULL與業務CHECK。
3. 在人工核可的隔離副本、全新無未提交DML的DDL session使用driver審核副本；改預設拒絕旗標並填已核實DB identity才可開始。不能僅靠owner名稱判斷是不是隔離庫。
4. V2000_001建立22張空表與兩個衍生虛擬欄；無FK，active-calendar初始NULL。
5. V2000_002建立22 PK與37普通UK；PK/UK支援索引由Oracle建立，避免另建重複索引。
6. V2000_003建立具名CHECK；NOT NULL已於建表具名建立。
7. V2000_004建立一般FK，再建立F_SE_02：SESSION→CAL_REV；先前CA→SESSION及所有父鍵已存在，不需要disable約束或假日曆資料。
8. V2000_005建立8個條件唯一索引及未被既有前導索引覆蓋的FK索引；V2000_006建立20個獨立sequence。
9. 新唯讀session執行Schema驗證與六表對帳；新表應全為0列。逐項比較column型別／NULL／default／virtual、鍵內容／status、CHECK文字與indexes，不只數物件。
10. 另行人工決定是否核可下一階段資料映射／adapter；此包沒有搬資料或切流功能。

## 重複執行與版本紀錄

版本以V2000_001～006與發布檔案hash簽核，不修改已核可腳本；版本紀錄保存於外部release紀錄與spool，不為此新增第23張table或寫HC_MIG_BATCH。HC_MIG_BATCH留待日後資料匯入使用。

driver先檢查所有候選物件／constraint／index／sequence名稱均不存在，任何既有HC_物件或局部成功都停止。每個DDL步驟另檢查該步驟名稱不存在；不採存在就skip。中斷後保留現場，DBA比對已提交步驟／DDL，產生新的明確續行方案並重新簽核；不得原封重跑或吞錯。這是重跑防護，不宣稱整體DDL冪等或自動續傳。

## 執行門檻

本次最終審查與草案修訂見[05](05-final-sql-review.md)。這些版本尚未在任何庫執行，既有檔名保留；本次修訂hash取代前次草案hash，任何舊launch簽核不能沿用。SE／CS的MODE保留原欄名但所有SQL識別字引用必須寫成`"MODE"`。

目前所有owner與USER_驗證固定HEALTH_CHECK：獨立測試必須是**隔離database／PDB內的HEALTH_CHECK副本**，含V1六表基線；不能以正式庫相同owner當測試，也不能只ALTER SESSION SET CURRENT_SCHEMA。若預計在同一database使用HEALTH_CHECK_TEST等另一owner，本包會拒絕，須先另審完整owner映射版（所有DDL、FK、唯讀查詢與guard一起調整），不可只改登入或放寬guard。本輪未製作或授權該執行版。

本輪只完成草案與本機靜態檢查。可交人工審查並準備隔離驗證；實際隔離執行須另行授權。正式環境禁止執行，尚未取得Oracle版本／完整metadata／權限／編譯及還原證據，不能進正式Migration。
