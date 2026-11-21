# Stage 06C-1｜Revision Vector 與一致快照

本設計沿用 Stage 05 的十一個 revision key 與 hash 語意。下列正式來源接點與驗證程序為離線提案。 [來源契約](v2_1_stage06c_source_contract.md) · [Stage 05 契約](v2_1_stage05a_dynamic_rescheduling_contract.md)

## 版本分項

| Stage 05 key | EXISTING Oracle 欄位／既有契約 | PROPOSED 正式綁定 | BLOCKED／REQUIRES_APPROVAL |
| --- | --- | --- | --- |
| `baseline` | Stage 05 合成 run、revision、result hash；V2.0 無正式 Plan 表。 | 以不可變基準 run register 的 revision，綁定同場次、時域、逐次指派、採用的日曆與需求版。 | 有 wire，缺核定基準讀來源及持久版本。調度主管核可。 |
| `session` | `HC_SESSION.ROW_VERSION`、`STATE_REV`；Reader 比對兩者。 | 同一資料庫視圖內綁定場次與 Ruleset、active 日曆，以及適用 Visit 集合和每筆 `ROW_VERSION`。 | 詳列各寫入者與應推進的版本，確認沒有旁路。DBA／系統管理員核可。 |
| `ruleset` | `HC_RULESET.VERSION_CODE`、`ROW_VERSION`、`SOURCE_HASH`。 | 綁定核定 Ruleset、相關規則與目錄的集合摘要、occurrence 展開依賴與投影版本。 | 正式展開及核定狀態的效期／撤銷需權威證據。規則負責人核可。 |
| `calendar` | `HC_SESSION.ACTIVE_CAL_REV`、`HC_CAL_REV.CAL_REV/ROW_VERSION/CONTENT_HASH`。 | 綁定 active 日曆、場次／Ruleset、容量及 Offering 時窗，若時長／單位另發布則綁其版本。 | 日曆發布、時窗完備與更新責任待核可。場務／DBA 核可。 |
| `demands` | 離線 `DemandSource` 與需求 revision/hash；Task occurrence 與 `ROW_VERSION`。 | 正式需求、選做決策與 Task 關聯的集合 revision，逐 Visit 綁定已選和未選。 | 有離線契約，缺正式來源及統一集合版。登記與規則負責人核可。 |
| `executions` | `HC_VISIT_EXAM.ROW_VERSION`、`HC_EXECUTION.ROW_VERSION`，事件 ID、`REQUEST_KEY`／`PAYLOAD_HASH`。 | Task 狀態、Execution attempt、估計與事件水位的整體版本，含已核定之占用覆蓋範圍。 | 部分逐列版本，缺正式事件集合版本、預計結束來源及讀取。站點主管／DBA 核可。 |
| `observations` | `HC_VISIT.ROW_VERSION`、Visit Event 識別、摘要與來源；Stage 05 合成觀測版本。 | 報到、位置、放行、適用進食資料及修正／撤銷的集合版，附觀測效期。 | 欄位與合成契約存在，缺正式來源及集合版。`SCOPE_GENERATION` 只適用 `SCOPE_CHANGED`。現場主管核可。 |
| `locks` | Stage 05 合成鎖版與有效期間；V2.0 無正式鎖資料表。 | 同場次、基準 run/revision、逐次鎖及完整的 lock event 水位。 | 有 wire，缺正式鎖來源及集合版本機制。營運主管／治理核可。 |
| `travel` | `HC_TRAVEL_TIME.RULESET_ID/SOURCE_REF` 和合成動線版本。 | 綁定有向圖、適用 mobility、核定秒數和取值政策；同一圖版本涵蓋本次必需的所有路徑。 | DDL 無獨立動線集合版，缺完整性與同點移動政策。場務／規則負責人核可。 |
| `policy` | Stage 05 有 policy key；`HC_RULESET` 只提供其中部分規則設定。 | 正式政策包不可變版本、digest、適用範圍、發布和撤銷水位。 | 尚無正式政策版本服務。各政策責任人核可。 |
| `scope` | 正式 Reader 拒絕；本機合成 scope 前後查；`HC_COMPAT_SCOPE.GENERATION` 是病人相容模式世代。 | 綁定 principal／角色、場次、成員與 alias 集合、授權能力、撤銷世代，包含跨來源投影範圍。 | 有授權邊界與測試契約，缺正式 authority 和抗撤權重授的版本機制。身分治理核可。 |

逐列版本、業務版碼、事件序號及集合 revision 分開標示。集合版本建議由權威來源發行不可重用的 token，綁定 `authorityId + sourceRef + scopeRef + revision + contentDigest + revocationGeneration`；token 以字串帶入提案的內部向量，禁止隱式轉數值或以全庫最大 `ROW_VERSION` 代替。現行 v0.1 向量及合成 wire 維持原樣，正式 wire 轉換留待獨立核定。

## 快照組裝與防止跨時間拼接

**EXISTING。** Oracle Reader 以 `REQUIRES_NEW` 啟動 Oracle `SET TRANSACTION READ ONLY`，在同一讀視圖比對標頭並查詢，交易前後重查 scope。02F4C 的並行證據來自測試 Schema。Stage 05 動態流程在呼叫前與收到結果後比對可信的版本摘要及授權。 [Oracle Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [動態流程](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicReplanFlow.java)

**PROPOSED。**

1. Java 先驗證正式准入及可信 scope，固定單場次、Ruleset、時域、事實截點 `replanAt`；以帶 offset 的時間辨識發生、記錄、可見、生效及查驗五類時點。固定 `capturedAt` 時須可證明 `replanAt <= capturedAt`，並有對應的來源讀視圖。
2. 取得可信版本清冊（包含授權與撤銷世代）。所有來源用權威 API 在該版次／水位讀取，Oracle 內資料在一個唯讀交易完成。Oracle 採用的讀視圖及版本標頭須能跟清冊交叉確認；支援 SCN 時可保留核准的視圖標記。外部來源須能證明自己讀到的版本與宣告的 Oracle 依賴、事實截點及集合範圍相容。
3. 跨系統的既有版本只能透過權威可重讀的 immutable view 與可比較依賴接受。若採雙讀方式，先完成所有來源的第一輪版本讀取，再擷取資料，最後完整重讀所有權威版本、內容承諾與撤銷世代。來源版本須單調推進且不可重用，且能對同一權威狀態作新鮮讀取。接受的共同區間取第一輪最後一次版本讀取至第二輪第一次版本重查，`capturedAt` 與 Oracle 凍結讀視圖須落在可證明的共同區間內，且各來源須證明採用該視圖相容的依賴版本。若來源回舊快取、依賴不匹配、無共同時間窗或無法保證著錄水位，拒絕整份快照。到期時間不得以執行當下本機時鐘的寬限自動展延。
4. 檢查 Session／Ruleset／Calendar、Visit／Task／Execution、基準／人工鎖及每一來源的 dependency。觀察事件依截止水位重播，核定的未來日曆窗與預計結束各保留生效依據。兩輪版本、撤銷世代或投影內容承諾一旦不一致，捨棄全組事實，從授權重讀及新快照開始。相同 token 對應不同內容視為來源契約失效並留稽核。
5. 由驗證成功的凍結資料派生 Stage 05 型的摘要。保留 JCS-SHA256 的既有 `snapshotHash`、`inputHash`、`baseRevisionHash` 分工；證據效期與 scope 仍由權威來源回查。若日後開放求解，組裝前、送解前、接受結果前、回應／重用前都重查所有有效版本。任何拒絕都不產生可採用結果。實際採用的權威原子性另外審核。

## 失效規則與可重播驗收

- **PROPOSED。** 同一視窗的新發事件、遲報更正、核定替換、重新授權或撤銷都推進相應分項。生效時刻到達時若可影響已凍結的事實或有效性，即使 key 字串讀取未變亦須重新判定。排程用時域及證據效期用半開區間，`now == validUntil` 時已失效。
- **PROPOSED。** 授權撤銷、身分 scope 越界或權威無法證明當前授權回 `ACCESS_DENIED`；既有依賴改版、撤銷或過期回 `STALE_SNAPSHOT`；缺少初始來源、依賴標記或覆蓋證據回 `DATA_INCOMPLETE`。競態一律捨棄候選，維持 [缺口矩陣](v2_1_stage06c_gap_matrix.md) 的判斷順序。
- **BLOCKED。** 正式資料庫的同一交易查核、共同時間窗、所有 writer 的版次推進及跨系統撤銷機制尚無實機證據。僅有同一次 Oracle 唯讀交易無法證明外部需求／鎖／政策同時有效。
- **REQUIRES_APPROVAL。** DBA 核定 Oracle 讀視圖、持有時限與變更覆蓋；系統管理員核定來源時鐘／水位、強一致重查與可信服務身分；各業務資料擁有者核定何種異動造成失效、效期及撤銷時點。
