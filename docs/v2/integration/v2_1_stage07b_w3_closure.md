# V2.1 Stage 07B W3｜Plan-Store API 真實 HTTP/TCP 實機整合結案（2026-12-01）

> 名稱：本文件的「W3」指 **W3-HTTP**（HTTP/TCP Oracle 實機整合驗收），**不是**設計審查第 8 節原規劃的 W3（P5／P6 重排 API）；後者尚未開始。見 `v2_1_stage07b_api_wiring_design_review.md` 第 8 節表後的名稱說明。

判定：**開發環境 Oracle 真實 HTTP/TCP 實機整合 PASS**。

範圍：只有 Oracle 測試 Schema `HEALTH_CHECK_TEST` 的合成場次 **904400506**；W3 依授權只執行一次（2026-12-01 12:22–12:23，Asia/Taipei），沒有重跑。本文件只是結案摘要，不含密碼、憑證、Cookie、CSRF Token、私人日誌、備份檔、資料庫識別碼或本機路徑；原始日誌與驗收證據保留在本機的驗收資料夾，不提交 GitHub，也沒有覆蓋或清理。

設計與離線驗證見 `v2_1_stage07b_w3_http_tcp_design.md`；W2（MockMvc＋Oracle）見 `v2_1_stage07b_w2_closure.md`。

## 1. 測試方式

- 以 `SpringApplicationBuilder` 啟動**整個應用程式**，內嵌 Tomcat 實際在 `127.0.0.1` 監聽、埠由作業系統指定。用戶端是 `java.net.http.HttpClient`（HTTP/1.1、不經 proxy、不自動帶 Cookie），請求經過作業系統的網路堆疊 → Tomcat → 真實的 Spring Security 過濾鏈 → Controller。**不是 MockMvc。**
- 資料庫是**真實的 Oracle `HEALTH_CHECK_TEST`**，只用最小權限的 Writer 連線；沒有使用 SYSDBA 或 Schema Owner 寫入。SYSDBA 只用於執行前後的唯讀檢查與目錄比對。
- 測試程式：`OraclePlanStoreApiHttpOracleIT`（預設 SKIP，只有 `-Dhc.planstore.http-it=W3-904400506` 才執行）。執行的程式版本是 commit `42d6211`，執行前核對了 15 個相關檔案（IT、HTTP 伺服器與用戶端、W2 IT、Service／Controller／Configuration、PlanStore、安全設定）的 SHA-256。
- 執行模式：`scheduler-oracle-test`＋`HC_PLANSTORE_ORACLE_ENABLED=true`，Schema 白名單只有 `HEALTH_CHECK_TEST`；應用程式預設 DataSource 為一律拒絕連線的隔離版本；100 人展示與草稿場次寫入關閉；正式 OraclePlanStore Spring Bean 沒有啟用。
- 讀取與寫入的 API 測試帳號、密碼都是這次執行時隨機產生；Writer 資料庫密碼以隱藏輸入提供，執行後即清除。
- 執行順序（腳本固定）：前置檢查 → 離線編譯與 W1／W2／W3 離線測試 → 實機 IT（6 項，依序、失敗即停）→ 唯讀事後檢查。

### 1.1 為什麼是 904400506

904400505（代碼 `SYN-07B-W3-HTTP`）已於 2026-11-29 建立（R5 備份、fixture 都 PASS），但在執行前時間窗已結束，所以**保留不用、只讀取**。依授權另建 904400506（代碼 `SYN-07B-W3B-HTTP`）：建立前先做 R6 Data Pump 匯出（30 張表、155 列，比對差異 0），再以單一交易 fixture 建立（`FIXTURE_506=PASS`；fixture 範圍外的目錄差異 0、還原演練 Schema 差異 0、V1 快照不變）。IT 隨之改指向 904400506（commit `42d6211`，只改測試程式）。

904400506 建立後的內容：LIVE／OPEN，STATE_REV 0，時間窗 12 小時；Visit 641／642（CHECKED_IN）、643（PLANNED）；Task 741–749（3 個 Visit × 3 項檢查）全部 PENDING；沒有 Plan、Execution、Event。執行時距時間窗結束還有約 709 分鐘，資料庫與本機時間差 0。

## 2. 六項 HTTP/TCP 實機測試結果

| # | 測試 | 涵蓋 | 結果 |
| --- | --- | --- | --- |
| 1 | theListenerIsReachableOnlyOnLoopback | N1：從 `127.0.0.1` 可連線；實際探測本機 4 個非 loopback 介面位址與 IPv6 `::1`，全部連不上；以讀取帳號 GET plan-state 200，作用中版本 `W3B-V1`、STATE_REV 1 | PASS |
| 2 | authenticationRolesAndTheCsrfCookieOverTcp | H1–H5：原始 `Set-Cookie` 含 `Path=/api/v2`、`HttpOnly`、`SameSite=Strict`；未驗證 401、密碼錯誤 401、只有讀取權限寫入 403、讀取帳號取 CSRF 403；缺 CSRF、只有 Cookie、只有標頭、偽造標頭都 403；確認沒有寫入 | PASS |
| 3 | wrongTargetsMalformedRequestsAndStaleRevisionsWriteNothing | H6–H8：其他場次的 task、場次與 task 不配對、不存在的場次 404；ID 格式錯誤、缺冪等鍵、缺 STATE_REV、帶本文 400；過期 STATE_REV 409 `STALE_PLAN`；PLANNED 的 Visit 開始 409；未開始就完成 409；確認沒有寫入，其他場次不變 | PASS |
| 4 | startReplayReusedKeyAndCompletionOverTcp | H9–H10：task 741 開始 200 `APPLIED`，回應標頭 STATE_REV＋1，Oracle 的開始時間落在請求前後的資料庫時間之間；同鍵同內容 200 `REPLAYED` 且實際時間相同；同鍵不同內容 409 `IDEMPOTENCY_KEY_REUSED`；完成 200；重複完成 409 `ALREADY_COMPLETED`；V2 事件 2 筆 | PASS |
| 5 | concurrentStartsOnSeparateSocketsApplyExactlyOnce | H11：4 個執行緒各自開 socket 同時開始 task 743，恰好 1 個 200、3 個 409，STATE_REV 只加 1；之後完成 200 `APPLIED` | PASS |
| 6 | aRestartedServerRecoversTheStateFromOracle | H12：關閉伺服器並確認原埠不再接受連線、connector 執行緒已結束，再啟動新伺服器（新埠）；從 Oracle 讀回 STATE_REV 5、已完成 2、進行中 0、`replanPending=true`；task 741 執行狀態 COMPLETED；重送原本的開始請求得到 `REPLAYED` 與**原本的**實際時間；Oracle 中本場次 Plan 1、Slot 9、Execution 2、Event 4 | PASS |

合計 6 個測試：**PASS 6，FAIL 0，ERROR 0，SKIP 0**（Maven exit 0）。業務拒絕（4xx）一律以「沒有寫入」驗證，不當成寫入成功。

同次執行的離線前置（不連 Oracle）：`OraclePlanStoreApi*` 共 65 項，0 失敗、0 錯誤，11 項依設計略過（W2 IT 5＋W3 IT 6）；其中 W3 離線 TCP 測試 `OraclePlanStoreApiHttpTest` 6 項、`OraclePlanStoreApiHttpLifecycleTest` 5 項全部 PASS。

## 3. Oracle 實際寫入內容（904400506）

| 項目 | 執行前 | 執行後 | 寫入來源 |
| --- | --- | --- | --- |
| STATE_REV | 0 | 5 | 0→1 Plan 啟用；1→2 開始 741；2→3 完成 741；3→4 開始 743；4→5 完成 743 |
| 場次 ROW_VERSION | 1 | 6 | 同上 |
| Plan | 無 | `W3B-V1`，ACTIVE，無上層版本，9 個 slot，建立者 `plan-store` | IT 前置步驟以 Writer 連線呼叫 `OraclePlanStore.activate`（API 沒有啟用 Plan 的指令；**不是經 HTTP**） |
| Execution | 0 | 2 筆：task 741（offering 311）、743（offering 314），都是 COMPLETED、LIVE、attempt 1 | HTTP API |
| Event | 0 | 4 筆：741、743 各一筆 STARTED、TASK_COMPLETED，來源 V2 | HTTP API |
| Task | 9 個 PENDING | 741、743 COMPLETED（row_version 2，完成時間＝Execution 結束時間）；其餘 7 個 PENDING、row_version 0 | HTTP API |
| Visit 641–643 | CHECKED_IN／CHECKED_IN／PLANNED | 不變 | — |
| SQ_EX | 8 | 10 | — |
| SQ_EE | 15 | 19 | — |

Execution 與 Event 的操作者都是 `v2-api:<寫入測試帳號>`；Event 都綁定 Execution、時間等於 Execution 時間、記錄時間在其之後；Execution 的開始與結束順序正確。

整個測試 Schema 的計數：Plan 3→4、Slot 27→36、Execution 7→9、Event 14→18、Token 0→0。

## 4. 前後資料差異與未改變的部分

- **目錄比對**：執行前後的完整目錄（表、欄位、限制、索引、序列、GRANT、系統權限等）只差在 6 張寫入表（`HC_SESSION`、`HC_PLAN_VERSION`、`HC_PLAN_SLOT`、`HC_EXECUTION`、`HC_EXEC_EVENT`、`HC_VISIT_EXAM`）的資料列與摘要，以及 SQ_EX、SQ_EE；排除這些之後**差異 0**。
- **其他場次**：904400501–505 的場次列前後完全相同；904400503（STATE_REV 12、Execution 5）與 904400504（STATE_REV 5、Execution 2）的歷史摘要相同；501、502、505 的 task 摘要相同；503、504、506 以外的場次沒有任何 Execution（`OUTSIDE_503_504_506=0`）。
- **904400505**：STATE_REV 0、ROW_VERSION 1，沒有任何寫入（IT 從未對它送出請求）。
- **正式 V1（`HEALTH_CHECK`）**：R6 之前、W3 之前、W3 之後三份快照完全相同。
- **還原演練 Schema**：與 R4 記錄相同，維持 LOCKED。
- **備份**：R1、R2、R3、R5、R6 與 5D3 R01 共 6 份 Data Pump 匯出檔，執行前後 SHA-256 都不變。
- **Writer 權限**：執行前核對：CREATE SESSION、14 項表權限、12 項欄位 UPDATE（及已接受的 INHERIT PRIVILEGES 例外），沒有角色、沒有 ANY 權限、對 `HEALTH_CHECK` 沒有權限、沒有其他擁有者的權限、沒有配額、沒有擁有的物件；執行後目錄中的 GRANT 與系統權限行差異 0。
- 執行後資料庫 READ WRITE、沒有 Data Pump 工作、測試 Schema 上沒有殘留鎖。

本輪沒有執行 DDL、GRANT、REVOKE、DROP；沒有清理、重設序列或還原；904400506 的測試資料保留原狀。

## 5. 安全性驗證結果

| 項目 | 結果 |
| --- | --- |
| 監聽位址 | 實際綁定 `127.0.0.1`；4 個非 loopback 介面位址與 `::1` 真實連線都失敗 |
| 驗證與角色 | 未驗證 401、密碼錯誤 401、只有讀取權限 403，全部沒有寫入 |
| CSRF | Cookie 屬性 `Path=/api/v2`、`HttpOnly`、`SameSite=Strict`；只有 Cookie＋標頭成對才通過，其餘組合 403 |
| 寫入範圍 | 只寫入 904400506；錯誤目標 404 且沒有寫入；其他場次、V1、權限、備份、還原演練不變 |
| 冪等與並行 | 重送 `REPLAYED`、鍵重用 409、並行只成功 1 次；重啟後重送仍回原本時間 |
| 程序收尾 | 每次關閉都檢查：埠不再接受連線、connector 執行緒全部結束、埠可重新綁定（重啟前與 `@AfterAll` 各一次）；第二台伺服器以新埠啟動 |
| 憑證外洩 | 執行後掃描 Maven 日誌與 surefire 報告：三組密碼（Writer、讀取帳號、寫入帳號）出現 0 次；日誌與報告中沒有 Authorization、Cookie、CSRF 標頭內容 |
| 本文件與提交檔案 | 不含密碼、Token、資料庫識別碼、本機路徑或主機名稱 |

## 6. 測試限制

1. **伺服器內嵌於測試 JVM**：內嵌 Tomcat 與測試在同一個 JVM 執行，**不是另外啟動的獨立 jar 程序**；封裝 jar 的 SHA-256 核對、獨立程序的啟動日誌與程序結束檢查都沒有實測。
2. **只用本機 loopback HTTP，未使用 TLS**：傳輸未加密，只在 `127.0.0.1`；沒有測試 TLS、反向代理或跨主機連線。
3. **實際測試範圍僅限 904400506**：寫入只發生在這個合成場次；其他場次只被讀取或以 404 拒絕。結果不代表正式資料、正式 Schema `HEALTH_CHECK` 或多場次同時運作的情況。

其他界線（沿用設計文件）：

- 應用程式層的非 loopback 來源拒絕仍只由 W2 的 MockMvc 驗證（真實網路上送不出那種請求）。
- Plan `W3B-V1` 是 IT 以 Writer 直接啟用，不是經由 HTTP；API 本身沒有啟用 Plan 的指令。
- 只執行一次；這是開發環境驗證，不是 Stage 07A 正式驗收（獨立 Instance／PDB）。

## 7. 尚未完成

- 正式 OraclePlanStore Spring Bean 未啟用；Stage 07A 獨立環境要求仍未完成。
- 重排 API 階段（設計審查 §8 原規劃的 W3：P5／P6 重排 API；需 D01 核定與 Supplement 來源核定）尚未開始。
- 06D-2、06B、5D-2 維持 BLOCKED。PR #18 維持 Open，不 Merge。
