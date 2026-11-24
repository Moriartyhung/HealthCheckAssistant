# V2.1 CP-SAT 合成效能基線

基準為 `8213c5c`，使用 `daed618c771807c2d51896226f9ced43f5cca4b9` 的 Python v0.2 原型。沿用 `build_model`、`build_objective`、`solve_bytes` 和 Python checker。測試 runner 加上首解 callback、模型計數與診斷欄位，並使用原型的時間、worker、seed 和 GCD 設定。Java 透過既有 `OfflineSolverFlow` 驗證輸入及結果。每輪只保存彙總，結果均為 `NOT_PUBLISHED`。 [第一階段審核紀錄](v2_1_synthetic_solver_review.md)

## 資料與量測方式

| 人數 | Checkpoint | 檢查及服務類別 | 任務數 |
| ---: | ---: | ---: | ---: |
| 5 | 8 | 6 | 20 |
| 10 | 14 | 10 | 40 |
| 20 | 22 | 15 | 80 |
| 30 | 30 | 20 | 120 |
| 50 | 43 | 28 | 200 |
| 100 | 43 | 28 | 400 |

所有專題參數均屬 `SYNTH-BENCH-R1` 合成測試，使用固定資料 seed `20261118`。43／28 只比照規模。站點、檢查名稱、人員 alias、容量、服務秒數、時窗、樓層連線、到場、規則與權重皆由產生器明確設定。每人 4 項必做任務及兩組 END→START 前置限制；相同類別有一或兩個可用站點。服務時間由 180、240、315、390、420、480 秒的合成設定提供。四個位置有完整有向移動表，同地 0，異地雙向各自定值。正常場次為四小時，各站容量 2，訪客在前段錯開到場。

| 情境 | 變因與納入範圍 |
| --- | --- |
| `normal` | 六種人數，各執行 5／10／30／60 秒四種求解上限。100 人為壓力測試。 |
| `clustered` | 沿用 20 人正常的服務、需求和站點，全部集中在 0／15／30 秒到場。 |
| `popular` | 20 人集中到場，均需同一項 420 秒的檢查，熱門站只有一個 offering、容量 1。其餘三項照輪替分散，形成單站積壓。 |
| `tight` | 沿用 20 人正常的到場與需求，每三個站點中的一個開放窗收緊為第 900–6300 秒。 |
| `historical` | 以原始 Java cohort 重現 20 人、40 項任務、兩站各容量 1 的案例。只替換求解上限，10 秒點符合上一階段的輸入。 |
| `infeasible` | 5 人各須占用唯一站點 420 秒，在容量 1、開放 840 秒的站上最多完成 2 人。每個 candidate 個別可行，整體由 CP-SAT 證明無解。 |

三個 20 人壓力變因及歷史對照均使用同一組四種上限，確證無解案例使用 5 秒上限。所有 envelope 都經 Java 與 Python 的 `SYNTHETIC / INITIAL_PENDING_ONLY` 檢查。各預算的 `inputHash` 隨求解參數變化，該案例的 `snapshotHash` 在比較點相同。

新案例使用 `MAKESPAN + 2 × END_BY`，合成時間目標為第 2700 秒。每 Visit 的第四項需求進入 END_BY，其實際路徑先後由模型決定。確證無解子集只有一項需求，使用該項。歷史對照保留原本第 180 秒目標與固定末站。

量測為單機順序執行，每點一次，OR-Tools 9.15.6755、Python 3.14.0、Java 17.0.12、Maven 3.9.11、`numWorkers=1`、Solver seed `1`。測試機為 Windows 11 10.0.26200 x64、Intel Core i7-12700H、20 個邏輯 CPU、約 15.63 GiB 可見實體記憶體。固定 seed 與輸入 hash 保證資料可重現。牆鐘預算中的 incumbent、bound 和 runtime 會隨排程與硬體負載變動。

`firstFeasibleSec` 為 CP-SAT callback 的首解經過時間，`solverWallSec` 包含求解器 presolve 和 search，`roundTripSec` 另含 Java 驗證及子程序傳輸。模型大小為 presolve 前的 CP-SAT proto 變數與約束數。已驗算的 `makespanSec` 為相對 epoch 的全體最晚結束秒數。Gap 使用 `abs(objective − bound) / max(1, abs(objective))`。無 incumbent 時依 v0.2 留空 objective／gap／makespan，UNKNOWN 的原始 CP-SAT bound 另記。具 incumbent 的 checker 失敗仍保留 Solver 診斷值及拒絕結果。

`nearSolverBudget` 只標記 FEASIBLE／UNKNOWN 且實測達上限 98% 的觀察，原樣保留 wire `terminationReason`。FEASIBLE 表示取得 incumbent，OPTIMAL 需證明，UNKNOWN 沒有可用解或無解證明。Java 子程序傳輸上限為求解上限另加 30 秒。

## 比較結果

2026-11-18 共完成 **41 點**，其中 32 點證明最優、8 點取得 FEASIBLE incumbent，另 1 點證明無解。39 點通過 Java 驗算。單次首解、求解、建模及往返時間見 [完整 JSON](v2_1_cpsat_benchmark_results.json)。

下表各列在 **5／10／30／60 秒**四點均證明 `OPTIMAL`。目標與 bound 相等，gap 均為 0，Java 驗算均為 `ACCEPTED`。

| 情境 | 人數 | Objective = bound | Makespan（秒） | Candidates | 模型變數 | 模型約束 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 正常 | 5 | 1635 | 1635 | 26 | 218 | 326 |
| 正常 | 10 | 2130 | 2130 | 56 | 443 | 709 |
| 正常 | 20 | 2145 | 2145 | 116 | 893 | 1479 |
| 正常 | 30 | 2400 | 2400 | 186 | 1297 | 1699 |
| 正常 | 50 | 3390 | 3390 | 313 | 2164 | 2833 |
| 集中到場 | 20 | 1770 | 1770 | 116 | 893 | 1479 |
| 熱門站 | 20 | 8610 | 8610 | 112 | 885 | 1407 |
| 緊時窗 | 20 | 2580 | 2580 | 116 | 893 | 1495 |

100 人的四個求解器狀態均為 `FEASIBLE`，模型有 **620 候選、2,000 路徑弧、4,321 變數、5,604 約束**。首解約 0.42 秒，各點用滿預算，bound 均維持 41955。30 秒點雖改善加權目標，makespan 從 10 秒點的 4485 增至 4755 秒，呈現完成時間與逾時項的取捨。

| 100 人上限 | Objective | Bound | Gap | Makespan（秒） | Java |
| ---: | ---: | ---: | ---: | ---: | --- |
| 5 秒 | 91965 | 41955 | 54.38% | — | 拒絕 `PYTHON_CHECK_FAILED` |
| 10 秒 | 89145 | 41955 | 52.94% | 4485 | ACCEPTED |
| 30 秒 | 61485 | 41955 | 31.76% | 4755 | ACCEPTED |
| 60 秒 | 50805 | 41955 | 17.42% | 4515 | ACCEPTED |

5 秒點的求解器回報目標為 91995，Python 從指派重算為 91965，相差 30 秒。以同一輸入和原型預設 `run_cp_sat` 再現。CP-SAT 回報 6133 ticks，按其回傳解向量及原模型目標係數重算為 6131 ticks，逐項 makespan 與 tardiness 變數也和指派吻合，差值為兩個 15 秒 ticks。這將問題定位到回報的目標與解向量之間，OR-Tools 內部成因待查。結果層記為 `CHECK_FAILED` 並丟棄指派。表中的 objective 和 gap 保留為診斷，Java 因 checker 失敗拒絕。後續先固定可重現向量，核對不同版本的求解器回傳與模型表達，維持目前拒絕守衛。

無解案例在約 0.002 秒取得 `INFEASIBLE / PROVEN_INFEASIBLE`，Java 回 `RESULT_NOT_ACCEPTED`。本輪矩陣沒有 UNKNOWN；既有 UNKNOWN 拒絕回歸另行驗證。

完整矩陣測試耗時約 287 秒。另重跑產生器 3 項、Python 歷史回歸 481 項，以及 Java 離線排程及需求回歸 415 項，均通過。SYNTH-02F4C-R1 以記憶體 SQLite 驗證 28 表摘要及 36 組 scope 查詢。正式 Oracle 實機測試不在本輪範圍。

## 重跑

在已準備 Java 17、Maven 3.9.11、CPython 3.14 與原型鎖定套件的環境，讓 `$py` 能匯入固定 commit 的 `scheduler-prototype/src`。原型匯出與依賴規格沿用第一次驗收。從 Git 根目錄可先檢查 generator，再在 `backend` 執行矩陣：

```powershell
& $py -B backend/src/test/benchmark/test_benchmark.py
Set-Location backend
mvn -o "-Dtest=SyntheticCpsatBenchmarkTest" "-Dscheduler.benchmark=full" "-Dscheduler.cpsat.python=$py" test
```

可用 `-Dscheduler.benchmark=smoke` 執行 5 人正常及確證無解。預設輸出 `backend/target/synthetic-cpsat-benchmark.jsonl`，也可用 `-Dscheduler.benchmark.output=target/stage2-full.jsonl` 指定。程式以 stdout 傳遞求解結果與獨立的 benchmark 計數，Java 傳給既有驗算器的內容仍為原 v0.2 result。若單獨產生一份輸入，可由 Git 根目錄組成一筆請求：

```powershell
$template = Get-Content -Raw shared-contract-fixtures/hc-scheduler-0.2/F01/normal.json | ConvertFrom-Json
@{ action = 'generate'; template = $template; scenario = 'normal'; visits = 50; budgetSec = 30 } |
    ConvertTo-Json -Depth 100 -Compress |
    & $py -B backend/src/test/benchmark/benchmark.py
```

要將預設 JSON Lines 輸出整理成單一 JSON，可在 `backend` 執行：

```powershell
$rows = @(Get-Content target/synthetic-cpsat-benchmark.jsonl | ConvertFrom-Json)
@{ environment = $rows[0]; runs = @($rows | Select-Object -Skip 1) } |
    ConvertTo-Json -Depth 20 | Set-Content target/synthetic-cpsat-benchmark.json -Encoding utf8
```

## 歷史 20 人瓶頸

本輪四點皆在預算結束前得到 `FEASIBLE`，Java 驗算通過，makespan 均為 2175 秒。10 秒點 gap 為 **36.29%**，上一輪同一輸入為 **36.01%**。延長至 60 秒改善 incumbent，10 秒之後 bound 仍停在 29805。

| 上限 | Objective | Bound | Gap |
| ---: | ---: | ---: | ---: |
| 5 秒 | 49725 | 29775 | 40.12% |
| 10 秒 | 46785 | 29805 | 36.29% |
| 30 秒 | 46155 | 29805 | 35.42% |
| 60 秒 | 45945 | 29805 | 35.13% |

- **候選站與有向移動。** 歷史每項任務只有一個候選與一個位置，容量競爭仍存在。兩任務的每個 Visit 原始 circuit 有 6 個弧，20 人合計 120，實際相鄰的有向時間不等式有 40 條。歷史瓶頸與候選爆炸無關。新矩陣隨每 Visit 任務增加，路徑弧數按 `k(k+1)` 增長，跨位置對須再乘兩端可能位置數。43 站情境的同類替代站位於同地，跨樓層發生在不同檢查之間。較小規模也包含跨位置候選。
- **時間域與前置。** 原模型初始化 start/end 為整個 `[0,H]`，透過候選 presence 施加界線。歷史 3600 秒與 15 秒 GCD 形成 241 個初始時間刻度；新案例四小時有 961 個。歷史每 Visit 的第二項須等第一項完成後至少 90 秒，強於兩方向 45／75 秒的相鄰移動下限。起點、精確有向路徑及全域容量依然有效。
- **容量、對稱性與 bound。** 歷史兩站各接 20 項 105 秒任務，容量 1，單站工作量下界 2100 秒。每個 Visit 的最早完成下界為 `release + 300`；20 個 staggered release 為 `0…1140`、END_BY 目標 180，忽略容量互等可得逾時和下界 `13800`。合成加權目標的粗下界為 `2100 + 2 × 13800 = 29700`，接近第一輪實測 bound `29805`。這個差距說明單人就緒與總負荷下界對跨 Visit 搶站造成的額外等待刻畫有限。相同服務時間與兩股互換路徑產生許多相似站序，但 release 各異，直接視為完全對稱會排除有效解。
- **模型重複與參數。** 每項任務同時有總 interval、候選 optional interval、presence、duration 及 location literal。有唯一候選時可研究代入常數，對已證明不可達的反向弧亦可做等價簡化。基線保留 NoOverlap 冗餘傳播與 Cumulative，並以單 worker／固定 seed 比較。

10 秒上限下，正常與集中到場同為 893 變數、1479 約束，搜尋卻從 9432 個 branches、約 0.19 秒增為 54710 個 branches、約 1.56 秒。歷史案例只有 341 變數、443 約束，仍在約 0.01 秒找到首解後搜尋 140786 個 branches 且未證明最優。這組對照將下一輪的優先順序指向容量競爭的傳播、目標下界及分支策略。

下一輪先以小型回歸固定模型語意，分別量測候選時間域收緊、可證明不可行的弧裁剪、唯一候選常數化、容量工作量界與合法初始解 hint。另以相同資料政策比較停機預算和 worker 數，各變因獨立量測。對多站候選的對稱破除須逐項證明站點在容量、時窗、位置、服務、來源和優先政策上可交換。維持獨立 checker 及全部必要限制。 [下一階段目標及空腹設計](v2_1_objective_and_fasting_design.md)
