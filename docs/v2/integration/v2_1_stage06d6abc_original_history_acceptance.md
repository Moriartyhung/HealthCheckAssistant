# Stage 06D-6A～6C 舊庫整合驗收

驗收日期 2026-11-24（Asia/Taipei）。目標庫為 `Moriartyhung/HealthCheckAssistant`，基底為 `27f6b94723982bd0791a519408c3e8d4664cd17f`。Claude 來源為 `03590bd855b9f668c1e2de7c66a403af64abca94`。程式與測試依序移植 `f02d6ae`、`c7aefc6`、`05834ab`、`b41e954`，保留舊庫祖先、換行規則和腳本 mode。

## 驗收環境

Windows 11 amd64、JDK 17.0.12、Maven Wrapper 3.9.11、非 free-threaded CPython 3.14.0 amd64。Stage 05 原型由舊庫的 `daed618c771807c2d51896226f9ced43f5cca4b9` 唯讀匯出，依序套用既有 `stage03b-model.patch` 與 `stage03c-hooks.patch`。venv 的 15 個套件逐一核對鎖定檔，包含 OR-Tools 9.15.6755。鎖定檔 SHA-256 為 `e773974ec663dc57507eb05c7b67fa761c0f0c5ea48c2d83ce149b7249c6797e`。

Java 啟動前清除 DB、Oracle、Spring profile 及外部 Python 路徑環境變數。以下命令從儲存庫根目錄開始。

```powershell
$stage = 'backend/target/scheduler-stage05'
$py = (Resolve-Path "$stage/venv/Scripts/python.exe").Path
$prototype = (Resolve-Path "$stage/scheduler-prototype").Path
& $py -B -m pytest -q "$prototype/tests" -p no:cacheprovider
& $py -B backend/src/test/benchmark/test_stage03_model.py
& $py -B -m unittest discover -s scheduler-offline
Push-Location backend
try {
    .\mvnw.cmd -B "-Dscheduler.dynamic.python=$py" "-Dscheduler.strategy.python=$py" "-Dscheduler.cpsat.python=$py" "-Dscheduler.cpsat.prototype=$prototype" "-Dscheduler.test.python=$py" "-Dscheduler.dynamic.benchmark=true" test
} finally {
    Pop-Location
}
```

## 實際驗收

| 範圍 | PASS | FAIL | ERROR | SKIP |
| --- | ---: | ---: | ---: | ---: |
| 舊基底 Java 離線對照 | 1,106 | 0 | 0 | 92 |
| 合併增量後完整 Java | 1,316 | 0 | 0 | 1 |
| 固定原型 pytest | 481 | 0 | 0 | 0 |
| 03B 模型補丁 | 1 | 0 | 0 | 0 |
| 離線 Python unittest | 10 | 0 | 0 | 0 |
| Stage 05 動態情境 | 12 | 0 | 0 | 0 |

完整 Java 唯一跳過項為選用的 `SyntheticCpsatBenchmarkTest`。12 筆動態情境全部為 `CANDIDATE_READY / PASSED / NOT_PUBLISHED`，Solver 狀態分布為 6 項 `OPTIMAL`、6 項 `FEASIBLE`。原始結果保存在 `backend/target/stage05f-dynamic-benchmark/results.json`，Surefire XML 在 `backend/target/surefire-reports/`。

| Draft → 實際 Solver 驗證項目 | 結果 |
| --- | --- |
| `OracleDynamicProjectionTest.solvesOnlyTheProjectedSyntheticRequest` | 1／1 PASS |
| `OracleDemandSelectionIntegrationTest.schedulesExactlyThePendingSelectedOccurrence` | 2／2 PASS（GENERAL、ABDOMEN） |
| `OracleExecutionSnapshotServiceTest.feedsReadProjectionThroughExistingFullValidatorAndSolver` | 1／1 PASS |
| `OfflineOracleSnapshotIntegrationTest` | 33／33 PASS，0 SKIP |

Oracle 實機、人工瀏覽器、前端及真實 HTTP 展示腳本為 NOT RUN。06D-2、06B 與 5D-2 維持 `BLOCKED`。正式 Solver 與發布維持關閉，合成結果維持 `SYNTHETIC / NOT_PUBLISHED`。

靜態審查發現原始對帳元件在逐次選做決策為 `null` 時會拋出例外，未走預期的 `SELECTION_EVIDENCE_MISSING` 拒絕路徑。此次保留已核對的來源行為，該輸入仍待另案補上拒絕與回歸測試。

歷史驗收與設計細節見 [06D-6A](v2_1_stage06d6a_demand_selection_wiring.md)、[06D-6B](v2_1_stage06d6b_execution_demand_gate.md)、[06D-6C](v2_1_stage06d6c_stage05_draft_projection.md)及 [Claude Windows 回歸](v2_1_stage05_windows_regression_after_06d6c.md)。
