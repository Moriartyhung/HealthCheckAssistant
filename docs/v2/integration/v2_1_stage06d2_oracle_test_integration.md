# Stage 06D-2｜Oracle 測試環境唯讀整合驗證

**`STAGE_06D2_BLOCKED`**。2026-11-22（Asia/Taipei）。本次未確認同時具備本輪核准的測試環境存取權，以及已注入的專用 Reader 連線設定，因此未發起 Oracle 連線或執行 SQL。以下區分本輪離線證據、歷史測試庫紀錄與待執行的實機查核。

## Git、環境與授權

| 項目 | 本次結果 |
| --- | --- |
| Git 基準 | 工作目錄 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`。起始 HEAD 為 `cfed48f9e8d952967dd195199c66f9516a695bb1`，祖先檢查 exit 0，工作樹乾淨。 |
| 前階段 | `STAGE_06D1_OFFLINE_VALIDATED`，正式 `HEALTH_CHECK` 保持 `STAGE_06B_BLOCKED`。 |
| 測試目標 | 既有設定要求 `scheduler-oracle-test`、`HEALTH_CHECK_TEST`、`HC_SCHED_TEST_RO`，以獨立 Oracle Thin JDBC DataSource 連線。靜態檢查驗證目標名稱與 profile，實際登入身分及 service 未查證。 |
| 連線與核准 | 僅枚舉程序內 `SCHEDULER_ORACLE_*` 環境變數名稱，結果無符合項目；未確認本次核准的連線、帳號與範圍。未搜尋憑證或改用其他帳號。 |
| 資料與權限 | 文檔指向固定合成批次 `SYNTH-02F4C-R1`，歷史測試帳號只獲 14 表逐表 `READ`。本次未確認測試庫仍只有該合成資料，也未新增權限、修改資料或執行 Migration。 |
| 實際連線結果 | 未發起連線。Oracle 實機通過／失敗／跳過均無執行紀錄，與 Java 離線回歸的跳過項目分開統計。 |

依據：[Stage 06D-1 報告](v2_1_stage06d1_offline_snapshot_integration.md) · [Stage 06B 報告](v2_1_stage06b_oracle_readonly_verification.md) · [既有 JDBC 驗收說明](../phase-02b/health-check-test/synthetic-scheduling/java-acceptance.md) · [02F4C 歷史結案](../phase-02f/24_phase02f4c_oracle_closeout.md)

## Schema、欄位與 JDBC 投影矩陣

靜態比對 Reader SQL、測試 DDL 和逐表 READ 腳本。Reader 引用的 **14 表**均存在於測試 DDL 的 22 張 V2 表中，且與 14 個測試授權名稱完全相符。固定合成清冊涵蓋 28 表（含 V1 相依表）和三種讀取範圍。此比對僅驗證版本庫內的定義；Oracle 的實際欄位、型別、資料及授權都待查證。 [測試 DDL](../phase-02b/health-check-test/V2000_001_tables.sql) · [授權清單](../phase-02b/health-check-test/scheduler-readiness/03_grant_reader.sql) · [固定批次清冊](../phase-02b/health-check-test/synthetic-scheduling/expected.json)

| Reader 範圍 | 本次可重播的欄位核對 | 本次仍待實機查證 |
| --- | --- | --- |
| `HC_SESSION`、`HC_RULESET`、`HC_CAL_REV` | JDBC Mock 核對場次、時區、起訖、`STATE_REV`、場次／Ruleset／日曆版及其父子關聯。 | JDBC 實際型別與精度，已啟用日曆的 `PUBLISHED`、Ruleset 的 `APPROVED` 及資料關聯。 |
| `HC_VISIT`、`HC_VISIT_EXAM`、`HC_VISIT_EVENT` | 以超過 JavaScript 安全整數範圍的合成 ID 驗證字串精度；核對同 Exam occurrence、到場時間、位置與 alias。 | 實際 NUMBER 轉換及 Oracle 時間 offset，並確認 scope 內合成資料與現存清冊相符。 |
| `HC_CHECKPOINT`、`HC_LOCATION`、`HC_EXAM_DEF`、`HC_OFFERING` | 既有 SQL 範圍和 Mock 核對規則集、站點位置、Offering、時長及資源需求。 | 欄位、NULL、資源需求與測試場次使用的目錄可讀性。 |
| `HC_CP_WINDOW`、`HC_OFFER_WINDOW` | 合成投影核對相鄰容量區段與 `[start,end)`，及 ALLOW 減去 BLOCK 的服務區間；拒絕需四捨五入的秒數。 | 使用實際時間欄位驗證時區、邊界、秒數與日曆範圍。 |
| `HC_TRAVEL_TIME`、`HC_EXAM_RULE` | Reader 查詢只選 `EDGE`；Mock 驗證兩方向不同秒數及同場次 HARD 規則錨點。 | 實際方向、欄位值與圖覆蓋；歷史清冊只支持當時的批次狀態。 |
| 唯讀交易及隔離 | 靜態確認 `setEnforceReadOnly(true)`／`REQUIRES_NEW` 與 Schema 白名單。測試設定、SQL 限定詞及正式預設拒絕由離線回歸涵蓋。 | 角色與有效授權、Oracle 唯讀交易和資料庫層隔離仍待重驗。 |

02F4C 歷史資料記錄空庫的 14 表／12 個投影、非空庫三種 scope 合計 36 個投影，以及同交易一致視圖與正式 Schema 零列探測遭拒。本次未重做隔離探測，沒有執行指向 `HEALTH_CHECK` 的 SQL。既有 `OracleSchedulingLiveIT` 使用空庫假設；保留批次的環境應依已核准的非空庫唯讀路徑評估。`OracleSchedulingPopulatedIT` 的既有隔離子步驟包含對正式 owner 的零列探測，不能直接視為符合本階段的執行範圍。若後續取得核准，先以測試 Reader 的有效授權及 DBA 提供的授權證據驗證隔離，任何跨 Schema 探測均須另有明確範圍。

## 來源證據與快照診斷

| 案例 | 離線結果及本次限制 |
| --- | --- |
| 完整合成投影 | Stage 06D-1 端對端回歸仍使用 JDBC Mock。來源 manifest、stage wire、實際合成傳輸與回執的三個 Hash 相符，結果為 `SYNTHETIC`／`NOT_PUBLISHED`。實機 JDBC 結果尚未接入。 |
| 缺件與未核定 | 缺來源或完整性回 `DATA_INCOMPLETE`；排隊政策未決回 `POLICY_UNRESOLVED`。實機讀到部分事實後，仍需各來源獨立提供證據。 |
| 改版、過期及撤銷 | Reader 版次不符，以及來源改版、撤銷或執行估計到期的離線案例均拒絕舊快照。正式前後回查、同一次 Oracle 讀視圖與跨系統水位尚待驗證。 |
| 授權與硬約束 | 無授權、跨場次及中途撤權回 `ACCESS_DENIED`；固定占用超量回 `FIXED_ASSIGNMENT_CONFLICT`，缺有向邊拒絕，違反 HARD lag 的回覆由 Java 驗算拒絕。正式入口仍拒絕。 |

Reader 的 14 表不涵蓋 Execution／Execution Event，舊批次的 JDBC 事實也不足以證明 Stage 05 所需的需求與選做核定、預計結束、觀測效期、正式政策、基準計畫和人工鎖。實機若缺這些證據，應保留缺件診斷。固定合成 fixture 只可用於自己的離線測試，不能作為 JDBC 回傳缺件的替代來源。 [06C-2 證據驗證](v2_1_stage06c2_evidence_revision_validation.md) · [06D-1 端對端測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OfflineOracleSnapshotIntegrationTest.java)

## 本次實際測試與命令

| 驗證 | 通過 | 失敗／錯誤 | 跳過／未執行 |
| --- | ---: | ---: | --- |
| Oracle Reader 與實機快照 | 0 | 0／0 | 未執行，受授權及連線前置條件阻擋 |
| Java 完整離線回歸，含 JDBC Mock、缺件及 Stage 05 動態 | 1,163 | 0／0 | 1 |
| Python Solver／Validator 離線測試 | 10 | 0／0 | 0 |
| Python 固定原型 | 481 | 0／0 | 0 |
| 動態 Fixture generator `--check` | 1 | 0／0 | 0 |

Stage 05 的 5／20／50 人、四種策略共 12 情境，結果為 `CANDIDATE_READY / PASSED / NOT_PUBLISHED（12／12）`。表內 Java 回歸包含 14 項 Reader Mock、3 項 JDBC 投影、48 項來源證據、23 項端對端及 52 項 Stage 05 動態契約測試，不等同 Oracle 實機。唯一跳過的 Java 測試為舊版選用效能基準；本次未啟用任何 Oracle 實機 IT 或執行會修改資料的並行觀察命令。

```powershell
git branch --show-current
git rev-parse HEAD
git merge-base --is-ancestor cfed48f9e8d952967dd195199c66f9516a695bb1 HEAD
git --no-optional-locks status --porcelain
Get-ChildItem Env: | Where-Object Name -Like 'SCHEDULER_ORACLE_*' | Select-Object -ExpandProperty Name
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
& $py -B -m unittest discover -s scheduler-offline
& $py -B -m pytest -q backend/target/stage03c/scheduler-prototype/tests -p no:cacheprovider
& $py -B scheduler-offline/generate_dynamic_demo_fixtures.py --check
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @("-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py", "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto", "-Dscheduler.test.python=$stub")
& $mvn -o -f backend/pom.xml @javaArgs '-Dscheduler.dynamic.benchmark=true' test
git diff --check
```

## 未解決問題與 Stage 06E 進入條件

1. 確認本輪核准的測試 service、`scheduler-oracle-test`、Schema 和 Reader 身分，透過既有安全配置提供連線。由資料責任人另行證明現存資料僅有合成批次。
2. 在核准的測試環境以唯讀方式重驗欄位、14 表的有效讀權與隔離、時間／ID／版本投影和同一交易的讀取結果。實機事實只能在具各自可信證據的範圍接上 06D-1；其餘回缺件並停止。
3. 正式環境維持 `STAGE_06B_BLOCKED`。正式 Reader、各來源的核定、逐項完整性和共同讀視圖仍待權責人確認。進入 06E 的範圍及驗收條件須由人工審核另行核准。

本次只新增本報告。未連線 Oracle、修改 Schema 或資料、調整權限、啟用正式 Solver 或發布排程。
