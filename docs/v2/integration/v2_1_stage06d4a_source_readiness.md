# Stage 06D-4A｜可信來源接點實作準備

查核日期為 2026-11-23（Asia/Taipei）。工作目錄為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支為 `review/v2.1-scheduler-demo`。起始 HEAD 為 `0a344da6dcb4c8671f4278a8b7c3e60c30123c1a`，祖先檢查成功，工作樹乾淨。06D-3 首批範圍與現有程式一致。Reader 的接點已存在但預設拒絕；06D-3 的權威授權、證據生命週期與候選 DDL 均屬規劃。06D-2D 的結果只涵蓋指定物件零列探測。Stage 06D-2 和 06B 維持 `STAGE_06D2_BLOCKED` 與 `STAGE_06B_BLOCKED`。 [06D-3 規劃](v2_1_stage06d3_source_implementation_plan.md) · [06D-2C 缺件](v2_1_stage06d2c_live_snapshot_integration.md) · [06D-2D 隔離](v2_1_stage06d2d_cross_schema_isolation.md)

## 六階段與第一階段進入條件

| 階段 | 範圍 | 獨立驗收 |
| --- | --- | --- |
| 1. 授權與證據外框 | 使用已認證的 principal 核對單一場次、Ruleset、受檢者範圍、排程讀取用途及授權生命週期。接入證據外框及去識別診斷。 | 缺授權、越界、撤權、重授、來源冒用及無完整性證據均安全拒絕。合成與正式路徑維持隔離。 |
| 2. 需求與選做 | 接核定清冊、逐次檢查及選做決策，對帳既有 Task。 | 已選與未選均可追溯，多 occurrence 保留，缺核定或錯配拒絕。 |
| 3. Execution、觀測及資源 | 接 LIVE 起訖與位置，再補服務秒數、日曆、容量、動線和先後規則覆蓋。 | 核定的時效、估計、半開時窗、有向路徑及固定占用通過正反例。 |
| 4. 基準及鎖 | 接同場次基準、鎖／解鎖生命週期與已核定政策。 | 基準換版、已證明空鎖集、鎖與實際佔用衝突均有可重播測試。 |
| 5. 版本鏈與一致性 | 接齊 11 項版本、安全重查與可證明的共同讀視圖。 | 依賴錯配、過期、撤銷或缺共時證據會使舊快照失效。 |
| 6. 完整快照實機 | 經另行核准，以測試 Schema 的合成資料驗證 JDBC 與完整證據鏈。 | 八類證據、11 項版本、三個 Hash 具實機佐證，結果維持 `SYNTHETIC / NOT_PUBLISHED`。 |

第一階段只處理 `scope` 與各來源共用的證據外框。Session／Ruleset 是綁定所需的事實，需求與選做保留在第二階段。離線可先使用合成身分、固定時鐘、記憶體 authority 及 JDBC mock。要接真實 authority，須先由系統管理員、資料治理和營運核定服務身分、用途、角色與覆蓋範圍，並確認權威可回查同一授權修訂及撤銷世代。後者尚未具備證據。 [06C-1 契約](v2_1_stage06c_source_contract.md) · [11 項版本鏈](v2_1_stage06c_revision_vector.md)

## 第一批來源與可重用元件

| 狀態 | 現有 Repository、Service 或 DTO | 能直接重用的部分與缺口 |
| --- | --- | --- |
| 已有正式來源與完整契約 | 本批 `scope` 無可直接上線的來源。 | 沒有已部署且核定的排程授權來源證據。既有 JDBC 讀權與 Visit HTTP 讀權各有自己的用途。 |
| 已有結構，缺核定與證據 | `V2Authorization`、`VisitReadAuthorization`、`VisitScopeResolver`、`VisitReadScope`、`VisitReadService`。 | 重用服務端 principal、精確場次／受檢者集合、回傳前重查及脫敏樣式。Visit API 要求 `V2_READ` 和 `V2_VISIT_READ`，未定義排程用途，也未提供 issuer、scope revision、撤銷世代或授權集合證明。Visit resolver 上限 256 對；Reader alias 上限 1,000，接點須遵守所用入口的限額，拒絕超額而不截斷。 |
| 已有結構，缺核定與證據 | `V2VisitScopeConfiguration`、`LocalVisitScopeResolver`、`DenyAllVisitScopeResolver`。 | 保留預設拒絕。Local adapter 僅單一 `v2-local-dev` profile 且須 opt-in、loopback 與合成本機授權檔，逐次重讀效期及身分。可重用測試模式，正式與排程 Oracle profiles 仍維持現有接線。 |
| 已有結構，缺核定與證據 | `OracleSchedulingReadRepository`、`VisitReadRepository`、V2.0 的 `HC_SESSION`、`HC_VISIT`、`HC_COMPAT_SCOPE`。 | 重用場次／Ruleset 關聯、Visit／Task 範圍及 Reader 的 `Version/Facts/Result`。`STATE_REV`、`ROW_VERSION`、`ACTIVE_CAL_REV` 與 Ruleset／Calendar 版本是資料一致性的輸入，`HC_COMPAT_SCOPE.GENERATION` 用於相容世代。這些欄位均不具核准排程讀取的功能。 |
| 已有結構，缺核定與證據 | Reader 的 package-private `FormalScope` 與 `FormalSnapshotAssembler` 的 `FormalSchedulingSource`。 | Reader 授權回呼僅收場次並回 alias map，預設建構子永遠拒絕。Reader 前後比較 alias map，因此單靠 map 無法偵測相同成員的撤回後重授。Assembler 的狀態與有效期檢查只放行 `SYNTHETIC_TEST_ONLY`，維持既有範圍。 |
| 已有結構，缺核定與證據 | `OfflineEvidenceSnapshotValidator.Source` 及其 `Scope / Authority / Grant / Coverage / Lifecycle / SourceEvidence / Manifest`。 | 重用既有 DTO、授權優先序和前後重查；`Grant` 的 revision 可偵測相同成員的換版。正式模式現有拒絕。完整 `Manifest` 仍要求 11 項，僅提供 scope 的端到端請求須保留缺件結果。 |
| 缺少可用來源 | 排程用途的權威授權及證據轉接。 | 待指定可核驗 issuer、角色及用途、精確成員／別名、有效期、完整性及撤銷世代的服務。若既有身分／場次治理服務能供應，後續只需轉接；若無權威服務，須另審供應服務及是否需要持久化。 |
| 第二階段保留 | `DemandSource`、`CatalogDemandSource`、`DemandCatalogRevisionGuard`、`HC_VISIT_EXAM`。 | 可重用需求 catalog 與版次檢查樣式；預設 catalog unavailable，Task／required 無法補足需求核定或選做。首批不新增需求權威。 |

[Visit 授權](../../../backend/src/main/java/com/healthcheckassistant/v2/visit/VisitReadAuthorization.java) · [Scope 設定](../../../backend/src/main/java/com/healthcheckassistant/v2/security/V2VisitScopeConfiguration.java) · [Oracle Reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [V2.0 DDL](../phase-02b/production/V2000_001_tables.sql) · [Assembler](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/FormalSnapshotAssembler.java) · [離線 Validator](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/OfflineEvidenceSnapshotValidator.java)

## 最小資料契約與無新表方案

1. **請求綁定。** 測試接點以伺服端認證的 principal、固定用途及單一目標場次向 authority 取資料。authority 回傳不可變的單次讀取授權視圖，包含 principal ref、場次、Ruleset、scope ref、核定用途與角色、允許受檢者集合與一對一專用 alias。客戶傳入的角色、alias 或核定旗標無法授權。原始受檢者鍵只進受限 Reader 查詢。
2. **版本及完整性。** 同一授權視圖同時供應 `Grant`、`SourceEvidence` 和 Reader alias。沿用 `Grant.revision`、`Coverage`、`Lifecycle` 與 `SourceEvidence`，繫結 issuer、核定 ref、授權／撤銷世代、成員數、涵蓋水位、範圍與 alias 集合摘要。須比對實際固定的 grant／alias 集合，不能只信 complete 旗標或成員數。使用 `[validFrom, validUntil)`；撤權、縮權或重授即換版，禁止退回舊版。Digest 使用授權方的受控表示，原始鍵、完整成員清單及憑證不得流入回應或日誌。
3. **讀取步驟。** 先查核授權及證據，再以固定的同一份授權視圖驅動 Reader mock；保留 Reader 的 scope 過濾與 Validator 的重新查證。讀取後向 authority 再查核；比較 principal、範圍及 revision，並核對生命週期。讀取結果、診斷與驗證收據須等重查通過才可回傳。授權不可用、越界、冒用或撤銷優先 `ACCESS_DENIED`；授權仍有效但證據缺件為 `DATA_INCOMPLETE`，已引用的非授權版本失效保留 `STALE_SNAPSHOT`。沿用現有細項診斷，授權輸入／重查失敗分別用 `FORMAL_SCOPE_UNAVAILABLE`／`FORMAL_SCOPE_CHANGED`。
4. **免建表策略。** 離線測試以記憶體、可變時鐘和既有 mock 供應同一合成授權視圖，允許模擬撤權、同成員重授及覆蓋變動。完整輸入測試重用既有 06D-1 合成 manifests，且可在既有輸入驗證點結束；只證明 scope 接點時保留其他來源缺件。後續若既有治理服務有不可變 revision、可回查撤銷與完整覆蓋，透過 Java 轉接便能沿用其儲存。若該服務無此能力，列為待審缺口，保留拒絕。06D-3 的 `HC_SCHED_EVIDENCE_REV` 候選留待另案決策。 [06C-2 離線驗證](v2_1_stage06c2_evidence_revision_validation.md) · [06D-1 整合](v2_1_stage06d1_offline_snapshot_integration.md)

## 下一步可執行的最小實作

下一階段經人工核准後，只在測試端讓同一份合成授權視圖驅動授權讀取與證據組裝。先擴充既有整合測試內的 `Sample`，以測試私有的記憶體 authority 固定首讀 grant 與 alias，並在重查時重新取版。現有投影 helper 將 alias 寫死，首個工作項目預計修改兩個既有測試檔，讓授權能從同一處傳入。

| 檔案 | 最小工作 |
| --- | --- |
| `backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OfflineOracleSnapshotIntegrationTest.java` | 改用同一授權視圖供應既有 mock Reader 授權與 `Source.current`；同步斷言 SQL 參數範圍、manifest 綁定及讀後撤權。 |
| `backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleDynamicProjectionTest.java` | 為 `preparedSnapshot` 增加接收 `FormalScope` 的 package-private overload。既有 overload 保留固定合成 fixture；新測試路徑驗證 bind 參數，並在 Reader 拒絕時保留既有 `SchedulerContractException` 診斷供外層重查。 |
| `backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/OfflineEvidenceSnapshotValidatorTest.java` | 先重用現有回歸。只有獨立診斷分支無法在整合測試清楚覆蓋時，才補細項。 |
| `backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java`、`backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/OfflineEvidenceSnapshotValidator.java` | 第一個離線工作項目直接重用既有 Java 接點。日後若真實 authority 通過核定，再另審是否新增伺服端 `SchedulingScopeAuthority` 轉接及等價的逐次讀取綁定。 |
| `backend/src/main/java/com/healthcheckassistant/v2/security/V2VisitScopeConfiguration.java`、`backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingConfiguration.java` | 作為拒絕預設的回歸依據。首個工作項目維持既有 wiring。 |

最小驗收包含同場次合成正例（唯讀 mock 查詢範圍正確，合成結果為 `NOT_PUBLISHED`）、無 grant 時零查詢、跨場次或角色／來源冒用時拒絕、讀中撤權與相同 alias 重授、到期邊界、未證明完整範圍以及有效授權下其他來源缺件。撤權與版本／缺件同時存在時驗證授權優先；各拒絕情境不得回傳快照、收據或可發布候選。另從現有設定測試確認正式 mode 預設拒絕。 [整合測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OfflineOracleSnapshotIntegrationTest.java) · [證據測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/OfflineEvidenceSnapshotValidatorTest.java) · [Scope 設定測試](../../../backend/src/test/java/com/healthcheckassistant/v2/security/V2VisitScopeConfigurationTest.java)

下一階段的離線測試命令候選如下。使用已安裝或快取的 Maven 與專案要求的 JDK，完整整合案例依 06D-1 手冊準備本機 Python Solver。指令不選取 Oracle live IT。

```powershell
& .\backend\mvnw.cmd -o -f backend/pom.xml '-Dtest=OfflineOracleSnapshotIntegrationTest,OracleDynamicProjectionTest,OfflineEvidenceSnapshotValidatorTest,OracleSchedulingReadRepositoryTest,OracleSchedulingConfigurationTest,V2VisitScopeConfigurationTest,LocalVisitScopeResolverTest' test
```

## 待人工核定事項

- **系統管理員與治理** 核定 authority、排程專用讀取用途、角色與發放／撤銷責任、對 Patient／Staff／Admin 的場次及 Visit 邊界、別名與稽核保留方式，以及同成員重授如何推進版本。既有頁面與 WS1／WS2 繼續依目前用途權限運作。
- **場務與業務責任人** 核定哪些場次／受檢者範圍屬於一次完整授權，如何處理併用資源與越界拒絕。需求與選做、位置時效及 Execution 延至各自階段核定；離線 scope 實作無需先取得這些正式事實。
- **DBA** 離線切片不需新增 DB 讀權、修改設定或提供正式資料。未來實機另行核定測試環境使用範圍、最小讀權與一致性證明；正式實機查核仍由 06B 管理。

本輪只核對文件與版本控制中的程式碼，未執行 Oracle、SQL、Migration 或 Java 測試。唯一交付物為本分析文件，停在 06D-4A。
