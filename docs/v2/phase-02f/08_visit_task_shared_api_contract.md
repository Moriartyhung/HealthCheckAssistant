# Phase 02F-2：Web／Android Visit／Task 共用契約

日期：2026-10-23（Asia/Taipei）。本文件將03中的Visit／Task草案對應到本輪兩個已實作GET；Execution仍只停留於草案。無新增前端實作。

## 可用路由與授權前置

| Method/path | 回應 |
|---|---|
| GET /api/v2/sessions/{sessionId}/visits | VisitListResponse |
| GET /api/v2/visits/{visitId}/tasks | TaskListResponse |

兩者都要求V2_READ＋V2_VISIT_READ；DRAFT／非公開場次及歷史Visit需V2_PREVIEW。角色不等於資料範圍，還需VisitScopeResolver提供綁定可信Principal的場次／病人成對grant。**產品預設resolver不提供grant，因此目前本機即使加角色也回403；不能為了Demo放寬。** UI可用合成JSON開發，沒有權限時不能假裝真API成功。

sessionId/visitId須為1～19位正十進位字串，無前導0；ID不轉JavaScript Number或Kotlin Long。只接受page、size各一值，page從0、預設0，size1～100、預設20。僅支持固定VISIT_ID/TASK_ID ASC，未知或重複query400；尚不支持patientId/status篩選、自由sort或request scope。

Cache-Control:no-store；資料只保留於授權頁面／請求生命週期，登出或離頁清除，不能跨使用者共用個資cache。HTTP200不表示可以登記／開場或執行。

## 集合DTO

VisitListResponse所有keys存在：
sessionId:string、rulesetId:string、versionCode:string、items:VisitResponse[]、total:integer、page:integer、size:integer。

TaskListResponse相同，另含visitId:string。total只計算目前授權範圍，不是全場所有病人數；超出最後頁仍保留total。

父資源存在且有權、child為零：200，items=[]，total=0。缺可信scope／角色為403，不能把403轉成空集合。不存在Session為404 SESSION_NOT_FOUND；直接Visit不存在或不在scope統一404 VISIT_NOT_FOUND。DRAFT缺PREVIEW為403。錯誤沿用{code,message,requestId,details}；未知DB錯誤500 INTERNAL_ERROR，不顯示原始例外。

## VisitResponse（所有keys存在）

| 欄位 | JSON型別／來源 |
|---|---|
| visitId/sessionId/rulesetId | string；HC_VISIT各ID |
| patientId | string；PATIENT_ID，opaque識別，不是數字，不新增姓名 |
| occurrenceNo | string；NUMBER(10,0)，不可用32bit Int |
| flowMode | string；ADVANCED/LEGACY_COMPAT/ARCHIVE |
| status | string；PLANNED/CHECKED_IN/FINISHED/CANCELLED/ARCHIVED |
| arrivalSeq | string/null |
| checkedInAt/releaseAt/dueAt | ISO-offset date-time/null |
| mobilityProfile | string/null |
| rowVersion | string；NUMBER(19,0) |

flowMode不是場次mode。PLANNED不等於已報到。歷史資料只能授權預覽，不轉為現行場次，也不跨場統計進度。

## TaskResponse（所有keys存在）

| 欄位 | JSON型別／來源 |
|---|---|
| taskId/visitId/sessionId/rulesetId/examDefId | string；HC_VISIT_EXAM |
| examCode/examName | string；同ruleset的HC_EXAM_DEF JOIN，examName不是病人姓名 |
| occurrenceNo | string；NUMBER(10,0) |
| variantCode | string；UNKNOWN/GENERAL/ABDOMEN |
| required | boolean；僅Y/N映射；未知值報錯，不能當false |
| status | string；PENDING/QUEUED/IN_PROGRESS/COMPLETED/CANCELLED/SKIPPED |
| earliestStartAt/latestEndAt/completedAt | ISO-offset date-time/null |
| sourceKind | string；LIVE/LEGACY_IMPORT，不是需求來源索引 |
| rowVersion | string；NUMBER(19,0) |

Task沒有startedAt、assignedOffering或Token。取消/跳過不算完成；不由此DTO自行推導FINISHED或全部進度。MRI UNKNOWN不能當腹部；同類多站候選不增加Task筆數。

## TypeScript／Kotlin與JSON例子

TypeScript：ID/revision/occurrence使用string，nullable為string|null，required為boolean；total/page/size沿既有JSON number慣例。Kotlin對應String/String?/Boolean，總筆數可用Long、page/size用Int；日期可保留String或OffsetDateTime，處理null與微秒，不依手機時區補值。未知enum字串保守呈現，不當成功或可操作。

例子全部明確合成，對應測試fixture的JSON形狀，沒有插入Oracle，不是API失敗fallback：
- [Visit列表](examples/phase02f2-visit-list.json)
- [Task列表](examples/phase02f2-task-list.json)
- [空Visit列表](examples/phase02f2-empty-visit-list.json)
- [空Task列表](examples/phase02f2-empty-task-list.json)

兩個新DTO及集合schema納入OpenAPI；nullable時間以3.1 string/null union標示。可用schema供前端建模，尚未提供正式網路身份／scope adapter或Android實機授權。不要把本機Basic／測試resolver擴張為正式登入。

## 舊文件與未實作功能

03的Visit／Task「未實作」描述為F1當時狀態，本輪以此文件的兩個GET為準；其餘Visit detail、Execution、事件、需求／狀態寫入與排程仍未實作。沒有假造Claude原15題原文，待補清單見09。
