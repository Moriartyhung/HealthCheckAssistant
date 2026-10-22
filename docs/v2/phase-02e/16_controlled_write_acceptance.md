# Phase 02E-6：單筆 DRAFT 受控寫入工具與最終驗收

最終狀態（2026-10-20，Asia/Taipei）：**指定單筆 DRAFT 場次的受控寫入驗收完成，依使用者實際執行回報登錄；場次保留，服務已恢復 V2 唯讀模式。** 詳見第8節。此次文件更新未呼叫 API、連線 Oracle、執行 POST、變更服務或重新執行測試。

第1～7節保留工具設計、原始操作順序與歷史測試證據；其中「尚未驗證／等待核准／日後執行」描述的是當時階段，最新結果以第8節為準。**目標代碼現已存在，原本的一次性建立授權已使用，不得再次照第3節的啟用／Submit步驟重跑，也不得刪除嘗試標記或測試場次。**

## 1. 固定範圍與檔案

工具依現有 Java DTO、Security、Repository 與 Phase 02B 正式 DDL 製作，不變更應用程式、Schema 或既有操作契約。

| 項目 | 固定值 |
| --- | --- |
| API / Origin | `http://127.0.0.1:8080`，不可替換成 localhost |
| sessionCode | `E6-SAFETY-20261020-01` |
| versionCode | `TCHR2026_608BA873D2379FB0B04A` |
| expectedRulesetRowVersion | 從當次 GET 取得的字串，確認後再 GET 核對；不預填 `"0"` |
| startsAt / endsAt | JSON null / null |
| timezoneRegion | `Asia/Taipei` |
| 伺服器固定狀態 | LIVE + DRAFT、activeCalRev=null、stateRev/rowVersion=0 |

本目錄新增的工具位於 `controlled-write/`：

| 檔案 | 用途 |
| --- | --- |
| `Invoke-DraftSessionAcceptance.ps1` | Windows PowerShell 5.1+ 人工入口；預設 CheckDisabled；含完全離線的 RehearseConfirmation |
| `DraftSessionAcceptance.psm1` | 固定路徑、驗證、Cookie/CSRF、單次提交及唯讀查回 |
| `Test-DraftSessionAcceptanceOffline.ps1` | 使用合成回應的離線測試，不呼叫 API 或 Oracle |
| `10_before_readonly.sql` | 人工執行的部署身分、V1、目標不存在及營運表基準查核 |
| `20_after_readonly.sql` | 全新 Oracle 連線的單筆狀態、子資料及前後筆數查核 |

### 先做完全離線的輸入演練

本模式不需要服務運行、環境變數、帳密或本機收據；不建立 HTTP transport，不讀寫驗收狀態檔，不使用 API。Windows PowerShell 5.1：

```powershell
Set-Location D:\HealthCheckAssistant_V1_Latest
powershell.exe -NoProfile -File .\docs\v2\phase-02e\controlled-write\Invoke-DraftSessionAcceptance.ps1 -Mode RehearseConfirmation
```

PowerShell 7：

```powershell
pwsh -NoProfile -File .\docs\v2\phase-02e\controlled-write\Invoke-DraftSessionAcceptance.ps1 -Mode RehearseConfirmation
```

請在 Windows Terminal／一般互動 PowerShell 主控台執行，不要經 pipeline、輸入重新導向、ISE 或背景工作執行。工具要求 ConsoleHost 且 stdin 未重新導向，否則以 INTERACTIVE_CONSOLE_REQUIRED 拒絕。

先等待 `[CONFIRMATION INPUT START]` 及 `Paste the complete line NOW (1/3):`，再貼入畫面上獨立顯示的完整確認句。只貼句子本身，不含引號、提示文字或 `PS ...>`。演練句固定為：

```text
CREATE ONCE ORCL HEALTH_CHECK E6-SAFETY-20261020-01 V1=3/5/5/4/12/9 REV=OFFLINE-REHEARSAL
```

可先按一次空白 Enter，確認出現「仍等待、尚未確認」訊息，再於第2次提示貼入完整句。**總共最多三次輸入機會**；三次都是空輸入就停止。非空但大小寫、空白或內容不符，立即取消，不會重試該錯誤句。Ctrl+C 可取消。

成功輸出 `State=OFFLINE_CONFIRMATION_PASSED, ApiCalls=0, PostAttempts=0`。這只驗證輸入操作，不證明開關、權限、CSRF、規則 revision 或 Oracle 狀態；演練結果不會核准正式提交，也不建立任何可供 Submit 使用的核准檔。可安全重跑演練。若看到一般 `PS ...>` 提示字元，腳本已結束，不要再貼確認句，重新執行演練命令。

| 模式 | 網路與效果 |
| --- | --- |
| RehearseConfirmation | 完全離線，只練習共用確認輸入；無帳密、標記及 API |
| CheckDisabled | 一次匿名 GET；保存關閉觀測 |
| Preflight | 唯讀 GET、認證與 CSRF；不會送 POST |
| Submit | 重新檢查、完整人工確認後最多一次 POST；有持久化嘗試標記 |
| Verify | 唯讀 GET 查核既有場次；不會建立場次或重送 POST |

## 2. GO / NO-GO

以下為首次提交前的歷史條件；目前該場次已建立，**再次 Submit 為 NO-GO**。完成本次驗收不授權新增另一筆、啟用場次或進行營運寫入。

只有以下條件全數成立才可由使用者執行一次 Submit：

- 已完成 A 的關閉證據，B/C 的明確設定與使用者自行重啟。
- API 僅綁定 127.0.0.1、未信任轉送標頭；操作者確知應用程式 JDBC 指向 orcl / HEALTH_CHECK。API 沒有公開 DB 身分端點，工具不能證明這項對應。
- SQL 前置檢查無 ORA、FAIL 或缺失結果，V1 筆數為 3/5/5/4/12/9，已記錄各營運表基準。
- 合法測試身分具有三項權限；規則仍為指定 DRAFT；目標代碼不存在；CSRF Cookie 與 masked token 契約正確。
- 操作者同意保留該筆準備容器，且本 Windows 使用者沒有此代碼的嘗試標記。

任一條件不符即 NO-GO，不能改成另一個代碼、重設筆數基準、刪除標記或降低安全檢查繼續。驗收期間避免其他人使用相同代碼或執行會改變比較基準的操作；若筆數有差異先釐清，不能視為通過。

## 3. 人工 A～G 操作順序

以下為首次受控驗收的操作參考，不是再次執行指示。使用者實際結果見第8節，本輪僅登錄文件。請在專案根目錄使用新的 Windows PowerShell `-NoProfile` 子程序執行入口，不要 dot-source。不要開啟 transcript、HTTP tracing、偵錯輸出或封包內容紀錄；若組織政策強制記錄，先確認不會記錄憑證。工具不調整 ExecutionPolicy。

### A. 寫入仍關閉：只做 GET

```powershell
Set-Location D:\HealthCheckAssistant_V1_Latest
powershell.exe -NoProfile -File .\docs\v2\phase-02e\controlled-write\Invoke-DraftSessionAcceptance.ps1 -Mode CheckDisabled
```

預期 GET `/api/v2/security/csrf` 得到 503 / FEATURE_DISABLED，輸出 `State=DISABLED, HTTP=503, PostAttempts=0`。此模式不要求帳密，不送 POST，會在本機建立非秘密的關閉觀測收據。不能只依設定檔預設 false 推論正在運行的程序狀態。若回應非此結果，停止，請使用者先檢查目前服務設定；工具不會自行關閉服務或開關。

接著使用 SQL Developer，人工連線核對正確資料庫並執行 `10_before_readonly.sql`。這是獨立的 SELECT 腳本，不由 PowerShell 自動執行。檢查全部六個結果集，記錄時間、AUDIT_SESSION_ID、V1 六表及營運表基準；第五、六段為資料與基準列，不各自提供 PASS 欄，必須人工審查。所有要求均符合才繼續。

### B. 使用者明確設定三權限、開關與精確 Origin

在將用於啟動 Spring Boot 的使用者 PowerShell 工作階段設定下列非秘密值：

```powershell
$env:SPRING_PROFILES_ACTIVE = 'v2-local-dev'
$env:V2_TEST_AUTH_ENABLED = 'true'
$env:V2_TEST_PERMISSIONS = 'V2_READ,V2_PREVIEW,V2_SESSION_MANAGE'
$env:V2_DRAFT_SESSION_WRITE_ENABLED = 'true'
$env:V2_DRAFT_SESSION_ALLOWED_ORIGINS = 'http://127.0.0.1:8080'
$env:SERVER_ADDRESS = '127.0.0.1'
$env:SERVER_FORWARD_HEADERS_STRATEGY = 'none'
```

沿用該工作階段既有合法 `V2_TEST_USERNAME`、`V2_TEST_PASSWORD`、`DB_PASSWORD` 設定；不要用 Get-ChildItem Env:、echo、日誌或對話傳送這些值。若尚未配置合法身分，先依既有本機安全設定流程補齊，不可用固定示範密碼代替。此處不提供讀取另一個程序環境的方法。

### C. 使用者自行重啟

既有設定在啟動時讀取；使用者自行依既有啟動方式重啟 Spring Boot，使 B 生效。工具完全沒有服務啟停命令。確認仍只監聽 `127.0.0.1:8080`，且運行的版本與這次核對的原始碼一致。重啟後若 JDBC 目標或基準可能改變，重新人工執行前置 SQL。

### D/E. 唯讀前置與 CSRF 往返

```powershell
powershell.exe -NoProfile -File .\docs\v2\phase-02e\controlled-write\Invoke-DraftSessionAcceptance.ps1 -Mode Preflight
```

工具匿名 GET helper，要求 401 / UNAUTHENTICATED，依目前 Security 執行順序證明已通過功能開關閘門；這不是 POST 授權成功證據。接著以遮罩提示分別輸入本機合法帳號與密碼。輸入不在命令列、URL、檔案或結果輸出中出現。

驗證內容：

1. GET 指定規則詳情，要求 DRAFT、合法字串 rowVersion、operationallyUsable=false、schedulingReady=false。
2. GET `/api/v2/sessions?sessionCode=E6-SAFETY-20261020-01`，要求 total=0 且 items=[]。
3. 經三權限認證 GET `/api/v2/security/csrf`，要求 200、headerName=`X-HC-V2-CSRF`。
4. 同一 HttpClient 的 CookieContainer 保留 HC_V2_CSRF；要求 HttpOnly、Path=/api/v2、SameSite=Strict、無 Domain/Expires/Max-Age。回應 JSON 的 masked token 與原始 Cookie 值不能相同，不能用 Cookie 值代替 token。

成功輸出 `PREFLIGHT_ONLY`、當次 RulesetRowVersion、PostAttempts=0。Preflight 結束即處置連線與記憶體身分，Submit 會重新提示與重新取得 Cookie/token，不沿用前一程序的 token。

### F. 人工確認，最多一次 POST

```powershell
powershell.exe -NoProfile -File .\docs\v2\phase-02e\controlled-write\Invoke-DraftSessionAcceptance.ps1 -Mode Submit
```

先完成離線演練，再考慮正式提交。Submit 先要求 A 的本機收據存在，且沒有嘗試標記，再重做 D/E。請等 `[CONFIRMATION INPUT START]` 與短提示出現後才貼入畫面上獨立顯示的完整確認句；確認句必須完整、大小寫一致輸入。空輸入最多三次，非空不符立即取消，不會 Trim、自動忽略大小寫或改用 YES。`<當次版本>` 必須以工具顯示的實際數字取代，不能照抄本文件佔位符或演練用 OFFLINE-REHEARSAL：

```text
CREATE ONCE ORCL HEALTH_CHECK E6-SAFETY-20261020-01 V1=3/5/5/4/12/9 REV=<當次版本>
```

此確認同時表示操作者已核對 SQL 基準及應用程式 DB 目標，並同意保留這筆場次。確認後再 GET 規則與代碼；rowVersion 或 rulesetId 若變更，或代碼已存在，即停止，不會偷偷改用新版送出。

取消／輸入錯誤時會說明「本次確認流程未發出 POST、未建立嘗試標記」，並提醒腳本已結束。這不表示其他程序或先前執行的標記不存在；不可刪除任何既有標記。不要把確認句貼到一般 PowerShell 命令提示字元。若人員等待期間 CSRF 已失效，既有拒絕與不重送行為仍適用，不會放寬安全條件。

工具只送六個 DTO 欄位，不送 mode/status/activeCalRev；expectedRulesetRowVersion 使用最後核對的字串，時間為 JSON null。先以 FileMode.CreateNew 原子建立嘗試標記，再最多呼叫一次 POST `/api/v2/sessions`。沒有 -Force、重試、重新命名代碼或清理模式。

同一 CookieContainer 自動帶回 Cookie，POST 使用 GET JSON 取得的 masked token 作為 `X-HC-V2-CSRF`，並帶精確 Origin。工具停用 redirect、系統 proxy、預設 Windows 憑證，逾時 20 秒。不跟隨 Location，只核對其為該筆 sessionId 的相對路徑或固定 base 下的相同路徑。

成功必須同時符合 201、Location、固定場次狀態及全新 HTTP 連線 GET 查回。正常輸出 `CREATED_201_AND_READONLY_VERIFIED`、HTTP=201、SessionId、PostAttempts=1。即使這步成功，仍須 G 的 Oracle 驗收。

### G. 全新連線唯讀驗收

```powershell
powershell.exe -NoProfile -File .\docs\v2\phase-02e\controlled-write\Invoke-DraftSessionAcceptance.ps1 -Mode Verify
```

Verify 只做 GET，使用新 HttpClient 連線查詢列表、詳情與 readiness，核對一筆指定代碼、LIVE/DRAFT、空時間、Asia/Taipei、activeCalRev=null、修訂值0、指定 DRAFT 規則；canRegisterVisit/canOpen/canExecute/schedulingReady 全為 false，assessmentStatus=PARTIALLY_EVALUATED。canSaveDraft 僅要求為布林值，不因操作者日後關閉開關而錯判已有容器。此模式在寫入關閉後仍可查詢，不呼叫 CSRF helper。

Verify 成功只代表 `READONLY_VERIFIED_NOT_PROOF_OF_201`，不能補造先前未觀測的 HTTP 201。

若 API 正常回傳 total=0、items=[]，Verify 現在會以 **SESSION_NOT_FOUND_NO_RESUBMIT** 及明確的「查無場次、不能證明回滾、不得自動重送」訊息停止（exit 1）。它仍要求一筆既有場次才可驗收成功；沒有改成要求場次不存在，也不會以查無資料作為再次 Submit 的授權。格式錯誤的回應不會偽裝成正常查無資料。

另由使用者在 SQL Developer 建立**新的、不共用的 Oracle 連線**後執行 `20_after_readonly.sql`。只開新 worksheet 可能仍共用舊 session；用 AUDIT_SESSION_ID 與前置紀錄比對。必須核對：

- 目標環境相符，目標代碼恰為一筆；指定規則仍 DRAFT，場次固定狀態正確。
- V1 六表仍為 3/5/5/4/12/9。
- 該場次的日曆、Visit、VisitExam、Execution、Token、站點/Offering 時窗皆為0。
- 全表基準 HC_SESSION +1，其餘列出的營運表筆數不變，不能假設原本全為0。

所有結果集與基準比較須人工完整審查；SQL 僅顯示查核結果，不會自動阻止 PowerShell。筆數不能證明資料內容未被更新，也不能排除無關的並行操作；有差異即停止判定驗收通過，先人工調查。

## 4. 防重、防洩漏及失敗處理

本機狀態資料夾為 `%LOCALAPPDATA%\HealthCheckAssistant\Phase02E6`：

- `disabled-observation.json`：時間、固定 endpoint/code、DISABLED 觀測，不含秘密，可重新觀測覆寫。
- `E6-SAFETY-20261020-01.attempt.json`：CreateNew 建立的嘗試保留標記，僅包含固定目標、代碼、規則版本/revision、時間、ATTEMPT_RESERVED，不含 Cookie、token、帳密或個資；不自動移除。

標記是同一 Windows 使用者的保守防重措施，不是跨電腦全域租約，也不證明已發出請求或已 COMMIT。不同操作人不得同時提交；資料庫 SESSION_CODE UNIQUE 是代碼唯一性的最終保護。不得刪標記、換帳號或改腳本來重試。

| 結果 | 操作 |
| --- | --- |
| 前置失敗、401、403、503、DRAFT/revision/代碼/CSRF 不符 | 停止；不送 POST，不降低條件 |
| 人工確認不符 | 停止；沒有 POST |
| CONFIRMATION_EMPTY_LIMIT | 三次空輸入，未確認；本次流程無 POST、無新嘗試標記；先重做離線演練 |
| CONFIRMATION_MISMATCH | 非空但與完整句不相符，立即停止，不再讀下一個輸入 |
| INTERACTIVE_CONSOLE_REQUIRED / CONFIRMATION_INPUT_UNAVAILABLE / CONFIRMATION_INPUT_INVALID | 終端不支援、讀取例外或非單一字串；安全停止，無 POST |
| SESSION_NOT_FOUND_NO_RESUBMIT | Verify 取得正常的空列表；不代表已回滾，也不允許自動重送 |
| ATTEMPT_ALREADY_RESERVED_USE_VERIFY | 只做 Verify 與 SQL 人工核對，不再 Submit |
| POST 後 4xx/5xx、逾時、非201、異常 Location/內容、讀回失敗 | 保留標記；工具以新 HTTP 連線查詢代碼一次，然後失敗停止，不重送 |
| POST_UNCONFIRMED_ROW_PRESENT_USE_VERIFY_AND_SQL | 已查見資料，做 Verify/SQL；不聲稱已觀測201 |
| POST_UNCONFIRMED_NOT_VISIBLE_NOT_PROOF_OF_ROLLBACK | 暫時未查見不代表回滾；不得重送，等待人工調查 |
| POST_UNCONFIRMED_READBACK_FAILED / COUNT_UNEXPECTED | 不確定結果，停止，由人工唯讀查核 |

其他失敗輸出經白名單化的代碼或 UNEXPECTED_FAILURE，不輸出原始 exception/response/header。帳密僅在該程序記憶體中供 Basic 使用，結束時釋放連線並清除參照、BSTR 與 byte[]；CLR 不可變字串無法保證立即物理清零，因此不要傾印程序記憶體。Basic 僅限目前 loopback 本機測試，不是正式網路部署方案。

**不額外做第二次 POST 來證明409**，也不對正式庫注入失敗來測回滾。這輪核准最多一次嘗試；重複提交、交易與失敗情境使用隔離測試。保留測試場次，不產生 DELETE/TRUNCATE、DDL、清理程序或 sequence 操作。將來若要清理，須重新人工核准並先核對所有相依資料，不在本工具範圍。

## 5. 工具製作／修復階段的驗證證據與當時未驗事項

- 初版35個合成案例在本次修訂後仍通過；加上18個新案例，現共 **53個離線案例**，在 PowerShell 7 與 Windows PowerShell 5.1 全數通過。涵蓋關閉、前置、成功、固定 payload、401/403/503、CSRF 異常、DRAFT/revision、確認後競態、標記、逾時有/無查回、未知結果、異常 Location、唯讀復驗及拒絕非法路徑，以及空輸入上限、完整精確比對、輸入錯誤、非互動拒絕、演練與查無場次。
- 離線測試使用假的 transport/JSON，不使用真實帳密、API、Oracle 或 HTTP POST。建立的暫存資料只有合成非秘密標記。Windows PowerShell 5.1 初次受 sandbox 的 registry execution-policy 讀取限制，取得工具執行核准後以相同純離線命令通過；未改 ExecutionPolicy 或使用 bypass。
- 三份 PowerShell 原始碼經語法解析；SQL 為靜態核對的 SELECT/WITH，欄位與 Phase 02B DDL 對照。另做獨立靜態審查，未發現已確認的阻擋問題；該審查未獨立執行測試。
- 工具製作／修復當時未驗證實際服務開關、Basic/CSRF HTTP 往返、運行版本/DB 身分對應、201/commit/readiness、Oracle 筆數與 SQL 執行結果，當時不能據工具測試宣稱正式驗收通過；後續使用者實際回報另記於第8節。新 HttpClient 的 HTTP 查回也不能取代新的 Oracle session 驗收。
- 本工具不能證明正式 Oracle 的交易回滾；該項仍依既有隔離測試及人工後續調查，不執行正式故障注入。

可人工執行純離線測試：

```powershell
powershell.exe -NoProfile -File .\docs\v2\phase-02e\controlled-write\Test-DraftSessionAcceptanceOffline.ps1
```

## 6. 本輪完成範圍

- [x] 先建立離線案例，實作固定路徑、前置、CSRF、人工確認及最多一次 POST 流程。
- [x] 建立遮罩輸入入口、記憶體 Basic、無 redirect/proxy/重試及本機 CreateNew 標記。
- [x] 新增純 SELECT 前後驗收 SQL，對照實際 DTO / DDL。
- [x] 完成離線測試及人工 A～G 說明，區分未實測事項。

初版以 SHA-256 核對既存413個檔案，新增本文件與 controlled-write 五個檔案，合計419個（排除依賴、建置與工具快取目錄）。初版兩份 SQL 各六個 SELECT/WITH 陳述；本次未修改 SQL。正式操作仍須由使用者執行。

## 7. 2026-10-20 最小修復紀錄

使用者回報前次 CONFIRMATION_CANCELLED、嘗試標記=False、Oracle 目標0筆；使用者確認該次沒有送出 POST。這些是人工回報，非本輪對正式服務或資料庫重新驗證。本輪只改入口、共用模組、離線測試及本文件，未連線運行中的 API／Oracle，未讀取真實帳密或驗收標記，未重啟服務或執行正式 Submit。

| 修訂前 | 修訂後 |
| --- | --- |
| 長確認句直接放在 Read-Host prompt，空輸入立即取消 | 獨立顯示完整句、明確 START/END 與短提示；共用函式最多三次空輸入，非空不符立即取消 |
| 無真人輸入演練入口 | RehearseConfirmation 在 transport、環境狀態目錄與帳密邏輯之前分流；演練完成不會進入 Submit |
| Verify 零筆與其他不符共用 SESSION_CODE_PRECONDITION | 正常空列表使用 SESSION_NOT_FOUND_NO_RESUBMIT，明示未找到與禁止自動重送 |
| 取消／失敗未說明輸入時機 | 明確說明未送POST、腳本將結束；不要把確認句輸入一般命令列；演練可重跑 |

證據與限制：

- 先新增測試觀測 Verify 訊息失敗，再修正；新確認函式缺失也曾導致測試失敗，補實作後通過。
- 共53個離線案例在 PowerShell 7及5.1通過；測試使用 synthetic transport，不對正式 API 發出 GET 或 POST。新增案例包含第三次輸入才相符仍只發出一次模擬提交，以及確認不符／三次空白都不建立模擬嘗試標記。
- 在兩個版本的實際 PTY 主控台執行入口 **RehearseConfirmation**，都實測「第一次空 Enter、第二次完整演練句」得到 OFFLINE_CONFIRMATION_PASSED、ApiCalls=0、PostAttempts=0。這次有測到真正 Read-Host 等待與輸入，不只替換 Read-Host 回傳值。該測試使用合成公開確認句，不使用帳密。
- 另在 PowerShell 7 的實際 PTY 輸入三次空 Enter，確認以 CONFIRMATION_EMPTY_LIMIT / exit 1 結束，說明演練未送POST且可重新演練，沒有自動接受或繼續執行。
- PowerShell 5.1 在 sandbox 中先因 AuthorizationManager/登錄讀取限制無法執行；經工具授權後在 sandbox 外執行同一離線測試／演練成功，沒有變更執行原則或使用 bypass。
- 原本取消的實際輸入內容未紀錄，仍不能斷言是 Enter、貼上換行或特定終端造成。這次針對確認流程的可用性與可診斷性修復，不將未證實原因寫成已確認根因。
- LIVE/DRAFT、確認後重新GET、CreateNew嘗試標記、最多一次POST、權限、Origin、CSRF、Cookie與逾時只查回全部保留。正式201、Location、資料內容與新Oracle連線查核仍由使用者後續執行，未因本次離線測試而視為通過。
- 本次獨立唯讀靜態審查未發現已確認的可操作問題；審查者未執行測試或存取服務。以修復前419檔的SHA-256基準比較，只有本文件、入口、模組與離線測試四檔變更，沒有新增或刪除檔案；Java、React、設定及SQL未變更。

本輪完成後停止，不自動接續正式驗收。

## 8. 最終受控寫入驗收結果（人工執行回報）

### 8.1 來源與通過範圍

本節依使用者於本次對話提供的實際驗收結果記錄，文件更新日為2026-10-20（Asia/Taipei）。操作者為使用者；目標為 `orcl / HEALTH_CHECK`。精確執行時間、requestId、原始HTTP/SQL輸出檔及Oracle AUDIT_SESSION_ID未另提供，不自行補值。本輪代理沒有重新連線或重演，證據來源須與前述代理離線測試分開。

**結論：本次指定代碼的單筆 LIVE＋DRAFT 準備容器建立、成功查回、Oracle筆數與子資料查核、以及驗收後關閉寫入均完成。** 這不代表場次已正式開場、規則已發布或V2全部營運流程驗收完成。

| 步驟 | 使用者回報實際結果 | 驗收判定 |
| --- | --- | --- |
| 建立前 CheckDisabled | HTTP 503，PostAttempts=0 | 寫入關閉觀測通過 |
| Preflight | PREFLIGHT_ONLY，RulesetRowVersion=`"0"`，PostAttempts=0 | 當次前置與CSRF契約檢查通過；revision為實際GET結果，不是預填值 |
| 完全離線確認演練 | OFFLINE_CONFIRMATION_PASSED，ApiCalls=0 | 演練通過，不是寫入授權或API驗證 |
| 正式 Submit | CREATED_201_AND_READONLY_VERIFIED，HTTP 201，SessionId=`"1"`，PostAttempts=1 | 一次受控提交成功；此工具成功狀態包含Location、固定狀態及readiness查回比對 |
| Oracle建立後查核 | 指定HC_SESSION恰好1筆，LIVE＋DRAFT，activeCalRev及開始／結束時間NULL，revision均0 | 指定準備容器資料驗收通過 |
| V1資料筆數 | 3／5／5／4／12／9 | 六表筆數與驗收基準一致 |
| 營運資料隔離 | 日曆、Visit、Execution、Token及相關子表均0 | 未建立本次場次的營運子資料，依人工查核回報登錄 |
| 驗收後 CheckDisabled | DISABLED，HTTP 503，PostAttempts=0；使用者確認恢復V2唯讀模式 | 寫入重新關閉；不是服務或JDBC故障，也不代表代理重新測過既有GET API |

成功工具結果表示其檢查已通過；本次未附獨立的原始Location header或readiness JSON，不另捏造原始回應紀錄。也未另回報關閉後獨立執行 `Verify` 的輸出，不將最後一次CheckDisabled替代該項查核。

### 8.2 保留場次與資料生命週期

| 項目 | 保留資料／來源 |
| --- | --- |
| sessionId | `"1"`，正式Submit實際回報 |
| sessionCode | `E6-SAFETY-20261020-01`，本次唯一核准並保留的測試場次 |
| versionCode | `TCHR2026_608BA873D2379FB0B04A`，核准版本；沿用DRAFT，未發布為APPROVED |
| expectedRulesetRowVersion | 當次Preflight為`"0"`；工具在確認後仍重新GET及核對，不作為任何未來提交的固定值 |
| mode / status | LIVE / DRAFT，Oracle人工查核確認；僅為未啟用的準備容器 |
| activeCalRev | NULL，Oracle人工查核確認 |
| startsAt / endsAt | NULL / NULL，Oracle人工查核確認；沒有自行填入開始時間或營業結束時間 |
| timezoneRegion | Asia/Taipei，核准Request固定值；工具成功狀態包含該欄查回比對 |
| stateRev / rowVersion | 0 / 0，Oracle人工查核確認 |
| 處置 | 保留，不刪除、不重設，不升級為OPEN或正式營運場次 |

V1六表對帳明細：

| 表 | 驗收後筆數 |
| --- | --- |
| PATIENT | 3 |
| CHECK_STATION | 5 |
| EXAM_ITEM | 5 |
| EXAM_PREREQUISITE | 4 |
| PATIENT_EXAM | 12 |
| CHECK_CONFIRMATION | 9 |

本次唯讀SQL涵蓋的場次子資料包括 HC_CAL_REV、HC_CP_WINDOW、HC_OFFER_WINDOW、HC_VISIT、HC_VISIT_EXAM、HC_EXECUTION、HC_TOKEN，人工回報均0。本節不把目標場次的零筆擴充成所有未知資料表或其他場次的全表零筆；筆數一致也不等於對V1每一欄做過完整內容稽核。

驗收後維持寫入關閉，保留既有一次性嘗試標記，不能為重跑而刪除、重設或換代碼。此次文件更新未讀取標記內容或另查其磁碟狀態；標記存在不單獨證明commit，本次成功另有201及Oracle查核回報。

### 8.3 仍未涵蓋的驗收與後續限制

- 未對正式Oracle再次POST驗證409、唯一鍵競爭、鎖等待、交易回滾或commit後斷線；相關情境維持既有隔離測試證據，不把單筆成功當作這些真庫測試通過。
- 時間欄位本次為NULL，不證明非NULL TIMESTAMP WITH TIME ZONE綁定、跨時區或Oracle時區檔相容性均已實測。
- 正向Basic／Origin／CSRF鏈在本次提交中成功；不等同本次逐項重做401、403及所有負向安全案例，也不是React／Vite瀏覽器POST整合驗收。
- 規則仍DRAFT，沒有發布日曆、正式Visit、Execution、Token或叫號。MODE=LIVE不能單獨視為已開場；缺少容量、營業結束時間、已發布日曆及未確認移動路徑等條件不得自行補齊。
- 既有V1流程與資料責任保持分離；本次只有筆數對帳，未重跑全部V1／V2 HTTP回歸或整個系統端到端流程。
- 目前HTTP Basic僅限本機開發用途；本次驗收不授權正式網路部署、增加測試場次、重新啟用寫入、清理或更動任何規則狀態。

### 8.4 進度結案與下一步建議

Phase 02E-6以「指定單筆DRAFT受控寫入驗收完成、資料保留、寫入已關閉」結案。原先確認取消的那次未送POST，不能與這次成功的一次PostAttempts=1混算為兩次提交。

建議下一階段先規劃並經人工核准後進行**場次唯讀前端整合**：沿用既有三個場次GET API及本機V2讀取／預覽權限，在React顯示列表、詳情與readiness；用保留場次作為既有資料，不再建立示範資料，清楚呈現DRAFT、未開場及營運阻擋條件，不提供啟用或寫入按鈕。

規則發布守衛、日曆／容量與正式Visit的業務條件及權限交易界線須另立階段審查；智慧排程仍屬V2.1。以上只是建議，本輪不開始任何後續實作。進度摘要同步於 [PROJECT_STATUS](../../../PROJECT_STATUS.md)。
