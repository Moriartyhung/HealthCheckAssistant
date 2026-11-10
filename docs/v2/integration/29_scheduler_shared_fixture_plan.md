# Java／Python 共用合成 Fixture 計畫

日期：2026-11-10。狀態：計畫，未建立fixture檔案、未實作adapter／solver／validator。本輪不重跑190／87項或效能測試。依據27的ZIP原始碼及28未核定proposal；不是正式資料或發布驗收。

## 1. 組織與信任

建議未來獨立shared-contract-fixtures/hc-scheduler-0.2/（路徑須雙方確認），本輪不建立。每案含input.json、expected.json及需要時candidate-result.json；manifest列caseId、契約版本、raw fixture SHA-256、用途與預期階段。不使用真實PATIENT／人名／醫療紀錄，subject皆SYN-，數字ID為隔離測試值。
Golden JSON由雙方review固定，不能在各語言測試時各自產生不同預期。合法範例hash須真算；版本衝突案例要重算payload hash以隔離STALE_SNAPSHOT測試，hash破壞案則故意不重算。expected.json不放入求解payload hash。
Java驗Java可信evidence／授權／版本／結果，Python驗解析／hash／能力／可行性；兩方均拒絕結構不合法。Python不能從APPROVED字串自行取得正式grant。合成evidence只由測試程式明確注入，不修改production default deny。
求解器結果可能不唯一，不比逐項時間的唯一golden最優解。基礎契約先用手工可行／故意錯誤result測validator；solver測試另檢查invariants、允許狀態與重算目標，不要求每台機器一定OPTIMAL。

## 2. 必要案例與預期責任

| ID | 合成變化／明確預期 | Java責任 | Python責任 |
|---|---|---|---|
| F01 多Task正常 | 28完整範例；40/41必做，42未決，2個Offering位置；預期40/41各一assignment、42 omission | 綁定／獨立可行性及435目標重算；仍未發布 | 解析全欄位，模型可行，回原ID／metadata；不必固定同一解 |
| F02 同exam多次 | 同visit/exam occurrence1/2、不同taskId合法；重複natural key拒絕 | 驗自然鍵；不得誤判所有同exam重複 | 不再用patient#exam作key；兩次各一assignment |
| F03 必做／選做 | required=false+UNDECIDED不產candidate；SELECTED+已核實合成evidence可排；SELECTED缺evidence阻擋；required=true+EXCLUDED不合法 | evidence由可信testport；缺證據DATA_INCOMPLETE，矛盾INPUT_INVALID | 保留boolean／decision，不自動選optional；缺件不solve |
| F04 跨位置Offering | 同task候選位於10/11；capacity／travel限制迫使改選位置 | 驗所選offering→station→location | 不再EXAM_LOCATION_NOT_UNIQUE；以chosen candidate計travel |
| F05 非整分鐘 | 105秒duration、45秒travel、整秒offset合法 | 精確還原不捨入；舊分鐘adapter拒絕 | 新秒模型保105，禁止轉2分鐘 |
| F06 有向travel | 10→11=45，11→10=75；缺反向及缺mobility兩子案 | 各方向核實；缺必要邊DATA_INCOMPLETE | 不自動對稱或補0；實際指派重驗 |
| F07 HARD順序 | 40 END→41 START minLag20；構造40[0,105)、41[110,215)違反，即使SOFT改善也拒絕 | RESULT_REJECTED／CHECK_FAILED | 支援才solve；checker抓lag，不用權重抵銷 |
| F08 版本過期 | 保存stateRev7，result echo7但Java當下8；另案result自報8、run/task rowVersion/需求generation改變 | STALE_SNAPSHOT；不可接受，不能僅驗hash | 必須echo原snapshot；沒有權威判斷live版本 |
| F09 Task ID重複 | 不同occurrence共用taskId；或input合法但result同task兩assignment | input INPUT_INVALID；result CHECK_FAILED | 解析／checker拒絕，不覆蓋dict後繼續 |
| F10 checker失敗 | solver原生FEASIBLE，但產生overlap或capacity超限 | 即使pythonCheck=PASSED也獨立拒絕；變造checker不得通過 | resultStatus CHECK_FAILED，assignments=[]，保raw solveStatus診斷 |
| F11 UNKNOWN | solveStatus UNKNOWN，無明確停止原因；另子案有deadline證據 | 不標無解／最佳；不覆蓋現有plan | resultStatus UNKNOWN，terminationReason UNSPECIFIED；有證據才TIME_LIMIT，無assignments |
| F12 DATA_INCOMPLETE | duration/capacity/位置/必要travel/需求核定任一缺失；0travel顯式合法、null未知 | 明列code/path；不呼叫solver | 驗證失敗前cp_loader spy次數0；不可補1／17:00 |
| F13 跨午夜 | 2099-01-01T23:59:30+08到翌日00:10:30，horizon660，task offset45 duration105 | 還原翌日00:00:15至00:02:00 | 不用endLocal-startLocal；保秒 |
| F14 微秒共同epoch | epoch .123456，結束同微秒+105秒合法；結束.123457則差非整秒 | TIME_PRECISION_UNSUPPORTED，不截斷 | 不能以round轉秒；拒絕前不建模 |
| F15 時區／DST | 同一Instant以Z與+08表示；NY 2026-11-01 01:30重複時段，-04與-05相差3600秒；2026-03-08 02:30不存在 | 驗region與offset；相同Instant但不同lexical payload須各自hash；缺offset／矛盾拒絕 | 使用給定epoch，不猜local；精確還原 |
| F16 分頁外ID／parent錯 | result跨session/ruleset/run，visit錯、candidate不屬task、station不屬offering | CHECK_FAILED；不能只驗task存在 | checker需驗所有parents及candidate集合 |
| F17 Hash/profile | Unicode、escaping、key重排、array重排、超53-bit字串ID、數字版本、不合法UTF-8、duplicate key | RFC8785一致；key重排同hash，array重排不同；非法拒絕 | 同golden digest；不能用一般sort_keys聲稱全部相容 |
| F18 locks／execution | INITIAL_PENDING_ONLY出現IN_PROGRESS／COMPLETED／非空manual lock，不能默認可重排 | 明確UNSUPPORTED_CAPABILITY／DATA_INCOMPLETE；無發布 | 不得將其當PENDING；不支援即不solve |
| F19 時窗／資源 | capacity分段、BLOCK洞、resourceDemand2>cap1；人工result跨BLOCK或超capacity | 按timeline／消耗獨立拒絕 | 不再單一static cap或每task消耗固定1 |
| F20 status完整集 | OPTIMAL/FEASIBLE/INFEASIBLE/MODEL_INVALID；INPUT_INVALID、SOLVER_UNAVAILABLE、未知status | 按28映射；無解無assignment；未知協議拒絕 | 無套件NOT_RUN；不得偽造feasible／unknown |
| F21 gap／objective | feasible435、bound400，gap=35/435；null bound→null gap；MINIMIZE bound>435錯；0objective/0bound合法0 | 重算component與gap；不以gap取代hard validator | 十進位字串，保方向／公式，不能FEASIBLE自動gap0 |
| F22 strict type | startSec=true、required="false"、variant null、capacity0、travel0／null分開 | 非型別拒絕；合法顯式0 travel不誤阻擋 | 不以isinstance(bool,int)或bool("false")放行 |
| F23 首末／未知HARD | 不完整FIRST/LAST需求，未知rule capability，空腹觀察缺失 | 未核定／缺資料DATA_INCOMPLETE，不補task | 不warning後忽略HARD；SOFT偏離可報而不阻擋 |
| F24 撤銷與偽核定 | 原snapshot核定後source撤銷／scope撤權；wire自報APPROVED | live testport拒絕；不得last-good-cache fallback | 不據wire批准正式運作；只synthetic執行 |

## 3. 各層測試順序

1. schema／golden hash／秒轉換／ID／null與錯誤envelope純測試，不安裝solver即可驗，先處理F02/03/05/08/09/12～18/20～24結構分支。
2. Java input adapter與Python input adapter都讀相同fixture，輸出相同normalized facts（保原ID／版本／candidate），不得重排陣列再偷偷改hash。
3. 兩端checker讀手工F01合法result與F07/09/10/16/19惡意result；即使偽造pythonCheck=PASSED，Java仍必須拒絕。
4. Python model秒級occurrence／cross-location／calendar／HARD能力實作後才跑小型合成求解；不重跑原5／20／50人效能基準、不宣稱一定OPTIMAL。
5. 模擬transport timeout、丟失回覆／重送及晚到result屬後續整合測試，本輪不建立服務路由。Oracle freshness／CAS與writer交易仍須另案隔離DB驗收，fixture不能證明真庫安全。

## 4. 驗收門檻與待決策

雙方先確認28版本、hash profile、candidate ownership與INITIAL_PENDING_ONLY範圍，即可進離線fixture實作；不必等待正式醫療資料，但必須每案明確SYNTHETIC與無發布。老師政策在fixture可用隔離合成policy測機制，不能藉合成policy代替正式核定。
每案應保存兩端實際工具版本、命令／log、case hash、assertion及pass/fail；目前本輪皆「未執行」，不是新增測試通過紀錄。
受控fixture僅證明契約子集，未涵蓋可信provider、完整execution、shared resource、臨床政策、IdP、writer fence或Oracle發布。現有190／87項歷史結果不得用來宣稱新0.2契約已兼容。
