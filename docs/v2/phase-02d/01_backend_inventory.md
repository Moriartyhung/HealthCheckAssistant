# Phase 02D-1：Spring Boot 後端現況盤點

盤點日期：2026-10-18。專案根目錄 `D:\HealthCheckAssistant_V1_Latest`。本輪只讀取程式與 SQL、撰寫文件，未啟動服務、執行 Maven／測試、呼叫 API 或連線 Oracle。

使用者已人工確認 Phase 02B 建表完成，Phase 02C 匯入並驗證 152 筆；此為本階段現況基準，不能沿用 02A／02B 歷史文件的「尚未部署」作為現在結論。本輪未自行重新查庫。規則版本 `TCHR2026_608BA873D2379FB0B04A`，仍為 DRAFT。

## 1. 專案與啟動

|項目|實際檔案與內容|
|---|---|
|建置|`backend/pom.xml`，Maven，Spring Boot 3.5.9，Java release 17，artifact health-check-assistant 0.0.1|
|依賴|Web、JDBC、Validation、runtime ojdbc11、springdoc 2.8.14、starter-test；沒有 JPA、Spring Security、Flyway、Liquibase、OR-Tools|
|入口|`backend/src/main/java/com/healthcheckassistant/HealthCheckAssistantApplication.java`，SpringBootApplication/main|
|設定|`backend/src/main/resources/application.yml`；唯一已找到的 application 設定檔，未有 V2 專用 profile|
|Wrapper|`backend/mvnw.cmd`／`mvnw`、`.mvn/wrapper/maven-wrapper.properties`，Wrapper 3.3.4、Maven distribution 3.9.11|
|HTTP|SERVER_PORT 預設 8080；Swagger `/swagger-ui/index.html`、OpenAPI `/v3/api-docs`；這些基礎路徑不計入業務 API|
|前端|`frontend/` React；`frontend/vite.config.ts` 將 `/api` proxy 至 localhost:8080，development port 5173。另有 mobile-app 兩個 Android 客戶端|

啟動方式依 backend/README：在 backend 工作目錄設定 DB_URL、DB_USERNAME、DB_PASSWORD，再執行 `.\mvnw.cmd spring-boot:run`，或 package 後啟動 JAR。本輪不執行。密碼只由執行環境安全注入，不抄入文件／命令列／回應；`.env.example` 不會由 Spring Boot 自動載入。

Datasource URL 預設 `jdbc:oracle:thin:@localhost:1521:orcl`（SID 寫法），username 預設 HEALTH_CHECK，driver oracle.jdbc.OracleDriver，Hikari connection-timeout=5000ms；DB_PASSWORD 無預設。不得自行改為 service-name URL。`spring.sql.init.mode=never` 不會自動建表／seed。Jackson 不輸出時間陣列；server error 不暴露 message／stacktrace／binding-errors。`TimeConfiguration.clock()` 使用 Asia/Taipei。

## 2. 套件與類別（完整 production Java 清單）

共 **48 個 Java 檔**：7 Controller、6 Service、5 Repository，其餘為設定、DTO／record、enum、例外及共用函式。基準路徑均為 `backend/src/main/java/com/healthcheckassistant/`；不是 Spring Data DAO，也沒有 Entity 掃描／ORM。

|套件|Controller → Service → Repository|資料型別／共用類別|
|---|---|---|
|根／config|HealthCheckAssistantApplication；TimeConfiguration|Clock bean|
|patient|PatientController → PatientService → PatientRepository|PatientBasicData；dto.ExamResponse、ExamStatus、PatientProgressResponse|
|next|NextExamController → NextExamService → **共用 PatientRepository**|dto.NextExamResponse；沒有 NextExamRepository|
|ws1|Ws1Controller → Ws1Service → Ws1Repository|PatientExamAtStation；dto.Ws1CheckRequest、Ws1CheckResponse、RemainingExamResponse|
|ws2|Ws2Controller → Ws2Service → Ws2Repository|ConfirmationData、PatientExamCompletionData；dto.Ws2CompleteRequest、Ws2CompleteResponse|
|admin 進度|AdminController → AdminService → AdminRepository|dto.AdminProgressResponse|
|admin 管理／目錄|PatientManagementController、ExamCatalogController → PatientManagementService → PatientManagementRepository|dto.CreatePatientRequest、UpdatePatientRequest、PatientDetailResponse、ManagedPatientExam、ExamCatalogItem、PatientDeleteResponse；Repository 內部 record Prerequisite|
|common/error|GlobalExceptionHandler|ApiErrorResponse、NotFoundException、ConflictException、InvalidPatientDataException|
|common/exam|ExamEligibility、ExamPrerequisiteQueries|WS1／Next 共用時段、前置查詢|
|common/json|RequestStringDeserializer|拒絕把數字／boolean 等 JSON 值強制轉為識別碼字串|

## 3. 現有 REST 契約：11 個 method＋path

|#|Method／path|用途、request|成功回應|
|---|---|---|---|
|1|GET `/api/patients/{patientId}/exams`|病人已安排項目與進度|200 PatientProgressResponse|
|2|GET `/api/patients/{patientId}/next`|時段／前置允許的最小 EXAM_ID；不是最佳化排程|200 `{nextExam: ExamResponse或null,message}`|
|3|POST `/api/ws1/check`|`{patientId,stationId}`|200 Ws1CheckResponse，含正常業務拒絕|
|4|POST `/api/ws2/complete`|`{code1}`|200 `{success:true,message:"檢查完成狀態已更新"}`|
|5|GET `/api/admin/progress`|所有病人完成數／總數|200 AdminProgressResponse[]|
|6|GET `/api/admin/patients`|病人列表，PATIENT_ID 升冪|200 PatientBasicData[]|
|7|GET `/api/admin/patients/{patientId}`|單一病人及安排、移除限制|200 PatientDetailResponse|
|8|POST `/api/admin/patients`|`{patientId,patientName,examIds?}`|201 PatientDetailResponse＋Location header|
|9|PUT `/api/admin/patients/{patientId}`|`{patientName,examIds?}`；examIds omitted/null 保留，[] 要求清空|200 PatientDetailResponse|
|10|DELETE `/api/admin/patients/{patientId}`|只刪無關聯病人|200 `{message:"受檢者已刪除"}`|
|11|GET `/api/admin/exams`|V1 五項目目錄及直接前置，不是 V2 28 類|200 ExamCatalogItem[]|

回傳形狀依 Java records，不以 README 的舊階段「5 main APIs」為總數：

- PatientProgressResponse：patientId、patientName、completedCount、totalCount、exams[]。ExamResponse：examId、examName、stationId、stationName、startTime、endTime、status、completedAt；status 只有 PENDING／COMPLETED。Next 回同一 ExamResponse。
- WS1：allowed、message、remainingExams[{examId,examName}]、code1；allowed=true 另有 examId／examName。拒絕時 examId／examName **省略**，code1 明確 null；正常拒絕保持 HTTP 200，不改成 409。
- AdminProgressResponse：patientId、patientName、completedCount、totalCount。PatientDetailResponse：patientId、patientName、exams[]；ManagedPatientExam 為 ExamResponse 的八欄再加 removable、removalBlockReason。ExamCatalogItem：examId、examName、stationId、stationName、startTime、endTime、requiredExamIds[]。
- V1 時間：startTime／endTime 為 HH:mm，completedAt 為 Oracle 無時區 TIMESTAMP 對應 LocalDateTime／ISO local 字串或 null，不補 Z。所有既有集合以程式指定鍵升冪，不自行改排序。

GlobalExceptionHandler 統一 `{message}`：不存在404、衝突409、參數400、非預期500；不支援方法405。WS1 無效 body400「請提供受檢者與站點代碼」，WS2 為「請提供 code1」；admin/patients body 有專用訊息。V2 不可直接套用這個 URI 分支，否則新 API 可能回錯 WS1 訊息。V1 patientId 20、stationId／examId 10、code1 100 的註解長度與原資料庫 BYTE 限制不同；管理服務另用 Oracle LENGTHB 檢核姓名100bytes／病歷號20bytes。

## 4. JDBC 依賴與寫入責任

SQL 在 Repository／ExamPrerequisiteQueries，全部 JdbcTemplate bind parameter；沒有 V2 HC_* 查詢或寫入。六表20實體欄位與 PK／FK 詳見 02A/01；下面列目前使用欄位，查詢別名不當成實體欄位。

|存取者|唯讀來源|寫入|
|---|---|---|
|PatientRepository（Patient／Next）|PATIENT(PATIENT_ID,PATIENT_NAME)；PATIENT_EXAM(PATIENT_ID,EXAM_ID,STATUS,COMPLETED_AT)；EXAM_ITEM(EXAM_ID,EXAM_NAME,STATION_ID,START_TIME,END_TIME)；CHECK_STATION(STATION_ID,STATION_NAME)|無|
|ExamPrerequisiteQueries（Patient／WS1）|EXAM_PREREQUISITE(EXAM_ID,REQUIRED_EXAM_ID)；PATIENT_EXAM(PATIENT_ID,EXAM_ID,STATUS)|無|
|Ws1Repository|PATIENT、CHECK_STATION existence；PATIENT_EXAM、EXAM_ITEM；共用前置查詢|INSERT CHECK_CONFIRMATION(CODE1,PATIENT_ID,EXAM_ID,CREATED_AT,USED_AT)|
|Ws2Repository|CHECK_CONFIRMATION 全五欄；PATIENT_EXAM 狀態及完成時間|條件 UPDATE CHECK_CONFIRMATION.USED_AT；PATIENT_EXAM.STATUS／COMPLETED_AT|
|AdminRepository|PATIENT LEFT JOIN PATIENT_EXAM，COUNT/SUM aliases|無|
|PatientManagementRepository|上述六表均讀；DUAL LENGTHB；SELECT FOR UPDATE 病人／安排|PATIENT 新增／姓名更新／條件刪除；PATIENT_EXAM 新增／合法 pending 刪除|

管理 create/update 同一交易，檢查合法項目、同人同站僅一項、前置齊全與無循環；完成或有任何 confirmation 的安排不能移除。刪人 SQL 原本只檢查 V1 兩張關聯表，但 DataIntegrityViolationException 已轉409；V2 HC_VISIT 的 FK 會增加阻刪情況，不能宣稱刪除語意完全相同。

## 5. WS1／WS2 精確流程與限制

WS1 的 @Transactional check：病人存在 → 站存在 → 同人同站安排（多項視500設定錯誤）→ 尚未完成 → 含兩端邊界的本地時段 → 所有前置完成（缺安排也不滿足）→ INSERT UUID code1。發碼時間 Oracle SYSTIMESTAMP，不改 PATIENT_EXAM，也不是實際開始。相同人／項目可有多個 unused code1，未有期限。

WS2 的 @Transactional complete：讀碼 → 已用先409 → 讀病人項目 → 已完成409 → `USED_AT IS NULL` 條件 claim → `STATUS='PENDING'` 條件完成。兩次影響列數必為1；競爭失敗或 SQL 錯誤拋例外，回滾 token claim。它不重驗時段、前置、站點；不能拿 UUID 或 request 的 stationId 當 V2 可信站授權。

WS1／Next 共用 Clock、ExamEligibility、ExamPrerequisiteQueries；WS2 不依賴 WS1Service，但依賴 WS1 已持久化碼及 V1 FK。這些路徑都不讀 HC_COMPAT_SCOPE，無法只靠新增 scope 設為 ADAPTER 就防雙寫。原本條件更新測試也不等於 Oracle 真實鎖競爭實證。

## 6. 測試架構與執行方式（本輪未執行）

`backend/src/test/java/com/healthcheckassistant/` 有23個測試類別，20個 *Test、3個 *IT。普通測試涵蓋 patient 三層、next service/controller、ws1/ws2 三層與交易、admin 三層、PatientManagementRepositoryTest、PatientManagementApiTest、PatientArrangementApiTest、ApplicationSmokeTest。

JUnit Jupiter／Mockito／AssertJ；Controller 用 WebMvcTest 或 MockMvc；Repository mock JdbcTemplate／ResultSet；部分 SpringBootTest 用 MockitoBean 替換 Repository 或 PlatformTransactionManager。fixed Clock 驗時段兩端與秒級超時。transaction tests 驗 Spring proxy 的 commit/rollback 呼叫，**不是 Oracle 提交或鎖測試**。ApplicationSmokeTest 驗 Swagger／OpenAPI、driver class、Clock及404/405，沒有證明 DB 連通。

|測試套件|實際類別|
|---|---|
|patient（4）|PatientControllerTest、PatientServiceTest、PatientRepositoryTest、ApplicationSmokeTest|
|next（2）|NextExamControllerTest、NextExamServiceTest|
|ws1（4）|Ws1ControllerTest、Ws1ServiceTest、Ws1RepositoryTest、Ws1TransactionTest|
|ws2（5）|Ws2ControllerTest、Ws2ServiceTest、Ws2RepositoryTest、Ws2TransactionTest、Ws2OracleSmokeIT|
|admin（8）|AdminControllerTest、AdminServiceTest、AdminRepositoryTest、PatientManagementRepositoryTest、PatientManagementApiTest、PatientArrangementApiTest、PatientManagementOracleIT、PatientArrangementOracleIT|

原有執行方式：在 backend 用 `.\mvnw.cmd test`、`.\mvnw.cmd clean package`；pom 未設定 Failsafe 或 IT profile，*IT 不屬一般 test 預設命名匹配。這些命令是後續驗收說明，本輪均不執行，不引用 README 不同歷史階段的測試通過數作新證據。

|手動 Oracle 測試類別|實際副作用|
|---|---|
|Ws2OracleSmokeIT|明確 `-Dtest=Ws2OracleSmokeIT`；可能消耗最新合法 unused token 並永久完成真實檢查，沒有自動還原|
|PatientManagementOracleIT|DB_PASSWORD opt-in；真實新增／更新／刪除專屬測試病人，測試交易回滾|
|PatientArrangementOracleIT|DB_PASSWORD opt-in；含真實 HTTP 交易失敗注入與 finally DELETE 專屬測試列，即使其他部分回滾仍有 DML|

本輪禁止新增測試資料／連線，故三者都不可執行。未來測試需另外核准目標與副作用，不能只因名稱含 smoke 或 rollback 就拿正式庫執行。

## 7. 安全與現況結論

production 程式／pom 未發現 SecurityFilterChain、認證 Filter／Interceptor、角色／可信站授權或 CORS 設定；admin 路徑不是權限保證。React 開發 proxy 也不是授權機制。全域例外可避免直接回傳 SQL 細節，但新增敏感場次／病人 API 前仍需主體授權、站點授權與稽核。

V1 仍是原有業務真相；已匯入的七張 V2 定義表尚未被程式使用。建議先加版本隔離的唯讀目錄 API，再建 G01～G06 守衛與受控寫入，最後才另行規劃 adapter 切流。詳見同目錄02～05文件。
