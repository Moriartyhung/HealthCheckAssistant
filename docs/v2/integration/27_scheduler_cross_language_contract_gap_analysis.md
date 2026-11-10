# Java／Python 排程契約逐欄位差異分析

日期：2026-11-10。狀態：分析與未核定提案；不是正式 API、求解或發布功能。

## 1. 證據與範圍

初版程式分析基底為399682401667eb7da5bee01b0b72fb2f21e8d067；本次文件修訂基底為996e1e5a848be46b3022912f0202bf9ed8c939d5，分支feature/v2-phase02f4c-demand-import，檢查前工作目錄乾淨。使用者提供Claude審查結論，本輪未直接讀取其工作目錄。
Java 依據 backend/src/main/java/com/healthcheckassistant/v2/scheduling/ 的 SchedulingInput.java、SchedulingResult.java，以及文件24～26。
Python 依據使用者提供 C:/Users/USER/Downloads/py-data.zip 中八份完整原始碼，ZIP SHA-256：621f473c7cb6dcbfb6bc0dc6a4fd0b7fd9e3dde8455fdef69bb720666f616667。
ZIP 沒有 Git metadata，不能證明等於組員所述 fdcf6a2；未檢查另一台電腦的分支／工作目錄。下列 Python 路徑皆指 ZIP 內 py-data/，不是本機 scheduler-prototype checkout。
Java 190項、Python 87項及5／20／50人 FEASIBLE 是既有紀錄／使用者提供紀錄，本輪未重跑或證明 OPTIMAL。

已有證據標 E；建議新增標 N；工程雙方待確認標 J；老師／營運政策待核定標 T。表內 String／str 是字串；Long／int 是整數；? 表 nullable／可省略，實際缺值仍可能阻擋。一致指語意與 wire 同時相容，不能只因名稱相似就認定一致。

## 2. 優先級

- P0：已證實會讓目前正式系統越權、錯寫或資料損壞。本輪未發現此類現行證據；沒有正式 solver 介接／發布可供宣稱完成。
- P1：跨語言串接或結果可信性的必要阻擋。必須先修，不能靠改範例讓測試綠燈。
- P2：不阻擋現有合成原型獨立運作的診斷、命名與完整性改善。正式介接時仍須定案。

## 3. 逐欄位對照：輸入 envelope 與身份

| Java 現有欄位／型別 E | Python 現有欄位／型別 E | 一致性／原因 | 統一建議與核定 |
|---|---|---|---|
| contractVersion:String=draft1 | schemaVersion:str=hc-sched-input/0.1 | 不一致，兩邊都不接受共同版本 | P1 N/J：新版本 hc-scheduler/0.2-proposal，兩端新 adapter；不冒充既有相容 |
| correlationId:String | 無；scenarioId:str 是情境名 | 不一致，情境不是一次呼叫 | P1 N/J：保留 correlationId；scenarioId 選填診斷，不能當 runId |
| snapshotId:String | 無 | 不一致 | P1 N：Java 配發不可變 snapshotId |
| inputHash:String 64hex；capturedAt:OffsetDateTime | Problem.input_hash:str；對 raw 做 canonical_hash；無 capturedAt | hash 範圍／算法未共同定義 | P1 N/J：28第5節snapshot/input兩層Hash；capturedAt 為採集時間，不等於有效期限或核定 |
| tickSec:Long | 無 wire；模型分鐘 | 不一致 | P1 N：tickSec=1、整數秒偏移，精度不符拒絕 |
| 無 dataClass wire | dataClass:str 必須 SYNTHETIC | 安全方向相容，wire 不同 | P1 N：共同範例只 SYNTHETIC；正式類別不在本輪支援，保留 Python guard |
| session.sessionId:String NUMBER19 | session.sessionId:str，缺值會補 SYN-SESSION | 不一致，正式識別不可合成 fallback | P1 N：Java 配發十進位字串；合成資料也用隔離數字 ID；Python不得生成 |
| session.rulesetId:String | 無 | 不一致 | P1 N：每層 parent 必須核對 |
| ruleset.rulesetId/versionCode/status/sourceRef/sourceHash/rowVersion:String | 無 ruleset object；provenance 可帶 catalogSourceRef/catalogSha256Lf，validator未建立核定模型 | catalog reference 不等於 Ruleset 核定或版本 | P1 N/J：獨立 ruleset 與來源證據；Java live核對 |
| session.mode/status:String | 無 | 不一致 | P1 N/T：保存 source狀態，政策未核定不開正式排程；現行登記 OPEN-only 不變 |
| session.rowVersion/stateRev/activeCalRev:String | 無 | 不一致 | P1 N：精確字串比較，不用 Python inputHash 取代 |
| calendar.sessionId/rulesetId/calRev/status/contentHash/sourceRef/rowVersion:String | 無 calendar | 不一致 | P1 N：Java有效日曆投影與版本必填 |
| visits.visitId/sessionId/rulesetId:String | patients[].patientId:str | 不一致，病人不等於一次 Visit | P1 N：visitId 與subjectRef分離，不能 patientId→visitId 直接改名 |
| visits.subjectRef:String；匿名映射尚未實作 | patientId 必須 SYN- 開頭 | 不一致，合成名稱不是正式匿名政策 | P1 J/T：Java負責 scope內 alias，Python不拿 PATIENT主檔鍵；初版run內同subjectRef超過一Visit拒絕；不同run重訪仍用不同visitId |
| visits.occurrenceNo:String NUMBER10 | 無，同patientId重複拒絕 | 不一致 | P1 N：Visit occurrence與Task occurrence分開 |
| visits.flowMode/status/mobilityProfile:String | 無；一個 Patient arrivalLocal:str | 不一致，arrival不是完整狀態／行動能力 | P1 J/T：明列 mobility、初始位置／觀察；arrival與release不得未核對就等同 |
| visits.rowVersion:String | 無 | 不一致 | P1 N：包含在 snapshot revision集合 |
| visits.releaseAt/dueAt:OffsetDateTime?；initialLocationId:String? | arrivalLocal:HH:mm 必填；無 due／initial location | 不一致，首站前travel目前為0 | P1 J/T：新增明確初始觀察與秒級界線，未知拒絕，不能補0 |
| demandSource.reference/revision/contentHash/catalogHash/generation/approvalStatus/policyRef/policyHash:String | 無逐人需求核定；provenance非權威 | 不一致 | P1 N/T：Java可信registry核對；Python只回echo，APPROVED字樣不授權 |
| proposals.subjectAliasPolicyRef/schedulingPolicyRef/objectivePolicyRef/travelPolicyRef:String? | objective.policy=PROTOTYPE_ONLY；provenance.assumptions | 不一致，合成假設不是正式policy | P1 J/T：versioned policy ref/hash；正式缺件拒絕 |

## 4. 逐欄位對照：Task／資源／規則

| Java 現有欄位／型別 E | Python 現有欄位／型別 E | 一致性／原因 | 統一建議與核定 |
|---|---|---|---|
| tasks.taskId:String | Task.task_id=patientId#examCode:str (domain.py:253) | 不一致，不能表示同項多次 | P1 N：Java提供不變taskId；Python原樣回傳 |
| tasks.visitId/sessionId/rulesetId/examDefId:String | Task.patient_id/exam_code:str | 不一致，缺父子／版本 | P1 N：精確 parent FK 與examDefId，examCode只業務碼 |
| tasks.occurrenceNo:String NUMBER10 | demands同examCode重複直接拒絕 (validate.py:319) | 不一致 | P1 N：每occurrence一task；自然鍵(visit,examDef,occurrence)唯一 |
| tasks.required:Boolean? | demand.required 若省略為true；非True拒絕 (validate.py:328)；Demand未保存 | 不一致，會失去選做語意 | P1 N/T：required必填boolean，另selectionDecision，不推定選做已同意 |
| tasks.variantCode:String? | demand.variant:str，預設UNKNOWN；白名單UNKNOWN/GENERAL/ABDOMEN | 名稱可映射但政策不相容 | P1 J/T：variantCode與核定policy；未知是否可排依明確policy，不能默認GENERAL |
| tasks.status/sourceKind:String；rowVersion:String | 無；只生成新task | 不一致 | P1 N/J：區分PENDING/IN_PROGRESS/COMPLETED/CANCELLED與source版本 |
| tasks.earliestStartAt/latestEndAt/completedAt:OffsetDateTime? | 無task時間窗／實際時間 | 不一致 | P1 N：相對秒＋實際觀察；缺必要資料回DATA_INCOMPLETE |
| exams.examDefId/rulesetId/examCode:String | examDefs.examCode:str，無ID／ruleset | 不一致 | P1 N：穩定ID與業務code雙存；映射由Java完成 |
| exams.kind/flowRole:String | examDefs.kind/flowRole:str，缺值補EXAM/NORMAL | 枚舉有共同值，缺值行為不同 | P1 N/T：共同wire不得默認；首末來源必須明列，不自動加需求 |
| exams.fastingMode:String/minFastSec:Long? | fastingPreferred:bool，fastingVariant:str? | 不一致，臨床需求不等於建議優先 | P1 J/T：空腹HARD需已核定observations/policy；PRIORITY_PREF不能替代 |
| stations.checkpointId/rulesetId/locationId/sourceRef:String | checkpoints.checkpointCode/name/examCode/locationCode:str | 不一致，code非DB ID且站點與服務混合 | P1 N：Station、Exam、Offering分開，保留來源code診斷 |
| locations.locationId/rulesetId:String | locationCode:str | 不一致 | P1 N：Java有版本映射，不用樓層猜ID |
| offerings.offeringId/rulesetId/examDefId/checkpointId:String | Checkpoint物件即候選，無offeringId | 不一致 | P1 N：同站多服務與跨位置Offering可表示；位置由所選candidate決定 |
| Offering.sourceMinutes/durationSec/resourceDemand/sourceLine:Long?；sourceRef:String | checkpoint.durationMin/capacity:int、sourceLine:int? | 不一致；capacity不是每task資源消耗 | P1 N/T：durationSec>0、resourceDemand>0；SOURCE_MINUTES有值精確乘60，105秒不能偽填2分鐘 |
| capacityWindows.cpWindowId/context/calRev/checkpointId:String；opensAt/closesAt:OffsetDateTime；capacity:Long | checkpoint.capacity:int，全場固定；cumulative demand固定1 | 不一致 | P1 N/T：有效capacity分段及候選時窗，gap關閉，不能填預設1 |
| offerWindows.offerWindowId/context/offeringId/windowKind:String；opensAt/closesAt:OffsetDateTime | 無 | 不一致 | P1 N：Java展開ALLOW/BLOCK與CP交集；Python仍獨立驗有效窗 |
| Candidate.earliestSec/latestEndSec/durationSec/demand:Long | Task.candidates:tuple[Checkpoint]，候選同位置限制 (validate.py:182) | 不一致 | P1 N/J：candidateId由Java本次run配發；不同location可選，不支援則明確拒絕 |
| travelRecords.travelId/rulesetId/recordKind/fromLocationId/toLocationId/mobilityProfile:String | travel.edges:有向(fromLocation,toLocation)→int minutes | 有向語意一致，缺mobility與HINT shape | P1 N/T：只選核定EDGE，方向／mobility精確，不推反向 |
| travelRecords.minSec/maxSec/selectedSec:Long?；sourceRef/selectionPolicyRef:String | edges[].minutes:int；sameLocationMin:int | 不一致，缺區間選值／證據 | P1 J/T：明確selectedSec與policyHash；同地點也需明確值，不全域補1或0 |
| rules.ruleId/rulesetId/ruleType/fromExamId/toExamId/appliesVariant/fromAnchor/toAnchor:String | softRules.ruleCode/kind/examCodes/locationCode:str/tuple | 不一致，Python只建模LOCAL_END_PREF | P1 N/T：新task-bound硬前置與soft time preference；不支援hard必拒絕 |
| rules.minLagSec/maxLagSec:Long?；localTime:String? | 無一般HARD lag；soft localTime:HH:mm | 不一致 | P1 N/J：anchor轉精確秒；one-to-many occurrence pairing由policy產出，不由solver猜 |
| rules.strength:String、penalty:Long? | strength只SOFT；權重在objective.weights.softRules:int | 分類方向一致，shape不同 | P1 N/T：HARD沒有penalty；SOFT零權重是否可忽略另核定，不沿用隱含預設 |
| proposals.objectivePolicyRef:String；result.objectiveValue/bestBound:BigDecimal? | objective.policy:str，weights makespan/totalFlow/waiting:int；components.value/weighted:int | 不一致，Java沒有完整目標輸入 | P1 N/J/T：明確方向／單位／整數權重／policyHash；加權和或字典序由老師核定 |

## 5. 逐欄位對照：結果、鎖定及錯誤

| Java 現有欄位／型別 E | Python 現有欄位／型別 E | 一致性／原因 | 統一建議 |
|---|---|---|---|
| run.runId/sessionId/rulesetId/calRev/parentRunId:String? | scenarioId；無run/candidate識別 | 不一致 | P1 N/J：Java配發run/candidate，Python不得回填正式DB ID |
| run.epochAt:OffsetDateTime、horizonSec/tickSec:Long | schedule.sessionDate/timezone/sessionStartLocal/sessionEndLocal:str | 不一致，跨日／秒不保真 | P1 N：28的epoch與秒偏移 |
| run.inputSchemaVersion/inputHash/solverVersion/baseStateRev/baseRevisionHash:String | schemaVersion/inputHash，solver.ortoolsVersion:str | 缺版本集合／hash範圍 | P1 N/J：echo snapshot及revision摘要；Java保留完整快照、重驗live狀態 |
| run.solveStatus:enum NOT_RUN/OPTIMAL/FEASIBLE/INFEASIBLE/MODEL_INVALID/UNKNOWN | ResultStatus另含INPUT_INVALID/DATA_INCOMPLETE/SOLVER_UNAVAILABLE | 層次混用 | P1 N：solveStatus原生狀態＋resultStatus處理結果，見28 |
| run.publishStatus:enum | isOfficialSchedule:false、planKind:str | 無正式發布為共同方向，wire不同 | P1 N：Python不具PUBLISHED權威；共同v0.2僅NOT_PUBLISHED |
| Candidate.candidateId/runId/taskId/visitId/sessionId/rulesetId/examDefId/offeringId/windowNo:String；allowed:Boolean?；exclusionReason:String? | 無wire candidate；chosen checkpointCode | 不一致 | P1 N：Java提供allowed candidate集合；Python只能選集合內項目 |
| Assignment.planTaskId/runId/taskId/visitId/candidateId/checkpointId/orderNo:String | nested schedule.patients[].tasks[].taskId/checkpointCode:str，orderNo:int | 不一致 | P1 N：用run/task/candidate參照，不讓Python生成持久化planTaskId；orderNo仍字串 |
| Assignment.startSec/endSec:Long | startMin/endMin/durationMin:int、startLocal/endLocal:str | 不一致 | P1 N：整數秒，只保留一套權威時間；UI顯示時間由Java還原 |
| Assignment.lockKind:String；Task.completedAt | 無輸入lock；reschedule.py:16為stub | 雙方都不完整 | P1 N/J/T：actual/manual/initial observations新shape先另定；不完整模式拒絕，不能靜默當全PENDING |
| objectiveValue/bestBound:BigDecimal?；無gap | solver.objectiveValue/bestObjectiveBound:number?；無gap | 不一致且精度策略待定 | P2 N/J：十進位字串；gap明確公式／方向與undefined條件，不聲稱FEASIBLE=最優 |
| SafeFailure.code/correlationId；INVALID_INPUT | status=INPUT_INVALID；Issue.code/category/path/message/blocking | 命名與錯誤層不同 | P1 N/J：共同INPUT_INVALID；Javaadapter映射舊INVALID_INPUT；不輸出原始stderr／病人值 |
| 無Python checker wire／無Java結果validator | checker.ok/violations/softDeviationMin等；solve.py:150不以失敗拒絕 | 結果未可信驗收 | P1 N：checker失敗→CHECK_FAILED、無可接受assignments；Java獨立驗證 |
| UNKNOWN與timeout分開（文件25） | solve.py:133一律issue SOLVER_TIME_LIMIT | 不一致，原因可能誤報 | P1 N：terminationReason=UNSPECIFIED除非具實際證據 |

## 6. 原始碼確認的風險與非風險

P1：checker.check_result檢查inputHash與prototype標記，但未驗contract版本、session/ruleset/run/snapshot及回傳taskId；check_schedule依patientId+examCode重建key。僅信checker.ok無法驗完整綁定。solve()保留checker失敗時的FEASIBLE/OPTIMAL，須新增接受gate。
P1：Python無一般HARD規則輸入、locks、calendar／resource demand、不同位置候選，不能把Java draft直接送入或捨棄欄位再求解。
P2：checker.py:72使用isinstance(x,int)會讓bool進入整數分支，需像validate._is_int排除bool；不是本輪已執行的破壞測試。
P2：fastingPreferred用bool(value)轉型，字串false會變true；共同strict schema須拒絕非boolean。
P2：objective.waiting實際為flow-service，包含travel；metrics.waitMin扣travel。兩者不是相同指標；應分名elapsedNonServiceSec與queueWaitSec。候選duration不同時totalFlow與waiting的差不是固定常數，不沿用objective.py註解推定兩者等價。
P2：部分issue category=WARNING卻blocking=true；共同schema不得從WARNING推定可繼續。
沒有證據顯示原型已在正式系統運作；SYNTHETIC guard、未自動補首末需求及未實作reschedule都是明確界線，不應描述為正式資料已暴露。

## 7. 調整責任及方案比較

直接Java draft1覆蓋Python：缺完整目標／鎖與候選wire，不能只換欄名。直接Python0.1覆蓋Java：丟失occurrence／版本／日曆／精度，不採用。
建議共同新版本＋雙向adapter，保留舊離線原型；新增格式先只跑合成fixture。此為作者建議，尚未共同核定。

Python：接受Java既定Task/candidate/parent ID；改秒與候選位置；明確支援或拒絕硬規則、optional選取、calendar/demand/locks；新hash/envelope；checker全binding；失敗gate；狀態與termination分層；輸出run refs及數字字串。
Java：可信snapshot exporter與alias／approval／版本projection；有效calendar與candidate生成；共同schema/hash；選做政策gate；完整result validator與live freshness重驗；目標重算與溢位界線；不得把現有STRUCTURALLY_VALID_DRAFT當solver-ready。
共同工程決策：版本與canonical規範、ID生命週期、capabilities、null／上限、停機／逾時原因、結果診斷保存。老師／使用者：個人需求／次數／variant、optional政策、首末例外、臨床HARD、容量／travel／資源真值、目標優先序與鎖定修訂。
詳28收斂規範與29 fixture計畫。本次僅修改27～29、另新增30 handoff；不修改業務碼或Git歷史。


## 8. Claude審查P1收斂紀錄（本次文件修訂，不代表程式已修）

| 項目 | 原本缺口／Python原型證據 | 本次規格決定 | 離線驗收 |
|---|---|---|---|
| P1-1 Visit／subject | Python依Patient作NoOverlap，Java新Visit結構未明訂同主體多Visit | 每Visit HARD NoOverlap；run內subjectRef唯一，超出INPUT_INVALID；Java可信alias同一人不可多alias繞過 | F25，兩端獨立 |
| P1-2 相鄰移動 | model.py對normal task pairs套直接travel，假設可傳遞會誤擋非三角路徑；首站未用observation | 只實際相鄰＋首站觀察；不加回程；不推三角閉包；精確path/AddCircuit待Claude選 | F26、F27與F06 |
| P1-3 時間交集 | release/due/null/candidate latestEnd等語意未明 | 28第3.2節L/U同式、null僅已確認不適用；缺件與已知空交集無解分開 | F30與F12 |
| P1-4 Hash | 舊input只hash payload，未分facts與run | 28第5節snapshotProfile facts白名單；input hash明列envelope＋完整payload；baseRevision單獨，無自參照 | F17、F08 |
| P1-5 精度 | 只有保留6位措辭，parser可能先截斷7位 | raw timestamp >6位一律拒絕，包括尾端0；整數秒差與跨日／offset同式 | F28、F13～15 |
| P1-6 停止原因 | solve.py UNKNOWN一律TIME_LIMIT | 原生solveStatus與reason分開；wall/deterministic/limits保診斷，缺可靠原因UNSPECIFIED | F11故障注入 |

SnapshotHash不代表可信；Java仍核實source/scope/freshness。程式級P1尚待實作，不因文件收斂而宣稱Python／Java已相容。strict duplicate keys、NaN/Infinity、bool-as-int、完整Assignment parents與checker失敗gate列跨語言必測，兩端不能共用同一checker來冒稱獨立驗收。

### 決策A／B／C

A 已直接採定：hc-scheduler/0.2-proposal合成profile、十進位ID、秒／微秒語法、Visit不重疊、subject限制、L/U/null、Hash白名單/JCS、status與diagnostics、容量端點掃描語意。這是工程離線實作基準，不是正式政策。
B 需Claude確認：AddCircuit或等價精確successor編碼、不同Offering位置與arc聯動、跨容量分段的CP-SAT編碼／整數溢位與能力宣告。可先做parser/hash/checker/fixtures，不因模型選擇阻擋它們；solver整合前需證實F25～30。
C 需老師／使用者：正式需求、選做決定與核定者、variant、首末與臨床HARD、duration/capacity/resource單位／mobility/travel真值、目標優先與權重、實際觀察與鎖修改、正式身份與發布。無核定繼續synthetic-only，不補正式值。
