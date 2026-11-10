# Java／Python 共用合成 Fixture 計畫

日期：2026-11-10。狀態：計畫，未建立fixture檔案、未實作adapter／solver／validator。本輪不重跑190／87項或效能測試。依據27的ZIP原始碼及28未核定proposal；不是正式資料或發布驗收。

## 1. 組織與信任

建議未來獨立shared-contract-fixtures/hc-scheduler-0.2/（本輪採定的下一階段共享路徑，尚未建立），本輪不建立。每案含input.json、expected.json及需要時candidate-result.json；manifest列caseId、契約版本、raw fixture SHA-256、用途與預期階段。不使用真實PATIENT／人名／醫療紀錄，subject皆SYN-，數字ID為隔離測試值。
Golden JSON由雙方review固定，不能在各語言測試時各自產生不同預期。合法範例hash須真算；版本衝突案例依28分層重算snapshotHash與inputHash以隔離STALE_SNAPSHOT測試，hash破壞案則故意不重算。expected.json不放入求解payload hash。
Java驗Java可信evidence／授權／版本／結果，Python驗解析／hash／能力／可行性；兩方均拒絕結構不合法。Python不能從APPROVED字串自行取得正式grant。合成evidence只由測試程式明確注入，不修改production default deny。
求解器結果可能不唯一，不比逐項時間的唯一golden最優解。基礎契約先用手工可行／故意錯誤result測validator；solver測試另檢查invariants、允許狀態與重算目標，不要求每台機器一定OPTIMAL。

## 2. 必要案例與預期責任

| ID | 合成變化／明確預期 | Java責任 | Python責任 |
|---|---|---|---|
| F01 多Task正常 | 28完整範例；40/41必做，42未決，2個Offering位置；預期40/41各一assignment、42 omission | 手工result435僅可行值；獨立算術界線與四組選擇驗算最佳值270（第5節），仍未發布 | 解析全欄位，模型可行，回原ID／metadata；不必固定同一解 |
| F02 同exam多次 | 同visit/exam occurrence1/2、不同taskId合法；重複natural key拒絕 | 驗自然鍵；不得誤判所有同exam重複 | 不再用patient#exam作key；兩次各一assignment |
| F03 必做／選做 | required=false+UNDECIDED不產candidate；SELECTED+已核實合成evidence可排；SELECTED缺evidence阻擋；required=true+EXCLUDED不合法 | evidence由可信testport；缺證據DATA_INCOMPLETE，矛盾INPUT_INVALID | 保留boolean／decision，不自動選optional；缺件不solve |
| F04 跨位置Offering | 同task候選位於10/11；capacity／travel限制迫使改選位置 | 驗所選offering→station→location | 不再EXAM_LOCATION_NOT_UNIQUE；以chosen candidate計travel |
| F05 非整分鐘 | 105秒duration、45秒travel、整秒offset合法 | 精確還原不捨入；舊分鐘adapter拒絕 | 新秒模型保105，禁止轉2分鐘 |
| F06 有向travel | 10→11=45，11→10=75；缺反向及缺mobility兩子案 | 各方向核實；缺必要邊DATA_INCOMPLETE | 不自動對稱或補0；實際指派重驗 |
| F07 HARD順序 | 40 END→41 START minLag20；構造40[0,105)、41[110,215)違反，即使SOFT改善也拒絕 | RESULT_REJECTED／CHECK_FAILED | 支援才solve；checker抓lag，不用權重抵銷 |
| F08 版本過期 | 保存stateRev7，result echo7但Java當下8；另案result自報8、run/task rowVersion/需求generation改變 | STALE_SNAPSHOT；不可接受，不能僅驗hash | 必須echo原snapshot；沒有權威判斷live版本 |
| F09 Task ID重複 | 不同occurrence共用taskId；或input合法但result同task兩assignment | input INPUT_INVALID；result CHECK_FAILED | 解析／checker拒絕，不覆蓋dict後繼續 |
| F10 checker失敗 | 手工FEASIBLE result或fault injection產生overlap／capacity超限；不等solver偶然產生錯解 | 即使pythonCheck=PASSED也獨立拒絕；變造checker不得通過 | resultStatus CHECK_FAILED，assignments=[]，保raw solveStatus診斷 |
| F11 UNKNOWN | 手工result／stub注入UNKNOWN；wallTime>=limit但無可靠原因仍UNSPECIFIED；另子案有可靠停止事件證據 | 不標無解／最佳；不覆蓋現有plan | resultStatus UNKNOWN，terminationReason UNSPECIFIED；可靠停止事件證據才TIME_LIMIT，無assignments |
| F12 DATA_INCOMPLETE | duration/capacity/位置/必要travel/需求核定任一缺失；0travel顯式合法、null未知 | 明列code/path；不呼叫solver | 驗證失敗前cp_loader spy次數0；不可補1／17:00 |
| F13 跨午夜 | 2099-01-01T23:59:30+08到翌日00:10:30，horizon660，task offset45 duration105 | 還原翌日00:00:15至00:02:00 | 不用endLocal-startLocal；保秒 |
| F14 微秒共同epoch | epoch .123456，結束同微秒+105秒合法；結束.123457則差非整秒 | TIME_PRECISION_UNSUPPORTED，不截斷 | 不能以round轉秒；拒絕前不建模 |
| F15 時區／DST | 同一Instant以Z與+08表示；NY 2026-11-01 01:30重複時段，-04與-05相差3600秒；2026-03-08 02:30不存在 | 驗region與offset；相同Instant但不同lexical payload須各自hash；缺offset／矛盾拒絕 | 使用給定epoch，不猜local；精確還原 |
| F16 集合外ID／parent錯 | result跨session/ruleset/run，visit錯、candidate不屬task、station不屬offering | CHECK_FAILED；不能只驗task存在 | checker需驗所有parents及candidate集合 |
| F17 Hash/profile | Unicode UTF-16排序（U+1F600與U+E000）、NFC/NFD不normalize、escape等價、lone surrogate、key/array重排、超53-bit字串ID、數字版本、不合法UTF-8、duplicate key；snapshot/input變更矩陣 | RFC8785一致；key重排同hash，array重排不同；非法拒絕 | 同golden digest；不能用一般sort_keys聲稱全部相容 |
| F18 locks／execution | INITIAL_PENDING_ONLY出現IN_PROGRESS／COMPLETED／非空manual lock，不能默認可重排 | 明確UNSUPPORTED_CAPABILITY／DATA_INCOMPLETE；無發布 | 不得將其當PENDING；不支援即不solve |
| F19 時窗／資源 | capacity分段、BLOCK洞、resourceDemand2>cap1；人工result跨BLOCK或超capacity | 按timeline／消耗獨立拒絕 | 不再單一static cap或每task消耗固定1 |
| F20 status完整集 | OPTIMAL/FEASIBLE/INFEASIBLE/MODEL_INVALID；INPUT_INVALID、SOLVER_UNAVAILABLE、未知status | 按28映射；無解無assignment；未知協議拒絕 | 無套件NOT_RUN；不得偽造feasible／unknown |
| F21 gap／objective | feasible435、bound400，gap=35/435；null bound→null gap；MINIMIZE bound>435錯；0objective/0bound合法0 | 重算component與gap；不以gap取代hard validator | 十進位字串，保方向／公式，不能FEASIBLE自動gap0 |
| F22 strict type | startSec=true、required="false"、variant null、capacity0、travel0／null分開 | 非型別拒絕；合法顯式0 travel不誤阻擋 | 不以isinstance(bool,int)或bool("false")放行 |
| F23 首末／未知HARD | 不完整FIRST/LAST需求，未知rule capability，空腹觀察缺失 | 未核定／缺資料DATA_INCOMPLETE，不補task | 不warning後忽略HARD；SOFT偏離可報而不阻擋 |
| F24 撤銷與偽核定 | 原snapshot核定後source撤銷／scope撤權；wire自報APPROVED | live testport拒絕；不得last-good-cache fallback | 不據wire批准正式運作；只synthetic執行 |


| F25 Visit不重疊／subject | 手工result同Visit兩task [0,105)、[100,205)；另input同subjectRef兩Visit（不同visitId） | 前者CHECK_FAILED，後者INPUT_INVALID/MULTIPLE_VISITS_PER_SUBJECT；alias可信mapping另測同人不同alias拒絕 | checker驗NoOverlap；parser先驗subject唯一；不得靠SOFT遮蔽 |
| F26 首站移動 | initial atSec=20位置10、候選位置11 travel45，releaseSec=30；首站最早65；start64失敗／65成功。第二子案releaseSec=100，at20+travel45，start100成功（不能算145） | 依max(L,at+travel)獨立驗；缺初始位置／edge DATA_INCOMPLETE | successor dummy首邊正確，不默認首程0；不同候選位置逐一處理 |
| F27 非三角travel | 三task A/B/C duration10，init A at0，A→B=1、B→C=1、A→C=100；完整其餘有向邊與self-edge皆明列；HARD A先B先C，合法[0,10)、[11,21)、[22,32) | 只驗相鄰，接受該手工result；不因A→C=100誤拒絕 | model不得加非相鄰A→C travel；須能找到可行解而非誤報INFEASIBLE；不要求唯一解 |
| F28 七位小數 | epoch .1234567或.1234560，即使後者可整除微秒也拒絕；session/capturedAt另做相同變體；六位共同epoch合法 | raw lexical檢查在parser截斷前，INPUT_INVALID/TIME_PRECISION_UNSUPPORTED | 同式拒絕且不建模；不能先fromisoformat後才看精度 |
| F29 跨時段容量 | 同站[0,100) cap2、[100,300) cap1；A[50,150) demand1合法跨段；B[60,90) demand1可共存；B[90,110)則於[100,110)超載。另gap/BLOCK與同刻end/start | 端點掃描；合法跨段不因candidate被容量界線切斷而誤拒；overlap capacity來源INPUT_INVALID | 動態capacity精確模型待Claude編碼；checker獨立掃描，同刻先end後start |
| F30 多層界線 | H300、release20/due240、task earliest30/latest220、candidate[40,210)、effective window[10,200)、duration50：L40/U200；start40及150合法，39/151拒絕；完整空交集與null/缺鍵分案 | 原始界線重新交集；candidate應物化[40,200)，故意放寬latest210的wire變體INPUT_INVALID；raw推導空交集為INFEASIBLE前處理，不混缺件 | 相同L/U公式；null=已確認無額外限制，缺鍵／缺facts DATA_INCOMPLETE；不round/prune隱藏可行解 |

F25～F30新增，F01～F24全部保留；總計30組案例家族，各含多個子案。Claude報告F31處中斷，**未收到F31／F32內容，不保留猜測編號或自行補題**。

## 3. 各層測試順序

1. schema／golden hash／秒轉換／ID／null與錯誤envelope純測試，不安裝solver即可驗，先處理F02/03/05/08/09/12～18/20～24結構分支。
2. Java input adapter與Python input adapter都讀相同fixture，輸出相同normalized facts（保原ID／版本／candidate），不得重排陣列再偷偷改hash。
3. 兩端checker讀手工F01合法result與F07/09/10/16/19惡意result；即使偽造pythonCheck=PASSED，Java仍必須拒絕。
4. Python model秒級occurrence／cross-location／calendar／HARD能力實作後才跑小型合成求解；不重跑原5／20／50人效能基準、不宣稱一定OPTIMAL。
5. 模擬transport timeout、丟失回覆／重送及晚到result屬後續整合測試，本輪不建立服務路由。Oracle freshness／CAS與writer交易仍須另案隔離DB驗收，fixture不能證明真庫安全。

## 4. 驗收門檻與待決策

28的A類版本、hash profile、candidate ownership與INITIAL_PENDING_ONLY範圍已作工程收斂，可開始離線fixture實作；B類求解模型待Claude確認；不必等待正式醫療資料，但必須每案明確SYNTHETIC與無發布。老師政策在fixture可用隔離合成policy測機制，不能藉合成policy代替正式核定。
每案應保存兩端實際工具版本、命令／log、case hash、assertion及pass/fail；目前本輪皆「未執行」，不是新增測試通過紀錄。
受控fixture僅證明契約子集，未涵蓋可信provider、完整execution、shared resource、臨床政策、IdP、writer fence或Oracle發布。現有190／87項歷史結果不得用來宣稱新0.2契約已兼容。


## 5. F01的270最佳值：獨立驗算範圍

限28目前明列的合成facts：40先41、各duration105、release0、init位置10 at0、自移動0、可同選Offering8／station6、optional42未決不排。目標Cmax+2*max(0,end41−180)，非負權重，無其他約束。NoOverlap與順序推出end41>=210且Cmax=end41，故objective>=210+2*30=270。手工解40[0,105)、41[105,210)同位置10達下界，因此270在**這一特定fixture**確為最佳；不是435範例最優，也不是老師正式目標。
另以獨立於solver的四組Offering組合最早排程算術列舉：8/8→(end41=210,obj270)，8/9→(255,405)，9/8→(330,630)，9/9→(255,405)。等待只會增加此目標，各組最早值已足夠；本輪文件核對腳本再次列舉並assert最小270，沒有呼叫OR-Tools或重跑既有測試。
下階段Java與Python各自實作此下界／可行性驗算，不能共用同一份checker結果當雙重證據。合法435手工解仍用於FEASIBLE與objective重算，別把它改成假OPTIMAL；solver若回OPTIMAL，該fixture objective應270，回FEASIBLE則只驗可行／重算且不能要求恰270。fixture任何facts或objective變動即重算hash並重新證明golden，不能沿用270。

## 6. Hash與狀態強制子案

F17變更矩陣：runId／solverLimits／candidate／objective／effectiveWindow變動→snapshotHash不變、inputHash變；task rowVersion／source generation／travel selectedSec變→兩者皆變；頂層correlation變→snapshot不變、input變；改snapshotHash→input必變；僅result diagnostics變→三個input相關hash皆不變。baseRevisionHash只隨revisionVector內容變，不能假稱其他facts變化都會改它。
Unicode：同解碼字串literal與escape有相同canonical bytes；NFC é與NFD e+combining acute保持不同；key UTF-16順序不等於Python code-point順序，必有U+1F600與U+E000向量；lone surrogate及escape後重複鍵拒絕。將1改1.0或1e0在本profile先INPUT_INVALID，而不是因JCS可規範化而放行；true不能冒充1，NaN/Infinity或字串NaN的decimal診斷皆拒絕。
F10／F11必用固定手工JSON或mock/stub，不以降低time limit賭UNKNOWN，也不以破壞solver誘發checker失敗。F10另測偽造pythonCheck=PASSED與CHECK_FAILED卻含assignments；F16涵蓋完整Task/Visit/Run/Candidate/Snapshot/Hash/版本/Assignment關係。wallTime等於或大於limit仍UNSPECIFIED；有受控停止事件才測TIME_LIMIT，診斷wallTime/deterministicTime/limits完整保存。
F29增加capacity-window重疊來源拒絕及gap關閉；F30增加due==release且duration>0為已知空交集、null與省略key不同；以上都屬原家族子案，不新增猜測F31/F32。

## 7. 尚缺的實測與交付記錄

本輪只有文件／JSON／算術核對，30組fixture尚未落地、Java/Python adapter/checker/model未實作；未跑新cross-language suite或任何solver。下一輪依30 handoff分工各自跑，提交各自case-by-case evidence，兩端都通過才宣稱共同契約子集兼容。Unicode／lexical精度／動態容量／非三角route不能只做靜態文件檢查取代。


## 8. 第一次跨語言驗證後的修補案例（不新增F編號）

原30個input的業務內容／預期狀態與code／canonical Hash保持不變；24個manifest raw digest修為Git LF blob bytes。新增20子案，合計50 input cases；這不代表原計畫30個家族全部完成。

| 家族 | 新增檔名（各有.json） | expectedStatus／code |
|---|---|---|
| F12 | ruleset-draft、calendar-draft、approval-revoked、ruleset-unrecognized-status、calendar-unrecognized-status | DATA_INCOMPLETE/SOURCE_UNAPPROVED |
| F12 | approved-metadata-synthetic-only | STRUCTURALLY_VALID_DRAFT；只是合成metadata，非可信核定 |
| F12 | selected-task-no-candidate、missing-window-exclusion-evidence、matching-offering-absent | DATA_INCOMPLETE/CANDIDATE_MISSING |
| F04 | candidate-narrower-than-intersection | INPUT_INVALID/CANDIDATE_BOUNDS_INVALID |
| F30 | known-hard-window-empty、all-known-windows-too-short | INFEASIBLE/HARD_WINDOW_EMPTY；NOT_RUN，非求解器回覆 |
| F03 | selected-reference-unverified | DATA_INCOMPLETE/SELECTION_EVIDENCE_UNVERIFIED；雖與verified案有同樣wire，沒有non-wire可信test evidence |
| F01 | scenario-null、scenario-omitted | STRUCTURALLY_VALID_DRAFT；snapshotHash同、inputHash不同 |
| F22 | whitespace-only、escaped-control-character、c1-control-character、unicode-513-scalars | INPUT_INVALID/VALUE_INVALID |
| F22 | unicode-512-scalars | STRUCTURALLY_VALID_DRAFT；不得用UTF16長度誤拒 |

raw測試必讀byte[]做SHA256，不用readText再encode，也不在測試中換行normalize。manifest.artifacts必覆蓋所有fixture檔（排除manifest自己），包含4個canonical vectors、手工result與schema，不只30/50個input。Windows暫存後checkout-index到新target目錄逐檔比對index bytes與digest；CRLF故障注入必使rawHash失敗，而canonical Hash只對合法JSON內容按原profile判斷。
Python下一輪需更新raw digest／-text後的bytes驗證，並獨立跑50案及4個原golden。schema string length以Unicode scalar計、控制字元／固定White_Space、scenario null、省略與Hash差異、精確candidate交集、來源status與non-wire optional evidence均依28第11節；保留wire-only結構通過與Java可信核定之別。Python未Push的4d644bd...與336 tests是使用者提供紀錄，不能說本輪已重新驗證該程式。
