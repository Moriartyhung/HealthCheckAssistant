# V2.1 Stage 07B W2｜Plan-Store API 開發環境實機整合驗證結案（2026-11-29）

判定：**開發環境 MockMvc＋Oracle 實機整合驗證 PASS**。

範圍：只有 Oracle 測試 Schema `HEALTH_CHECK_TEST` 的合成場次 904400504；W2 依授權只執行一次，沒有重跑。本文件只是結案摘要，不含密碼、憑證、私人日誌、備份檔、資料庫識別碼或本機路徑；原始日誌與驗收證據保留在本機的驗收資料夾，不提交 GitHub，也沒有覆蓋或清理。

## 1. 測試方式與界線

- HTTP 層用 MockMvc，請求會經過應用程式**真實的 Spring Security 過濾鏈**：寫入專用鏈（`planStoreWriteChain`，HTTP Basic、`V2_READ`＋`V2_EXECUTION_WRITE`、CSRF、來源限制）與既有的 V2 唯讀鏈。
- 資料庫是**真實的 Oracle `HEALTH_CHECK_TEST`**，只用最小權限的 Writer 連線；沒有使用 SYSDBA 或 Schema Owner。
- **這不是透過 TCP 連接埠的真實 HTTP 測試。** 沒有啟動監聽埠的 Web 伺服器，請求不經過網路堆疊；來源位址限制是以 MockMvc 設定的 remote address 驗證，不是真實的連線來源。
- 測試程式：`OraclePlanStoreApiOracleIT`（commit b8dcdec，預設 SKIP，必須明確開啟才會執行）。執行的程式版本是 commit f7d030f，執行前核對了 12 個相關檔案的 SHA-256。
- 執行模式：`scheduler-oracle-test`＋`HC_PLANSTORE_ORACLE_ENABLED=true`，綁定 127.0.0.1；應用程式預設 DataSource 為一律拒絕連線的隔離版本，V1／展示資料庫無法連線；100 人展示與草稿場次寫入都關閉；正式 OraclePlanStore Spring Bean 沒有啟用。
- 讀取與寫入的 API 測試帳號、密碼都是這次執行時隨機產生；Writer 資料庫密碼以隱藏輸入提供。執行後檢查輸出檔，三個密碼都沒有出現；日誌也沒有 Authorization、Cookie 或 CSRF Token。

## 2. H1–H12 結果

| 測試 | 涵蓋 | 結果 |
| --- | --- | --- |
| unauthenticatedWrongPasswordReadRoleCsrfAndRemoteAddressAreRefused | H1–H5：未驗證 401、密碼錯誤 401、只有讀取權限 403、缺 CSRF 403、非 loopback 來源 403 | PASS |
| wrongTargetsMalformedRequestsAndStaleRevisionsWriteNothing | H6–H8：錯誤目標 404、格式錯誤 400、過期 STATE_REV 409、狀態不允許 409；都確認沒有寫入 | PASS |
| startReplayReusedKeyAndCompletionThroughHttp | H9–H10：開始、同鍵同內容重送 REPLAYED、同鍵不同內容 409、完成、重複完成被拒 | PASS |
| concurrentHttpStartsApplyExactlyOnce | H11：同一 task 並行開始，只有 1 個 200，其餘 409 | PASS |
| readsAgreeWithOracleAndARestartedStore | H12：API 讀取與 Oracle 一致，重新建立的 store 讀到相同結果 | PASS |

合計 5 個測試：PASS 5，FAIL 0，ERROR 0，SKIP 0。業務拒絕（4xx）一律以「沒有寫入」驗證，不會被當成寫入成功。

## 3. 904400504 最終狀態

| 項目 | 執行前 | 執行後 |
| --- | --- | --- |
| STATE_REV | 0 | 5 |
| Plan | 無 | 1 版（ACTIVE，9 個 slot） |
| Execution | 0 | 2 筆（task 721、723，COMPLETED，attempt 1） |
| Event | 0 | 4 筆（每個 task 各一筆 STARTED、TASK_COMPLETED） |
| Task | 9 個 PENDING | 721、723 COMPLETED，其餘 7 個 PENDING |
| SQ_EX | 6 | 8 |
| SQ_EE | 11 | 15 |

Execution 與 Event 的操作者都是 `v2-api:<寫入測試帳號>`，事件時間與 Execution 時間一致。

## 4. 未改變的部分

- 正式 V1（`HEALTH_CHECK`）：執行前後快照相同。
- 其他場次：904400501、904400502、904400503 的場次列不變；904400503 的歷史摘要、STATE_REV 12 與 5 筆 Execution 不變；其他場次的 task 不變。
- Reader 與 Writer 權限：前後相同；Writer 仍只有 CREATE SESSION、14 項表權限、12 項欄位 UPDATE（及已接受的 INHERIT PRIVILEGES 例外），沒有角色。
- 還原演練 Schema：不變。
- 備份：執行前後四份 Data Pump 匯出檔雜湊都不變。
- 排除這次寫入的 6 張表的資料列數與 SQ_EX、SQ_EE 之後，測試 Schema 的 catalog 前後差異為 0。

本輪沒有執行 DDL、GRANT、DROP，沒有清理、重設序列或還原。

## 5. 尚未完成

- 真實 HTTP/TCP 測試（見第 6 節）尚未進行。
- 正式 OraclePlanStore Spring Bean 未啟用；Stage 07A 獨立環境要求仍未完成。
- 06D-2、06B、5D-2 維持 BLOCKED。PR #18 不 Merge。

## 6. 真實 HTTP/TCP 測試的前置條件

1. 測試程式：新增以實際監聽埠執行的測試（例如 `@SpringBootTest` 隨機埠，或另以封裝好的 jar 啟動後用 HTTP 用戶端呼叫）。這需要另行授權修改測試程式並審查。
2. 新的合成場次：904400504 已使用，需另行授權建立新場次的 fixture，並在寫入前先做一次備份匯出。
3. 埠與綁定：只綁 127.0.0.1，選定不與 100 人展示或其他服務衝突的埠；確認從其他網路介面連不到該埠。
4. 來源限制的實測方法：因為只綁 loopback，非本機來源的驗證要改成「從非 loopback 位址連不上」，不能再用模擬的 remote address。
5. CSRF 實際流程：用戶端必須先 GET 取得 CSRF cookie，再以 cookie＋標頭送出 POST，並驗證 SameSite、Path、HttpOnly 的實際行為。
6. 憑證與日誌：測試帳號只經環境變數傳入；HTTP 用戶端、伺服器存取日誌、除錯日誌都不能記錄 Authorization、Cookie、CSRF Token；需事先確認存取日誌關閉或已遮罩。
7. 隔離實證：用真實啟動的程序，從啟動日誌與檢查結果確認隔離 DataSource、展示關閉、草稿寫入關閉、沒有正式 OraclePlanStore Bean。
8. 版本核對：執行前核對 commit 與封裝檔（jar）的 SHA-256。
9. 程序收尾：測試結束後確認伺服器程序已停止，埠已釋放，沒有殘留背景程序。
10. 傳輸安全：loopback 上不使用 TLS 是否可接受，需在授權時明確決定。
11. 同樣的保護：場次時間窗至少剩 30 分鐘、只跑一次、失敗保留現場、V1／其他場次／權限／備份前後比對。
