# 排程 Repository Oracle 唯讀就緒檢查

檢查日期為 2026-11-17（Asia/Taipei），程式基準為 `58161588df070ccc0ac8d1a0ac952f07a3d1a978`。該提交已同步至 GitHub 功能分支，並以遠端 ref 核對完整 SHA。

## 連線、部署與權限

本輪沒有建立 Oracle 連線。專案以 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 提供連線設定。本機程序、使用者及機器環境均未找到這三個變數，後端目錄只找到 `.env.example`。只檢查設定是否存在。已找到 SQL*Plus，但本地版本命令因缺少訊息檔而回報 SP2-0667／SP2-0750。這是客戶端初始化結果。

正式腳本目標為 Oracle 19c 的 `HEALTH_CHECK`。獨立 `HEALTH_CHECK_TEST` 目錄提供測試部署腳本及人工驗證流程，本輪無法證實該 Schema 已部署或已有指定的唯讀帳號。先前人工 Preparation Report HTTP 200 僅涵蓋當時的特定唯讀 API。伺服器實際版本、PDB、CURRENT_SCHEMA、角色與 grants、已套用的 V2 Migration 一律保留為未查證。由於 Repository 明確使用 `HEALTH_CHECK.` 限定物件，將連線切換到 `HEALTH_CHECK_TEST` 也不會使這些 SQL 自動改讀測試表。

依據為[正式候選 Migration](../phase-02b/production/README.md)、[獨立測試方案](../phase-02b/health-check-test/README.md)與[歷史 API 驗收](../phase-02f/02_preparation_report_test_results.md)。

## 資料表、欄位與完整度

以下以正式候選 [DDL](../phase-02b/production/V2000_001_tables.sql)、[主鍵](../phase-02b/production/V2000_002_keys.sql)、[檢核](../phase-02b/production/V2000_003_checks.sql)及[外鍵](../phase-02b/production/V2000_004_foreign_keys.sql)對照查詢。表所列欄位皆有版本庫定義。各項實際可見性、資料筆數與值均未查證。

| 資料組 | Repository 查詢與候選 DDL | 待查證的完整性 |
| --- | --- | --- |
| Session／Ruleset／Calendar | `HC_SESSION` 的 ID、mode、status、起訖、時區、state revision、row version、active calendar。以規則集 PK 與日曆 `(SESSION_ID, CAL_REV)` 關聯，同時核對 RULESET_ID。規則集與日曆讀狀態、核定或發布時間、雜湊、來源及 row version。 | 是否有時間齊全的 Session，是否有對應 APPROVED Ruleset 與 PUBLISHED Calendar。 |
| Visit／Task | `HC_VISIT` 的父鍵、病人範圍、occurrence、到場與時窗、版本。 `HC_VISIT_EXAM` 的 Task PK、Visit／Session／Ruleset、檢查定義、occurrence、variant、required、狀態、時窗、完成及版本。 | 是否存在經正式授權的 Visit／Task。需求來源與每次 occurrence 的核定關聯、選做證據仍缺正式來源。 |
| 站點與服務 | `HC_CHECKPOINT`、`HC_LOCATION`、`HC_EXAM_DEF` 及 `HC_OFFERING` 的規則集鍵、檢查／站點關聯、位置、服務秒數及資源需求。 | 是否有有效位置，以及核定的服務秒數和資源需求。DDL 允許部分欄位為 NULL。 |
| 容量與有效時窗 | `HC_CP_WINDOW` 有容量及起訖。 `HC_OFFER_WINDOW` 有 ALLOW／BLOCK 所需的種類及起訖。兩者綁 Session、Ruleset、Calendar revision。 | 是否有分時段容量及營運覆蓋。Effective Window 仍須由受信流程計算，查詢回傳原始時窗。 |
| 有向移動與規則 | `HC_TRAVEL_TIME` 只選 EDGE，讀起訖、移動類型及上下界。 `HC_EXAM_RULE` 讀規則類型、HARD／SOFT、variant、anchor、lag、時間及 penalty。 | 是否涵蓋所有必要方向。核定的選值政策、FIRST／LAST 與多 occurrence 規則展開仍待證明。 |
| 到場事件 | `HC_VISIT_EVENT` 經授權 Visit 關聯，讀 ARRIVED／LOCATION_OBSERVED 的事件 ID、時間、位置、scope generation、payload hash 及來源。 | 是否有可信且未過期的起始位置及可用的觀測版本。 |

候選 DDL 使用 `NUMBER(19,0)` 作主要 ID 與版本，`NUMBER(10,0)` 作 occurrence、秒數及容量等。Patient ID 為 `VARCHAR2(20 BYTE)`，required 為 `CHAR(1 BYTE)`。時間欄位為 `TIMESTAMP(6) WITH TIME ZONE`。Repository 以 BigDecimal 綁 NUMBER、以字串集合限定病人範圍、保留 SQL NULL。實際欄位資料型別、字元／位元組長度、nullable、約束狀態及 JDBC 映射仍須用測試資料庫查證。

查證時先由 `ALL_TABLES`／`ALL_TAB_COLUMNS`、`ALL_CONSTRAINTS`／`ALL_CONS_COLUMNS`、`SESSION_PRIVS`／`SESSION_ROLES` 與對應物件 grants 核對可見性、權限及欄位定義。物件在帳號視野中不可見時先標為權限或部署待辨識，不能直接判不存在。確認物件存在後，以授權範圍內的 COUNT 與條件彙總區分空表／空範圍、缺必要值、未核定與未授權。此次沒有這類查詢結果可供判定。

## Repository SQL 驗證

靜態檢查涵蓋具名參數、`HEALTH_CHECK` 限定的表名、JOIN、`IN (:patients)`、`TO_CHAR` 時間格式及版本檢查。Session 對應 Ruleset 與 active Calendar。Visit、Task 和到場事件經同 Session、Ruleset 與核定病人範圍篩選，容量及 Offering 時窗額外核對 Calendar revision。站點與規則等共用定義依 Session 所綁 Ruleset 讀取。Java 對結果再次檢查父鍵與範圍，回傳的 Visit 使用 subjectRef。時間輸出指定 FF6 與 TZH:TZM。此為靜態檢視，未實測 Oracle 19c parse、綁定、時間精度與 NLS 行為。

`JdbcTransactionManager` 設定 enforceReadOnly，Repository 以 REQUIRES_NEW 開始交易，設計上以 `SET TRANSACTION READ ONLY` 維持多表讀取的一致檢視。實機驗收應確認同連線、首個交易指令、隔離範圍與版本不符的拒絕行為。歷史 Mock 測試未涵蓋真實 JDBC 交易。外部身份與核定來源的版本一致性仍須另驗。

## 下次實機驗收的條件與順序

1. 取得已核可的 Oracle 19c 測試 service、最小權限唯讀帳號與允許讀取的合成資料範圍。確認測試環境對應 SQL 的 owner 限定。憑證由核可的本機方式注入。
2. 先查版本、PDB、CURRENT_SCHEMA、授權與資料字典，再以彙總確認必要欄位及核定資料的覆蓋。
3. 正式身份與 alias 綁定完成後，使用已授權的合成 Session 驗證真實 JDBC、同交易多表讀取、FF6 時間映射、版本不符與不同 Session 隔離。
4. 保留需求與選做佐證、容量與動線核定、規則展開、到場觀測有效期及撤銷等缺件。在這些來源未具備前，維持 `DATA_INCOMPLETE` 與正式授權預設拒絕。

本輪只修改文件，未重跑 Java 或 Maven。既有 102 項離線測試是前一提交的歷史證據。Oracle 連線、SQL、部署、資料完整性與交易行為的實機驗收仍受阻。
