# Phase 02E-4：DRAFT場次建立前置檢查與實作設計

日期：2026-10-20（Asia/Taipei）。本輪僅盤點與設計，沒有新增POST、修改程式／設定或連線Oracle。本文件以02B production部署SQL、02E的03／04／06／07／08及目前V2程式為依據；使用者確認的22個業務API、真庫唯讀驗證及DRAFT老師版本是現況，非本輪重新實測。

## 1. 決策更新：模型GO，寫入開放NO-GO

2026-10-20使用者已原則確認：`MODE=LIVE + STATUS=DRAFT`可定義為「尚未啟用的健檢場次準備容器」。這解決前版「禁止任何LIVE」的政策衝突，**不代表授權實作、部署或執行POST**。本輪仍只修改10～12設計文件。

**模型／設計GO**：依02B production部署DDL，LIVE/DRAFT符合現有狀態組合，不需改Schema。**現在開放寫入NO-GO**：專用權限、寫入開關、命令交易、Origin／CSRF及服務端防護皆未實作，必須另獲人工授權並同步完成及驗收。

來源：production/V2000_001_tables.sql、V2000_002_keys.sql、V2000_003_checks.sql、V2000_004_foreign_keys.sql及V2000_006_sequences.sql；此為檔案核對，沒有查詢Oracle實體。

|組合／條件|實際DDL判定|準備容器政策|
|---|---|---|
|LIVE＋DRAFT|C_SE_06/07/09允許|唯一採用組合；不是OPEN|
|ARCHIVE＋DRAFT|C_SE_09拒絕|不可當替代|
|ARCHIVE＋ARCHIVED|歷史分支合法|不供新準備場次|
|其他MODE或NULL|enum或NOT NULL拒絕|不造PREPARATION新enum|
|start/end皆未知或部分未知|C_SE_08允許；兩者已知必end>start|保留NULL；不補假結束時間|
|active=NULL|F_SE_02可空複合FK允許；F_SE_01仍要求既有RS|固定NULL，不建假日曆|
|RS=DRAFT|F_SE_01只驗ID存在，不驗父狀態|只允許準備例外，不能推導可營運|
|其他欄位|必須符合14欄NN、正ID、非負revision及UK|合法組合不代表任意payload都合法|

C_SE_09只約束單列最終狀態，不控制狀態轉移；即使資料齊全，也不會自動DRAFT→OPEN。生命週期為LIVE/DRAFT →（另案G01/G02/G03與命令授權）→ LIVE/OPEN → LIVE/CLOSED；禁止由本次建立入口跳轉或改為ARCHIVE。ARCHIVE/ARCHIVED是歷史匯入語意，不是一般關場按鈕。

G02「LIVE只用核可RS」對營運命令仍有效；本輪明確核准的只是DRAFT父版本下準備容器例外。它不延伸至Visit、日曆發布、執行或叫號；不能以F_SE_01不驗狀態當作繞過G01的理由。

## 2. HC_SESSION完整欄位與必要資料

依production/V2000_001_tables.sql，共14欄：

|欄位／型別|NULL／預設|未來建立責任（另獲實作授權後）|
|---|---|---|
|SESSION_ID NUMBER(19,0)|N、無預設|SQ_SE.NEXTVAL；BigDecimal精確取號，JSON字串|
|SESSION_CODE VARCHAR2(64 CHAR)|N|人工穩定業務鍵，禁止空白、控制字元、首尾空白；不得自動加後綴重試|
|RULESET_ID NUMBER(19,0)|N|由versionCode解析既有HC_RULESET，不接受body直接指定PK|
|"MODE" VARCHAR2(24 CHAR)|N、無預設|服務端固定LIVE；本輪僅設計，不寫入|
|STATUS VARCHAR2(24 CHAR)|N、無預設|固定DRAFT，client不可提供|
|STARTS_AT TIMESTAMP(6) WITH TIME ZONE|Y|未知保留NULL；已知日期與老師08:00基準核對|
|ENDS_AT TIMESTAMP(6) WITH TIME ZONE|Y|未知NULL；兩端已知須end>start，不填中午／16:00|
|TIMEZONE_REGION VARCHAR2(64 CHAR)|N|人工確認之有效region；若有timestamp，offset須與該時刻region一致|
|ACTIVE_CAL_REV NUMBER(19,0)|Y|固定NULL，不建CA或window來填滿|
|STATE_REV NUMBER(19,0)|N、DEFAULT 0|建立為0；無子資料變更，不假增營運狀態|
|CREATED_AT TIMESTAMP(6) WITH TIME ZONE|N、DEFAULT SYSTIMESTAMP|DB時間，不能當實際健檢開始|
|CREATED_BY VARCHAR2(100 CHAR)|N|可信Basic principal，檢查長度；不信任body actorRef|
|UPDATED_AT TIMESTAMP(6) WITH TIME ZONE|N、DEFAULT SYSTIMESTAMP|建立時間；後續編輯不在本包|
|ROW_VERSION NUMBER(19,0)|N、DEFAULT 0|建立為0，JSON字串|

沒有SESSION_DATE、SOURCE_REF、CREATED_REQUEST_KEY或ACTIVE_PLAN_RUN_ID。日期從STARTS_AT及region推導；startsAt未知就不能聲稱日期已獨立持久化。未知營運資料保留未知，不造capacity／offering／travel或新老師站。

PK_SE=SESSION_ID；U_SE_01=SESSION_CODE；U_SE_02=(SESSION_ID,RULESET_ID)。F_SE_01之RULESET_ID引用HC_RULESET；F_SE_02的(SESSION_ID,ACTIVE_CAL_REV,RULESET_ID)引用HC_CAL_REV同三欄。建立時active=NULL可保留可空FK分支，另一個RS FK仍有效，不必先建立或發布日曆。所有FK無cascade。

C_SE_01～05限制正ID、active為空或正值、兩revision非負；C_SE_06～09限制MODE、STATUS及時間／狀態組合。CHECK只管結構，不會自動驗RS是否DRAFT／核可、ZoneId或本機角色。IX_SE_01支援RS FK，IX_SE_02支援active複合FK；沒有新增索引／sequence必要。這是檔案核對，未查正式USER_CONSTRAINTS。

## 3. 條件式最小POST契約

**以下只在另獲實作授權且必要防護驗收後生效；目前仍沒有此route，現有Security會拒絕POST。**

- `POST /api/v2/sessions`，application/json；只建立一筆DRAFT準備容器。
- 保留原五欄：sessionCode、versionCode、startsAt、endsAt、timezoneRegion。建議再增加必填 `expectedRulesetRowVersion`（0或1～19位正整數字串），由既有規則詳情GET取得，用於DRAFT父版本並行變更409防護；這是擬議Request擴充，不是HC_SESSION新欄或已保存的父快照。
- server拒絕未知欄及mode/status/sessionId/rulesetId/activeCalRev/stateRev/actorRef等client控制值；不能靠傳mode=ARCHIVE取得例外。
- 版本只接受已存在且STATUS為DRAFT或APPROVED的RS；RETIRED／ARCHIVE不供新準備場次。DRAFT父只能走準備性例外，PREVIEW及專用建立權限皆必須有，不因有152筆就視為APPROVED。
- ID／revision精確十進位字串；時間保留offset／微秒並核對region。不猜今天或結束。代碼長度依CHAR計，實際唯一性以U_SE_01為準；不悄悄轉大小寫或改碼，Oracle實際collation另驗。

成功僅於transaction commit後回201、Location=/api/v2/sessions/{sessionId}及現有SessionResponse。mode必須誠實回LIVE、status=DRAFT，不包裝成不存在的PREPARATION。規則仍DRAFT，active NULL，stateRev/rowVersion皆字串0；canRegisterVisit／canOpen／canExecute／schedulingReady均false，缺end／calendar／capacity等照列。

現有SessionQueryService把canSaveDraft固定false且列WRITE_AUTH_UNAVAILABLE。未來若加入建立能力，需**一併定義並測試canSaveDraft僅表示此身份可建立新的準備容器，不表示可編輯／開場目前這筆場次**；依已確認的準備容器政策、功能旗標、角色與CSRF流程可用性計算。其他四能力及NOT_EVALUATED不得因POST成功變true。這是後續變更項，本輪未修改readiness。

錯誤沿用V2ErrorResponse：400格式／未知欄位，401或403依安全filter處理，404父版本，409重複或父rowVersion已變，422業務限制，500非預期；只有淨化requestId，不回SQL／密碼。功能未開或服務端命令門檻未齊時，不進DAO／NEXTVAL；日後若建立關閉中的route可503 FEATURE_DISABLED；不得沿用已解除的DRAFT_SESSION_MODE_CONFLICT作為現行原因，但不能宣稱現在已有該route或回應。

## 4. 交易與並行建立

新SessionCommandService單一@Transactional服務邊界、SessionWriteRepository只參數化JdbcTemplate。安全／Origin／CSRF／功能與準備容器命令政策先驗；門檻未齊時零SQL。

未來核准實作後才可採：驗DTO → transaction開始 → 依versionCode鎖RS父列並驗狀態、rowVersion與PREVIEW → 驗code／時間 → SQ_SE取號 → INSERT唯一一筆HC_SESSION → 同交易讀回DTO／readiness → commit → Controller回201。新建SE尚無既有session鎖；不藉此改動既有現場的SE→PATIENT→VI→TA鎖序，也不鎖／寫PATIENT。來源父版本更新者須遵守同RS鎖策略；本包不發布或編輯RS。

所有中途例外必往外傳Runtime例外或明確rollback規則，不catch後正常return成功；readback失敗也回滾。Oracle DML交易不包含DDL，sequence取號不會隨rollback收回，跳號不修。HTTP序列化或網路在commit後失敗無法撤銷已提交列，必須查詢對帳，不能假稱HTTP500一定零資料。

重複code以U_SE_01為最終防線：兩人同碼競爭只一人201，另一人rollback後409。只有確認U_SE_01衝突才回SESSION_CODE_EXISTS；其他完整性／PK異常不可一律當業務重複，更不可吞掉。可先查code改善訊息，但先查不能取代UNIQUE。日期編輯、DELETE、OPEN等不在此交易中。

## 5. 重送、識別碼與最小查回方式

SESSION_ID是系統PK，SESSION_CODE是人工穩定建立鍵；一張表沒有Idempotency-Key／payload hash／response ledger，因此不承諾通用精確回放。相同code不論payload相同或不同都409，不改舊資料、不自動回201、不自動加碼另建。

網路結果不明先GET核對。現有列表**尚不接受sessionCode參數**，不得直接提供一條現在會400的查回指令。下一包可最小擴充既有GET /api/v2/sessions新增sessionCode精確bind filter，遵守原READ/PREVIEW可見範圍及total／分頁；已有ID就用原詳情GET。不加filter時只能按既有狀態／版本列表人工比對，不保證即時定位大資料集。

409可在授權後附安全existingSessionId參照供重查，未授權資源不洩漏識別碼；若沒有安全查回證據就只回泛用衝突。前端穩定保留原code於本次記憶體表單、關閉POST自動重試；不將建立命令塞HC_EXEC_EVENT／HC_VISIT_EVENT，兩表沒有SESSION_CREATED且需task／visit父。

## 6. V1分離、readiness與阻擋

這個最小包只讀RS、取SQ_SE並新增SE，不建PATIENT／visit／task／日曆，不碰V1安排與確認碼，不切scope或雙寫。因此需求來源／V1 writer互斥是未來visit的BLOCKER，不必錯誤要求先完成WS adapter才能存準備容器；目前立即阻礙是未授權寫入及缺少命令防護。

capacity／end／travel／TTL缺件不必造值才能保存準備容器；它們繼續阻擋對應的開場／現場／排程能力。DRAFT核可、完整日曆與營運守衛尚未具備，不能以準備POST成功推導可以OPEN。首次建立的CREATED_BY/AT與欄位可供基本追溯，沒有全命令ledger；日後更新／取消審計另案。

當前必須阻擋寫入：沒有新一輪寫入實作授權、沒有專用建立權限／功能旗標、POST matcher尚denyAll、CSRF／Origin流程未實作。父版本不存在／退役、revision衝突、非法時間／代碼或UNIQUE衝突則是未來單次命令的拒絕條件。不得為通過而改Schema、關認證或發布老師規則。

## 7. 現有程式會否誤判開場

|實際來源|核對結果|界限|
|---|---|---|
|SessionRepository.list|READ無PREVIEW僅可見RS APPROVED、MODE LIVE且STATUS OPEN/CLOSED|LIVE/DRAFT不會進一般可見集合；CLOSED可查不等於可執行|
|SessionQueryService.authorize|詳情及readiness重驗同一條件，DRAFT須PREVIEW|有PREVIEW只能讀metadata，不是命令權|
|SessionQueryService.assess|五項能力固定false；RS非APPROVED、日曆／容量與未評估守衛明列阻礙|SESSION_NOT_DRAFT是「待開場候選須DRAFT」檢查，不表示DRAFT可開場|
|SessionController及DefinitionController|V2現有只有GET，沒有Visit／CA／execution／calling命令|沒有自動開場或依時間轉狀態流程；後續新增入口須重新審查|
|前端V2ReadonlyPage|只消費規則唯讀資料，沒有場次操作或MODE開場判斷|不能宣稱現有UI已實作場次操作防護|
|V1 WS1/WS2/admin|不讀HC_SESSION，直接操作V1資料|不會因新SE列開始V2，也不會受DRAFT容器自動限制|

搜尋backend/src/main及frontend/src，HC_SESSION目前僅由SessionRepository引用，未發現以MODE=LIVE單獨觸發現場操作的程式。這是目前原始碼的靜態結論，不保證外部批次、人工SQL、資料庫trigger或其他未交付系統。DDL沒有跨表業務守衛，F_VI_01只驗同場同RS，F_CA_01同理；C_CA_09只驗發布時間與狀態搭配，不能證明G01/G03已通過。DB owner直接SQL不受應用守衛保護。

## 8. 必須同步完成的最小程式包（本輪未修改）

未來另獲授權後，下列為同一交付單位，不能先只加POST再補安全。檔名為擬議名稱，既存類別則明列修改責任。

|程式責任／擬議檔案|必須落實的行為|缺少時|
|---|---|---|
|CreateDraftSessionRequest、SessionCommandController|嚴格DTO與未知欄位拒絕；只POST精確路徑；不接MODE/STATUS/active/actor|不得註冊可寫入口|
|V2LocalIdentitySource與新命令設定|MANAGE allowlist、OS寫入開關缺省false、原本機限定及秘密來源不變|拒啟用命令；READ/PREVIEW不升權|
|V2DraftSessionSecurityConfiguration、V2CsrfController及局部Origin filter|兩個精確新入口、共享Basic manager、三權限、loopback、Origin、框架CSRF往返；其他method仍deny|不得只新增authenticated catch-all|
|SessionPreparationPolicy（擬議）及SessionCommandService|公開create方法本身驗可信principal三權限及本機／功能能力context；不只信Controller。交易內鎖父RS、重驗狀態與expected revision，服務端固定LIVE/DRAFT/active NULL/rev0；拒任何建立以外意圖|不得以GET readiness或client布林當授權；缺context的直接service呼叫也拒絕|
|SessionWriteRepository|參數化RS鎖讀、SQ_SE取號、單筆SE INSERT；建立結果在交易內讀回。不含UPDATE SE、CA、VI、TA、EX、TK或V1 DML|不得改成通用save(entity)或代建子資料|
|交易／錯誤處理|@Transactional在代理可攔截的public服務；Runtime失敗回滾；只將U_SE_01識別為代碼衝突；commit後不明結果用GET核對|不得catch後201或自動補寫|
|SessionController／Query／Repository查回擴充|sessionCode精確參數、bind、授權後分頁／total一致；不擴大原可見範圍|未完成前不宣稱可用該參數復原|
|SessionQueryService.readiness|canSaveDraft若啟用，僅表示可另建準備容器；其他四能力保持false，未評估不移除|不能由LIVE、MANAGE或POST201推導營運就緒|
|安全／命令／Repository隔離測試|核對實際handler與Security鏈；直接service繞路負例、無子資料／V1寫入、rollback／衝突；原22API回歸|未通過不開旗標|

服務端拒絕策略須分兩層：第一層是本包根本不提供其他命令，Security僅允許精確建立POST，Repository無營運DML；第二層是新增命令前的業務守衛，必須被每個命令服務實際呼叫。建立一個沒人呼叫的Guard類別、只顯示disabled按鈕或只寫文件，均不算保護。

|操作|本包強制結果|未來另案開放前必須落實的服務端條件|
|---|---|---|
|建立準備容器|僅新SE LIVE/DRAFT；其餘不寫|本文件安全與交易包全部完成|
|正式Visit登記|無route／無writer，其他寫入deny；DRAFT RS不能建立Visit|G01核可、需求來源持久化、V1 writer互斥、scope與同場同版。依02E-2，APPROVED RS之PLANNED登記可在SE DRAFT，不能錯誤一律要求OPEN；本包仍完全不開放|
|CA發布／active切換|無route／無writer，MANAGE不授權|獨立發布權、核可RS、SE LIVE/DRAFT合法轉換、G03來源／窗口／容量驗證與鎖SE→CA；發布在OPEN前，不以OPEN作必要條件|
|OPEN|無route／無SE UPDATE，日期到達也不自動開場|獨立授權、鎖內DRAFT→OPEN、G01/G02/G03、真實起訖與已發布同場同版active日曆；失敗保留DRAFT|
|執行／發碼／完成|無route／無writer，現有V1 WS保持獨立|營運Guard須同時驗SE LIVE且OPEN、RS APPROVED、有效active CA、G02～G06、站點授權與TTL；不接受MODE單一判斷|
|叫號|無route／無writer；不把QUEUED或ARRIVAL_SEQ當叫號|現行沒有完整叫號模型，本包及MANAGE都不授權；另案設計|

沒有現成命令服務可掛營運Guard，故本輪不能宣稱它已存在。未來任何批次／內部入口也必須走相同命令服務；新增營運服務時必須同步加入可測的SessionOperationalGuard及鎖內重驗，不可直接呼叫Repository。此包只保護應用入口，不聲稱限制HEALTH_CHECK owner手動SQL。

## 9. V1混用風險與下一步

準備容器沒有patient FK或patientId Request；不寫PATIENT_EXAM/CHECK_CONFIRMATION、HC_COMPAT_SCOPE或legacy映射，不發token、不建立Visit，所以在上述單表INSERT邊界內不新增雙寫來源。既有Ws1Repository寫CHECK_CONFIRMATION、Ws2Repository更新確認碼與PATIENT_EXAM、PatientManagementRepository寫PATIENT及安排，均不查ADVANCED／scope；這是未來Visit的真實競爭風險，不能說本包已解決。

下一輪若人工授權，只實作第8節最小安全包與隔離測試；不包含React寫入畫面、Oracle實際POST、規則核可、CA發布、Visit、WS adapter或排程。沒有該授權前保持唯讀。其後部署／真庫DML驗證仍須另行指定範圍，不把本輪模型GO當成正式寫入許可。

相關文件：[11安全審查](11_draft_session_security_review.md)、[12驗收計畫](12_draft_session_acceptance_plan.md)。