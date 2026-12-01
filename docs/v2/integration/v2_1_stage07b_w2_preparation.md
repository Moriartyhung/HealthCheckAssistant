# V2.1 Stage 07B W2｜隔離 Oracle 測試準備（2026-11-29，未執行）

依據：W1 已提交（845c92e），完整離線回歸通過（Java 1,472 項 0 失敗，Python、Web、兩個 Android APK 通過）。本文件只做設計與準備。本輪沒有連線 Oracle，沒有建立場次，沒有執行 DDL、DML、GRANT，沒有啟用實機 Bean，904400503 不變，100 人展示不變，不 Push、不 Merge。06D-2、06B、5D-2 維持 BLOCKED。

已採用的決策：寫入權限名稱 `V2_EXECUTION_WRITE`；只允許本機；必須有獨立測試身分驗證，不能只靠來源 IP；CSRF 依實際驗證方式決定，不關閉全域防護；只用 `HEALTH_CHECK_TEST`；必須同時有 `scheduler-oracle-test` 與 `HC_PLANSTORE_ORACLE_ENABLED=true`；不與 100 人展示同時啟用；使用新場次，904400503 保持原狀；Writer 與 Reader 維持最小權限。

## 1. W1 的四處設計差異（逐項，均未視為已獲授權）

| # | 設計審查原文 | W1 現況 | 風險 | 建議 |
| --- | --- | --- | --- | --- |
| 1 | 有 `v2-local-dev` profile 就拒絕啟動 | 改為檢查兩個展示開關（`V2_SCHEDULER_INTEGRATED_ENABLED`、`V2_SCHEDULER_DEMO_ENABLED`）與正式 profile；允許 `v2-local-dev` | `v2-local-dev` 下還有其他本機功能，例如草稿場次寫入（需 `V2_DRAFT_SESSION_WRITE_ENABLED=true` 與三個權限）。若同時開啟，同一程序會多一個經由 `spring.datasource` 寫入 `HEALTH_CHECK`（不是 `HEALTH_CHECK_TEST`）的功能 | 採用現況：本機測試身分只存在於 `v2-local-dev`，拒絕它就沒有任何身分可呼叫 API。W2 執行腳本另外清除所有 `V2_*`、`DB_*` 環境變數，只設定 W2 需要的項目（草稿場次寫入因此維持關閉），。W2 第 1 階段另外加上程式保證（不依賴不存在的埠）：此模式下應用程式的 DataSource 換成一律拒絕連線的版本，V1 與所有 V2 `JdbcTemplate`（含草稿場次寫入）都連不到任何 Schema；啟動後檢查只有這一個 DataSource、沒有合成展示、草稿場次寫入關閉，否則拒絕啟動；並要求綁定字面上的 loopback 位址 |
| 2 | 啟動時以 `SYS_CONTEXT` 確認 `CURRENT_SCHEMA` | 啟動時不連線，所以不檢查 | 設定錯誤（例如 Writer 指到別的資料庫）要到第一個請求才發現 | 採用現況，另以兩層檢查補足：所有 SQL 都寫死 `HEALTH_CHECK_TEST.`；W2 IT 與執行腳本在第一次寫入前以 Writer 連線檢查 DBID、`SESSION_USER`、`CURRENT_SCHEMA`、`ISDBA`、角色數與權限數（第 6 節）。若要改成程式在第一次使用時自行檢查，需另行授權修改產品程式 |
| 3 | POST 本文帶 `{offeringId}` | POST 不帶本文；時段取自現行排程；帶本文一律 400 | 無安全風險；用戶端無法自選站點、時間或操作人員 | 採用現況，並更新設計文件 |
| 4 | P2／P3 需要新的寫入安全規則 | 未實作；既有 V2 安全鏈對 `/api/v2/**` 只允許已驗證的 GET，POST 一律 403 | 現況安全（寫入完全關閉），但 W2 無法測試寫入 | 依第 2 節實作，需另行授權（產品程式修改） |

## 2. 測試身分驗證與 `V2_EXECUTION_WRITE`（W2 第 1 階段已實作）

**兩個獨立的本機測試身分**

| 身分 | 環境變數 | 權限 | 用途 |
| --- | --- | --- | --- |
| 唯讀 | 既有 `V2_TEST_USERNAME`／`V2_TEST_PASSWORD`／`V2_TEST_PERMISSIONS=V2_READ` | `V2_READ` | 查詢 API；W2 用來驗證「權限不足」 |
| 寫入 | 新增 `V2_EXECUTION_TEST_USERNAME`／`V2_EXECUTION_TEST_PASSWORD` | `V2_READ`＋`V2_EXECUTION_WRITE` | 開始、完成 |

規則（沿用 `V2LocalIdentitySource` 的既有限制）：
- 只在 `scheduler-oracle-test` 且 `HC_PLANSTORE_ORACLE_ENABLED=true` 時才建立寫入身分；其他情況下即使設定了也不建立。此模式下若缺少寫入身分就拒絕啟動。唯讀身分仍由既有 `v2-local-dev` 規則建立。
- 只從作業系統環境變數讀取，不從設定檔讀取；密碼至少 12 字元，以 PBKDF2 雜湊保存在記憶體；兩個帳號名稱必須不同；設定不完整就拒絕啟動，錯誤訊息不含帳號或密碼。
- `server.address` 必須是字面上的 loopback（127.0.0.1 或 ::1），且 `server.forward-headers-strategy=none`。
- `V2_EXECUTION_WRITE` 只用於這兩個 POST，不加到既有的 `V2_TEST_PERMISSIONS` 允許清單，避免既有唯讀身分被誤設為可寫。

**新的安全鏈 `planStoreWriteChain`**（只在上述條件下建立，`@Order(1)`，在草稿場次鏈之後、既有唯讀鏈之前）
- 範圍：只比對 `POST /api/v2/sessions/{id}/tasks/{id}/start|complete`（ID 格式由 Controller 驗證，回 400）與 `GET /api/v2/plan-store/csrf`，其他路徑仍由既有鏈處理（GET 需 `V2_READ`，其他 POST 拒絕）。
- 驗證：HTTP Basic，無狀態，不建立 Session。
- 授權：同時具備 `ROLE_V2_READ` 與 `ROLE_V2_EXECUTION_WRITE`。
- 本機限制：`remoteAddr` 必須是 loopback；這只是第二層，主要靠帳號密碼驗證。
- CSRF：保留。理由是 HTTP Basic 的帳密會被瀏覽器快取並自動附帶，CSRF 仍然可能發生。做法比照既有草稿場次鏈：獨立 Cookie `HC_V2_PLANSTORE_CSRF`（HttpOnly、SameSite=Strict、Path=/api/v2）加上請求標頭 `X-HC-V2-CSRF`，並提供同一鏈下、需要寫入身分的 `GET /api/v2/plan-store/csrf` 取得 token。只作用在這條鏈，不關閉、不改變任何既有鏈的 CSRF。
- 錯誤格式：401 `UNAUTHENTICATED`、403 `FORBIDDEN`，與既有鏈相同。

替代方案（不建議）：不用 CSRF token，改以「必須帶自訂標頭＋不開放 CORS＋拒絕跨來源 `Origin`」防護。較簡單，但與既有草稿場次鏈的做法不一致。

## 3. HTTP 安全測試設計（W2 IT：`OraclePlanStoreApiOracleIT`）

透過完整應用程式與真實安全鏈（MockMvc，不開網路埠）測試。以下各項都不應寫入，除非標示「寫入」。

| # | 情境 | 預期 |
| --- | --- | --- |
| H1 | 未登入 GET plan-state、未登入 POST | 401 |
| H2 | 寫入帳號密碼錯誤 | 401 |
| H3 | 唯讀帳號 POST start | 403 |
| H4 | 寫入帳號但沒有 CSRF token | 403 |
| H5 | 寫入帳號＋CSRF，但來源位址非 loopback | 403 |
| H6 | 錯誤場次：504 的路徑帶 503 的 Task、503 的路徑帶 504 的 Task、不存在的場次 | 404（在存取 store 前拒絕）；IT 送出前先以 SQL 證明這些組合不屬於同一場次，絕不對 501／502／503 的實際 Task 送出命令 |
| H7 | 非數字 ID、缺 `Idempotency-Key`、缺 `X-HC-State-Rev`、帶本文 | 400 |
| H8 | 過期版本號；PLANNED 受檢者開始；未開始就完成 | 409 `STALE_PLAN`／`VISIT_NOT_ELIGIBLE`／`NOT_STARTED` |
| H9 | 開始 721（寫入）；相同鍵與內容重送；相同鍵不同版本號 | 200 `APPLIED`；200 `REPLAYED`（原實際時間）；409 `IDEMPOTENCY_KEY_REUSED` |
| H10 | 兩秒後完成 721（寫入）；再用新鍵完成一次 | 200 `APPLIED`（完成時間晚於開始）；409 `ALREADY_COMPLETED` |
| H11 | 四條執行緒以不同鍵、同版本號開始 723 | 恰 1 個 200，3 個 409；之後完成 723（寫入） |
| H12 | 查詢 executions、plan-state；新建 store 讀回 | 與 Oracle 一致；版本號 5；2 項完成；`replanPending=true` |

另外檢查：開始時間落在請求前後的資料庫時間之間；事件的 `ACTOR_REF` 是 `v2-api:<寫入帳號>`；904400503 的 STATE_REV 全程是 12。前一項沒通過時，後面的測試在寫入前就停止。

## 4. 新的合成測試場次

| 項目 | 內容 |
| --- | --- |
| 場次 | `904400504`，代碼 `SYN-07B-W2-API`，LIVE／OPEN，規則集 904400101，日曆版本 1 |
| 時窗 | 資料庫時鐘取整分減 10 分鐘起，12 小時（建立時決定） |
| 受檢者 | 621（P01，CHECKED_IN）、622（P02，CHECKED_IN）、623（P03，PLANNED）；沿用既有合成受檢者，`U_VI_01` 以場次區分，不衝突 |
| Task | 721–729 = 3 位受檢者 × 檢查 301／302／303（303 非必做），全部 PENDING |
| Offering | 311／313／314（與 904400503 相同，已驗證對應） |
| 建立方式 | `HEALTH_CHECK_TEST` 執行單一交易（同 904400503 已審查並執行過的腳本，只換 ID）；任何錯誤整筆回滾 |
| 額外保護 | 建立前確認 904400503 恰為 R2 結果（STATE_REV 12、Execution 5、Plan 2），904400503 以外沒有任何執行或計畫；建立後再確認 503、501、502 未變 |
| 首版排程 | API 沒有套用排程的命令，W2 IT 會先以 Writer 直接 `activate` 一版 `W2-V1`（9 個時段）；這是 W2 的第一筆寫入 |

## 5. 寫入前備份與還原驗證

- **R3 匯出（建立場次前）：** 同 R2 方法（`expdp HEALTH_CHECK_TEST@orcl`，密碼由你輸入），新檔名 `HC_TEST_PREW2_R3.DMP`、`hc_test_prew2_r3_export.log`、作業 `HC_TEST_PREW2_R3_EXP`；檔案已存在就停止，`REUSE_DUMPFILES=NO`。
- **匯出前檢查：** 目錄雜湊必須等於 R2 結束時的狀態（143A7657…）；V1、HC_RESTORE_DRILL、R2／R1／R01 備份不變；目錄是 30 表、111 筆。
- **還原驗證（第 1 級，不匯入）：** 匯出日誌必須逐表列出與目錄完全相同的 30 張表與每張表的筆數；記錄 dump 大小、SHA-256、ACL；匯出後目錄雜湊不變。
- **第 2 級（可選，另行授權）：** 以 R4 已驗證的 DBMS_DATAPUMP `SQL_FILE` 預覽 R3（不建立物件）；或還原到新的鎖定空白 Schema 並嚴格比對（需新建帳號）。兩者都不碰 `HC_RESTORE_DRILL`。
- **既有證據不受影響：** 所有輸出用新檔名與新資料夾 `stage7i-w2`；R1／R2／R4 的檔案、904400503 的歷史都不修改；腳本會核對它們的雜湊值。
- **W2 後的原地還原：** 不在本計畫內；如需要，比照 Stage 7C 的 R-B 方案另行審查與授權。

## 6. Writer 連線與 CURRENT_SCHEMA 檢查

1. **SYSDBA 唯讀（執行腳本）：** 沿用 `writer-rejudge-readonly.sql`：系統權限只有 CREATE SESSION、無 ANY、無角色、14 項表權限、12 項欄位權限、無配額、不擁有物件、`INHERIT PRIVILEGES` 只有那一筆已接受的例外。
2. **以 Writer 本身連線（W2 IT 前置，寫入前）：** 預期的 DBID；`SESSION_USER = HC_SCHED_TEST_RW`；`CURRENT_SCHEMA = HC_SCHED_TEST_RW`（不切換到 Owner，所有 SQL 明寫 `HEALTH_CHECK_TEST.`）；`ISDBA = FALSE`；`SESSION_ROLES` 0；`USER_TAB_PRIVS`（Owner 為 HEALTH_CHECK_TEST）14、`USER_COL_PRIVS` 12。
3. **應用程式設定（W1 已實作）：** 只有 test profile；Writer 不得是 SYS、SYSTEM、Owner 或 Reader，也不得與 Reader 同帳號；必須是 Thin JDBC URL。
4. **V1 隔離（W2 第 1 階段已實作）：** 此模式下應用程式 DataSource 一律拒絕連線，啟動後檢查只有這一個 DataSource；W2 IT 另把 `spring.datasource.url` 指向不存在的本機埠，作為第二層。

## 7. 準備好的檔案（全部未執行）

接收端本機的 W2 腳本資料夾（不上傳 GitHub）：

| 檔案 | 用途 | 執行身分 |
| --- | --- | --- |
| `prew2-export.par`、`Run-PreW2Export.PREPARED.ps1` | R3 匯出與第 1 級驗證 | HEALTH_CHECK_TEST（密碼由你輸入）＋SYSDBA 唯讀檢查 |
| `fixture-504-DEPLOY.PREPARED.sql`、`fixture-504-verify-readonly.sql`、`Run-Fixture504.PREPARED.ps1` | 建立並驗收 904400504 | HEALTH_CHECK_TEST＋SYSDBA 唯讀 |
| `w2-state-readonly.sql` | 504 狀態、503 摘要、全表計數、序號、鎖 | SYSDBA 唯讀 |
| `Run-W2.PREPARED.ps1` | 唯讀前置 → 離線編譯檢查 → W2 IT → 唯讀驗收 | Writer（密碼隱藏輸入）；兩個測試身分每次執行隨機產生、不落地 |

Repository：`OraclePlanStoreApiOracleIT.java`（W2 IT，預設跳過；已離線編譯並確認 5 項全部跳過）。

保護機制：
- 執行腳本內的 W2 程式 Commit、程式檔雜湊、R3 dump 雜湊都是佔位值，未在授權時填入就拒絕執行。
- 主日誌已存在就拒絕重跑。
- W2 IT 在寫入前檢查 `planStoreWriteChain` 是否存在，不存在就停止。
- 執行後檢查密碼與兩組測試身分的密碼都沒有出現在任何輸出檔。

## 8. W2 預期新增或修改的資料

| 步驟 | 物件 | 預期變化 |
| --- | --- | --- |
| R3 匯出 | Data Pump 目錄 | 新增 `HC_TEST_PREW2_R3.DMP`、`hc_test_prew2_r3_export.log`；資料庫內容不變 |
| 建立場次 | `HC_SESSION` | 新增 1 列（904400504） |
| | `HC_CAL_REV` | 新增 1 列 |
| | `HC_VISIT` | 新增 3 列（621–623） |
| | `HC_VISIT_EXAM` | 新增 9 列（721–729） |
| | 合計 | 111 → 125 列 |
| W2 IT | `HC_PLAN_VERSION` | 新增 1 列（`W2-V1`，ACTIVE） |
| | `HC_PLAN_SLOT` | 新增 9 列 |
| | `HC_EXECUTION` | 新增 2 列（721、723，COMPLETED） |
| | `HC_EXEC_EVENT` | 新增 4 列（STARTED／TASK_COMPLETED × 2，`v2-api:w2-writer`） |
| | `HC_VISIT_EXAM` | 修改 2 列（721、723 → COMPLETED） |
| | `HC_SESSION` | 修改 1 列（904400504 STATE_REV 0 → 5） |
| | 序號 | SQ_EX 6 → 8，SQ_EE 11 → 15 |
| | 合計 | 125 → 141 列 |
| 不變 | 904400501／502／503、V1 `HEALTH_CHECK`、`HC_RESTORE_DRILL`、Reader／Writer 權限、R1／R2／R01 備份、結構與授權 | 寫入範圍外差異 0 |

## 9. W2 正式執行前需要再次授權的操作

1. ~~產品程式修改（離線）~~：W2 第 1 階段已授權並實作（寫入身分、`planStoreWriteChain`、DataSource 隔離、離線安全測試）。
2. **R3 寫入前匯出：** 執行 `Run-PreW2Export.PREPARED.ps1`（新增檔案；資料庫不變）。
3. **建立 904400504（DML）：** 執行 `Run-Fixture504.PREPARED.ps1`。
4. **W2 實機測試：** 在授權時填入 Commit 與雜湊值、計算啟動腳本雜湊，執行 `Run-W2.PREPARED.ps1`（包含以 Writer 寫入首版排程與兩項完成）。
5. **可選：** R3 第 2 級還原驗證（SQL_FILE 預覽或還原到新空白 Schema，後者需新建帳號）。
6. **不在本計畫內：** W2 後原地還原、清理、重設序號、正式環境、正式 Owner、重新排程 API、QUEUED／取消／略過／報到。

06D-2、06B、5D-2 維持 BLOCKED。
