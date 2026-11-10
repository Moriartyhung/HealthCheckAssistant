# Java scheduler v0.2 stage1 implementation and verification

日期：2026-11-10。基底d605519f0167d4fde1a410ee259e7bec2c2715f8，feature/v2-phase02f4c-demand-import。只實作離線SYNTHETIC交換／結構驗證，不代表正式技術提案已核定為營運政策。27～30原契約未修改；既有draft1、V1、正式授權、HTTP、Oracle與前端未改。

## Implementation

獨立backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/：
- UnifiedSchedulingInput / UnifiedSchedulingResult：immutable DTO，envelope typed accessors，payload/result tree均defensive copy；其nested fields由closed schema驗證，不是新增Spring HTTP DTO或全nested typed Java domain。
- StrictSchedulerJsonReader：strict UTF-8、重複鍵（含escape後同名）、NaN/Infinity、非整數lexeme、bool冒充int、未知欄位、trailing JSON、lone surrogate拒絕；2MB bytes、128depth、4096string、100000token等本機防耗盡上限，不是正式服務資源核定。
- SchedulerSchema：執行共享schema使用的type/properties/required/additionalProperties/items/min/max/length/pattern子集，不宣稱通用JSON Schema引擎；portable schema放shared-contract-fixtures/hc-scheduler-0.2/schema，classpath copies由測試逐byte核對。
- SchedulerContractHashes：JCS安全整數子集（不接受浮點）、UTF16 key排序、字串不normalize、lowercase SHA256；snapshot facts白名單、input明列envelope及完整payload、baseRevision獨立hash，無自參照。
- SchedulerTimeBounds：raw TS(6)語法先檢查、7位包括尾0拒絕、epoch/Instant/offset/region/horizon精確檢查、整秒轉換與跨午夜/DST還原，不捨入105秒或45秒。
- SchedulerCandidateValidator：ID/natural key／subject唯一、Task/Visit/Exam/Station/Offering/Candidate/context、source refs、L/U、capacity來源正值／不重疊、effective window聯集連續覆蓋且不因capacity變動切斷、保守有向travel coverage、selected/required consistency。
- SyntheticSelectionEvidence：non-wire、預設unavailable的合成選做核實port；payload自報ref不能自行核定，正式資料類別一律拒絕。解析成功不代表可信Snapshot或資料授權，沒有新provider/bean/API。
- readResult(bytes,input)只做原input metadata/hash/baseRevision與assignment參照基本binding；不是完整獨立結果驗收器。

## Shared fixtures

正式採文件29/30指定的shared-contract-fixtures/hc-scheduler-0.2/，未採另建docs/.../fixtures路徑。10個案例家族、30個input子案：
F01正常與手工feasible result；F02重複occurrence/natural key；F03未決／非法／缺證據／明確合成核實選做；F04跨位置candidate與父資源錯；F13文件指定660秒跨午夜；F14共同微秒與非整秒；F15offset不符與DST重複當地時間不同instant；F17各層hash、duplicate/escaped duplicate keys與4個Unicode canonical vectors；F22bool/型別/ID/數字lexeme/NaN/未知欄位/0capacity；F28epoch/session/capturedAt七位尾0拒絕。
逐檔目的、expectedStatus/code、raw SHA256、精確hashScopeRef與Java/Python各自執行責任列manifest.json。資料全SYNTHETIC，ID是隔離合成十進位字串。F04 solver強制選站等同家族後續子案未實作，不能宣稱完整30家族完成。fixture F31/F32未猜補。

## TDD and verification

先建立tests與minimal throwing stubs，看到缺功能造成RED；後續證實並修正：time field Set重複、optional自報核定、NaN診斷、CHECK_FAILED帶assignment、baseRevision/task binding、未知objective；fresh review另找4項Important（capacity overlap、gap coverage、solver limits、nullable objective），均新增RED再修GREEN。不是刪除或放寬既有測試。
Java17、cached Maven3.9.11，命令：
`mvn -o -Dtest=SharedFixtureContractTest,SchedulerBoundaryTest,SchedulingContractTest,V2VisitScopeConfigurationTest package`
最終backend/target/scheduler-v02-final.log與Surefire XML：108 tests，0 failures、0 errors、0 skipped，BUILD SUCCESS（2026-11-10T16:56:47+08:00）。

| Suite | tests |
|---|---:|
| SharedFixtureContractTest（新增，30 inputs＋result/immutability/vectors） | 33 |
| SchedulerBoundaryTest（新增） | 36 |
| SchedulingContractTest（既有draft1） | 26 |
| V2VisitScopeConfigurationTest（既有） | 13 |
| total | 108 |

69新增＋39回歸，未無條件跑全部歷史測試。無Spring DB smoke／OracleIT／Python／效能測試。子程序DB URL指不可用127.0.0.1:1/OFFLINE，V2 test/local scope/draft write flags均false；selected tests不需資料庫。target內JAR/log/XML不提交。

## Deliberately incomplete / needs confirmation

- 沒有正式Snapshot exporter、approval registry／IdP、live freshness、writer fence、HTTP client/API、solver呼叫、Oracle、Migration、發布或重新排程。
- 不是完整Java結果驗收器：未驗完整assignment coverage、NoOverlap、相鄰路徑／HARD／capacity負載／目標重算與當下撤權；雖有基本FK/hash及CHECK_FAILED不能帶assignment gate，仍不可正式接受FEASIBLE/OPTIMAL。
- 新wire failure object、nonempty issues/violations、terminationEvidence的完整closed shape尚待雙方確認；stage1 output schema保守拒絕這些非空形狀，不虛構與Python不一致的新欄位。UNKNOWN可null objective、不可由wallTime推論停止原因。
- 目前無candidate時拒絕DATA_INCOMPLETE/CANDIDATE_MISSING，尚未實作完整HARD空交集的可證明INFEASIBLE前處理或全candidate生成；不能宣稱這已是完整solver-ready validator。
- Source/variant/clinical適用性、alias對PATIENT、同人不同alias、來源有效性與scope完整證據不由wire自證。只synthetic結構驗證；現有production default deny回歸保留。JCS限定safe integer profile，不宣稱通用IEEE754 canonicalizer。
- 後續Claude先按manifest獨立執行同fixture/parser/hash，再依28/30確認route/AddCircuit與capacity模型。老師核定正式需求／選做／variant／首末／臨床／capacity/travel/objective政策前，不拿合成值當正式default。

## Git boundary

本輪允許本機獨立Commit；不Push、Merge、PR或改main。Commit scope僅新增contract套件、其resources/tests、共享fixtures/schema與本紀錄。既有Java/POM/27～30及scheduler-prototype均未改。
