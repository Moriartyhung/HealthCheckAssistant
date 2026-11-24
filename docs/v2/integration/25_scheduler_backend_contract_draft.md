# Spring Boot 與 Python OR-Tools 排程介接草案

日期：2026-11-10（Asia/Taipei）。F4-C已保存於本機Commit 933b2774bce1a234fae93f141e5122cda5d6fb03。
本文件及 scheduling Java屬於後續**未提交、未核定草案**，contractVersion=draft1僅供本機合成測試，不是已協調完成的正式API版本。

## 1. 介接範圍及確定／待確認界線

另一位組員的feature/v2-ortools-prototype／scheduler-prototype仍獨立開發；本輪沒有讀取或修改其未提交檔案，不假設solver、服務路由、結果驗證或部署已完成。
本輪新增純Java input/result DTO、結構／缺件validator與合成測試；沒有OR-Tools dependency、Python呼叫、HTTP endpoint／client、repository、資料庫寫入或排程發布。
不得用STRUCTURALLY_VALID_DRAFT代表可求解、可行、核定、正式授權或可寫Oracle。

依據：
- docs/v2/phase-02b/production/V2000_001_tables.sql：現有Session、calendar、Visit、Task、definition／resource／travel來源。
- V2000_003_checks.sql：nullable與正數／非負範圍、SOURCE_MINUTES換算、HARD／SOFT shape。
- docs/v2/phase-02a/02-v2-schema-and-erd.md第4～5節，以及07-final-design-validation.md第4.6、G01／G08：PR／PC／PT是V2.1**預留設計**，並非現有資料表；tickSec=1、半開區間[start,end)。
- 02C 01-source-manifest.md：已有43個估計duration、RESOURCE_DEMAND仍NULL，四筆travel只有HINT，PET位置未知；不能用筆數推定排程完整。
- F4-A／F4-C：需求、source revision／hash、approval port、generation與純Plan；沒有正式持久化provider。
- [Google CP-SAT官方文件](https://developers.google.com/optimization/cp/cp_solver)：模型使用整數；OPTIMAL／FEASIBLE／INFEASIBLE／MODEL_INVALID／UNKNOWN狀態語意。未知狀態不能一律當timeout。

未確定的hash canonicalization、baseRevisionHash演算法、目標順序／權重、travel選值／必要路徑推導、shared-resource模型、實際／人工鎖與初始觀察完整shape、solver參數／版本協商、發布流程，均不硬寫成正式政策。

## 2. 後端資料來源與純Java子集

Java位於backend/src/main/java/com/healthcheckassistant/v2/scheduling。
SchedulingInput是既有資料可支持的draft子集；不是目前GET DTO的新版本，也沒有自動將實際Oracle資料匯出到solver。

| JSON群組 | 欄位及來源／語意 |
|---|---|
| envelope | contractVersion、correlationId、snapshotId、inputHash、capturedAt、tickSec；識別／hash生產算法與跨語言版本策略待協調，不由DTO自行生成 |
| session | sessionId、rulesetId、mode、status、startsAt、endsAt、timezoneRegion、rowVersion、stateRev、activeCalRev，來自HC_SESSION／SessionResponse |
| ruleset | rulesetId、versionCode、status、sourceRef／Hash、rowVersion，來自HC_RULESET；APPROVED字樣仍須可信provider核實 |
| calendar | session／ruleset／calRev、status、contentHash、sourceRef、rowVersion，來自HC_CAL_REV；須與activeCalRev一致 |
| proposals | subjectAliasPolicyRef、schedulingPolicyRef、objectivePolicyRef、travelPolicyRef；opaque待決策reference，出現字串不等於已核定policy |
| visits | visit／session／ruleset、subjectRef、occurrenceNo、flowMode／status、mobilityProfile、rowVersion、release／due、initialLocationId、demandSource；大部分來自VI，alias與初始觀察是待核定輸入投影 |
| demandSource | reference／revision／contentHash／catalogHash／generation／approvalStatus／policyRef／policyHash，可由F4C可信registry projection取得；Plan自身尚未保存全部這些證據，不能只靠Plan反推 |
| tasks | task／visit／session／ruleset／examDef、occurrenceNo、variantCode、required、status、時間窗／completedAt、sourceKind、rowVersion，對應HC_VISIT_EXAM；不從歷史完成紀錄產新需求 |
| exams | examDefId、rulesetId、examCode、kind、flowRole、fastingMode／minFastSec，對應HC_EXAM_DEF；不因variant自行核定臨床政策 |
| stations／locations | checkpoint／ruleset／location、sourceRef及location識別；對應HC_CHECKPOINT／HC_LOCATION，不由樓層號猜位置 |
| offerings | offering／ruleset／examDef／checkpoint、sourceMinutes／durationSec／resourceDemand／sourceLine／Ref；SOURCE_MINUTES存在時須精確乘60，不宣稱是實測耗時 |
| capacityWindows | cpWindow／session／ruleset／calRev／checkpoint、opensAt／closesAt、capacity、sourceRef，對應HC_CP_WINDOW |
| offerWindows | offerWindow／context／offering、ALLOW或BLOCK、起訖及來源；空清單表示已確認沒有override，按既有設計繼承CP日曆；null表示未檢查 |
| travelRecords | travel／ruleset、HINT或EDGE、方向／mobility、minSec／maxSec／sourceRef；selectedSec與selectionPolicyRef是V2.1 run「保存本次選值」的draft投影，不會自行選中點／上界 |
| rules | rule／ruleset、type、from／to exam、variant、anchors／lags、localTime、strength／penalty／sourceRef；保留HARD／SOFT，不把建議轉成task硬時間窗 |

PATIENT主檔名稱、身分證／聯絡方式、原始病歷號及私人檔案路徑不需要交給solver。
subjectRef不是已實作的匿名化；正式subject→PATIENT／Visit mapping、alias作用範圍與穩定性仍待核定／授權，沒有自動用patientId代替的fallback。
前置缺口詳24_formal_data_flow_prerequisites.md；正式需求registry／scope exporter／calendar exporter都尚未安裝。

### 2.1 型別、時間、未知值

- ID、revision、rowVersion、stateRev、occurrenceNo保持十進位字串，NUMBER19不轉Java long或JavaScript Number；occurrence按NUMBER10。
- required／candidate.allowed是Boolean，未知保留null；不以空值默認false。
- durationSec、resourceDemand、capacity、travel值使用nullable Long，SECONDS／整數資源單位；未知不是0，也不默認1。
- capacity／duration／resourceDemand正數；travel顯式0可合法。來源calendar空隙才表示關閉，不造0容量列。
- TS(6)用OffsetDateTime保留絕對instant及微秒；solver秒數相對epoch。共同微秒epoch可配整數相對秒，不能任意四捨五入。
- 半開區間[start,end)；calendar和horizon必須正長度，Visit／Task bounds可相等，此時不在結構層假裝有可行解。
- null集合表示未取得／未檢查；明確空集合可表示已確認無資料，是否阻擋依資料種類判斷。
- inputHash／catalogHash等64hex在此驗格式及證據綁定，不是已實作的跨語言canonical hash驗證器。

## 3. 非wire可信證據與DATA_INCOMPLETE

SchedulingValidationEvidence只由可信Java呼叫端提供，不序列化給Python，也不接受Python回傳的approved旗標作來源權威。
其責任為核實scope與source approval、scheduling／objective政策、容量完整覆蓋、實際／人工鎖與初始觀察，以及在核定推導policy下必須具備的有向EDGE與本次travel選值。
預設validate(input)沒有證據，不會回STRUCTURALLY_VALID_DRAFT；其他結構正確時為DATA_INCOMPLETE，本身含非法欄位時仍可為INVALID_INPUT。沒有正式Evidence provider或啟用開關。

證據需與correlationId／snapshotId／inputHash及實際immutable snapshot一致；只比對上傳者自報hash不代表核實內容。
這個point-in-time比對不替代live來源查詢／撤權，也沒有自動證明Evidence可信或狀態未過期。

| 狀況 | 結果／限制 |
|---|---|
| 起訖、實際日曆、所需duration／demand／capacity／location、required等缺值 | DATA_INCOMPLETE／MISSING_FACT，不造預設值 |
| Ruleset非APPROVED、需求來源未核定／撤銷、日曆非PUBLISHED | DATA_INCOMPLETE；狀態欄位仍需可信provider確認 |
| policy reference或可信核定證據不足、目標權重未確認 | DATA_INCOMPLETE；不將null penalty補成0 |
| 只有HINT，或缺正確方向／mobility EDGE | DATA_INCOMPLETE；不生成反向、同樓層0或中點 |
| 必要edge集合尚未由核定policy導出 | DATA_INCOMPLETE；非空travel清單不能證明完整 |
| 必要EDGE缺selectedSec／selectionPolicyRef／可信matching選值 | DATA_INCOMPLETE；所有已提供的非null selectedSec（即使該EDGE不在必要集合）均須符合非負範圍與min/max，錯值或矛盾為INVALID_INPUT；未用EDGE的null選值不自行補造 |
| 未知schemaVersion／tick或無法無損映射的時間粒度 | 阻擋draft，不猜轉換規則 |
| duplicate ID／natural task key、父資源跨場／跨版、非法數值／區間 | INVALID_INPUT，報明確code與field |
| override清單明確空、未用到的offering缺duration | 不因此誤報缺件；仍須確認所選任務對應的營運資料 |
| 所有已實作結構與可信caller證據通過 | 只能STRUCTURALLY_VALID_DRAFT，沒有canSchedule／canPublish權限含意 |

validator沒有求解capacity累積、日曆union／intersection、G01／G08、候選生成、可行性、完整路徑推導或臨床政策。
實際／人工lock細項、初始觀察provenance與objective components尚未有安全完整wire shape；目前只有caller attestation，**所以此Java子集不是完整self-contained營運solver輸入**。
正式服務整合前必須補齊並共同核定這些欄位與獨立結果驗證。

### 3.1 合成input shape範例

以下只展示draft1欄位與型別；所有hash是合成佔位，並非實際求得的snapshot hash。單一NORMAL任務也不是老師現場規則。沒有可信Java evidence時必然DATA_INCOMPLETE，不能送去正式服務。

```json
{
  "contractVersion": "draft1",
  "correlationId": "synthetic",
  "snapshotId": "snapshot-1",
  "inputHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "capturedAt": "2026-11-10T07:00:00+08:00",
  "tickSec": 1,
  "session": {
    "sessionId": "9007199254740993",
    "rulesetId": "2",
    "mode": "LIVE",
    "status": "DRAFT",
    "startsAt": "2026-11-10T08:00:00.123456+08:00",
    "endsAt": "2026-11-10T09:00:00.123456+08:00",
    "timezoneRegion": "Asia/Taipei",
    "rowVersion": "0",
    "stateRev": "0",
    "activeCalRev": "1"
  },
  "ruleset": {
    "rulesetId": "2",
    "versionCode": "synthetic-v1",
    "status": "APPROVED",
    "sourceRef": "synthetic-source",
    "sourceHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
    "rowVersion": "0"
  },
  "calendar": {
    "sessionId": "9007199254740993",
    "rulesetId": "2",
    "calRev": "1",
    "status": "PUBLISHED",
    "contentHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
    "sourceRef": "synthetic-calendar",
    "rowVersion": "0"
  },
  "proposals": {
    "subjectAliasPolicyRef": "synthetic-alias",
    "schedulingPolicyRef": "synthetic-policy",
    "objectivePolicyRef": "synthetic-objective",
    "travelPolicyRef": "synthetic-travel"
  },
  "visits": [
    {
      "visitId": "3",
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "subjectRef": "synthetic-alias-1",
      "occurrenceNo": "1",
      "flowMode": "ADVANCED",
      "status": "PLANNED",
      "mobilityProfile": "WALK",
      "rowVersion": "0",
      "initialLocationId": "10",
      "demandSource": {
        "reference": "synthetic-demand",
        "revision": "1",
        "contentHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "catalogHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "generation": "1",
        "approvalStatus": "APPROVED",
        "policyRef": "synthetic-demand-policy",
        "policyHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      }
    }
  ],
  "tasks": [
    {
      "taskId": "4",
      "visitId": "3",
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "examDefId": "5",
      "occurrenceNo": "1",
      "variantCode": "GENERAL",
      "required": true,
      "status": "PENDING",
      "sourceKind": "LIVE",
      "rowVersion": "0"
    }
  ],
  "exams": [
    {
      "examDefId": "5",
      "rulesetId": "2",
      "examCode": "SYN",
      "kind": "EXAM",
      "flowRole": "NORMAL",
      "fastingMode": "UNKNOWN"
    }
  ],
  "stations": [
    {
      "checkpointId": "6",
      "rulesetId": "2",
      "locationId": "11",
      "sourceRef": "synthetic-station"
    }
  ],
  "locations": [
    {
      "locationId": "10",
      "rulesetId": "2"
    },
    {
      "locationId": "11",
      "rulesetId": "2"
    }
  ],
  "offerings": [
    {
      "offeringId": "7",
      "rulesetId": "2",
      "examDefId": "5",
      "checkpointId": "6",
      "durationSec": 60,
      "resourceDemand": 1,
      "sourceRef": "synthetic-offering"
    }
  ],
  "capacityWindows": [
    {
      "cpWindowId": "8",
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "calRev": "1",
      "checkpointId": "6",
      "opensAt": "2026-11-10T08:00:00.123456+08:00",
      "closesAt": "2026-11-10T09:00:00.123456+08:00",
      "capacity": 1,
      "sourceRef": "synthetic-capacity"
    }
  ],
  "offerWindows": [],
  "travelRecords": [
    {
      "travelId": "9",
      "rulesetId": "2",
      "recordKind": "EDGE",
      "fromLocationId": "10",
      "toLocationId": "11",
      "mobilityProfile": "WALK",
      "minSec": 0,
      "maxSec": 0,
      "sourceRef": "synthetic-travel",
      "selectedSec": 0,
      "selectionPolicyRef": "synthetic-travel"
    }
  ],
  "rules": []
}
```

## 4. 求解結果草案與未實作驗證

SchedulingResult僅是V2.1設計詞彙。沒有PR／PC／PT資料表、ID allocator或發布實作。
Result envelope echo contractVersion／correlationId／snapshotId／inputHash。
PlanRun包含run／session／ruleset／calendar、parentRun、epoch／horizon／tick、inputSchemaVersion／hash、solverVersion、baseStateRev／baseRevisionHash、solve／publish status、objective／travel policy references、nullable BigDecimal objectiveValue／bestBound。
Candidate包含run/task/visit/session/ruleset/exam/offering、windowNo、秒數界線／duration／demand、Boolean allowed及exclusionReason。
TaskAssignment包含run/task/visit/candidate、checkpointId、orderNo、startSec／endSec、lockKind。checkpointId是offering→station投影的draft便利欄位，未建立DB FK或自行驗證。

solver原生status為OPTIMAL／FEASIBLE／INFEASIBLE／MODEL_INVALID／UNKNOWN；NOT_RUN是後端設計狀態，不是solver已跑。
UNKNOWN可能是搜尋／資源等限制，不能無條件變成TIMEOUT；只有實際觀察到deadline才記SOLVER_TIMEOUT。
PublishStatus=DRAFT／PUBLISHED／SUPERSEDED／REJECTED只是預留詞彙，enum存在不代表可發布。

SafeFailure只有code及correlationId：
DATA_INCOMPLETE、INVALID_INPUT、UNSUPPORTED_CONTRACT、STALE_SNAPSHOT、SOLVER_TIMEOUT、SOLVER_FAILED、RESULT_REJECTED。
不攜帶stack trace、SQL、Python stderr、私人路徑、個資或自動retry決策。

以下是**未執行**的合成結果形狀，不是OR-Tools成功證據，也不是可寫Oracle的指令；run／candidate／planTask IDs僅為展示。objective components／目標順序、參數、版本協商及實際DB ID映射仍待確認。

```json
{
  "contractVersion": "draft1",
  "correlationId": "synthetic",
  "snapshotId": "snapshot-1",
  "inputHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "run": {
    "runId": "900",
    "sessionId": "9007199254740993",
    "rulesetId": "2",
    "calRev": "1",
    "parentRunId": null,
    "epochAt": "2026-11-10T08:00:00.123456+08:00",
    "horizonSec": 3600,
    "tickSec": 1,
    "inputSchemaVersion": "draft1",
    "inputHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
    "solverVersion": "synthetic-example-not-executed",
    "baseStateRev": "0",
    "baseRevisionHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
    "solveStatus": "FEASIBLE",
    "publishStatus": "DRAFT",
    "objectivePolicyRef": "synthetic-objective",
    "travelPolicyRef": "synthetic-travel",
    "objectiveValue": null,
    "bestBound": null
  },
  "candidates": [
    {
      "candidateId": "901",
      "runId": "900",
      "taskId": "4",
      "visitId": "3",
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "examDefId": "5",
      "offeringId": "7",
      "windowNo": "1",
      "earliestSec": 0,
      "latestEndSec": 3600,
      "durationSec": 60,
      "demand": 1,
      "allowed": true,
      "exclusionReason": null
    }
  ],
  "assignments": [
    {
      "planTaskId": "902",
      "runId": "900",
      "taskId": "4",
      "visitId": "3",
      "candidateId": "901",
      "checkpointId": "6",
      "orderNo": "1",
      "startSec": 0,
      "endSec": 60,
      "lockKind": "NONE"
    }
  ],
  "failure": null
}
```

結果DTO目前沒有獨立result validator。未來必須在後端驗證：
1. 有界／strict JSON、schema/version、correlation/run與保存的snapshot一致；拒絕未知或跨run識別。
2. inputHash、base revisions、task／Visit rowVersion、calendar／ruleset／source／policy hashes、demand與scope generation符合可信原snapshot；不採信solver宣稱的approval。
3. candidate屬於本次允許集合且offering／station／task／variant／window一致；Python產生的識別不能直接當DB ID授權。
4. 每個必做task恰一assignment，不重複／不漏；optional選取須核定policy；取消／實際完成／進行中與manual lock不能被重寫。
5. start／end整數秒在horizon內，duration相符；同人不重疊、首末／HARD前置／variant／travel、容量全時線與service window、實際鎖定成立。
6. SOFT偏離與objective components可重算；權重／順序未知則不宣稱目標正確。CP-SAT整數域／目標加總溢位檢查亦待model builder實作。
7. FEASIBLE／OPTIMAL也只能成為未發布候選；INFEASIBLE／UNKNOWN／MODEL_INVALID／timeout／錯誤不覆蓋既有計畫。

## 5. Spring Boot ↔ 獨立Python服務：未來流程提案

本輪沒有呼叫原型或建立服務路由。以下是待雙方核對的邊界，**不是已存在API**：
1. Backend在一致snapshot中收集已授權session／ruleset／VisitTask、有效需求核定、calendar、operational data、locks及觀察，記錄完整輸入與所有版本。
2. 本validator先擋缺件，再完成尚未實作的G01/G08／coverage／候選／policy準備；沒有正式trusted provider時不呼叫solver。
3. 以明確schemaVersion的JSON呼叫獨立、allowlist設定的內部solver服務；資料不得指定任意URL／Python檔名／module，禁止pickle／任意命令。Python不拿Oracle憑證或直接查正式資料。
4. 以correlationId、snapshotId、inputHash識別請求；payload大小、CPU／memory、wall-clock budget、取消／結果大小及保留期限都須明確配置，不填虛構production數值。
5. endpoint、同步bounded POST或job式202／status／cancel協定、TLS與service identity由雙方另定；不是Spring Boot正式排程發布API。本輪無HTTP client或auth實作。
6. 運輸deadline／網路失敗與solver語意分開。timeout不能當無解；重試只限明確冪等協議與同snapshot，不以新狀態重用舊run。
7. Backend執行第4節獨立驗證，通過仍先保留候選，等待人工／正式發布流程。

## 6. 防止過期結果寫Oracle：設計而非本輪功能

未來export必須保存完整snapshot，而非只有hash：
SE rowVersion／stateRev、RS version／rowVersion／source hash、active CA rev／hash／rowVersion、每個VI／TA rowVersion、demand catalog／entry hash及approval generation、scope／writer generation、policy references／hashes、locks／觀察版本。

發布前必須重新取得正式授權、需求核定及writer ownership；以一致鎖序、CAS及同一DB交易核對當下版本，再寫PlanRun／Candidate／Assignment並切active plan／stateRev；任一不同回STALE_SNAPSHOT且不部分寫入。
V2.1 tables／FK與publish journal尚未部署，V1舊DML也尚未受DB fence約束。因此即使回傳hash與stateRev相符，也不能繞過owner／credential隔離而聲稱可安全寫入。
本輪完全沒有Oracle repository／DML／Migration，source snapshot或DTO不是write grant。

## 7. 待共同確認項目

| 對象 | 決策 | 建議與影響 |
|---|---|---|
| 使用者／Python組員 | schemaVersion／錯誤envelope、candidate生成／ID與result責任、同步或job transport | 先用此draft1及雙方合成fixtures對照，先不綁任一尚未提交檔案；結果驗證權留Backend，原型不持DB credentials |
| 使用者／Python組員 | inputHash／baseRevisionHash的raw bytes或canonical演算法與範圍 | raw UTF-8 snapshot較易精確重播但序列化需完全保存；canonical可跨語言但需固定排序／數字／時間／排除自參照欄位；未核定前不聲稱hash producer已存在 |
| 老師／使用者 | 每人需求、variant、FIRST／LAST及HARD條件 | 明列可追溯來源；未確認不得自動補項、從28類或歷史完成推導 |
| 老師／營運人員 | 實際日期／ends、capacity／resource units、location／mobility、初始觀察與必要有向路徑 | 提供已核實資料及來源；估計duration與HINT不等於完整實際營運資料 |
| 老師／Python組員 | travel範圍選值、同地點策略、必要edge推導、shared resources | 先核定政策並提供明確選值／coverage證據，不能以對稱／同樓層0／中點代替 |
| 老師／使用者 | SOFT weights或lexicographic順序、optional task選取、DRAFT時是否可準備／執行排程 | 此draft只支援明確numeric penalty的結構；其他方式另定版本／映射，null不能默認0；結構通過不改現行營運gate |
| 使用者／DBA | 正式IdP／grant、writer fence、V2.1 DDL／核定與發布交易 | 先完成24文件前置缺口與隔離驗收，再規劃正式service；不因本機prototype可跑而啟用正式讀寫 |

本輪測試與建置結果見26_scheduler_contract_test_results.md。不得將此草案當正式需求核定、服務完成或已發佈排程。