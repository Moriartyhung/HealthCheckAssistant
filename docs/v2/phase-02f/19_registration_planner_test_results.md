# Phase 02F-4A：測試結果與完整性驗證

日期：2026-11-08（Asia/Taipei）。本輪全部為合成資料／離線測試。未連正式Oracle、未執行Migration、未寫入Visit/Task、未核可Ruleset或開場。實作細節見 [18](18_registration_planner_implementation.md)。

## 1. 實際測試紀錄

| 階段 | 實際結果 |
|---|---|
| API／資料模型骨架的驗證RED | RegistrationPlannerTest 40項，37 failures、0 errors/skipped；來源與驗證尚未實作時，預期成功／typed blocker皆未成立 |
| 純輸入／source／policy／HARD/SOFT實作GREEN | 40項、0 failures/errors/skipped；package成功 |
| 邊界補充RED | 77項、1 failure、0 errors；明確證明「所選其他項目被要求在FIRST前／LAST後」尚未拒絕 |
| 邊界修正GREEN | 77項、0 failures/errors/skipped；package成功（19.439秒） |
| 首次完整回歸 | 618項，0 failures、151 errors；既有local-profile Spring contexts初始化失敗，未宣稱回歸通過 |
| 修正隔離測試程序後最終完整回歸 | **46 suites／618項，0 failures／0 errors／0 skipped；BUILD SUCCESS，package成功（34.389秒）** |

最終完成時間：2026-11-08 13:31:05 +08:00。新版77項 + 原有541項全部執行，沒有刪除／略過既有測試。這是本輪新證據，不以F3歷史結果替代。

首次完整回歸的151 errors分布於 DraftSessionApiTest(50)、PreparationReportApiTest(14)、SessionApiTest(31)、LocalVisitScopeApiTest(18)、VisitReadApiTest(30)、VisitReadDefaultDenyApiTest(8)。原因是本輪外部runner在PowerShell7將SPRING_CONFIG_LOCATION設為空字串而非刪除，Spring因此沒有載入application-v2-local-dev的loopback設定，V2LocalIdentitySource依原安全條件拒絕啟動。修正runner為Remove-Item Env:...後重跑成功；沒有改產品Java、認證／profile守衛或既有測試來壓過失敗。

## 2. 新增測試覆蓋

### RegistrationPlannerTest：40項

- 28類合成目錄只產生來源明列的3項（FIRST、A、LAST），不是全部28類；不分配資料庫ID／Offering。
- 重複natural key、未知exam、非法variant、無適用variant政策、MRI UNKNOWN、明確合成ABDOMEN來源與不適用variant。
- 缺HARD前置、required target依賴optional前置、HARD循環、無效min/max與多條界限交集衝突。
- 有效HARD前置保留constraint並標TIMING_NOT_EVALUATED；SOFT缺前置／衝突偏好只warning，不加入HARD限制。
- FIRST/LAST政策未確認、明列不足、required=false、定義／HARD rule不一致；無auto-fill。
- 預設Unavailable source、缺reference、空需求、錯人／錯版本／來源需求不符、source exception遮罩。
- DRAFT／CLOSED／ARCHIVED／未知Session、DRAFT Ruleset、ARCHIVE mode拒絕；4種expected版本不同都拒絕。
- 時間倒置、null required、Request/Context/Policy深層防禦複製、結果／plan清單不可變、不能同時有plan與blockers。

### RegistrationPlannerBoundaryTest：37項

- NUMBER10正次數與上限、NUMBER19版本語法及超過Java long但合法的19位字串不溢位。
- 20 BYTE按明確Charset計算，不以中文字數誤判或替換不可編碼字元；未知Charset明確阻擋。
- offset必要、微秒上限、來源不同offset但同instant／不同清單順序可精確正規化比對；null時間保持null。
- mobility未核定、Visit release/due倒置、全部6種source binding、未核定／hash／revision／null需求／重複來源失效。
- null request／null Optional source／null item不造成隱藏副作用；格式先失敗時source port未被呼叫。
- Snapshot清單不可變、跨Ruleset／重複definitions、缺／未知HARD資料。
- HARD不能要求所選項目在FIRST前或LAST後；多occurrence前置缺配對政策拒絕；>256需求整批拒絕。

RegistrationFixtures只建立合成目錄／政策／來源，不是production provider。happy path的OPEN／APPROVED／explicit policy不代表現有場次或老師規則已改變。

## 3. V1／V2 回歸與副作用邊界

完整普通*Test包括原V1管理、WS1/WS2、交易競爭／回滾、定義唯讀、Session／PreparationReport、安全／csrf、F2範圍／SELECT-only與F3本機scope測試；最終全數通過。原Swagger path smoke assertion繼續通過，新package沒有新增HTTP端點。

Registration產品package僅依賴Java標準函式庫與本package類別，沒有Spring註冊／JDBC／HTTP／transaction／sequence。新增Request DTO只是in-process草案，沒有改動既有GET DTO或全域Jackson行為。plan成功只表示 supplied snapshot下的純驗證成功，不是實際授權／來源簽章驗證／鎖定／寫入可用。

## 4. 執行方式與證據位置

Java17、Maven3.9.11既有快取、-o；Mockito javaagent沿用既有5.17.0，pom／依賴不變。只複製Git追蹤與未忽略的backend/src、pom到獨立backend/target副本，未覆寫原runtime JAR/classes。

- 最終針對性副本：backend/target/phase02f4a-Targeted-a879da8717534830b80d35e1d9a3f1f0。
- 最終全回歸副本：backend/target/phase02f4a-Full-9130de2803ba4c8f912bf1450e6d31f5。
- Surefire證據：各副本target/surefire-reports/TEST-*.xml。
- 本機ignored日誌：.integration-private/phase02f4a-Red.log、phase02f4a-Targeted.log、phase02f4a-Full.log；首次全回歸環境失敗另保留phase02f4a-Full-environment-failure.log。

Registration*Test是純JUnit；全回歸選*Test，未執行*OracleIT。DB_URL/SPRING_DATASOURCE_URL固定127.0.0.1:1/OFFLINE、合成佔位帳密、sql.init.mode=never；外層auth/scope/write flags=false，只有既有專屬Spring測試context建立合成身份。沒有下載依賴、啟動HTTP服務或連正式Oracle。原始例外日誌及產物不加入Git。

## 5. 保留、審查與限制

獨立read-only reviewer檢查新registration package與測試，未發現可操作阻擋問題；reviewer未跑測試／連網／Oracle。檢查DRAFT拒絕、default來源不可用、未確認政策拒絕、HARD支援邊界、不可變結果及無IO／bean／route。

最終交付另核對新來源與上列成功測試副本SHA-256一致；原有546份檔案（含F3與14～17）逐檔雜湊不變，只有新package與18/19。Git保持原分支、HEAD=a34e3bb、index空；不stage／commit／push／PR。React／Android／V1／Oracle SQL／Migration／既有security/readiness與DTO皆未修改，V2 writes保持關閉。

尚未證明：正式來源檔真實性／signature、老師臨床政策核可、正式write身份／ownership、DB CAS／冪等／撤權鎖定、Oracle SQL／權限與真交易、排程可行性或正式HTTP驗收。FIRST/LAST自動補齊、MRI未知政策與預登記仍待人工決策；本輪不以測試結果授權這些功能。
