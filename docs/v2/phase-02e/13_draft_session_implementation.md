# Phase 02E-5：DRAFT場次建立API實作

日期：2026-10-20。依10～12已確認規格實作；本輪只做程式修改與隔離測試，不取得正式Oracle寫入授權。

## 實作計畫與執行紀錄

採Controller → CommandService → WriteRepository → DTO；原Query層保留唯讀。新安全鏈只處理CSRF輔助GET與建立POST，共用既有Basic provider。固定LIVE/DRAFT、active NULL；不註冊任何其他營運命令。

全域限制：不修改React、V1產品程式、Oracle Schema／資料；不停止或重啟服務；不對運行中API執行POST。測試以MockMvc（記憶體內，無網路）及Mock JDBC為界，OracleIT不執行。

- [x] 先新增CSRF入口HTTP契約測試，確認既有程式失敗，再新增權限／OS開關／Origin及CSRF安全鏈。
- [x] 先新增命令成功、輸入／父狀態／revision／衝突／故障測試，再實作嚴格DTO、服務端能力驗證、交易及單表INSERT。
- [x] 增加sessionCode精確查回，測試參數化與原可見範圍；readiness不授予營運能力。
- [x] 新增真實Basic與masked CSRF往返、其他命令拒絕、直接service繞路及交易代理commit／rollback測試。
- [x] 隔離副本完整package、既有API回歸、來源摘要與SQL欄位核對；將實際結果記錄於14文件。

審查重點：未知JSON欄位不能控制STATUS／MODE；CSRF raw cookie與masked header不可混用；啟用環境變數不能被普通property取代；commit後未知結果不得自動重送；MANAGE不能放行其他命令。

執行方式：由本代理依本輪明確實作授權直接完成，不建立其他任務。專案不是Git repository，以來源hash與隔離建置副本控制範圍，不建立Git worktree或提交。

## 已實作的API

`POST /api/v2/sessions`，Content-Type必須application/json。新增一筆準備容器，不提供編輯、啟用或其他現場命令。

Request範例（格式示例，未送往Oracle）：

```json
{
  "sessionCode": "E5-人工核准唯一代碼",
  "versionCode": "TCHR2026_608BA873D2379FB0B04A",
  "expectedRulesetRowVersion": "0",
  "startsAt": null,
  "endsAt": null,
  "timezoneRegion": "Asia/Taipei"
}
```

expectedRulesetRowVersion必須取自既有規則詳情GET，範例0不能照抄為當前真庫值。除兩個可空時間外，其餘皆必填字串；ID／revision不接受JSON number、負數、小數或前導0。sessionCode為最多64字元的穩定業務鍵，不允許空白／控制字元、不轉大小寫、不自動加後綴。未知或重複JSON欄位、非字串／null型別及第二段JSON皆拒絕；不改全域ObjectMapper。

時間使用含offset的ISO時間，精度最多微秒、年份1～9999，offset須符合指定region當下規則；有start時核對父版本DEFAULT_START_LOCAL，老師08:00不改成任意時間。兩端已知須end>start。未知保持NULL，沒有SESSION_DATE欄、不猜今天／中午／結束／容量。

成功為201，Location=`/api/v2/sessions/{sessionId}`、Cache-Control=no-store，body沿用完整SessionResponse：sessionId、sessionCode、rulesetId、versionCode、mode、status、startsAt、endsAt、timezoneRegion、activeCalRev、stateRev、rowVersion、localDate及readiness。ID／revision皆十進位字串。保證mode=LIVE、status=DRAFT、activeCalRev=null、stateRev=rowVersion="0"；CREATED_BY取可信principal且不出現在回應。

readiness的canSaveDraft僅為「此身份及目前本機設定具備另建準備容器的資格」，不是編輯這一筆或保證下一個Request會成功。啟用且READ＋PREVIEW＋MANAGE及本機條件齊全時可true；POST仍獨立重驗Origin、CSRF、DTO及交易內父狀態。其餘canRegisterVisit／canOpen／canExecute／schedulingReady固定false，NOT_EVALUATED及營運缺件保留。DRAFT規則不會改成APPROVED。

另新增 `GET /api/v2/security/csrf` 安全輔助（不列Swagger業務API），與POST相同三權限／本機／功能門檻，回`{headerName,token}`。既有場次列表新增可選sessionCode精確filter，用於提交結果不明後查回；原filter、分頁、total及READ/PREVIEW可見範圍保留。V1十一業務API＋V2十一GET＋本POST＝23業務API，CSRF輔助另計。

## 環境變數與安全預設

|設定|預設／責任|
|---|---|
|V2_DRAFT_SESSION_WRITE_ENABLED（新增）|未設=false；只有OS來源精確true才能要求啟用，非法字面拒絕啟動，不接受普通property替代|
|V2_DRAFT_SESSION_ALLOWED_ORIGINS（新增）|未設=空；寫入啟用時必須明填。逗號分隔、不得空項／重複／空白，不接受普通property替代|
|V2_TEST_PERMISSIONS（既有）|新增可明確授予V2_SESSION_MANAGE；不自動授予，POST及CSRF GET需READ、PREVIEW、MANAGE三者交集|
|SPRING_PROFILES_ACTIVE（既有）|只有v2-local-dev；其他profile不能啟用本機寫入|
|V2_TEST_AUTH_ENABLED／V2_TEST_USERNAME／V2_TEST_PASSWORD（既有）|沿用OS來源完整身份及PBKDF2，不新增帳密來源、不寫秘密至設定或文件|
|SERVER_ADDRESS／SERVER_FORWARD_HEADERS_STRATEGY（既有）|literal loopback及none；原本機profile預設127.0.0.1／none|

Origin只能人工選擇已審核候選的子集：`http://127.0.0.1:5173`、`http://localhost:5173`、`http://127.0.0.1:8080`、`http://localhost:8080`。不是四者預設全信任；必須設定實際使用入口，其他port／scheme需另審。只給MANAGE不開旗標仍不能寫；旗標true但缺身份、本機條件或合法Origin設定安全拒絕啟動。沒有修改application設定，預設仍關閉。

較高優先序的新Security chain只匹配CSRF GET及精確建立POST，共用原AuthenticationManager。其局部filter先驗開關、實際remote loopback及Origin；POST必須單一精確Origin，缺少／null／多值／非法均拒絕，GET helper可缺Origin但有值就必須合法。不信Host、Forwarded或Referer。其餘V2寫入仍走原denyAll，V1 Servlet security proxy範圍不變。

CSRF使用Spring CookieCsrfTokenRepository與預設XOR handler：HC_V2_CSRF，host-only、HttpOnly、Path=/api/v2、SameSite=Strict、session cookie；本機HTTP限定，不當作網路部署方案。合法helper GET觸發deferred token，回masked token；POST送cookie及X-HC-V2-CSRF masked header。raw cookie不可冒充header，無需關閉CSRF或擴大CORS。

命令安全鏈通過CSRF及三權限後才設私有request marker。Service再次檢查可信SecurityContext、三權限、開關、本機／Origin及相同request marker；只偽造role header或在內部呼叫service不能通過。未新增未被呼叫的營運Guard冒充安全；本包根本沒有營運handler／writer。

有效Origin／CSRF下未登入或錯誤Basic回401，已登入缺權限403；Origin／CSRF可先於Basic回403，旗標關閉時兩新入口503 FEATURE_DISABLED。400為Request不合法，404為父版本不存在，409為父revision已變或SESSION_CODE_EXISTS，422為退役／歷史父版本或違反時間業務政策，非預期500回安全requestId。V2 Handler補上JSON解析錯誤400分類，V1 Handler未改。日誌不記錄body、Authorization、Cookie／token、原始Origin、密碼、個資或SQL原始message。

## 交易與重跑責任

SessionCommandService公開create以@Transactional執行：驗可信命令context與DTO → 依versionCode參數鎖RS → 只允許DRAFT／APPROVED且rowVersion相符 → 核對開始政策 → SQ_SE.NEXTVAL → 固定單筆SE INSERT → 同交易GET詳情讀回並驗LIVE/DRAFT/NULL/0 → commit → Controller才回201。未提供更新RS／SE或任何子表／V1 DML。

INSERT只使用現有14欄中的12欄，其餘CREATED_AT／UPDATED_AT沿用DB預設。OffsetDateTime以明確JDBC TIMESTAMP_WITH_TIMEZONE型別bind；ID用BigDecimal，不縮成long。FK以現有RS及可空active分支成立，不建立CA解除循環。

中途例外向外拋Runtime失敗使整批rollback；只有Oracle error code=1且constraint精確U_SE_01才回409，不把PK或其他完整性異常吞成重複代碼。相同代碼同／不同payload都衝突，不回放、不覆寫、不自動重試。UNIQUE是競爭最終防線，mock不能證明真Oracle競爭已驗。

sequence跳號不回收。commit後HTTP傳輸／序列化失敗無法倒退提交；以原sessionCode精確GET核對（需原READ/PREVIEW資格），不能換碼自動再建。expectedRulesetRowVersion只防本次建立時父列變更，不是永久內容快照；準備期間DRAFT父仍非可營運版本。

## 程式檔案清單

根目錄為backend/src/main/java/com/healthcheckassistant。

新增8檔：

- v2/security/V2DraftSessionSettings.java
- v2/security/SessionPreparationPolicy.java
- v2/security/V2DraftSessionSecurityConfiguration.java
- v2/security/V2CsrfController.java
- v2/session/SessionCommandController.java
- v2/session/SessionCommandService.java
- v2/session/SessionWriteRepository.java
- v2/session/dto/CreateDraftSessionRequest.java

修改7檔：v2/security/V2LocalIdentitySource.java、V2Authorization.java；v2/common/V2ExceptionHandler.java；v2/session/SessionController.java、SessionQueryService.java、SessionRepository.java、SessionQuery.java。未修改V1產品程式、React、pom、Oracle SQL或任何application設定。

測試新增5檔：DraftSessionApiTest、SessionCommandServiceTest、SessionWriteRepositoryTest、CreateDraftSessionRequestTest（v2/session），V2DraftSessionSettingsTest（v2/security）。修改既有SessionApiTest（新增查回／預設關閉契約）、SessionRepositoryTest（bind／scope）、V2LocalIdentitySourceTest（明確MANAGE），及patient/ApplicationSmokeTest（原19個業務path不變，新增POST 201描述斷言；V1斷言保留）。完整結果見[14測試報告](14_draft_session_test_results.md)。

## 部署與人工停止點

目前服務未停止、重啟或載入新程式。需要使用者另行編譯／部署並自行重啟才會取得新route；本輪只在target隔離副本建置，原target/classes與原JAR不覆寫。建議人工驗收先保持寫入開關false，確認既有GET與FEATURE_DISABLED；本文件不授權現在對正式Oracle POST。

正式寫入前仍需人工核准：指定可寫目標／測試方式、核對實體DDL／sequence／約束與JDBC TSTZ、審查唯一代碼／父rowVersion／實際時間／Origin、確認本機身份三權限及CSRF流程、安排提交後對帳及失敗處理。真Oracle競爭、鎖／rollback及真Vite cookie轉送尚未實測，先在另核准隔離環境驗證；不能以本輪Mock通過取代。

本包不建立Visit／Execution／Token／CA、不發布／開場、不改V1流程，也沒有React寫入UI或solver。未來Visit仍須先解決來源持久化與V1 writer互斥；本輪到實作及隔離測試交付停止。
