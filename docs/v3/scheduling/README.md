# V3 排程測試紀錄

[A2 移動時間與個別步速](A2-mobility.md) 比較四種檢查量、12 組動線和兩種步速設定。保留原批次與中度干擾後，只有同區 1 分、跨區 8 分可透過擴充站點達到四小時全員準時率 95%。其餘組合受長檢查行程限制。[互動比較表](A2-mobility.html) ｜ [各站名額](A2-mobility-slots.csv) ｜ [移動測試](A2-mobility-grid.csv) ｜ [容量測試](A2-mobility-capacity.csv)。

[A2 擴充至 700、750、800 項純檢查](A2-scale.md) 固定每 10 分鐘報到 10 人，預約時調整批次人選。配置 70、72、75 個名額後，各 10,000 場中度干擾複驗的四小時全員完成率為 96.27%、97.44%、96.55%。800 項仍未排除更少名額達標的可能。[43 站配置表](A2-scale-capacity.csv) ｜ [下載統計](A2-scale.csv)。

[A2 站點緩衝與動態重排](A2-robust.md) 比較固定排程、即時派站與不同容量分配。調整四站並保留總計 62 個名額後，合成中度干擾下 30,000 場的四小時全員完成率為 95.82%。[下載彙總結果](A2-robust.csv)。

[A2 現場干擾與緩衝時間](A2-disruptions.md) 沿用 62 個名額、每 10 分鐘預約 10 人，測試遲到、檢查超時、額外候梯與停站。四種干擾並存時，兩批合成模擬各 5,000 場均無法全員在四小時內完成。[逐分鐘完成率](A2-coverage.csv) 可查不同場次長度的結果。

[A2 分批報到與容量測試](A2-batches.md) 以 100 人、632 至 800 項**純檢查**為基準，另加 201 項服務，比較不同到場時間、站點容量及移動時間。[下載 27 組摘要](A2-batches.csv)。

[A2 百人高負載實測](A2-load.md) 已將下方 417 項的基準提高到 632、650 和 700 項，另測試全員抽血與 632 項純檢查。以下保留 A1 的驗證條件與結果。

**同一場次可以用到 43 個站、涵蓋 28 類。** 在這次合成測試中，10、30、50、100 人四組都做到。百人組有 417 項應做、100 項排除，最後一項剛好在第 240 分鐘結束。這組負載比舊版百人展示的 632 項輕，也沒有延誤餘裕。這些結果只說明模型可以處理完整目錄，現場接待量仍待驗證。

## 先區分三個問題

1. **展示選了哪些資料。** [V2.3 百人檔](../../../backend/src/main/resources/scheduler-demo-fixtures/integrated-scale-100.json) 只有 12 站、10 類、4 個位置。732 項中選入 632 項，每人 5 至 8 項，另有 100 項排除和 832 筆候選。原檔與展示流程維持原樣。
2. **超過 14 項為何會出錯。** 在基準版本 `330c16e`，單人 8、14 項可算下界，15、20 項會在 CP-SAT 開始搜尋前發生 `TypeError`。[路線列舉](../../../scheduler-offline/hc23/instance.py) 為避免指數成長，超過 14 項會回傳 `None`。[下界計算](../../../scheduler-offline/hc23/bounds.py) 現在對長套餐逐項計算可能進站路徑的最短與最長時間，容許每項獨立選擇前站，所得範圍較寬。CP-SAT 仍收到所有已選任務、候選、時段和順序約束。計算等待下界時也考慮候選工時的上限，避免把較長的服務時間誤算成等待。
3. **時段給得夠不夠。** 28 類各做一次，光是工時就有 621 分鐘。再加這次合成的 30 分鐘移動，單人至少要 651 分鐘。四小時場次確定無解，延長到 12 小時才用來驗證完整性。分套餐後可在四小時內覆蓋整份目錄。

## 本次實跑

所有輸入都是合成資料。使用 `hc-scheduler-offline/0.3`、V2.3 的 `MIN_MAKESPAN` 策略、OR-Tools 9.15.6755、單一工作執行緒、種子 1。四組四小時多人測試的求解預算各 10 秒，其餘各 3 秒。下列秒數為一次執行中求解器自報的耗時，未計 Java、載入、生成與傳輸。每次執行可能略有差異。

| 四小時場次 | 應做／排除 | 候選筆數 | 實際站數／類數 | 最後完成 | 求解耗時 |
| --- | --- | ---: | --- | ---: | ---: |
| 10 人 | 57／10 | 133 | 43／28 | 205 分 | 0.13 秒 |
| 30 人 | 137／30 | 293 | 43／28 | 205 分 | 0.29 秒 |
| 50 人 | 217／50 | 453 | 43／28 | 205 分 | 0.59 秒 |
| 100 人 | 417／100 | 853 | 43／28 | 240 分 | 2.17 秒 |

[套餐產生器](../../../scheduler-offline/catalog_cases_v3.py) 保留前 10 人的需求。前 4 人的部分同類檢查安排在同一時段，以檢驗平行站容量。例如果有 4 人同時做視力，每人都能選 161 至 164，求解器須將他們分到 4 個不同站。其餘 6 人分攤其他類別。第 11 人起每人有前後櫃檯和兩項短服務，從 14 個單站、工時至多 15 分鐘的類別輪流取用。這是刻意設計的覆蓋測試，未使用院方的套餐比例。

| 其他案例 | 驗收結果 |
| --- | --- |
| 43 個單站測試 | 逐次只開放指定站，43 個站碼都實際出現在結果中。這組僅檢查單站能力。 |
| 單人 8、14、15、20、28 項 | 12 小時場次分別在第 70、140、148、186、651 分鐘完成。28 項有 43 筆候選且實際選用 28 站。 |
| 4 人混合套餐 | 12 小時場次排入 34 項，排除 4 項，共涵蓋 28 類。最後完成時間為第 308 分鐘。 |
| 單人 28 項限四小時 | 回傳 `INFEASIBLE`，無安排。Java 檢查回覆與請求一致，未獨立重做無解證明。 |

共 54 組輸入。53 組本次都得到 `OPTIMAL`，目標值等於求解器回報的下界。另 1 組按預期無解。日後回歸接受通過雙重驗算的可行解，只有 `OPTIMAL` 才能報告為已證最優。

- [Python 檢查](../../../scheduler-offline/run_catalog_v3.py) 核對每個應做任務恰好出現一次、排除任務零次，並檢查指定站或全站覆蓋。輸入拒絕、`UNKNOWN`、驗算失敗都會中止，無法算作成功。
- [Java 重播](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/V3CatalogScheduleTest.java) 對每個有效解重新檢查時段、站點、容量、移動、先後次序與目標值。即使保留 Python 的通過標記，把第一項結束時間改成零也會被拒絕。

## 目錄對帳

[原始站表](../../v2/reference/checkpoint_utf8.txt)、[來源對照表](../../v2/phase-02c/01-source-manifest.md) 與 [Java 草稿](../../../backend/src/test/resources/v2/teacher-draft.json) 由 [目錄檢查程式](../../../scheduler-offline/hc23/catalog.py) 比對。下表列出 25 類檢查和 3 類服務。站碼各自獨立，同一列的候選擇一。工時是來源估計值。

| 類別 | 候選站碼 | 分鐘 | 來源區域 |
| --- | --- | ---: | --- |
| 櫃檯 | 11, 12, 13 | 5 | HC_10F |
| 骨密度 | 21, 22 | 10 | HC_10F |
| X光 | 31, 32 | 10 | HC_10F |
| 耳鼻喉科 | 41 | 10 | HC_10F |
| 眼科 | 51 | 10 | HC_10F |
| 牙科 | 61 | 10 | HC_10F |
| 聽力 | 42 | 10 | HC_10F |
| 體脂肪 | 71 | 10 | HC_10F |
| 婦產科 | 81 | 15 | HC_10F |
| 內外科 | 91 | 10 | HC_10F |
| 動脈硬化 | 111 | 10 | HC_10F |
| 乳超 | 121 | 15 | HC_10F |
| 甲超 | 131 | 10 | HC_10F |
| 後櫃檯 | 141, 142, 143 | 5 | HC_10F |
| 身高體重血壓 | 151, 152, 153, 154 | 8 | HC_10F |
| 視力 | 161, 162, 163, 164 | 10 | HC_10F |
| 抽血 | 171 | 5 | HC_10F |
| 肺功能 | 181 | 10 | HC_10F |
| 心電圖 | 191, 192 | 10 | HC_10F |
| 領早餐 | 201 | 3 | HC_10F |
| 腹部超音波 | 301, 302, 303 | 10 | HC_11F |
| 麻醉腸胃鏡 | 311 | 90 | HC_11F |
| CT | 401 | 10 | RADIOLOGY |
| 冠狀動脈CT | 402 | 60 | RADIOLOGY |
| MRI | 501 | 30 | RADIOLOGY |
| 心超 | 601 | 25 | HC_7F |
| 頸動脈超音波 | 701 | 30 | HC_8F |
| PET | 801 | 180 | 待確認 |

## 現有入口的限制

| 入口 | 人數 | 任務 | 候選 | 時段 | 大小上限 |
| --- | ---: | ---: | ---: | ---: | ---: |
| [Java 整合展示](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/demo/DemoScenarioCatalog.java) | 100 | 800 | 1,000 | 4 小時 | 1,200,000 bytes |
| [Python 動態契約](../../../scheduler-offline/dynamic_contract.py) | 100 | 800 | 2,000 | 4 小時 | 2,000,000 bytes |

Java 整合展示可列 43 站。若直接把前 10 人套餐複製 10 組，光計數就有 670 項、1,330 筆候選，會在展示入口超限。這個推算沒有驗證那組需求能否在四小時內完成，尤其 10 份 PET 已超出單站容量。不能直接刪候選以減少筆數。

本次使用[離線初排入口](../../../scheduler-offline/strategy_v23.py)，請求上限 2,000,000 bytes。百人請求為 766,075 bytes。Java 測試重播離線訊息，沒有把新資料裝進展示畫面，也沒有放寬上述任何限制。不同入口的訊息結構不同，接動態重排時要重新量測。

## 現場仍缺哪些資料

| 缺件 | 這次怎麼測 | 下一步 |
| --- | --- | --- |
| 精確位置、移動及候梯 | 來源有 5 個粗略區域，33 站都在 10F。PET 的實際位置仍為空，測試另設虛構區域 `SYN-PET`。僅在合成測試中設同區 0 秒、跨區 300 秒。 | 先量同層高頻路線，再量跨層雙向路線。分記步行、候梯、搭乘、時段及方向。既有 4 筆移動提示沒有完整起點與方向。 |
| 站點容量、開放時段、休息及共用設備 | 每站同時服務 1 人，每項占 1 單位，整場開放。 | 先以停站和縮短時段做模擬，之後用觀察或確認過的資料替換。 |
| 套餐組合、空腹、MRI 類型、順序與偏好 | 多項套餐只強制櫃檯最先、後櫃檯最後，未套用空腹政策及其他軟偏好。 | 以匿名套餐及站務規則核對必要順序、可略過項目和時間限制。 |
| 真實到達和工時分布 | 假設所有人從 10F 起步，使用來源固定工時。 | 先測錯峰到達、延誤和不同負載，再驗收已完成與進行中任務能否在重排時保留。 |

以上假設只存在測試資料，未寫回來源或任何執行中的場次。尚未測試 150／200 人、動態重排效能、手機、資料庫或雲端連線。

## 如何重跑

在 Git 根目錄開 PowerShell，準備 JDK 17、Git 和 uv。依[初始化說明](../../../START_HERE.md)準備 CPython 3.14.0 與固定版原型。這組測試不需啟動前後端或連資料庫。

```powershell
# 只在尚未準備求解環境時執行
& .\tools\Initialize-SyntheticScheduler.ps1
$py = (Resolve-Path .\backend\target\stage06-synthetic-runtime\venv\Scripts\python.exe).Path
$env:PYTHONUTF8 = '1'

Push-Location scheduler-offline
try {
    & $py -B -m unittest test_v3_catalog test_v3_bounds test_v3_cases test_strategy test_dynamic_limits
    if ($LASTEXITCODE -ne 0) { throw 'Python regression failed' }
    & $py -B test_dynamic_replan_v23.py
    if ($LASTEXITCODE -ne 0) { throw 'V2.3 replan regression failed' }
    & $py -B run_catalog_v3.py
    if ($LASTEXITCODE -ne 0) { throw 'Catalogue solver failed' }
} finally { Pop-Location }

Push-Location backend
try {
    .\mvnw.cmd test "-Dtest=V3CatalogScheduleTest,IntegratedCohortFixtureTest,SchedulerIndependentResultValidatorTest" "-Dscheduler.v3.catalog=target/v3-catalog.jsonl"
    if ($LASTEXITCODE -ne 0) { throw 'Java verification failed' }
} finally { Pop-Location }
```

本次 Python 跑了 22 項加 3 項既有重排測試，Java 38 項，均通過且無跳過。完整請求與回覆只產生於本機 `backend/target/v3-catalog.jsonl`。每次先成功跑完 Python 再重播。省略 `scheduler.v3.catalog` 會跳過 Java 新測試，不能算作驗收通過。
