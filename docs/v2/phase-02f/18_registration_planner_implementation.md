# Phase 02F-4A：登記需求驗證器與 RegistrationPlan 實作

日期：2026-11-08（Asia/Taipei）。HEAD a34e3bbccb6bbadde303f65a018aaf7f8f4b4060，沿用 feature/v2-phase02f3-trusted-scope；保留 F3 commit 與 14～17 設計文件。本輪是純 Java 輸入驗證與計畫，不是 Visit 寫入。

## 1. 本輪政策界線

依使用者最新指示，**DRAFT 場次拒絕產生可通過驗證的登記計畫**，不採用 14 文件的「可預登記」建議。只有呼叫者提供 APPROVED／LIVE／OPEN 的合成可信快照與完整政策／來源，才可能得到成功計畫；沒有核可真 Ruleset 或開啟場次。

FIRST／LAST 自動補齊仍未核定，本輪完全沒有自動加入需求的路徑。測試以明確合成政策 EXPLICIT_REQUIREMENTS_ONLY 驗證來源已列首末；此 enum／測試 fixture 不代表老師已核定正式政策。預設 RegistrationPolicy.unconfirmed() 保持阻擋。

MRI／其他 variant 的適用規則由可信政策快照提供，不硬編碼檢查名稱、不把 UNKNOWN 轉成 GENERAL／ABDOMEN。政策將該 exam 標為 variantDecisionRequired 且輸入 UNKNOWN 時，回 VARIANT_DECISION_REQUIRED。沒有正式政策 provider，因此這套合成成功路徑不會自行接到產品。

## 2. 新增 Java 檔案

產品路徑：backend/src/main/java/com/healthcheckassistant/v2/registration/。**11 個產品檔，全部新增，不修改既有 Java。**

| 檔案 | 職責 |
|---|---|
| VisitRegistrationRequest.java | in-process Request DTO 草案；保留 requestKey／預期版本、個人來源與明確需求；required 用 Boolean 以辨認缺值；清單防禦複製 |
| RegistrationContext.java | 呼叫者提供的場次／規則／版本／definitions／rules／DB字元集／政策快照；不是 client 自報授權 |
| RegistrationPolicy.java | 不可變的版本化政策 reference、首末明列模式、各 exam variant 允許集、需 variant 決策類別與 mobility 詞彙；預設未確認 |
| DemandSource.java | 個人需求來源 port；Query 綁 sourceRef/session/ruleset/version/patient；Snapshot 帶 revision/hash/confirmed/RS rowVersion／來源需求 |
| UnavailableDemandSource.java | 預設 resolve 回 Optional.empty，沒有正式需求資料、IO或fallback |
| RegistrationIssue.java | typed blocker／warning codes與結構欄位路徑，不回原始例外／病人ID／檔案路徑 |
| RegistrationPlan.java | 不可變、尚無資料庫ID的計畫與版本／來源／需求／HARD constraints |
| RegistrationPlanningResult.java | Optional plan + blockers + warnings；僅零blockers可有plan，清單不可變 |
| RegistrationPlanner.java | 純流程協調：輸入／context／政策／規則驗證，最後解析來源並精確比對，再產生plan |
| RegistrationInputValidator.java | package-private格式、精確字串數值、時間正規化、清單／重複自然鍵與必填值檢查 |
| RegistrationRuleValidator.java | package-private HARD／SOFT區分、首末與前置、衝突／循環／次數歧義驗證 |

測試路徑同名 test package，新增 RegistrationPlannerTest.java、RegistrationPlannerBoundaryTest.java，以及 RegistrationFixtures.java（只含合成資料，不是正式來源 adapter）。

這個 package 沒有 Spring annotation、controller、HTTP mapping、JdbcTemplate／DataSource／Repository、@Transactional、sequence 或 DB呼叫；沒有修改全域 Jackson 設定、pom、runtime resources 或任何現有 API。

## 3. DTO 與計畫資料結構

Request 草案沿 15 文件欄位：
- requestKey、patientId、Visit occurrenceNo。
- expectedRulesetRowVersion、expectedSessionRowVersion、expectedStateRev、expectedScopeGeneration。
- releaseAt／dueAt／mobilityProfile，可明確 null。
- demandSourceRef 與 examRequirements：examCode、Task occurrenceNo、variantCode、Boolean required、earliestStartAt／latestEndAt。

ID／版本／次數都是字串：NUMBER(19,0)／NUMBER(10,0) 不轉 long／int；版本逐字精確比對可信context，不接受前導0或scientific notation。patientId 的20 BYTE用 context 明確提供的 Charset encoder檢查；缺字元集則阻擋，不假定真Oracle是UTF-8，也不以replacement代替不可編碼字元。合成fixture明確使用UTF-8。

DTO 目前不是 HTTP request decoder；它不宣稱已處理網路 JSON unknown／duplicate keys或Jackson coercion。未來若開HTTP，仍需15文件的嚴格decode／body limit、認證、CSRF與feature gate，不直接把這個record接到@RequestBody就上線。

RegistrationPlan 包含：
- sessionId／rulesetId／versionCode、patientId／Visit occurrenceNo／requestKey。
- Versions：rulesetRowVersion、sessionRowVersion、stateRev、scopeGeneration；目前只是驗證時的原快照，不做CAS UPDATE。
- SourceEvidence：reference、revision、contentHash、policyReference。
- requirements：PlannedExam(rulesetId,examDefId,examCode,flowRole,occurrenceNo,variantCode,required,earliestStartAt,latestEndAt)。
- constraints：HardConstraint(ruleCode,fromExamId,toExamId,fromAnchor,toAnchor,minLagSec,maxLagSec)。
- warnings、releaseAt／dueAt／mobilityProfile。

沒有 Visit ID、Task ID、Offering選擇、Execution／Token、資料庫提交結果或可寫入授權。需求按數值examDefId／occurrence排序，這是穩定序列化次序，不是排程或首末執行順序。時間統一到UTC保留相同instant／微秒；null不補值。

所有清單與policy巢狀Map/Set防禦複製；Request／DemandSnapshot／Plan 的toString不輸出個人識別／source reference。RegistrationPlanningResult不能同時包含plan與blockers。

## 4. 驗證順序與阻擋碼

| 範圍 | 驗證／代表code |
|---|---|
| 基本輸入 | requestKey ASCII1～64、個人ID／BYTE、NUMBER10/19語法、必填required、null row／空或>256需求；INVALID_REQUEST、INVALID_REQUIREMENT、EMPTY_REQUIREMENTS、PATIENT_ID_ENCODING_UNCONFIRMED |
| 時間 | offset必要、最多微秒、year1～9999、latest>=earliest、due>=release；INVALID_TIME_WINDOW；不自填當天／deadline |
| context | ID／版本／同版唯一examCode與ID／kind及flowRole；CONTEXT_INCOMPLETE、DEFINITION_DATA_INVALID、CONTEXT_VERSION_CONFLICT |
| 狀態 | RULESET_NOT_APPROVED、SESSION_NOT_LIVE、SESSION_DRAFT_REGISTRATION_FORBIDDEN、SESSION_NOT_OPEN |
| 需求 | 同examCode+occurrence重複拒絕、不靜默去重；UNKNOWN_EXAM、DUPLICATE_REQUIREMENT，不擴張為目錄全選 |
| variant／mobility | INVALID_VARIANT、VARIANT_POLICY_UNCONFIRMED、VARIANT_DECISION_REQUIRED、VARIANT_NOT_ALLOWED、MOBILITY_POLICY_UNCONFIRMED；即使enum合法也須適用政策／來源 |
| 首末 | FIRST_LAST_POLICY_UNCONFIRMED、FIRST_LAST_DEFINITION_INVALID、FIRST_LAST_REQUIREMENT_MISSING；明列模式要求同版各一SERVICE定義與HARD FIRST/LAST rule一致，且來源各有一個required需求，不自動補 |
| HARD前置 | 所選target缺前置：HARD_PREDECESSOR_MISSING；required target僅有optional前置：HARD_PREDECESSOR_OPTIONAL；不自動新增或升級required |
| HARD結構／矛盾 | HARD_RULE_INVALID／UNSUPPORTED／CONFLICT／CYCLE；拒self-edge、錯RS／anchor、負lag／min>max、重複規則碼、相同anchor pair的界限無交集、選取圖循環；所選檢查不得被要求在FIRST前或LAST後 |
| 重複次數前置 | 前置或target多occurrence時沒有配對政策，PRECEDENCE_OCCURRENCE_POLICY_UNCONFIRMED，不自行做笛卡兒積或挑第一筆 |
| 需求來源 | DEMAND_SOURCE_MISSING／UNAVAILABLE／INVALID／MISMATCH；缺資料、source exception、未confirmed、壞revision/hash、錯patient/session/RS/version/RS rowVersion、來源與輸入需求不一致皆不產plan |

未確認的政策／輸入問題以結果blockers回傳，沒有HTTP error或交易例外映射。source port失敗不顯示exception內容，也不退回「相信request本身」。列出結構欄位，不把另一個patient／source path附到錯誤。

Source Snapshot 的實際內容驗證、hash authenticity、核定人與不可變reference保證屬可信provider責任；本模組檢查其scope／格式／版本／需求一致性，**不是簽章／來源檔hash校驗器**。預設Unavailable沒有正式provider，所以沒有「client自己給confirmed/hash就能正式通關」的入口。

## 5. HARD 與 SOFT 的界線

- 僅支援同版 HARD FIRST／LAST與PRECEDENCE；未知HARD類型／strength不靜默略過。
- HARD PRECEDENCE需ANY variant、START/END anchors、NUMBER10非負lag與合法上下界；輸出約束不填假duration。
- SOFT只產SOFT_RULE_NOT_ENFORCED warning；缺SOFT前置、衝突的SOFT偏好或未支援SOFT內容，不成為HARD blocker、不強制加入臨床需求或time window。
- 有HARD前置時另列TIMING_NOT_EVALUATED；目前只驗局部關係／明確矛盾，不證明duration、窗口／容量、移動或整場排程可行。即使沒有此warning，任何成功plan也不代表可開場或執行。
- 只處理實際選取的需求與相關HARD前置；不進行G01完整發布核可、不改Ruleset狀態。

## 6. 使用與後續接線

```java
RegistrationPlanner planner = new RegistrationPlanner(); // default UnavailableDemandSource
RegistrationPlanningResult result = planner.plan(draftRequest, trustedContext);
// result.plan() means validated input only; it must never be used as permission to INSERT.
```

測試可手動注入合成 DemandSource 與明列首末／variant政策；正式環境沒有此composition root，也沒有註冊planner bean或新feature flag。

未來command必須重新讀取／鎖定版本、取得write grant與writer ownership、防重與來源持久化、核對交易性撤權；不能直接沿用本plan當時的context或F3 READ scope進行寫入。requestKey本輪只是資料欄位，沒有建立journal、去重重送或exactly-once保證。

## 7. 驗證與本機重現

本輪必要測試與完整回歸證據見 [19](19_registration_planner_test_results.md)。可使用既有F3隔離驗收腳本的-Full，會複製包含新package的來源到獨立target，不修改runtime JAR／classes：

```powershell
powershell -NoProfile -File .\docs\v2\phase-02f\trusted-scope\Test-TrustedScopeOffline.ps1 -JavaHome 'C:\Program Files\Java\jdk-17' -Full
```

本輪針對性命令的核心為既有Maven 3.9.11、Java17、離線依賴快取，對隔離副本執行：
```text
mvn -o -f <isolated-copy>/pom.xml -Dtest=Registration*Test -DargLine=-javaagent:<cached-mockito-core-5.17.0.jar> package
```

當前Registration*Test是純JUnit，不啟動Spring或DB。全回歸只選普通*Test，排除*OracleIT，datasource固定無效127.0.0.1:1/OFFLINE，sql.init.mode=never，認證／scope／write外層flags為false；不連正式Oracle。

## 8. 剩餘決策

- 使用者：未來是否另核可DRAFT預登記；本階段維持拒絕。寫入範圍、DB provenance/journal/grant與writer isolation方案也仍待核可。
- 老師：每位受檢者的來源manifest、required／hard前置、首末人群／例外及是否補齊、MRI/其他variant與mobility詞彙。
- 工程：正式來源與policy/context provider、HTTP嚴格decoder與身份授權、交易CAS／冪等、DB權限隔離及隔離Oracle併發測試；本階段沒有把這些缺口假裝完成。

本輪只新增registration package及18/19文件，不修改14～17、V1／React／Android／Oracle／Migration／現有V2安全與readiness，不commit／push／PR。
