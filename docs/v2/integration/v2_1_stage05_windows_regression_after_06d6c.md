# Stage 05｜06D-6C 後的 Windows 動態回歸紀錄

- 狀態 `STAGE05_DYNAMIC_REGRESSION_PASSED_AFTER_06D6C`：Python 端、完整 Java（含 Python 屬性）與 Stage 05 的 12 個動態情境，在 Windows 上實際執行並全部通過。
- 日期 2026-11-24（Asia/Taipei）。分支 `feature/stage06-trusted-source-wiring`，驗收基準 Commit `35609014792be3bbc5cfe4e08c954daed9b108ed`，執行前後工作樹都乾淨。
- 範圍只限離線合成回歸。沒有連線 Oracle，沒有修改 Solver、演算法或鎖定版本。Stage 06D-2 與 06B 維持 `BLOCKED`；正式排程與發布維持關閉；所有結果為 `SYNTHETIC / NOT_PUBLISHED`。 [Stage 05 驗收](v2_1_stage05_dynamic_rescheduling_acceptance.md) · [06D-6C](v2_1_stage06d6c_stage05_draft_projection.md)

## 環境

| 項目 | 值 |
| --- | --- |
| 作業系統 | Windows 11（amd64） |
| Java | OpenJDK 17.0.20.1（Eclipse Temurin），Maven Wrapper 3.9.11 |
| Python | CPython 3.14.0（tags/v3.14.0:ebf955d，MSC v.1944 64 bit），非 free-threaded；與 Stage 05 原驗收紀錄相同 |
| OR-Tools | 9.15.6755 |
| Python 依賴 | 固定原型 `requirements-lock.txt` 的 15 個套件，以 `--no-deps --only-binary=:all:` 安裝到專案內 venv（`backend/target/scheduler-stage05/venv`，Git 忽略）；`pip freeze` 逐一比對，0 個不符 |
| 原型 | 舊 repository 的固定 Commit `daed618c771807c2d51896226f9ced43f5cca4b9`，以唯讀 `git archive` 匯出，再套用追蹤中的 `scheduler-offline/stage03b-model.patch`、`stage03c-hooks.patch` |

執行腳本位於 Git 忽略的 `backend/target/acceptance-tools/run-stage05-acceptance.ps1`；日誌、Surefire 報告與 `stage05f-results.json` 在 `backend/target/acceptance-stage05/`。腳本執行前清除 `DB_*`、`SPRING_DATASOURCE_*`、`SPRING_PROFILES_ACTIVE`、`PYTHONPATH`、`PYTHONHOME`。

## 結果

### Python 端（492／492）

| 測試 | 命令 | 通過 | 失敗 | 錯誤 | 跳過 | 原驗收 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| 固定原型 | `python -B -m pytest -q <prototype>/tests -p no:cacheprovider` | 481 | 0 | 0 | 0 | 481 |
| 03B 模型補丁 | `python -B backend/src/test/benchmark/test_stage03_model.py` | 1 | 0 | 0 | 0 | 1 |
| 離線策略及動態 | `python -B -m unittest discover -s scheduler-offline` | 10 | 0 | 0 | 0 | 10 |

### 完整 Java 回歸（含 Python 屬性與動態規模）

命令（`backend` 目錄）：`mvnw.cmd -B -Dscheduler.dynamic.python=<venv python> -Dscheduler.strategy.python=<venv python> -Dscheduler.cpsat.python=<venv python> -Dscheduler.cpsat.prototype=<prototype> -Dscheduler.test.python=<venv python> -Dscheduler.dynamic.benchmark=true test`

| 測試數 | 通過 | 失敗 | 錯誤 | 跳過 |
| ---: | ---: | ---: | ---: | ---: |
| 1,317（87 個類別） | 1,316 | 0 | 0 | 1 |

唯一跳過的是既有選用效能基準 `SyntheticCpsatBenchmarkTest`（06D-5B 也是跳過這一項）。與 06D-5B 的 1,269 通過相比多 47 項，正好是 06D-6A（24）、06D-6B（15）、06D-6C（8）新增的測試。未提供 Python 屬性時跳過的 92 項，本次全部執行並通過。

### Stage 05 的 12 個動態情境（`Stage05fDynamicBenchmarkTest`）

12／12 為 `CANDIDATE_READY / PASSED / NOT_PUBLISHED`。每格為 Solver 狀態與該策略的 Objective；CP-SAT 求解上限 5 秒、單 worker、seed 7。

| 人數 | 總等待 | Makespan | 最長等待 | 總逾時 |
| ---: | --- | --- | --- | --- |
| 5 | `OPTIMAL` 0 | `OPTIMAL` 1100 | `OPTIMAL` 0 | `OPTIMAL` 0 |
| 20 | `FEASIBLE` 1000 | `FEASIBLE` 1215 | `OPTIMAL` 100 | `OPTIMAL` 0 |
| 50 | `FEASIBLE` 10000 | `FEASIBLE` 1515 | `FEASIBLE` 400 | `FEASIBLE` 12220 |

Solver 狀態分布與 Stage 05 原驗收表完全相同；原表列出的 Objective 與主要指標（例如 5 人 Makespan 1100、20 人四種策略的 1000／160／1215 等、50 人總逾時 12220）也相同。`FEASIBLE` 只表示在 5 秒內找到可行解，未證明最優。耗時屬單一主機的合成樣本，不作為效能承諾。

### Draft → 實際 Solver 整合（逐案 PASS，不是跳過）

下列案例都經過 06D-6C 的正式投影元件 `OracleStage05DraftProjection`，把投影結果交給 Python CP-SAT 求解，再由 Java 獨立驗算硬約束：

| 測試 | 結果 |
| --- | --- |
| `OracleDynamicProjectionTest.solvesOnlyTheProjectedSyntheticRequest` | PASS |
| `OracleDemandSelectionIntegrationTest.schedulesExactlyThePendingSelectedOccurrence`（GENERAL、ABDOMEN） | 2／2 PASS |
| `OracleExecutionSnapshotServiceTest.feedsReadProjectionThroughExistingFullValidatorAndSolver` | PASS |
| `OfflineOracleSnapshotIntegrationTest`（含違反 HARD 規則的回覆被拒、缺有向動線仍被 Stage 05 拒絕、傳輸後撤權捨棄回覆、估計在傳輸中到期使回覆失效） | 33／33 PASS，0 跳過 |

其他需要 Solver 的類別同樣全部通過、0 跳過：`DynamicReplanIntegrationTest`（52）、`DynamicRouteAnalysisTest`（29）、`RealPythonCpsatIntegrationTest`（14）、`DynamicDemoApiTest`（23）、`SchedulerDemoCpsatTest`（4）、`OfflineStrategyIntegrationTest`（11）、`PythonSubprocessSolverAdapterTest`（16）、`OracleBaselineLockIntegrationTest`（28）、`OracleExecutionObservationIntegrationTest`（24）。

## 未執行與維持事項

- **NOT RUN**：05F 人工手冊的瀏覽器操作、真實 HTTP 展示腳本（`verify_dynamic_demo_live.py`、`test_demo_api_live.py`）與前端測試；這些不在本輪範圍。
- Oracle 實機（06D-2、06B、5D-2 七筆寫入、可還原隔離副本）維持阻塞，本輪沒有任何資料庫連線。
- 正式權威來源（清冊、逐次選做、規則展開、可出發條件、baseline／鎖、政策）仍未提供；06D-6A～6C 只有受信任 port 與合成測試替身。
