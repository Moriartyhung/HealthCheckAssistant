# Stage 06D-5D-3｜隔離合成測試環境可行性與驗收方案

> **2026-12-01 狀態更新**：使用者選擇方案 A 的變體（路徑 2：沿用 `HEALTH_CHECK_TEST`，以場次範圍檢查取代全表空白）。本文件的六項恢復門檻已全部完成，使用者於 2026-12-01 14:03（Asia/Taipei）正式核准解除 5D-2 BLOCKED（PASS／CLOSED）。方案 B（獨立環境）未執行，列為保留限制。見 `v2_1_stage06d5d2_r2_closure.md`。

2026-11-24（Asia/Taipei）。分支 `review/v2.1-scheduler-demo`，起始 HEAD `3deb9ad220e469eb7b43e27b1add5f5bf0755991`，起始工作樹乾淨。Stage 06D-5D-2、06D-2 與 06B 維持 `BLOCKED`。本階段只記錄方案及驗收門檻。 [5D-2 待執行交易](v2_1_stage06d5d2_synthetic_write_validation.md) · [06D-2](v2_1_stage06d2_oracle_test_integration.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## 契約與既有證據

5D-2 的批准範圍限本機 ORCL 的 `HEALTH_CHECK_TEST` 可還原隔離合成副本、Session `904400501`、原文七筆 DML。原條件要求可驗證的獨立副本、還原及排他寫入，未指定必須採特定 Oracle 拓撲。若 DBA 或資料責任人的適用安全契約要求獨立資料庫或 PDB，須完整保留。原區塊固定 `DB_NAME=ORCL`、`CON_NAME=ORCL`、Owner／目前 Schema `HEALTH_CHECK_TEST`。可還原性、來源與資料分隔的證據須另行核對，僅比對這些名稱不足以識別目標副本。 [5D-2 原文及前置條件](v2_1_stage06d5d2_synthetic_write_validation.md) · [測試環境安全契約](../phase-02b/health-check-test/README.md)

| 狀態 | 現有證據或待確認事項 |
| --- | --- |
| 已驗證，歷史實機 | 既有 ORCL 已建立 `HEALTH_CHECK_TEST` 與專用 Reader。02F4C 匯入 `SYNTH-02F4C-R1` 共 62 筆、22 張有資料的表，曾驗證 28 表筆數與摘要。當時的 RESTORE 回復並行測試的三筆暫時改動。 [部署日誌](../../database/DATABASE_DEV_LOG.md) · [02F4C 結案](../phase-02f/24_phase02f4c_oracle_closeout.md) |
| 已驗證，限定實機 | 5C-5 已驗證兩個 View 與 JDBC 零列契約。5D-1 指定 Scope 的基表及 View 均為零列，來源、版本與候選鍵查核通過。 [5C-5](v2_1_stage06d5c5_test_view_deployment.md) · [5D-1](v2_1_stage06d5d1_synthetic_data_readiness.md) |
| 已驗證，本輪離線 | `node prepare.mjs` 通過。62 筆、22 張有資料的表、28 份表摘要及三種 scope 各 12 組查詢可重現，含匯入／清除的 SQLite 模擬回滾。 [合成清冊及重建腳本](../phase-02b/health-check-test/synthetic-scheduling/README.md) |
| 待驗證 | 目前連線目標與獨立副本的建立／還原紀錄是否相符、正式資料及外部依賴是否排除、完整 Oracle 副本是否可還原、其他寫入是否在測試窗口排除。七筆 DML 與非零列 JDBC 仍未執行。 |
| 待 DBA 核准 | 核定隔離層級、環境與端點、適用版本及授權、建立／還原演練、暫停其他寫入的方式，以及新環境的最小授權。 |

## A／B 方案比較

| 評估項目 | A．同一 ORCL 的獨立 Schema | B．專用 PDB 或獨立 Oracle 測試執行個體 |
| --- | --- | --- |
| 重用 Oracle 19c | 可沿用既有資料庫與基礎設施。隔離證據須覆蓋共用資料庫及 PDB 的權限、全域觸發器與作業。 | 可沿用 Oracle 19c 版本及測試腳本。專用 PDB 可共用 CDB；獨立執行個體可重用經核定的 19c 軟體，再提供獨立的資料檔、服務與管理邊界。 |
| Schema 與目標名稱 | 同一容器內已有 `HEALTH_CHECK_TEST`。沿用既有名稱須證明其來源、可還原及專用停寫窗口。另建不同名 Schema 會與原 SQL 固定 Owner 和測試 Profile 契約衝突，須另行審核。 | 在空白的專用容器建立同名 `HEALTH_CHECK_TEST`，避免覆寫既有測試 Schema。新的容器名、DB 名或端點須逐一核對批准範圍，任何 SQL 調整須再次核准。 |
| 隔離與復原 | 權限隔離以 owner 和物件為界，共用資料庫資源及可能的全域機制。可用只含合成 Schema 的邏輯備份與恢復演練。現有資料欠缺足以滿足 5D-2 的副本證據。 | 專用 PDB 提供容器、資料及本地授權邊界，共用 CDB 管理及資源。獨立執行個體另可分離服務、寫入程序及備份。仍需實證無跨界路徑與可還原性。 |
| 採用條件 | 只有在權責人接受 Schema 級隔離、可驗證的獨立合成副本或排他環境證據足以符合原條件，且實際還原通過後，才送審。 | 適用於維持可還原的獨立合成環境。優先從空白目標建置並匯入固定 fixture。若採用 PDB 複製，來源須先證明為純合成測試 PDB。 |

參照 Oracle 19c 對 PDB 認定的邊界及複製行為，PDB 複製會帶入來源路徑下的資料檔內容。 [Oracle 19c Multitenant 架構](https://docs.oracle.com/en/database/oracle/oracle-database/19/multi/overview-of-the-multitenant-architecture.html) · [Oracle 19c PDB 複製](https://docs.oracle.com/en/database/oracle/oracle-database/19/multi/cloning-a-pdb.html)

**建議採 B。** 先請 DBA 確認可否以專用 19c 測試容器使用原核准的 `ORCL` 身分與本機連線目標。若共用 CDB 上可建立專用 PDB 且符合適用契約、既有服務可照常使用，該選項可減少額外執行個體的成本。若命名、服務或隔離條件無法滿足，採專用本機測試 VM 或執行個體，由 DBA 提供明確連線識別與資料檔邊界。在獨立環境以相同命名執行時，仍須以外部識別及連線實測辨認目標。若名稱或連線範圍與核准內容不同，先送審新的目標及必要防護，再處理 SQL。A 保留為需明確核定的低成本方案，現有 A 證據無法解除阻塞。

## B 方案的最小建立清單

1. DBA 核定測試環境類型、Oracle 版本和必要資源，配置專用 listener／service 與資料檔目錄。保存建立時間、操作者、DBID、DB／容器識別、服務端點和預定還原目標。由管理員在目標唯讀核對 DBID 及容器識別（例如 PDB GUID 或 `CON_UID`），與 OS／平台建立紀錄交叉比對。
2. 在空白目標以受審核的測試專用腳本建立同名 Owner、Reader、必要 V1 六表及 V2 二十二表，核對約束、索引與表空白。只載入版本庫內 02F4C 的合成匯入腳本，不從正式或未證明來源的 Schema 讀取、匯出或整庫複製。保留 Git Commit、部署 SQL／fixture 檔 SHA-256、執行日誌和合成來源摘要。 [空測試 Schema 安裝與驗收](../phase-02b/health-check-test/scheduler-readiness/README.md) · [02F4C 合成輸入](../phase-02b/health-check-test/synthetic-scheduling/README.md)
3. 依既有 5C-5 審核原文在副本部署兩個 `WITH READ ONLY` View，核對相依物件與有效狀態。Reader 僅有 `CREATE SESSION`、原 14 表及兩個 View 的直接、不可轉授 `READ`；確認沒有 Execution／Event 基表權限、DML／DDL 或廣泛系統權限。Owner 以一般身分執行，僅可建立及維護該測試 Schema 所需物件；部署若需 `CREATE VIEW` 只限自身 Schema，不帶轉授。5D-2 寫入窗口由單獨 Owner 工作階段執行。 [5C-5 權限與 View](v2_1_stage06d5c5_test_view_deployment.md)
4. 在唯讀交易使用 `03_verify_owner.sql` 核對 28 張表預期筆數與資料 SHA-256，建立可還原基準。確認原合成來源 SHA-256 為 `737C815094E645489502A26D63740C5BD2B2A123F20FE5EBC09CDC3BC6FD3957`，且兩張 Execution／Event 基表全表為零。用測試 Reader 驗證兩個 View 的零列 JDBC 契約與限定 02F4C 查詢。沿用舊驗收檔前須檢查其範圍，`04_verify_reader.sql` 含正式 Schema 零列探測，本方案不執行其中該段。 [Owner 唯讀清冊驗收](../phase-02b/health-check-test/synthetic-scheduling/03_verify_owner.sql) · [清冊及雜湊](../phase-02b/health-check-test/synthetic-scheduling/expected.json)

### 連線身分唯讀核對

DBA 先從平台與 listener 紀錄確認目標主機、連接埠、連線描述使用的 SID 或服務名稱，以及對應的 DBID／容器識別。核准測試連線後，Owner 與 Reader 各在新唯讀工作階段執行下列查詢，比對實際身分與建立紀錄。Owner 的三個帳號／Schema 欄位均應是 `HEALTH_CHECK_TEST`，Reader 均應是 `HC_SCHED_TEST_RO`。兩者都須符合 `IS_DBA=FALSE`、`PROXY_USER` 為 NULL。DBA 的版本及容器指紋查核只在測試目標進行。

```sql
SELECT SYS_CONTEXT('USERENV','DB_NAME') AS db_name,
       SYS_CONTEXT('USERENV','DB_UNIQUE_NAME') AS db_unique_name,
       SYS_CONTEXT('USERENV','INSTANCE_NAME') AS instance_name,
       SYS_CONTEXT('USERENV','CON_NAME') AS con_name,
       SYS_CONTEXT('USERENV','SERVICE_NAME') AS service_name,
       SYS_CONTEXT('USERENV','SESSION_USER') AS session_user_name,
       SYS_CONTEXT('USERENV','CURRENT_USER') AS current_user_name,
       SYS_CONTEXT('USERENV','CURRENT_SCHEMA') AS current_schema_name,
       SYS_CONTEXT('USERENV','ISDBA') AS is_dba,
       SYS_CONTEXT('USERENV','PROXY_USER') AS proxy_user_name
FROM DUAL;
```

## 備份、還原與排他寫入驗收

- **備份。** 在驗收通過且已停寫的純合成副本建立一致的測試備份。選用 DBA 管理的測試專用快照，或輸出僅限核准測試 Schema／物件的邏輯備份。保留快照識別或 dump 檔 SHA-256、產生時間、來源 DB／容器識別、基準 SCN 或一致性方法、ACL、保存位置及還原目標。固定 DDL 與 fixture 可用於重建，並保留對應的 View 與權限版本。Data Pump 若被選用，限定測試來源及物件範圍，由 DBA 管理暫存目錄和所需權限。 [Oracle 19c Data Pump Export](https://docs.oracle.com/en/database/oracle/oracle-database/19/sutil/oracle-data-pump-export-utility.html) · [Oracle 19c Data Pump Import](https://docs.oracle.com/en/database/oracle/oracle-database/19/sutil/datapump-import-utility.html)
- **還原演練。** DBA 先以同一備份或還原程序復原到獨立的可丟棄測試目標，記錄還原來源、起訖、操作者、結果與目標識別。對新目標重驗 28 表筆數／摘要、兩張空表、Session／Task 原版、物件及最小權限、兩個 View 的零列 JDBC。若採確定性重建作為還原方案，須在 Oracle 實際從空白目標重建一次並通過相同驗收。5D-2 執行前保存該演練的 PASS 及原始日誌，不能以備份存在或 SQLite 測試當作演練通過。
- **排他寫入。** DBA 與環境責任人核定維護窗口，暫停接到副本的應用、測試排程、背景作業及其他 Writer 入口。以服務／網路限制與專用帳號保持僅有被核准的 Owner Writer，Reader 全程維持唯讀。從維護窗口開啟至交易提交及驗收完成，保留相關 session／job 盤點及出入控制紀錄。發現其他 Writer 或狀態漂移就停。若採資料庫鎖作補強，須先審核範圍及是否改變已核准的交易步驟。原 SQL 內的版本條件與唯一鍵仍須逐項檢查。
- **排除正式路徑。** 只使用專用目標與白名單 service，驗證帳號、Schema、DB、容器與報告對應。DBA 以測試目標的資料字典查核角色、`PUBLIC`／欄位授權、proxy、外部 synonym、DB link、跨 Schema 外鍵、觸發器及排程作業。只允許核定的測試依賴，停用能導向正式環境的通路。測試端無正式憑證，測試及負例均無需對正式 `HEALTH_CHECK` 發送業務查詢。 [既有安全契約](../phase-02b/health-check-test/README.md)

## 恢復 Stage 06D-5D-2 的門檻

| 順序 | 類型 | 驗收方式與通過條件 |
| ---: | --- | --- |
| 1 | DBA 核准及建立紀錄 | 確認採用的隔離層級、版本、端點、操作者、DB／容器指紋，保存建立／匯入來源與輸出。兩個測試帳號的連線描述、實際 service、容器、目前 Schema、帳號及非 DBA／proxy 工作階段均與建立紀錄相符。 |
| 2 | 待實機驗證 | 用外部來源證據及 `03_verify_owner.sql` 通過 62 筆與 28 份表摘要，檢查原資料版本、兩張表確實全空，並取得還原演練結果。所有檔案與執行日誌記錄 SHA-256 或其他不可混淆的基準識別。 |
| 3 | 待實機驗證 | 在核准的排他窗口，重驗 5D-1 的合成來源、Session `904400501`、Visit `904400601`、Ruleset `904400101`、Task／Offering 關聯。Session 為 `OPEN`、`ROW_VERSION=7`、`STATE_REV=9`、active calendar 2。BASE `904400701` 為已完成、列版 3；FOLLOW `904400702` 為待做、列版 0。兩個候選 Execution 主鍵、三個 Event 主鍵、attempt／狀態與 Event request key 都無衝突，兩個 View `VALID`，基表約束／索引通過。 [5D-1 查核項目](v2_1_stage06d5d1_synthetic_data_readiness.md) |
| 4 | 人工執行核准 | 把已驗收端點與來源證據綁到 5D-2 的批准。重新比對完整 SQL 的 SHA-256 `60f6f013393accf1a3170b7fd026f07e224d6cb7c16b0ef4db8ff68b593eaaa5`（UTF-8、LF、含結尾 `/` 與換行）。目標或 SQL 超出先前批准時須重新確認。保留提交後 Reader 的限定唯讀核准。 [5D-2 待執行原文](v2_1_stage06d5d2_synthetic_write_validation.md) |
| 5 | 待實機驗證 | 同一 Owner 交易關閉 auto-commit，每次 DML 恰 1 筆，共 2 筆 Execution、3 筆 Event、1 筆 Session 與 1 筆 FOLLOW Task，僅影響核准鍵。提交前確認兩個 View 為 2／3 列，Event 均綁定、稽核欄與 payload hash 正確，Session 列版／狀態版為 8／10，FOLLOW 列版為 1。所有條件成立才提交。 |
| 6 | 待實機驗證 | 提交後在同一隔離目標使用 `scheduler-oracle-test` 和 `HC_SCHED_TEST_RO`，驗證指定合成範圍的 JDBC 2／3 列、狀態、時間、版本與綁定。使用另核定的可信合成估計與來源證據驗證 ACTUAL 占用與 `SYNTHETIC / NOT_PUBLISHED`。缺件或非零列 JDBC 未通過時，5D-2 維持 `BLOCKED`。 |

未提交的任何失敗都完整 `ROLLBACK`，再以新唯讀工作階段確認原 Session／Task 版次與兩張空表。若提交結果不明，先停下並確認到底是原基線還是完整七筆已生效。已提交而驗收失敗時，由 DBA 還原已演練的測試備份或依已核定的重建程序恢復到清冊基線，重做 28 表摘要及權限／View 驗收，再進行人工審核。還原範圍限隔離測試目標。 [5D-2 交易與回復](v2_1_stage06d5d2_synthetic_write_validation.md)

## DBA 核准清單

- 核定 A 或 B 是否符合適用安全契約。批准用於測試的 Oracle 19c 容器或執行個體、版本／授權、服務、資源與隔離措施。
- 批准測試 Schema 與帳號的部署、合成匯入、兩個 View 與明列 Reader 權限。任何行政操作限測試目標與獨立變更窗口。
- 批准備份方法、備份存取、可丟棄還原目標、恢復程序及 Writer 暫停窗口。確認實際還原演練證據。
- 由權責人對驗收過的端點、完整原文、單一交易及後續 Reader 驗收作核准判斷。尚待核准的環境建立與前置驗收，不由原七筆寫入核准代替。

本階段未連線 Oracle、建立環境、執行 DDL、DML 或 Migration。待人工審核後才安排環境工作。
