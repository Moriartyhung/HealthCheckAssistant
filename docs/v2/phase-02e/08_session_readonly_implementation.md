# Phase 02E-3：場次唯讀API實作

日期：2026-10-19（Asia/Taipei）。本輪新增三個GET，使用Java17／Spring Boot3.5.9／JdbcTemplate及現有V2 Basic READ/PREVIEW，沒有寫入API、Oracle修改或React變更。正式Oracle未連線；使用者目前服務未停止／重啟。

## 1. 已實作路由

|GET|用途／格式|
|---|---|
|/api/v2/sessions|`{items:[SessionResponse],total,page,size}`；空場次200及空items，不建立資料|
|/api/v2/sessions/{sessionId}|SessionResponse＋readiness；父不存在404／SESSION_NOT_FOUND|
|/api/v2/sessions/{sessionId}/readiness|ReadinessResponse、缺件與部分評估結果|

列表query：status=DRAFT/OPEN/CLOSED/ARCHIVED、versionCode、localDateFrom/To（嚴格YYYY-MM-DD，1～9999年且起日≤迄日）、page≥0預設0、size1～100預設20。未知／重複query、空參數、非法enum／日期／分頁均400；page最大Integer.MAX_VALUE，offset以long安全乘法計算。ID僅接受1～19位正整數的標準十進位字串，不接受前導0、小數、負數；以BigDecimal bind，不轉long。

日期篩選為每場TIMEZONE_REGION下的當地STARTS_AT日期，起迄均包含；未知STARTS_AT不參與有日期條件的結果。沒有日期條件時仍保留未知日期場次。時區或開始政策不合法時，無日期條件的詳情會以null localDate／TIME_POLICY_INVALID呈現，不補JVM時區或今天；有日期條件的Oracle區域轉換限制見§6。

SessionResponse：sessionId、sessionCode、rulesetId、versionCode、mode、status、startsAt、endsAt、timezoneRegion、activeCalRev、stateRev、rowVersion、localDate、readiness。ID／revision均字串，時間OffsetDateTime保留offset與微秒，null不變0。沒有SESSION_DATE、ACTIVE_PLAN_RUN_ID等未部署欄位；localDate為region推導值。

## 2. 權限與相容性

沿用V2Authorization及現有SecurityFilterChain，不新增角色、身份來源或登入route。所有請求先需V2_READ；有PREVIEW才能讀未發布／歷史資料。場次metadata採保守範圍：

- READ而無PREVIEW：列表SQL只納入RULESET=APPROVED、MODE=LIVE、場次STATUS=OPEN/CLOSED，total也只計同一授權集合。明查DRAFT／ARCHIVED filter回403；versionCode filter若不在可見集合回空，不洩漏該版本存在性。
- 詳情／readiness再次驗相同邊界；未核可RS、場次DRAFT或歷史場次皆403。PREVIEW不能替代READ。
- 本機READ+PREVIEW可讀全部場次定義metadata，**沒有返回病人／visit資料或操作者欄位**。此為既有本機身份範圍，不代表網路部署的逐場scope系統已實作。

401／403／400／404／500沿用V2ErrorResponse與no-store；非預期錯誤走既有安全requestId日誌，不回SQL／帳密。現有chain繼續拒絕POST等及HEAD，即使帶合法Basic與CSRF也不開場次寫入。V1十一API與V2原八GET沒有變更；OpenAPI共22個method/path、19個path keys。

## 3. Repository與Oracle欄位

新增SessionController → SessionQueryService → SessionRepository → DTO；SessionSnapshot／SessionQuery是內部唯讀record，不能當寫入命令。

Repository只有JdbcTemplate.query，參數化status／version／日期／分頁／ID；不發NEXTVAL、FOR UPDATE、INSERT／UPDATE／DELETE或commit。欄位依02B **production/V2000_001_tables.sql**：

- s=HC_SESSION：SESSION_ID/CODE、RULESET_ID、引號"MODE"、STATUS、STARTS_AT／ENDS_AT、TIMEZONE_REGION、ACTIVE_CAL_REV、STATE_REV、ROW_VERSION。
- r=HC_RULESET：同RULESET_ID的VERSION_CODE、STATUS、DEFAULT_START_LOCAL、TOKEN_TTL_SEC；不讀RULES_TEXT或APPROVED_BY。
- c=HC_CAL_REV：LEFT JOIN同SESSION_ID＋ACTIVE_CAL_REV＋RULESET_ID，取STATUS及PUBLISHED_AT，不以MAX(rev)取代active。
- w=HC_CP_WINDOW：只COUNT同場同版active revision且CAPACITY>0的列，為容量資料存在性證據。
- o=HC_OFFERING：同RS數量及DURATION_SEC／RESOURCE_DEMAND缺漏或不正值數量，為估時／demand已知性證據。不讀HC_VISIT等未實作功能。

列表使用WITH filtered_sessions／page_sessions及總數anchor LEFT JOIN，**一個SELECT**回傳分頁、總數及各資料存在性；超出最後一頁仍保留正確total。詳情及readiness各一個SELECT。如此避免兩個COUNT／page SELECT的並行快照差異；並非持鎖，也不能用此GET結果授權日後寫入。

時間篩選使用TRUNC(CAST((STARTS_AT AT TIME ZONE TIMEZONE_REGION) AS TIMESTAMP))，兩端bind java.sql.Date，避免把使用者日期字串拼入SQL／依賴字串NLS解析。語法依[Oracle19c Datetime Expressions](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/Datetime-Expressions.html)核對；這不是實際Oracle parser、driver或效能驗證。

## 4. Readiness的真實含義

回應含sessionId、rulesetStatus、stateRev、rowVersion、activeCalRev、evaluatedAt、五個能力布林、blockers及assessmentStatus。

實際資料檢查包括：RS非APPROVED、非LIVE、不是待開場DRAFT、缺開始／結束、end≤start、無效時區／開始政策、未符合RS當地開始時間、active CA缺少／非PUBLISHED／無publishedAt、無正容量window、同版offering不存在或duration/demand缺漏，以及未核可token TTL。

對應碼有RULESET_NOT_APPROVED、SESSION_NOT_LIVE、SESSION_NOT_DRAFT、SESSION_DATE_MISSING、SESSION_END_MISSING、SESSION_TIME_RANGE_INVALID、TIME_POLICY_INVALID、START_POLICY_UNCONFIRMED、SESSION_START_POLICY_MISMATCH、CALENDAR_UNPUBLISHED、CAPACITY_UNCONFIRMED、DEMAND_UNCONFIRMED及TOKEN_POLICY_UNAPPROVED。blocker格式為`{code,feature,field,severity:"BLOCKER"}`。

**有容量列≠全站容量／窗口已核實。** 非零COUNT仍回CAPACITY_NOT_FULLY_EVALUATED；目前沒有實作G02/G03的所有覆蓋、重疊、來源hash、首末、實站授權與並行命令守衛，因此固定附NOT_EVALUATED/open operationalGuards。來源／writer互斥、寫入授權／CSRF、站點授權、solver未實作也明列對應功能的阻礙。

assessmentStatus為PARTIALLY_EVALUATED：已檢查上述事實，但**canSaveDraft、canRegisterVisit、canOpen、canExecute、schedulingReady全部false**。這不是五個功能已實作，只是本階段不授予任何寫入／正式開場能力。即使APPROVED＋已發布CA＋有容量列，也不會誤判完整就緒。場次已OPEN時canOpen=false另列SESSION_NOT_DRAFT，並未修改其原狀態。

## 5. 實際檔案

新增production（根為backend/src/main/java/com/healthcheckassistant）：

- v2/session/SessionController.java
- v2/session/SessionQueryService.java
- v2/session/SessionRepository.java
- v2/session/SessionQuery.java
- v2/session/SessionSnapshot.java
- v2/session/dto/SessionResponse.java
- v2/session/dto/SessionListResponse.java
- v2/session/dto/ReadinessResponse.java
- v2/session/dto/ReadinessBlocker.java

新增測試（同package，根為backend/src/test/java/com/healthcheckassistant）：SessionApiTest.java、SessionQueryServiceTest.java、SessionRepositoryTest.java、SessionFixtures.java。修改既有patient/ApplicationSmokeTest.java僅將OpenAPI總path數16改19並補三個GET及無POST斷言，原V1契約斷言保留。

新增文件為本08及09_session_readonly_test_results.md。沒有修改原Java production、安全／設定／pom、React、SQL、Oracle或原V1／V2定義API。完整測試結果見09。

## 6. 尚未驗證與啟用

- 正式Oracle SQL／DATE bind／TSTZ／執行計畫與效能未實測；Mock成功不代表Oracle成功，尚無場次時也不會填示範資料驗證。
- Schema只限制TIMEZONE_REGION非NULL，無效的已存region在有日期filter時可能使Oracle AT TIME ZONE整個查詢失敗而回安全500；目前不藉省略條件或換系統時區掩蓋。這是審查記錄的Minor限制，需另授權隔離Oracle驗證與來源時區清理／安全轉換設計；無日期filter的detail可列TIME_POLICY_INVALID。Java／Oracle時區檔版本也須日後實測對齊，本輪不授V$權限或修改資料。
- 容量目前只檢查存在性，並非全時段coverage；完整日曆、G01～G06、真正場次scope及所有命令仍未實作，不能拿GET就緒摘要直接OPEN。
- 未新增React場次畫面、Visit、WS adapter、叫號或排程。

需要由使用者自行安排重新編譯／載入並重啟Spring Boot，才會看到三個新route。**本輪沒有操作目前服務**；建置只在backend/target/phase02e3-work產生隔離JAR，原target/classes及原JAR未覆寫。未來手動載入新版本後，可用現有合法Basic分別GET /api/v2/sessions、/{已存在ID}、/{ID}/readiness；無資料預期空集合／不存在404，不為驗收寫正式資料，也不要求再次輸入DB_PASSWORD。
