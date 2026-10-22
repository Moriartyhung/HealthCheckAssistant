# Phase 02D-1：V2.0 API 與分層契約建議

這是設計，所有下列 API／類別尚未實作。保留 V1 11 個 method/path 及 JSON；新路徑使用 `/api/v2`，以規則版本／session／visit／task 分域。資料庫基準是 Phase 02B **production** 的 V2000_001～006，不是較早的21表草案。現有22張新表不改 Schema，V2.1三表及 ACTIVE_PLAN_RUN_ID 均未部署，不可 SELECT 或回傳成已存在欄位。

## 1. 共通契約與授權

- ID 為 NUMBER(19,0)，最大值超過 Java signed long 及 JavaScript 安全整數；V2 JSON ID／revision 一律十進位**字串**，Java 使用 BigInteger／BigDecimal.toBigIntegerExact，禁止 double 或溢位 long。秒／分鐘／容量 NUMBER(10,0) 使用 Long（nullable 用包裝型別）、要求整數，不能假定都在 int 範圍。轉換要保留 null。
- VERSION_CODE 不等於 RULESET_ID；API 用 versionCode 找 RULESET_ID，再將所有 JOIN／WHERE 限制在同版；不硬編匯入得到的 sequence ID。CHECKPOINT_CODE 是來源字串，保留原碼，不以 code 除100推樓層。
- GET 不執行 NEXTVAL、INSERT、UPDATE、發碼或發布；Service 可用 readOnly transaction hint，但這不是資料庫權限隔離或多 SELECT 的一致快照保證。預覽使用同版不可變快照；可變場次彙總回 STATE_REV，必要時使用經 Oracle 實測的唯讀一致交易／重讀 revision 檢查。
- 集合使用 `{items:[], total, ...context}`；空集合200，指定父資源不存在404。目錄最多43站／28類，可整版回傳；sessions／visits／事件採 page=0起、size=1..100，預設20，白名單固定排序，bind OFFSET／FETCH，total 為同篩選筆數。未填參數採此技術分頁預設，不是業務容量預設。
- DRAFT／ARCHIVE 預覽僅限已授權的定義維護人員。建議能力 `V2_DEFINITION_READ`、`V2_SESSION_MANAGE`、`V2_VISIT_READ/WRITE`、`V2_STATION_EXECUTE`；這些是待實作權限名稱，不是現有角色。病人／場次逐資源授權；角色、站點範圍及 actor 均來自可信 server principal，不信任 body 自報 actorRef／站點身份。
- 新時間欄對應 TIMESTAMP(6) WITH TIME ZONE，Java OffsetDateTime，ISO offset 字串或 null；session 同時保留 TIMEZONE_REGION，驗證 ZoneId 與所給 offset 一致。V1 LocalDateTime 契約不變。DEFAULT_START_LOCAL／LOCAL_TIME 仍 HH:mm，不是 timestamp。
- V2 專用 ControllerAdvice 僅作用於 `com.healthcheckassistant.v2`，需有高於既有全域 advice 的明確優先順序，覆蓋解析／驗證／業務／DB異常；必測 V1 advice 不受影響。建議錯誤 `{code,message,requestId,details:[]}`，details 只含安全欄位與缺件碼，不回 SQL、連線、個資或 token。400語法／欄位、401未認證、403無權、404不存在、409狀態／版本／重複衝突、422已知業務資料不完整、500非預期。寫入功能尚未實作時不宣告已可呼叫；部署若保留關閉路由則回503 FEATURE_DISABLED，不能寫一半或假回成功。

## 2. 第一階段：可直接查現有定義資料的8個 GET

「可直接」指資料已由使用者人工驗證存在、後續可實作唯讀查詢，不表示本輪已連庫或已開放 API。

|ID|GET path|Query／用途|Response DTO與來源|
|---|---|---|---|
|A01|`/api/v2/rulesets`|status白名單可選；預設僅APPROVED；查目前匯入版本須明填status=DRAFT並有預覽權限|RulesetListResponse／RulesetSummary，HC_RULESET|
|A02|`/api/v2/rulesets/{versionCode}`|版本詳情、來源與核可狀態|RulesetDetailResponse，HC_RULESET|
|A03|`/api/v2/rulesets/{versionCode}/exam-definitions`|kind、flowRole可選白名單篩選|ExamDefinitionResponse[]，HC_EXAM_DEF|
|A04|`/api/v2/rulesets/{versionCode}/locations`|已知位置5筆|LocationResponse[]，HC_LOCATION|
|A05|`/api/v2/rulesets/{versionCode}/checkpoints`|locationCode可選，另可locationKnown=false；互斥參數400|CheckpointResponse[]，HC_CHECKPOINT LEFT JOIN HC_LOCATION|
|A06|`/api/v2/rulesets/{versionCode}/offerings`|examCode／checkpointCode可選，用穩定代碼查對應|OfferingResponse[]，HC_OFFERING＋EXAM_DEF＋CHECKPOINT|
|A07|`/api/v2/rulesets/{versionCode}/exam-rules`|strength=HARD/SOFT、ruleType、examCode可選；examCode匹配FROM或TO|ExamRuleResponse[]，HC_EXAM_RULE＋定義別名|
|A08|`/api/v2/rulesets/{versionCode}/travel-times`|recordKind=HINT/EDGE可選|TravelTimeResponse[]，HC_TRAVEL_TIME＋地點別名|

同版集合 envelope 回 versionCode、rulesetStatus、previewOnly（DRAFT=true）；排序依 VERSION_CODE、EXAM_CODE、LOCATION_CODE、CHECKPOINT_CODE、EXAM_CODE+CHECKPOINT_CODE、RULE_CODE、TRAVEL_CODE 的字串升冪。站號字串排序若與數值不同，明列是字串排序，不靠轉 NUMBER 處理任意未來代碼。版本列表不使用 MAX(ID)／「最新」自動選版；沒有 APPROVED 時回 items=[]，不能 fallback 至 DRAFT。

### DTO 與**實際欄位**對照

|DTO|回傳欄位 ← Oracle 欄位|
|---|---|
|RulesetSummary|rulesetId←HC_RULESET.RULESET_ID；versionCode←VERSION_CODE；status←STATUS；defaultStartLocal←DEFAULT_START_LOCAL；approvedAt←APPROVED_AT；approvedBy←APPROVED_BY|
|RulesetDetailResponse|上述欄位＋sourceRef←SOURCE_REF、sourceHash←SOURCE_HASH、rulesText←RULES_TEXT、arrivalOrderScope←ARRIVAL_ORDER_SCOPE、arrivalOrderStrength←ARRIVAL_ORDER_STRENGTH、arrivalOrderPenalty←ARRIVAL_ORDER_PENALTY、tokenTtlSec←TOKEN_TTL_SEC、rowVersion←ROW_VERSION|
|ExamDefinitionResponse|examDefId←HC_EXAM_DEF.EXAM_DEF_ID；examCode←EXAM_CODE；examName←EXAM_NAME；kind←KIND；flowRole←FLOW_ROLE；fastingMode←FASTING_MODE；minFastSec←MIN_FAST_SEC|
|LocationResponse|locationId←HC_LOCATION.LOCATION_ID；locationCode←LOCATION_CODE；locationName←LOCATION_NAME；buildingName←BUILDING_NAME；floorLabel←FLOOR_LABEL|
|CheckpointResponse|checkpointId←HC_CHECKPOINT.CHECKPOINT_ID；checkpointCode←CHECKPOINT_CODE；checkpointName←CHECKPOINT_NAME；locationId←LOCATION_ID；legacyStationId←LEGACY_STATION_ID；sourceLine←SOURCE_LINE；sourceRef←SOURCE_REF；location為同版LEFT JOIN的LocationResponse或null|
|OfferingResponse|offeringId←HC_OFFERING.OFFERING_ID；examDefId←EXAM_DEF_ID；checkpointId←CHECKPOINT_ID；sourceMinutes←SOURCE_MINUTES；durationSec←DURATION_SEC；resourceDemand←RESOURCE_DEMAND；sourceLine←SOURCE_LINE；sourceRef←SOURCE_REF；附同版examCode／checkpointCode|
|ExamRuleResponse|ruleId←HC_EXAM_RULE.RULE_ID；ruleCode←RULE_CODE；ruleType←RULE_TYPE；fromExamId←FROM_EXAM_ID；toExamId←TO_EXAM_ID；appliesVariant←APPLIES_VARIANT；fromAnchor←FROM_ANCHOR；toAnchor←TO_ANCHOR；minLagSec←MIN_LAG_SEC；maxLagSec←MAX_LAG_SEC；localTime←LOCAL_TIME；strength←STRENGTH；penalty←PENALTY；sourceRef←SOURCE_REF|
|TravelTimeResponse|travelId←HC_TRAVEL_TIME.TRAVEL_ID；travelCode←TRAVEL_CODE；recordKind←RECORD_KIND；fromLocationId←FROM_LOCATION_ID；toLocationId←TO_LOCATION_ID；mobilityProfile←MOBILITY_PROFILE；minSec←MIN_SEC；maxSec←MAX_SEC；sourceRef←SOURCE_REF|

所有 child 的 rulesetId 來自該表 RULESET_ID。CLOB rulesText 限定詳情才讀取，不列表載入；sourceRef／approvedBy 只供授權維護者，不向未授權病人洩漏操作者。previewOnly、readiness 是 Service 推導欄位，**不在資料表中新增欄位**。

可預期的目前版本摘要（PK尚未查詢，不捏造值）：

```json
{
  "versionCode": "TCHR2026_608BA873D2379FB0B04A",
  "status": "DRAFT",
  "defaultStartLocal": "08:00",
  "approvedAt": null,
  "approvedBy": null,
  "previewOnly": true,
  "operationallyUsable": false,
  "schedulingReady": false
}
```

operationallyUsable=false 因未發布；schedulingReady=false 表示尚無場次完整輸入且本版本為DRAFT，不能由有28類就算true。G01核可與場次可用性分開；規則正式核可本身不要求捏造PET位置或完整路徑。

來源核對預期：1 ruleset、28 definitions、5 locations、43 checkpoints、43 offerings、28 exam-rules（2 HARD＋26 SOFT）、4 travel HINT。UNKNOWN／null 原樣顯示；MRI 只有 appliesVariant=ABDOMEN 的空腹規則，不能把全部 MRI 標為腹部。GET /travel-times?recordKind=EDGE 對此版本應是空集合，不補平均值／反向路徑。

## 3. 第二階段：場次與需求 API（需守衛與授權，非立即可用）

|ID|Method／path|Request／Response|開放條件|
|---|---|---|---|
|B01|POST `/api/v2/sessions`|CreateSessionRequest → 201 SessionResponse＋Location|可保存LIVE/DRAFT草稿，G02與actor授權具備；不因有資料就自動OPEN|
|B02|GET `/api/v2/sessions`|status、versionCode及分頁 → SessionResponse集合|可實作查詢；資料可能空，不能造場次|
|B03|GET `/api/v2/sessions/{sessionId}`|SessionResponse＋readiness缺件清單|同上，個別資源授權|
|C01|POST `/api/v2/sessions/{sessionId}/visits`|CreateVisitRequest（含完整需求）→ 201 VisitDetailResponse|本計畫保守採APPROVED規則後才建現場visit；G02/G04、需求來源及單一writer檢核|
|C02|GET `/api/v2/sessions/{sessionId}/visits`|patientId、status及分頁 → VisitResponse集合|讀取可先實作，無資料回[]|
|C03|GET `/api/v2/visits/{visitId}`|VisitDetailResponse|不跨場次合併；病人授權|
|C04|GET `/api/v2/visits/{visitId}/tasks`|TaskResponse集合|同上|
|C05|POST `/api/v2/visits/{visitId}/tasks`|AddVisitTasksRequest → 201 TaskResponse集合|僅未報到PLANNED visit、PENDING需求的增補；同版且首末維持各一；不提供任意改status|

### Request／Response 精確設計

CreateSessionRequest：`{sessionCode,versionCode,startsAt:null或ISO-offset,endsAt:null或ISO-offset,timezoneRegion}`。sessionCode非空≤64CHAR、timezoneRegion≤64CHAR且合法ZoneId；服務端設定 HC_SESSION."MODE"=LIVE、STATUS=DRAFT、ACTIVE_CAL_REV=NULL、STATE_REV=0，不接受這些server欄位或ACTIVE_PLAN_RUN_ID。PK由SQ_SE；startsAt/endsAt可空，但有日期時驗當地08:00，兩者皆有須end>start。未知結束不能填16:00，缺開始日期也不以當天代填。G02的LIVE核可要求在DRAFT容器允許未發布規則作預備資料，**不建立visit／OPEN／執行**；此限制較單列DB CHECK嚴格。

SessionResponse：sessionId、sessionCode、rulesetId、versionCode、mode、status、startsAt、endsAt、timezoneRegion、activeCalRev、stateRev、rowVersion，分別對應 HC_SESSION 同名底線欄位及已JOIN的VERSION_CODE；另推導 `{canOpen:false,canExecute:false,schedulingReady:false,blockers:[{code,field}]}`。DRAFT_RULESET、SESSION_START_MISSING、SESSION_END_MISSING、CALENDAR_UNPUBLISHED 等缺件分別呈現，不假稱 readiness 是資料庫狀態。就緒判定需實際讀同場日曆／需求；未實作完整判定時一律false並註明未評估。

CreateVisitRequest：`{patientId,occurrenceNo,releaseAt,dueAt,mobilityProfile,examRequirements:[{examCode,occurrenceNo,variantCode,required,earliestStartAt,latestEndAt}],demandSourceRef}`；AddVisitTasksRequest：`{expectedStateRev,expectedVisitRowVersion,examRequirements:[相同需求形狀],demandSourceRef}`。release/due/hard窗可空，不能拿12:00／09:30建議當hard窗。required是boolean，DAO明確轉Y/N；variantCode為UNKNOWN／GENERAL／ABDOMEN，必填，不默認ABDOMEN。demandSourceRef為核可來源參照，不是臆造現有VI/TA資料欄位，見下段阻礙。

VI由SQ_VI，FLOW_MODE=ADVANCED、STATUS=PLANNED、ARRIVAL_SEQ／CHECKED_IN_AT=NULL；SOURCE_KIND=LIVE、STATUS=PENDING、COMPLETED_AT=NULL的TA由SQ_TA。PATIENT_ID必須引用既有PATIENT（20BYTE）；不在V2另建姓名主檔、不透過此API偷偷新增PATIENT。sessionId／rulesetId全從父推導，body不接受。普通受檢者只建核可需求；同類多站是一個task，offering為候選，不建43個task。服務端依FIRST／LAST定義補齊各一個required occurrence=1（明確的服務生成政策，不是強迫全做28類）；呼叫者若已明列相同項則一致合併，矛盾／重複／多個首末拒絕422。其他同類額外occurrence只在來源明確要求時接受，不能因替代站自動增項。

VI與TA目前只有SOURCE_KIND／CREATED_BY等，**沒有需求來源文件欄位**。因此 demandSourceRef 的持久化核准方案是寫入功能前置阻礙：須先決定既有可信上游文件的不可變索引與可稽核關聯，或另提設計修訂；不能假設塞入不存在SOURCE_REF、用錯誤event type寫假事件、或只靠易丟失HTTP log宣稱G02已完整落地。未解決前C01/C05關閉；本輪不變更Schema。

VisitResponse：visitId、sessionId、rulesetId、patientId、occurrenceNo、flowMode、status、arrivalSeq、checkedInAt、releaseAt、dueAt、mobilityProfile、rowVersion，取 HC_VISIT。VisitDetailResponse 再附 tasks[]。TaskResponse：taskId、visitId、sessionId、rulesetId、examDefId、occurrenceNo、variantCode、required、status、earliestStartAt、latestEndAt、completedAt、sourceKind、rowVersion，取 HC_VISIT_EXAM，附同版examCode／examName。需求回應不輸出checkpoint為已選站，直到有真實attempt／授權，且不拿COMPLETED_AT倒推開始時間。

寫入交易鎖序 SE → PATIENT → VI → TA（多筆按鍵排序）；新增／需求變動使SE.STATE_REV+1，相關可變列ROW_VERSION+1。CREATE以SESSION_CODE、(SESSION_ID,PATIENT_ID,OCCURRENCE_NO)、(VISIT_ID,EXAM_DEF_ID,OCCURRENCE_NO)的既有UNIQUE防重；重複409並提供安全資源識別以便重查，**不保證通用Idempotency-Key回放**，因現有Schema無建立命令回應存放表。C05 stale revision回409，不覆蓋；任一需求錯誤整批回滾。保留既有歷史，不規劃通用PUT/DELETE task或直接改FINISHED。

## 4. 第三階段：執行、事件及叫號擴充介面（預留，不能提前啟用）

|ID|Method／path|契約|依賴／限制|
|---|---|---|---|
|D01|GET `/api/v2/tasks/{taskId}/executions`|ExecutionResponse集合|HC_EXECUTION，依ATTEMPT_NO排序|
|D02|GET `/api/v2/tasks/{taskId}/events`|ExecEventResponse集合|HC_EXEC_EVENT，依RECORDED_AT、EVENT_ID排序與分頁|
|D03|GET `/api/v2/visits/{visitId}/events`|VisitEventResponse集合|HC_VISIT_EVENT，依OCCURRED_AT、VISIT_EVENT_ID排序與分頁|
|D04|POST `/api/v2/tasks/{taskId}/executions`|`{offeringId,requestKey,expectedStateRev}` → 201 ExecutionResponse，QUEUED|真實排隊紀錄；G02～G06、OPEN場次、已發布可用日曆、需求／容量核實、可信站身份|
|D05|POST `/api/v2/executions/{executionId}/start`|`{requestKey,expectedStateRev,expectedRowVersion}` → 200 ExecutionResponse|QUEUED→IN_PROGRESS、寫STARTED事件；伺服器真實時刻，不用發碼時間|
|D06|POST `/api/v2/tasks/{taskId}/tokens`|`{offeringId,executionId:null或id,expectedStateRev}` → 201 `{token,issuedAt,expiresAt,authorizedOfferingId}`|新碼一次回明碼，DB只存TOKEN_HASH；G05及非NULL核可TTL，綁同task同站；token產生不冒充開始|
|D07|POST `/api/v2/executions/{executionId}/complete`|`{token,requestKey,expectedStateRev,expectedRowVersion}` → 200 ExecutionResponse|IN_PROGRESS→COMPLETED，同交易claim、attempt/task、TASK_COMPLETED事件及STATE_REV|
|D08|POST `/api/v2/executions/{executionId}/abort`|`{requestKey,expectedStateRev,expectedRowVersion,reason}` → 200 ExecutionResponse|真實中止ABORTED、記ABORTED事件；同交易處理相關未用token撤銷；不自動把必做task算完成|

ExecutionResponse 只映射 HC_EXECUTION：executionId、taskId、visitId、sessionId、rulesetId、examDefId、offeringId、attemptNo、status、queuedAt、startedAt、endedAt、sourceKind、rowVersion。ExecEventResponse 映射 HC_EXEC_EVENT：eventId、taskId、executionId、eventType、occurredAt、recordedAt、sourceKind、requestKey及授權後可見的detailJson；VisitEventResponse 對應 HC_VISIT_EVENT：visitEventId、visitId、rulesetId、eventType、occurredAt、locationId、valueState、scopeGeneration、fromMode、toMode、sourceRef。actor與原始payload hash只供稽核角色；CLOB內容必經結構／個資白名單，不直接透出資料庫JSON。

事件寫入只由命令Service產生，不提供任意POST events。排隊不是預約或求解結果，ATTEMPT_NO不是跨人叫號號碼；現有Schema沒有ticket number／calledAt／召回狀態，**不能新增CALLED enum、假叫號順序或把ARRIVAL_SEQ當全站FIFO**。D04只能作將來叫號整合的queue入口；正式顯示號碼、呼叫／過號／重叫契約須另行需求與資料模型審核，未具備前不宣稱完整叫號功能。

G06回放限定已有持久化EE的命令：REQUEST_KEY≤64CHAR，canonical payload SHA256包含target、事件型別、版本、操作參數；同key+task+eventtype但hash不同409。相同hash回原事件所指向的attempt結果（會明示目前狀態），禁止再寫事件。完成回放須先核驗相同原token hash／可信站context，不能讓used token被不同payload重送成功。D06沒有對應發碼event type／request key欄，重送不得假稱回放原token明碼；以task鎖與未用同站碼存在性檢查回409或受控撤銷後重發，保留歷史。所有明碼不寫log／DETAIL_JSON，LEGACY origin碼不能走新端點。

## 5. 分層及目前可用程度

|功能群|Controller／Service／Repository（均為新增建議）|DTO套件|資料門檻|
|---|---|---|---|
|A01～A08|v2.definition.DefinitionController／DefinitionQueryService／DefinitionRepository|v2.definition.dto，以上8種資料DTO與列表／詳情envelope|現有152筆可供授權DRAFT預覽；未有發布版本不影響預覽|
|B01～B03|v2.session.SessionController／SessionQueryService、SessionCommandService／SessionRepository|v2.session.dto，CreateSessionRequest、SessionResponse、ReadinessResponse|只有DRAFT容器可先設計；實際日期／結束／日曆未齊不能OPEN|
|C01～C05|v2.visit.VisitController／VisitQueryService、VisitCommandService／VisitRepository|v2.visit.dto，CreateVisitRequest、AddVisitTasksRequest、VisitResponse、VisitDetailResponse、TaskResponse|查詢可空；寫入等核可規則、來源與mode隔離|
|D01～D08|v2.execution.ExecutionQueryController、ExecutionCommandController／ExecutionQueryService、ExecutionCommandService、TokenService／ExecutionRepository、TokenRepository|v2.execution.dto，執行／事件／命令DTO|查詢可空；命令等完整G02～G06與實際營運資料|

另需專職 RulesetPublicationService、CalendarPublicationService、SessionLifecycleService 實作G01／G03／OPEN守衛，先作內部受控命令並測試，不讓通用PATCH status繞過。它們的發布HTTP入口另審，不混算本頁24個規劃method/path。沒有任何OR-Tools／plan-run／solver endpoint。
