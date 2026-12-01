# V2.1 Stage 07B W3｜真實 HTTP/TCP 測試設計與離線驗證（2026-11-29）

依據：W1 離線 PASS；W2 開發環境 MockMvc＋Oracle 實機整合 PASS（904400504，見 `v2_1_stage07b_w2_closure.md`）；PR #18 已同步，維持 Open、不 Merge。

> **2026-12-01 狀態更新**：實機 IT 已改指向合成場次 904400506（commit `42d6211`；904400505 時間窗已過、保留不用）並依授權執行一次，6 項全部 PASS，判定**開發環境 Oracle 真實 HTTP/TCP 實機整合 PASS**，見 `v2_1_stage07b_w3_closure.md`。下文第 3、6、7 節提到的 904400505 與「本輪未執行」是 2026-11-29 當時的狀態，保留原文不改寫。本文件的「W3」指 **W3-HTTP**（HTTP/TCP 實機整合驗收），不是設計審查第 8 節原規劃的 P5／P6 重排 API（尚未開始）。

本輪只做設計審查、離線實作與完整回歸。**沒有連接 Oracle**，沒有 Data Pump，沒有建立場次，沒有 DDL、DML、GRANT、DROP，沒有修改 904400501–504，沒有修改產品程式，沒有新增或啟用正式 OraclePlanStore Bean。06D-2、06B、5D-2 維持 BLOCKED。

## 1. 現況盤點（唯讀審查）

| 項目 | 現況 |
| --- | --- |
| API（W1） | `OraclePlanStoreApiController`：GET plan-state、GET executions、POST start／complete（不帶本文；`Idempotency-Key`、`X-HC-State-Rev`、選用 `X-HC-Plan-Version`）。 |
| 啟用條件 | API、Service、寫入安全鏈、CSRF 端點都要求 profile `scheduler-oracle-test` **且** `HC_PLANSTORE_ORACLE_ENABLED=true`；沒有 `matchIfMissing`。 |
| 寫入安全（W2） | 獨立 `planStoreWriteChain`（`@Order(1)`）：HTTP Basic、無狀態、需同時 `V2_READ`＋`V2_EXECUTION_WRITE`、CSRF cookie `HC_V2_PLANSTORE_CSRF`＋標頭 `X-HC-V2-CSRF`（HttpOnly、Path=/api/v2、SameSite=Strict）、loopback 來源過濾。讀取走既有 V2 唯讀鏈。 |
| 啟動保護 | 綁定必須是字面 loopback、forwarded headers 為 none；拒絕正式 profile、展示與草稿寫入開關；Writer 必須是 Thin JDBC、不可是 SYS／Owner／Reader；應用程式 DataSource 換成一律拒絕連線的版本，啟動後再檢查一次。 |
| OraclePlanStore | 只由 `OraclePlanStore.forTestOwner` 建立，Schema 只接受 `HEALTH_CHECK_TEST`；不是可注入的 `PlanStore` Bean。 |
| W2 的界線 | MockMvc 經過真實過濾鏈，但沒有監聽埠；來源限制以模擬的 remote address 驗證。 |

## 2. 設計

### 2.1 測試方式：真實 TCP，不用 MockMvc

- 以 `SpringApplicationBuilder` 啟動**整個應用程式**（profile `v2-local-dev`＋`scheduler-oracle-test`），內嵌 Tomcat 在 `127.0.0.1` 上監聽，埠由作業系統指定（`server.port=0`）。設定以命令列參數傳入，優先於 YAML。
- 用戶端是 `java.net.http.HttpClient`（HTTP/1.1、不經 proxy、不自動帶 cookie、不跟隨轉址），每個標頭都由測試明確設定，所以伺服器收到的就是測試送出的內容。請求經過作業系統的網路堆疊，不是直接呼叫 Controller。
- 伺服器與測試在同一個 JVM（內嵌 Tomcat），不是另外啟動封裝好的 jar 程序。這一點在第 6 節列為限制。

### 2.2 網路層驗證（不靠模擬 remoteAddr）

- 讀取 Tomcat connector **實際綁定**的位址，必須是 `127.0.0.1`（不是讀設定字串）。
- 列出本機所有非 loopback 網路介面位址，逐一以真實 socket 連線該埠，必須連不上；IPv6 `::1` 也必須連不上（只綁 IPv4）。
- 從 `127.0.0.1` 的真實請求可以服務；帶 `X-Forwarded-For`／`Forwarded` 標頭不會改變判斷（forwarded headers 關閉）。
- 綁定 `0.0.0.0`、`localhost`、`::` 或 forwarded headers 開啟時，啟動被拒絕，而且該埠從未開始監聽。
- loopback 上暫時使用 HTTP，不要求 TLS（依授權）；不對其他介面開放。
- 應用程式層的 loopback 來源過濾仍保留，由 W2 的 MockMvc 測試覆蓋；因為只綁 loopback，真實網路上無法送出非 loopback 來源的請求，所以 TCP 測試改以「其他介面連不上」驗證。

### 2.3 安全與 CSRF

- HTTP Basic：未驗證 401（含 `WWW-Authenticate: Basic`）、密碼錯誤 401、只有 `V2_READ` 的帳號寫入 403、讀取帳號取不到寫入用 CSRF token（403）。
- CSRF：從 `GET /api/v2/plan-store/csrf` 取得 token 與 `Set-Cookie`；檢查原始 `Set-Cookie` 行含 `Path=/api/v2`、`HttpOnly`、`SameSite=Strict`，沒有 `Domain`；回應 `Cache-Control: no-store`；標頭帶的是遮罩後的 token，與 cookie 值不同。
- 只有 cookie＋標頭成對才通過；只有 cookie、只有標頭、偽造標頭、兩組不同 token 混用都是 403。

### 2.4 命令、冪等與版本

- 錯誤目標 404、格式錯誤 400（ID、缺冪等鍵、缺 STATE_REV、帶本文）、過期 STATE_REV 409 `STALE_PLAN`、未開始就完成 409 `NOT_STARTED`；都確認沒有寫入。
- 開始 200 `APPLIED`，回應標頭 `X-HC-State-Rev`；同鍵同內容 200 `REPLAYED` 且實際時間相同；同鍵不同內容 409 `IDEMPOTENCY_KEY_REUSED`；完成 200；重複完成 409 `ALREADY_COMPLETED`。
- 4 個執行緒各自開 socket 同時開始同一個 task：恰好 1 個 200、3 個 409。

### 2.5 重新啟動與程序收尾

- 重啟：關閉第一台伺服器，確認埠已釋放，再啟動第二台（新的埠）；讀到相同的 STATE_REV、已完成與進行中項目；重送原本的開始請求得到 `REPLAYED` 與**原本的**實際時間；在新伺服器完成進行中的項目。
- 收尾檢查（每次關閉都做）：該埠不再接受連線、這個 connector 的所有執行緒都已結束、該埠可以重新綁定；10 秒內未達成即失敗。
- 埠衝突：先由其他 socket 佔用埠，再以該埠啟動，必須失敗（`PortInUseException`），不留下 connector 執行緒，原本的 socket 不受影響。
- 錯誤設定：每一種都必須在監聽前被拒絕，而且拒絕原因是預期的保護（比對根本原因訊息）。

## 3. 實作（只有測試程式）

| 檔案 | 用途 |
| --- | --- |
| `PlanStoreHttpServer`（test） | 啟動真實監聽的應用程式、取得實際綁定位址與埠、網路層探測（其他介面、`::1`）、執行緒與埠釋放檢查。離線測試可把 `oraclePlanStoreApiService` 換成 H2 版本，換入前仍先執行 `requireIsolated`；其他 Bean、安全鏈與啟動檢查都是應用程式自己的。 |
| `PlanStoreHttpClient`（test） | 真實 socket 的 HTTP/1.1 用戶端；CSRF token 取得與命令標頭組合；不輸出任何憑證、cookie 或 token。 |
| `OraclePlanStoreApiHttpTest`（離線，6 項） | 監聽與網路、驗證與角色、CSRF cookie 屬性與流程、命令與冪等與版本、並行、重啟恢復。儲存層是 H2（MODE=Oracle）測試替身，搭配真實的 `OraclePlanStore` 與目錄 SQL。 |
| `OraclePlanStoreApiHttpLifecycleTest`（離線，5 項） | 執行中仍維持 W2 隔離（唯一 DataSource 是拒絕連線版本，讀取回 503 且不連任何資料庫）；關閉後釋放埠與執行緒；埠衝突；非 loopback／forwarded 綁定；9 種錯誤設定；沒有開關時 API 不存在。 |
| `OraclePlanStoreApiHttpOracleIT`（實機，預設 SKIP） | 只有 `-Dhc.planstore.http-it=W3-904400505` 才執行；與 W2 相同的兩層守門；對 904400505 做 N1、H1–H12（6 項，依序、失敗即停）；重啟後從 Oracle 恢復。本輪未執行。 |

產品程式沒有修改。離線測試的 DataSource 只有 H2 記憶體資料庫或拒絕連線的版本；Writer 設定指向 `127.0.0.1:1`（沒有服務的埠）。

錯誤設定測試的一個說明：同時開啟 `V2_SCHEDULER_INTEGRATED_ENABLED` 時，應用程式會先因為展示功能自帶的第二個 DataSource 而啟動失敗，還沒輪到 plan-store 的互斥檢查；測試只確認它在監聽前被拒絕，不宣稱是哪一個檢查擋下。

## 4. MockMvc 測試與真實 TCP 測試的區別

| | W2（MockMvc） | W3（真實 TCP） |
| --- | --- | --- |
| 監聽埠 | 沒有 | 內嵌 Tomcat，`127.0.0.1`，OS 指定埠 |
| 請求路徑 | 測試直接把模擬請求交給 DispatcherServlet | 用戶端 socket → 作業系統網路堆疊 → Tomcat → 過濾鏈 → Controller |
| 來源限制 | 模擬 remote address | 實際綁定位址＋其他介面真實連線探測 |
| CSRF | 真實 cookie 流程（模擬 cookie 物件） | 原始 `Set-Cookie` 行與 `Cookie` 標頭 |
| 重啟 | 新的 store 物件 | 整個伺服器關閉、埠釋放、重新啟動 |
| 程序收尾 | 不適用 | 埠、執行緒、可重新綁定 |

## 5. 離線回歸結果

Windows 完整回歸（2026-11-29 14:20 起，執行前清除 `DB_*`、`SCHEDULER_ORACLE_*`、`HC_PLANSTORE_*`、`V2_*` 等環境變數，不連 Oracle）：

| 項目 | 結果 |
| --- | --- |
| W3 TCP 測試 | `OraclePlanStoreApiHttpTest` 6 項、`OraclePlanStoreApiHttpLifecycleTest` 5 項，全部 PASS |
| W1、W2 測試 | Service 22、Controller 4、Configuration 8、WriteSecurity 6、CsrfFlow 1、Security 1、EnabledSecurity 1、WriteIdentity 3，全部 PASS，沒有退步 |
| Oracle 實機 IT | 4 個類別共 26 項預設 SKIP（含新的 W3 IT 6 項）；沒有連線 Oracle |
| Java 全量 | 1,506 項，0 失敗、0 錯誤、29 略過（W2 時為 1,489 項；增加的 17 項＝TCP 測試 11＋W3 IT 6） |
| Python | fixtures check、offline unittest、probe-replan、prototype pytest、stage03 全部 exit 0 |
| Web | npm test、npm build exit 0 |
| Android | Patient、Staff 兩個 debug APK 建置成功，腳本 exit 0，本次啟動的 adb server 已停止 |

網路層探測在 Windows 上實際測了 4 個非 loopback 介面位址，全部連不上。

## 6. 限制

- 伺服器與測試在同一個 JVM；沒有測試「另外啟動封裝 jar 程序」的情境。
- HTTP 不加密，只限 loopback。
- 應用程式層的非 loopback 來源拒絕仍只由 MockMvc 驗證（真實網路上送不出那種請求）。
- 實機 IT 已準備，尚未執行；需要新的合成場次與另行授權。

## 7. 新合成場次與備份準備方案（本輪不執行）

| 項目 | 方案 |
| --- | --- |
| 場次 | 904400505，代碼 `SYN-07B-W3-HTTP`，LIVE／OPEN，STATE_REV 0；不重用 904400503、904400504 |
| 資料 | Visit 904400631／632（CHECKED_IN）、633（PLANNED）；Task 904400731–739（3 個 Visit × 3 項檢查），全部 PENDING；沒有 Plan、Execution、Event |
| 建立前備份 | 以 `HEALTH_CHECK_TEST` 執行 Data Pump 匯出（R5，新檔名，不覆蓋 R1–R3），核對匯出列數與目錄快照，記錄 SHA-256 |
| 建立方式 | 單一交易的 fixture SQL，執行前保存原稿，執行腳本有防重跑、前後目錄比對（範圍外差異 0）、V1／其他場次／Reader／Writer 權限／還原演練 Schema／既有備份不變 |
| 時間窗 | 開始後至少 2 分鐘、結束前至少 30 分鐘；不延長 |
| W3 實機執行 | 與 W2 相同的單次執行腳本：前置檢查、離線編譯、隱藏輸入 Writer 密碼、每次產生測試帳號、輸出檔密碼掃描、事後比對 |
| 預期結果 | 904400505：STATE_REV 0→5、Plan 1 版（9 時段）、Execution 2（731、733）、Event 4；SQ_EX 8→10、SQ_EE 15→19；904400503（12／5）與 904400504（5／2）不變 |
