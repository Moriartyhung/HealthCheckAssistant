# A2｜100 人、43 站、28 類的四小時排程

**分散需求的 632、650、700 項都排得完。** 本次取得的排程分別在第 238、240、240 分鐘結束，全部實際使用 43 站並涵蓋 28 類。三組都是經 Python 與 Java 驗算的可行解。求解器尚未證明它們是最短時間，也沒有測出最大接待量。

### 「632 項」有兩種算法

[舊版百人檔](../../../backend/src/main/resources/scheduler-demo-fixtures/integrated-scale-100.json) 的 632 項全是檢查，沒有報到及結帳。V3 的 28 類包含 25 類檢查和 3 類服務。為了讓每一組都用到全部類別，固定加入 100 次報到、100 次結帳及 1 次領早餐，共 201 項服務。每人另有 1 項排除，均不計入應做項目。

| 百人情境 | 應做總數 | 純檢查 | 其中抽血 | 候選數 | 四小時結果 |
| --- | ---: | ---: | ---: | ---: | --- |
| 分散需求 | 632 | 431 | 27 | 1,549 | 238 分鐘，剩 2 分鐘 |
| 同一批人加項 | 650 | 449 | 28 | 1,589 | 240 分鐘 |
| 同一批人再加項 | 700 | 499 | 31 | 1,702 | 240 分鐘 |
| 純檢查達 632 項 | 833 | 632 | 39 | 1,985 | 已證明無解 |
| 632 項改為全員抽血 | 632 | 431 | 100 | 1,459 | 已證明無解 |

前四組使用相同的 100 人，增加負載時保留每個人原有的項目。第五組獨立重配 632 項，保留全員抽血的條件。沒有把舊版的容量和檢查代碼直接搬過來，例如舊版身高體重與血壓在新目錄是同一類，尿液也沒有獨立對應站。

### 兩個無解案例的原因

- **全員抽血**只有 171 一站，容量為 1，每人 5 分鐘就需要 500 站分鐘。加上最先報到和最後結帳各 5 分鐘，場次至少 510 分鐘。進一步把求解時間拉長也無法消除單站容量瓶頸。
- **833 項**的各人最短路線合計 8,802 人分鐘，包含工時、移動與每人兩端各一次櫃檯服務。3 個報到櫃檯每 5 分鐘最多完成 3 人，100 人最早報到完成時間的總和為 `5 × (3 × (1 + … + 33) + 34) = 8,585` 人分鐘。扣除已計入的 500 人分鐘，需再加 8,085 人分鐘。從場次終點倒推，3 個結帳櫃檯也需要同樣餘量。場次長度至少為 `(8,802 + 2 × 8,085) ÷ 100 = 249.72` 分鐘，向上取整到秒為 **249 分 44 秒**。這是該組合的必要時間下限，延長到此長度是否有解仍待驗證。

[下界計算](../../../scheduler-offline/hc23/bounds.py) 僅在每位受檢者都有強制首末順序、同一組等工時平行櫃檯、容量固定等條件成立時採用這個推論。兩個無解案例皆由 CP-SAT 回傳 `INFEASIBLE` 且安排為空，Java 核對的是請求和狀態的一致性。

### 現場應注意的等待時間

這次設定 100 人在第 0 分鐘全部抵達，每個報到櫃檯一次辦一位。三組可行解都在第 165 分鐘才輪到最後一位開始報到，**61 人報到前等待超過 60 分鐘**。若維持這個容量，第一小時連同第 60 分鐘最多只有 39 人能開始報到。

| 應做總數 | 平均報到前等待 | 平均報到後等待 | 站點總服務時間 | 總移動時間 |
| ---: | ---: | ---: | ---: | ---: |
| 632 | 80.85 分 | 10.79 分 | 5,723 人分鐘 | 635 人分鐘 |
| 650 | 80.85 分 | 9.51 分 | 5,890 人分鐘 | 660 人分鐘 |
| 700 | 80.85 分 | 6.24 分 | 6,424 人分鐘 | 750 人分鐘 |

等待採相鄰項目的空檔扣除移動後加總。目標只優化最後完成時間，沒有優化平均等待或公平性。各組找到的順序不同，不能從上表推論加項能縮短等待。後續值得先比較分批報到，再加入候梯與服務延誤。

### 這次如何測

1. [產生套餐](../../../scheduler-offline/load_cases_v3.py)使用固定種子 1。首組每人 5、6、7、8 項的人數依序為 32、25、22、21，和舊展示相同。先覆蓋全部類別，其他需求按每個平行站分攤的預估工時配置，每人不重複同一類。PET 固定 1 人。這是合成壓力測試，並未取得實際套餐比例。
2. [站碼、來源與缺件](README.md)沿用 A1。各站全程開放且容量 1，同區 0 秒、跨區 300 秒，PET 暫用虛構區域。多人套餐只有首末櫃檯的硬順序，未採用空腹、休息、延誤或實測動線。每個應做項目都保留完整候選，沒有預約鎖定、指定中間順序或刪除候選。
3. [初排提示](../../../scheduler-offline/load_hint_v3.py)先安排報到次序，在目前可用的站點時段內列舉個人中間路線，再按抵達時間安排結帳。若時間不足，嘗試重排部分會競爭相同站點的人。通過檢查才把提示送給原有求解器。提示不固定任何開始時間或站點。
4. [離線執行](../../../scheduler-offline/run_load_v3.py)沿用 `hc-scheduler-offline/0.3`、OR-Tools 9.15.6755、`MIN_MAKESPAN`、單一工作執行緒和種子 1。每次求解預算為 20 秒，提示準備另計。三組的提示已能排入四小時，CP-SAT 在預算內取得相同完工時間。若狀態為 `UNKNOWN`，不能當成無解。
5. [Java 驗算](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/V3LoadScheduleTest.java)重播完整請求與回覆，檢查每人任務、先後、站點、時間、容量、移動與目標值。三份排程共 1,982 項各排一次，300 項排除均未排入。

| 應做總數 | 提示及前處理 | 求解器自報 | Python 整段 | 完工下界 | 本次解與下界差距 |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 632 | 0.72 秒 | 20.02 秒 | 23.68 秒 | 226 分 | 5.04% |
| 650 | 0.84 秒 | 20.02 秒 | 23.11 秒 | 228 分 | 5.00% |
| 700 | 19.93 秒 | 20.02 秒 | 42.91 秒 | 234 分 | 2.50% |

單次實測，Python 整段包含讀取已生成的請求、建模、初排提示、求解及檢查，不含資料生成、Java 重播或網路。執行秒數及解的順序可能因設備與負載而異。

**展示版限制仍在。** 五組原始請求約 1.17 至 1.53 MB，各含 115,610 至 152,542 個 JSON token。這次只為大型合成測試啟用 180,000 token 的 Java 輸入設定。一般輸入與所有回覆仍限 100,000 token，2,000,000 bytes 上限也未變。每組均超出舊展示的 1,000 筆候選上限。尚未接入展示畫面、資料庫或動態重排。

### 重跑與查看逐筆排程

在 Git 根目錄依 [A1 環境說明](README.md#如何重跑)準備 JDK 17、Git、uv 和固定版本的 Python。從 PowerShell 執行以下指令。

```powershell
$py = (Resolve-Path .\backend\target\stage06-synthetic-runtime\venv\Scripts\python.exe).Path
$env:PYTHONUTF8 = '1'
Push-Location scheduler-offline
try {
    & $py -B -m unittest test_v3_catalog test_v3_bounds test_v3_cases test_v3_desk_bounds test_v3_load test_strategy test_dynamic_limits
    if ($LASTEXITCODE -ne 0) { throw 'Python regression failed' }
    & $py -B test_dynamic_replan_v23.py
    if ($LASTEXITCODE -ne 0) { throw 'Replan regression failed' }
    & $py -B run_catalog_v3.py
    if ($LASTEXITCODE -ne 0) { throw 'A1 replay generation failed' }
    & $py -B run_load_v3.py
    if ($LASTEXITCODE -ne 0) { throw 'A2 replay generation failed' }
} finally { Pop-Location }

Push-Location backend
try {
    .\mvnw.cmd test "-Dtest=V3LoadScheduleTest,V3CatalogScheduleTest,IntegratedCohortFixtureTest,SchedulerIndependentResultValidatorTest,SharedFixtureContractTest,SchedulerBoundaryTest,OfflineEvidenceSnapshotValidatorTest,OfflineSchedulerContractFlowTest,OfflineSolverFlowTest,DynamicContractLimitsTest" "-Dscheduler.v3.load=target/v3-load.jsonl" "-Dscheduler.v3.catalog=target/v3-catalog.jsonl"
    if ($LASTEXITCODE -ne 0) { throw 'Java verification failed' }
} finally { Pop-Location }

& $py -B scheduler-offline/export_load_v3.py
```

本次 34 項 Python 和 221 項 Java 測試通過，沒有跳過。請求和回覆留在本機 `backend/target/v3-load.jsonl`。匯出後同一目錄有 `v3-balanced-632.csv`、`v3-balanced-650.csv` 和 `v3-balanced-700.csv`。時間從場次開始算起，依模擬受檢者編號、順序排列，可按站碼篩選。
