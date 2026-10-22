# Phase 02D-3：Oracle 實際唯讀整合驗證紀錄

> **最新續驗：2026-10-18 15:05（Asia/Taipei）**。使用使用者已啟動的服務，**沒有重啟或停止服務、沒有索取或讀取資料庫密碼**。HTTP及既有V1 JDBC唯讀資料路徑已成功實測；V2授權後Oracle驗證仍因缺合法API身份而受阻。第一輪「缺DB_PASSWORD／未查V1資料」已不是目前阻礙，以下先列最新證據，再保留第一輪歷史紀錄。

## 最新續驗：實際位址與健康狀態

先以唯讀程序及監聽資訊確認本專案Java程序：應用PID **33360**，父PID33628，實際監聽 **8080**（LocalAddress為`::`）。沒有印出程序完整命令列、環境秘密或憑證。`frontend/vite.config.ts` 的既有proxy目標也是 `http://localhost:8080`；本次以實際監聽為依據，**沒有猜Port或沿用前次18083臨時服務**。

使用位址：**http://localhost:8080**。已在15:05:21完成14次真HTTP GET，摘要留存 `backend/target/phase02d3-current-service-http-results.json`：

|既有路由|實際HTTP|結果|
|---|---:|---|
|`/swagger-ui/index.html`|200|現有服務可回應HTTP|
|`/v3/api-docs`|200|16個path keys，原11個V1業務method/path及8個V2 GET仍註冊|
|`/api/admin/exams`|200|5個檢查項目、4條直接前置關係，預期欄位完整|
|`/api/admin/progress`|200|3筆受檢者進度、12項安排、4項完成，預期欄位完整|

專案未有Actuator依賴或專用health／JDBC診斷路由，所以沒有猜測呼叫`/actuator/health`或新增健康端點。Swagger／OpenAPI只驗證HTTP及metadata，**資料存取證據另由上述兩個V1 API提供**。

## 最新續驗：JDBC及V1唯讀讀取成功

執行GET前已核對程式：ExamCatalogController → PatientManagementService.catalog → findPrerequisites／findExamOptions僅SELECT EXAM_PREREQUISITE、EXAM_ITEM及CHECK_STATION；AdminController／AdminRepository僅SELECT PATIENT LEFT JOIN PATIENT_EXAM計算進度。兩路徑沒有DML、NEXTVAL、發碼或狀態更新。

兩個API真實HTTP200並回傳上述符合契約的資料，證明**目前運行中應用程式的既有JDBC／Oracle資料讀取路徑已可使用**，不再沿用上一輪「無憑證、沒有驗證任何資料讀取」的結論。沒有新建直連SQL工具或執行OracleIT；只讓既有API執行其既有SELECT。原始回應只在記憶體解析，終端及摘要檔只輸出彙總數及欄位完整性，未保存病歷號／姓名或輸出密碼。

驗證範圍仍有限：現有API不回傳SESSION_USER／CURRENT_SCHEMA，本次未獨立核對Oracle當前owner／session身份；HEALTH_CHECK為使用者指定Schema及設定預設，不能把預設值當成查到的SYS_CONTEXT。成功讀取V1也**不證明七張V2表的查詢、權限、TSTZ映射或152筆內容已通過**。未測其餘V1資料路徑，更未呼叫WS1／WS2及任何POST／PUT／DELETE。

## 最新續驗：V2八個GET的實際HTTP

`{v}`=`TCHR2026_608BA873D2379FB0B04A`；所有請求保持未認證，不加假角色、假principal或認證繞過。

|路由|HTTP|結果|
|---|---:|---|
|`/api/v2/rulesets`|401|UNAUTHENTICATED|
|`/api/v2/rulesets/{v}`|401|UNAUTHENTICATED|
|`/api/v2/rulesets/{v}/exam-definitions`|401|UNAUTHENTICATED|
|`/api/v2/rulesets/{v}/locations`|401|UNAUTHENTICATED|
|`/api/v2/rulesets/{v}/checkpoints`|401|UNAUTHENTICATED|
|`/api/v2/rulesets/{v}/offerings`|401|UNAUTHENTICATED|
|`/api/v2/rulesets/{v}/exam-rules`|401|UNAUTHENTICATED|
|`/api/v2/rulesets/{v}/travel-times`|401|UNAUTHENTICATED|

額外明查`/api/v2/rulesets?status=DRAFT`及`?status=APPROVED`也都401。10次V2 GET均回UNAUTHENTICATED、非空requestId及Cache-Control:no-store，沒有WWW-Authenticate challenge。**未認證401行為實測成功**；沒有把拒絕回應當作成功查到規則。

## 最新續驗：已成功、未驗證及目前阻礙

|項目|本次判定|
|---|---|
|現有服務健康／HTTP|已實測：Swagger及OpenAPI200；沒有重啟或停止|
|既有JDBC資料讀取|已實測：兩個既有V1唯讀路徑200及有效資料；不是只看Swagger|
|原V1 API相容性|兩個唯讀路徑及11個method/path註冊已驗；其他原功能未逐項重測，原碼未改|
|V2未登入行為|八個路由及兩個狀態篩選均401，已實測|
|V2合法身份200／角色不足403|仍未驗證：目前沒有可使用的合法登入身份及角色供應流程|
|V2 Oracle筆數|仍未驗證：預期RS1／ED28／LO5／CP43／OF43／ER28／TR4，合計152，不能填作實測值|
|DRAFT／APPROVED授權後語意|仍未驗證：真實請求停在401；不能宣稱預設APPROVED空集合或DRAFT詳情已查通|
|DRAFT狀態|保留使用者人工確認及既有靜態／Mock證據，本輪沒有修改或重新核可|
|目前阻礙|**缺合法V2 API測試身份／身份建立機制**；不再將本代理環境未繼承DB_PASSWORD當成使用者服務的連線阻礙|

## 最新續驗：最小可行身份整合提案與停止點

已重查現有程式：V2Authorization只消費Servlet principal與角色，沒有建立身份；pom沒有Spring Security，main程式沒有登入控制器、認證provider／filter或可信request wrapper。實際401也沒有提供可用challenge。本次沒有找到可直接登入的合法測試身份；不能憑DB_PASSWORD成功啟動就視為已登入API，兩者是不同的憑證與授權域。

最小提案（**待人工核可，未實作**）：

1. 為`/api/v2/**`加入標準認證filter chain，例如Spring Security；只開放已驗證身份的GET，其他method拒絕，既有V1路徑及行為不變。
2. 由人工核可獨立的本機唯讀驗證身份，秘密安全注入、與Oracle密碼分離；以標準登入／HTTP Basic等已核可機制建立principal，授予V2_DEFINITION_READ及必要的V2_DEFINITION_PREVIEW。保留目前V2Authorization檢查；缺設定時維持拒絕，不能permitAll／信任任意身份header／印出自動產生密碼。
3. 預計只涉及pom、新增V2安全設定與安全回歸測試；先驗401、403、合法預覽200及V1相容性，再由使用者核可安排部署。**本次不修改這些檔案，也不重啟現有服務。** 若已有現場可信IdP／容器認證可用，優先提供其合法流程，避免另建身份系統。

較完整的提案細節保留在下方歷史第7節B02；B01的缺密碼敘述僅代表前次代理啟動環境，**本次不要求使用者提供或重新輸入任何資料庫密碼**。

目前停止授權後的V2測試，等待人工核可身份整合方案或提供既有合法登入方式；不是等待資料庫密碼。沒有修改Oracle或前端、沒有直接執行DDL／DML、沒有重跑02B／02C，也沒有停止使用者服務。本次除更新本文件外，905個既有檔案摘要仍為 `12710700591c26a992c615627b6d7aea78eb9655a781e5dcfbda0001df3c1e21`。

---

## 第一輪歷史紀錄（14:50～14:52；以下「本輪」均指前次臨時服務驗證）

下列第1～8節完整保留當時證據。當時的18083臨時服務已停止，與本次使用者啟動、仍運行於8080的服務不同；不得將歷史缺密碼、未讀V1及停止臨時服務的敘述當作目前現況。

日期：2026-10-18（Asia/Taipei）。專案：`D:\HealthCheckAssistant_V1_Latest`。第一輪結論：**服務啟動與未認證HTTP行為已實測；當時Oracle資料整合驗證受阻，未通過整體驗收。**

本輪沒有修改Java、設定、pom、V1 API、Schema、既有資料或認證規則；沒有執行Phase02B／02C、SQL Developer、Migration、任何真實SQL或有寫入副作用的OracleIT。對本機服務僅使用HTTP GET，未建立或冒用測試身份。152筆已匯入及DRAFT狀態仍屬使用者先前人工確認，本輪沒有取得Oracle查詢證據。

## 1. 啟動與連線設定盤點

|項目|本輪檔案／環境證據|
|---|---|
|runtime|Java17.0.12；既有Spring Boot3.5.9封裝JAR `backend/target/health-check-assistant-0.0.1.jar`|
|設定檔|`backend/src/main/resources/application.yml`；main/resources僅此application設定檔|
|JDBC|JdbcTemplate、oracle.jdbc.OracleDriver；URL預設 `jdbc:oracle:thin:@localhost:1521:orcl`，username預設HEALTH_CHECK；這是設定值，不是本輪查到的連線身份|
|密碼|application.yml引用DB_PASSWORD，沒有預設；執行本輪命令的Process環境中DB_PASSWORD不存在。只檢查是否存在，未顯示密碼，也未填佔位／假密碼登入|
|其他環境|DB_URL／DB_USERNAME亦未在本輪Process環境設定，將採application.yml預設；升權HTTP執行環境的相同三個變數也都不存在|
|初始化|spring.sql.init.mode=never；main程式未找到PostConstruct、ApplicationRunner、CommandLineRunner、Scheduled、InitializingBean、SmartLifecycle的自訂啟動hook|
|Hikari|connection-timeout=5000ms；本輪host啟動／GET／停止紀錄無HikariPool啟動訊息，沒有Oracle錯誤碼；不能據此宣稱JDBC已連通|
|憑證來源|backend/.env.example只是範例，程式沒有自動讀取.env；SQL Developer既有登入不等於Spring Boot取得DB_PASSWORD。本輪未搜尋或擷取其他程式憑證|

沒有用SYS帳號、沒有讀取或授予DBA/V$權限，也沒有為了測試改動Oracle帳號／角色。

## 2. 認證架構與合法身份調查

實際入口是 `v2/security/V2Authorization.java`：Servlet request沒有principal時401；principal存在但缺V2_DEFINITION_READ時403；查DRAFT／RETIRED／ARCHIVE還須V2_DEFINITION_PREVIEW。Controller在呼叫Service之前執行此檢查。

pom沒有Spring Security；main程式未找到SecurityFilterChain、AuthenticationProvider、UserDetailsService、建立principal的request wrapper或認證filter。現有V2Authorization是**授權檢查器，不是登入／身份建立機制**。目前embedded Tomcat沒有可供本輪使用的合法登入帳號、Bearer驗證器或角色供應器。MockMvc先前測試注入的principal只存在測試context，不能拿來當真實身份。

沒有發送偽造X-User／X-Roles、手設principal、permitAll、停用V2Authorization或把DRAFT改成APPROVED。原V1 API未新增或改動認證。

## 3. 實際啟動結果

使用既有JAR，僅以命令列將server綁定 `127.0.0.1:18083`，避免向外網開放；不改application.yml、不重建或重新匯入資料。

```powershell
cd D:\HealthCheckAssistant_V1_Latest\backend
& (Join-Path $env:JAVA_HOME 'bin/java.exe') -jar target/health-check-assistant-0.0.1.jar --server.address=127.0.0.1 --server.port=18083
```

第一次沙箱啟動未成功，根因鏈為Tomcat connector → Unable to establish loopback connection → `java.net.SocketException: Permission denied: connect`，不是Oracle登入錯誤或port已占用。取得工具執行權限後，以相同JAR及參數在沙箱外重試成功：

- 14:51:42.088：Tomcat started on port18083。
- 14:51:42.101：Started HealthCheckAssistantApplication in2.831 seconds，process running3.143 seconds。
- `/swagger-ui/index.html` GET **200**；`/v3/api-docs` GET **200**。
- OpenAPI有16個path keys：原11個V1業務method/path、新增8個V2 GET，合計19個method/path。

**成功啟動不等於成功連線Oracle。** DataSource尚未被這些已拒絕／metadata請求使用，DB_PASSWORD仍缺。本輪沒有進行帶錯密碼的試登入或密碼猜測。

本輪建立的Java服務PID6768已在驗證後中止；另以host側PID檢查確認AlreadyStopped，沒有停止任何原有服務。沒有宣稱graceful shutdown log已出現。

## 4. 八個V2路由的實際HTTP結果

以下是在**未認證**狀態的真HTTP GET，不是MockMvc。`{v}`=`TCHR2026_608BA873D2379FB0B04A`。

|API|HTTP|回應code|資料結果|
|---|---:|---|---|
|GET `/api/v2/rulesets`|401|UNAUTHENTICATED|未執行版本查詢|
|GET `/api/v2/rulesets/{v}`|401|UNAUTHENTICATED|未執行詳情查詢|
|GET `/api/v2/rulesets/{v}/exam-definitions`|401|UNAUTHENTICATED|未執行Oracle查詢|
|GET `/api/v2/rulesets/{v}/locations`|401|UNAUTHENTICATED|未執行Oracle查詢|
|GET `/api/v2/rulesets/{v}/checkpoints`|401|UNAUTHENTICATED|未執行Oracle查詢|
|GET `/api/v2/rulesets/{v}/offerings`|401|UNAUTHENTICATED|未執行Oracle查詢|
|GET `/api/v2/rulesets/{v}/exam-rules`|401|UNAUTHENTICATED|未執行Oracle查詢|
|GET `/api/v2/rulesets/{v}/travel-times`|401|UNAUTHENTICATED|未執行Oracle查詢|

另外明確GET `/api/v2/rulesets?status=DRAFT` 與 `?status=APPROVED`，也都實際回 **401／UNAUTHENTICATED**。上述10次V2 GET均有非空requestId與Cache-Control:no-store；未取得任何定義資料或敏感憑證。

**401驗證通過**：未認證請求確實被拒絕。不能將這個結果寫成「8個API已成功查到Oracle」；403角色不足與合法身份200本輪均未實測。

## 5. Oracle實際筆數及狀態語意

|資料表|先前確認／本輪預期筆數|本輪Oracle實測|
|---|---:|---|
|HC_RULESET|1|未查詢／未驗證|
|HC_EXAM_DEF|28|未查詢／未驗證|
|HC_LOCATION|5|未查詢／未驗證|
|HC_CHECKPOINT|43|未查詢／未驗證|
|HC_OFFERING|43|未查詢／未驗證|
|HC_EXAM_RULE|28|未查詢／未驗證|
|HC_TRAVEL_TIME|4|未查詢／未驗證|
|合計|152|不能宣稱本輪核對通過|

本輪沒有建立JDBC連線，也沒有以其他SQL工具繞過API認證取得筆數。SESSION_USER／CURRENT_SCHEMA及Oracle實際連線可用性均未確認。

DRAFT／APPROVED結果分開記錄：

- 未認證時三種列表請求（預設／DRAFT／APPROVED）皆401，已實測。
- 合法預覽身份讀到DRAFT、APPROVED預設不fallback DRAFT、APPROVED列表是否為空：**本輪未驗證**。
- 程式靜態檢查仍為預設APPROVED、明查DRAFT需預覽權；先前208例Mock測試證據見07，但不替代本輪Oracle整合。
- 未修改或偽裝規則狀態；「PUBLISHED」不是HC_RULESET的核可狀態，核可值為APPROVED。

## 6. V1相容性結果

OpenAPI GET200且原11個V1 method/path仍註冊，程式與設定未修改，這是本輪可取得的註冊／檔案證據。**未呼叫V1資料GET**（例如病人exams、next、admin/progress、病人列表、目錄）去嘗試缺密碼的Oracle登入，因此「V1仍能正常讀取Oracle資料」尚未驗證。更沒有呼叫WS1、WS2或任何POST／PUT／DELETE。

先前158例V1自動化回歸通過為02D-2歷史測試證據，不能寫成本輪真庫V1讀取驗收。本輪未重跑測試，也未產生任何資料庫測試資料。

## 7. 阻礙與最小修改方案（僅提案，尚未實作）

### B01：應用程式缺DB_PASSWORD

由人工在準備啟動服務的同一PowerShell session安全輸入密碼／注入秘密，DB_USERNAME必須是HEALTH_CHECK；不用SYS。沿用backend/README的Read-Host -AsSecureString方式或既有核可秘密管理流程，不能在聊天、命令參數、文件、log或Git提供密碼。.env.example不會自動解決此問題；也不應把真密碼填進application.yml。

取得合法環境後才另行驗證SESSION_USER／CURRENT_SCHEMA及JDBC SELECT，不因端口可開或Swagger200就標記DB成功。URL是SID預設，若實際需service-name必須人工確認後提供，不自行改猜。這項只需執行環境設定，**無需改Schema或重新匯入**。

### B02：沒有可建立合法principal／角色的登入流程

建議人工核可一個僅供本機唯讀驗證的最小身份方案，再另外實作與測試：

|預計檔案／範圍|最小職責|
|---|---|
|backend/pom.xml|若採Spring Security，新增對應starter；不引入寫入或資料表|
|v2/security/V2ReadonlyVerificationSecurityConfiguration.java（提案）|專用V2 filter chain，只匹配/api/v2/**，只允許已驗證身份的GET；其他method拒絕；保留現有V2Authorization及預覽角色檢查|
|同一安全設定中的本機驗證profile|人工提供獨立唯讀測試帳號秘密，與Oracle密碼分離；透過標準HTTP Basic authentication建立principal，角色為V2_DEFINITION_READ及經人工核可的V2_DEFINITION_PREVIEW。只綁127.0.0.1，不作未經TLS的對外部署方案|
|設定與停用行為|秘密只從執行環境取得，不寫固定帳密；缺秘密或profile未啟用時維持fail-closed，不讓Boot自動產生測試密碼印至log，也不加入permitAll或相信任意header|
|新增安全回歸測試|確認匿名401、錯誤帳密401、讀取角色無預覽權403、正確權限可查DRAFT；V1原路由／HTTP／JSON及讀取功能不受新filter chain影響|

這是待核可的最小方案，**本輪沒有新增依賴、帳號、profile、filter或認證設定**。如果現場已有可信IdP／容器認證，優先接既有機制，不另造帳密；目前專案中尚未找到可直接使用的這種流程。無論採何方案，都不能把測試principal注入或關閉認證稱為合法登入。

### 人工處理後的續驗範圍

先確認HEALTH_CHECK安全憑證與合法身份流程，再另行GET驗證七表筆數、DRAFT預覽／APPROVED不回退、缺角色403、未登入401，最後以既有V1 GET核對資料讀取；全部仍禁止DML、狀態改寫與重跑02B／02C。身份／DB設定兩項都完成前，不能宣稱Oracle整合驗證通過。

## 8. 留存證據與範圍保護

- 沙箱啟動失敗：`backend/target/phase02d3-startup.log`。
- host啟動成功及服務日誌：`backend/target/phase02d3-startup-host.log`（未啟用逐請求access log）。
- 不含秘密的HTTP狀態摘要：`backend/target/phase02d3-http-results.json`（10次V2 GET＋Swagger及OpenAPI兩次GET）。
- target是暫存建置／驗證產物，之後clean會移除，不當作不可變正式稽核保存。

本輪僅新增本文件。排除本08文件及node_modules／target／build／dist／.gradle／.tools／.git後，905個既有檔案的排序相對路徑＋SHA256 JSON摘要基線為 `12710700591c26a992c615627b6d7aea78eb9655a781e5dcfbda0001df3c1e21`；完成後核對同摘要，原Java／React／設定／SQL與先前文件不變。

**停止狀態：BLOCKED（缺合法API身份及DB_PASSWORD），等待人工處理；不是整體驗收通過。** 本輪已停止服務，不自動修改認證、開放資料或繼續V2寫入／React整合。
