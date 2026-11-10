# 統一排程契約提案 v0.2

日期：2026-11-10。修訂基準：996e1e5；依使用者轉述的 Claude 技術審查收斂 P1-1～P1-6。**PROPOSAL／未經老師或正式營運核定**。技術規範可供離線合成資料實作；不代表既有Java／Python已支援。不是既有Java draft1或Python0.1可以直接讀取的契約。本文件沒有實作adapter、solver、HTTP、認證、結果驗證器或發布。

## 1. 選擇及責任

建議新共同schema＋Java/Python adapter。保留原Java及Python格式；不用任一現有格式強行覆蓋另一方。直接用Python0.1會失版本、occurrence與時間精度；直接用Java draft1仍缺目標、完整lock與求解準備。
E：來源欄位見27表格。N：本文件所有新增envelope、effective windows、task-bound constraints、selection、capabilities、resultStatus／acceptance gate均是提案。A：本輪直接採定下述wire版本、Hash profile、時間／ID語意與Java candidate ownership，供離線實作。B：具體CP-SAT路徑與容量編碼由Claude確認。T：需求／variant／首末／臨床／optional／travel／目標政策須老師及流程負責人核定。以下合成值不是任何正式預設。

Java負責可信PATIENT映射與最小alias、身份scope、核定／撤銷、不可變snapshot、所有版本／hash、候選授權集合、live重驗與未來發布授權。Python只解已準備資料，沒有Oracle憑證，不生成正式Task ID，不核定來源，不發布。
Run及candidate ID由Java為本次run配發；本輪沒有DB allocator，合成fixture自行指定隔離ID。result不含Python配發的planTaskId，未來持久化ID另由Java產生。

## 2. Wire型別與必要性

- Envelope必填：contractVersion/hashProfile/correlationId/snapshotId/snapshotHash/inputHash/payload；result必須echo同六個metadata（payload除外）。未知版本拒絕UNSUPPORTED_CONTRACT，不自動降級。
- 所有entity ID、revision、rowVersion、stateRev、generation、occurrenceNo、orderNo及windowNo是十進位字串；來源NUMBER19或NUMBER10上限沿現有Java。ID正數、版本非負；不接受前導零／浮點／布林。correlation／snapshot／subject alias是有界opaque字串。
- duration／時間偏移／capacity／resourceDemand是JSON整數，明確排除boolean；proposal wire限安全整數範圍0..9007199254740991，再依CP-SAT模型及相乘加總做更嚴格溢位檢查，不能靠wire界線保證模型安全。
- required必填boolean；variantCode必填並由核定policy查核，UNKNOWN不是GENERAL。required=true必SELECTED，不能EXCLUDED。required=false必帶SELECTED／EXCLUDED／UNDECIDED；其中optional的SELECTED必有Java核實的selectionEvidenceRef，否則DATA_INCOMPLETE。UNDECIDED不給candidate、不自動排入，結果列omissions；若臨床policy要求先決定才能排程，Java整批阻擋。optional自動擇優不在本版範圍。
- 每個實際occurrence獨立taskId，唯一(visitId,examDefId,occurrenceNo)。相同exam不同occurrence合法；不能從patient+exam生成ID。visit occurrence與task occurrence不同。
- 全部頂層collection必須存在。未知null是DATA_INCOMPLETE，明確[]表示已確認空；語意依種類判斷（無candidate的必做task阻擋）。已知不適用的scalar允許顯式null，不能補成0、false或空字串。未知JSON欄位、duplicate key、非有限數字、非法Unicode及超限payload拒絕；具體大小／列數／solver資源上限由雙方配置，未協調前不開服務。
- source(reference,revision,contentHash,generation,approvalStatus)為最小投影；demandSource另必填catalogHash、policyRef、policyHash（String），保留Java既有Catalog與需求政策追溯，不取代Java完整registry證據。正式proposal需每項policy/catalog/mapping等完整hash及有效核定版本，缺則阻擋；範例SYNTHETIC_TEST_ONLY不可升格APPROVED。上傳approved旗標不授權。

## 3. 時間、HARD界線與無損轉換（A，P1-1／P1-3／P1-5）

### 3.1 時間語法與轉換

採SECOND、tickSec=1。epochAt必須等於Session.startsAt的Instant；兩者原始字串在snapshot保留，不為hash自行改寫offset。timestamp wire固定為YYYY-MM-DDTHH:mm:ss[.1至6位小數](Z或±HH:mm)，年份限0001～9999、秒00～59，不支援leap second。**所有timestamp（包括epoch、session起訖、capturedAt）的小數秒超過六位一律INPUT_INVALID／TIME_PRECISION_UNSUPPORTED，即使第七位是0也拒絕；先檢查原始字串，再解析，禁止parser自動截斷。** 不能只檢查解析後的nanoseconds能否整除1000。

Session.startsAt/endsAt及epoch與IANA timezoneRegion的實際當刻offset必須一致；capturedAt可用Z表示。epoch的共同微秒合法；所有映射到solver時間軸的absolute t須滿足t.toInstant−epochAt.toInstant恰為整數秒。duration/travel/界線都是整數秒，無round/floor/ceil。超出整數wire或model可安全範圍明確拒絕。

跨午夜及跨offset變化一律用Instant差；不做HH:mm相減。還原為epochInstant.plusSeconds(offset)，再依timezoneRegion取得當刻offset，不能固定沿用DST前的offset。DST重複時間必含正確offset；不存在當地時間或offset/region矛盾拒絕。來源localTime偏好先由Java按核定日期／region解析，歧義不猜。

所有求解offset非負且<=horizonSec，horizonSec=(endsAt−startsAt)精確正整數秒。觀察早於epoch本profile明確INITIAL_OBSERVATION_UNSUPPORTED，不截成0；之後要支援負offset須另版。舊分鐘adapter僅在所有偏移／duration／travel／界線整除60且日期與offset語意完全等價時可用，105秒不能換成2分鐘。建議新Python model直接用秒。

### 3.2 各層界線與null（兩端同式判斷）

下表中的field鍵必須存在。null只代表可信Java exporter**已確認該額外限制不適用**；未查得／未核實的資料不得編成null送solver，應在Java回DATA_INCOMPLETE。raw wire無法自證這個區別，Java非wire evidence必須驗source完整性；Python只能查型別與宣告一致性，不能宣稱可信。省略必需鍵為DATA_INCOMPLETE，錯型別／非法值為INPUT_INVALID。

| field | 型別／可null | HARD語意 |
|---|---|---|
| time.horizonSec | 正整數，不可null | 所有service [start,end)包含於[0,horizon)；end==horizon合法 |
| Visit.releaseSec | 整數0..horizon或null | 每項service start>=release；null表示沒有比0更晚的Visit下界，不是未知到達時間；**不是禁止提前移動的時間** |
| Visit.dueSec | 整數0..horizon或null | 每項service end<=due；null表示沒有比horizon更早的Visit上界；不是SOFT建議截止 |
| initialObservation.locationId／atSec／source | 位置ID／整數0..horizon／來源，皆不可null | 主體在atSec已於該位置可開始移動；不是每項service的start，也不是首次check-in政策 |
| Task.earliestStartSec | 整數0..horizon或null | 該task start的額外下界；null=無額外task下界 |
| Task.latestEndSec | 整數0..horizon或null | 該task end的額外上界；null=無額外task上界 |
| Candidate.earliestSec／latestEndSec | 整數0..horizon，不可null | 候選允許的service開始下界與service結束上界，**不是latestStart** |
| effectiveOfferWindow.startSec／endSec | 非負整數且start<end，不可null | service必須整段被候選所指window包含；可能跨相鄰capacity分段，不能跨關閉gap或BLOCK |
| Offering.durationSec | 正整數，不可null | end−start精確相等；不能為過驗證改duration |
| PRECEDENCE minLagSec／maxLagSec | min非負整數必填；max非負整數或null | toAnchor−fromAnchor>=min且<=max（max=null=無額外上限）；lag與travel互相獨立 |

對選中candidate c，w為其offeringId/windowNo所指唯一effective window：
L=max(0, Visit.releaseSec若非null, Task.earliestStartSec若非null, w.startSec)。c.earliestSec必須等於這個由原始事實算出的L，不把c自己的值放回公式。
U=min(horizon, Visit.dueSec若非null, Task.latestEndSec若非null, w.endSec)。c.latestEndSec必須等於U；同樣禁止以c本身定義U。
HARD條件：start>=L、end=start+durationSec、end<=U。所有日曆、候選及Visit/Task上界採相同公式；SOURCE_MINUTES存在則durationSec必精確乘60。

Java在candidate準備階段可把L/U物化成candidate界線，但兩端validator仍用原欄位重新計算交集；物化範圍不能比交集寬，也不可以無來源理由縮窄而漏掉可行解。僅此profile無額外隱藏pruning，candidate須與該task/offering/window可用交集相等；L+duration>U的候選不產生，列有界diagnostic。該task若所有候選都由**完整已知HARD事實**排除，是可證明的INFEASIBLE（可由前處理回solveStatus=NOT_RUN、terminationReason=NOT_STARTED、failure=null、issues=HARD_WINDOW_EMPTY），不是DATA_INCOMPLETE。若候選因缺資料而不明，則DATA_INCOMPLETE，不得謊報無解。重複/非法interval或越域值仍INPUT_INVALID。

bound可相等，不強行當資料格式錯誤；正duration若放不下，按上段處理。required task恰一assignment；optional未選不參與時間與容量。空選中task集合不自行生成FIRST/LAST或dummy正式task，回具體缺件／是否允許空排程由已核定policy決定，初版拒絕EMPTY_SELECTED_TASKS／DATA_INCOMPLETE。

### 3.3 Visit不重疊與subject限制

每個Visit所有選中task的service intervals必須HARD不重疊（半開，[a,b)與[b,c)可相接，但仍要滿足實際travel）。不能只靠SOFT權重降低重疊。Java獨立驗收與Python checker都檢查；Python model亦必建此HARD。
初版每個run同一subjectRef最多一個Visit，**不論Visit內task是否選中**；重複即INPUT_INVALID／MULTIPLE_VISITS_PER_SUBJECT，求解前拒絕。此為避免跨Visit資源衝突的技術能力限制，不是禁止正式重訪的業務政策。Java可信alias mapping須確保同一人於run內不因不同alias繞過限制；Python只能驗wire subject相等，無權自行推測身份。

## 4. 資源、約束與候選

Station(checkpoint)只定位置；Offering連exam與station，durationSec/resourceDemand屬Offering。Java提供可信capacityWindows及展開後effectiveOfferWindows（CP日曆∩ALLOW−BLOCK）；Python核對candidate完整包含於有效窗、duration與capacity。原始來源window refs與hash在snapshot保存。capacity變動時逐段累加，不把task跨段整段套單一容量。每站capacityWindows正長度、同站同版本不可重疊（相鄰合法）；gap表示關閉，不補0容量列。effectiveOfferWindows由Java完成來源ALLOW/BLOCK與CP營運區間運算，同offering先合併相鄰且無gap的開放區間。**capacity值變動本身不切斷營運window或candidate**，以免錯誤禁止跨容量分段的合法service。Python與Javachecker在所有assignment及capacity端點切片，對每段驗sum(resourceDemand)<=capacity；end與start同刻先移除結束負載，符合半開語意。共享跨站資源尚未定義；若來源需要，回UNSUPPORTED_CAPABILITY，不當作不存在。
Java配發candidateId，包含run/task/visit/session/ruleset/exam/offering/checkpoint/location/window、earliest/latestEnd/duration/resourceDemand。位置由選中的Offering決定，不存在每task唯一位置假設。窗口可多個，各自candidate；必做／選定task恰選一。Python不可增加candidate。v0.2的NoOverlap、subject唯一、首站與相鄰travel、L/U、分層Hash、strict JSON及checker失敗gate都是profile必備，不能因requiredCapabilities清單未列出而略過；額外capability若不支援仍明確拒絕。
### 4.1 僅實際相鄰任務的移動（A，P1-2）

travelEdges只放Java依核定policy選出的EDGE selectedSec與min/max、mobility/source；有向，不推反向／中點／同地點預設，HINT不進EDGE。**不假設三角不等式，不建立最短路閉包，也不以經過其他檢查代替缺失的直接edge。** 這裡edge表示兩個實際相鄰服務之間的有效移動事實。

每Visit以其選中assignments依開始時間得到唯一服務序列t1..tn（正duration加NoOverlap，orderNo必連續且與時間順序一致）。只對實際相鄰ti→ti+1驗start(i+1)>=end(i)+travel(selectedLocation(i),selectedLocation(i+1),mobility)。非相鄰兩項不得再加直接travel限制；它們如有PRECEDENCE仍只驗該規則本身的anchor/lag。等待時間可插入，不要求等號。
第一項：start(t1)>=initialObservation.atSec+travel(initialLocation,selectedLocation(t1),mobility)，同時滿足3.2的L。release限制service開始；若observation.atSec<release，允許在兩者之間移動，因此公式是max(L, observation.atSec+travel)，**不是max(release,observation.atSec)+travel**。這是wire語意，不代表已核定病人現場可移動的營運政策；實際可出發時間須由可信observation來源確認。首站同位置也必須顯式self-edge，不自動0。最後一項後不強加返回初始位置的travel或due約束。
Java初版coverage要求：每Visit initialLocation到每個可選candidate位置、以及不同選中task之所有candidate位置組合的有向edge（含相同位置），依mobility全部明確提供。此保守資料完整性需求不會新增非相鄰travel約束；任何缺邊回DATA_INCOMPLETE，不刪candidate後謊報INFEASIBLE。未來可依已證實的HARD順序縮減coverage，但不得靠猜測。資料中的額外edge合法且不會自動成為約束。

### 4.2 求解模型選擇（B，待Claude確認）

建議每Visit用dummy起終節點與單一連續路徑／AddCircuit等價模型；dummy回邊只封閉圖，**不加末站回初始位置的時間或travel**。每個選中task一個位置/Offering選擇，候選條件與相鄰arc條件聯動後才套travel；optional未選task不入route。NoOverlap是獨立HARD或等價已證明約束，不依賴不完整arc避免重疊。
Claude可選AddCircuit或其他精確successor模型，但須證明無斷開子迴圈、每task恰一次、首站觀察、跨位置選擇和F27非三角案例全部正確。舊model.py對所有task pair加直接travel的作法不適用，會把可行路徑錯判無解。此模型選擇不阻擋Java parser／hash／fixture／checker實作；Python求解整合前必確認。
constraints是Java依核定規則與occurrence配對解析的task-bound限制。PRECEDENCE含from/toTask、START/END anchor、min/max lag；硬約束不設penalty。FIRST／LAST必由已核定需求及policy產生明確precedence，不能補新task。沒支援的HARD種類必UNSUPPORTED_CAPABILITY，不可warning後略過。
softPreferences不阻擋可行性；END_BY示例以targetSec與taskIds表示。其他類型需新capability與明確定義；空腹臨床HARD與建議PRIORITY不得混合。
objective明確policyRef、direction、aggregation、components、weight（整數字串）、unit。proposal最小子集WEIGHTED_SUM/MINIMIZE，缺核定或未知component阻擋。LEXICOGRAPHIC只可版本協商後新增，不能以任意大權重替代。queueWaitSec不含travel；elapsedNonServiceSec含travel，名稱及計算必分開。全部目標加總先檢查CP-SAT整數溢位。

## 5. 分層Hash與可信性（A，P1-4）

### 5.1 精確範圍與產生順序

固定hashProfile=`JCS-SHA256-V1`。令H(x)=小寫64hex SHA-256(RFC8785 JCS產生的UTF-8 bytes(x))；無BOM、無額外換行。以下全是**明列key的object projection**，不是序列化Java record全部欄位，也不是掃描任意名字含hash的欄位後刪除。

snapshotHash=H({"snapshotProfile":"hc-scheduler-facts/0.2","facts":F})。F從payload複製下列完整子樹（保留所有陣列順序／null）：
`dataClass, capturedAt, time, session, ruleset, calendar, revisionVector, policies, visits, exams, tasks, locations, stations, offerings, capacityWindows, travelEdges, constraints, softPreferences, locks, initialObservationsComplete`。
這些是Java凍結的事實／來源／有效policy解析投影（包括task-bound規則與已核定travel選值），不是只有DB raw列，也不是宣稱字串本身可信。
**明確排除**：payload的scenarioId、effectiveOfferWindows、objective、executionMode、run、candidates，以及全部envelope、全部solver result／診斷。derived effective windows、candidate集合、求解目標實際配置與run限制仍由inputHash綁定。未列欄位不默認納入snapshot；新facts key須改snapshotProfile並更新schema／fixtures，不能任意忽略未知欄位。

inputHash=H({"contractVersion":contractVersion,"hashProfile":hashProfile,"correlationId":correlationId,"snapshotId":snapshotId,"snapshotHash":snapshotHash,"payload":完整payload})。
**只排除頂層inputHash本身**；此版envelope僅允許這七個key（六個被hash的key加inputHash）。payload.run含runId、parentRunId、capabilities、solverLimits；candidate、目標權重、derived windows、scenarioId全部納入。因此同snapshot不同run／limits必inputHash不同。結果不得混用。
baseRevisionHash=H(payload.revisionVector)，單獨方便live revision摘要比較，不取代snapshotHash、inputHash、逐task rowVersion或registry核定證據。

順序：Java核對完整事實與授權→凍結F並算snapshotHash→生成派生windows/candidates、run/options→算inputHash→保存完整三層輸入與canonical bytes。所有Hash計算均無自我引用；source.contentHash／catalogHash／policyHash保留，因為它們hash的是外部既定內容。Python驗算三者並echo；Python不能產生trusted=true或以hash相同宣稱Snapshot可信。

### 5.2 Canonical、Unicode與數字

依 [RFC 8785](https://www.rfc-editor.org/rfc/rfc8785.html) §3：先strict parse，duplicate key（含escape後同名）、invalid UTF-8、lone surrogate、NaN/Infinity均INPUT_INVALID；不做Unicode normalization，object key按UTF-16 code units排序，array不重排。字串escaping依JCS，不以Python sort_keys當全Unicode實作。
此應用profile更嚴格：求解payload所有JSON數字必須使用整數lexeme，禁止1.0、1e0、-0，布林不算整數；資料型別檢查在JCS之前。整數大小採第2節安全範圍，CP-SAT算式另驗溢位。大ID／revision／目標權重用字串；result的objective/gap及solver duration診斷採明確十進位字串，非標準數值不能以字串NaN繞過。
非BMP key（如U+1F600）與BMP U+E000排序、NFC/NFD不同bytes、escape等價字串、控制字元都列F17子案；不得先normalize再hash。需JCS相容實作或對此限定profile的完整測試，不能用ASCII範例成功取代Unicode驗收。
下方兩例僅ASCII／安全整數，已按明列projection重算Hash，compact sorted-key UTF-8於此子集與JCS一致；不聲稱本輪建立通用canonicalizer。source hashes是合成label的SHA-256，不是正式文件或核定證據。

### 5.3 信任與freshness

Java非wire evidence核實來源、scope、policy與完整性；Python核算只能驗內容一致。Java接收及未來發布前仍重查所有rowVersions、active calendar、demand/scope/owner/policy/locks/observations generation及來源撤銷，差異STALE_SNAPSHOT或授權拒絕，不回舊cache。hash不替代簽章／service identity，也不啟用正式provider或發布。

## 6. 執行狀態、鎖與初始版能力

本proposal可先實作INITIAL_PENDING_ONLY：只有PENDING、完整初始觀察與明確空locks才可走此profile。Task.status未知、IN_PROGRESS／COMPLETED、人工鎖或受取消影響的重排，缺完整shape即DATA_INCOMPLETE或UNSUPPORTED_CAPABILITY，不靜默剔除或重排。
後續execution profile提案：actualInterval(taskId,offeringId,startSec,endSec,observationRevision,source)、manualLock(taskId,candidateId,startSec,endSec,lockRevision,source)、inProgress(startSec,offeringId,observedAt,remainingDurationEvidence)。這些欄位尚未定完整wire schema；剩餘duration及可調整性須老師核定，未定不允許在本版輸入任意object。locks非空在INITIAL_PENDING_ONLY直接拒絕。CANCELLED不產生新assignment，但如何影響既有plan及後續task須另議，不能當全部正常PENDING。

## 7. 狀態分層與接受gate

resultStatus是處理結果，solver.solveStatus是原始CP-SAT狀態（未執行為NOT_RUN）；acceptanceStatus為Java獨立驗收狀態，publishStatus本版只能NOT_PUBLISHED。Python不能宣稱Java已接受。

| resultStatus | solver.solveStatus | assignments | 接受結果 |
|---|---|---|---|
| OPTIMAL | OPTIMAL | Pythoncheck通過才可附 | 待Java驗收；在該模型／目標下證明最優，不等於政策核定 |
| FEASIBLE | FEASIBLE | 同上 | 有可行解、未證明最優，不能顯示最佳化完成 |
| INFEASIBLE | INFEASIBLE；或完整HARD界線前處理證明時NOT_RUN | [] | 無解；後者必附HARD_WINDOW_EMPTY證據，不假稱CP-SAT證明；不改舊plan |
| UNKNOWN | UNKNOWN | [] | 未知；terminationReason可UNSPECIFIED，不能一律TIME_LIMIT |
| MODEL_INVALID | MODEL_INVALID | [] | 模型無效；不能改報資料無解 |
| DATA_INCOMPLETE | NOT_RUN | [] | 缺件，issues列code/path，不呼叫solver |
| INPUT_INVALID | NOT_RUN | [] | JSON/domain/parent錯誤；Java舊INVALID_INPUT映射此值 |
| SOLVER_UNAVAILABLE | NOT_RUN | [] | 套件／服務不可用；保留安全code，不傳stderr |
| CHECK_FAILED | 保留原始OPTIMAL/FEASIBLE供診斷 | [] | REJECTED；failure=RESULT_REJECTED，不得回可接受排程 |

UNSUPPORTED_CONTRACT／UNSUPPORTED_CAPABILITY／STALE_SNAPSHOT／SOLVER_FAILED是failure.code；resultStatus用INPUT_INVALID或CHECK_FAILED按發生層映射。服務deadline未拿到結果是運輸失敗，不偽造solver UNKNOWN；真正solver回UNKNOWN也不必然是TIME_LIMIT；停止原因依7.1的可靠證據判定。未知solver status拒絕協議，不悄悄映射成UNKNOWN。
Pythoncheck失敗時候選assignment僅可在受控診斷內保存，不放公共assignments；raw solveStatus可保留但resultStatus必CHECK_FAILED、acceptanceStatus=REJECTED。Javacheck失敗時也在Java建立CHECK_FAILED／REJECTED，不改寫原始solver診斷證據。沒有解的正常結果不需要偽造checker PASSED。
Java驗收順序：strict schema／capability → envelope/run/snapshot/hash/revision → parents與所有Task/candidate ID／exactly once及omissions → time/Offering/windows/resource/travel → HARD/locks/observations → SOFT與objective重算 → live freshness／授權。Pythonchecker只算附帶證據，不是授權。OPTIMAL證明本身不由Java重跑solver證明；Java驗可行性與目標數值，不冒稱獨立證明optimality。
### 7.1 Solver停止原因與診斷（A，P1-6）

solveStatus只使用原始CP-SAT回傳值；未呼叫為NOT_RUN。terminationReason是獨立enum：NOT_STARTED／PROVEN_OPTIMAL／PROVEN_INFEASIBLE／MODEL_REJECTED／TIME_LIMIT／DETERMINISTIC_LIMIT／CANCELLED／RESOURCE_LIMIT／UNSPECIFIED。原生OPTIMAL、INFEASIBLE、MODEL_INVALID可分別採相應已證明狀態理由；FEASIBLE/UNKNOWN若API沒有可靠原因一律UNSPECIFIED。不能由wallTime>=limit、與limit接近、或有設maxTimeSec就推定TIME_LIMIT。

只有受控執行器確知因該limit觸發停止，並保存具識別性的terminationEvidence（kind、source、code、observedAt）時才用TIME_LIMIT／DETERMINISTIC_LIMIT／CANCELLED／RESOURCE_LIMIT；若CP-SAT API沒有此能力，接受UNSPECIFIED而不補造證據。若受控服務deadline未取得solver回覆，另記運輸failure，不能編造原生UNKNOWN或無解。
結果solver.diagnostics必含wallTimeSec、deterministicTime、limits、terminationEvidence。deterministicTime是CP-SAT定義的deterministic量，不當作牆鐘秒；null表示API未提供。前兩者為非負十進位字串或null（API未提供），limits逐欄echo請求solverLimits，不填未設定的預設；terminationEvidence為可靠證據object或null。這些診斷不進任何input hash、不改結果接受gate。input solverLimits本版明列wallTimeSec/numWorkers/randomSeed/maxDeterministicTime，最後一欄用非負十進位字串或null（未設定）；壁鐘limit是正整數秒。observedAt同3.1 timestamp規則。

objectiveValue/bestBound/relativeGap用nullable十進位字串。提案gap=abs(objectiveValue-bestBound)/max(1,abs(objectiveValue))，MINIMIZE須bound<=objective；缺任一值回null。四捨五入只限gap顯示（提議12位HALF_EVEN），不能影響時間／狀態，老師另決定可接受gap。未知或非最優不填假0。
issues為有界code/path/severity/blocking，不攜真病人值或原始exception。CHECK_FAILED不允許WARNING掩蓋blocking。

## 8. 完整可解析的統一輸入 JSON

這是合成、未執行、未核定的新格式。三個相同exam的獨立occurrence；第三個optional未決不給candidate。兩處Offering、105秒duration、有向45/75秒travel、HARD順序及SOFT偏好均為測試值。此fixture不聲稱滿足老師的首末政策，使用隔離合成policy，不用來正式排程。

```json
{
  "contractVersion": "hc-scheduler/0.2-proposal",
  "hashProfile": "JCS-SHA256-V1",
  "correlationId": "SYN-REQUEST-1",
  "snapshotId": "SYN-SNAPSHOT-1",
  "snapshotHash": "ba2a22d92d440b8abad9a5424f8a3d3023218e3e2add952c4f896eb05ead8eb5",
  "payload": {
    "dataClass": "SYNTHETIC",
    "scenarioId": "SYN-CROSS-LANGUAGE-001",
    "capturedAt": "2099-01-01T15:59:00Z",
    "time": {
      "unit": "SECOND",
      "tickSec": 1,
      "epochAt": "2099-01-02T00:00:00.123456+08:00",
      "horizonSec": 3600,
      "timezoneRegion": "Asia/Taipei"
    },
    "session": {
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "mode": "LIVE",
      "status": "OPEN",
      "startsAt": "2099-01-02T00:00:00.123456+08:00",
      "endsAt": "2099-01-02T01:00:00.123456+08:00",
      "rowVersion": "1",
      "stateRev": "7",
      "activeCalRev": "1"
    },
    "ruleset": {
      "rulesetId": "2",
      "versionCode": "SYN-R1",
      "status": "APPROVED",
      "rowVersion": "1",
      "source": {
        "reference": "SYN-RULESET",
        "revision": "1",
        "contentHash": "d4c6a9565dd47259e2ed9f48e643077939bbf337dc1e6c15742bac75b22e834a",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      }
    },
    "calendar": {
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "calRev": "1",
      "rowVersion": "1",
      "status": "PUBLISHED",
      "source": {
        "reference": "SYN-CALENDAR",
        "revision": "1",
        "contentHash": "eb323c5587564cad4877eca7e17a46961c0f2556e536e55d5690aa700e2750bb",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      }
    },
    "revisionVector": {
      "sessionRowVersion": "1",
      "stateRev": "7",
      "rulesetRowVersion": "1",
      "calendarRev": "1",
      "calendarRowVersion": "1",
      "scopeGeneration": "1",
      "writerGeneration": "1",
      "observationRevision": "1",
      "lockRevision": "1",
      "policyRevision": "1"
    },
    "policies": {
      "scheduling": {
        "reference": "SYN-SCHEDULING",
        "revision": "1",
        "contentHash": "18b52cdc470566c2257b11a3eb588f1de00c60facbc8eb643f03eed5e308ea1f",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      },
      "objective": {
        "reference": "SYN-OBJECTIVE",
        "revision": "1",
        "contentHash": "e12e48d1925cac05bfc125fcb493f8e02f7930d5ab4ec051e4de189189dcfb18",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      },
      "travel": {
        "reference": "SYN-TRAVEL",
        "revision": "1",
        "contentHash": "44ef13cd1d8c71810e7bebfb9e4e2ce0911e0284c96b587be2832674f48c49e2",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      },
      "alias": {
        "reference": "SYN-ALIAS",
        "revision": "1",
        "contentHash": "050b2746bbd21c46d73f24ef95358dffc1f938a137eef22db6d73d91ca2de901",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      },
      "selection": {
        "reference": "SYN-SELECTION",
        "revision": "1",
        "contentHash": "db76e93ff3e2adfbfa1cd3542e26bfab38045187ca3a1667debffeb8266d0700",
        "generation": "1",
        "approvalStatus": "SYNTHETIC_TEST_ONLY"
      }
    },
    "visits": [
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "visitId": "3",
        "subjectRef": "SYN-SUBJECT-1",
        "occurrenceNo": "1",
        "status": "PLANNED",
        "flowMode": "ADVANCED",
        "mobilityProfile": "WALK",
        "rowVersion": "1",
        "releaseSec": 0,
        "dueSec": 3600,
        "initialObservation": {
          "locationId": "10",
          "atSec": 0,
          "source": {
            "reference": "SYN-OBSERVATION",
            "revision": "1",
            "contentHash": "befcfd62cc3bd548725bee0a113cfef10e964182ddd30e04ce9898cac7017b1b",
            "generation": "1",
            "approvalStatus": "SYNTHETIC_TEST_ONLY"
          }
        },
        "demandSource": {
          "reference": "SYN-DEMAND",
          "revision": "1",
          "contentHash": "25702f2d502c238f2372342c1a41ac2693ebd8eabe69a8dba1810b4f8f17f675",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY",
          "catalogHash": "b9a7fd4642f613bf495646b06c1af4e43479c2de128c22e1f4ca8297b03181a3",
          "policyRef": "SYN-DEMAND-POLICY",
          "policyHash": "f58cf74ccd22d18e6a198f6a060bde7e3f6cf77ec4ed2fead168c5a5ccb5a949"
        }
      }
    ],
    "exams": [
      {
        "examDefId": "5",
        "rulesetId": "2",
        "examCode": "SYN-EXAM",
        "kind": "EXAM",
        "flowRole": "NORMAL",
        "fastingMode": "NONE",
        "minFastSec": null
      }
    ],
    "tasks": [
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "taskId": "40",
        "visitId": "3",
        "examDefId": "5",
        "occurrenceNo": "1",
        "variantCode": "GENERAL",
        "required": true,
        "selectionDecision": "SELECTED",
        "selectionEvidenceRef": null,
        "status": "PENDING",
        "sourceKind": "LIVE",
        "rowVersion": "1",
        "earliestStartSec": 0,
        "latestEndSec": 3600,
        "completedSec": null
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "taskId": "41",
        "visitId": "3",
        "examDefId": "5",
        "occurrenceNo": "2",
        "variantCode": "GENERAL",
        "required": true,
        "selectionDecision": "SELECTED",
        "selectionEvidenceRef": null,
        "status": "PENDING",
        "sourceKind": "LIVE",
        "rowVersion": "1",
        "earliestStartSec": 0,
        "latestEndSec": 3600,
        "completedSec": null
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "taskId": "42",
        "visitId": "3",
        "examDefId": "5",
        "occurrenceNo": "3",
        "variantCode": "GENERAL",
        "required": false,
        "selectionDecision": "UNDECIDED",
        "selectionEvidenceRef": null,
        "status": "PENDING",
        "sourceKind": "LIVE",
        "rowVersion": "1",
        "earliestStartSec": 0,
        "latestEndSec": 3600,
        "completedSec": null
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
    "stations": [
      {
        "checkpointId": "6",
        "rulesetId": "2",
        "locationId": "10",
        "source": {
          "reference": "SYN-STATION-6",
          "revision": "1",
          "contentHash": "f391ab52d7b330e6c0a2647d8884f95b805c1a2afbbfdfcc9acaa41fa67b2295",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "checkpointId": "7",
        "rulesetId": "2",
        "locationId": "11",
        "source": {
          "reference": "SYN-STATION-7",
          "revision": "1",
          "contentHash": "66bb31f1c2798c05fa4eefa75b22f63afd1f34eec7edd6d08d9465024c2ddda4",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "offerings": [
      {
        "offeringId": "8",
        "rulesetId": "2",
        "examDefId": "5",
        "checkpointId": "6",
        "durationSec": 105,
        "resourceDemand": 1,
        "sourceMinutes": null,
        "source": {
          "reference": "SYN-OFFERING-8",
          "revision": "1",
          "contentHash": "46ed825ae9d11f0566cf829614892fc1b77dd90a6fcaa6dc0d0332b450bd315b",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "offeringId": "9",
        "rulesetId": "2",
        "examDefId": "5",
        "checkpointId": "7",
        "durationSec": 105,
        "resourceDemand": 1,
        "sourceMinutes": null,
        "source": {
          "reference": "SYN-OFFERING-9",
          "revision": "1",
          "contentHash": "1d122b8dd855234a7df044e2a2f8427753490faae4d9389bd62b7b8a58e4fbae",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "capacityWindows": [
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "cpWindowId": "60",
        "calRev": "1",
        "checkpointId": "6",
        "startSec": 0,
        "endSec": 3600,
        "capacity": 1,
        "source": {
          "reference": "SYN-CAPACITY-60",
          "revision": "1",
          "contentHash": "26bf0c56c0142e0a2068a87b86af708261a25dc133b445c56aea5045e7e3d0d7",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "cpWindowId": "61",
        "calRev": "1",
        "checkpointId": "7",
        "startSec": 0,
        "endSec": 3600,
        "capacity": 1,
        "source": {
          "reference": "SYN-CAPACITY-61",
          "revision": "1",
          "contentHash": "237b93e0430f409ad032e5aded4588db3753f38acd3401c7141fbe4e640c93ab",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "effectiveOfferWindows": [
      {
        "offeringId": "8",
        "windowNo": "1",
        "startSec": 0,
        "endSec": 3600,
        "sourceWindowRefs": [
          "60"
        ]
      },
      {
        "offeringId": "9",
        "windowNo": "1",
        "startSec": 0,
        "endSec": 3600,
        "sourceWindowRefs": [
          "61"
        ]
      }
    ],
    "travelEdges": [
      {
        "travelId": "70",
        "fromLocationId": "10",
        "toLocationId": "10",
        "mobilityProfile": "WALK",
        "selectedSec": 0,
        "minSec": 0,
        "maxSec": 0,
        "source": {
          "reference": "SYN-TRAVEL-70",
          "revision": "1",
          "contentHash": "44d33a5cf53d884ca8c154f98960d4363961d9d5c008aac733b772227a331197",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "travelId": "71",
        "fromLocationId": "11",
        "toLocationId": "11",
        "mobilityProfile": "WALK",
        "selectedSec": 0,
        "minSec": 0,
        "maxSec": 0,
        "source": {
          "reference": "SYN-TRAVEL-71",
          "revision": "1",
          "contentHash": "5727675e134284e9c036309de0c726b32f74dfc34384050d2a14918d6d1858e8",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "travelId": "72",
        "fromLocationId": "10",
        "toLocationId": "11",
        "mobilityProfile": "WALK",
        "selectedSec": 45,
        "minSec": 45,
        "maxSec": 45,
        "source": {
          "reference": "SYN-TRAVEL-72",
          "revision": "1",
          "contentHash": "5e41440294a80a6e955fd9c1e86660789f2bcf0bc79fcc2fefea437e1cdd15c1",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      },
      {
        "travelId": "73",
        "fromLocationId": "11",
        "toLocationId": "10",
        "mobilityProfile": "WALK",
        "selectedSec": 75,
        "minSec": 75,
        "maxSec": 75,
        "source": {
          "reference": "SYN-TRAVEL-73",
          "revision": "1",
          "contentHash": "23847922894986e3a2aa2843d5174583a73e3fdb7f314803bc82c833309a4ee1",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "constraints": [
      {
        "constraintId": "80",
        "type": "PRECEDENCE",
        "strength": "HARD",
        "fromTaskId": "40",
        "toTaskId": "41",
        "fromAnchor": "END",
        "toAnchor": "START",
        "minLagSec": 0,
        "maxLagSec": null,
        "source": {
          "reference": "SYN-HARD",
          "revision": "1",
          "contentHash": "afd5cc658fefcd0dbfda33e767ac678172a309b6077547b337e2505c7ad6b656",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "softPreferences": [
      {
        "preferenceId": "81",
        "type": "END_BY",
        "taskIds": [
          "41"
        ],
        "targetSec": 180,
        "source": {
          "reference": "SYN-SOFT",
          "revision": "1",
          "contentHash": "edf642bf839063e5ba4f776e7177c8331f497a9d0f58eaca0d06a64c98502d23",
          "generation": "1",
          "approvalStatus": "SYNTHETIC_TEST_ONLY"
        }
      }
    ],
    "objective": {
      "policyRef": "SYN-OBJECTIVE",
      "direction": "MINIMIZE",
      "aggregation": "WEIGHTED_SUM",
      "components": [
        {
          "componentId": "MAKESPAN",
          "unit": "SECOND",
          "weight": "1"
        },
        {
          "componentId": "END_BY:81",
          "unit": "SECOND",
          "weight": "2"
        }
      ]
    },
    "locks": [],
    "initialObservationsComplete": true,
    "executionMode": "INITIAL_PENDING_ONLY",
    "run": {
      "sessionId": "9007199254740993",
      "rulesetId": "2",
      "runId": "900",
      "parentRunId": null,
      "requiredCapabilities": [
        "SECONDS",
        "OCCURRENCE",
        "CROSS_LOCATION_CANDIDATES",
        "PRECEDENCE",
        "CAPACITY_WINDOWS",
        "UNSELECTED_OPTIONAL_EXCLUSION"
      ],
      "solverLimits": {
        "wallTimeSec": 10,
        "numWorkers": 1,
        "randomSeed": 1,
        "maxDeterministicTime": null
      }
    },
    "candidates": [
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "candidateId": "100",
        "runId": "900",
        "taskId": "40",
        "visitId": "3",
        "examDefId": "5",
        "offeringId": "8",
        "checkpointId": "6",
        "locationId": "10",
        "windowNo": "1",
        "earliestSec": 0,
        "latestEndSec": 3600,
        "durationSec": 105,
        "resourceDemand": 1
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "candidateId": "101",
        "runId": "900",
        "taskId": "40",
        "visitId": "3",
        "examDefId": "5",
        "offeringId": "9",
        "checkpointId": "7",
        "locationId": "11",
        "windowNo": "1",
        "earliestSec": 0,
        "latestEndSec": 3600,
        "durationSec": 105,
        "resourceDemand": 1
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "candidateId": "102",
        "runId": "900",
        "taskId": "41",
        "visitId": "3",
        "examDefId": "5",
        "offeringId": "8",
        "checkpointId": "6",
        "locationId": "10",
        "windowNo": "1",
        "earliestSec": 0,
        "latestEndSec": 3600,
        "durationSec": 105,
        "resourceDemand": 1
      },
      {
        "sessionId": "9007199254740993",
        "rulesetId": "2",
        "candidateId": "103",
        "runId": "900",
        "taskId": "41",
        "visitId": "3",
        "examDefId": "5",
        "offeringId": "9",
        "checkpointId": "7",
        "locationId": "11",
        "windowNo": "1",
        "earliestSec": 0,
        "latestEndSec": 3600,
        "durationSec": 105,
        "resourceDemand": 1
      }
    ]
  },
  "inputHash": "9ba74a1cddecd3fd5c2e8dbc3f189d04294fbd02832de6ad83aa5d2858057737"
}
```

## 9. 完整可解析的統一輸出 JSON

手工構造的可行候選示例，**不是實際求解／測試證據**。Task40為[0,105)，Task41為[160,265)，travel45秒、空檔55秒滿足；soft end-by180偏離85秒，以下目標應為265+2*85=435。Java尚未驗收且不發布，Python不得替Java填PASSED。bestBound未知故gap=null。

```json
{
  "contractVersion": "hc-scheduler/0.2-proposal",
  "correlationId": "SYN-REQUEST-1",
  "snapshotId": "SYN-SNAPSHOT-1",
  "inputHash": "9ba74a1cddecd3fd5c2e8dbc3f189d04294fbd02832de6ad83aa5d2858057737",
  "run": {
    "sessionId": "9007199254740993",
    "rulesetId": "2",
    "runId": "900",
    "calRev": "1",
    "baseStateRev": "7",
    "baseRevisionHash": "8fd56cfb31d9c4c859e640d3ad69ba3756cc63e35a9cc06ebe92c9d731e30b7f",
    "parentRunId": null
  },
  "resultStatus": "FEASIBLE",
  "solver": {
    "solveStatus": "FEASIBLE",
    "terminationReason": "UNSPECIFIED",
    "engine": "CP-SAT",
    "engineVersion": "SYN-ILLUSTRATION-NOT-EXECUTED",
    "objectiveValue": "435",
    "bestBound": null,
    "relativeGap": null,
    "gapFormula": "ABS_OBJ_BOUND_OVER_MAX_1_ABS_OBJ",
    "components": [
      {
        "componentId": "MAKESPAN",
        "value": "265",
        "weight": "1",
        "weightedValue": "265"
      },
      {
        "componentId": "END_BY:81",
        "value": "85",
        "weight": "2",
        "weightedValue": "170"
      }
    ],
    "diagnostics": {
      "wallTimeSec": null,
      "deterministicTime": null,
      "limits": {
        "wallTimeSec": 10,
        "numWorkers": 1,
        "randomSeed": 1,
        "maxDeterministicTime": null
      },
      "terminationEvidence": null
    }
  },
  "pythonCheck": {
    "status": "PASSED",
    "violations": []
  },
  "javaValidation": {
    "status": "NOT_RUN"
  },
  "acceptanceStatus": "PENDING_JAVA_VALIDATION",
  "publishStatus": "NOT_PUBLISHED",
  "assignments": [
    {
      "runId": "900",
      "taskId": "40",
      "visitId": "3",
      "candidateId": "100",
      "offeringId": "8",
      "checkpointId": "6",
      "locationId": "10",
      "orderNo": "1",
      "startSec": 0,
      "endSec": 105
    },
    {
      "runId": "900",
      "taskId": "41",
      "visitId": "3",
      "candidateId": "103",
      "offeringId": "9",
      "checkpointId": "7",
      "locationId": "11",
      "orderNo": "2",
      "startSec": 160,
      "endSec": 265
    }
  ],
  "omissions": [
    {
      "taskId": "42",
      "reason": "OPTIONAL_UNDECIDED"
    }
  ],
  "failure": null,
  "issues": [],
  "isOfficialSchedule": false,
  "hashProfile": "JCS-SHA256-V1",
  "snapshotHash": "ba2a22d92d440b8abad9a5424f8a3d3023218e3e2add952c4f896eb05ead8eb5"
}
```

## 10. 尚待核定及實作順序

1. A類wire／時間／Hash／狀態規則已收斂，可開始離線schema、fixtures、adapter及獨立checker；Claude確認B類路徑與容量編碼後再整合solver。這不是正式API或業務核定。
2. 先實作29的離線shared fixtures／schema／hash與adapter tests，再做合成秒模型；保留既有0.1原型與Java draft1測試，不修改Oracle。
3. 初版只INITIAL_PENDING_ONLY。完整execution／共享resource／lexicographic未定前需明確拒絕，不能自動降級。
4. 老師提供需求／variant／首末／HARD、容量／位置／mobility／travel、optional與目標政策；使用者決定alias／source registry／IdP／writer／部署／保留。正式snapshot provider與發布另案。
5. 所有結果先未發布候選；新契約／fixture通過都不啟用正式V2讀寫。Java F4C occurrence1等現有限制本輪未改，新DTO設計不宣稱既有登記已支援重訪。


## 11. 第一次跨語言測試後的收斂修補（v0.2不改版、不重新設計）

基底2f38ee9。使用者提供Python 4d644bd27c633101e8c3b0d283180f772d149753（尚未Push）的第一次測試紀錄：原30案8接受/22拒絕與Java manifest吻合、4 canonical vectors一致、336 tests通過；本輪未讀該未Push程式或重跑Python。以下是雙端後續需共同遵循的技術決定，不代表正式醫療來源／政策核定。

### 11.1 六項差異的唯一判定

| 差異 | 本輪明確決定 | 拒絕／責任 |
|---|---|---|
| Ruleset/Calendar/source status | Ruleset.status只接受精確APPROVED；Calendar.status只接受精確PUBLISHED；非null非空但其他字串（包含未知值）拒絕SOURCE_UNAPPROVED。source.approvalStatus只接受APPROVED或SYNTHETIC_TEST_ONLY，且**目前parser整體只收dataClass=SYNTHETIC** | DATA_INCOMPLETE/SOURCE_UNAPPROVED；錯型別、空白、控制字元先按schema拒絕。這只是合成wire接受條件，不是可信registry/approval驗收；APPROVED字樣也不自授權。production仍deny，本機標籤不擴大到正式環境 |
| Candidate L/U | 必須精確等於3.2節不含candidate本身的交集，不允許擴大或縮小；不因仍可放入duration就接受隱藏pruning | INPUT_INVALID/CANDIDATE_BOUNDS_INVALID；若有額外核定HARD限制，先用已有task/Visit/window表示，不能在candidate暗縮 |
| 已選task缺candidate | 尚有可用已知窗卻漏列candidate、缺匹配Offering、缺其有效窗或排除證據：DATA_INCOMPLETE/CANDIDATE_MISSING。null/缺必需facts先MISSING_FACT，缺travel仍TRAVEL_EDGE_MISSING。只有明確HARD facts可數學證明不可能時用HARD_WINDOW_EMPTY | INFEASIBLE是前處理結果，solveStatus=NOT_RUN，非CP-SAT回INFEASIBLE；不把來源不明、缺清單或缺核定當無解。具體充分條件見下段 |
| optional selectionEvidenceRef | wire只保留opaque reference；optional+SELECTED缺ref→SELECTION_EVIDENCE_MISSING；有ref但可信non-wire port未驗證→SELECTION_EVIDENCE_UNVERIFIED。default port unavailable | 兩者DATA_INCOMPLETE；required=true必SELECTED但不要求optional專用ref。Python若只驗wire必另標可信核定未完成；若聲稱共同驗收通過，必跑同manifest明確合成test evidence harness。不能拿payload/manifest自報批准作正式授權 |
| scenarioId | 選填診斷欄位：可省略或顯式null；非null須合法非空白字串。省略/null/字串保持不同JSON狀態，不互相補值 | 不進snapshotHash；完整payload進inputHash，三種狀態Hash可不同。不能拿scenarioId當run/Visit/patient identity |
| 字串 | wire字串（含key）拒絕C0 U+0000..001F、DEL/C1 U+007F..009F與純空白；不trim、不normalize。schema min/max長度按Unicode scalar/code point計，通常1..512；opaque字串保留有效前後空白而ID/enum仍精確match | INPUT_INVALID/VALUE_INVALID；lone surrogate仍INVALID_UNICODE。JSON parser資源上限與field長度不同，不能以Java String.length或Python各自isspace取代共同規則 |

純空白判定固定Unicode White_Space集合：U+0009..000D、0020、0085、00A0、1680、2000..200A、2028、2029、202F、205F、3000。控制字元先拒絕；這個集合保持固定，不隨語言runtime版本改變。512個非BMP emoji是512個scalar（Java UTF16是1024 code units），應接受；513拒絕。此規則只適用**wire-domain schema**：JCS canonicalizer仍能忠實escape合法JSON控制字元，不可改動F17已有4個canonical golden vectors，也不對hash資料偷偷刪字元。

HARD_WINDOW_EMPTY目前實作的保守充分條件：對缺candidate的selected task，(a) Visit/Task/horizon原始L>=U，任意正duration皆無法容納；或(b) 有匹配Offering，每個匹配Offering都有已明列並驗過capacity來源覆蓋的有效窗，逐一交集後全部小於其duration。缺任何Offering的有效窗／排除證據時不走(b)。只因candidate list空、可能資源不足、travel可能太長、或來源已撤銷，不足以作此證明。這是對明列合成facts的數學判斷，仍不代表snapshot可信或正式無解；沒有新增wire completeness/approved旗標。

驗證分層順序為strict parse→schema/profile/time→snapshot/input hash→parent/source/selection/candidate分類；若同案多個非法條件，應用單一缺陷子案驗code，不能靠任意字典迭代順序建立多重錯誤golden。

### 11.2 rawSha256是Git原始bytes，不是canonical Hash

rawSha256=小寫SHA256(檔案原始bytes)，不做任何LF/CRLF、BOM、空白或UTF8正規化。它與snapshotHash/inputHash/baseRevisionHash及Git blob object ID都不同；Git object ID不能當raw SHA256。
shared-contract-fixtures/hc-scheduler-0.2/.gitattributes用`* -text`，固定checkout/checkin bytes；classpath schema mirrors亦以root .gitattributes的精確json路徑設-text，避免Windows來源變CRLF而與共用副本不同。既有30個input固定為2f38ee9實際blob bytes，只改manifest中24個錯誤raw digest；不改其業務欄位、expectedStatus/code或canonical hashes。新檔在此policy下以原始bytes產生，暫存後必與index blob再核對。
manifest.cases逐案rawSha256，manifest.artifacts涵蓋整個fixture樹的原始檔（包括schema/result/vector/README/attributes），唯獨manifest本身不自hash，避免循環；CI測全部digest與inventory，不能遇到CRLF就自動normalize通過。Windows另用git checkout-index到全新target子目錄核對checkout/index/manifest三者，不切換分支、不覆寫工作檔。

### 11.3 v0.2 contractCode分類表

contractCode在Java對應SchedulerContractException.code()，status對應status()；這裡是共同技術診斷語意，**不新增或猜測failure/issue JSON object欄位shape**。Python可保留內部例外名稱，但對共享案例回此code/status。這些不是HTTP status。

| 類別 | status | contractCode | 定義 |
|---|---|---|---|
| 解析錯誤 | INPUT_INVALID | INVALID_JSON | malformed JSON、duplicate/escape後同名key、invalid UTF8、NaN/Infinity、trailing root |
| 解析錯誤 | INPUT_INVALID | INVALID_UNICODE | lone surrogate／非法Unicode sequence |
| 解析錯誤 | INPUT_INVALID | INTEGER_LEXEME_INVALID | 浮點lexeme、指數、-0或禁止的有號整數寫法 |
| 資源界線 | INPUT_INVALID | RESOURCE_LIMIT | bytes/depth/token/string/array等已配置上限；parser底層受限亦可能先投INVALID_JSON，不能當醫療缺件 |
| 結構無效 | INPUT_INVALID | TYPE_INVALID、UNKNOWN_FIELD、VALUE_INVALID | 型別／未知key／值域、字串與pattern；bool不能當int |
| 結構無效 | INPUT_INVALID | DUPLICATE_ID、DUPLICATE_TASK_KEY | entity ID重複／(visit,examDef,occurrence)重複 |
| 結構無效 | INPUT_INVALID | PARENT_MISMATCH、REFERENCE_UNKNOWN | 父資源跨session/ruleset/cal/run或找不到ID |
| 結構無效 | INPUT_INVALID | SELECTION_CONFLICT | required與decision矛盾／未選task卻有candidate |
| 結構無效 | INPUT_INVALID | MULTIPLE_VISITS_PER_SUBJECT | 初版run內subjectRef對多Visit |
| 結構無效 | INPUT_INVALID | CANDIDATE_BOUNDS_INVALID、DURATION_MISMATCH | candidate不是精確交集／放不下正duration，或sourceMinutes與秒不符 |
| 結構無效 | INPUT_INVALID | CAPACITY_WINDOW_OVERLAP、WINDOW_COVERAGE_INVALID | capacity來源區間重疊或effective window缺連續來源覆蓋 |
| 時間無效 | INPUT_INVALID | TIME_FORMAT_INVALID、TIME_PRECISION_UNSUPPORTED、TIME_WINDOW_INVALID | timestamp語法／>6位／相對差非整秒／範圍錯 |
| 時間無效 | INPUT_INVALID | TIMEZONE_MISMATCH、EPOCH_MISMATCH | region-offset矛盾／epoch與session起始Instant不等 |
| 完整性無效 | INPUT_INVALID | SNAPSHOT_HASH_MISMATCH、INPUT_HASH_MISMATCH | 指定projection的SHA256不符 |
| 完整性無效 | INPUT_INVALID | INTEGER_RANGE_INVALID | standalone canonical helper超出安全整數範圍；wire通常先VALUE_INVALID |
| 資料缺漏 | DATA_INCOMPLETE | MISSING_FACT | 必需key/null未知、initialObservationsComplete=false；直接對不完整tree呼叫hash helper屬錯誤API使用，helper可回INPUT_INVALID/MISSING_FACT，不能當已驗證wire結果 |
| 資料缺漏 | DATA_INCOMPLETE | SOURCE_UNAPPROVED | Ruleset/Calendar/approval status未達精確條件；不是已正式核定 |
| 資料缺漏 | DATA_INCOMPLETE | SELECTION_EVIDENCE_MISSING、SELECTION_EVIDENCE_UNVERIFIED | 選做ref缺少／存在但可信port未核實 |
| 資料缺漏 | DATA_INCOMPLETE | CANDIDATE_MISSING、TRAVEL_EDGE_MISSING、EMPTY_SELECTED_TASKS | candidate缺列且尚不能證明無解／必要有向邊缺失／初版無selected task |
| 版本不支援 | INPUT_INVALID | UNSUPPORTED_CONTRACT | contractVersion或hashProfile不支援，不降級 |
| 能力不支援 | INPUT_INVALID | UNSUPPORTED_CAPABILITY、UNSUPPORTED_STAGE1_SHAPE | executionMode、tick/capability/constraint/objective或stage1尚未定完整的非空shape；不能改報無解 |
| 前處理無解 | INFEASIBLE | HARD_WINDOW_EMPTY | 明列HARD窗數學證明空；solver未執行。不是缺資料或求解器INFEASIBLE |
| 結果拒絕 | INPUT_INVALID | RESULT_NOT_ACCEPTED、RESULT_BINDING_MISMATCH、BASE_REVISION_HASH_MISMATCH、TERMINATION_EVIDENCE_MISSING | 狀態／正式發布宣稱、原輸入關聯、revision摘要或停止證據不符；stage1不等於完整結果驗收 |
| 正式資料拒絕 | INPUT_INVALID | NON_SYNTHETIC_DATA_REJECTED | 目前不接受任何非SYNTHETIC資料，不以source字樣繞過 |

上述表按Java既有實際code整理；HARD_WINDOW_EMPTY為本次補上的明確前處理分類。DATA_INCOMPLETE不等於等待時間到就可忽略；能力不支援也不可略過HARD繼續求解。正式身份、核定來源、writer fence及發布仍維持未實作／拒絕。
