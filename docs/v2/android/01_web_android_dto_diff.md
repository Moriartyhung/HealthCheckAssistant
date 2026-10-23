# V2 Web／Android DTO 差異報告

日期：2026-10-23（Asia/Taipei）
比對基準：
- 後端 DTO（main `0462f9c`）：`backend/.../v2/session/dto`、`backend/.../v2/definition/dto`
- 共用契約草案：[`docs/v2/phase-02f/03_frontend_shared_api_contract.md`](../phase-02f/03_frontend_shared_api_contract.md)
- React Demo：`frontend/src/types/v2Visit.ts`、`frontend/src/demo/v2/*`
- Android Demo（`ab78130`）：兩個 App 的 `app/src/debug/java/.../v2/data/V2Models.kt` 與 Repository

本文件只整理差異。沒有修改任何程式，也不把 Demo 的暫定規則當成後端規格。

## 1. 已經確定的正式契約（後端已實作）

| 項目 | 內容 | Web | Android |
|---|---|---|---|
| SessionResponse | sessionId、sessionCode、rulesetId、versionCode、mode、status、startsAt、endsAt、timezoneRegion、activeCalRev、stateRev、rowVersion、localDate、readiness | 一致（`v2SessionApi.ts`） | 一致（`V2Session`） |
| ReadinessResponse | 13 個欄位；blocker 為 `{code, feature, field, severity}` | 一致 | 一致 |
| ExamDefinitionResponse | `minFastSec` 是 Java `Long`（JSON number／null），其餘欄位是 string | number \| null | `Long?` |
| ID／revision | NUMBER(19,0) 一律用十進位字串，不轉數字 | 字串 | 字串 |
| 時間 | ISO 8601 含 offset 的字串，未知時為 null；`localDate` 是 `yyyy-MM-dd` | 字串 \| null | `String?` |
| Session.status | DRAFT／OPEN／CLOSED／ARCHIVED | 一致 | 一致 |
| PreparationReportResponse（02F-1） | `GET /api/v2/sessions/{id}/preparation-report` | **尚未使用** | **尚未使用** |
| 錯誤格式 | `V2ErrorResponse {code, message, requestId, details}` | Demo 未使用 | Demo 未使用 |

## 2. 尚未核定的欄位（只有草案，後端尚未實作）

| 項目 | 03 契約草案 | 狀態 |
|---|---|---|
| visitId、taskId、executionId | 十進位字串 | 草案。兩個 Demo 都用 `DEMO-` 開頭的虛構 ID，正式 API 的驗證規則會拒絕這種 ID |
| occurrenceNo、attemptNo | 建議用十進位字串（NUMBER(10,0)） | 草案，「尚未核定正式 DTO」 |
| Visit 是否包含 patientName | 不包含；姓名要另外授權取得，並盡量少顯示 | 待核定 |
| Visit／Task／Execution 狀態 | 依 `V2000_003_checks.sql` 的 CHECK 值 | 合法值已由 Schema 決定，DTO 本身尚未實作 |
| required | JSON boolean，Y／N 由伺服器轉換 | 草案 |
| VisitDetail 是否附 tasks、分頁方式 | 未核定 | 待核定 |
| 進度（progress） | 「未核准 progress」，不在 DTO 內 | 待核定 |
| 報到、結束受檢、中止後的狀態 | 報到和 D04～D08 只有路由規劃；結束受檢（FINISHED）沒有路由 | 待核定 |
| CreateVisitRequest.demandSourceRef | Schema 沒有對應欄位 | 未解決前不建立正式 Visit |
| Android 身分認證、可信站點身分 | 不能把 HTTP Basic 用在 Android 實機 | 待核定，目前手機只能用 Mock |

## 3. Web／Android 目前不一致的地方

| # | 項目 | React Demo | Android Demo | 建議 |
|---|---|---|---|---|
| 1 | occurrenceNo、attemptNo | `number` | `String`（依 03 草案） | 契約核定後，Web 改用字串 |
| 2 | Visit.patientName | 有選填的 `patientName?` | 沒有；姓名來自 Demo 名冊（`DemoPatient`） | 等第 2 節「姓名顯示」決議 |
| 3 | 列出受檢者 | `listVisits(sessionId)` 直接附上 tasks | 受檢者 App 用 `findVisits(patientId)`；工作人員 App 用 `listVisits` 再呼叫 `listTasks` | 等 VisitDetail 嵌入策略決議 |
| 4 | 列出執行紀錄 | `listExecutions(visitId)`，以 visit 彙整 | `listExecutions(taskId)`，對齊 D01 | Web 改成依 task 查詢 |
| 5 | SOLVER_NOT_IMPLEMENTED 的 severity | `INFO` | `BLOCKER` | 後端目前固定為 `BLOCKER`，Web Demo 應改成一致 |
| 6 | 功能範圍 | 有登記（自動補首末服務）與結束受檢 | 沒有登記和結束受檢；工作人員 App 有報到與站點操作 | 屬於各端功能分工，不是欄位差異 |
| 7 | 種子資料 | 1 位已報到的受檢者（X光待檢查） | 3 位受檢者加 1 位未登記；示範乙的 X光是檢查中 | 只影響 Demo 顯示；兩端資料各自在記憶體，不會同步 |
| 8 | 規則拒絕的型別 | `VisitRuleError(code, message)` | `V2RuleException(code, message)` | 錯誤碼名稱一致，正式版改用 `V2ErrorResponse` |

已經一致的部分：

- 狀態值和繁中說明。
- `required` 的型別。
- 時間格式為 `+08:00` 的 ISO 字串。
- `rowVersion` 用字串。
- DRAFT 一律不可登記或執行的判斷：只要 readiness 的旗標和狀態矛盾，就保守視為不可。
- 進度公式。

## 4. 兩端共用的 Demo 暫定規則（**不是**後端規格）

| 規則 | Web | Android | 對應的待決策 |
|---|---|---|---|
| 進度 = 必做且完成 ÷ 必做且未取消 | 有 | 有 | 02F 待決策「進度計算」 |
| 登記時自動補一個首站、一個末站服務 | 有 | 沒有登記功能 | 02F 待決策「首末服務補齊」 |
| 首站服務完成前不能做其他項目；末站服務要等其他必做項目完成 | 有 | 工作人員 App 有 | 沒有後端依據，純屬 Demo |
| 同一位受檢者同時只能在一個站點 | 有 | 工作人員 App 有 | 沒有後端依據，純屬 Demo |
| Task 狀態跟著 Execution 同步；中止後回到 PENDING，重試時 attemptNo 加 1 | 有 | 工作人員 App 有 | D08 只規定「不自動算完成」，回到哪個狀態未定 |
| 只有 OPEN 場次可以登記 | 有 | 有（判斷函式） | 設計文件說可以「先登記再開場」，兩者衝突，需要決定 |
| 必做項目全部完成才可結束受檢，不會自動結束 | 有 | 只顯示提醒 | FINISHED 沒有規劃路由 |
| 中止時必須填原因 | 有 | 有 | D08 request 包含 `reason` |

## 5. 原 15 題的對應狀態

02F 的 `04_pending_business_decisions.md` 提到 Repository 裡找不到原始的 15 題。原文在 Claude 設計說明第 5 節，簡要對照如下，**都還沒有核定**：

| # | 題目重點 | 目前依據 |
|---|---|---|
| 1 | Visit 是否附 patientName | 03 草案傾向不附 |
| 2 | progress 的形狀 | 03 草案：未核准 |
| 3 | Task 是否附 flowRole、kind | 未定 |
| 4 | Task 是否附最新一筆 execution | 未定 |
| 5 | Task 與 Execution 狀態同步、中止後的狀態 | 未定 |
| 6 | Execution 是否附站點資訊 | 03 草案只有 offeringId |
| 7 | 報到 API 的 request／response | 未定 |
| 8 | 結束受檢（FINISHED）的 API 與條件 | 未定 |
| 9 | 依站點查詢待做項目 | 未規劃 |
| 10 | 錯誤格式 | 沿用 V2ErrorResponse（已實作） |
| 11 | 受檢者清單的來源 | 未定 |
| 12 | mobilityProfile 的合法值 | 未定 |
| 13 | variantCode 適用的檢查與預設值 | 03 草案：必填，不預設 ABDOMEN |
| 14 | Android 認證 | 03 契約：不可用 Basic，目前手機用 Mock |
| 15 | requestKey 的格式 | 02D：長度 ≤ 64，用於重送比對 |

## 6. 2026-10-23 更新（feature/v2-complete-frontend）

第 3 節的差異 #1、#2、#4、#5 已在 Web 端修正：

- occurrenceNo、attemptNo 改為字串。
- Visit 不再有 patientName。
- 執行紀錄改為依 taskId 查詢。
- SOLVER_NOT_IMPLEMENTED 的 severity 改為 BLOCKER。

兩端共用的列舉與欄位清單改由 `docs/v2/contracts/v2-enums.json` 管理，並由 Web 與 Android 的契約測試檢查。完整摘要見 [`../frontend/V2_FRONTEND_SUMMARY.md`](../frontend/V2_FRONTEND_SUMMARY.md)。
