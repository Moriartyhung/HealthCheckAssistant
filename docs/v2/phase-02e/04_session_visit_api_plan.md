# Phase 02E-2：場次與受檢者 API 規劃

日期：2026-10-19（Asia/Taipei）。全部新增route／類別均為建議，**本輪未實作**。現有8個GET及V1十一API保留。03的production Schema附錄及02A/07 G01～G08為欄位與守衛基準。

## 1. API分期與門檻

|階段／編號|Method／path|用途與回傳|開放門檻|
|---|---|---|---|
|M1 S01|GET /api/v2/sessions|status、versionCode、localDateFrom/To、page/size；SessionSummary[]|新session讀取授權；可回空，不造資料|
|M1 S02|GET /api/v2/sessions/{sessionId}|SessionResponse、readiness摘要|同場資源授權；不存在404|
|M1 S03|GET /api/v2/sessions/{sessionId}/readiness|ReadinessResponse及逐功能blockers|不得靠常數true；缺判定回false/NOT_EVALUATED|
|M1 W01|POST /api/v2/sessions|建立LIVE/DRAFT容器；201及Location|本機命令權限、CSRF、來源版本授權；DRAFT RS需PREVIEW；絕不建立visit|
|M2 V01|GET /api/v2/sessions/{sessionId}/visits|篩patientId/status及分頁，VisitSummary[]|新增V2_VISIT_READ、scope檢查；不能把一般定義READ當病人讀取權|
|M2 V02|GET /api/v2/visits/{visitId}|VisitDetailResponse含task摘要|同人／同場授權，依03映射，不與V1跨場合併|
|M2 V03|GET /api/v2/visits/{visitId}/tasks|TaskResponse[]|同上|
|M2 W03|POST /api/v2/sessions/{sessionId}/visits|原子建立visit＋完整需求；201及Location|RS APPROVED、需求來源持久化、所有writer互斥、命令權限；尚未具備|
|M2 W04|POST /api/v2/visits/{visitId}/tasks|只增補PLANNED的需求；201 tasks|與W03相同，CAS與來源齊備；禁止任意更新status|
|M3 W02|PATCH /api/v2/sessions/{sessionId}|只修改DRAFT場次起訖／時區；200|命令審計持久化方案、CAS及重新驗日曆；有子資料不換RULESET_ID；未實作前不開放|
|M3 P01|POST /api/v2/rulesets/{versionCode}/approve|專用G01核可，200版本|核可人與來源證據、RS鎖／CAS；不提供通用status PATCH|
|M3 P02|POST /api/v2/sessions/{sessionId}/calendar-revisions|完整DRAFT revision及CW/OW；201|核實窗口／capacity／demand來源；不得寫虛擬欄|
|M3 P03|GET /api/v2/sessions/{sessionId}/calendar-revisions/{calRev}|精確revision＋window集合|同場scope；不默用MAX(rev)|
|M3 P04|POST /api/v2/sessions/{sessionId}/calendar-revisions/{calRev}/publish|G03發布並原子切active|同SE/RS、來源、hash、區間／容量、CAS；不承諾已可排程|
|M3 P05|POST /api/v2/sessions/{sessionId}/open|DRAFT→OPEN|03全部OPEN守衛；不接受直接status欄位|
|M3 P06|POST /api/v2/sessions/{sessionId}/close|OPEN→CLOSED|無active attempt與待處理token／visit的核可收場政策；保留歷史，不改ARCHIVE|
|M4 E01|GET /api/v2/tasks/{taskId}/executions|ExecutionResponse[]按attemptNo|可先實作唯讀空集合|
|M4 E02|GET /api/v2/tasks/{taskId}/events|ExecEventResponse[]分頁|稽核授權、DETAIL_JSON白名單|
|M4 E03|GET /api/v2/visits/{visitId}/events|VisitEventResponse[]分頁|同人scope，空腹／位置資料視個資|

M3發布管理與M2讀取可依相依項平行規劃，但M2寫入必等P01/G01核可。E01～E03不代表叫號或OR-Tools；開場／執行需要更完整的資料，純登記不必先有solver。

M4後續命令沿用02D設計：POST /visits/{visitId}/check-in，POST /tasks/{taskId}/executions，POST /executions/{executionId}/start，POST /tasks/{taskId}/tokens，POST /executions/{executionId}/complete、/abort。其路徑均加/api/v2，需G02～G06與可信站授權，不屬M1/M2實作包。本輪不規劃任意POST events、DELETE task、PATCH FINISHED／APPROVED或CALLED。

## 2. DTO與Schema精確對照

### W01：CreateSessionRequest

`{sessionCode,versionCode,startsAt,endsAt,timezoneRegion}`；時間可null，已知時為ISO-offset，region需有效且offset與該時刻一致。code≤64CHAR且不可空；缺日期不得用當天替代。teacher開始時間須符合08:00；known end須大於start。服務端設定SQ_SE主鍵、RULESET_ID由versionCode解析、"MODE"=LIVE、STATUS=DRAFT、ACTIVE_CAL_REV=NULL、STATE_REV=0，CREATED_BY取可信principal。沒有sessionDate、ACTIVE_PLAN_RUN_ID欄，不接受body覆寫伺服器欄位。

回傳SessionResponse：`sessionId,sessionCode,rulesetId,versionCode,mode,status,startsAt,endsAt,timezoneRegion,activeCalRev,stateRev,rowVersion,localDate,readiness`。前13欄由HC_SESSION及同版RS映射；localDate是推導值（startsAt未知即null），readiness是Service計算。DRAFT規則建立容器的例外只到此為止。

W02另收`expectedRowVersion,expectedStateRev,startsAt,endsAt,timezoneRegion,changeSourceRef`；只在另核可變更稽核方案後開放。不能用CREATED_BY當日期修改歷史，不提供改rulesetId/mode/status/activeCalRev/stateRev。

### W03：CreateVisitRequest

`{patientId,occurrenceNo,expectedStateRev,releaseAt,dueAt,mobilityProfile,demandSourceRef,examRequirements:[{examCode,occurrenceNo,variantCode,required,earliestStartAt,latestEndAt}]}`。

- patientId引用PATIENT.PATIENT_ID（20BYTE），不存在404；不在此寫PATIENT姓名。occurrence為正整數NUMBER(10,0)，不可用Java int假定範圍。
- visitId由SQ_VI，SESSION_ID由path，RULESET_ID由SE；FLOW_MODE=ADVANCED，STATUS=PLANNED，ARRIVAL_SEQ/CHECKED_IN_AT=NULL。releaseAt/dueAt只依核實資料填入。
- 每個examCode在同RS找EXAM_DEF_ID；taskId由SQ_TA，SOURCE_KIND=LIVE、STATUS=PENDING、COMPLETED_AT=NULL。required boolean明確轉Y/N，variantCode必填UNKNOWN／GENERAL／ABDOMEN；不得默認ABDOMEN或把老師建議變硬窗。
- FIRST/LAST required服務補齊政策須明示；一致重列可合併，矛盾或多個首末拒絕422。一般需求只做來源要求的項目，offering候選不展成多個task。
- demandSourceRef是**擬議契約，VI/TA沒有同名實體欄**。未有核可持久索引與task關聯，W03/W04必須關閉，不假回201。

VisitResponse對應VI：`visitId,sessionId,rulesetId,patientId,occurrenceNo,flowMode,status,arrivalSeq,checkedInAt,releaseAt,dueAt,mobilityProfile,rowVersion`；detail附tasks及伺服器計算progress，姓名若需顯示僅授權JOIN PATIENT、不另存。TaskResponse對應TA全部業務欄，加同版examCode/examName；`sourceKind`不是demandSourceRef。初建需求不回傳「已選站」或假的startedAt。

W04：`{expectedStateRev,expectedVisitRowVersion,demandSourceRef,examRequirements:[同上]}`；僅PLANNED增補，已存在同三元鍵409，不能覆寫完成／開始紀錄。全部需求驗過才commit，不讓前端逐項POST造成半套。

### ReadinessResponse及狀態彙總

回傳`{sessionId,rulesetStatus,stateRev,rowVersion,activeCalRev,evaluatedAt,canSaveDraft,canRegisterVisit,canOpen,canExecute,schedulingReady,blockers:[{code,feature,field,severity}],assessmentStatus}`。不是資料庫新欄位，也不是完整solver可行性證明。

缺件碼至少有RULESET_NOT_APPROVED、SESSION_DATE_MISSING、SESSION_END_MISSING、CALENDAR_UNPUBLISHED、CAPACITY_UNCONFIRMED、DEMAND_UNCONFIRMED、DEMAND_SOURCE_UNRESOLVED、WRITER_ISOLATION_UNAVAILABLE、WRITE_AUTH_UNAVAILABLE、CSRF_FLOW_UNAVAILABLE、STATION_AUTH_UNAVAILABLE、TOKEN_POLICY_UNAPPROVED、TRAVEL_EDGE_MISSING、SOLVER_NOT_IMPLEMENTED、NOT_EVALUATED。逐feature判斷：沒有solver不阻擋純登記；缺RS核可／來源／writer互斥則一定阻擋登記。不能因缺PET位置而捏造值；是否影響該人該功能按實際需求判斷。

progress以TA各狀態分開計數；requiredTotal、requiredCompleted、pending、queued、inProgress、completed、cancelled、skipped，不把required cancelled/skipped算完成。沒有資料時不顯示100%已完成；FINISHED必另驗FIRST／LAST與全部required，不能單靠百分比。

## 3. 交易、版本與錯誤

新CommandService各有@Transactional邊界，Repository不自行commit；parameterized SQL、精確ID及nullable/TSTZ RowMapper沿用現有模式。鎖序見03，RS審核／切active另持對應鎖；published規則／日曆內容不可原地改。任何task、需求、實際事件與日曆active變更都使SE.STATE_REV+1；可變列ROW_VERSION+1。公開的preview/readiness與commit間須持鎖重驗，不能信任前次GET的布林值。

建立防重使用現有UK：sessionCode；session＋patient＋occurrence；visit＋exam＋occurrence。重複409，回安全資源識別供GET核對；無通用命令儲存表，不能宣稱Idempotency-Key可回放原回應。網路斷線後先GET查自然鍵，不自動重送POST。對已有EE/VE之命令，相同requestKey＋target＋type須canonical payload hash相同；不同hash409，不能覆寫事件。

集合回`{items,total,page,size,...context}`，page≥0、size1～100預設20，固定白名單排序及參數化分頁。日期篩選以場次region解釋，由服務端將已知localDate界線轉換查STARTS_AT；未知日期明列，不把NULL當今天。GET不發NEXTVAL、不產生事件、不建立缺少的calendar。

錯誤沿用V2ErrorResponse：400格式／未知欄位，401未認證，403角色／scope，404父資源，409重複／CAS／合法狀態競爭，422資料缺件或業務驗證，500非預期且僅requestId。未實作路由不宣稱存在；若後續建立feature-gated controller，授權後回503 FEATURE_DISABLED，不執行DML。不得以DB CHECK錯誤500取代可預知422。V1錯誤JSON不改。

## 4. 本機命令認證最小方案（另案核准後實作）

目前V2LocalIdentitySource只允許V2_READ／V2_PREVIEW，SecurityFilterChain只允許GET且保留CSRF。**現在把V2_TEST_PERMISSIONS加新角色會啟動失敗；既有GET reader也不能拿來送POST。** 本文件不修改它們，也不給可直接執行的改角色指令。

未來仍沿用現有本機profile、loopback及環境注入Basic來源，不另做登入系統。新增最小能力與明確method matcher：V2_SESSION_MANAGE（場次容器／日期），V2_VISIT_READ、V2_VISIT_WRITE（個人資料及需求），分開的V2_RULESET_APPROVE、V2_CALENDAR_PUBLISH、V2_STATION_EXECUTE；均是尚未實作的規劃名稱，不能自動由PREVIEW推得。每個資源仍須同場／病人scope；讀定義的帳號不得因此讀全部病人。actor取principal，不接受header/body自報actorRef。

命令包還須保留既有Spring CSRF，新增經核可的同來源CSRF token取得／header傳遞契約及精確Origin檢查，先驗正常、缺token、跨來源、其他V1路徑皆不受影響。CSRF token不等於API密碼；不得為方便而全域csrf.disable或放行匿名POST。其cookie／token生命週期與本機proxy需在隔離測試明確決定，未完成則WRITE_AUTH_UNAVAILABLE／CSRF_FLOW_UNAVAILABLE維持關閉。此是必要前置設計，不是假裝現有stateless Basic已有寫入安全流程。

前端命令client另建，不修改現有v2ReadonlyApi的GET-only保證，不把認證移入localStorage／sessionStorage／Vite秘密變數。網路部署的TLS、可信身份、最小scope、稽核及站點授權日後另案；本機權限不視為正式登入。

## 5. 建議檔案責任（尚未建立）

- backend/v2/session：SessionController、SessionQueryService、SessionCommandService、SessionRepository、SessionLifecycleService、CalendarPublicationService及CalendarRepository。
- backend/v2/definition：另增RulesetPublicationService，不改既有8GET查詢語意。
- backend/v2/visit：VisitController、VisitQueryService、VisitCommandService、VisitRepository及CreateVisitRequest／TaskResponse等DTO。
- backend/v2/compat：PatientModePolicy只先作查詢／阻擋；未核准不得切ADAPTER或寫V1投影。必要的V1 writer互斥變更須另列明確授權範圍。
- backend/v2/execution：執行／token／事件服務在M4另建，叫號及solver不混入。
- 前端以新session/visit query／command adapter承接，檔案與畫面見05；全部待人工核准與逐階驗收。
