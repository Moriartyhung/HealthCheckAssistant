# Phase 02D-2 唯讀 API 實作紀錄

2026-10-18，依03整合計畫D2實作A01～A08。Controller → DefinitionQueryService → DefinitionRepository → DTO，Java17／Spring Boot3.5.9／JdbcTemplate；不新增依賴。Oracle Schema／152筆匯入資料未連線、未修改。編譯／測試證據見[07](07_readonly_api_test_results.md)。

## 執行決策與工作紀錄

- Ruling：使用者已授權D2實作與mock測試，03文件的上一輪「本輪僅文件」屬歷史限制；本輪允許新增V2程式與測試，不觸及寫入、發布、前端或Oracle。
- Ruling：工作目錄無.git，不建立虛構Git分支／worktree或提交。直接在指定專案新增隔離v2套件，以原檔SHA256核對V1相容範圍。
- Ruling：不新增身份提供者或信任HTTP身份header，使用Servlet已認證principal與server角色。未認證401、缺V2_DEFINITION_READ角色403；非APPROVED版本另須V2_DEFINITION_PREVIEW。預設現有embedded服務未配置principal，因此安全拒絕V2資料存取；真實身份整合仍是上線阻礙，不影響既有V1路由。
- Ruling：Service不加會開啟真實連線的@Transactional；這組功能全是JdbcTemplate SELECT，未使用readOnly hint假稱Oracle交易防寫。核可版本按不可變約定讀，DRAFT預覽不保證跨多次SELECT的一致SCN快照，沒有臨床可排程保證。
- Ruling：V2 ID及revision以精確十進位字串回傳，NUMBER(10)轉nullable Long，時間用OffsetDateTime。SOURCE_REF及APPROVED_BY僅授權維護角色可見。
- 初始普通baseline與首個RED測試在Mockito初始化停滯，主動中止，不能當成功／失敗驗收。另用顯式Mockito javaagent重跑；不改pom或產品JVM設定。

## 實際8個GET路由

|路徑|可選query|回傳|
|---|---|---|
|`/api/v2/rulesets`|status|RulesetListResponse：items、total；預設只APPROVED，不fallback DRAFT|
|`/api/v2/rulesets/{versionCode}`|無|RulesetDetailResponse，來源／11條規則正文及核可狀態|
|`/api/v2/rulesets/{versionCode}/exam-definitions`|kind、flowRole|28類的DefinitionListResponse|
|`/api/v2/rulesets/{versionCode}/locations`|無|5地點的DefinitionListResponse|
|`/api/v2/rulesets/{versionCode}/checkpoints`|locationCode或locationKnown（互斥）|43站、nullable location及來源行號|
|`/api/v2/rulesets/{versionCode}/offerings`|examCode、checkpointCode|43個對應、原分鐘／秒、nullable需求用量|
|`/api/v2/rulesets/{versionCode}/exam-rules`|strength、ruleType、examCode（匹配FROM或TO）|28條HARD／SOFT規則，保留ABDOMEN適用範圍與nullable權重|
|`/api/v2/rulesets/{versionCode}/travel-times`|recordKind|4個HINT及原區間；EDGE篩選可為空集合|

集合回items、total及versionCode／rulesetStatus／previewOnly；版本列表則每個item自帶status／previewOnly。當前版本 `TCHR2026_608BA873D2379FB0B04A` 明確DRAFT／previewOnly=true。不存在版本統一404 `{code:"RULESET_NOT_FOUND",message,requestId,details:[]}`。有效父版本但沒有匹配項目為200空集合；enum大小寫精確、空值、超64字元代碼、前後空白／控制字元、不明query或重複query回400。locationKnown僅true／false。

所有新ID／revision為JSON字串，未知數字／地點保留null；來源代碼保留字串，排序依02設計的字串代碼升冪。分鐘×60是來源估時，不新增實際開始時間／容量／關站時刻。對APPROVED也不聲稱可執行或可排程：本模組不評估場次完整性，operationallyUsable與schedulingReady保持false；previewOnly僅由實際狀態區分。

## 實際新增／修改檔案

主程式根目錄：`backend/src/main/java/com/healthcheckassistant/`，**新增18檔**：

|目錄|檔案|
|---|---|
|v2/definition|DefinitionController.java、DefinitionQueryService.java、DefinitionRepository.java|
|v2/definition/dto|RulesetSummary.java、RulesetListResponse.java、RulesetDetailResponse.java、DefinitionListResponse.java、ExamDefinitionResponse.java、LocationResponse.java、CheckpointResponse.java、OfferingResponse.java、ExamRuleResponse.java、TravelTimeResponse.java|
|v2/common|V2ApiException.java、V2ErrorResponse.java、V2ExceptionHandler.java、V2JdbcValues.java|
|v2/security|V2Authorization.java|

新增測試：`backend/src/test/java/com/healthcheckassistant/v2/definition/` 的DefinitionApiTest.java、DefinitionQueryServiceTest.java、DefinitionRepositoryTest.java、TeacherFixture.java（測試助手）；`v2/common/V2JdbcValuesTest.java`。新增mock快照 `backend/src/test/resources/v2/teacher-draft.json`，包含152筆定義與合成19位ID，只讀入記憶體，沒有資料庫fixture DML。

唯一修改的既有程式庫檔案是 **測試** `backend/src/test/java/com/healthcheckassistant/patient/ApplicationSmokeTest.java`：OpenAPI總paths斷言8改16並註解（V1原8條path＋V2新增8條；method/path共19支）。原有V1各欄位、錯誤、method斷言保留。48個既有production Java、pom、application.yml、原測試其餘檔案、React、02A／02B／02C文件及SQL均未修改。

## SQL及資料安全

Repository只有SELECT，明列欄位；所有值用bind，包括VERSION_CODE、解析出的NUMBER規則ID及可選filter。動態組裝僅用私有固定predicate／ORDER BY片段，沒有拼接使用者值。HC_CHECKPOINT對HC_LOCATION用同RULESET_ID的LEFT JOIN，保留PET null位置；offering／rule定義JOIN均限制同版。列表及parent lookup不讀CLOB，詳情才讀RULES_TEXT。無NEXTVAL、DML、DDL、FOR UPDATE、Migration或啟動seed。

V2 scoped ControllerAdvice優先於既有global advice，只處理V2 handler異常，不改V1 message-only格式。500只回通用訊息，不回exception message／SQL／連線資訊；requestId由伺服器產生。所有這些GET及其handler錯誤回Cache-Control:no-store。這不是新增全域認證filter；未知路由／method等在進入V2 handler之前的MVC錯誤仍可能由既有全域機制回覆。

## 人工查詢方式與尚存限制

在**已由可信server/container建立principal及角色**的環境，以GET查詢：

```text
/api/v2/rulesets?status=DRAFT
/api/v2/rulesets/TCHR2026_608BA873D2379FB0B04A
/api/v2/rulesets/TCHR2026_608BA873D2379FB0B04A/checkpoints?locationKnown=false
/api/v2/rulesets/TCHR2026_608BA873D2379FB0B04A/exam-rules?strength=SOFT&examCode=MRI
```

讀取需V2_DEFINITION_READ；DRAFT／RETIRED／ARCHIVE需再加V2_DEFINITION_PREVIEW。這些是Servlet角色，並非請求query/header或本輪已建立的登入帳號。**目前預設embedded Spring Boot沒有身份供應器，普通curl／Swagger呼叫會401；先由人工核可可信登入／角色整合才能實際授權預覽。** 不提供測試密碼、假header、固定Bearer碼或permitAll捷徑。MockMvc測試以server request principal／roles模擬此邊界，不代表真登入已整合。

未進行真Oracle唯讀連線／SQL執行／效能／JDBC TSTZ driver實測；152筆正式庫狀態沿用使用者人工驗證，回應筆數測試來自固定mock快照，不能冒稱新API已查到正式庫。DRAFT可能被其他管理工具改動，跨SELECT預覽未有SCN一致快照承諾。無規則發布、場次、需求寫入、叫號、狀態更新、OR-Tools、React整合或ADAPTER切流；這些都不因本輪完成而啟動。
