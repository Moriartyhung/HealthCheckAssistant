# Phase 02F-2：Visit／Task 唯讀實作

日期：2026-10-23（Asia/Taipei）。本輪完成兩個GET及資料授權抽象；全部測試離線，沒有連線正式Oracle或建立Visit。

## Git與既有文件保留

fetch後確認origin/main含已合併PR #2、#3，main仍為0462f9c88b8b11414226fea07bb81dd849a67af8，以fast-forward-only核對後建立feature/v2-phase02f2-visit-task-readonly。本輪不commit／push／PR。

開始時尚未提交的PROJECT_STATUS.md、00_implementation_plan.md與02_preparation_report_test_results.md已先複製到ignored .integration-private/phase02f2-doc-backup並驗SHA256；本輪保留這三份內容，不覆蓋、不stash、不提交。它們仍保留F1人工主要驗收與JSON尾端未核對的限制。最新F2實作進度以本文件及05～09為準。

## 實作路徑

- GET /api/v2/sessions/{sessionId}/visits
- GET /api/v2/visits/{visitId}/tasks

VisitReadController：只允許page、size各一個query值；READ／VISIT_READ／可信scope先驗證。沿用Cache-Control:no-store與V2ErrorResponse。其他method由原Security鏈拒絕，沒有新增Command。

VisitReadService：ID正整數字串最多19位；分頁沿用page0、size20、1～100；DRAFT及非公開場次預覽政策沿用Session查詢。回傳前再核對DTO與parent同場同版、Visit與病人授權範圍；異常子資料安全回500，不回傳其他人的資料。

VisitReadRepository：每頁只執行一次JdbcTemplate.query、SELECT，parent CTE、filtered_rows、COUNT及page_rows共享單statement snapshot。所有ID與scope值bind，只有固定欄位、placeholder數及預覽boolean分支組SQL。無DML、NEXTVAL、FOR UPDATE或transaction command。

父不存在404；父存在且授權通過但無child回200空集合。超出最後頁仍回授權後total，不把空頁誤判父不存在。固定按數值VISIT_ID／TASK_ID ASC。

## 個資授權與拒絕預設

新增角色V2_VISIT_READ，只擴充V2LocalIdentitySource既有角色白名單，不自動授予任何帳號；原READ/PREVIEW/SESSION_MANAGE語意不變。兩個GET均要求READ＋VISIT_READ，DRAFT另需PREVIEW。

VisitScopeResolver是伺服器可信Principal到VisitReadScope的介面。VisitReadScope綁subject並保存不可變的sessionId->patientId集合，代表明確成對授權；不能將兩個獨立allowlist交叉組合。複製並凍結所有集合，檢查格式、非空與最多256個pair，避免Oracle IN數量與SQL尺寸無限制。toString不輸出病人或subject。

**正式預設DenyAllVisitScopeResolver永遠回空授權。** 現有本機Basic只驗帳密／角色，沒有可信場次病人授權來源；所以本機即使明確配置新角色，也仍會403，完全不查JDBC。不是Demo例外，不新增匿名放行、request scope header、查詢scope、設定檔假grant或環境變數的全讀模式。

只有測試用替身提供與當前Principal同名的合成scope；subject不符403。未來需另行核准並取代預設resolver的可信adapter，不能直接把測試替身帶到產品。

## 隔離與錯誤

Visit列表先確認scope包含目標場次；SQL只計算該session/ruleset及允許病人的Visit。沒有scope或目標場次不在scope回403，未查任何父資源存在性。

Task查詢以visitId＋完整成對scope限制parent，再JOIN同visit/session/ruleset的HC_VISIT_EXAM；HC_EXAM_DEF也要求同ruleset/exam。外來或不存在visit統一404 VISIT_NOT_FOUND，不能用task查詢繞過場次與病人限制。無PREVIEW不讀ARCHIVE Visit，即使其父場次metadata看似公開。

403：缺READ/VISIT_READ、缺scope、subject不符、場次未授權、缺預覽。404：有場次授權但Session不存在，或直接Visit不存在／不在scope。400：ID／分頁／query不合法；500：JDBC／資料轉換異常，僅通用訊息及requestId。

## 型別與範圍

VisitResponse／TaskResponse與兩個page DTO已正式建立；NUMBER(19,0)與occurrence NUMBER(10,0)均字串，時間用OffsetDateTime或null；required嚴格Y/N轉boolean，其他值報錯不靜默轉false。patientId不當數字解析；不回傳姓名、Token、未核實需求來源、Task開始時間或選站。完整契約見08。

沒有修改V1產品、React、Android、Oracle SQL／Migration、場次／Visit／Task資料、服務或啟動設定；沒有開啟V2營運寫入。既有readiness及其能力旗標未改。非空／錯誤資料只使用合成fixture。

## 檔案責任

新增v2/visit下12個產品檔：scope/resolver/default-deny/authorization/page/controller/service/repository及4個DTO。
既有產品檔只修改V2LocalIdentitySource角色白名單。
新增測試為VisitReadApiTest、VisitReadDefaultDenyApiTest、VisitReadRepositoryTest、VisitReadScopeTest及共用VisitReadFixtures；既有身份測試與Swagger smoke補契約斷言。
文件05～09及examples下4份F2集合範例，不覆蓋既有F1合成範例。

測試見07，跨平台契約見08，未解決授權／業務限制見09。
