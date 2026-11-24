# Phase 02F-4C：離線個人檢查需求匯入

日期：2026-11-08，Asia/Taipei。
基底：PR #9 merge 2a44e50ea87cb8f77093754991a07b2da6569f79。
分支：feature/v2-phase02f4c-demand-import。

## 1. 完成範圍與安全邊界

依文件20實作受控本機 JSON＋CSV 解析、dry-run、不可變個人需求 Catalog、版本比較、外部核定／撤銷 port、DemandSource Adapter 及 RegistrationPlan 接入 wrapper。
這是可呼叫與測試的純 Java 功能，不是正式上傳服務、核定系統或資料庫 importer。
沒有修改既有 F4-A／F3 類別，沒有 Spring bean、HTTP endpoint、JDBC、Migration、Oracle DML、正式身分來源或前端變更。

預設 new RegistrationPlanner() 仍使用 UnavailableDemandSource；new CatalogDemandSource()／new CatalogRegistrationPlanner() 亦拒絕。
沒有把測試 fixture、V1 歷史完成紀錄、站點目錄或全部28類項目轉成任何人的正式需求。

來源流程：
檔案＋可信驗證快照 → dryRun → 全批 VALIDATED Catalog → 外部可信流程核對 revision／人工核定 → DemandCatalogAccess → CatalogDemandSource → CatalogRegistrationPlanner → 純 RegistrationPlan。
匯入成功只表示驗證通過，必有 SOURCE_NOT_APPROVED 警告，不會自行變成 APPROVED。

## 2. 輸入包與 schemaVersion 1

固定檔名 manifest.json、demands.csv；Path API 不讀 metadata 指定的其他路徑，不抓 URL，不寫入檔案。
檔案為嚴格 UTF-8，可有檔首 BOM；raw SHA-256 包含原 BOM、換行及結尾 newline。
JSON 拒絕重複／未知欄位、錯誤型別、尾隨 JSON；CSV 使用 quoting parser，支援逗號、雙引號跳脫及 quoted multiline，不以 split 解析資料列。
兩個有界 byte[] 輸入會先複製，再解析與計算 hash，避免呼叫端修改共享陣列。

相對於文件20的格式草案，新增必填 dataSha256，宣告 CSV 原始 bytes 的 SHA-256；必須同時符合實際檔案及獨立 Evidence.dataSha256，不是上傳者自報即可信。

以下全部為合成資料。CSV 範例採 UTF-8 無 BOM、LF、最後一列有 LF 時，hash 如下；改用 CRLF、BOM 或其他 bytes 必須重新計算。

```json
{
  "schemaVersion": 1,
  "manifestId": "synthetic-demo",
  "revision": "1",
  "supersedesRevision": null,
  "sessionId": "9007199254740993",
  "rulesetId": "2",
  "versionCode": "synthetic-v1",
  "rulesetRowVersion": "7",
  "policyRef": "synthetic:explicit-policy-v1",
  "sourceDocumentRef": "synthetic:teacher-list-v1",
  "dataFile": "demands.csv",
  "dataSha256": "0fa91dc6b6fedf640816211525ae66c670fd860fabe6c22b425f9f7490283812"
}
```

```csv
patientId,visitOccurrenceNo,examCode,examOccurrenceNo,variantCode,required,earliestStartAt,latestEndAt
00001,1,FIRST,1,UNKNOWN,true,,
00001,1,A,1,UNKNOWN,true,,
00001,1,LAST,1,UNKNOWN,true,,
00002,1,FIRST,1,UNKNOWN,true,,
00002,1,B,1,UNKNOWN,true,,
00002,1,LAST,1,UNKNOWN,true,,
```

FIRST／A／B／LAST 僅對應合成測試目錄，不能代替老師核定的檢查來源；實際需求是 CSV 明列的項目，不自動補首末或其他項目。

| 欄位 | 限制 |
|---|---|
| manifestId | ASCII 英數、_、-，1～64；來源識別，不放個資 |
| revision | 正1～19位十進位字串，不接受數字型別、前導零、科學記號 |
| supersedesRevision | revision 1 必須 null；較新版須為較小的正revision，並精確符合可信 Evidence |
| sessionId／rulesetId | 正1～19位十進位字串；精確比對可信 RegistrationContext |
| versionCode／rulesetRowVersion | 代碼最多64字元／非負NUMBER19字串；精確比對 context |
| policyRef／sourceDocumentRef | 非空、最多1000字元；精確比對可信 policy／來源證據，非任意檔案或URL |
| dataFile／dataSha256 | 固定 demands.csv／64位hex SHA-256 |
| patientId | opaque原值，保留00001等前導零；不得有前後空白或控制字元；依已配置 Charset 編碼最多20 bytes，且存在可信主檔快照 |
| visitOccurrenceNo | 本 MVP 固定字面1；重訪未核定 |
| examCode／examOccurrenceNo | 精確同版定義代碼／正NUMBER10字串；不能用站點或V1項目代碼猜映射 |
| variantCode | UNKNOWN／GENERAL／ABDOMEN，另須符合明確policy；MRI UNKNOWN 可被 decision-required 阻擋 |
| required | 僅字面 true／false，無默認值，不接受Y/N、0/1或空值；false原樣保留 |
| earliestStartAt／latestEndAt | 空欄為null；非空須 ISO offset、最多微秒、合法範圍且時間窗不倒置 |

## 3. 驗證與 dry-run 報告

入口：
- PatientDemandImporter.dryRun(Path directory, Evidence evidence)
- PatientDemandImporter.dryRun(byte[] metadata, byte[] csv, Evidence evidence)

Evidence 是可信 Java 呼叫端提供的不可變快照，不從 JSON／CSV 解析。包含 RegistrationContext、已核實主檔 ID set、patientMasterVerified、預期 manifest/revision/前版、CSV raw hash、sourceDocumentRef。
旗標只表示呼叫端已核實主檔，不代表醫療需求已核定；目前沒有正式 Evidence provider，不新增允許正式來源的環境開關。

Report 包含 catalog Optional、errors、warnings。
Issue 提供 code、field、recordNo、startLine、endLine 及固定 message()；不附患者值、原列、例外／私人路徑。
recordNo 是含 header 的 logical record 序號，第一筆資料通常為2；行號是原實體行範圍，quoted multiline 可跨行。
任何錯誤都令 catalog 為空，不能部分發布；SOFT 只警告、不改需求、不阻擋有效 Catalog。

| 類型 | 代表阻擋／警告 |
|---|---|
| 檔案／schema／編碼 | INVALID_IMPORT_SCHEMA、INVALID_ENCODING、CSV_PARSE_ERROR、UNSAFE_IMPORT_PATH、IMPORT_IO_ERROR |
| 信任與來源 | TARGET_CONTEXT_UNVERIFIED、PATIENT_MASTER_UNVERIFIED、SOURCE_DOCUMENT_UNVERIFIED、DEFINITION_VERSION_MISMATCH、DATA_HASH_MISMATCH |
| 需求 | UNKNOWN_PATIENT、INVALID_PATIENT_ID、UNKNOWN_EXAM、INVALID_REQUIREMENT、DUPLICATE_DEMAND_ROW、INVALID_VISIT_OCCURRENCE、EMPTY_REQUIREMENTS |
| policy／規則 | POLICY_UNCONFIRMED、INVALID_VARIANT、VARIANT_POLICY_UNCONFIRMED、VARIANT_DECISION_REQUIRED、VARIANT_NOT_ALLOWED、FIRST_LAST_*、HARD_* |
| 報告 | SOFT_RULE_NOT_ENFORCED、TIMING_NOT_EVALUATED、SOURCE_NOT_APPROVED、DIAGNOSTIC_LIMIT_REACHED |

限制：metadata 64KiB、CSV 5MiB、10000資料列、1000人、每人256項；全批超限拒絕。
診斷每個列表最多1001項，達上限以 DIAGNOSTIC_LIMIT_REACHED 提示；warning上限不會把SOFT變成HARD，仍完成來源驗證，並保留 SOURCE_NOT_APPROVED。
Path API 拒絕檢出的 symlink 並使用 NOFOLLOW_LINKS 開固定檔案；Windows symlink建立未實測。輸入目錄仍須受控ACL，不能宣稱抵擋具目錄修改權者的所有檔案競態。

## 4. 不可變 Catalog 與 hash

DemandImportModel 的 Manifest／Entry／Catalog／Evidence／Report 使用 records 與集合防禦性複製。
Catalog.entries 以不含patientId的 reference 為key，例如 demand:synthetic-demo/r1/entry-0001。
每筆 Entry 保存patientId、visitOccurrenceNo、來源需求、contentHash，以及record／實體行範圍／原列rawHash。包含個資的主要物件 toString 已遮蔽；不得將完整 Catalog 序列化到一般log或Git。

- metadataRawHash、csvRawHash：原始bytes SHA-256。
- DEMAND-CANON-1 entryHash：固定JSON key次序、UTF-8排序examCode，再依數值examOccurrence；ID與次數保持字串，boolean／null明示，時間轉UTC固定微秒。包含來源、revision、context、patient與需求，不含raw hash，因此同需求重排／換行可保持entryHash。
- policyHash：固定排序核對 policy 全部語意，不能只信同名reference。
- catalogHash：綁定manifest、metadata／CSV raw hash、policyHash、全部entry identity／contentHash及audit locations。原bytes或audit變動會改變catalogHash。

DemandCatalogRevisionGuard.check(candidate, Optional<Catalog> current) 只做純比較：
- 明確已知無歷史時才接受revision1；null history視為未知並拒絕。
- 同版同catalogHash為REPLAY；同版不同內容為MANIFEST_REVISION_CONFLICT。
- 新版必須較大且supersedesRevision精確指current，不能降版或猜latest；同manifest不能移至另一場次／ruleset／versionCode。
- 驗全部entry與外層hash，無發布、覆寫、撤銷或自動核定副作用。
外部正式registry未實作；未來啟用／取代版本前必須整合這些檢查及可信核定流程。

## 5. DemandSource 與 RegistrationPlan 接法

DemandCatalogAccess 是外部可信 port，current(manifestId,revision) 回傳 Optional<View>。
View 帶 Catalog、VALIDATED／APPROVED／REVOKED／SUPERSEDED、generation、approvedCatalogHash。
沒有內建可核定正式來源的實作；unavailable() 永遠空。測試內的合成Registry不是正式核定流程。

CatalogDemandSource 每次 resolve：
1. 解析精確reference，載入可信view；只接受APPROVED及有效generation／pinned hash。
2. 重驗整批Catalog所有entry、可信主檔與編碼、唯一病人、行數上限、需求與digest，核對query的patient／session／ruleset／version及live Evidence的rowVersion、policy與raw hash。
3. 重讀Evidence及最後的registry；撤銷、被取代、不可用、內容或generation變化都拒絕，不使用last-known-good cache。
4. Snapshot.requirements只來自Catalog，confirmed只由可信port狀態導出，不採用request或檔案宣稱。

CatalogRegistrationPlanner 包住既有Planner：
- 限visitOccurrenceNo=1，releaseAt／dueAt／mobilityProfile全null；來源未涵蓋的root欄位不得自行接受。
- 核對傳入context與live Evidence一致，規劃前／後檢查來源及generation；變化時丟棄plan。
- 回傳 Result(plan、sourceBlockers、既有blockers、warnings)，不修改原F4-A契約。
- 既有HARD／SOFT、版本、APPROVED Ruleset與OPEN／LIVE Session規則保留；DRAFT可以收集清單但不能產正式登記計畫。
- 來源核定、Ruleset核可、場次開放各自獨立，不因CSV存在就改readiness。

可用測試驗證的路徑為 PatientDemandCatalogIntegrationTest：真實parser → Catalog → 測試專用合成核定port → Adapter → Planner。
未核定／撤銷／跨病人／DRAFT均拒絕；兩人只取得各自三個明列需求，不增加到28類。
這個純Plan沒有寫入權限；來源撤銷不能讓已取出的Java物件消失。未來writer必須在交易內重驗來源、核定及generation，離線兩個port的前後重讀不能代替資料庫原子性。

## 6. 檔案與實作順序

新增Java共7份：
- DemandImportModel.java：不可變模型與報告。
- PatientDemandImporter.java：有界file／bytes解析、驗證與dry-run。
- DemandImportHashes.java：raw／canonical／policy／Catalog hash。
- DemandCatalogRevisionGuard.java：純revision／衝突比較。
- DemandCatalogAccess.java：可信核定／撤銷查詢port。
- CatalogDemandSource.java：即時驗證來源adapter。
- CatalogRegistrationPlanner.java：root來源綁定與規劃前後重驗。

新增測試／fixture共8份：PatientDemandImporterTest、PatientDemandImporterHashTest、DemandImportFixtures、CatalogDemandSourceTest、CatalogRegistrationPlannerTest、CatalogAdapterFixtures、DemandCatalogRevisionGuardTest、PatientDemandCatalogIntegrationTest。
全部位於 backend/src/main 或 test/java/com/healthcheckassistant/v2/registration，不更動前端、既有F3／F4A、Schema或主程式composition。
順序為：共享模型及parser回歸 → 嚴格需求／hash驗證 → revision guard → approval port與adapter → 真實parser到Planner整合 → 邊界review與離線回歸／package。

## 7. 尚待人工核定

| 對象 | 決定／資料 | 建議及影響 |
|---|---|---|
| 使用者 | 正式資料送件、核定／撤銷角色、是否雙人覆核、ACL／保存／稽核 | 先受控本機dry-run；未核定前不要安裝正式Evidence或approval provider；後續再做受控持久化registry與atomic發布 |
| 使用者 | PATIENT主檔與外部匿名ID mapping | 以既有主檔為準，明確受控mapping，不靠姓名／歷史完成紀錄猜測 |
| 使用者 | 是否擴充重訪、個人Visit時間／mobility、局部發布 | 本版occurrence1、root欄位null、全批通過；擴充先更新來源契約與證據 |
| 老師／需求核定人 | 每人實際項目、次數、required、FIRST／LAST適用性、MRI variant及HARD前置 | 提供明列且可追溯清單／policy；UNKNOWN或不足資料保持阻擋，不自動加項、不替老師決定 |
| 使用者／老師 | 正式來源revision、替代生效時機與核定證據 | 純guard不做狀態切換；新版核定與舊版撤銷／SUPERSEDED需由可信流程原子處理 |

正式Evidence／核定provider、持久化index／publisher、V1／V2 writer隔離及Visit／Execution交易都不在本階段；不開啟V2正式讀寫。