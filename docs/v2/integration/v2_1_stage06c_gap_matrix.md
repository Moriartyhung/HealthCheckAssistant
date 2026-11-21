# Stage 06C-1｜來源缺口、拒絕矩陣與離線驗收

**`STAGE_06C1_DESIGN_COMPLETE`**。2026-11-21（Asia/Taipei）。工作區 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。盤點前 HEAD 為 `32cbcc54243a5a584b089247a37875a76bc0c919`，祖先檢查成功，工作樹乾淨。與 Stage 05、06A-2 的契約及拒絕語意比對，保留 06B 的 `STAGE_06B_BLOCKED`。 [Stage 05](v2_1_stage05a_dynamic_rescheduling_contract.md) · [06A-2](v2_1_stage06a_offline_snapshot_validation.md) · [06B](v2_1_stage06b_oracle_readonly_verification.md)

## EXISTING 與 PROPOSED 的邊界

**EXISTING。** 有 Oracle DDL、來源欄位、Read Repository 及既有離線證據。Stage 05 動態 v0.1 維持合成模式與原有演算法。06A-2 對 SQL scope、撤權、資料映射及缺件已有離線證據。正式 Reader 與正式 Assembler 維持拒絕。

**PROPOSED。** 下列診斷原因是 Java 內部來源驗證建議。既有動態 v0.1 仍回既有 outcome，v0.2 的細部 reason code 維持原樣。診斷步驟先確認准入與 scope，再核對所引用版本及有效期、事實與完整性，最後辨識足以證明的固定占用衝突與政策未決。複合情境禁止提供範圍外存在性及明細；發現撤權，其他診斷對該呼叫者即失效。允許重新取證時開始全新快照。 [版本鏈](v2_1_stage06c_revision_vector.md)

| 來源條件 | Outcome／建議內部原因 | 允許求解 |
| --- | --- | --- |
| 正式准入停用、無授權、場次／受檢者／來源 scope 混用、授權撤銷、正式來源混入合成接點 | `ACCESS_DENIED`，例如 `FORMAL_SCOPE_UNAVAILABLE`、`SESSION_SCOPE_MISMATCH` 或 `FORMAL_SCOPE_CHANGED`。對外僅呈現安全摘要。 | 否；途中撤權則丟棄候選。 |
| 缺核定需求、缺選做決策或佐證、缺位置／可出發錨點、缺實際起訖或可信預計結束 | `DATA_INCOMPLETE`，例如 `DEMAND_UNAPPROVED`、`SELECTION_EVIDENCE_UNVERIFIED`、`OBSERVATION_MISSING`、提案 `EXECUTION_ESTIMATE_MISSING`。 | 否。 |
| 缺窗、缺必要有向移動、來源清冊或鎖集未證明完整、政策來源缺失 | `DATA_INCOMPLETE`，例如 `CAPACITY_WINDOW_GAP`、`TRAVEL_EDGE_MISSING`、提案 `LOCK_SET_INCOMPLETE`。空鎖集合須有相符的覆蓋與水位證據。 | 否。 |
| 已引用的版本改變、依賴不符、觀測／基準／鎖過期或被撤銷、前後版本清冊改變 | `STALE_SNAPSHOT`，例如 `SOURCE_VERSION_CHANGED`、`SOURCE_EVIDENCE_INACTIVE`。已知無法安全拼接的不同版本屬此類；缺依賴證據本身屬資料不足。 | 否；途中失效則丟棄候選。 |
| 來源有效，但 QUEUED 處置、取消或略過的 HARD 後繼例外、同位置移動或其他必要業務語意未核定 | `POLICY_UNRESOLVED`，保存待核定的政策分項供有權者查閱。 | 否。 |
| 可信 Execution 的固定占用不符實際站點／開始／預計結束，互斥有效鎖，或固定占用超過核定容量 | `FIXED_ASSIGNMENT_CONFLICT`。如已驗證，診斷可附站點與衝突區間。未知容量屬資料不足。 | 否。 |
| Stage 05 v0.1 請求少了必需的 `revisionVector.policy` 欄位 | `INPUT_INVALID`，屬 wire 結構問題。來源證據缺失以 `DATA_INCOMPLETE` 表示。 | 否。 |
| 所有來源可信、完整且版本相容 | 內部通過資料驗證；仍受正式准入及人工核定控制。 | 06C-1 正式否；既有合成流程可照契約求解，維持 `NOT_PUBLISHED`。 |

所有拒絕不回候選、指派或重排推薦。正式 preflight 應在呼叫求解程序前阻擋已知缺件，現行合成轉接的部分 payload 檢核在 Python 程序內於模型求解前完成。避免把資料缺失視為已證明 `INFEASIBLE`。

## BLOCKED 的來源與補件清單

下列儲存結構是 **PROPOSED / REQUIRES_APPROVAL**。應先由權威服務提供版控與稽核；只有現有來源無法承載時，才評估對應資料表或欄位。命名、部署、保留期及權限另案審核。

| 來源 | 已有能力／阻礙 | 服務或持久化候選 | 責任人需核定 |
| --- | --- | --- | --- |
| 受檢者及場次授權 | 合成 scope 與 alias，正式 principal／範圍／撤銷缺證。 | 場次授權及 alias Resolver；授權與撤銷紀錄需保存 scope revision、有效窗、核定者及撤銷世代。 | 系統管理員與身分治理核定角色、共享資源去識別占用及審計。 |
| 檢查需求／選做 | 離線 DemandSource 與 Task occurrence；缺正式批次和逐次選做。 | 正式 Demand Provider、選做核定 Provider；如需持久化，保存批次版與逐 occurrence 決策、證據、時效、Task 關聯。 | 登記與規則負責人核定需求責任、例外及撤銷。 |
| 報到與觀測 | `HC_VISIT_EVENT` 部分欄位；無可信正式接點、集合版及觀測取得時間契約。 | 報到／觀測 Provider，保存可信來源、`recordedAt`、release、效期、集合水位、更正及撤銷 ref。 | 現場營運核定設備、操作角色、位置優先序、報到／可出發與有效期。 |
| 執行與占用 | Execution、Execution Event DDL；既有 Reader 未讀，缺正式預計結束與轉態入口。 | Execution／Event Reader，另提供 Estimate Provider；如需新表，採 attempt 關聯的估計記錄與事件版本，可追溯到觀測時點、方法、效期及撤銷。 | DBA 核定最小讀權，站點主管核定可信開始／完成與估計，規則主管核定排隊及終止。 |
| 容量與時窗 | 有版本日曆、容量與 ALLOW／BLOCK；缺正式發布與共享資源容量完整性。 | 日曆與容量 Provider，先沿用 `HC_CAL_REV`、window 與 active 欄位；需共用資源時另定容量池與占用證據。 | 場務核定停站、變更生效、完整性與衝突處理；DBA 核定讀視圖。 |
| 動線與先後規則 | 有 Ruleset、規則及方向 EDGE；缺核定覆蓋、同位置政策及規則編譯版。 | 動線 Provider 與 occurrence 規則投影服務；必要時補動線集合 revision、核定取值及跨來源依賴。 | 場務與規則負責人核定移動、FIRST／LAST、HARD／SOFT 適用與核准例外。 |
| 正式政策 | Ruleset 只承載部分規則；未有正式動態政策版。 | 政策 Registry，保存 scope、版本、摘要、有效期間與撤銷；攜帶各政策分項及適用 Ruleset。 | 流程、規則、資料治理及排程責任人按分項核定。 |
| 基準與人工鎖 | Stage 05 合成、V2.1 預留；缺正式讀來源及事件水位。 | 基準與鎖 Provider。評估唯讀基準 run／指派／核定關聯、鎖事件與集合版儲存，及同場次 active 指標，優先複用既有權威來源。 | 調度主管核定基準、鎖角色及異動；治理核定稽核；DBA 審核日後結構。 |
| 跨來源快照 | Oracle 單交易與合成版本回查；正式共時依賴未證實。 | Java 快照組裝與證據／版本協調服務，離線以可固定版次的替身實作 contract tests。 | DBA、系統管理員與來源責任人核定可重讀視圖、時鐘、水位與跨系統撤銷。 |

## 已執行的離線驗證

| 案例 | 證據與實測 |
| --- | --- |
| 來源缺失及空鎖證據 | 既有 Formal Assembler 無需求及動態缺政策、鎖來源 `complete=false`，皆回 `DATA_INCOMPLETE`。 |
| 版本不一致、觀測過期及來源撤銷 | 既有 Reader 舊版本與動態需求／觀測／鎖／政策逐項改版回 `STALE_SNAPSHOT`；Assembler 來源撤銷與觀測效期尾端也回 `STALE_SNAPSHOT`。 |
| Execution 固定事實衝突 | 新增 S02 變體，保留可信預計結束但改動 ACTUAL 占用結束點，回 `FIXED_ASSIGNMENT_CONFLICT` 並無候選。既有 S04 另驗容量衝突。 |
| 不同場次來源混用 | 新增 S01 變體，來源的場次與快照不同，即使重新計算 hash，Java 仍在 Adapter 前回 `ACCESS_DENIED`。 |
| 授權撤銷 | 既有 JDBC Mock 在資料讀取後撤權。新增 S01 驗證子程序取回結果後撤權，即使版本不變，仍回 `ACCESS_DENIED`，無候選且 `NOT_PUBLISHED`。 |
| Stage 05 回歸 | Java 定向與 Stage 05 路線、展示、動態規模共 **150 通過、0 失敗、0 錯誤、0 跳過**；其中 DynamicReplanIntegrationTest 52 項。規模測試 12 情境均 `CANDIDATE_READY / PASSED / NOT_PUBLISHED`。Python 10 通過、0 失敗、0 跳過；動態 Fixture generator `--check` 一致。 |

新增三個案例沿用原 Fixture，驗證既有契約行為。完整正式來源協調、權威時間窗及跨系統撤銷仍是設計，待後續替身契約測試及正式取證。

```powershell
git merge-base --is-ancestor 32cbcc54243a5a584b089247a37875a76bc0c919 HEAD
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
& $mvn -o -f backend/pom.xml "-Dscheduler.dynamic.python=$py" "-Dscheduler.strategy.python=$py" "-Dscheduler.cpsat.python=$py" "-Dscheduler.cpsat.prototype=$proto" "-Dscheduler.test.python=$stub" '-Dtest=OracleSchedulingConfigurationTest,OracleSchedulingReadRepositoryTest,OracleDynamicProjectionTest,OracleSchedulingFixtureTest,FormalSnapshotAssemblerTest,DynamicReplanIntegrationTest,SchedulerDemoSecurityTest,DynamicRouteAnalysisTest,DynamicDemoApiTest,Stage05fDynamicBenchmarkTest' '-Dscheduler.dynamic.benchmark=true' test
& $py -B -m unittest discover -s scheduler-offline
& $py -B scheduler-offline/generate_dynamic_demo_fixtures.py --check
git diff --check
```

## REQUIRES_APPROVAL｜06C-2 建議範圍

1. 人工核定五份設計與來源責任。先以離線 Java 契約實作來源證據、十一項向量、依賴與診斷結構。以既有 Fixture、版本化替身、固定時鐘覆蓋缺件、跨場次、撤銷重授、過期邊界、缺完整性及狀態衝突。
2. 實作僅供離線驗證的快照組裝與回查。測試來源依賴不匹配、兩輪版本清冊變更、對應內容被替換、晚到修正，以及舊快照的整組捨棄。先維持正式准入停用，交付結果以診斷為限。
3. 在實機及正式身分接線前，由 DBA 補齊 06B 正式唯讀核對，系統管理員核定可信來源、角色與稽核，各業務責任人核定估計、例外、日曆、動線、基準及鎖。部署、正式 Solver 與排程採用須另行放行。

本階段未連線 Oracle、執行 Migration 或啟用正式求解，停在人工審核。
