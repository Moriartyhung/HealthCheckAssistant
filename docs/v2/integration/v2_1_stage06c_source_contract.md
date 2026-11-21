# Stage 06C-1｜正式排程資料來源契約

2026-11-21（Asia/Taipei）。本文件定義供人工審核及離線測試的來源契約。正式 Oracle 的部署、資料內容及 Reader 權限仍為 `STAGE_06B_BLOCKED`。來源型別、角色與服務名稱均為提案。 [Stage 06B](v2_1_stage06b_oracle_readonly_verification.md) · [Stage 06A-2](v2_1_stage06a_offline_snapshot_validation.md) · [Stage 05](v2_1_stage05a_dynamic_rescheduling_contract.md)

| 標記 | 意義 |
| --- | --- |
| `EXISTING` | 版本庫已有結構、程式或離線驗收，適用範圍以證據為準。 |
| `PROPOSED` | 本階段定義的驗證規則、欄位或服務。 |
| `BLOCKED` | 正式來源、授權、完整性或實機證據不足。 |
| `REQUIRES_APPROVAL` | 所有權、政策或實作方式須由責任人核定。 |

## 共用資料契約

**EXISTING。** Oracle Reader 提供唯讀事實，核對場次、Ruleset、日曆與授權範圍。Formal Snapshot Assembler 支援 v0.2 合成初排；`hc-scheduler-dynamic/0.1` 接受 Stage 05 合成動態請求，結果為 `NOT_PUBLISHED`。Reader 和 Assembler 的正式入口預設拒絕。 [正式 Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [Assembler](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/FormalSnapshotAssembler.java)

**PROPOSED。** 由 Java 的可信來源接點回傳下列資料。接點透過部署設定綁定服務身分與核定角色，並向權威來源重查目前版本及撤銷狀態。

| 欄位群 | 形狀與驗證條件 |
| --- | --- |
| 來源身分 | `kind, authorityId, sourceRef, dataClass`。識別值為不透明字串。Java 的來源白名單綁定類別、部署環境、身分及可核定的範圍。Fixture 的 `SYNTHETIC` 只走測試接點。 |
| 範圍 | `sessionId, rulesetId, scopeRef, scopeRevision`，再加各來源的適用維度，例如受檢者 alias 集合摘要、快照時域、資源集合、日曆版、基準 run。以明確綁定與子集合檢查核對每筆資料。共享資源占用的覆蓋須包含該容量池的所有影響；若權限只允許讀部分受檢者，須由核准來源提供不含身份的占用事實，並證明無重複計量。 |
| 版本與內容 | `revision, contentDigest, dependencies`。同一來源與範圍的 revision 永不重用，內容不可就地覆寫。dependencies 明列投影依賴的版本。以有版本的 canonical 事實投影重算摘要，分開保留核定者與核定依據。 |
| 時間與授權 | `issuedAt, validFrom, validUntil, approvalRef, approverRole, revocationRef`。所有時間須帶 offset，效期用半開區間。以權威來源回查核定、有效版本與撤銷，並按照資料性質核對事實截點與使用時點。撤銷登記即使早於原效期限也立即失效。 |
| 完整性 | `coverage` 包含查詢範圍、鍵集合或區間摘要、查詢截止水位、筆數、`complete` 和權威聲明。取回部分結果、分頁缺頁、無法涵蓋共同資源或無核定聲明均視為不完整。零筆只有在相同範圍與版本的完整性已核對時才具效力。 |
| 更正與撤銷 | 增加新 revision，記錄 `supersedesRef` 或撤銷目標、理由、操作者／角色、發生與記錄時點，保留舊版本供稽核。來源重查必須同時驗證版本與撤銷世代，避免同一內容的重新核定恢復舊快照。 |

擷取請求使用服務端求得的可信 scope。回傳分為可核對的事實、資料不足、版本失效或拒絕；回應僅帶有界診斷及必要 alias。完整證據持於受控 Java 邊界，Solver 所需的事實可由其派生。外部輸入的 `approved`、digest 或時間戳無法自行授權。詳細驗證順序見[版本鏈](v2_1_stage06c_revision_vector.md)及[缺口矩陣](v2_1_stage06c_gap_matrix.md)。

## 八類來源責任與最小內容

各列均須符合上方的識別、效期、版本與撤銷規則。表內角色、異動流程及補件方式均為 **PROPOSED / REQUIRES_APPROVAL**。

| 來源與核定角色 | 必要資料與來源／版本 | 生效與完整性證據 | 更新、更正、撤銷及診斷 |
| --- | --- | --- | --- |
| 受檢者與場次授權。身分治理核定，授權服務發布。 | principal、讀取能力、場次、授權受檢者範圍與 alias 綁定、grant／issuer ref、scope revision 與撤銷世代。Oracle `HC_COMPAT_SCOPE.GENERATION` 只提供相容範圍線索。 | 以核定授權的起訖及角色保留時段為準。涵蓋本次完整讀取以及資源池的安全占用證據。 | 角色或成員異動發布新版本，撤權優先失效，別名沿授權生命週期。缺授權、跨範圍或撤權回 `ACCESS_DENIED`。 |
| 個人需求與選做。健檢登記／套餐負責人核定，選做角色依業務授權。 | 批次／需求 ref、內容版及 digest、受檢者 alias 與同場次，逐次的 Exam、occurrence、variant、required、Task 綁定、`SELECTED`／`NOT_SELECTED`、決策 ref 與版本。 | 需求版須適用場次與 Ruleset，決策須已生效。逐 Visit 聯結核定需求、選做和實際 Task 鍵集合，能證明已選與未選。 | 任務增減、選做更正或撤銷發布新需求／選做集合版；基準涵蓋不足時阻擋。缺批次或決策回 `DATA_INCOMPLETE`，已引用版失效回 `STALE_SNAPSHOT`。 |
| 報到、位置及現場觀測。報到／現場授權人員或核定設備回報，營運負責人核定採信規則。 | Visit、事件 ID、來源 ref、觀測集合版、發生／記錄時點、位置、可出發時間、release、事件類型與效期。Oracle `HC_VISIT_EVENT` 可承載部分事實。 | 依已核定的來源優先序及失效時間判定，可出發錨點須有來源。涵蓋本次需要定位的 Visit 及有效修正／撤銷水位。 | 新觀測、遲報、更正或撤銷增加新版本。缺位置或釋放證據回 `DATA_INCOMPLETE`，已引用觀測到期或撤銷回 `STALE_SNAPSHOT`。 |
| 檢查執行與固定占用。站點操作人員／核定設備回報，站點主管核定估計來源。 | Task occurrence、Execution／attempt、Offering、事件與集合版、實際起訖、可信預計結束、位置及占用單位，終止須有原因。 | 以事件有效期、狀態及當次估計效期為準。涵蓋所有影響場次容量的 attempt 與已知固定事實。 | 轉態、更正、估計更新或撤銷均推進版。必要時間缺失回 `DATA_INCOMPLETE`；已核對占用互斥回 `FIXED_ASSIGNMENT_CONFLICT`。 |
| 站點容量與營運時窗。場務／站點營運主管核定日曆。 | 場次、Ruleset、`CAL_REV`、核定 ref、日曆及內容摘要、站點容量區段、Offering ALLOW／BLOCK、時長及資源單位。 | 要求同一可用 `PUBLISHED` 日曆，涵蓋必要區間、確知關站及核定的未來變更。 | 發布新日曆修訂並改 active 版本；更改資源配置須推進相應來源版。缺窗回 `DATA_INCOMPLETE`；固定占用超出已確認容量回 `FIXED_ASSIGNMENT_CONFLICT`。 |
| 動線與先後規則。場地管理核定動線，健檢規則負責人核定規則。 | 有向起迄、移動類型、核定秒數、來源 ref 與動線版；Ruleset 與規則來源、variant、START／END、lag、HARD／SOFT 和 occurrence 展開證據。 | 核定適用版須涵蓋必要首站、轉站和有效的 HARD 依賴；明確處理同位置移動及多次檢查。 | 以新動線／Ruleset 或投影規則版更正與撤銷。缺有向邊或展開回 `DATA_INCOMPLETE`；所需語意未核定回 `POLICY_UNRESOLVED`。 |
| 正式政策。流程、規則、資料治理及排程負責人按範圍聯合核定。 | 政策 ref、不可變版本及摘要、場次與 Ruleset 適用條件、排隊與終止、位置效期、時間估計、鎖定、動線取值及適用 T11 的核定證據。 | 核定有效窗及相容版本矩陣。缺少部分政策時須明示未核定項。 | 政策發布、更正、撤銷推進政策版。整份來源缺失回 `DATA_INCOMPLETE`，適用行為未決回 `POLICY_UNRESOLVED`。 |
| 基準排程及人工鎖。營運調度主管核定基準，授權調度角色操作鎖。 | 同場次基準 run/ref/revision/hash、逐次指派；鎖集 ref/revision、逐鎖、操作者及授權 ref、生效／到期／解鎖紀錄。 | 基準及鎖分別具有有效窗。鎖完整性涵蓋基準 run、全部適用 Task 及事件水位，含可驗證的空集合。 | 基準另發新 run，鎖／解鎖增加事件及集合版，避免靜默繼承。缺鎖證據回 `DATA_INCOMPLETE`，基準或鎖過期回 `STALE_SNAPSHOT`，固定事實互斥回 `FIXED_ASSIGNMENT_CONFLICT`。 |

## 缺件與核定界線

**BLOCKED。** 八類正式來源均缺本輪可核實的正式完整性。所見 Oracle 欄位、舊系統歷史、合成證據各自只能支持相應範圍。正式來源未完整核定時拒絕正式求解。

**REQUIRES_APPROVAL。** 由 DBA 核定正式環境和最小讀權；系統管理員與治理人員核定來源身分、角色、別名及稽核保留；業務責任人核定站點、規則與例外。資料表、欄位與服務候選見[缺口矩陣](v2_1_stage06c_gap_matrix.md)。
