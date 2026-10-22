# Phase 02D-4：開發環境 V2 唯讀 API 身分驗證

日期：2026-10-18（Asia/Taipei）。本版取代先前「缺可信身分來源而停止」的前置調查結論：使用者已明確核准由本機環境變數建立獨立測試身分。本輪完成程式整合與隔離測試；**目前使用者運行中的 API 尚未載入本輪變更，也未進行新的 Oracle HTTP 實測**。

## 1. 採用方案與啟用邊界

沿用08文件的 HTTP Basic → Servlet principal → V2Authorization 方案，使用 Spring Security AuthenticationManager、DaoAuthenticationProvider 與單一 InMemoryUserDetailsManager。密碼由 Spring Security PBKDF2 encoder 產生隨機 salt 的雜湊並驗證，不寫入檔案、資料庫或報告，也不使用 Oracle 帳密作 API 身分。

必須同時具有 `v2-local-dev` active profile 與作業系統環境變數 `V2_TEST_AUTH_ENABLED=true` 才建立測試身分。停用／缺少啟用旗標或未啟用 profile 時，身分庫為空，V2 GET 回401；不會使用 Spring Boot 預設 user 或自動產生登入密碼。明確啟用但缺少帳密／權限或設定不合法時，啟動失敗，錯誤訊息不含提供的值。程式只從 Spring 的 `systemEnvironment` OS 來源讀取測試旗標、帳密與權限，一般設定檔／命令列屬性不能替代。

新增 profile 將服務綁定 `127.0.0.1`，並設定 `server.forward-headers-strategy=none`；不變更 Port。啟用時若實際設定不是明確的 loopback 位址，或啟用 forwarded headers 處理，拒絕啟動。V2 chain 另檢查真實 remote address，只接受 loopback，不相信 X-Forwarded-For。這是使用者核准的本機驗證模式，不是對外部署的身分供應器。

## 2. 權限、回應與 V1 隔離

本次依使用者要求採 **V2_READ、V2_PREVIEW**；08及舊版09提過的 V2_DEFINITION_READ／V2_DEFINITION_PREVIEW 名稱屬歷史提案，現在不是可設定的權限名稱。

|請求／身分|行為|
|---|---|
|未登入、錯誤帳密、損壞 Basic、僅 Bearer|V2 GET 401，WWW-Authenticate Basic challenge|
|有效身分但缺 V2_READ|403；V2_PREVIEW 不自動授予 READ|
|V2_READ|可查 APPROVED；不能讀 DRAFT 清單或子資源|
|V2_READ,V2_PREVIEW|可明確指定 DRAFT，回應仍標示 DRAFT、不可營運使用|
|預設規則清單|仍只查 APPROVED，不會因具有 PREVIEW 而自動 fallback 至 DRAFT|
|非 GET|不授權；保留 CSRF 與安全預設，不新增 V2 寫入能力|
|非 loopback 存取本機測試模式|403，即使偽造 forwarded header|

認證無 session；每次請求須重新提供合法 Basic 憑證。401／403 使用既有 V2ErrorResponse 欄位 code、message、requestId、details，訊息不含帳密。原有400／404等 V2業務錯誤維持原格式。

SecurityFilterChain 僅匹配 `/api/v2/**`，且 servlet security proxy 註冊縮限為 `/api/v2/*`，避免全域 firewall、Basic challenge、CSRF 或安全 header 改變 V1。註冊縮限使用 Boot 3.5.9 的 `securityFilterChainRegistration` bean，已有專門斷言；未來升級 Boot 必須再次驗證。啟用 profile 的 loopback bind 對整個本機伺服器生效，因此此模式下 V1 亦僅能從本機連入；V1 的11個業務路由、認證邏輯、Request／Response 均未變更。

## 3. 修改及新增檔案

以下路徑均相對於 `D:\HealthCheckAssistant_V1_Latest`。

|動作|檔案|用途|
|---|---|---|
|修改|backend/pom.xml|Security starter 與 security-test；Boot 管理版本|
|修改|backend/src/main/java/com/healthcheckassistant/HealthCheckAssistantApplication.java|明確 import V2 security 設定，確保 MVC slice 與正式 context 一致|
|修改|backend/src/main/java/com/healthcheckassistant/v2/security/V2Authorization.java|採用 V2_READ／V2_PREVIEW，保留原有授權與 DRAFT 判斷|
|新增|backend/src/main/java/com/healthcheckassistant/v2/security/V2LocalIdentitySource.java|OS 環境讀取、驗證、密碼雜湊與安全拒絕啟用|
|新增|backend/src/main/java/com/healthcheckassistant/v2/security/V2ReadonlyVerificationSecurityConfiguration.java|V2 chain、Basic provider、401／403、loopback 與註冊範圍|
|新增|backend/src/main/resources/application-v2-local-dev.yml|本機 bind 與 forwarded headers 設定，沒有秘密／Port|
|修改|backend/src/test/java/com/healthcheckassistant/v2/definition/DefinitionApiTest.java|既有35例改由真實 Basic filter/provider 建立身分，Mock JDBC|
|新增|backend/src/test/java/com/healthcheckassistant/v2/security/V2LocalBasicAuthenticationTest.java|10例：Basic、401／403、權限、DRAFT、非GET、loopback、無session|
|新增|backend/src/test/java/com/healthcheckassistant/v2/security/V2LocalIdentitySourceTest.java|12例：設定缺漏、profile、OS來源、bind、權限、hash|
|新增|backend/src/test/java/com/healthcheckassistant/v2/security/V2DisabledAuthenticationTest.java|5例：停用、V2專屬註冊及V1回歸|
|新增|backend/src/test/java/com/healthcheckassistant/v2/security/V2TestIdentity.java|測試專用隨機密碼，不輸出、不供正式身分使用|
|新增|backend/src/test/java/com/healthcheckassistant/v2/security/V2TestEnvironmentInitializer.java|只替換測試 context 的 OS 來源，不改實際環境變數|
|修改／新增|docs/v2/phase-02d/09_readonly_auth_integration.md、10_readonly_auth_test_results.md|本文件與本輪測試報告|

未修改 V1 業務 Java、原 application.yml、React、Android、Migration／匯入 SQL 或 Oracle。沒有新增登入端點、寫入 API 或排程功能。

## 4. 由使用者在本機建立測試身分

必須由使用者在之後啟動新版本的 PowerShell session 設定；不要貼出密碼、不重用資料庫密碼、不將密碼加到命令列參數或設定檔。以下是**供人工操作的範例，本輪沒有執行**：

```powershell
$env:SPRING_PROFILES_ACTIVE = 'v2-local-dev'
$env:V2_TEST_AUTH_ENABLED = 'true'
$env:V2_TEST_USERNAME = Read-Host '本機 V2 測試帳號'
$env:V2_TEST_PERMISSIONS = 'V2_READ,V2_PREVIEW'
$env:V2_TEST_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host '獨立 V2 測試密碼' -AsSecureString)).Password
```

僅查正式核可資料時，權限設定為 `V2_READ`；需預覽目前老師 DRAFT 時，明確設定兩種權限。只支援單一開發用帳號；變更帳號／權限需由使用者重新載入服務設定。帳號1～64字元，不得含冒號、控制字元或首尾空白；密碼長度12～256字元且不得全空白；長度由 Java String 計算。權限必填，不接受其他名稱、空項或重複值。

本輪未改動現有服務及其環境，也不讀取 DB_PASSWORD。環境變數只傳給之後啟動的程序，不會更新既有 JVM。**需要使用者自行安排編譯／部署及重新啟動，才會啟用新機制**；請沿用原有 JDBC 環境及啟動 Port，不要在舊服務仍占用 Port 時額外啟動第二份。若使用 JAR，須先由使用者建置新版本；本輪測試 JAR 位於隔離建置資料夾，原 target JAR 未被替換。

重新載入後，以支援安全憑證輸入的 HTTP 客戶端，對已確認的 loopback URL 發出 Basic GET，先查 `/api/v2/rulesets?status=DRAFT`，再依08所列八個既有路由核對；不要在 URL、shell history、截圖或紀錄中放入密碼／Authorization header。執行後可用 `Remove-Item Env:V2_TEST_PASSWORD` 清除父 shell 的變數；這不會撤銷已啟動 JVM 的身分，撤銷須重新載入設定。

## 5. 驗證結果及尚未驗證

隔離副本 Maven package 成功，**235例、0 failures、0 errors、0 skipped，27個suite**；原208例持續通過，新增27例。詳見10文件。測試使用真實 Spring Security filter／PBKDF2 provider 與 MockMvc，JDBC／Repository 外部邊界採 Mock；不以注入 Servlet principal 當登入成功證據。測試 Basic 密碼於執行期間隨機產生，停用 MockMvc 自動印出請求以避免失敗時輸出憑證。

尚未驗證：使用者目前服務載入新版本、實際 HTTP Basic 呼叫、八個 V2 API 對正式 Oracle 的回應及152筆資料的實測。08已有 V1 JDBC 唯讀成功證據仍屬前次觀察；本輪隔離測試不把它擴張成新的 V2 Oracle 成功結論。未連線／寫入 Oracle，未停止／重啟目前服務。

框架依據：[Spring Security 6.5 密碼儲存](https://docs.spring.io/spring-security/reference/6.5/features/authentication/password-storage.html)、[SecurityFilterChain 匹配規則](https://docs.spring.io/spring-security/reference/servlet/configuration/java.html)。本機解析版本為 Spring Boot 3.5.9／Spring Security 6.5.7。
