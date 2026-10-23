# Web／Android 共用 API 契約

日期：2026-10-23（Asia/Taipei）。PreparationReportResponse 為本輪正式實作；Visit／Task／Execution 只提供草案 schema 與合成 JSON，沒有新增 Java DTO、路由或營運授權。

## 來源與適用範圍

已核對 Java session/definition DTO、02B production DDL、02A G01～G08，以及 02E 的 03 設計、04 API、05 UI 規劃。檢索整合專案 docs、frontend、mobile-app 的文件，未找到 Claude 完整 V2 Web／Android 設計及其 15 題原文。不可把下列草案視為已答覆該 15 題；需要同學提供的資料見 04。

## 正式端點

GET /api/v2/sessions/{sessionId}/preparation-report

- sessionId：正整數十進位字串，最多19位，不接受0、前導0、負數或額外 query。
- 權限：V2_READ；DRAFT、非 APPROVED 規則或非 LIVE/OPEN/CLOSED 的既有預覽限制維持不變，需 V2_PREVIEW。
- 無 body、分頁、寫入或自動核可。回200 application/json、Cache-Control: no-store。
- 錯誤沿用 V2ErrorResponse：400 INVALID_INPUT、401 UNAUTHENTICATED、403 FORBIDDEN、404 SESSION_NOT_FOUND、500 INTERNAL_ERROR。details 為字串陣列，requestId 可供追蹤，不對使用者反射 SQL／原始 exception。

### PreparationReportResponse（所有 key 固定存在）

| 欄位 | JSON 型別／來源 |
|---|---|
| sessionId | string；HC_SESSION.SESSION_ID |
| versionCode | string；同版 HC_RULESET.VERSION_CODE |
| rulesetRowVersion | string/null；HC_RULESET.ROW_VERSION；null 僅供缺證據防禦，不預填0 |
| sessionRowVersion | string；HC_SESSION.ROW_VERSION |
| stateRev | string；HC_SESSION.STATE_REV |
| activeCalRev | string/null；HC_SESSION.ACTIVE_CAL_REV |
| evaluatedAt | string date-time；一次評估時間，含 offset |
| assessmentStatus | string；現行 PARTIALLY_EVALUATED |
| readiness | 原 ReadinessResponse，沒有改名或刪欄 |
| checks | PreparationCheckResponse[]；僅此次已列出的檢查，不宣稱完整性 |

ReadinessResponse 原欄位：
sessionId、rulesetStatus、stateRev、rowVersion、activeCalRev、evaluatedAt、canSaveDraft、canRegisterVisit、canOpen、canExecute、schedulingReady、blockers、assessmentStatus。
blocker 為 {code,feature,field,severity}；現行 severity=BLOCKER。

### PreparationCheckResponse（所有 key 固定存在）

| 欄位 | 型別／語意 |
|---|---|
| code | string；檢查識別，不是唯一陣列鍵 |
| feature | string；現行 PREPARATION／SAVE_DRAFT／REGISTER_VISIT／OPEN／EXECUTE／SCHEDULE |
| field | string；被診斷的邏輯欄位 |
| status | PASS／BLOCKED／UNKNOWN／NOT_EVALUATED |
| reasonCode | string；穩定的機器可讀原因；目前 blocker 類沿用 code |
| sourceRef | string/null；觀測欄位／待驗證來源／設計依據 |

狀態與各 code 規則詳見 [01](01_preparation_report_implementation.md)。sourceRef 只當文字呈現，不自動當 URL、讀檔路徑或 HTML 執行。未知 code／feature／assessmentStatus 顯示一般「尚待確認」；未知 status 採保守呈現，不視為 PASS。不得自行彙總 checks 為「可以開場」。

正式可複用範例：[完整合成回應](examples/preparation-report.json)。此檔直接取自 MockMvc 固定時間與合成 ResultSet 的回應，沒有真實場次或個資。

### TypeScript／Kotlin 對應

TypeScript：ID、revision、timestamp 為 string；可空欄為 string | null；checks 為陣列，readiness 沿用現有 SessionReadiness。不要以 Number()/parseInt() 轉換 NUMBER(19,0)。

Kotlin：相同欄位使用 String 或 String?，readiness 使用既有契約的對應 data class；status 可採有 UNKNOWN fallback 的 enum adapter，或保留 String 再白名單呈現。nullable 欄不能以空字串／當天日期代替。TIMESTAMP(6) WITH TIME ZONE 最多微秒；不要經前端 Date 轉換後回傳以免遺失精度。

新 DTO 的 Swagger/OpenAPI 3.1 已標示 required 與 string/null union，且有測試。既有 readiness schema 本輪不更動；產生客戶端仍須遵守此文件列出的既有 nullable 欄位，不應因舊 schema 省略 null 描述而假設非空。

## 共用基本規則

- patientId 是 PATIENT 的不透明字串（VARCHAR2(20 BYTE)），不是十進位主鍵，不能套數字 ID regex。
- 其餘 NUMBER(19,0) 主鍵／revision 全用十進位字串。草案 occurrenceNo／attemptNo 為 NUMBER(10,0)，建議也用十進位字串，避免 Java/Kotlin Int 溢位；這是本輪建議，尚未核定正式 DTO。
- boolean 與 Oracle Y/N 由伺服器映射，不讓前端自行寫 Oracle。
- 時間為 ISO 8601 含 offset，未知 null；場次 timezoneRegion 另保留。不可用系統時區或今天補值。
- 未實作的 route 不呼叫；下列範例只用 Mock，不做真 API 失敗 fallback。
- 未來集合建議沿用 {items,total,page,size}，page從0、size1～100；本輪不替草案宣告已存在的分頁API。

## VisitResponse 草案（未實作）

來源 HC_VISIT；未加入姓名主檔、需求來源假欄或未核准 progress。
- string：visitId、sessionId、rulesetId、patientId、occurrenceNo、flowMode、status、rowVersion。
- string/null：arrivalSeq、checkedInAt、releaseAt、dueAt、mobilityProfile。
- flowMode：ADVANCED／LEGACY_COMPAT／ARCHIVE。
- status：PLANNED／CHECKED_IN／FINISHED／CANCELLED／ARCHIVED。
- 不混用 flowMode 與 HC_SESSION.mode。
- PLANNED 不代表已報到；ARCHIVE 只能 ARCHIVED，報到與需求時間依現行 CHECK 保持 null。
- tasks 可另查或由未來 VisitDetailResponse 組合；尚未核定嵌入／分頁策略。

範例：[visit-draft.json](examples/visit-draft.json)。
規劃路由：GET /api/v2/sessions/{sessionId}/visits、GET /api/v2/visits/{visitId}，均未實作。需要另設病人／場次 scope 與個資讀取權，不能沿用定義 READ 就放行。

## TaskResponse 草案（未實作）

來源 HC_VISIT_EXAM，名稱／examCode 是同 ruleset 的 HC_EXAM_DEF JOIN。
- string：taskId、visitId、sessionId、rulesetId、examDefId、examCode、examName、occurrenceNo、variantCode、status、sourceKind、rowVersion。
- boolean：required。
- string/null：earliestStartAt、latestEndAt、completedAt。
- variantCode：UNKNOWN／GENERAL／ABDOMEN；不默認 ABDOMEN。
- status：PENDING／QUEUED／IN_PROGRESS／COMPLETED／CANCELLED／SKIPPED。
- sourceKind：LIVE／LEGACY_IMPORT；不等於 demandSourceRef。
- COMPLETED iff completedAt 非 null；取消／跳過不當作完成。
- 一類多站是 offering 候選，不展開成多個 task；Task 沒有真實 startedAt 或已選站欄位，執行站點屬 Execution。

範例：[task-draft.json](examples/task-draft.json)。
規劃路由 GET /api/v2/visits/{visitId}/tasks，未實作。

## ExecutionResponse 草案（未實作）

來源 HC_EXECUTION。
- string：executionId、taskId、visitId、sessionId、rulesetId、examDefId、attemptNo、status、sourceKind、rowVersion。
- string/null：offeringId、queuedAt、startedAt、endedAt。
- status：QUEUED／IN_PROGRESS／COMPLETED／ABORTED。
- sourceKind：LIVE／LEGACY_IMPORT。
- LIVE 的 IN_PROGRESS／COMPLETED 必須有 offeringId 及可信 startedAt；COMPLETED 必須 endedAt。
- QUEUED 範例有 queuedAt，還沒有開始／結束；offeringId 可為 null。
- LEGACY_IMPORT 不造開始時間；attempt 與 Task 完成事件不能互相冒充。Token 明碼、hash 與個資不放此 DTO。
- attemptNo 是嘗試次序，不能當排程序號或 arrivalSeq。

範例：[execution-draft.json](examples/execution-draft.json)。
規劃路由 GET /api/v2/tasks/{taskId}/executions，未實作。

## 交給 Claude 的介接界線

本輪可接準備診斷 GET 與既有場次／規則 GET；顯示分功能缺件，不新增核可、開場、Visit、發碼或排程操作。原 React／Android 本輪未更動。

現有本機 Basic／loopback 只供既有授權驗證；不能把 HTTP Basic 套到 Android 實機或把 bind 改0.0.0.0。兩端可先依相同合成 JSON 做 Mock；實機整合需另行核定隔離環境、HTTPS、可信身份與 scope。不要分享正式 Oracle 憑證，也不將認證值放前端環境變數或持久 storage。
