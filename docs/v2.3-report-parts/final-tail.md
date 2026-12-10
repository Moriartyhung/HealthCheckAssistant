## 5. 回歸與驗收

| 項目 | 雲端工作區（2 vCPU，Linux） | 使用者 Windows（8 邏輯核心） |
|---|---|---|
| 後端全部 `mvn test` | 1,568 項，0 失敗，49 略過（含真實求解器，`-Dscheduler.dynamic.python`） | 1,496 項，0 失敗，115 略過（不帶求解器參數，需求解器的測試依設計略過）；耗時 1 分 44 秒 |
| 後端真實求解器整合測試 | 包含在上列 | 155 項，0 失敗，0 略過：V22InitialComparisonTest、IntegratedDemo* 、IntegratedMobileApiTest、DynamicDemoApiTest、DynamicReplanIntegrationTest、DynamicRouteAnalysisTest、V23*、SchedulerEngineTest；耗時 11 分 35 秒 |
| 產品路徑排程驗收 | 10／30／50／100（一次），見 `docs/v2.3-scheduler-experiments/acceptance-v23/` | V2.3 與 V2.2 各 10／30／50 人一次＋100 人三次，全部 Java 驗算通過（§3） |
| 動態執行排程 Java 重驗 | `V23RealizedScheduleVerificationTest`：`dynamic.jsonl` 全部 163 筆通過 | — |
| Web | `tsc -b` 通過；Vitest 42 檔、374 項通過、2 項依設計略過 | `tsc -b`、Vitest（372 項通過）、`vite build` 通過（在加入最後 2 項測試之前的版本執行） |
| Patient App | — | `testDebugUnitTest` 62 項全部通過；`assembleDebug` 成功（11.6 MB） |
| Staff App | — | `testDebugUnitTest` 67 項全部通過；`assembleDebug` 成功（35.9 MB） |

注意：

- 第一次執行 Android 單元測試時用了 Android Studio 內附的 JDK 25，Gradle 8.14 無法執行。改用專案建置腳本選的 JDK 17 後全部通過。
- 第一次也把專案對應到虛擬磁碟（`subst`），契約測試讀不到 `..\..\shared-contract-fixtures`，有 11 項找不到檔案。改用原路徑後全部通過。

這兩項是測試環境設定，不是程式問題。

## 6. 三端整合驗收

環境：使用者 Windows。後端與 Web 以 `-Cohort 100 -WithWeb -OneClick -Engine V23` 啟動，Android 模擬器（Pixel 3 XL）安裝兩個新建置的 APK。各端的操作方式：

- 管理端 Web：在 Claude 桌面 App 內建瀏覽器操作。
- 兩個 App：用 adb 輸入與讀取畫面。

| 流程 | 結果 |
|---|---|
| 三角色一鍵登入 | 通過：管理端 Web、Staff App、Patient App 與受檢者 Web。 |
| 初始排程產生、策略比較 | 通過：四張策略卡片都顯示「排程引擎：V2.3」、Java 驗算通過、以基準為起點。當場數字：場次完工 116.3 分、總逾時 0 人，並證明最佳。模擬器、Vite、瀏覽器同時執行，所以比 §3 的 113.75～114.0 分略差。 |
| 選案套用 | 通過：套用「最小化整批完成時間」，管理端顯示「健檢排程進行中」，以及「動態重排：檢查完成時間與排程相差 2 分鐘以上才重新排程」。 |
| 三端同步 | 通過：P001 的 Patient App 與受檢者 Web 顯示相同的下一站（S001 抽血 00:00–07:00）與相同的七項時間。 |
| 檢查開始、完成 | 通過：Staff App 只能對「下一項在本站且已輸入代碼」的受檢者開始檢查；開始後可完成。 |
| 準時完成維持排程 | 通過：P001、P011 準時完成，管理端顯示「已有 2 次完成與排程相符，維持原排程」，沒有重排、排程版本不變。 |
| 偏離時自動重排 | 通過：P011 完成後時鐘前進到 13:45，P003（排程 10:45 結束）完成時偏離 3 分鐘，觸發重排，14.6 秒內完成並經 Java 驗算。重排期間 Staff App 顯示「正在調整排程，暫停開始／完成」。重排後 P001 的尿液由 07:45 移到 20:00，App 與 Web 一致。 |
| 進行中的檢查受保護 | 通過：重排時 P002 的身高體重正在檢查，新排程保留原時段 02:45–05:45；之後在新排程上完成，再次觸發重排並成功。 |
| 已完成項目保留 | 通過：P001 抽血「完成於 00:07:00」在 App 與 Web 都保留。 |

驗收中發現並修正的問題：

| 問題 | 原因 | 修正 |
|---|---|---|
| 準時完成後，Staff App 顯示「有檢查進行中，排程調整會在它們完成後進行」，而且**所有站點都無法開始檢查**；Staff Web 相同。若服務在這時重新啟動，還會進入 `REPLAN_INTERRUPTED` 並暫停指引。 | 排程儲存的 `planBasis` 只在存入新排程時前進。V2.3 準時完成時不重排，所以 `replanPending` 一直為真，這是沿用 V2.2「每次完成都重排」的假設。 | `IntegratedDemoService` 記錄被目前排程涵蓋的準時完成，排程狀態不再回報待重排。重新啟動時，只有偏離 ≥ 120 秒的完成才算欠一次重排。新增兩項重新啟動測試，並在真實求解器協定測試中斷言 `replanPending=false`。修正後重新驗收：開始與完成都正常。 |
| 管理端「動態排程調整」說明寫「每次檢查完成後，系統會自動調整後續排程」，與 V2.3 的行為不符。 | 文案沿用 V2.2。 | 依引擎顯示規則（`automaticReplanText`，含測試）。 |

截圖在 `docs/v2.3-screenshots/`，共 4 張：

- 準時完成維持排程
- 偏離時重排中
- 重排後的 Patient App
- 進行中檢查在新排程上完成

## 7. 派工保底機制核對

V2.2 的保底機制：策略方案即使通過驗算，只要自己的目標比規則式基準差，就標為 `WORSE_THAN_BASELINE`，不提供套用。

專案文件中沒有找到 Codex 的書面紀錄，所以本次逐一核對程式中保底**不生效**的例外情況：

| 例外 | 是否仍存在 | 處理 |
|---|---|---|
| 基準沒有分數（基準失敗或沒有指標）時不做比較，通過驗算的方案照常提供 | 存在（V2.2 測試明訂的設計） | 保留。基準不存在時沒有可退回的方案，拒絕所有方案反而無法套用任何排程。 |
| 基準**未通過 Java 驗算**卻仍用它的分數比較，可能把有效方案擋掉，結果沒有任何方案可套用 | V2.2 存在 | **已修正**：只有通過 Java 驗算的基準才作為保底（`InitialPlanComparison.fallbackScore`，含單元測試）。 |
| 只比較方案自己的目標，其他指標可以大幅變差（例如場次完工方案的平均等待 43 分） | 存在（設計如此） | 保留，展示與報告照實說明（§3.1）。 |
| 本次所有驗收執行是否觸發保底 | V2.2 與 V2.3 的 Windows 驗收共 60 列，觸發 0 次 | — |

## 8. 本次修改（相對上一次交付 `a92dcc8`）

| 檔案 | 內容 |
|---|---|
| `IntegratedDemoService.java` | 整合檢視加入 `replanPolicy`、`replanThresholdSec`、`replansSkipped`；準時完成由目前排程涵蓋（`storedState`）；V2.3 重新啟動判斷 |
| `InitialPlanComparison.java` | 只有通過 Java 驗算的基準才作為保底 |
| `V22SchedulingAcceptanceTest.java` | 依 `-Dscheduler.engine` 執行對應引擎，輸出到 `target/v2x-acceptance` |
| 測試 | `IntegratedDemoRestartTest`（V2.3 兩項）、`InitialPlanSafeguardTest`、`V23ReplanProtocolRealFlowTest`、Web 兩項 |
| Web | 管理端顯示重排規則與維持次數；「動態排程調整」說明依引擎顯示 |
| 研究資料與腳本 | Windows 產品路徑驗收原始紀錄；補齊動態全情境的產品設定與 V2.2 模型；`acceptance_tables.py`；`summarize.py` 新增「相同品質所需時間」與「動態全情境」表 |
| 文件 | 本報告、[V2.3 期末展示操作手冊](V2.3_FINAL_DEMO_GUIDE.md)、研究報告更新、`START_HERE.md`、`PROJECT_STATUS.md` |

## 9. 一鍵啟動、測試帳號與重現方式

```powershell
cd C:\Users\attcg\Projects\HealthCheckAssistant-v23
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -OneClick          # V2.3（預設）
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -OneClick -Engine V22   # 切回 V2.2
.\tools\Stop-IntegratedSchedulingDemo.ps1
```

第一次在這個資料夾使用時，要先準備兩件事：

- 求解環境：`.\tools\Initialize-SyntheticScheduler.ps1`
- 前端套件：在 `frontend` 執行 `npm ci`

| 角色 | 入口 | 登入 |
|---|---|---|
| 管理者 | http://127.0.0.1:5173/admin | 按「登入」 |
| 工作人員 Web | http://127.0.0.1:5173/staff | 按「登入」，選站點 |
| 受檢者 Web | http://127.0.0.1:5173/patient | 輸入 `P001`～`P100` |
| Staff App／Patient App（模擬器） | 服務位址 `http://10.0.2.2:8080/` | 按「登入」，輸入站點代碼或受檢者代碼 |

重現研究數據時，從專案根目錄執行；`PYTHONPATH` 需包含 `scheduler-offline`、`scheduler-v23`：

```powershell
# 產品路徑驗收（backend 資料夾）
$py = "C:\Users\attcg\Projects\HealthCheckAssistant-v23\backend\target\stage06-synthetic-runtime\venv\Scripts\python.exe"
.\mvnw.cmd test "-Dtest=V22SchedulingAcceptanceTest" "-Dscheduler.v22.acceptance=$py" "-Dscheduler.engine=V23"   # 或 V22
# 比較表
python scheduler-v23/experiments/acceptance_tables.py <V2.2 results.jsonl> <V2.3 results.jsonl>
# 研究實驗與報告（見研究報告 §10）
python scheduler-v23/experiments/run_initial.py ...; python scheduler-v23/experiments/run_dynamic.py <輸出> <工作清單>
python scheduler-v23/experiments/assemble_report.py
```

原始紀錄：

- 研究實驗：`docs/v2.3-scheduler-experiments/`。初排矩陣、下界、模型規模、ε 限制、動態 163 筆，每筆都包含實際執行排程。
- 產品路徑驗收：`docs/v2.3-acceptance/`。

## 10. 最終判斷

| 問題 | 判斷 | 依據 |
|---|---|---|
| V2.3 是否比 V2.2 更值得用於期末展示？ | **是。** | 同一台電腦、同一條產品路徑：場次完工每次都優於 V2.2（6,825～6,840 對 6,990～7,485），總等待每次都更低，總逾期 2.3 秒證明最佳。V2.3 能給出下界與 Gap。三端流程已實際驗收。最長等待與 V2.2 不分勝負，展示時不要宣稱這項改善。 |
| 初始排程改善是否有充分的可重現性？ | **場次完工、總逾期、總等待：有。最長等待：沒有。** | 證據：<br>• 場次完工：雲端三次 6,810～6,825，Windows 三次 6,825～6,840。<br>• 總逾期：每次都證明最佳。<br>• 總等待：雲端與 Windows 都一致低於 V2.2。<br>• 最長等待：雲端 V2.3 較好（2,160 對 2,220），Windows 互有勝負，小情境有時較差。<br>研究仍只用一個合成資料集，換資料時需要重跑驗收。 |
| 動態重排是否適合正式啟用？是否保留 V2.2 方式？ | **展示可以用；正式預設尚不建議；保留 V2.2 作為備案。** | V2.3 解決了 V2.2 的兩個結構問題：忙碌時幾乎不重排，以及每次完成都改動所有人的行程。但產品設定在 12 個情境中，等待變差 4 個、完工變差 1 個。正式啟用前需要：<br>1. 把凍結、事件合併、接受門檻移入產品。<br>2. 用多種事件種子重跑。<br>3. 由醫療端定義空腹等限制。<br>`-Engine V22` 可整套切回 V2.2。 |
| 老師對最優性與 OR-Tools 使用方式的質疑，能否用推導與實驗回答？ | **場次完工可以完整回答；等待類只能部分回答。** | 場次完工：有可證明的下界 6,645 秒，V2.3 距下界 2.4%；30、50 人證明最佳；V2.2 的 8 項建模問題與改寫的等價證明見研究報告 §2～§4。等待類：下界為 0，無法證明離最佳多遠，只能說明原因（12 站接近滿載的同時競爭，研究報告 §4.3）以及實際改善 1～3%。 |

## 11. 尚存限制

- 只有一個 100 人合成資料集。動態實驗用合成事件，單一種子之間差異大。
- 等待類目標沒有非零下界。
- 單一目標方案會讓其他指標明顯變差。ε 限制的取捨只在研究中完成，尚未放進產品。
- 產品動態設定沒有凍結與接受門檻。展示流程中，只有完成時間偏離 2 分鐘以上才會重排。如何現場示範重排，見展示手冊 §4。
- Android 只在模擬器驗收，沒有在實體手機上測試。三端回應量測在後端服務層，不含畫面繪製時間。
- 現場畫面上的數字會因同時開啟的程式而不同（本次 116.3 分對驗收 114.0 分）。報告數據以 §3 的驗收為準。
