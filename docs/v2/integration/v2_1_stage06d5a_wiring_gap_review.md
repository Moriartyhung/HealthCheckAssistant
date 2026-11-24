# Stage 06D-5A｜正式排程來源接線缺口總盤點

- 查核日期為 2026-11-23（Asia/Taipei）。工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `0032ec4b1c8754a6fed7f49bbf095284a0fb4d29`，祖先檢查成功，工作樹乾淨。
- 已核對 06D-4B、4C、4D、4E 的 `OFFLINE_VALIDATED` 紀錄。本輪僅分析與新增文件。Stage 06B 與 06D-2 維持 `STAGE_06B_BLOCKED`、`STAGE_06D2_BLOCKED`。 [4B 授權](v2_1_stage06d4b_authorization_evidence_validation.md) · [4C 需求](v2_1_stage06d4c_demand_selection_validation.md) · [4D 現場狀態](v2_1_stage06d4d_execution_observation_validation.md) · [4E 基準與鎖](v2_1_stage06d4e_baseline_lock_validation.md)

## 已有實機證據與首批決策

06D-2B／C／D 的歷史實機證據涵蓋測試 Reader 的 14 表 `READ`、同一唯讀交易的 12 組零列投影、三組合成 scope 共 36 組實際投影，以及單一指定物件 `HEALTH_CHECK.HC_SESSION` 的零列探測遭 Oracle 拒絕（`ORA-00942`）。06D-2C 的三組資料均在 `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING` 停止。三個直接版次分項（`session, ruleset, calendar`）可從 JDBC 取得，當時完整可放行版本為 0／11。四輪離線驗收證明 Java 契約和拒絕行為，尚無新的 Oracle 實機證據。06D-2C 的八類之中政策獨立、基準與鎖合列。本次按使用者的八列重排，動線／規則／政策合列，基準與鎖分列。 [06D-2B](v2_1_stage06d2b_reader_live_verification.md) · [06D-2C](v2_1_stage06d2c_live_snapshot_integration.md) · [06D-2D](v2_1_stage06d2d_cross_schema_isolation.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

**首批建議接通單場次授權與 Execution／Event 唯讀投影。** 先固定授權範圍、世代、撤銷和 QA 環境隔離，再接可重用的 V2.0 表。首批只產出有來源的結構投影或診斷，未核定的估計、觀測、基準及政策持續缺件。需求服務的開發可與 DBA 預檢並行，待核定清冊與人工鎖來源齊備才組裝完整快照。 [06D-3 六階段](v2_1_stage06d3_source_implementation_plan.md)

## 八類來源接線缺口

| 來源 | 目前 Oracle 結構與 Java 接點 | 已有離線驗證 | 正式來源、入口及證據缺口 | 表／欄位與 Reader 權限 | 先決核定 |
| --- | --- | --- | --- | --- | --- |
| 1. 場次與受檢者授權 | `HC_SESSION`、`HC_VISIT` 已能綁場次／Ruleset／Visit。`VisitScopeResolver`、`VisitReadAuthorization`、`VisitReadScope` 已有服務端 principal 與授權邊界。Oracle Reader 的 `FormalScope` 目前只回 alias map。 | 4B 同一合成權威供應範圍和證據，涵蓋越界、撤權、同成員重授與缺件。 | 欠排程用途權威、issuer／角色、精確 scope 及完整性證明、核定 ref、效期和撤銷世代。Reader 的 map 相等無法辨識同成員重授。`HC_COMPAT_SCOPE.GENERATION` 只屬相容模式。 | 優先重用權威服務，首批無新增表或 Oracle 讀權。新增權威端使用獨立讀取身分。 | 身分治理與場次資料負責人核定用途、角色、alias、撤權即時性與稽核。 |
| 2. 個人需求與選做 | `HC_VISIT`、`HC_VISIT_EXAM`、`HC_EXAM_DEF` 已讀。`TASK_ID` 及唯一 `(VISIT_ID, EXAM_DEF_ID, OCCURRENCE_NO)` 可做對帳。`DemandSource`、`CatalogDemandSource`、`DemandCatalogAccess` 已有入口形狀。 | 4C 重用實際 catalog adapter，驗證完整清冊、variant、重複 occurrence、已選／未選、內容竄改、到期、撤銷。 | 欠登記／套餐核定清冊與逐次選做來源。`REQUIRED=N` 無決策。欠授權對象、批次完整性、核定內容摘要和生命週期。現有 catalog 只支援單批每人 Visit occurrence 1。 | 優先重用既有 Oracle 表和權威清冊，免新增欄位及 Reader 權限。若權威只能落 Oracle，另核定受限版本投影。 | 登記／套餐與場務負責人核定選做角色、未決／更正／撤銷、多 Visit 的策略，以及 Task 單一 writer。 |
| 3. Execution 與實際起訖 | `HC_EXECUTION` 有 attempt、Offering、`QUEUED_AT/STARTED_AT/ENDED_AT` 及列版。`HC_EXEC_EVENT` 有發生／記錄時間與來源。Reader 目前只從 Task 取完成時間。`OfflineExecutionEvidenceValidator` 可審歷史與固定占用。 | 4D Oracle 形狀合成 attempt 及事件，核對實際起訖、估計、時序與固定容量。 | 欠兩表讀取、具權威的 LIVE 操作／設備資料、同 attempt 可信預計結束、集合版及事件水位。WS1 發碼不能推實際開始。WS2 可保留其證明的歷史完成。 | 不加 Execution 主表。首批 DBA 核准兩個最窄只讀投影的 `READ`。估計及附加證據優先走核定服務。 | DBA 核准測試讀權。站點主管與流程責任人核定事件可信度、估計、撤回、排隊、中止／取消，並證明 writer 與版次的一致性。 |
| 4. 報到、位置與現場觀測 | `HC_VISIT.CHECKED_IN_AT/RELEASE_AT/ARRIVAL_SEQ`，`HC_VISIT_EVENT` 已讀 `ARRIVED / LOCATION_OBSERVED`。 | 4D 報到與位置分開，覆蓋過期、撤銷、更正後可出發時間及時點對帳。 | 欠權威 check-in／位置及延遲回報途徑、採信優先序、效期、可出發條件、修訂及撤銷鏈。報到不能推目前位置。 | 現有表與測試讀權可重用。首批不擴張事件 enum，觀測證據先接權威服務。若將來增加 Oracle 投影欄位，先核對資料最小化。 | 現場營運與治理責任人核定設備／人員、時鐘校準、觀測及出發條件。 |
| 5. 容量與營運時窗 | `HC_SESSION.ACTIVE_CAL_REV`、`HC_CAL_REV`、`HC_CP_WINDOW`、`HC_OFFER_WINDOW`、`HC_OFFERING` 皆已讀。場次資料及規則目錄也可參考 `SessionRepository` 和 `DefinitionRepository`。 | 06D-1／4D／4E 驗證容量、半開窗、ALLOW／BLOCK、共享站點固定占用與衝突。 | 欠可採信的日曆發布責任、服務秒數及資源需求、適用期間、停站與容量池完整性。跨場次占用須有受核定的去識別事實。 | 首個完整案例選單場次已隔離容量池，重用表與原讀權。只有證實共享資源無可用來源時再審新結構。 | 場務核定日曆／資源池與占用水位，DBA 核對同一交易的 active revision 和時窗。 |
| 6. 動線、規則及政策版本 | `HC_TRAVEL_TIME` 的 EDGE、`HC_EXAM_RULE`、`HC_RULESET`、位置與站點已讀。Ruleset 僅含部分到場政策。 | 06D-1／4D 已在合成案例核對方向、硬規則與來源版本，JDBC 已驗證投影。本機同地點零秒例仍是特定合成證據。 | 欠全路徑覆蓋及其版、核定秒數、逐 occurrence 規則展開、獨立政策包與撤銷。DDL 不支援 self-edge，HINT 無法替代 EDGE。排隊等未決政策保留 `POLICY_UNRESOLVED`。 | 重用 Ruleset 與有向表，完整案例先選無未決同地點轉移。另接不可變政策 registry，首批無新增表或讀權。 | 規則、場地與營運責任人核定秒數、規則展開、等候／中止、同地點語意及例外。 |
| 7. 基準排程 | Oracle 有 Task、Offering、容量和 Ruleset 可對帳。`HC_PLAN_RUN / HC_PLAN_CANDIDATE / HC_PLAN_TASK` 與 `ACTIVE_PLAN_RUN_ID` 皆為 V2.1 設計預留，V2.0 DDL 排除。Java 有 `DynamicReplanFlow` baseline 契約與既有證據驗證器。 | 4E 核對 run、revision、逐次指派、站點與時間，缺項、替換及撤銷拒絕。 | 欠同場次的核定基準、active 指標、逐次指派完整性、核定／更正／撤銷與歷史版。合成 `SYNTHETIC_REFERENCE` 只用於測試。 | 權威服務若提供不可變基準及目前指標，可免新表。若需 Oracle 持久化，先審最小證據版及其唯讀投影。 | 調度責任人核定來源、run／指派範圍與版本、基準替換或跨日曆重驗規則。 |
| 8. 人工鎖與解鎖 | V2.0 無鎖事件或鎖集合資料表。`HC_PLAN_TASK.LOCK_KIND` 僅屬 V2.1 設計。Java 已能核對 baseline 依賴、lock revision、有效期與固定占用。 | 4E 驗證完整空集、鎖定、解鎖、同內容重授、ACTUAL／MANUAL 單次占用與互斥拒絕。 | 欠同場次同基準的鎖事件權威、操作者責任、升版及撤銷、截至水位的完整鎖集。資料查無不代表確知為空。 | 優先和基準共用權威服務／版次儲存，分開證據版本。需要 Oracle 讀取時沿用最小證據投影，避免與 plan 欄位重複。 | 調度與治理責任人核定通知的適用範圍、操作角色、解鎖及到期。DBA 核定稽核保留及權限。 |

[正式 V2.0 DDL](../phase-02b/production/V2000_001_tables.sql) · [V2.1 設計](../phase-02a/02-v2-schema-and-erd.md) · [DDL 排除項](../phase-02b/05-final-sql-review.md) · [06C-1 來源契約](v2_1_stage06c_source_contract.md)

## Java 重用及最小修改清單

| 接點 | 可重用 | 只在後續階段核准時的最小改動 |
| --- | --- | --- |
| 授權及版次讀取 | `VisitScopeResolver`、`VisitReadScope`、`VisitReadAuthorization` 的服務端身分及 deny-by-default 機制。Reader 已有 `FormalScope`。 | 新增窄的排程唯讀 grant adapter 及呼叫服務，接受已認證 principal、用途和場次。回傳不可變 grant 與精確 alias、revision 和撤銷世代。呼叫服務在讀前後核對同一權威版本，維持現有 HTTP scopes 與正式預設拒絕。 |
| Oracle Repository／設定 | `OracleSchedulingReadRepository`、`Version/Facts/Result`、`readOnlyTransaction`、`OracleSchedulingSchema`／`OracleSchedulingConfiguration`。 | 增加 scoped Execution／Execution Event 投影及唯讀 DTO。僅在 `scheduler-oracle-test` 的核准測試接點插入權限與來源，維持預設既有 14 表路徑與正式配置拒絕。以同一交易讀取 Header、Visit、Task、Execution、Event，覆核 Session／Ruleset／Visit／Task、attempt／Offering 聯結。 |
| 需求與現場 Service | `DemandSource`、`CatalogDemandSource`、`DemandCatalogAccess`、`DemandCatalogRevisionGuard`、既有 Visit Event 投影。 | 實作核定清冊／逐次選做的唯讀端口轉接，接入位置及估計權威，逐項核對 occurrence、完整性、版本及事件水位。現場 writer 或 API 若需新增，另案核定。 |
| 基準、鎖與整份快照 | `FormalSchedulingSource`／`FormalSnapshotAssembler` 的既有靜態證據門檻。`OfflineEvidenceSnapshotValidator.Source/Manifest/SourceEvidence`、`OfflineExecutionEvidenceValidator`、`DynamicReplanFlow` 與 `DynamicReplanVerifier` 支援合成動態驗證。 | 新增一個合成測試環境的組裝協調服務，讀取核定的基準／鎖與其他權威來源，固定證據及 JDBC 結果後接既有動態路徑。正式及靜態路徑保持原門檻。無需 Solver、Hash、UI 或 API 變更。 |
| 測試環境驗收 | `OracleSchedulingReadRepositoryTest`、`OracleSchedulingConfigurationTest`、4B～4E 合成案例、`OracleSchedulingSnapshotEvidenceIT`、既有 Reader／隔離 IT。 | 現有實機缺件回歸與 14 表 baseline 保留。加 opt-in 的受限 Execution 檢查及完整正例。按 profile 預期權限集合核對。只有當書面核准、端點及目前 Schema 皆為測試、資料為合成時執行。 |

[授權接點](../../../backend/src/main/java/com/healthcheckassistant/v2/visit/VisitScopeResolver.java) · [認證配置](../../../backend/src/main/java/com/healthcheckassistant/v2/security/V2VisitScopeConfiguration.java) · [Oracle Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [Demand adapter](../../../backend/src/main/java/com/healthcheckassistant/v2/registration/CatalogDemandSource.java) · [證據驗證器](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/OfflineEvidenceSnapshotValidator.java) · [既有缺件 IT](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingSnapshotEvidenceIT.java)

## 候選 DDL、權限與風險控制

**首批零新表、零新欄位。** DBA 可先建兩個測試 owner 的唯讀投影候選。安裝、授權、部署核對及試入資料均為後續獨立審核事項。

| 候選 | 最小結構與授權 | 前置與回復 |
| --- | --- | --- |
| `HC_SCHED_EXEC_RO` | 由現有 `HC_EXECUTION` 及 Task scope 聯結，提供 Session、Ruleset、Visit、Task、Exam、Offering、Execution ID、attempt、狀態、起訖／排隊、來源型別與列版。只授測試 Reader 單物件 `READ`。 | 投影以 `SESSION_ID/RULESET_ID/VISIT_ID/TASK_ID` 精確對帳，確認數字 ID 字串精度及時區秒數。測試設定可停用擴讀。 |
| `HC_SCHED_EXEC_EVENT_RO` | 以 Task 綁 Scope，能以 Execution ID 核對可用事件。提供事件 ID、種類、發生／記錄時間、來源型別及必要摘要。排除原始 `DETAIL_JSON`、操作者識別與憑證。只授測試 Reader 單物件 `READ`。 | 無法連結的事件保留缺件診斷，無法形成實際起訖。若 DBA 要求 DB 層的每會話資料隔離，另行核定安全 context／列限制或受信服務。schema view 的欄位限制加服務端綁定不等同 DB 列級授權。 |
| 選用的 `HC_SCHED_EVIDENCE_REV` | 只有確認缺可重用的權威儲存時，沿用 06D-3 候選 DDL。單表以 `SESSION_ID / KIND / SCOPE_REF / REV_NO` 主鍵、同場次／Ruleset 外鍵、前版鏈、authority／approval、半開效期、摘要及分型核定內容。Reader 只取裁剪後的證據 view／服務。 | 先確認 `HC_SESSION` 複合鍵及 writer 所有權，再審合成測試空表、有效內容與最小讀權。事件版與資料異動需同源原子推進。若日後需要正式逐筆 FK、查詢及發布儲存，另審 V2.1 normalized plan 方案，避免同一來源重複持久化。 |

下列 view DDL 是供 DBA 審核的候選，部署目標限於另行核准的合成測試 owner。SQL 不包含帳號或權限操作。以 `BOUND_EXECUTION_ID` 區分能核對的事件與未綁定事件，保持缺件可辨識。

```sql
CREATE VIEW HC_SCHED_EXEC_RO AS
SELECT e.SESSION_ID, e.RULESET_ID, e.VISIT_ID, e.TASK_ID, e.EXAM_DEF_ID,
       e.EXECUTION_ID, e.OFFERING_ID, e.ATTEMPT_NO, e.STATUS, e.QUEUED_AT,
       e.STARTED_AT, e.ENDED_AT, e.SOURCE_KIND, e.ROW_VERSION
FROM HC_EXECUTION e
JOIN HC_VISIT_EXAM t
  ON t.TASK_ID = e.TASK_ID AND t.VISIT_ID = e.VISIT_ID
 AND t.SESSION_ID = e.SESSION_ID AND t.RULESET_ID = e.RULESET_ID
 AND t.EXAM_DEF_ID = e.EXAM_DEF_ID
WITH READ ONLY;

CREATE VIEW HC_SCHED_EXEC_EVENT_RO AS
SELECT t.SESSION_ID, t.RULESET_ID, t.VISIT_ID, t.TASK_ID, v.EVENT_ID,
       v.EXECUTION_ID, e.EXECUTION_ID AS BOUND_EXECUTION_ID, v.EVENT_TYPE,
       v.OCCURRED_AT, v.RECORDED_AT, v.SOURCE_KIND, v.PAYLOAD_HASH
FROM HC_EXEC_EVENT v
JOIN HC_VISIT_EXAM t ON t.TASK_ID = v.TASK_ID
LEFT JOIN HC_SCHED_EXEC_RO e ON e.EXECUTION_ID = v.EXECUTION_ID AND e.TASK_ID = t.TASK_ID
WITH READ ONLY;
```

預期測試帳號仍為 `HC_SCHED_TEST_RO`，既有 `CREATE SESSION` 與 14 表直接 `READ` 維持，擴讀批次只加已核准的窄 view 物件權限。核對實際 role、direct grant、PUBLIC 和可見 Schema，維持唯讀交易、固定 Schema allowlist、參數綁定、限量與安全拒絕。正式帳號、跨 Schema 探測與既有歷史核准均不自動延伸。後續若確需 Migration，順序為核准環境與相依鍵、建最小投影／選用持久化、權限核對、以另行核准的合成資料匯入、唯讀驗收。回復先停用新接點並由 DBA 撤回本批新增 grant，保留稽核及既有資料。 [06D-3 候選 DDL](v2_1_stage06d3_source_implementation_plan.md) · [跨 Schema 隔離證據](v2_1_stage06d2d_cross_schema_isolation.md)

| 開發風險 | 最小控制 |
| --- | --- |
| 未核定的估計、位置、選做、日曆、動線、政策及鎖語意 | 首批只投影已存在的事實。用現有缺件及政策診斷保留拒絕，待業務核定，再讓該來源提供可驗證版。 |
| 正式 Schema 缺 Plan／Lock，或測試 Schema 缺已規劃物件 | 以 DDL 作已知設計基線。是否部署、物件及約束狀態由 DBA 另行只讀查核。權威服務先行，Migration 獨立核准。 |
| WS1／WS2 與 V1、V2.0 相容 | 不改既有發碼、核銷、完成寫入或 UI。禁止雙寫與自動倒填。若日後接 writer，先清點權責、核定相容世代及切換方案並驗證回歸。 |
| 合成 Oracle 缺 attempt／事件／位置或對帳資料 | 先請 DBA 從歷史批次清冊與核准範圍核對能否重用。缺資料則保留阻塞。新增 seed、修改版本與真實競態驗證須由另行核准的測試 writer 在專用合成批次進行，Reader 全程唯讀。 |
| Reader 權限變動或 scope 受限 | 兩個投影、帳號與測試環境分開核准。以期望物件清單稽核，測試無權、跨場次、撤權及同成員重授。權限不足時保持拒絕。 |
| 跨來源混入不同時間或缺原子一致性 | Oracle 事實維持同一 read-only transaction。外部以可重讀的不可變版本或單調水位證明共同區間，取得全部前後版本及撤銷狀態並核對依賴。無法證明則拒絕。Hash 或時間戳相等不足以建立一致性。 |

## 實作順序與獨立驗收

| 階段 | 建置範圍與依賴 | 可驗收成果 |
| --- | --- | --- |
| 1. 授權及 Execution 專用讀取 | 先在現有 Reader 測試接點固定服務端 grant 與版本，新增受限 Execution／Event 投影與組裝邊界。DBA 核准對象及合成批次為實機先決。這一階段可先離線驗證 Java，允許借用已核准資料的唯讀實機投影，與需求清冊工作無相互阻塞。 | 單場次有權讀取，跨場次／跨受檢者、撤權及同成員重授拒絕，ID、attempt、Task 與起訖／事件精度可核對。欠證據時輸出原因，沒有動態候選。 |
| 2. 個人需求、選做與現場權威 | 先核定清冊與完整性及逐次決策，再接 Execution 估計、位置及發布日曆權威。場務與規則核定最小的路徑、容量及政策範圍。 | 任務、選做及觀測完整對帳，資料更正及過期拒絕，且新 run 能保留 ACTUAL。仍可保留基準／鎖缺件。 |
| 3. 基準與鎖 | 使用已驗證 Task、容量、Rule 與 ACTUAL 事實，接入核定的基準、鎖／解鎖和完整空集。 | 具同場次 run revision、逐次指派、可回查事件及完整性。基準／鎖升版與固定占用衝突拒絕，同份一致 ACTUAL／MANUAL 只計一次。 |
| 4. 完整版本鏈 | 承接各來源的固定版及更新責任，整合前後查核，不改 Stage 05 向量。 | 11/11 分項及八類來源經驗證。根因可區分缺件、撤權、版本過期及固定事實衝突。模擬與實機的共時或競態證據各自記錄。 |
| 5. Oracle 合成快照驗收 | 等 QA Reader、核准的既有或另行建置的合成批次、所有測試權威、隔離及競態演練條件到位，才執行真正 JDBC 端對端。 | 既有缺件矩陣保留，新增完整正例、版本及撤權負例。證明 Java 獨立驗算，Stage 05 合成結果維持 `SYNTHETIC / NOT_PUBLISHED`。 |

### 第一階段交付邊界

建議以一個獨立可回復提交交付 (1) 排程專用 grant adapter 和 既有拒絕診斷優先序測試，(2) 兩個 Oracle 只讀投影的 scoped JDBC 讀取及 typed DTO，(3) 測試專用的勾稽 service 和安全組態，(4) 配對 JDBC mock 與 opt-in 檢核。權限未核准時，完成 Java 與投影規格的離線驗證，將實機步驟記為阻塞。退出門檻為同場次 Execution／Event 對帳、拒絕行為、舊 14 表路徑與 WS1／WS2 回歸。這一提交不應新增資料表、寫入服務、完整快照放行或任何 Solver／UI 變更。

精確接線從授權服務取得 `principalRef/purpose/scopeRef/sessionId/rulesetId/aliases/grantRevision/revocationGeneration`，Reader 的預期 `Version` 由受信任場次來源提供。交易內以 authorized Visit／Task IDs 聯結 Execution 與 Event DTO，保留 `OCCURRED_AT` 及 `RECORDED_AT` 各自語意。讀後重查 scope 和 grant revision，拒絕條件先於任何可識別投影回傳。Registry、`expectedEnd`、位置效期等後續依賴尚缺時回 `DATA_INCOMPLETE`，不從 WS1／WS2 或服務秒數推估。控制可藉停用測試接點及撤回新增投影讀權回復，維持現有 Oracle Reader 預設行為。

### 11 項版本與共同讀視圖

沿用 `baseline, session, ruleset, calendar, demands, executions, observations, locks, travel, policy, scope`。現行已要求的依賴邊為 baseline→session、session→scope、ruleset→session、calendar→session、demands→ruleset、executions→demands、observations→scope、locks→baseline、travel→ruleset、policy→ruleset。來源按業務需要附相容的 scope、run、實際 Task、已選清冊或日曆證據。無法取得對應的版本或共同時段時阻擋。Oracle 的 `STATE_REV/ROW_VERSION/ACTIVE_CAL_REV` 和外部不可重用的 revision token 各自保留。先取得全部授權與版本，讀取交易與各權威快照後，確認捕捉時點置於共同區間，最後重查全部版本與撤銷。任何版本過期或依賴錯配回 `STALE_SNAPSHOT`，已撤權或越界優先 `ACCESS_DENIED`。缺來源及完整性為 `DATA_INCOMPLETE`，已證明的固定占用衝突依既有 `FIXED_ASSIGNMENT_CONFLICT`。 [06C-1 版本鏈](v2_1_stage06c_revision_vector.md) · [06C-2 驗證](v2_1_stage06c2_evidence_revision_validation.md)

## Stage 06D-2 解除 BLOCKED 的必要條件

1. 有新的書面測試授權與 DBA 核可，釘住 `HEALTH_CHECK_TEST`、`scheduler-oracle-test`、`HC_SCHED_TEST_RO` 及同意的合成批次／scope。對必要 14 表及新投影核對最小有效權限，保存資料隔離證據。跨 Schema 重測及 seed 另行核准。
2. 使用真正 JDBC 取得一個完整的測試場次。清冊與 JDBC 實際投影對帳，保留交易證據、精確 ID、時區秒數及半開窗。若 Oracle 資料被整份替換或由 fixture 補齊，該情境仍不能作為實機正例。
3. 具八類核定合成來源與 11 項有效版本的完整 proof，驗證共同讀視圖、覆蓋及撤銷。既有缺件與正式模式拒絕、跨範圍、過期、撤權及來源換版在核准的實際路徑重現，另保存容量／鎖衝突。無法在實機重現的檢查明列未驗證，僅有 mock 的證據不足以解除阻塞。
4. 一份由實際取得的事實送入既有 Stage 05 契約，三種既有 Hash 綁定、Java 獨立驗算通過，且合成結果為 `SYNTHETIC / NOT_PUBLISHED`。重跑 12 個動態場景、相關 Java 與 profile／隔離回歸，保留實際命令、通過數、失敗及跳過數，提交人工審核。此驗收只處理 06D-2。正式 06B 與正式 Solver／發布仍保持現況。

本輪為文件與版本控制中的程式碼查核。未重跑離線或實機測試，未連線 Oracle、執行 Migration 或修改 Repository／Service。停在 Stage 06D-5A。
