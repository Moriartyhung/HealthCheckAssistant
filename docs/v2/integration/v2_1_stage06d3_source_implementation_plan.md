# Stage 06D-3｜可信排程資料來源落地規劃

2026-11-23（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `0255fd3838e9038c0103534de668cb9c0a002372`，祖先檢查成功，工作樹乾淨。本文件為待核定的實作方案。 [06D-2B Reader 實機](v2_1_stage06d2b_reader_live_verification.md) · [06D-2C 缺件實機](v2_1_stage06d2c_live_snapshot_integration.md) · [06D-2D 隔離實機](v2_1_stage06d2d_cross_schema_isolation.md)

## 起點與建議方案

測試 Reader 的 14 表讀權、12 組零列投影、三組合成 scope 共 36 組 JDBC 投影均已有實機證據。06D-2D 的單一核准探測遭 `ORA-00942` 拒絕。06D-2C 將實際場次範圍及未核定的 Ruleset／Calendar 資料送入 06D-1，三組均回 `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING`。當時有 3／11 個分項可追到直接 Oracle 版本欄位，完整向量仍未放行；首個缺件是 `baseline`，補齊後仍需驗證其餘來源。06D-2 保持 `STAGE_06D2_BLOCKED`，正式環境保持 `STAGE_06B_BLOCKED`。 [06D-2C 證據覆蓋](v2_1_stage06d2c_live_snapshot_integration.md) · [正式環境盤點](v2_1_stage06b_oracle_readonly_verification.md)

**建議先把既有 V2.0 Oracle 事實和權威來源分開接入。** Oracle Reader 延續單場次、唯讀的事實查詢；Java 的來源接點另查核准入、核定、覆蓋、版本與撤銷。先證明身分與需求，逐步接上觀測、Execution、資源規則、基準及鎖。優先使用已能提供不可變版與有效證據的權威服務。若某分項缺合適持久化，第一個 Oracle 測試切片候選只新增一張附加式來源版次表，使用依來源分型的 payload 保存缺少的證據；八類來源各自維持權責與資料契約。較完整的計畫持久化依場務需求另審。 [來源契約](v2_1_stage06c_source_contract.md) · [06C-2 驗證](v2_1_stage06c2_evidence_revision_validation.md) · [06D-1 合成流程](v2_1_stage06d1_offline_snapshot_integration.md)

## 八類來源現況與重用矩陣

下表的表與欄位以 V2.0 DDL 為準。Reader 行為按現有查詢與 06D-2 實機範圍判定，正式部署與完整性待另行核對。

| 來源 | 現有表／欄位及 Reader | 缺口類型 | 最小落地與新增判定 |
| --- | --- | --- | --- |
| 1. 場次／受檢者授權 | `HC_SESSION`、`HC_VISIT` 可綁場次與人。Reader 用受信任 alias 範圍過濾，前後重查；正式 scope 入口預設拒絕。`HC_COMPAT_SCOPE.GENERATION` 是相容模式世代。 | 授權、來源、撤銷及範圍完整性。 | 重用既有 V2 Resolver 邊界，接權威身分與場次授權服務。若現有服務能供應 scope revision／撤銷，免建表。必要最小資料為 principal ref、角色及用途、場次、允許 Visit 集及 alias、效期與授權世代。 |
| 2. 個人需求／選做 | `HC_VISIT_EXAM` 有 Exam、variant、`OCCURRENCE_NO`、`REQUIRED`、狀態，Reader 已讀。`DemandSource`／`CatalogDemandSource` 提供離線模型；Legacy map 可作追溯。 | 個人需求、選做核定、集合版、完整性及操作入口。 | 重用 DemandSource 形狀及 Task 鍵，接登記／套餐權威核定的批次、每個 occurrence 的決策與理由、Task 綁定及撤銷。外部來源足夠時免建表；缺合適儲存才用候選版次表。 |
| 3. 報到／位置 | `HC_VISIT.CHECKED_IN_AT/RELEASE_AT/ARRIVAL_SEQ`、`HC_VISIT_EVENT` 可記到場、位置、發生時間及來源；Reader 現只查 ARRIVED、LOCATION_OBSERVED。 | 操作入口、可信觀測效期、有效更正／撤銷與集合水位。 | 先以同一交易寫既有 Visit／Event；以權威接點或候選版次表補齊取得時間、效期、release 依據與更正鏈。既有事件欄位足以保留核心歷史，首版不擴張事件 enum。 |
| 4. Execution／占用 | `HC_EXECUTION` 有 attempt、Offering、實際起訖、狀態及 row version；`HC_EXEC_EVENT` 有事件與時間。`HC_VISIT_EXAM.COMPLETED_AT` 已讀。現有 Reader 未查 Execution 兩表。 | 缺讀取、現場起訖入口、可信預計結束、集合版與占用完整性。 | 增加窄範圍讀取，重用兩表承載 LIVE attempt 及轉態；預計結束另從核定系統或候選版次表取 `attemptId`、估計時點、預計結束、方法與效期。免加第二個 Execution 主表。 |
| 5. 容量／日曆／服務時間 | Reader 已查 `HC_CAL_REV`、`HC_CP_WINDOW`、`HC_OFFER_WINDOW`、`HC_OFFERING.DURATION_SEC/RESOURCE_DEMAND`。站點及 active calendar 均有範圍及版次。 | 欄值、核定及發布入口、容量窗與共享資源的覆蓋證據。 | 重用已發布日曆、時窗和容量。先選可證明資源以站點為範圍的合成場次；若容量池還受其他場次影響，須另取核定的占用事實。未有實際共用池需求時免新增表。 |
| 6. 動線／先後規則 | Reader 查 `HC_TRAVEL_TIME` 的 EDGE、`HC_EXAM_RULE`、`HC_EXAM_DEF`、位置與站點。Ruleset 有版本；EDGE DDL 排除同位置 self-edge。 | 缺路徑覆蓋、秒數取值政策、動線集合版與規則展開。 | 重用有向表與 Ruleset，在 Java 依已選 occurrence 展開規則。圖與核定取值作獨立 `travel` 修訂。首個合成場次選有足夠已核定有向邊、無未決同位置轉移的案例；同位置正式語意及資料表示待核定。免先建圖表。 |
| 7. 政策版本 | `HC_RULESET` 有規則核准及部分到場政策；無獨立動態政策版。Reader 無正式政策來源。 | 政策項目、核定、作用範圍、版本及撤銷。 | 用現有可稽核的設定 Registry 或候選版次表保存核定政策包，綁 Ruleset、場次、生效期、相容版與適用項。首版保持 Stage 05 的約束與目標。 |
| 8. 基準／人工鎖 | 正式 V2.0 DDL 沒有 Plan、active plan 或鎖表。V2.1 ERD 有預留；合成流程已有 baseline／locks 契約。 | 缺正式資料來源及讀取、核定與操作入口、基準版本、鎖集合完整性。 | 先採權威基準／鎖服務，或在候選版次表分別保存不可變同場次 run／逐次指派與鎖集合。如果後續要持久化計畫查詢、指派外鍵及發布生命週期，再獨立審查 V2.1 normalized Plan／Lock 結構。 |

依據：[Oracle Reader 投影](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [V2.0 DDL](../phase-02b/production/V2000_001_tables.sql) · [V2.0 約束](../phase-02b/production/V2000_003_checks.sql) · [V2.1 預留](../phase-02a/02-v2-schema-and-erd.md) · [Stage 05 契約](v2_1_stage05a_dynamic_rescheduling_contract.md)

## 各來源的操作、相容性與拒絕行為

各來源先共同要求 `authorityId`、`sourceRef`、scope、revision／digest、適用區間、可回查的核定與撤銷指標，以及證明集合完備的涵蓋範圍和水位。事件須保留 occurrence／發生時間、取證或記錄時間、更正對象、操作者及 idempotency key。更正和撤銷追加新版本，舊收據只能供稽核，無法當作仍有效的排程事實。測試首版的 UI 與 V1 路徑維持既有行為。

| 來源 | 建立、更新、更正及撤銷的責任 | 舊版及 WS1／WS2、Staff、Patient、Admin 影響 | Reader 最小入口及安全拒絕 |
| --- | --- | --- | --- |
| 授權 | 身分管理員綁角色，場次資料責任人核可 Visit 範圍；異動時提升 scope 世代。撤權優先於其他診斷，重授也使用新版。 | Staff 只可操作被授權站點／場次；Patient 只可讀自己；Admin 角色不能自動取得所有排程資料。WS1／WS2 過去的 token 僅保留原用途。 | 查核准入服務及現有 Session／Visit，僅傳受信任 alias。越界、撤權或無可信授權回 `ACCESS_DENIED`。 |
| 需求／選做 | 登記／套餐負責人建立原始清冊；核定者確認每個 occurrence 的選做。重匯入需比對批次摘要和當前版，差異及撤銷作新集合版。 | 既有 Admin 分派仍由原流程處理；若日後接入有權者的選做命令，需避免同一 occurrence 雙寫。Staff／Patient 先只看既有分派。WS1／WS2 的待做/完成不能當選做核准。 | 讀 `DemandSource` 核定視圖和 Task；缺清冊、決策或不可對帳回 `DATA_INCOMPLETE`，已引用的來源失效回 `STALE_SNAPSHOT`。 |
| 報到／位置 | 場務核定 Staff／設備與來源順序；記錄 check-in、位置與可出發時間。遲報或更正保留舊事件並提升集合水位，撤銷後僅使用可追溯仍有效的替代觀測。 | Staff 新回報功能須獨立驗收，WS1 發碼不等同報到或到站。Patient 現有流程維持，Admin 只顯示有權的來源與缺件診斷。 | 重用 Visit／Event scope 查詢及其證據接點，依政策增加必要事件型別的讀取。缺位置或 release 回 `DATA_INCOMPLETE`，到期／已引用觀測撤銷回 `STALE_SNAPSHOT`。 |
| Execution | 站點主管核定開始、完成、中止與估計來源；單一 V2 操作服務以交易更新 attempt、事件、Task 及版本。先掃描既有 writer，對有核定責任的流程才做世代切換。 | Staff 現有 WS1 資格確認與 WS2 完成仍由舊服務處理。Legacy WS2 可提供已證實的歷史完成，無法推導實際開始／固定占用。Patient 維持現況；Admin 依授權查閱差異。 | 先以同場次與同 Task 的唯讀 Execution／Event 接點納入。缺 attempt、開始或預計結束回 `DATA_INCOMPLETE`；已到期回 `STALE_SNAPSHOT`；排隊政策未決回 `POLICY_UNRESOLVED`，已證明占用相斥回 `FIXED_ASSIGNMENT_CONFLICT`。 |
| 容量／日曆 | 場務發布不可變日曆新修訂，核對半開區間、排班／停站及資源需求；發布與 active 指標在同交易內切換，新版撤換舊版。 | Admin 未核定前僅查 readiness；Staff 與 Patient 保留原開放時間。WS1／WS2 不會因未核定 V2 容量自行拒絕或覆寫作業。 | 既有日曆／時窗／Offering 讀權。缺窗或容量池覆蓋回 `DATA_INCOMPLETE`；有效固定占用超量回 `FIXED_ASSIGNMENT_CONFLICT`。 |
| 動線／規則 | 場地權威核定有向秒數、EDGE 與 mobility；規則負責人審查 FIRST／LAST、前後與 variant，再發布投影版本。更正或撤換需增加圖或 Ruleset 修訂。 | WS1 既有資格／先決與 WS2 完成保留原邏輯。Staff／Patient 的站點與下一站不接候選；Admin 查閱有權的規則診斷。舊 HINT 不推成方向邊、對稱秒數或零秒。 | 從既有 EDGE、Exam Rule 及目錄讀取；缺路徑或規則展開回 `DATA_INCOMPLETE`；同位置或其他政策待定回 `POLICY_UNRESOLVED`。 |
| 政策 | 流程、場務、規則及治理責任人按分項核可。發行不可變包，含排隊、中止、觀測時效、動線取值及人工鎖，撤銷則提升版次。 | WS1／WS2 舊行為不從未核定新政策取得新轉態；Staff／Patient 既有頁面不改。Admin 可在受控測試查閱核定差異。 | 讀政策核定視圖，無包回 `DATA_INCOMPLETE`，適用行為未決回 `POLICY_UNRESOLVED`，已引用政策失效回 `STALE_SNAPSHOT`。 |
| 基準／鎖 | 調度主管核定基準 run/revision 及逐次指派，指定角色執行鎖／解鎖。鎖須精確綁同場次 run、revision、assignment、Task、Offering 與起訖；基準換版後重驗，無效則撤換，不能默默沿用。完整空鎖集由相同 scope 的權威聲明提供。 | Admin 的試行基準、鎖管理先獨立於現有分派及展示；Staff／Patient 不把候選當指令。WS1／WS2 不寫人工鎖，ACTUAL 由真實 Execution 派生。 | 讀同場次基準／鎖核定視圖。缺基準或完整鎖證據回 `DATA_INCOMPLETE`，換版／撤銷回 `STALE_SNAPSHOT`；與 ACTUAL 或容量互斥回 `FIXED_ASSIGNMENT_CONFLICT`。 |

跨操作共通邊界：V1 仍由現有服務維持單一 writer。若日後核准橋接，使用明確的 `HC_COMPAT_SCOPE` 世代與 Legacy map 防止 V1／V2 雙寫；回滾先停用新入口並核對資料責任移轉，不能靠倒填觀測或重設版本解除拒絕。 [狀態與觀測](v2_1_stage05a_state_observation_matrix.md) · [執行事件](v2_1_stage06c_execution_observation.md) · [基準及鎖](v2_1_stage06c_baseline_lock.md)

## 來源證據、版本鏈與資料隔離

1. **範圍和來源。** Java 必須先由受信任 principal 找到單一核准場次、所屬 Ruleset、編碼後的受檢者範圍及其授權世代。以用途、部署環境和來源白名單選定 provider，禁止由請求或 Fixture 自行聲明核定。完整性必須覆蓋實際受檢者集合、資源及時域；聲明空集合仍要核對集合水位及內容摘要。跨區佔用影響本次容量時，須有可核實的去識別證據與無重複計量證明。
2. **版次及依賴。** 沿用 11 個 Stage 05 分項 `baseline, session, ruleset, calendar, demands, executions, observations, locks, travel, policy, scope`。Oracle header 和 `ROW_VERSION` 是資料版本輸入，不能證明外部 sources 已核定。核定 provider 產生不可重用的 revision token，把 scope、canonical fact digest、覆蓋水位、生效／失效時點、撤銷世代及依賴各自綁定。最低依賴沿用 06C-2，另以業務依賴補足場次的 active 日曆、基準與選做、鎖與精確基準，以及資源與觀測所需版次。base 計畫保留當時日曆，若與目前日曆不同，須依已核定的相容規則重驗，不能任意改寫歷史 revision。
3. **一致讀取。** 所有 Oracle 子查詢在同一測試 Schema 唯讀交易擷取，與來源證據保存同一可證明的讀視圖。跨服務採可重讀的不可變快照，或先完成第一輪全來源版本，再擷取，最後全量清冊重查。僅在共同時間窗、依賴精確相符、握有目前授權且世代未變、無別名／資料混用時接受。任一來源失效丟棄整組資料，重新取得授權及新快照。DBA 須核定 Oracle writer 如何在更新同交易推進對應版，服務資料則須核定水位與強一致讀取。單靠 Hash 相等或時間戳不足以證明共時。
4. **診斷優先序。** 授權不存在、已撤銷或越界優先回 `ACCESS_DENIED`；已知依賴不符、證據被撤換或到期回 `STALE_SNAPSHOT`。缺證據或覆蓋回 `DATA_INCOMPLETE`，對應現有 `SOURCE_EVIDENCE_MISSING`。經完整事實證明的固定占用衝突與政策未決分別回 `FIXED_ASSIGNMENT_CONFLICT`、`POLICY_UNRESOLVED`。原有三種 Hash 使用現行規則，Stage 05 Java／Python 驗算、Hard／Soft 約束及 Objectives 維持。正式資料分類／求解入口須獨立放行，本規劃的測試驗收只走 `SYNTHETIC / NOT_PUBLISHED`。
5. **最小讀權。** 既有測試 Reader 只保留核定 14 表 `READ` 與 `CREATE SESSION`。只有 Execution 階段確需擴讀時，才另請 DBA 審核 `HC_EXECUTION`、`HC_EXEC_EVENT` 的受限唯讀投影，經應用服務綁 Session／Task scope，移除操作者、token、原始事件內容等不需要欄位。若證據落 Oracle，採分用途的 owner view 或專用受信服務接點，Reader 僅取已核定且有權的證據投影，禁止自行對任意場次列舉或讀寫原表。來源使用獨立 read scope／帳號，化名與資料只在獲准範圍出現；禁止不必要的 DML、DDL、跨 Schema 授權及管理角色。前後以有效 grants、角色、PUBLIC 與實際測試清單核對，正式 Reader 不在本輪配置。

[11 項版本鏈與共時證據](v2_1_stage06c_revision_vector.md) · [拒絕與證據矩陣](v2_1_stage06c_gap_matrix.md) · [06D-2D 權限證據](v2_1_stage06d2d_cross_schema_isolation.md)

## 候選持久化及 Migration 順序

先用已具適當功能的權威服務。若在合成測試環境無對應儲存，建議以一張證據版次表支援新 Builder／Provider。每筆是可信角色核定的不可變版本，基準 payload 可含同場次逐次指派，鎖 payload 是同基準的完整鎖集（含零筆聲明）。`KIND` 指 11 項之一，實際只落地沒有既有權威端的分項。Reader 不從 JSON 名稱推斷核准，服務負責分型校驗，包括同場次／Ruleset 外部鍵值、基準指派範圍、鎖版與估計 attempt 連結。若日後需要資料庫逐筆外鍵、鎖的高併發更新及持久化查詢，再考慮單獨的 plan run／assignment／lock event 表和 Head 指標，另寫 Migration 審查。這次只保留以下單表候選。

```sql
-- 審核稿。僅在另行核准的合成測試 owner 設計範圍內評估；本階段不執行。
CREATE TABLE HC_SCHED_EVIDENCE_REV (
  SESSION_ID        NUMBER(19,0) NOT NULL,
  RULESET_ID        NUMBER(19,0) NOT NULL,
  KIND              VARCHAR2(16 CHAR) NOT NULL,
  SCOPE_REF         VARCHAR2(128 CHAR) NOT NULL,
  REV_NO            NUMBER(19,0) NOT NULL,
  PREV_REV_NO       NUMBER(19,0),
  AUTHORITY_REF     VARCHAR2(128 CHAR) NOT NULL,
  APPROVAL_REF      VARCHAR2(128 CHAR) NOT NULL,
  EVENT_STATE       VARCHAR2(12 CHAR) NOT NULL,
  VALID_FROM        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  VALID_UNTIL       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  RECORDED_AT       TIMESTAMP(6) WITH TIME ZONE DEFAULT SYSTIMESTAMP NOT NULL,
  CONTENT_DIGEST    VARCHAR2(64 BYTE) NOT NULL,
  EVIDENCE_JSON     CLOB NOT NULL,
  CONSTRAINT PK_HC_SCHED_EV_REV PRIMARY KEY (SESSION_ID, KIND, SCOPE_REF, REV_NO),
  CONSTRAINT FK_HC_SCHED_EV_SE FOREIGN KEY (SESSION_ID, RULESET_ID)
    REFERENCES HC_SESSION (SESSION_ID, RULESET_ID),
  CONSTRAINT FK_HC_SCHED_EV_PREV FOREIGN KEY (SESSION_ID, KIND, SCOPE_REF, PREV_REV_NO)
    REFERENCES HC_SCHED_EVIDENCE_REV (SESSION_ID, KIND, SCOPE_REF, REV_NO),
  CONSTRAINT CK_HC_SCHED_EV_KIND CHECK (KIND IN
    ('baseline','session','ruleset','calendar','demands','executions',
     'observations','locks','travel','policy','scope')),
  CONSTRAINT CK_HC_SCHED_EV_STATE CHECK (EVENT_STATE IN ('APPROVED','REVOKED')),
  CONSTRAINT CK_HC_SCHED_EV_RANGE CHECK (VALID_FROM < VALID_UNTIL AND REV_NO > 0),
  CONSTRAINT CK_HC_SCHED_EV_CHAIN CHECK (
    (REV_NO = 1 AND PREV_REV_NO IS NULL)
    OR (REV_NO > 1 AND PREV_REV_NO IS NOT NULL AND PREV_REV_NO = REV_NO - 1)),
  CONSTRAINT CK_HC_SCHED_EV_SHA CHECK (REGEXP_LIKE(CONTENT_DIGEST, '^[0-9a-f]{64}$', 'c')),
  CONSTRAINT CK_HC_SCHED_EV_JSON CHECK (EVIDENCE_JSON IS JSON)
);
```

- `EVIDENCE_JSON` 至少包含 payload schema 版、authority binding、涵蓋聲明／水位、依賴、撤銷資訊及分型的已核定事實或 ref。服務執行 schema、語意與同場次關聯檢核，且摘要必須按分型 canonical 規則重算。使用人員身份引用或受控代稱，無病歷號、姓名及憑證；Reader 不直接對來源表寫入。
- `SCOPE_REF` 在同一授權作用範圍內固定，authority 由服務配置綁定。寫入服務需附 expected previous revision，比對並追加下一修訂；同一 revision 競寫由 PK 擋下，重新讀取後由權威決定是否重送。最新權威修訂不可因過期或撤銷而退回上一個有效版。已知未生效的後續修訂要依政策拒絕或限縮可驗證時域，不能靜默穿越生效點。Oracle 事實更新與同源證據在權責允許時原子提交，跨系統替代依第 3 項的依賴協議。
- 候選 Migration 順序：① 盤點權威服務及既有 DDL，核對 `HC_SESSION` 複合鍵、識別及版本契約，確認寫入所有權；② 在已核准的合成測試 owner 另行新增空表及約束；③ 經核准的來源服務附可追溯的合成核定版，建立唯讀投影並核對最小讀權；④ 逐項回歸，核定後才開啟測試 snapshot builder。缺相容證據的舊列維持原樣。需要回滾時先停用入口、撤去新讀取接線並保留稽核資料；清理或刪表另案核准。本輪沒有建立 DDL 檔、執行 Migration、調權或修改 Oracle。

## 分階段開發與獨立驗收門檻

以下是後續計畫，每步先用可重播的測試與單一合成場次，核定上一門檻後再進下一步。

| 階段 | 最小開發切片 | 獨立驗收條件 |
| --- | --- | --- |
| 1. 授權與證據外框 | 使用現有 V2 scope 邊界擴充可信 authority、Grant lifecycle、診斷與 audit。先測試拒絕，確認誰核定各類資料。 | 核對無權、跨場次、撤權、重授、來源冒用、完整性空值皆 fail closed；憑證與個資不出現在結果；環境隔離維持。 |
| 2. 需求與選做 | 接入核定需求清冊、選做與 occurrence，保留舊分派，單場次驗證清冊對帳。 | 重送冪等、同 Exam 多 occurrence 不互蓋；未選項目排除且保留證據，缺核定、引用版本撤銷、過期與對帳錯配均拒絕，權責人確認選做的受理範圍。 |
| 3. Execution、觀測及資源 | 先投影既有 LIVE 事件，再核定可信位置與估計；並補測試日曆、服務秒數、動線與規則投影的覆蓋。 | 實際開始／完成不靠 WS1 推值；遲報、撤銷與剩餘時段有可核定證據；半開容量／BLOCK、資源需求、方向 EDGE、HARD 及版本錯配通過負例；無資料缺件時才宣告這些分項可用。 |
| 4. 基準及鎖 | 實作同場次基準快照與鎖／解鎖的最小權威讀取，政策 Registry 先固定核定版本。 | 鎖歷史、修改、解鎖、生效／到期、聯結與完整空鎖證據可重讀；基準換版與實際占用互斥均拒絕；ACTUAL 與同一服務的 MANUAL 一致時只計一次。 |
| 5. 版本鏈與一致性 | 11 個分項合併，接 provider 重查及一致視圖；單庫同交易，跨來源用核定的 immutable 版本／水位機制。 | 全向量有權威覆蓋，可偵測每個來源真的推進版次。替換、撤銷、過期、依賴不同及共同視圖不足均拒絕；以核准隔離測試給出實機證據，分清模擬與真實併發。 |
| 6. 完整快照實機 | 在另行核准的 `HEALTH_CHECK_TEST` 讀入一場純合成資料，讓實際 JDBC 及核定合成來源共同完成 06D-1。 | JDBC 實機正例具 8 類完整證據／11 個可驗證版本，三個既有 Hash 與輸入／結果相符，Java 獨立驗算，維持 `SYNTHETIC / NOT_PUBLISHED`。各來源缺件、過期、撤權與固定衝突負例均保留拒絕。重跑 Stage 05 與隔離回歸，完成書面批准。 |

## 核定事項與解除 06D-2 BLOCKED 的條件

- **DBA** 核定測試環境權限、雜湊與唯讀證據、Oracle 單交易及核准的共時測試方法；判定是否需要候選表、受限 view、索引或其他 Migration，以及舊 writer 清單和回復方式。正式部署、Reader 權限與查證仍須獨立解除 06B 的阻礙。
- **系統管理員及資料治理** 核定 principal 來源、scope grant、接點身分、去識別與稽核保留、權威讀取／撤銷世代、時計與同步機制，並確認測試 Schema 只有合成資料。合成 provider 和正式 credentials、authorities 或部署權限須持續隔離。
- **業務責任人** 分別核定檢查需求與選做、報到／位置、Execution 轉態與預計結束、站點窗／資源池、動線與先後、政策、基準與人工鎖。不確定的資料、遲報、重試、越界及例外須有明確處置。
- **06D-2 解除 BLOCKED** 需完成上述第 6 門檻並保留 06D-2B～D 的核准閱讀範圍與隔離證據。提交一組由實際 JDBC 及可信合成來源形成的完整快照驗收，證明版本依賴與撤權實機路徑可重播；同時保留 06D-2C 缺件拒絕。該結果只證明測試環境。正式 Solver 與發布仍關閉，06B 仍為 BLOCKED。

本輪為本機文件與程式碼查核。未連線 Oracle，未執行 SQL、Migration 或授權變更，未啟動下一階段。
