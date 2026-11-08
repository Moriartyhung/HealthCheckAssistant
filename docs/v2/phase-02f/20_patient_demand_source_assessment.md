# Phase 02F-4B 前置盤點：個人檢查需求來源評估

日期：2026-11-08（Asia/Taipei）。專案 D:\HealthCheckAssistant_Git_Integration，分支 feature/v2-phase02f3-trusted-scope，HEAD 91da0b0ae5d25fcbdc8760f9d9bf21b2e9a8d024。

本輪只盤點版本庫與設計，不連線Oracle。因此「存在／缺少」限於可見SQL、Seed、匯入程式與文件，**不宣稱目前真庫有幾位受檢者、目前安排或規則狀態**。只新增本文件，不執行SQL、匯入或程式修改。

## 1. 結論

**現有資料不足以直接產生可信的V2個人需求來源。**

已有站點／類別／規則定義，也有V1病人與檢查安排的結構及合成Seed。但沒有具備「該人、該次到訪、該場、該規則版本、實際需求、required、variant、核定來源與修訂」的完整可驗證來源。不能把28類目錄、43站或152列定義當每人的安排。

建議第一個可實作範圍是：**受控本機的管理員個人需求清單匯入器，先dry-run與核對，再產生不可變、經核定的manifest catalog，接入純RegistrationPlan；不寫Oracle、不建HTTP端點、不啟用Visit writer。** 首版僅用合成清單驗證，正式來源及核定角色另確認。

## 2. 逐項資料證據

| 資料／檔案 | 實際內容 | 能否代表個人需求 |
|---|---|---|
| health_check_schema.sql、database/health_check_schema.sql | V1六表；兩份10337 bytes、SHA-256相同。PATIENT只存ID／姓名；PE連PATIENT與EXAM_ITEM | PE可表示V1目前安排，但不具V2來源與場次語意 |
| health_check_seed.sql、database/health_check_seed.sql | 兩份2673 bytes、SHA-256相同；2筆PATIENT、8筆PE，另有5站、5檢查及4前置關聯 | 是測試關聯，不是老師的個人需求名冊 |
| docs/v2/reference/checkpoint_utf8.txt | 每列為站名;checkpoint代碼;分鐘；43個站點列、空行分組 | 無patientId，不可能從此判定誰需哪些檢查 |
| phase-02c/20_import_teacher_draft.sql | 從包內凍結來源建立1 RS、28 ED、5 LO、43 CP、43 OF、28 ER、4 TR，共152列 | 只寫七張定義表，沒有PATIENT／PE／VI／TA寫入 |
| phase-02c/30_validate_import_readonly.sql | 逐欄驗上述定義、來源、筆數與空值 | 驗定義一致性，不驗每人需求 |
| phase-02c/01-source-manifest.md | 保留43站對28類、11條老師原規則展成28個ER、來源hash、HARD/SOFT與缺件 | 是定義來源manifest，不是patient demand manifest |
| production/V2000_001～006 | VI/TA可存Visit與需求；legacy map可存明確映射與世代 | 結構存在不代表有來源資料；VI/TA無demandSourceRef與需求修訂欄 |
| backend/src/test/resources/v2/teacher-draft.json | 頂層只有RS/ED/LO/CP/OF/ER/TR七類測試fixture | 不是個人資料 |
| F4A RegistrationFixtures／前端Demo／examples | 明示合成的需求／狀態例子 | 可作驗證測試，不能提升為正式醫療需求 |
| F4A UnavailableDemandSource | resolve預設Optional.empty | 確認尚無正式個人來源provider |

V1 Seed的測試關聯：P001→E001～E005，P002→E001～E003。這只證明「同一程式能表達不同人的不同安排」，**不證明這兩組安排適用任何真受檢者或28類V2目錄**。姓名不複製到本文件；整合紀錄 docs/v2/integration/03_test_data_cleanup.md 明確記錄新虛構姓名與原關聯鍵的界線。

Seed保留CP950／Big5原編碼；本輪以CP950讀取關聯，不把UTF-8解碼造成的亂碼當成資料內容缺失。Seed中的COMMIT只是檔案內容，本輪未執行。

### 2.1 站點、規則、個人需求必須分開

| 層次 | 回答的問題 | 不可推導的內容 |
|---|---|---|
| 站點／Offering／ExamDefinition | 有哪些類別、可在哪些站做、定義分鐘／位置 | 某人必做、次數、腹部MRI、實際當天容量 |
| 規則／HC_EXAM_RULE | 首末、前後關係、軟性偏好如何約束已選需求 | 不能由「優先做MRI」推定人人需要MRI，不能將SOFT12:00／09:30變硬窗 |
| 個人需求／未來manifest及TA | 哪位病人在某場某次需要哪些exam、required／variant與來源 | 不代表已選站、已開始／完成或具寫入權限 |

同一類有多個checkpoint只是候選offering，不是多筆必做需求。OF.RESOURCE_DEMAND是資源消耗量，不是病人需求名冊；本匯入還保留NULL。HC_TRAVEL_TIME四列為HINT，不是個人需求或完整EDGE矩陣。

### 2.2 Checkpoint匯入的界線

靜態擷取SQL的INSERT目標只有HC_RULESET、HC_EXAM_DEF、HC_LOCATION、HC_CHECKPOINT、HC_OFFERING、HC_EXAM_RULE、HC_TRAVEL_TIME。EXAM_RULE來源為2個HARD首末、20個SOFT中午、1個SOFT09:30、5個SOFT優先；沒有新PRECEDENCE邊，也沒有把V1前置自動複製進老師版本。

不建立Session、VI/TA、calendar、token或legacy maps，規則以DRAFT匯入。其內部EXAM_CODE（ECG、MRI、REGISTRATION等）是匯入套件的版本化識別，不是舊E001或checkpoint站號；不可按名稱相似或順序推導映射。

### 2.3 原始檔hash與換行盤點

本工作樹checkpoint實際800 bytes、UTF-8 BOM、51個CRLF；只在記憶體將CRLF換LF後為749 bytes，SHA-256為：
0460494096178B1E0A3D86339E76EC534E9D78FD79BB854CAC4C909FDA926683。

此LF byte hash與匯入SQL c_cp_hash／01-source-manifest一致；Git依path計算的blob ID也與HEAD一致，沒有修改原檔。不是發現新個人名冊，也不能拿工作樹raw byte hash直接替換凍結來源hash。

02C README人工步驟內的checkpoint hash字串與SQL／manifest不一致；後續若重驗匯入來源，應以經確認的原始byte規格、SQL常數及manifest對照，不盲目複製README該字串。本輪僅記錄，不修README、不改來源或重跑匯入。新個人需求匯入須分開保存raw hash與canonical內容hash，避免重複此類混淆。

## 3. PATIENT與檢查項目的關聯及可信度

既有關係：
PATIENT(PATIENT_ID) ← PATIENT_EXAM(PATIENT_ID,EXAM_ID) → EXAM_ITEM(EXAM_ID) → CHECK_STATION(STATION_ID)。

PE主鍵為(patientId,examId)，STATUS僅PENDING/COMPLETED，COMPLETED_AT可空；缺Session、Visit occurrence、Task occurrence、Ruleset、required、variant、需求來源、核定人與不可變revision。V1管理create可建立主檔與所選examIds，update可增減合法安排，所以PE是可變的現行工作表，不是不可變醫囑來源歷史。

V1同站最多一項與前置AND檢查是既有安排政策；不能直接視為V2某Ruleset的臨床前置或每人需求。WS1確認碼、WS2完成時間是操作事件，也不是需求下達或source approval。

HC_LEGACY_EXAM_MAP可表達legacyExam→同版examDef/offering；HC_LEGACY_PE_MAP可表達legacyPatient/exam/sourceGeneration→task/visit。但02C未建立這些映射，本輪未讀真庫證明映射存在。即使有映射，也只解決識別／世代，不會補出required、MRI variant、當次場次或臨床來源。

### 3.1 現有資料可否轉為來源

- **可直接用**：已核可的V2定義／規則快照作為驗證目錄；經授權的PATIENT主檔證據作身分存在性比對。不得將未核可RS自動改APPROVED。
- **可作候選草稿**：V1 PE的精確快照，加上明確核定的legacy映射，供管理員逐項確認。必須確認是否當次需求／歷史完成、實際場次、required與variant，並保存來源快照與hash。
- **不可自動成為可信來源**：Seed、Demo、全部28類、全部43站、曾經完成／曾有code1、EXAM_PREREQUISITE閉包、姓名或病歷號本身。
- 如缺任一必要證據，保持未確認／拒絕，不預設required=true、variant=GENERAL、occurrence=1或「全部都做」。

因此現有資料只能支援結構與合成測試，不能不經人工核定就由provider返回confirmed=true。

## 4. 最小管理員匯入方案（待核定、未實作）

### 4.1 第一期範圍

受控本機CLI／桌面程序：兩檔匯入包 → dry-run report → 人工核對 → 明確批准 → immutable catalog → DemandSource adapter → 純RegistrationPlan。

- 不新增HTTP，不寫PATIENT/VI/TA，不執行Migration，不自動注入產品provider。
- 最先只驗合成清單與合成主檔／定義／policy/context；正式manifest不得放Git或一般log，輸出目錄需經使用者選定並設ACL。
- 來源核定、Ruleset核可、Session開場是三件事。可在DRAFT期間收集／檢查清單；既有F4A仍拒絕DRAFT登記計畫。不得藉匯入來源把readiness改true。
- 管理員可送入草稿，但不能靠上傳檔自行宣稱臨床內容已核定。核定角色／證據與操作者由可信程序取得，不信任CSV中的approvedBy或confirmed。
- 初版每個manifest綁一個Session／Ruleset，每人僅一個Visit occurrence="1"；未列的人表示無來源，不表示零需求或全做。>1次到訪另期擴充並核定。
- 一批一個錯誤就不發布，不截斷、不默默忽略未知項；報告可列出所有錯誤供修正，不產部分可用catalog。

### 4.2 輸入包：manifest.json + demands.csv

Metadata是提交者的待驗證宣告；下例為合成，不能當真庫ID／已核可版本：

```json
{
  "schemaVersion": 1,
  "manifestId": "synthetic-demand-demo",
  "revision": "1",
  "supersedesRevision": null,
  "sessionId": "1001",
  "rulesetId": "2001",
  "versionCode": "SYNTHETIC-DEMAND-V1",
  "rulesetRowVersion": "0",
  "policyRef": "synthetic:explicit-policy-v1",
  "sourceDocumentRef": "synthetic:teacher-demand-list-v1",
  "dataFile": "demands.csv"
}
```

CSV每列是一個人的一個實際需求，不是可選站：

```csv
patientId,visitOccurrenceNo,examCode,examOccurrenceNo,variantCode,required,earliestStartAt,latestEndAt
SYNTHETIC-A,1,REGISTRATION,1,UNKNOWN,true,,
SYNTHETIC-A,1,ECG,1,UNKNOWN,true,,
SYNTHETIC-A,1,CHECKOUT,1,UNKNOWN,true,,
SYNTHETIC-B,1,REGISTRATION,1,UNKNOWN,true,,
SYNTHETIC-B,1,BLOOD_DRAW,1,UNKNOWN,true,,
SYNTHETIC-B,1,CHECKOUT,1,UNKNOWN,true,,
```

這只是兩種不同需求的格式示範，假設合成目錄有相同代碼且合成policy明列首末；不表示老師的首末政策已核定，也不會為其他人自動補項。MRI若加入UNKNOWN，在現行F4A的decision-required政策下仍阻擋；不能為了匯入成功改成GENERAL或ABDOMEN。

### 4.3 必要欄位與語法

| 欄位 | 必填／驗證 |
|---|---|
| schemaVersion | JSON整數1；未知／重複keys或其他版本拒絕 |
| manifestId | ASCII英數、減號、底線1～64；不可含patientId／姓名，不可作任意檔案路徑 |
| revision／supersedesRevision | revision為正NUMBER19字串；初版previous=null，後續明確指向前版，不能覆寫同版 |
| sessionId／rulesetId | 正NUMBER19字串；由可信目錄核對關聯，不能只信metadata字面 |
| versionCode／rulesetRowVersion | 版本代碼<=64CHAR、rowVersion為非負NUMBER19字串；精確對同版definition/context |
| policyRef | 必填版本化reference；從受控policy registry解析，不接受上傳的自製「approved policy」 |
| sourceDocumentRef | 必填、<=1000CHAR，受控來源登錄識別；對應老師清單或核可管理員需求文件與raw hash，不fetch任意URL |
| dataFile | 固定demands.csv；不接受絕對路徑、../、symlink、archive traversal或遠端位置 |
| patientId | 原值opaque字串，無控制字元／前後空白；用明確DB Charset檢查<=20BYTE，並比對可信主檔快照；不能以姓名猜ID |
| visitOccurrenceNo | 第一個MVP必須字面"1"；不是HTTP retry次數，不自動換新次數 |
| examCode | 精確比對同版EXAM_CODE；不收站號／Offering ID／V1 E001來替代，不靠名稱猜 |
| examOccurrenceNo | 正NUMBER10字串，<=9999999999；不得用Excel浮點數／科學記號或截斷int |
| variantCode | 必填UNKNOWN/GENERAL/ABDOMEN，另驗適用policy與個人來源；enum合法不等於臨床已確認 |
| required | 必填true/false，不接受空值、Y/N、0/1或默認true；由個人來源確認 |
| earliestStartAt／latestEndAt | header必要，空欄代表null，非空ISO-offset／最多微秒且latest>=earliest；"NULL"文字或無offset拒絕，不由SOFT建議推硬窗 |

CSV為嚴格UTF-8，可識別檔首BOM，raw hash仍包含原BOM／換行；使用正規CSV quoting parser，不能split逗號。所有識別碼按字串讀，保留病歷號前導零，不自動trim或正規化Unicode；不執行公式、macro、SQL或檔案指定的程式。不直接解析XLSX；可由管理員先以文字欄位匯出CSV。

工程暫定上限：metadata64KiB、CSV5MiB、10000列、1000人、每人有效需求<=256；超限全批拒絕，不取前N列。這些是可調的資源界限，與必做28類無關。

## 5. 最小版本、核定與發布模型

### 5.1 三種hash分開保存

1. inputRawHash：CSV原bytes SHA-256，保存BOM／換行／原列序證據；metadata另存raw hash。
2. normalizedEntryHash：該人該次的規範化需求正文hash，作DemandSource.Snapshot.contentHash。
3. policy/sourceDocument hashes：由可信registry讀取原內容計算／驗證，不以client聲稱hash或同名檔案充當已核定來源。

建議DEMAND-CANON-1：固定JSON key次序、UTF-8無BOM、null與boolean明示、ID／revision／次數保持字串；需求按examCode的UTF-8 byte序、再按數值examOccurrence排序，時間轉UTC微秒，沒有未知值補造。entry正文至少含source reference、revision、session/RS/version/RS rowVersion、patientId、visitOccurrenceNo、policyRef及requirements。原列定位另存audit，不能因排序而丟失raw來源。

每個logical record保存recordNo、原實體行範圍、原列摘要與entryId關聯；同版raw檔不可被重新換行／重排覆寫，即使normalizedEntryHash相同也須報告來源bytes變更。

### 5.2 儲存與狀態

不改Oracle的最小方案：使用Git外、受控目錄的immutable內容檔＋獨立protected catalog index。reference形如 demand:synthetic-demand-demo/r1/entry-0001，不把病歷號放檔名／URL。index保存內容實際路徑、hash、revision、source/policy證據、catalogGeneration與核定狀態。

狀態草案為STAGED → VALIDATED → APPROVED，另可REJECTED／REVOKED：
- STAGED/VALIDATED可預覽錯誤，不能resolve為confirmed來源。
- APPROVED只由可信核定程序寫入index，記實際操作者、核定者與時間；metadata或CSV不得自行包含生效的confirmed/approvedBy。
- CSV草稿若就是老師的正式來源，也必須明確核定其raw hash；不是因副檔名／寄件者字串就當可信。
- 同(manifestId,revision)同metadata/raw hashes重送為no-op；不同hash回MANIFEST_REVISION_CONFLICT，不能覆寫。
- 改任一需求／policy／RS rowVersion必須新revision＋重新核對。舊版永久可追溯，不默默解析成latest。
- 新版核定後依核准替代政策停用被取代版；預設舊reference不可再供新計畫使用，保留audit。撤銷index狀態與generation更新，以同目錄atomic replace發布；不容許last-known-good成功快取。
- 一批先完成全部驗證與審閱，最後一次atomic index更新可見；中斷只留STAGED，不可半批APPROVED。

這是來源登錄的本機機制，不是Oracle transaction或可抗管理員竄改的WORM稽核。實際目錄ACL、備份、批准角色與保存期限需使用者確認；若未具備可信核定環境，只有合成catalog可以測試，正式provider仍Unavailable。

## 6. 驗證、錯誤與資料不足的處理

採兩層報告：importValid（來源包可解析／可核對）與planningResult（是否可產RegistrationPlan）。來源清單可以先收集，不把來源核定等同RS.APPROVED／Session.OPEN；當RS rowVersion後來變更，來源需新revision重新釘選，不能自動改舊版。

| 檢查 | 代表錯誤／處理（import新碼均草案） |
|---|---|
| 編碼／JSON／CSV／未知欄位／重複header | INVALID_ENCODING、INVALID_IMPORT_SCHEMA、CSV_PARSE_ERROR；不默默替換字元 |
| 目標版本或來源檔／policy無法驗證 | TARGET_CONTEXT_UNVERIFIED、DEFINITION_VERSION_MISMATCH、SOURCE_DOCUMENT_UNVERIFIED、POLICY_UNCONFIRMED |
| 主檔來源不可信／未提供 | PATIENT_MASTER_UNVERIFIED；不能因Seed有同ID就放行 |
| 主檔已核對且確實無ID | PATIENT_NOT_FOUND；不自動INSERT PATIENT、不按姓名找最近匹配 |
| 同patient/visitOcc/examCode/examOcc重複 | DUPLICATE_DEMAND_ROW；即使兩列完全一樣也拒絕，不靜默去重 |
| exam不存在／使用站號或V1 ID | UNKNOWN_EXAM；必須明確核可mapping後才可轉換，不由位置／名稱推論 |
| 空人需求或未列該人 | EMPTY_REQUIREMENTS／DEMAND_SOURCE_UNAVAILABLE；不加入全部目錄或製造首末湊數 |
| 首末政策／需求不足 | FIRST_LAST_POLICY_UNCONFIRMED／FIRST_LAST_REQUIREMENT_MISSING；維持F4A無auto-fill |
| variant／HARD前置 | 沿F4A的INVALID_VARIANT、VARIANT_POLICY_UNCONFIRMED／DECISION_REQUIRED、HARD_* blockers；不把SOFT當硬性限制 |
| 同版不同內容／來源已撤銷 | MANIFEST_REVISION_CONFLICT、SOURCE_REVOKED／SUPERSEDED、HASH_MISMATCH |
| MVP不支援Visit層來源 | VISIT_OCCURRENCE_UNSUPPORTED／VISIT_METADATA_UNSUPPORTED；不得暗中略過 |

報告包含batchId、recordNo、欄位路徑、code、固定說明與嚴重度。可在受權管理畫面顯示相應資料供修正，但一般log／Git報告不輸出姓名、完整個人清單或私有檔案路徑。所有錯誤全批阻擋發布，SOFT只提示、不強迫改需求。

沒提供可信PATIENT快照時，可以通過格式dry-run，但不能宣稱已完成主檔核對或發布真來源。第一階段以合成主檔fixture驗證，不需要連Oracle；未來正式存在性可用另行授權的唯讀provider或經核實export，不放寬V1全域名冊權限。

## 7. 接入現有 RegistrationPlan

### 7.1 可直接沿用的契約

DemandSource.Query(reference,sessionId,rulesetId,versionCode,patientId)；Snapshot還需revision/contentHash/rulesetRowVersion/confirmed/requirements。

擬議CatalogDemandSource每次resolve：
1. 只查已配置根目錄與protected index，精確reference與目前有效APPROVED狀態；未知、被取代／撤銷、不可讀、壞hash全部不可用，不fallback至Seed／Demo。
2. 重新讀取指定immutable entry，計算normalized hash與index比對，驗資料大小／schema／revision／source/policy證據。
3. 精確比Query與entry的patient/session/RS/version；核對可信context的RS rowVersion與policy reference/hash。
4. 只從entry內容建立Snapshot.requirements，**不能從本次request回填以假裝來源一致**。confirmed只由核定狀態導出，不採用上傳者的boolean。
5. 將此provider明確傳給RegistrationPlanner；預設new RegistrationPlanner()仍為Unavailable，不改產品composition root／Spring wiring。

既有planner已比對來源reference、patient/session/RS/version/RS rowVersion及normalized需求內容，並保留source revision/hash、context policyRef與expected versions。cleartext需求不需放Git，也不需改動F2 GET DTO。

### 7.2 必須補上的接入層邊界

本次盤點確認目前Source契約沒有以下資訊，不能聲稱它已驗過：

| 缺口 | 最小接法 |
|---|---|
| Query/Snapshot沒有Visit occurrenceNo | 未來RegistrationSourceBinding接入層在呼叫planner前驗request.occurrenceNo等於所選entry.visitOccurrenceNo；本MVP只接受"1"。僅把occurrence放reference卻不驗request仍不夠 |
| Snapshot不含Visit releaseAt/dueAt/mobilityProfile | 本MVP不收這些CSV欄位，接入層要求request三者全null；非null回VISIT_METADATA_UNSUPPORTED。擴充時須把它們納入來源契約與比對，不能只驗格式就當有來源 |
| Snapshot不含policyRef/hash | 接入層由可信context與entry/index核對，不能只讓request指定policy。若要通用provider重用，另輪擴充來源證據契約 |
| 無主檔核實port | 匯入器另要求可信PatientIdentityEvidence，預設不可用；planner自己不查PATIENT |
| 無catalogGeneration／撤銷epoch欄 | 接入層捕捉並在resolve／使用計畫前重新驗有效性；既有immutable Plan不能自行撤回，不能把舊Plan當新寫入授權 |

這些接入層／adapter名稱是後續實作草案，本輪沒有新增Java；原F4A可解析NUMBER10大occurrence的能力不代表此最小匯入方案已支援重訪。

純來源匯入與規劃不需要DB DML；正式註冊未來仍須14～16的需求來源持久化、command冪等、write grant、CS／V1 writer隔離與transaction內重驗。檔案核定／hash檢查不能替代DB原子性或權限撤銷。DRAFT註冊、FIRST/LAST自動加入、MRI UNKNOWN一律不因檔案存在就放寬。

## 8. 建議實作順序與驗收

1. 定義合成metadata/CSV與政策／主檔fixture；先做parser/dry-run report，保留raw/canonical hashes與原列定位，不接DB／HTTP。
2. 實作純ImporterValidationResult與ImmutableDemandCatalog模型、嚴格schema／版本／pair驗證；有一錯誤整批不發布。
3. 核定本機發布／ACL／approval規則後，做受控本機publisher與新revision、no-op、衝突、撤銷／原子index測試；正式資料仍禁入Git。
4. 實作CatalogDemandSource與RegistrationSourceBinding（含Visit occurrence/root欄位限制），不修改預設Unavailable；僅用合成composition呼叫既有planner。
5. 測試：兩人不同少數項目、非28類全選、多站不增加Task、漏首末／MRI未知／HARD衝突、SOFT不阻擋、錯版本／錯人／重複列／空資料／亂碼／超限／path traversal、重送／同版變更／撤銷／檔案損壞／半批發布、不同visit occurrence、非null未支援root metadata。
6. 在人工確認來源與provider安全界線後，再另案規劃正式資料讀取及writer；不是本次匯入器順便建立VI/TA。

上述為待實作／待驗收計畫，本輪沒有跑新測試或產生可用manifest。既有618項測試的成功不表示新匯入器已存在或新來源已核定。

## 9. 真正需要人工確認的事項

| 對象 | 需要確認 | 建議及影響 |
|---|---|---|
| 使用者 | 首版來源操作方式、資料保存位置、誰可送件／核定／撤銷 | 先受控本機CSV+metadata與dry-run，不建Web上傳；指定可信管理員與核定者，實際actor不從CSV自報。是否雙人覆核由使用者安排 |
| 使用者 | PATIENT識別以何處為準、外部名冊ID能否對到既有ID | 建議既有PATIENT為唯一主檔；若老師給匿名ID，需核可且受控的明確mapping，不能靠姓名或改ID猜測；先用合成ID驗證 |
| 使用者 | 是否接受第一版單場／每人occurrence="1"／root metadata全null／整批拒絕 | 建議接受以縮小可信來源範圍；若要重訪、個人時間／mobility或局部發布，先擴充契約與來源證據再實作 |
| 使用者 | 正式來源／audit保存及核定期限 | manifest不可覆寫，raw資料在Git外受權保存；若只允許短期資料，需明示歷史追溯／重送限制，不能只留hash就聲稱可還原 |
| 老師或真正的需求核定人 | 每人哪些項目、次數、required與資料來源 | 請提供最小合成個人清單／明確核定來源格式，不是再給28類站點表；不由Codex替老師下醫囑 |
| 老師 | FIRST/LAST是否適用每位受檢者、例外與是否來源明列 | 建議第一版在來源明列且policy核定，不自動補齊；只是已有FIRST/LAST定義仍不足以替每人確認適用性 |
| 老師 | MRI/其他exam的variant與UNKNOWN處理、硬前置需求 | 提供每人的來源及適用政策；未知保持阻擋，不默認GENERAL/ABDOMEN，不因前置自動加入臨床檢查 |

UTF-8、CSV parser、字串型別、hash算法、固定排序、不可變集合、格式上限與fail-closed程式細節可由Codex處理，不需老師決定。容量、PET位置、完整移動矩陣不是「匯入個人清單」的必要新資料，不應因此阻擋純來源準備或要求老師重做全部排程資料。

## 10. 本輪保留與檢查範圍

未讀正式Oracle資料、未執行Seed／Checkpoint匯入或Migration、未修改Java／React／Android／Schema／資料、未建立HTTP、未啟用writer、未commit/push/PR。只新增20文件；保留91da0b0、F3與14～19內容。本輪檢查JSON/CSV示例及文件一致性，不把設計說明當實作或正式驗收。

相關依據：[02C來源manifest](../phase-02c/01-source-manifest.md)、[V1測試資料整理](../integration/03_test_data_cleanup.md)、[F4交易／持久化草案](15_visit_task_transaction_plan.md)、[writer隔離](16_v1_v2_writer_isolation.md)、[F4A實作](18_registration_planner_implementation.md)。
