# V1 結構、SQL 與後端依賴盤點

> Phase 02A Final：本文件仍僅是本機V1 DDL／程式的證據，未被老師新規則或文件修訂轉換成Oracle實測。六表／20欄盤點不變；V2最終新增22表與完整約束在[02](02-v2-schema-and-erd.md)、[07](07-final-design-validation.md)，遷移／回復在[03](03-migration-and-compatibility.md)。

## 1. 證據範圍

主要證據：根目錄及 database/ 下的 health_check_schema.sql、health_check_seed.sql；backend/src/main/java/com/healthcheckassistant/ 下全部五個 Repository、六個 Service、七個 Controller、common/exam、DTO；backend/pom.xml、application.yml；docs/API_CONTRACT.md、api-docs.json。

DDL 的根目錄與 database/ 副本 SHA-256 均為 `00B0F3B53DD931F80748325F9C6A6EEFBA065CDF50AC8AA7F9A28A6414B63BF5`；seed 兩份均為 `36F78CD3C1AE95CBBA9AA3359066B20880A80B7B3291002E25FD2654F708AC20`。兩組是相同副本，不能當作兩批資料重複匯入。

根目錄未偵測到 Git repository，無法用 git diff 證明異動。另以新增文件前後 SHA-256 彙總核對既有檔案，見 04。

## 2. 六表資料字典（依匯出 DDL）

NN = 不可 NULL；PK 自帶不可 NULL。未列 DEFAULT 的欄位無顯式預設值。BYTE 是 Oracle byte 語意，不能當成中文字數。

| 表（DDL 起始行） | 欄位 | 型別 | NULL / DEFAULT | 鍵與意義 |
| --- | --- | --- | --- | --- |
| PATIENT（67） | PATIENT_ID | VARCHAR2(20 BYTE) | NN | PK；病歷識別碼 |
| PATIENT | PATIENT_NAME | VARCHAR2(100 BYTE) | NN | 姓名 |
| CHECK_STATION（22） | STATION_ID | VARCHAR2(10 BYTE) | NN | PK |
| CHECK_STATION | STATION_NAME | VARCHAR2(100 BYTE) | NN | 站名 |
| EXAM_ITEM（36） | EXAM_ID | VARCHAR2(10 BYTE) | NN | PK |
| EXAM_ITEM | EXAM_NAME | VARCHAR2(100 BYTE) | NN | 檢查名稱 |
| EXAM_ITEM | STATION_ID | VARCHAR2(10 BYTE) | NN | FK → CHECK_STATION.STATION_ID |
| EXAM_ITEM | START_TIME | VARCHAR2(5 BYTE) | NN | 開始時刻字串 |
| EXAM_ITEM | END_TIME | VARCHAR2(5 BYTE) | NN | 結束時刻字串 |
| EXAM_PREREQUISITE（53） | EXAM_ID | VARCHAR2(10 BYTE) | NN | 複合 PK 第 1 欄；FK → EXAM_ITEM |
| EXAM_PREREQUISITE | REQUIRED_EXAM_ID | VARCHAR2(10 BYTE) | NN | 複合 PK 第 2 欄；FK → EXAM_ITEM |
| PATIENT_EXAM（81） | PATIENT_ID | VARCHAR2(20 BYTE) | NN | 複合 PK 第 1 欄；FK → PATIENT |
| PATIENT_EXAM | EXAM_ID | VARCHAR2(10 BYTE) | NN | 複合 PK 第 2 欄；FK → EXAM_ITEM |
| PATIENT_EXAM | STATUS | VARCHAR2(20 BYTE) | NN；DEFAULT 'PENDING' | 僅 PENDING / COMPLETED |
| PATIENT_EXAM | COMPLETED_AT | TIMESTAMP(6) | 可 NULL | 無時區完成時間 |
| CHECK_CONFIRMATION（8） | CODE1 | VARCHAR2(100 BYTE) | NN | PK；UUID 由 Service 產生，DB 無 UUID 預設 |
| CHECK_CONFIRMATION | PATIENT_ID | VARCHAR2(20 BYTE) | NN | 複合 FK 第 1 欄 |
| CHECK_CONFIRMATION | EXAM_ID | VARCHAR2(10 BYTE) | NN | 複合 FK 第 2 欄 |
| CHECK_CONFIRMATION | CREATED_AT | TIMESTAMP(6) | NN；DEFAULT SYSTIMESTAMP | 寫入無時區欄位 |
| CHECK_CONFIRMATION | USED_AT | TIMESTAMP(6) | 可 NULL | 使用時間，沒有期限或撤銷欄位 |

六表合計 20 個欄位。PATIENT_EXAM 的 PK 無場次或日期，因此無法表示同一人跨場次重複同一檢查。

### 2.1 PK、FK 與約束

| 類型 | 名稱／對象 | 規則 |
| --- | --- | --- |
| PK | PATIENT、CHECK_STATION、EXAM_ITEM、CHECK_CONFIRMATION | 分別 PATIENT_ID、STATION_ID、EXAM_ID、CODE1；DDL 未指定約束名稱，實際 SYS_* 名稱未知 |
| PK | PK_PATIENT_EXAM | (PATIENT_ID, EXAM_ID) |
| PK | PK_EXAM_PREREQUISITE | (EXAM_ID, REQUIRED_EXAM_ID) |
| FK | FK_EXAM_STATION | EXAM_ITEM.STATION_ID → CHECK_STATION.STATION_ID |
| FK | FK_PE_PATIENT | PATIENT_EXAM.PATIENT_ID → PATIENT.PATIENT_ID |
| FK | FK_PE_EXAM | PATIENT_EXAM.EXAM_ID → EXAM_ITEM.EXAM_ID |
| FK | FK_CONFIRM_PATIENT_EXAM | CHECK_CONFIRMATION.(PATIENT_ID, EXAM_ID) → PATIENT_EXAM 同欄 |
| FK | FK_PREREQ_EXAM | EXAM_PREREQUISITE.EXAM_ID → EXAM_ITEM.EXAM_ID |
| FK | FK_PREREQ_REQUIRED_EXAM | EXAM_PREREQUISITE.REQUIRED_EXAM_ID → EXAM_ITEM.EXAM_ID |
| CHECK | CK_PREREQ_NOT_SELF | EXAM_ID <> REQUIRED_EXAM_ID；不防間接循環 |
| CHECK | CK_PE_STATUS | STATUS IN ('PENDING', 'COMPLETED') |
| CHECK | CK_PE_COMPLETED_AT | PENDING 必須 COMPLETED_AT IS NULL；COMPLETED 必須非 NULL |

共 6 PK、6 FK、3 個具名 CHECK；其餘為上表 NN。約束在 DDL 均 ENABLE；沒有 ON DELETE CASCADE，沒有另外宣告的業務 UNIQUE。未見時刻格式／先後、USED_AT ≥ CREATED_AT、同人同站唯一的 DB 約束。不能僅憑匯出檔推定正式庫目前 constraint 的 VALIDATED 狀態。

### 2.2 索引與其他資料庫物件

顯式 CREATE UNIQUE INDEX 只有 PK_PATIENT_EXAM(PATIENT_ID, EXAM_ID) 與 PK_EXAM_PREREQUISITE(EXAM_ID, REQUIRED_EXAM_ID)。另外四個單欄 PK 的 USING INDEX 由 Oracle 建立／使用 PK 支援索引，檔案未提供實際索引名稱。未見其他一般索引、函數索引、sequence、identity、trigger、view、package 或排程工作；不能推論正式庫也不存在。

PK_PATIENT_EXAM 可支援以 PATIENT_ID 開頭的查詢，PK_EXAM_PREREQUISITE 可支援以 EXAM_ID 開頭的查詢。EXAM_ITEM(STATION_ID)、PATIENT_EXAM(EXAM_ID)、EXAM_PREREQUISITE(REQUIRED_EXAM_ID)、CHECK_CONFIRMATION(PATIENT_ID, EXAM_ID) 未在檔案宣告對應前導索引；未使用確認碼查詢可能另需 (PATIENT_ID, EXAM_ID, USED_AT)。後續依真庫既有索引、資料量與執行計畫決定，不直接建立重複索引。

所有表使用 USERS tablespace；匯出含 STORAGE／SEGMENT／PCTFREE 等環境參數，不應原封當作 V2 可攜式 Migration。

## 3. 後端資料依賴

Spring Boot 3.5.9、Java 17、spring-boot-starter-jdbc、ojdbc11。正式存取使用 JdbcTemplate，沒有 JPA Entity／Spring Data Repository；pom 未見 Flyway／Liquibase。application.yml 的 spring.sql.init.mode=never，不會自動載入 schema／seed。

以下路徑以 backend/src/main/java/com/healthcheckassistant/ 為基準；R/W/D 為讀／寫／刪除。SQL 使用的所有資料欄位涵蓋上述 20 欄；查詢別名如 TOTAL_COUNT、ACTIVE_CONFIRMATION_COUNT 不是實體欄位。

| 檔案／方法 | 表、欄位與存取 | Service 及隱含契約 |
| --- | --- | --- |
| patient/PatientRepository.java：findPatientById、findExamsByPatientId | R PATIENT 全欄；PATIENT_EXAM 全欄；EXAM_ITEM 全欄；CHECK_STATION 全欄 | PatientService 依 COMPLETED 計數；NextExamService 共用，無場次過濾 |
| common/exam/ExamPrerequisiteQueries.java：findIncompleteIds | R EXAM_PREREQUISITE 全欄；PATIENT_EXAM 的 PATIENT_ID、EXAM_ID、STATUS | PatientRepository、Ws1Repository 共用 NOT EXISTS；缺少安排也視為前置未完成，所有前置必須完成 |
| ws1/Ws1Repository.java：patientExists、stationExists、findPatientExamAtStation、findPendingExams | R PATIENT.PATIENT_ID、CHECK_STATION.STATION_ID、PATIENT_EXAM 的 PATIENT_ID/EXAM_ID/STATUS、EXAM_ITEM 全欄 | Ws1Service 以 patientId＋stationId 找唯一安排；同站多筆回 500；先狀態／時段再前置 |
| ws1/Ws1Repository.java：insertConfirmation | W CHECK_CONFIRMATION 全欄（CREATED_AT=SYSTIMESTAMP，USED_AT=NULL） | Ws1Service @Transactional；UUID；可有多張未使用碼，不改 PATIENT_EXAM |
| ws2/Ws2Repository.java：findConfirmation、findPatientExam | R CHECK_CONFIRMATION 全欄；PATIENT_EXAM 全欄 | Ws2Service 不重新檢查時段／前置／站點，也無到期判斷 |
| ws2/Ws2Repository.java：markConfirmationUsed、completeExam | W CHECK_CONFIRMATION.USED_AT；PATIENT_EXAM.STATUS/COMPLETED_AT；條件使用 CODE1、USED_AT、PATIENT_ID、EXAM_ID、STATUS | 同交易先 claim unused，再 complete pending；任一更新未成功則回滾，不能用非原子雙寫取代 |
| admin/AdminRepository.java：findAllProgress | R PATIENT 全欄；PATIENT_EXAM 的 PATIENT_ID/EXAM_ID/STATUS | AdminService 全人員 LEFT JOIN 聚合，0 安排仍 0/0；排序 PATIENT_ID，沒有日期限制 |
| admin/PatientManagementRepository.java：findAll、findById、lockPatient、insert、updateName、deleteUnreferenced | R/W/D PATIENT 全欄；刪除前 R PATIENT_EXAM.PATIENT_ID、CHECK_CONFIRMATION.PATIENT_ID | PatientManagementService：姓名與安排同交易；LENGTHB(?) FROM DUAL 做 byte 限制；已被關聯者不能刪除 |
| 同上：lockAssignments、findAssignedExams、findExamOptions、findPrerequisites | R PATIENT_EXAM/EXAM_ITEM/CHECK_STATION/EXAM_PREREQUISITE 全欄；CHECK_CONFIRMATION.PATIENT_ID/EXAM_ID/USED_AT | 先鎖 PATIENT 再鎖 PATIENT_EXAM；有任意歷史碼或已完成不可移除 |
| 同上：insertAssignment、removePendingAssignment | W/D PATIENT_EXAM 全欄；移除前 R CHECK_CONFIRMATION.PATIENT_ID/EXAM_ID | 僅 PENDING 且完全沒有碼者可移除；Service 防同站多項、前置缺漏與循環 |

共用 ExamEligibility.java 以嚴格 HH:mm 解析 V1 START_TIME/END_TIME，開始與結束邊界包含在允許範圍內；當下仍保留秒／奈秒。TimeConfiguration.java 使用 Asia/Taipei Clock；資料庫 SYSTIMESTAMP 寫入無時區 TIMESTAMP，DB/session 時區是否一致尚未核實。ExamStatus enum 只接受兩個舊狀態，不能直接往舊表加入 QUEUED／IN_PROGRESS。

## 4. API 依賴與相容底線

| method/path | Controller → Service | 依賴／不可悄悄改變的行為 |
| --- | --- | --- |
| GET /api/patients/{patientId}/exams | PatientController → PatientService | 病人資料、進度與 Exam[]；examId、examName、stationId、stationName、startTime、endTime、status、completedAt |
| GET /api/patients/{patientId}/next | NextExamController → NextExamService | 依 EXAM_ID 升冪挑首個可做項目；不寫入；nextExam 可 null |
| POST /api/ws1/check | Ws1Controller → Ws1Service | request 僅 patientId/stationId；業務拒絕 HTTP 200、allowed=false、code1=null |
| POST /api/ws2/complete | Ws2Controller → Ws2Service | request code1；成功 success/message；無效 404、已用／已完成 409 |
| GET /api/admin/progress | AdminController → AdminService | 僅四欄 patientId/patientName/completedCount/totalCount；病歷號排序 |
| GET /api/admin/patients | PatientManagementController → PatientManagementService | 身分清單，病歷號排序 |
| GET /api/admin/patients/{patientId} | 同上 | PatientDetail 與含 removable/removalBlockReason 的安排 |
| POST /api/admin/patients | 同上 | 201＋Location；patientId/patientName/examIds；建立後不可改 patientId |
| PUT /api/admin/patients/{patientId} | 同上 | 200；examIds 省略／null 保留安排，[] 要求清空並接受保護檢查；未知欄位 400 |
| DELETE /api/admin/patients/{patientId} | 同上 | 有任意安排／碼拒刪 409，無此人 404；不 cascade |
| GET /api/admin/exams | ExamCatalogController → PatientManagementService | ExamCatalogItem[]，包含 requiredExamIds 與唯一 legacy stationId |

共 11 個 method/path，7 個 Controller、6 個 Service、5 個 Repository。錯誤沿用 {message}，一般 DB 失敗回 generic 500。V1 未提供 visitId、sessionId、checkpoint 選項、執行開始時間、空腹或行走資訊。Web／Android 已依這些識別與 DTO 運作，DB 正規化不能自動保證 API 相容。

## 5. 既有 SQL 與測試注意

seed 是 INSERT＋最後 COMMIT：CHECK_STATION 5 列、EXAM_ITEM 5 列、PATIENT 2 列、PATIENT_EXAM 8 列、EXAM_PREREQUISITE 4 列、CHECK_CONFIRMATION 0 列；這是檔案列數，並非正式資料庫 COUNT。E005 的四個前置是 V1 測試設定，不能推導老師規則。seed 非冪等，重跑會遇 PK 衝突；DDL 含 CREATE/ALTER/INDEX，也非升級 Migration。

seed 的中文以 UTF-8 讀取顯示替代字元，原編碼尚未確認。必須保留原位元組，先核實編碼與字元集再轉換；不能憑讀取結果重寫姓名或項目名。

既有 Oracle opt-in 測試包含 PatientManagementOracleIT、PatientArrangementOracleIT、Ws2OracleSmokeIT；前兩者含 INSERT/UPDATE/DELETE 或真 HTTP 寫入，TransactionTest 也有交易流程。Phase 02A 全部不執行，亦不產生新 api-docs.json。既有 surefire 報告只作歷史背景，不構成本次通過證據。

正式庫尚待後續只讀核實：版本／字元集／時區、USER_TAB_COLUMNS、USER_CONSTRAINTS/USER_CONS_COLUMNS、USER_INDEXES/USER_IND_COLUMNS、USER_TRIGGERS、USER_SEQUENCES、USER_VIEWS、實際 row count 與不合法值。這些只是將來的查核項目，本階段未呼叫 Oracle。
