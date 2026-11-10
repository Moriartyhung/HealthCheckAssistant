# 正式資料流前置條件與缺口稽核

日期：2026-11-10（Asia/Taipei）。
盤點專案：`D:\HealthCheckAssistant_Git_Integration`。
基底：`feature/v2-phase02f4c-demand-import`，HEAD `933b2774bce1a234fae93f141e5122cda5d6fb03`（已唯讀核對）。

本文件只盤點版本庫 Schema、02F 文件14～20／22及現有 Java。production SQL 代表交付定義，不代表本輪已驗證真庫部署、資料、帳號或權限。沒有連線 Oracle、網路查詢、執行 SQL／測試、改 Java／前端／原型、啟用 HTTP／writer／正式身分，沒有 Git mutation。以下新增表、欄位、constraint、package、角色、流程均為**提案**，不是已部署功能，也不是核定紀錄。

## 1. 結論與目前可用邊界

**目前可以離線驗證個人需求並取得純 RegistrationPlan，尚不能把這條路徑稱為正式受檢者登記或可追溯 Visit／Task 寫入流程。** 缺口分為四組：

| 組別 | 已實作 | 尚未實作／需決策 |
|---|---|---|
| A：個人來源 | F4C 嚴格 JSON／CSV、可信 Evidence 注入、immutable Catalog、hash、純 revision guard、外部 approval／revocation port、source adapter 與規劃前後重驗 | 正式 PATIENT 查核與匿名ID mapping provider；來源 registry 持久化、核定／撤銷 actor與證據；跨交易的來源有效性與逐項 provenance |
| B：Plan→Visit／Task | F4A 純 Plan、字串版本、requestKey、輸入／政策／來源驗證；Schema已有 VI／TA natural keys及版本欄位 | command journal、需求 revision／item、正式 write grant、CAS與全回滾 writer、重送回放、重訪／更正／取消政策 |
| C：V1／V2 writer | Schema定義 HC_COMPAT_SCOPE 與 FK／CHECK；V1原交易仍存在 | V1沒有 CS hook；缺 ADVANCED CS模式、所有入口一致鎖序、DB principal／grant／credential隔離及舊writer停用證據 |
| D：正式 identity／scope | F3本機 synthetic READ pair、每次重讀與回覆前重驗；production／混合profile deny | 正式patient／staff／admin身份provider、subject對PATIENT mapping、場次／病人 pair授權、DB撤權排序；方案未核定 |

證據：`docs/v2/phase-02f/18_registration_planner_implementation.md:7`、`:33`、`:47`、`:97`；`22_patient_demand_import_implementation.md`第1、4、5、7節；下文逐項引用實際程式與 SQL。

政策優先序：14／17是較早設計，不能將其 DRAFT預登記、server補首末、MRI UNKNOWN建議當現行行為。18文件第7～11行及現行F4A採 APPROVED Ruleset、LIVE／OPEN Session，DRAFT拒絕，首末無auto-fill，variant依可信policy且未確認阻擋。F4C再收斂為 Visit occurrence字面1及releaseAt／dueAt／mobilityProfile全部null（`backend/src/main/java/com/healthcheckassistant/v2/registration/CatalogRegistrationPlanner.java:18` 起）。不因下一階段DTO增加欄位而改此政策。

## 2. 可核對的既有 Schema

以下路徑基於 `docs/v2/phase-02b/production/`。

| 物件 | 實際欄位／constraint與行號 | 能保證及不能保證 |
|---|---|---|
| 共用PATIENT | `health_check_schema.sql:67`：PATIENT_ID VARCHAR2(20 BYTE)、PATIENT_NAME；`:145` PATIENT_ID PK | 代表主檔鍵，不是登入憑證，不包含正式帳號或外部ID mapping |
| V1 PE | `health_check_schema.sql:81`、`:176`：PATIENT_ID／EXAM_ID／STATUS／COMPLETED_AT；PK_PATIENT_EXAM(patient,exam)、CK_PE_STATUS PENDING／COMPLETED | 無Session、Visit／Task occurrence、來源revision、required或variant；不能由歷史安排還原當次醫療需求 |
| HC_SESSION | `V2000_001_tables.sql:140`～154：SESSION_ID、RULESET_ID、STATE_REV NUMBER(19,0)、ROW_VERSION NUMBER(19,0)等 | 版本欄存在不等於已有Visit command CAS |
| HC_VISIT（VI） | `V2000_001_tables.sql:202`～218：VISIT_ID／SESSION_ID／RULESET_ID NUMBER19、PATIENT_ID VARCHAR2(20 BYTE)、OCCURRENCE_NO NUMBER10、FLOW_MODE／STATUS、ARRIVAL_SEQ、CHECKED_IN_AT、RELEASE_AT／DUE_AT、MOBILITY_PROFILE、audit／ROW_VERSION | 沒有demandSourceRef、demand revision、create requestKey、source approval generation |
| HC_VISIT_EXAM（TA） | 同檔`:221`～238：TASK_ID／VISIT_ID／SESSION_ID／RULESET_ID／EXAM_DEF_ID NUMBER19、OCCURRENCE_NO NUMBER10、VARIANT_CODE、REQUIRED CHAR(1)、STATUS、EARLIEST_START_AT／LATEST_END_AT／COMPLETED_AT、SOURCE_KIND、audit／ROW_VERSION | SOURCE_KIND僅資料種類，不是個人需求來源；沒有manifest entry、來源行號／hash或核定證據 |
| VI／TA唯一鍵 | `V2000_002_keys.sql:60`～69：U_VI_01(session,patient,occurrence)、U_VI_02(visit,ruleset)、U_VI_03(visit,patient)、U_VI_04(visit,session,ruleset)；U_TA_01(visit,examDef,occurrence)、U_TA_02(task,visit,session,ruleset,examDef)、U_TA_03(task,visit) | 防重複列／支援複合FK，不保證request payload一致、回放結果、一人跨場僅一active Visit或同一來源不被重複消耗 |
| VI／TA外鍵 | `V2000_004_foreign_keys.sql:58`～65：F_VI_01(session,ruleset)→SE；F_VI_02(patient)→PATIENT；F_TA_01(visit,session,ruleset)→VI；F_TA_02(ruleset,examDef)→ED | 保同版與父子，不能驗source核定、read／write grant或臨床來源 |
| 現有事件冪等鍵 | `V2000_002_keys.sql:76`～84：U_EE_01(requestKey,task,eventType)、U_VE_01(requestKey,visit,eventType) | 依賴既有task／visit，不能當CreateVisit前的命令journal |
| CS | `V2000_001_tables.sql:347`～356：PATIENT_ID、nullable VISIT_ID、MODE、GENERATION、SWITCHED_AT、audit／ROW_VERSION；`V2000_002_keys.sql:93`起PK_CS(patient)、U_CS_01(visit) | patient級單列，非(session,patient)；同人跨場owner需整體協調 |
| CS CHECK／FK | `V2000_003_checks.sql:994`～1001：C_CS_04只LEGACY／ADAPTER／FROZEN；C_CS_05：ADAPTER需Visit且generation>0，FROZEN需Visit；`V2000_004_foreign_keys.sql:102`～105 F_CS_01→PATIENT、F_CS_02(visit,patient)→VI | 沒有ADVANCED模式；不能用無Visit的FROZEN佔位，也不能將FROZEN解釋成允許V2繼續寫 |
| legacy maps | `V2000_001_tables.sql:318`～344：EM含RS／legacyExam／examDef／offering／batch／SOURCE_ROW_HASH；PM含legacyPatient／legacyExam／SOURCE_GENERATION／task／visit／IS_CURRENT／ENDED_AT／batch／hash／ROW_VERSION | EM／PM不是外部匿名ID→PATIENT mapping，也不是來源approval表 |
| map唯一／一致性 | `V2000_002_keys.sql:86`～91：U_EM_01(RS,legacyExam)、U_PM_01(legacyPatient,legacyExam,sourceGeneration)、U_PM_02(task)；`V2000_005_indexes.sql:46`～48 X_PM_CURRENT對IS_CURRENT=Y之(patient,exam)唯一；`V2000_004_foreign_keys.sql:96`～101保PM同patient Visit及同Visit Task | 可防legacy重複映射，但無法補出個人需求required／variant或來源核定 |

VI狀態／mode與TA狀態／SOURCE_KIND限制見`V2000_003_checks.sql:818`～864。TA SOURCE_KIND允許LIVE／LEGACY_IMPORT（C_TA_11），不能任填DEMAND_MANIFEST。VE EVENT_TYPE只有ARRIVED／LOCATION_OBSERVED／FASTING_STARTED／FOOD_INTAKE／FASTING_REPORTED／SCOPE_CHANGED，且SCOPE_CHANGED前後MODE同樣只三種（同檔`:965`～985）；不能偽造VISIT_CREATED／TASK_ADDED或ADVANCED事件來儲存新來源。

## 3. A：PATIENT、個人需求及來源生命週期

### 3.1 F4C已做到什麼

`backend/src/main/java/com/healthcheckassistant/v2/registration/DemandImportModel.java:6`～19保存Manifest、Entry、Location及Catalog：manifest/revision/supersedesRevision、session／RS／version／RS rowVersion、policyRef／sourceDocumentRef／CSV hash；Entry保patient／Visit occurrence、requirements、entry hash及原列record／實體行範圍／raw hash。Evidence由可信Java呼叫者提供主檔ID集合與patientMasterVerified，不來自CSV。

`DemandCatalogRevisionGuard.java:8`～36只比較INITIAL／REPLAY／NEXT_REVISION／REJECTED；未知history拒絕，同版不同catalogHash衝突，新版須明確指前版。它沒有發布、DB unique constraint或並行更新功能。

`DemandCatalogAccess.java:9`～14只有外部port：View(catalog,status,generation,approvedCatalogHash)，status包含VALIDATED／APPROVED／REVOKED／SUPERSEDED，預設unavailable。這不是已可操作的核定系統。CSV／dryRun成功不等於APPROVED。

`CatalogDemandSource.java:39`～69按精確manifest/revision查View、驗核定與generation、Evidence、主檔、context、raw／policy／catalog hashes；`:76`～104重驗entry、精確patient／場次／版本及occurrence1，再重讀Evidence與View；`:110`～112拒絕撤銷／取代／未核定。
`CatalogRegistrationPlanner.java:29`～35規劃前後inspect，generation或Evidence變化則丟棄Plan。這些是離線呼叫時的保護，不是來源撤銷和Oracle command之間的交易鎖。

### 3.2 正式前仍需補齊

1. **PATIENT證據provider**：由核定主檔讀取原值ID、DB字元集／可編碼性、快照時間／版本與查核來源；正式command再查同一PATIENT並鎖定，不以匯入時ID set取代當下存在性。不能在CreateVisit偷偷建立PATIENT或安排PE。
2. **外部匿名ID mapping**：若來源不是PATIENT_ID，使用受控且具版本的明確(sourceNamespace,externalId)→PATIENT_ID映射；保存mapping revision／核定人／有效期間／hash並將其釘選到來源證據。禁止姓名相似、EXAM代碼順序或歷史完成推定。多個外部alias可否指同patient需B決策；每一有效外部鍵只能指一個patient，衝突阻擋。
3. **不可變來源與可變核定頭分離**：保存raw bytes及hash、canonical entry／catalog hash、policy內容與hash、來源文件reference與證據；核定狀態／撤銷／generation由可信registry保存。核定actor、批准時間、理由與批准的catalogHash不可從manifest自報。資料Git外受ACL與保留政策管理。
4. **原子revision發布**：以manifest頭的CAS／鎖及唯一(manifestId,revision)建立新revision；同版同hash no-op、不同hash拒絕；新核定與舊版SUPERSEDED同交易可見；不能兩個發布者各自通過純guard後都成current。整批有錯不發布、不得用「last good cache」覆蓋撤銷。
5. **登記時再驗**：writer以精確reference／revision／entryHash／catalogHash／policyHash／approval generation重驗，不自動轉latest；source已REVOKED／SUPERSEDED、主檔／mapping失效、RS rowVersion或policy變動即拒絕或要求新revision。CS generation、catalog generation與grant rowVersion為三個不同版本，不能互相替代。
6. **已產Plan與已存Task的撤銷語意**：舊Java Plan不會消失；未提交命令應因source新鮮度重驗而拒絕。已commit的Visit／Task保留當時來源與核定證據；撤銷不能刪除歷史或直接改COMPLETED。是否凍結尚未開始Task、要求重新核定、允許既有執行完成，需B/C決策及獨立補償命令，現階段不自動處理。

### 3.3 Plan交接的證據缺口

`RegistrationPlan.java:7`～19目前有requestKey、Versions(RS rowVersion,SE rowVersion,stateRev,scopeGeneration)、SourceEvidence(reference,revision,contentHash,policyReference)、明確PlannedExam與HARD constraints。**source generation不在Versions；scopeGeneration是writer ownership。** F4C View的generation為opaque token（`CatalogDemandSource.java:44`），不能強制解讀為NUMBER19。

後續若新增純handoff DTO，建議另帶「驗證時的來源綁定」：manifest／entry reference、revision、entryHash、catalogHash、metadata／CSV raw hashes、policyRef／policyHash、approvedCatalogHash／catalogGeneration、PATIENT／mapping evidence reference及版本。欄位只陳述觀測證據，不是批准或可寫token。現有port未提供的approval actor／時間不能憑空填入；由未來正式registry提供。writer仍須交易內重新解析並比對，不能相信client回傳DTO或將本機hash當簽章。

Visit／Task provenance應逐項保存：來源entry及原列定位、examCode→同版EXAM_DEF_ID解析、Task occurrence、required／variant／硬窗、policy證據、來源revision及command，才能回答「當時誰因何來源建立哪一項」。只存Plan hash或TA.SOURCE_KIND不足以還原。

## 4. B：Plan→Visit／Task的交易前置

### 4.1 正式command建議語意（全部尚未實作）

依`docs/v2/phase-02f/15_visit_task_transaction_plan.md:244`～287細化，沿用現行OPEN-only規劃限制：

1. 從可信principal取得actor、驗該(session,patient)操作能力；核定command canonical schema並計算hash。requestKey對同一使用者意圖固定，retry沿用；更改payload／target／expected版本需新意圖，不能同key偷換內容。
2. 以(actorRef,requestKey)唯一journal序列化；同key同canonical request回原成功結果，同key異內容衝突。回放前仍驗目前認證／角色、精確pair與ownership，requestKey receipt不是grant；撤權或owner已轉移時不能藉舊成功結果洩漏資料。來源撤銷阻擋新的registration；已成功command的歷史receipt是否仍可在目前授權下讀取、哪些欄位可回放需獨立B決策，不能一律當新註冊或以舊receipt復活來源。
3. 同一DB交易依統一全序鎖command key、write grant、source approval／revision頭、RS、SE、PATIENT、VI／TA（既有時）、PE、Token／CC、CS。對不存在的CS僅SELECT FOR UPDATE不構成互斥；PATIENT為同人跨場序列化根。來源撤銷與grant撤銷也遵循相同排序，不能另一條路反向鎖造成死鎖。
4. 鎖後重驗principal可信context、grant期限／撤銷、source狀態／hash／generation、patient mapping、APPROVED RS、LIVE／OPEN SE、expected RS／SE ROW_VERSION、STATE_REV、CS generation／mode及現有V1資料。重新產生或驗證Plan；不使用預覽布林值當權限。
5. 一交易建VI（PLANNED、無arrival／check-in）、來源需求revision、N筆TA（PENDING、SOURCE_KIND=LIVE、無completedAt）及逐項來源；不建Execution／Token、不選Offering、不投影V1。
6. 所有DML以expected版本／狀態條件更新，affectedRows必須符合預期。SE.STATE_REV與ROW_VERSION每成功命令各+1；建立VI／TA rowVersion=0；後續需求變更VI rowVersion+1、現有變更TA各自CAS。CS generation／rowVersion只在owner切換時增加，一般需求變更只驗generation。
7. 同交易記來源核定快照、ownership before／after與原成功回應，最後一次commit。最後一項TA、來源、CAS、journal或CS任一失敗，VI／TA／revision／items／CS／SE／journal全部rollback。DB package不自行COMMIT或autonomous transaction；sequence有間隙可接受。

撤銷排序建議：撤銷先取得同一source／grant控制列鎖並commit，後續command拒絕；command先持鎖則可完成，撤銷等待。這是可稽核的序列化語意，不宣稱可強制中斷已接受命令；需B核定。跨檔案registry與Oracle分別重讀無法提供此原子性，建議正式核定頭／grant與writer在同一DB交易域，原始文件可在外部受控內容庫以hash釘選。

### 4.2 必要資料結構／constraint提案（不產DDL）

| 暫定結構 | 建議保存及約束 | 仍需確認 |
|---|---|---|
| HC_DEMAND_MANIFEST_REV＋核定頭／事件 | PK(sourceId,revision)；immutable raw／canonical／catalog／policy hashes、session／RS／version、來源位置；頭以sourceId唯一、current revision／generation／rowVersion CAS；核定／撤銷事件含可信actor／時間／理由／批准hash；複合FK保頭指同來源revision；hash格式、正revision、合法狀態與批准欄位完整性CHECK | 是否新建表或併入同等受控registry；名稱／hash欄長／儲存與保留期限。不可只用JSON自報APPROVED |
| HC_PATIENT_ID_MAP（如需） | PK(mappingId)、sourceNamespace／externalId／revision唯一；有效頭對外部鍵唯一；PATIENT_ID FK；effective期間不倒置；核定與撤銷audit／rowVersion | 外部ID範圍、多alias與一對多禁止政策；raw個資保存範圍 |
| HC_VISIT_COMMAND | COMMAND_ID PK；UQ(actorRef,requestKey)跨commandType／target；requestHash＋canonical request、commandType／target、nullable建立前visit、結果／回應、ownership前後、時間／狀態；成功必有Visit及完整結果CHECK；Visit FK／pair一致性 | actor識別穩定性、schema版本、回應與冪等保留期；到期key不能清掉後默默重新建同意圖 |
| HC_DEMAND_REV | PK或UQ(visitId,demandRevision)；command FK；sourceId／revision／entryRef、entry／catalog／policy hashes、approved generation及已解析快照、actor／時間；同Visit／session／patient／RS FK或受控package驗證；不可變歷史 | 多來源合併／修訂模型與大小上限；一個source revision是否允許映射多個Visit occurrence |
| HC_DEMAND_ITEM | UQ(visitId,demandRevision,examDefId,taskOccurrence)；revision FK及(taskId,visitId) FK；逐項source行號／rawHash、before／after、ADD／CHANGE／WITHDRAW與原因；bool／variant／時間窗CHECK | 取消後required讀取語意與每列來源集合；不得把來源reference塞SOURCE_KIND |
| HC_VISIT_WRITE_GRANT | UQ(actorRef,sessionId,patientId)；REGISTER／EDIT／READ_SOURCE明確能力、期限、撤銷、rowVersion；SE／PATIENT FK；Y/N與期限CHECK；admin操作另受控 | 是否區分read grant表；授權管理者與撤權排序 |
| HC_COMPAT_SCOPE擴充 | 保patient PK、visit唯一及同patient FK；提案擴C_CS_04／05支持ADVANCED，要求visit非null、generation>0；package驗VI.FLOW_MODE=ADVANCED；保舊模式 | 使用者／DBA核定，不能直接部署；若改用新registry必維持唯一owner真相 |

新表還需命名、NUMBER19／NUMBER10／CHAR與BYTE語意、indexes、sequence、bounded CLOB／JSON、不可變權限、FK相依順序與migration回復方案審查。跨表狀態、時間重疊、多active限制不能只靠單列CHECK假裝已驗。自然鍵不能在取消後刪除以重用；一人最多一active ADVANCED若採用，需PATIENT根鎖＋查核／適當constraint或索引設計，不是現有U_VI_01保證。

### 4.3 重訪、需求增補、更正與取消

- F4C僅支援Visit occurrence1；F4A能解析NUMBER10不代表已支援正式重訪。重訪須新明確來源、業務occurrence及owner移交；不能因重複key或unique conflict自動+1。
- 建議首期只Create；若納入Append，需完整新來源revision，舊需求不可借Append改required／variant（15文件`:201`）。目前沒有Append command實作。
- 更正／撤回需完整需求revision、Visit與各Task expected版本、before／after audit；進入CHECKED_IN或已有Execution／Token／事件後如何修正另核定。15文件`:234`的「CANCELLED且REQUIRED=N」仍是B04/C01草案，不能宣稱現有政策。
- 取消／FINISHED不自動將CS改回LEGACY；舊確認碼可能復活，terminal後下一Visit仍需核對並增加owner generation。保留舊Task與natural key，不以實體DELETE或改回PENDING抹歷史。

## 5. C：HC_COMPAT_SCOPE與所有V1入口的實際缺口

本輪在現行V1 Java確認：**PatientManagementRepository／Service、Ws1Repository／Service、Ws2Repository／Service沒有查核HC_COMPAT_SCOPE。** CS表存在不會自動攔下JDBC DML。

| 現行入口 | 直接證據 | 正式雙writer前必要改造 |
|---|---|---|
| 主檔新增／改名／刪除 | `backend/src/main/java/com/healthcheckassistant/admin/PatientManagementRepository.java:31`～48直接INSERT／UPDATE／DELETE PATIENT；Service`:24`～25 create、`:46`～55 update含@Transactional與PATIENT／PE鎖；`:114` delete | 定義唯一主檔writer；新PATIENT與LEGACY CS基線同交易；改名能力與安排能力分開；刪除保V2 FK歷史，不CASCADE；既有CS缺列不能runtime默認LEGACY |
| V1安排增減 | 同Repository`:90`～95直接INSERT／DELETE PE，Service update仍可傳examIds | 全部走PATIENT根鎖、明確LEGACY owner驗證與統一鎖序；ADVANCED病人不能新增V1待辦或以改名夾帶安排 |
| WS1發碼 | `backend/src/main/java/com/healthcheckassistant/ws1/Ws1Repository.java:60`～62 INSERT CHECK_CONFIRMATION | 發碼前PATIENT→PE→CC→CS全序鎖後重驗owner；只讀檢查「沒有V2 Visit」有競態；CODE1不是可信staff身分 |
| WS2完成 | `backend/src/main/java/com/healthcheckassistant/ws2/Ws2Service.java:19`、`:31`～40先claim碼再完成PE；Repository`:41`～51更新CC／PE | 無鎖讀碼只供定位，之後由PATIENT根鎖重查並按全序鎖PE／CC／CS；轉ADVANCED後舊碼不得更新PE；任何失敗回滾本次claim |
| 舊JAR／批次／其他連線池 | V1仍是JdbcTemplate直接DML；`V2ReadonlyVerificationSecurityConfiguration.java:84` filter僅/api/v2/* | 新Java if／新V2角色／網關封路無法攔舊DB憑證；需盤點所有DB principals、排程、session與繞路writer |

目前V2.0交付表定義沒有Plan run／planner execution持久化表；RegistrationPlan是Java物件，不可把它當已存在DB receipt或杜撰Plan run FK（完整表定義見V2000_001_tables.sql）。

DB隔離建議沿`docs/v2/phase-02f/16_v1_v2_writer_isolation.md:50`～58：HEALTH_CHECK schema owner只部署，V1／V2／grant-admin各獨立低權限runtime principal，僅必要SELECT與窄definer-rights package EXECUTE；runtime不得直接DML、DDL／ANY權限或代理owner，owner credentials不能與runtime共用；同owner直接DML可繞過app／package檢查，不能靠package存在宣稱已隔離。package以SESSION_USER等核對實際caller，actor由核可identity broker／受控application context建立，不接受runtime任傳actor字串當授權。

切流須先核定停寫窗口、drain交易、核對既有PATIENT→CS基線、部署全部V1受控writer、撤換舊owner／direct-DML憑證並失效既有連線池／DB sessions，再驗舊程式直寫確實被拒絕。未盤點真庫帳號、grants、synonyms、triggers、packages與批次，不能宣稱已完成。禁止在文件／log記錄實際密碼。

如無法撤舊直接DML，建議維持V1唯一writer、V2純Plan。只加CS鎖而舊writer不遵守，不能達成no double writer。初版建議只移交完全無PE及CC者（仍需全DB fence），既有歷史／碼不刪除通關。所有權是patient級，不能只按scope pair說不同場次就安全。

## 6. D：正式patient／staff／admin identity與scope

現有事實：

- `backend/src/main/java/com/healthcheckassistant/v2/security/V2VisitScopeConfiguration.java:11`～29只有單一v2-local-dev＋明確OS opt-in＋loopback可裝本機resolver；production、無profile、混合profile均DenyAllVisitScopeResolver。
- `LocalVisitScopeResolver.java:46`～67嚴格subject／expiresAt／grants結構、每個(sessionId,patientId) pair，patient限SYNTHETIC-*；不接受真病歷號配置。每次讀授權來源，失效拒絕。
- `V2LocalIdentitySource.java:35`只接受V2_READ／V2_PREVIEW／V2_SESSION_MANAGE／V2_VISIT_READ；未有V2_VISIT_WRITE。這是本機合成認證，不是正式patient／staff／admin帳號目錄。
- `VisitReadAuthorization.java:15`～24要求trusted principal、V2_READ／V2_VISIT_READ、scope subject與principal一致，回覆前重新resolve；`V2Authorization.java:15`～23不信任自報header actor。
- `SessionQueryService.java:112`的登記能力仍false。DRAFT Session container寫入是獨立能力，不能視為Visit writer啟用。

正式方案尚未核定，建議B決策後建立三種身份映射及最小能力：

| 主體 | 建議驗證／授權模型 | 不足資料時 |
|---|---|---|
| patient | 核可IdP穩定subject→明確PATIENT mapping；只讀授權自身Visit pair，是否可自助登記另案決定 | patientId、姓名、CODE1或知道visitId均不能代表本人 |
| staff | 組織staff subject及有效任職／站點能力；授權精確session／patient pairs及操作，例如READ／REGISTER／EDIT；執行能力另案 | 不由request傳role／stationId自授權，不將READ scope提升WRITE |
| admin／核定者 | admin仍有作用域、來源核定／撤銷／grant管理能力及audit；是否雙人覆核由使用者決定，臨床核定資格由老師／組織確認 | admin登入不等於可代老師決定每人醫療需求，也不是全院全域資料權限 |

建議pair集合保持精確(sessionId,patientId)，不拆為獨立session集合×patient集合而誤授笛卡兒積。主體角色只代表能力種類，pair grant代表目標範圍；來源approval grant、read grant、write grant、CS writer ownership分開驗證。正式scope provider不可藉更換F3檔案格式或放寬SYNTHETIC限制偷偷導入。正式認證、帳號生命週期、登入撤銷、grant版本與交易式撤權未核定前，production deny保留；本輪不實作身份或HTTP。

## 7. 待決策清單：B使用者／C老師

以下建議不是既有批准。技術格式、hash排序、不可變集合等可由工程處理；醫療來源與部署權限不能由工程推定。

| ID／決策者 | 需確認內容 | 建議選項與代價 | 替代及未決處理 |
|---|---|---|---|
| B1 使用者 | 正式主檔與外部匿名ID mapping責任 | PATIENT為唯一主檔，獨立受控mapping／核定／版本；增加對帳工作但可追溯 | 另建主檔須完整單一owner策略；未定則無正式Evidence |
| B2 使用者 | 來源registry、核定／撤銷actor、ACL、雙人覆核、保留期限 | 不可變內容＋同交易域核定頭，保留批准hash與撤銷歷史；多一套受控流程 | 檔案registry可支援離線準備，但不足正式writer原子撤銷；來源provider維持unavailable |
| B3 使用者／DBA | 新表／CS CHECK／窄package／runtime principals／credential drain整包 | 接受完整DB fence並安排停寫與隔離Oracle驗收；部署成本較高 | 只加表或只改Java不足；不能撤DML則V1唯一writer |
| B4 使用者 | 首期command範圍、重訪、owner移交、取消／更正 | 先Create、occurrence1、root metadata null、無自動owner釋放；最少競態與政策負擔 | Append／重訪／完整更正需新來源契約與CAS／audit；未定不開command |
| B5 使用者 | 正式IdP／身份broker、patient自助範圍、staff／admin pair與撤權排序 | 穩定subject＋精確pair，DB grant與source控制列鎖排序；權限分工清楚但需組織維護 | 本機Basic／F3檔案不能轉正式；未定production deny |
| B6 使用者 | journal／來源保存與重送期限、個資存放、超限政策 | 保存足夠原結果及最小來源快照，期限到期明確拒絕舊key；需儲存治理 | 只存hash／清journal不能還原或永久防重；不得宣稱永久exactly-once |
| B7 使用者 | 是否改現行OPEN-only／DRAFT拒絕 | 先保留現行行為，來源準備可離線進行 | 若要預登記須另核定狀態矩陣與client契約；不可套14／17舊建議自動放寬 |
| C1 老師／需求核定人 | 每人每次明確exam、次數、required、variant、來源證據 | 提供具版本個人清單，首末與臨床來源都明列；核對負擔可見 | 28類／43站／歷史PE不能代替個人需求；缺則拒絕 |
| C2 老師 | FIRST／LAST人群、例外、所指同版SERVICE及是否自動加項 | 先來源明列、版本化policy，不自動補；較透明但需完整清單 | 自動補須獨立批准與來源標示；未決保持blocker |
| C3 老師 | MRI及其他variant、UNKNOWN、HARD前置與required | 每人來源＋適用policy；不猜GENERAL／ABDOMEN、不憑SOFT加硬窗或臨床項目 | 未知／缺前置維持現行拒絕；若容許PLANNED未知須另改policy |
| C4 老師＋B流程負責人 | 來源核定後撤銷／取代對已登記／已開始項目的效果 | 未提交拒絕；已提交保歷史、待開始先停候核對／獨立修訂（待批准） | 能否繼續執行屬醫療政策，不能由registry狀態直接批次取消Task |
| C5 老師／場次負責人 | RS核可、個人硬窗／mobility、重訪／重做必要性 | 只提供真實適用資料，未知保持null或blocker；政策獨立版本 | 不為過驗證填假日期／詞彙；capacity／完整移動矩陣是後續開場／排程門檻，不把全部目錄當每人需求 |

## 8. 後續可review的工作順序與驗收門檻

1. 先完成純handoff證據契約與對照表；保持F4A／F4C現行行為、所有正式provider拒絕預設。這一步不需要正式醫療資料或Oracle。
2. B/C核定後準備精確Schema／constraint／package／grant審查稿、主檔mapping與registry lifecycle；仍不部署、也不開HTTP。
3. 另案在隔離Oracle以合成資料驗唯一鍵併發、同key同／異payload、source／grant revoke排序、CAS、最後一步失敗全回滾、跨場同patient競爭及舊DML憑證拒絕。mock不能證明DB鎖與原子性。
4. 全V1 writer與runtime fence驗收完成，再做正式identity／scope provider及command security審查；roles、pair、source、writer fence各自測拒絕路徑。
5. 只有來源／臨床policy核定、資料庫切流、可信principal、transaction與操作驗收全部具證據後，另案取得正式啟用授權。未完成項繼續回具體blocker，不靠readiness或DTO存在宣告可寫。

本輪完成的是前置稽核文件。未重跑測試，也未把19／23的歷史離線測試結果當正式registry、真庫constraint、transaction、credential隔離或identity驗收證據。
