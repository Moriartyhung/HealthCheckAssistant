# Phase 02F4C 合成排程資料與 Oracle 匯入預檢

基準為 `ca84627`，目標為已通過空庫 JDBC 驗收的 Oracle 19c `HEALTH_CHECK_TEST`。`SYNTH-02F4C-R1` 是待審查的獨立測試批次。本階段的產生器只開記憶體 SQLite。Oracle 部署與匯入需由人工另行審核和執行。

## 資料來源與版本

可重現的來源是 [fixture-data.mjs](fixture-data.mjs)，SHA-256 與預期筆數見 [expected.json](expected.json)。所有業務資料屬於 `synthetic:02f4c/r1`，時間固定在 2035-01-15，偏移為 `+08:00`。時間、容量、服務長度、移動秒數及前置關係都只適用於此測試批次。`APPROVED` 規則集、`PUBLISHED` 日曆及 `OPEN` 場次是用於通過現有資料庫與 Repository 條件的測試列狀態。未知空腹規則保留 `UNKNOWN` 與 NULL，缺少的場次或資料來源依契約回報。老師提供的資料由既有參考檔與 DRAFT 匯入草案另行保存。 [老師資料 DRAFT 匯入草案](../../../phase-02c/20_import_teacher_draft.sql) · [正式業務規則與待確認項目](../../../phase-02f/17_visit_registration_pending_decisions.md)

| 資料表 | 筆數 | 內容 |
| --- | ---: | --- |
| PATIENT | 3 | `SYN02F4C-P01` 至 `P03` |
| CHECK_STATION | 2 | `F4CS1` 至 `F4CS2` |
| EXAM_ITEM | 2 | `F4CE1` 至 `F4CE2` |
| EXAM_PREREQUISITE | 1 | `F4CE2` 依賴 `F4CE1` |
| PATIENT_EXAM | 3 | P01 兩項、P02 一項 |
| HC_MIG_BATCH | 1 | 批次 `904400980`，來源摘要、轉換版本與來源筆數 |
| HC_RULESET | 1 | 規則集 `904400101`，row version 3 |
| HC_EXAM_DEF | 3 | `904400301–303` 分別為 BASE、FOLLOW、AUX |
| HC_LOCATION | 2 | `904400201–202` |
| HC_CHECKPOINT | 2 | `904400211–212`，各對應位置及 V1 站點 |
| HC_OFFERING | 4 | `904400311–314`，BASE 有兩站，FOLLOW、AUX 各一站 |
| HC_EXAM_RULE | 1 | `904400401`，BASE 結束至 FOLLOW 開始至少 60 秒 |
| HC_TRAVEL_TIME | 3 | `904400420–422`，兩條有向 EDGE 與一條 HINT |
| HC_SESSION | 2 | MAIN `904400501`、GAP `904400502` |
| HC_CAL_REV | 4 | MAIN 的 1 退役、2 有效、3 草案。GAP 的 1 有效 |
| HC_CP_WINDOW | 4 | MAIN 版次 1、2、3 的資料。有效版次兩筆 |
| HC_OFFER_WINDOW | 5 | MAIN 有效日曆的四筆 ALLOW、一筆 BLOCK |
| HC_VISIT | 4 | MAIN 三筆 `904400601–603`，GAP 一筆 `904400604` |
| HC_VISIT_EXAM | 5 | `904400701–705`，屬於 MAIN visits |
| HC_VISIT_EVENT | 5 | `904400901–905`，含一筆 Repo 查詢會濾除的 FASTING_REPORTED |
| HC_LEGACY_EXAM_MAP | 2 | V1 檢查對應 BASE、FOLLOW 及候選站 |
| HC_LEGACY_PE_MAP | 3 | V1 受檢者需求對應 visit/task、世代 1 及批次 |
| CHECK_CONFIRMATION、HC_EXECUTION、HC_EXEC_EVENT、HC_TOKEN、HC_COMPAT_SCOPE、HC_MIG_ISSUE | 各 0 | 驗收時確認空表 |

共 62 筆、22 張有資料的表。匯入明列所有非虛擬欄、固定 ID 和必填稽核欄。場次先以 DRAFT 和空日曆指標插入，再於日曆存在後同時設定 `ACTIVE_CAL_REV` 與目標狀態，滿足 F_SE_02、F_CA_01 與 C_SE_09。別名為測試程式持有的固定對照，P01、P02、P03 分別對應 `synthetic-subject-1`、`synthetic-subject-2`、`synthetic-subject-3`，不存入 Oracle。Repo 透過 visit 維護 task/event 的查詢範圍。

## 預檢、匯入與驗收

| 入口 | 執行身份 | 預期結果 |
| --- | --- | --- |
| [01_preflight.sql](01_preflight.sql) | HEALTH_CHECK_TEST | ORCL、精確 session user/current schema、非 DBA、無 proxy、28 張指定表及既有約束/索引狀態通過，全庫 28 表為空 |
| [02_import.sql](02_import.sql) | HEALTH_CHECK_TEST | 預設拒絕。審核後按批次匯入，提交前核對 28 表筆數及資料雜湊 |
| [03_verify_owner.sql](03_verify_owner.sql) | HEALTH_CHECK_TEST | 在新的唯讀交易重新驗證提交後的 28 表 |
| [04_verify_reader.sql](04_verify_reader.sql) | HC_SCHED_TEST_RO | 核對最小權限與正式零列探測，分別執行 MAIN_AB、MAIN_ABC、GAP_A 的 12 組 SQL，共 36 組驗證。空集合比對 0 筆，其餘比對筆數與雜湊 |
| [05_cleanup.sql](05_cleanup.sql) | HEALTH_CHECK_TEST | 預設拒絕。只有全庫精確比對此批次後，才按明列主鍵反序刪除並確認 28 表回到空庫 |

人工先以既有 [部署完整驗收 SQL](../scheduler-readiness/02_verify_existing_empty_deployment.sql) 或本次空庫驗收紀錄核對物件版本，再執行 01。使用已驗收的 ORCL 工作階段，為每支腳本另開專用連線及工作表，關閉 auto-commit，使用 SQL Developer 的 Run Script（F5）或 SQL*Plus 執行整支腳本。檢查 PASS、SQL/PLSQL 與客戶端錯誤，並以獨立連線的後置腳本確認提交結果。

資料和腳本審核後，在本機工作副本將 `02_import.sql` 的 `HC_SYNTHETIC_APPROVAL` 設成 `IMPORT_SYNTH-02F4C-R1`。寫入前以 NOWAIT 獨占鎖固定 28 張表，鎖取得後重做結構和空庫檢查。寫入前也會檢查外部 REFERENCES、可見的跨 Schema 外鍵、觸發器及列存取政策。匯入或清除都在各自的單一 DML 交易中完成。任何例外都會回滾並重新拋出，重跑匯入會因非空庫而拒絕。若鎖衝突或提交結果不明，先確認另一條連線的實際資料狀態。測試期間需保留專用空庫，並讓既有應用程式寫入保持停用。 [Oracle 19c LOCK TABLE](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/LOCK-TABLE.html)

### SQL Developer 分階段實機驗收

使用已建立的連線，類型為 Basic、Host 為 localhost、Port 為 1521、Service Name 為 orcl、角色為 Default。每階段在新工作表以相應的測試帳號執行，關閉 auto-commit。使用 F5（Run Script），在 Script Output 核對本階段的 PASS 和全部錯誤訊息，確認後才進下一步。

1. **Owner 預檢**。以 HEALTH_CHECK_TEST 執行 01，預期出現 `PASS: isolated owner, validated schema and 28 empty tables`。此步沒有資料寫入。
2. **Owner 匯入**。在版本庫外的本機工作副本，將 02 的單一核准值由 NOT_APPROVED 改為 IMPORT_SYNTH-02F4C-R1。以 HEALTH_CHECK_TEST 執行該副本，預期出現 `PASS: SYNTH-02F4C-R1 imported, verified and committed`。看到 PASS 後也要確認整段輸出沒有錯誤，再從另一連線驗收。
3. **Owner 後驗收**。以 HEALTH_CHECK_TEST 新連線執行原版 03，預期出現 `PASS: SYNTH-02F4C-R1 table counts and hashes`。此步比對所有 28 張表，包括預期空表。
4. **Reader 後驗收**。以 HC_SCHED_TEST_RO 新連線執行原版 04。先確認 MAIN_AB、MAIN_ABC、GAP_A 各有一行 12 組查詢通過，再確認 `PASS: SYNTH-02F4C-R1 36 Repository SQL assertions across 3 scopes; production probe denied`。驗收後保留批次，停止於人工審核。

任一步出現 ORA、PLS 或 SP2 時，停止後續步驟，保留第一個錯誤與該工作表輸出。若匯入連線中斷或提交結果不明，先確認已提交的狀態；不可盲目重跑匯入。03 或 04 發生錯誤時，先分析已提交批次的差異，等候審核。

### 雜湊與離線驗證

- **來源摘要** `sourceDigest` 是 UTF-8 編碼的緊湊 JSON 之 SHA-256。產生器按來源檔順序構造批次代碼、來源 ID、別名及來源列，再把摘要寫入批次列。該批次列本身在摘要計算後建立。規則文本、日曆內容、事件與 V1 對照都有各自的合成來源摘要。
- **資料及查詢摘要** 每列按明列欄位順序，以 `-:` 表示 NULL，其餘值以「字元長度、冒號、文字」表示。整數使用十進位，時間採固定六位小數，保留時區偏移。CLOB 同時納入完整長度與前 1,000 字元，來源 fixture 限制小於 1,000 字元。以 UTF-8 計算每列 SHA-256，將大寫 hex 依二進位排序串接後再算 SHA-256。空集合用 `count=0` 與 `sha256=null`。Oracle 使用 `STANDARD_HASH`，預檢確認本機 NLS 日曆為 Gregorian，並用固定值檢查 hash 編碼。 [Oracle STANDARD_HASH](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/STANDARD_HASH.html)
- **Java 摘要** 使用 `javaFields` 的欄位順序。VISITS 移除 `PATIENT_ID` 並在最後加入 `SUBJECT_REF`，其他 projection 與 SQL 使用相同表示。比對摘要前也要確認 SQL NULL 保留為 null，以及預期欄位完整存在。
- 從此資料夾用 Node.js 24 執行 `node prepare.mjs`。它讀取版本庫的 28 表 DDL、PK／FK／UNIQUE／CHECK、唯一函數索引與 Repository 查詢，建立記憶體 SQLite 模型，驗證 DML、關聯、查詢、回滾及產物重現。用 `node prepare.mjs --write` 重新產生 SQL 與 expected.json。SQLite 的離線結果仍需人工在 Oracle 驗收 PL/SQL、metadata、NLS、資料型別及鎖行為。

## 測試情境

| 情境 | 觸發方式 | 預期結果 |
| --- | --- | --- |
| 多位受檢者與不同需求 | MAIN_AB | P01 的 BASE 已完成、FOLLOW 待做；P02 的 BASE 待做、AUX 可選且 SKIPPED |
| 同一檢查多站 | BASE 的兩筆 offering | CP1 300 秒、CP2 420 秒。站點資源各消耗 1 單位 |
| 服務時間、區間及前置 | MAIN 版次 2 | FOLLOW 600 秒，ALLOW 08:15 到 09:45。BASE 結束至 FOLLOW 開始的最小間隔為 60 秒；P01 的後續 task 還有 08:17 到 09:45 的範圍 |
| 容量與可用性 | MAIN 版次 2 | CP1 容量 2、CP2 容量 1；BASE 在 CP2 的 offering 於 08:30 到 09:00 BLOCK |
| 取消、未簽到與空值 | MAIN_ABC、GAP | MAIN_ABC 增加 P03 的 CANCELLED visit/task，保留空時間；GAP 的 P02 是 PLANNED，有意不列入 GAP_A |
| 版次與已過濾的資料 | MAIN_AB、舊 expected version | Repo 只取日曆 2 的兩個容量窗；STALE_SNAPSHOT / SOURCE_VERSION_CHANGED，facts 為空。TRAVEL 排除 HINT，EVENTS 排除 FASTING_REPORTED |
| 合成別名遮蔽 | MAIN_AB 然後 MAIN_ABC | 分別 2 與 3 筆 visit，SUBJECT_REF 正確，回傳的 visit map 無 PATIENT_ID。MAIN_AB 不包含 P03 的 task |
| 來源缺件 | GAP_A 與不存在場次 `904400599` | GAP_A 有 facts，回傳 DATA_INCOMPLETE，列出 SESSION_WINDOW_MISSING、SCOPED_VISITS_MISSING、SCOPED_TASKS_MISSING、CAPACITY_WINDOWS_MISSING；不存在場次經獨立合成 scope 回傳 SESSION_MISSING，facts 為空 |
| 正式授權 | 調用常規 Repository bean | ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE，facts 為空；合成 scope 只在獨立測試注入 |
| 跨交易快照 | A 讀取中間，B 提交版次與容量 | A 維持舊版次與容量，新交易讀到同一次提交的新值。以舊版次再次讀取回傳 STALE_SNAPSHOT |

站點可用時段透過容量窗和 offering 的 ALLOW/BLOCK 表示。模型沒有 checkpoint 啟停旗標，容量 CHECK 也不接受 0。Repo 現階段即使成功取得 MAIN facts，仍回傳 `DATA_INCOMPLETE`，因為正式核可、需求與選站證據、規則展開與觀測政策未接線。快照 promotion、求解器結果、發佈與實際流程狀態遷移留待各自的契約與驗收。

## 後續 Java 非空庫驗收

1. 匯入後先通過 owner 與 reader SQL 驗收。用與空庫 `OracleSchedulingLiveIT` 相同的 profile、獨立 DataSource、Schema 及安全輸入方式。建立另一個 opt-in 的非空庫測試入口，保留既有空庫測試。
2. 在測試套件內，以現有 package-private 建構式注入限定 session 與固定合成 IDs 的 scope，跑 MAIN_AB、MAIN_ABC、GAP_A。逐組核對 `expected.json` 的 `version`、筆數、欄位與 `javaSha256`。另檢查 COMPLETED 的 `COMPLETED_AT` 與時區、PENDING 的 NULL、REQUIRED 的 Y/N、ID 與版次的 BigDecimal scale、欄位來源及無原始受檢者 ID 洩漏。
3. 查驗不存在場次、舊版次、空或重複別名、正式授權路徑，以及讀取期間合成授權變化。分別斷言 issues、facts 是否存在及跨場次資料沒有混入。輸出情境、筆數和摘要即可。
4. 若需驗收 solver 輸入，另在測試中使用既有 synthetic assembler 與合成需求、規則展開及觀測證據。資料批次目前提供查詢原始事實及對照，待補的正式契約仍保持拒絕。

### 第二連線測試、清除及回復

- **快照一致性** A 用 reader 和 Repo 的唯讀交易執行 MAIN_AB。以測試專用 JDBC 觀察器在 session 標頭查詢完成、明細開始前停住，透過 latch/timeout 同步。B 用測試 owner 開獨立交易，確認基線後，將 MAIN 的 `ROW_VERSION 7 → 8`、`STATE_REV 9 → 10`，日曆 2 的 `ROW_VERSION 2 → 3` 及內容雜湊，以及 `HC_CP_WINDOW.CP_WINDOW_ID=904400802` 的容量 `2 → 3` 一併更新。每筆以舊值和固定 ID 為條件，應各影響 1 筆。B 提交成功後才放行 A。核對 A 的舊版次與容量 2、新讀取的新版次與容量 3，並核對舊 expected version 被拒絕。每條連線最後完成或回滾自己的交易。 [Oracle 19c 交易一致性](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SET-TRANSACTION.html)
- **恢復基線** B 的測試工具在 finally 或人工補救中，以新值及固定主鍵為條件把三筆改回初值，包含原始日曆摘要。初值取自 fixture，變更前後均檢查筆數。復原提交後用 03、04 核對摘要。若新值不符或有其他程序改動，先保存差異，再決定如何恢復，避免覆蓋未知資料。
- **清除** 在 03、04 通過且使用者審核清除後，於本機副本將 05 的 `HC_SYNTHETIC_APPROVAL` 設為 `CLEANUP_SYNTH-02F4C-R1`。它先驗證整庫精確符合原批次，再把場次轉為 DRAFT 並解除日曆指標，以外鍵反序刪除原批次主鍵。先刪日曆子版次，再刪父版次。每次 DELETE 要求影響 1 筆，提交前要通過全空檢查。有額外列、摘要改變或缺件時，腳本回滾並停止。
- **回到測試基線** 清除後另開連線執行 01，若需重建同一批次，再依同一版資料及核准流程執行 02、03、04。序號值、Schema 物件及 reader 授權維持原驗收基線。

Oracle 匯入完成後，Java 的唯讀驗收指令、並行測試欄位及回復方式見 [非空庫與快照驗收手冊](java-acceptance.md)。
