# V2.0 後端分階段整合計畫

> 給後續實作者：本文件是待人工核可的計畫，不是執行授權。獲准實作後，使用 superpowers:executing-plans 逐項執行；本輪只建立本目錄五份文件，完成即停止。

**Goal:** 在保留V1 11個API及原有業務真相下，先讀取V2定義，再分階段建立可靠的場次、需求及執行流程。

**Architecture:** 以新增 `com.healthcheckassistant.v2` 套件隔離路徑、DTO、錯誤與Repository，延續JdbcTemplate，不引入ORM。QueryService／CommandService分開，寫入由單一交易服務掌管；發布、日曆、模式及token守衛先於現場入口。V1 adapter為最後獨立切流項目，不因可讀V2就接管V1。

**Tech Stack:** 現有Java17、Spring Boot3.5.9、JDBC、Oracle19c、JUnit／Mockito／MockMvc。安全能力需另核可身份供應方式；本計畫不指定假JWT發行者或信任任意header。

**Spec:** 本目錄01現況、02 API契約、04風險、05驗收；02A/02-v2-schema-and-erd及07-final-design-validation（G01～G08）；02B/production/V2000_001～006；02C/01-source-manifest與30驗證SQL。

## 共通限制與決策

本輪不改Java／React／設定／SQL、不連庫、不新增測試資料；後續實作也不得自動重跑02B或02C。22表已建置、152筆已匯入由使用者確認，規則仍DRAFT。V2.1三表與ACTIVE_PLAN_RUN_ID不在實體模型。未知容量、結束、路徑、PET位置、MRI變體、token期限不補預設。

方案比較：

|方案|取捨|
|---|---|
|**採用：先唯讀目錄，再受控V2寫入，最後adapter**|每階段可獨立驗證，未切流V1仍原writer；較多明確閘門，但最符合既有DRAFT資料狀態|
|立刻將V1 Repository查詢替換為V2|跨場、替代站、進階狀態無法原樣投影，且無既有映射與守衛；不採用|
|同時雙寫V1與V2、定時補對帳|會產生兩個決策者及故障窗口，違反02A單一來源；不採用|

所有新增Java／測試路徑以下以 `backend/src/main/java/com/healthcheckassistant/`、`backend/src/test/java/com/healthcheckassistant/` 為根。表映射來源以**production SQL實體欄位**優先核對；02A的V2.1預留欄位不可直接生成Repository。

Review Focus：DRAFT混入正式候選、跨版JOIN、NULL／19位ID與時區丟失、V1／V2同病人多writer、例外／競爭留下半筆交易。每項對應下列任務與05驗收，未通過不開放相關命令。

## D2：唯讀定義與契約隔離（建議下一個實作階段）

新增檔案：

- `v2/definition/DefinitionController.java`、`DefinitionQueryService.java`、`DefinitionRepository.java`；API A01～A08依02文件。
- `v2/definition/dto/RulesetSummary.java`、`RulesetListResponse.java`、`RulesetDetailResponse.java`、`ExamDefinitionResponse.java`、`LocationResponse.java`、`CheckpointResponse.java`、`OfferingResponse.java`、`ExamRuleResponse.java`、`TravelTimeResponse.java`、`DefinitionListResponse.java`。
- `v2/common/V2ExceptionHandler.java`、`V2ApiException.java`、`V2ErrorResponse.java`、`V2JdbcValues.java`（精確ID／nullable秒／OffsetDateTime轉換）。DTO records不當Entity。
- 待身份方案核可後新增 `v2/security/V2Authorization.java`、`V2PrincipalResolver.java`、`V2SecurityConfiguration.java`；如採Spring Security需另改pom依賴，但路徑matcher限V2，V1現況需單獨評估，不在本輪變更。
- 測試 `v2/definition/DefinitionControllerTest.java`、`DefinitionQueryServiceTest.java`、`DefinitionRepositoryTest.java`、`v2/common/V2ExceptionHandlerTest.java`、`V2JdbcValuesTest.java`、`v2/security/V2AuthorizationTest.java`。

Interfaces：`DefinitionQueryService.listRulesets(status)`、`getRuleset(versionCode)`、`listExamDefinitions(versionCode,kind,flowRole)`、`listLocations(versionCode)`、`listCheckpoints(versionCode,locationCode,locationKnown)`、`listOfferings(versionCode,examCode,checkpointCode)`、`listExamRules(versionCode,strength,ruleType,examCode)`、`listTravelTimes(versionCode,recordKind)`；回傳型別按02契約，所有查詢先解析已授權ruleset，不使用隱含latest。

- [ ] 先加mock失敗測試：APPROVED列表不fallback至DRAFT、DRAFT預覽權限、未知版本404、invalid enum400、null位置／demand／penalty、MRI規則ABDOMEN、19位ID完整JSON字串。
- [ ] 新增參數化SQL與RowMapper；每個JOIN含同版條件，nullable數值不使用getInt後把NULL當0；RULES_TEXT只在詳情讀。引號MODE／UTC虛擬欄在此群尚不需查。
- [ ] 錯誤advice限定V2，與原全域advice優先順序測試；未認證401／授權403、500不洩漏DB內容。普通mock測試不得開Oracle連線。
- [ ] 執行後續已授權環境的普通test/package，檢查11支V1契約回歸；需要正式資料對讀時另取得唯讀連線授權，不能視本計畫為許可。

產出：現有DRAFT可預覽、無資料副作用的目錄API。允許先部署此功能，不代表後續寫入已核可；身份方案未具備時不得向非授權使用者暴露DRAFT來源／操作者資料。

## D3：發布／日曆守衛與DRAFT場次容器

新增 `v2/session/SessionController.java`、`SessionQueryService.java`、`SessionCommandService.java`、`SessionRepository.java`、`SessionLifecycleService.java`、`CalendarPublicationService.java`、`CalendarRepository.java`；`v2/definition/RulesetPublicationService.java`。DTO為 `v2/session/dto/CreateSessionRequest.java`、`SessionResponse.java`、`ReadinessResponse.java`、`ReadinessBlocker.java`。

Interfaces：B01～B03；`RulesetPublicationService.approve(versionCode,expectedRowVersion,principal)`、`CalendarPublicationService.publish(sessionId,calRev,expectedStateRev,principal)`、`SessionLifecycleService.open(sessionId,expectedStateRev,principal)`是待授權內部管理命令，不新增無守衛的PATCH status或假公開route。CalendarRepository讀寫HC_CAL_REV／CP_WINDOW／OFFER_WINDOW既有欄位，CP／OF必同版；`OPENS_AT_UTC`虛擬欄由Oracle計算，禁止INSERT。

- [ ] 先測來源hash、FIRST/LAST一致、前置循環、SOFT不變HARD、MRI適用與HINT保真（G01）；符合才鎖RS、CAS rowVersion核可。來源是原bytes hash與RULES_TEXT的分開證據，不只比單一SOURCE_HASH就宣稱全部內容相同。
- [ ] 建B01DRAFT容器，SQ_SE發號；實際DATE未知保持NULL，ACTIVE_CAL_REV=NULL。RS為DRAFT時只能此容器／預覽，不建立LIVE visit／OPEN／執行。
- [ ] 實作G03日曆revision發布：完整來源、容量及起訖核實後，鎖SE/CA、查重疊、ALLOW交集扣BLOCK、內容hash、PUBLISHED及active指標同交易切換，STATE_REV及ROW_VERSION遞增。SE與CA循環FK是資料建立順序SE→CA→active更新，**不需要再執行DDL**。
- [ ] 守衛測試與 Oracle 副本實測證明TSTZ、UTC虛擬UK、區間相鄰／重疊及rollback。session未知ENDS_AT或未發布日曆時OPEN422；禁止填假資料通過。

新增測試 `v2/definition/RulesetPublicationServiceTest.java`、`v2/session/SessionControllerTest.java`、`SessionCommandServiceTest.java`、`SessionRepositoryTest.java`、`CalendarPublicationServiceTest.java`、`SessionLifecycleServiceTest.java`；將來另有需核准的 `SessionOracleIT.java`。保留歷史已發布版本，不就地改規則內容。TOKEN_TTL_SEC若需新政策，不在現有核可版本偷偷更改，按02A另建版本。

產出：可查／存DRAFT容器與受控內部發布機制；缺容量／路徑等可以列缺件，不保證OPEN或現場可用。G01核可不必等待PET位置補齊，但相關場次操作／排程必須逐功能查缺件。

## D4：visit與受檢需求（須先解決來源、身份與單一writer）

新增 `v2/visit/VisitController.java`、`VisitQueryService.java`、`VisitCommandService.java`、`VisitRepository.java`；`v2/visit/dto/`下CreateVisitRequest、AddVisitTasksRequest、ExamRequirementRequest、VisitResponse、VisitDetailResponse、TaskResponse。新增 `v2/compat/PatientModePolicy.java`、`CompatScopeRepository.java`，此時只作阻擋／查詢，**不切ADAPTER**。

若要開放D4寫入，需在同一獲准實作範圍另修改原 `admin/PatientManagementService.java`、`ws1/Ws1Service.java`、`ws2/Ws2Service.java` 與必要Repository加入mode互斥守衛，這是**防雙寫，不是D6狀態接管**。查無scope並不表示沒有ADVANCED visit；PatientModePolicy還需查LIVE且PLANNED／CHECKED_IN的ADVANCED visit。V1安排更新／發碼／完成與V2建立／操作，按同一SE→PATIENT鎖序重新驗病人範圍；單靠先SELECT無pending再INSERT會有競爭窗口。若無法核可這些舊入口修改及所有instance同步部署，D4只交付查詢與關閉的命令，不以「新病人」假設繞過。純身份姓名修改仍走共用PATIENT管理政策，不新增第二份資料。

Interfaces：C01～C05；`VisitCommandService.create(sessionId,request,principal)`、`addTasks(visitId,request,principal)`；唯讀 `findBySession`、`getVisit`、`listTasks`。來源、病人、同場同版與required首末檢查由同一Service完成；Repository只收驗證後命令，不讓Controller各自INSERT。

- [ ] 先完成人工核可需求來源保存方式（02 API§3）：現有VI/TA沒有SOURCE_REF，不能造欄位或用錯事件。未解決時C01/C05保持關閉，讀查可先做。
- [ ] 明確核可哪些病人可建ADVANCED visit：尚有V1現行pending／unused碼／scope不明者先拒絕，不能從PENDING推斷歷史。只有無競爭且有明確授權的新現場需求才進ADVANCED。PATIENT仍共用，不另存姓名主檔。
- [ ] 先測異版exam422、不同病人403/404、重複occurrence409、缺首末政策／MRI未知、V1安排衝突、整批第二項失敗rollback，再實作鎖序與SQ_VI／SQ_TA、STATE_REV CAS。
- [ ] 生成人工要求的需求＋首末服務，一類替代站只一task；禁止自動全28類。Create重複409；增補只允許PLANNED visit，stale rev409。現階段不提供取消／跳過／完成任意更新。

測試 `v2/visit/VisitControllerTest.java`、`VisitCommandServiceTest.java`、`VisitRepositoryTest.java`、`v2/compat/PatientModePolicyTest.java`及將來授權的 `VisitOracleIT.java`。驗收須跨場同人不混資料、V1十一API無合併進度。核准了新visit並不自動讓同病人的V1 writer停止；達不到原writer互斥時此階段寫入不可啟用。

## D5：實際執行、token與事件；叫號僅預留

新增 `v2/execution/ExecutionQueryController.java`、`ExecutionCommandController.java`、`ExecutionQueryService.java`、`ExecutionCommandService.java`、`ExecutionRepository.java`、`TokenService.java`、`TokenRepository.java`；`v2/execution/dto/`下ExecutionResponse、ExecEventResponse、VisitEventResponse、QueueExecutionRequest、StartExecutionRequest、IssueTokenRequest、IssueTokenResponse、CompleteExecutionRequest、AbortExecutionRequest。

Interfaces為D01～D08，新增查詢可先空集合；commands受OPEN、核可規則、有效日曆、實際capacity／demand、可信站context及新碼TTL阻擋。SQ_EX／SQ_EE／SQ_TK／SQ_VE發號；CAL_REV無sequence；ATTEMPT_NO在鎖TA後分配，ARRIVAL_SEQ在鎖SE後分配且非全站叫號序。

- [ ] 先測相同碼並送／不同碼同task／跨站跨場／過期撤銷／假principal／不同hash重送等拒絕及rollback；Oracle鎖競爭實證須另授權，Mockito測試不足。
- [ ] 同交易條件claim、完成attempt與task、EE事件、STATE_REV+1；新碼綁同exam同版offering。STARTED_AT只由真實開始命令填入；歷史／legacy完成允許無attempt事件，不造開始。
- [ ] 首末hard檢查與SOFT偏離顯示分離；建議超時不拒完成。實際超過預估duration是事實，不截斷完成時間；占用延長／超時處理需另核可營運政策。
- [ ] Event append-only，匹配request/hash保證重送不重複產生事件；發碼無現成冪等存放欄，不承諾重送能取回原明碼。未用碼衝突可409／核可撤銷重發，不能悄悄消耗。
- [ ] 叫號顯示號碼／CALLED／過號／重叫尚無欄位，不實作假enum或FIFO；只交付QUEUED／attempt介面。OR-Tools不在此階段。

測試 `v2/execution/ExecutionControllerTest.java`、`ExecutionCommandServiceTest.java`、`ExecutionRepositoryTest.java`、`TokenServiceTest.java`及另授權的 `ExecutionOracleIT.java`。G02～G06未完成任何一項則相關command不開。

## D6：V1 adapter（另案核准後才做）

新增 `v2/compat/LegacyAdapterService.java`、`LegacyProjectionRepository.java`、`CompatibilitySwitchService.java`；未來才涉及原 `patient/PatientService.java`、`next/NextExamService.java`、`ws1/Ws1Service.java`、`ws2/Ws2Service.java`、`admin/PatientManagementService.java`、`AdminService.java`與需要的Repository。依02A/03固定鎖序，HC_LEGACY_EXAM_MAP／PE_MAP及scope世代經G07核對；禁止以中文相似名稱自動映射V1五項至老師28類。

- [ ] 先在核准副本驗V1十一API完全契約及兩態投影；同碼／不同碼競爭、安排PUT與發碼競爭、移除再加世代、FROZEN拒寫、ARCHIVE不可現場、失敗全rollback。
- [ ] 規劃停寫drain所有V1 instance／批次，最終快照與0差異對帳，統一入口後才切scope ADAPTER；資料列MODE本身不能防舊JAR直接寫。
- [ ] V2 task為唯一業務真相，同交易寫V1投影，不做排程補同步。先FROZEN對帳才可受控回LEGACY；ADVANCED後不壓成V1 PENDING救回舊版。

此階段不屬「先讓V2資料可查」的必要變更，必須獨立人工核准；保留原程式直到完成條件。本輪不產生adapter程式或切流SQL。

## 後續測試命令與停止點

普通mock契約驗證在backend以 `.\mvnw.cmd test`、`.\mvnw.cmd clean package`；每任務先建立有意義的失敗案例，再實作及測通，不以mock成功宣稱Oracle交易通過。既有*OracleIT會DML，不作預設驗收；另有人工授權的唯讀對讀與可寫副本競爭驗證。各階段完成依05驗收，不自動續行下一階段。

Phase 02D-1到本文件與其他四份文件交付為止；**建議下一步只審核D2唯讀範圍及身份方案，未獲新指示不開始改碼**。
