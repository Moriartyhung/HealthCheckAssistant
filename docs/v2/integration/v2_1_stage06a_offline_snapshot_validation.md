# V2.1 Stage 06A-2｜Oracle 排程快照離線驗證

驗證日期為 2026-11-21（Asia/Taipei）。開始時工作目錄為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`，HEAD `417c31f`，工作樹乾淨。以 [Stage 05 動態契約](v2_1_stage05a_dynamic_rescheduling_contract.md)、[正式資料來源盤點](scheduler_v02_formal_source_gap_audit.md)、[Oracle DDL](../phase-02b/production/V2000_001_tables.sql) 與 [02F4C 結案紀錄](../phase-02f/24_phase02f4c_oracle_closeout.md) 為基準。

## 實作摘要

- Oracle Scheduling Reader 在唯讀交易結束後，對所有查詢結果重新核對 scope，涵蓋只有診斷、沒有資料列的結果。改動前的回歸測試重現查詢中撤權後仍回 `DATA_INCOMPLETE`，當時可從診斷判斷規則狀態。修正後回 `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`，拒絕回傳原診斷與資料。
- Stage 05 使用獨立的 `hc-scheduler-dynamic/0.1` 契約。Formal Snapshot Assembler 目前驗證的是 v0.2 合成初排。離線測試分別驗證兩個入口，並將 JDBC Mock 的 Reader 事實轉成一個明確的 Stage 05 合成動態案例，交給既有 Java／Python 流程求解及驗算。
- 排程 Reader 的既有查詢和測試帳號的 14 張表權限未涵蓋 `HC_EXECUTION`。Execution 以固定合成資料列測試欄位投影，測試程式提供合成基準、選做、規則展開與來源證據。這些資料都留在測試範圍。
- DDL 要求 `HC_EXAM_RULE` 的 `PRECEDENCE` 兩端為不同的 Exam，`HC_TRAVEL_TIME` 的 `EDGE` 兩端為不同位置。投影測試因此使用跨 Exam HARD 規則和兩個不同位置的雙向 EDGE，另以同 Exam 的兩次 Task 驗證 occurrence。正式同位置移動政策列為缺口。 [DDL 檢核約束](../phase-02b/production/V2000_003_checks.sql)

## Oracle 欄位投影矩陣

| 資料來源 | 測試與實際結果 |
| --- | --- |
| `HC_SESSION` | 以 JDBC `BigDecimal` 傳入大於 JavaScript 安全整數的 ID，Stage 05 保留原值為字串。Oracle 六位小數、帶 `+08:00` 的時間可表示精確整秒，時域保留 `Asia/Taipei` 及 180 秒 horizon。Reader 比對 `STATE_REV` 與場次／日曆／Ruleset 版本，測試另確認動態樣本的各分項版本。 |
| `HC_VISIT`、`HC_VISIT_EVENT` | Reader 保留報到時刻、`CHECKED_IN`、`ARRIVAL_SEQ`。動態契約投影使用不透明 alias、release、deadline、移動類型，以及獨立位置事件的觀測秒數。查核 wire 和 Reader 的摘要輸出皆無測試用內部識別碼。 |
| `HC_VISIT_EXAM` | 三筆大 ID 保留為字串，同一 Exam 的兩筆由 occurrence 1、2 區分。Oracle `Y/N` 明確轉布林，保留狀態、variant、最早開始及最晚結束。測試提供明確選做決策，完成與未選項目留在快照，只有已選且待做項目產生指派。 |
| `HC_EXECUTION` | 以固定 `COMPLETED` 資料列對應 Task 狀態、attempt 身分、Offering、實際開始 20 秒與結束 40 秒。保留預計結束為空；另由 Stage 05 拒絕案例驗證執行中缺預計結束。 |
| `HC_CP_WINDOW`、`HC_OFFER_WINDOW` | 相鄰容量區段在第 90 秒銜接，容量分別為 1 和 2。合成 ALLOW 減去 `[80,100)` BLOCK，Stage 05 保留兩段有效服務區間；Solver 指派與 Java 驗算均遵守封鎖邊界。 |
| `HC_TRAVEL_TIME` | Reader 查詢明確篩選 `EDGE`，兩個方向分別投影 7 秒和 13 秒。測試對精度不足的資料拒絕四捨五入，覆蓋含微秒的時間差及非整數服務秒值。 |
| `HC_RULESET`、`HC_EXAM_RULE` | Reader 保留 `VERSION_CODE` 與來源摘要並檢查核定狀態。將已展開的跨 Exam HARD 規則投影至兩筆已選 Task，保留 `END → START`、最短 10 秒及最長 120 秒。 |

## 缺件診斷矩陣

| 驗證情境 | 預期與實測 |
| --- | --- |
| 查無核定的個人檢查需求 | `DATA_INCOMPLETE / DEMAND_UNAPPROVED`，v0.2 Assembler 對查無及未核定的來源使用同一原因。Reader 的事實結果另標記 `DEMAND_AND_SELECTION_EVIDENCE_MISSING`。 |
| 選做項目缺決策，或已選但缺可信佐證 | 動態 request 缺 `selectionDecision` 回 `DATA_INCOMPLETE`。v0.2 已選但無法核對佐證，回 `DATA_INCOMPLETE / SELECTION_EVIDENCE_UNVERIFIED`。 |
| 位置觀測在效期末界過期 | v0.2 Assembler 回 `STALE_SNAPSHOT / SOURCE_EVIDENCE_INACTIVE`。Stage 05 的觀測來源在 40 秒到期時回 `STALE_SNAPSHOT`，在 Java 前置檢查即拒絕。 |
| 執行中檢查缺可信預計結束 | S08 回 `DATA_INCOMPLETE`。保留實際開始，未用服務時長補預計結束。 |
| 缺少必要的有向路徑 | v0.2 Assembler 回 `DATA_INCOMPLETE / TRAVEL_EDGE_MISSING`。動態測試移除正向邊並保留反向邊，回 `DATA_INCOMPLETE`。 |
| 容量時窗不完整 | v0.2 Assembler 對容量斷層回 `DATA_INCOMPLETE / CAPACITY_WINDOW_GAP`。動態測試缺一站容量窗，回 `DATA_INCOMPLETE`。 |
| 缺政策版本或政策未核定 | 缺政策來源佐證回 `DATA_INCOMPLETE`。缺 `revisionVector.policy` 破壞固定契約，回 `INPUT_INVALID`。S06 排隊政策未決回 `POLICY_UNRESOLVED`。 |
| 人工鎖集合無法證明完整 | 即使傳入空鎖集合，來源 `complete=false` 仍回 `DATA_INCOMPLETE`，在 Java 前置檢查即拒絕。 |
| 固定占用超出容量 | S04 固定占用衝突回 `FIXED_ASSIGNMENT_CONFLICT`，Java 核對衝突站點 `S1` 及區間 `[60,70)`。 |

所有動態拒絕案例皆無候選 run、無指派，且維持 `NOT_PUBLISHED`。動態 v0.1 的公開結果使用 outcome；矩陣保留各測試觸發原因，細部原因碼以現行 Reader 和 v0.2 Assembler 已提供者為準。完整且合法的合成投影取得 `CANDIDATE_READY / PASSED / NOT_PUBLISHED`。

## 授權、版本與隔離結果

| 測試 | 實際結果 |
| --- | --- |
| 缺授權、跨場次、跨受檢者範圍 | Reader 回 `ACCESS_DENIED`，缺授權時不進 JDBC。越界不回傳任何事實。正式 Assembler mode 在讀來源前即拒絕，合成核定證據無法授權正式 mode。Stage 05 拒絕 `dataClass=FORMAL`。 |
| 查詢中撤權 | 無論交易原本回事實或只回未核定診斷，均回 `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`，回應無事實。 |
| Ruleset 或日曆版本變更 | 舊 Ruleset row version、日曆 row version 或日曆 rev 分別回 `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`。 |
| 需求、觀測、鎖、政策改版 | 保持同一份請求與輸入 hash，求解後逐項更換可信版本向量的對應分量。四個案例都回 `STALE_SNAPSHOT` 且捨棄候選。v0.2 需求撤銷也回 `STALE_SNAPSHOT / DEMAND_VERSION_CHANGED`。 |
| 來源已撤銷或過期 | v0.2 對已撤銷來源或過期觀測回 `STALE_SNAPSHOT / SOURCE_EVIDENCE_INACTIVE`。此處是來源證據失效；授權撤銷走 `ACCESS_DENIED`。 |
| 環境與 SQL 隔離 | 以 Mock 驗證 profile／Schema 白名單、合成 SQL 限定測試 Schema，及 Reader 只執行 SELECT。既有 Demo 安全測試涵蓋角色、來源與 CSRF。沒有連線 Oracle、寫入、Migration 或使用真實病人資料。 |

## 實際執行與 Stage 05 回歸

| 測試 | 通過 | 失敗／錯誤 | 跳過 |
| --- | ---: | ---: | ---: |
| 撤權回歸的修正前重現 | 13 | 1／0 | 0 |
| 06A-2 Java 定向測試 | 85 | 0／0 | 0 |
| Java 完整離線回歸，含 Stage 05 動態規模 | 1,089 | 0／0 | 1 |
| Stage 05 Python 離線策略與動態測試 | 10 | 0／0 | 0 |
| Stage 05 前端選取回歸，3 個檔案 | 40 | 0／0 | 0 |

動態 Demo Fixture 的 `--check` 比對一致。定向 Java 測試包含在完整 Java 回歸中，表中各列為個別執行結果。跳過項目為舊版選用的 `SyntheticCpsatBenchmarkTest`，Stage 05 動態規模測試以 5／20／50 人各跑四種策略，12 個情境皆為 `CANDIDATE_READY / PASSED / NOT_PUBLISHED`。

在工作區根目錄執行以下 PowerShell 指令。依賴使用本機既有 Maven 快取與固定 Python。

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @(
    "-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py",
    "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto",
    "-Dscheduler.test.python=$stub"
)
& $mvn -o -f backend/pom.xml '-Dtest=OracleSchedulingReadRepositoryTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OracleDynamicProjectionTest,OracleSchedulingReadRepositoryTest,FormalSnapshotAssemblerTest,DynamicReplanIntegrationTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dscheduler.dynamic.benchmark=true' test
& $py -B -m unittest discover -s scheduler-offline
& $py -B scheduler-offline/generate_dynamic_demo_fixtures.py --check
npm.cmd --prefix frontend test -- src/pages/admin/V2SchedulerDynamicDemo.test.tsx src/pages/admin/V2SchedulerDemoPage.test.tsx src/api/v2SchedulerDynamicDemoApi.test.ts
```

## 尚未解決的問題與 Stage 06B 進入條件

1. 由 DBA 核對核准的正式部署版次、欄位與約束、來源覆蓋率、最小權限 Reader 帳號與 Schema 隔離。此步以核准的唯讀證據為準。
2. 由正式身分與業務責任人核定場次 scope、alias、需求及逐次選做、位置效期、執行中預計結束及撤銷來源。另確認正式 Execution／Execution Event 的讀取權限與一致性策略。
3. 定義可信的基準計畫及鎖／解鎖來源，證明空集合的完整性；核定容量發布、生效與占用衝突政策、規則展開、同位置或缺方向邊的動線處置，以及各分項版本的效期及撤銷。
4. 核准跨來源快照與版本回查契約及受控範圍。這次的映射限於具明確證據的測試案例，尚無生產用 Oracle 至動態 Solver 的通用組裝器，Stage 06B 需另行放行。
