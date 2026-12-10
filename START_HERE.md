# START HERE｜健檢現場流程助手 V2.2 產品整合版

> 第一次拿到這個專案、或很久沒碰，**只要看這一份**就能把整套系統開起來。
> V2.3 分支（`feature/v2-3-scheduler-optimization`）的啟動指令與 V2.2 相同，預設使用 V2.3 排程引擎；加 `-Engine V22` 可切回 V2.2。
> 全部是**合成資料**、**不連 Oracle**、只在本機（127.0.0.1）執行。

| 你想做的事 | 看哪裡 |
|---|---|
| **V2.3 排程核心（建議期末展示版本）：最終驗收報告** | [`docs/V2.3_FINAL_ACCEPTANCE_REPORT.md`](docs/V2.3_FINAL_ACCEPTANCE_REPORT.md) |
| **V2.3 期末展示操作手冊** | [`docs/V2.3_FINAL_DEMO_GUIDE.md`](docs/V2.3_FINAL_DEMO_GUIDE.md) |
| V2.3 排程核心研究報告（模型審查、下界、實驗） | [`docs/V2.3_SCHEDULER_RESEARCH_REPORT.md`](docs/V2.3_SCHEDULER_RESEARCH_REPORT.md) |
| 啟動／停止整套系統 | 本頁 §2、§3 |
| 完整安裝步驟、Android Studio、常見問題 | [`docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md`](docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md) |
| **V2.2 期末展示操作手冊（啟動、帳號、展示順序、備案）** | [`docs/V2.2_FINAL_DEMO_GUIDE.md`](docs/V2.2_FINAL_DEMO_GUIDE.md) |
| **V2.2 最終驗收報告（提交、測試、最佳化數據、尚存問題）** | [`docs/V2.2_FINAL_ACCEPTANCE_REPORT.md`](docs/V2.2_FINAL_ACCEPTANCE_REPORT.md) |
| V2.1 期末展示逐步流程（歷史） | [`docs/v2/integration/V2_1_FINAL_DEMO_SCRIPT.md`](docs/v2/integration/V2_1_FINAL_DEMO_SCRIPT.md) |
| V2.2 三端產品整合：做了什麼、測試結果、已知限制 | [`docs/V2.2_PRODUCT_INTEGRATION_REPORT.md`](docs/V2.2_PRODUCT_INTEGRATION_REPORT.md) |
| V2.2 排程求解效益改善：原因、修改、前後數據 | [`docs/V2.2_SCHEDULER_IMPROVEMENT_REPORT.md`](docs/V2.2_SCHEDULER_IMPROVEMENT_REPORT.md) |
| V2.2 後端交接（API 與一鍵登入） | [`docs/V2.2_BACKEND_HANDOFF.md`](docs/V2.2_BACKEND_HANDOFF.md) |
| V2.1 期末整合（歷史） | [`docs/v2/integration/v2_1_semester_final_integration_report.md`](docs/v2/integration/v2_1_semester_final_integration_report.md) |

---

## 1. 第一次使用（每台電腦一次，約 10 分鐘）

需要：JDK 17、Node.js 20 以上（建議 22／24）、Git、uv（建立求解環境用）、Android Studio（含 SDK 36）。

在檔案總管打開**專案根目錄**（就是這個 `START_HERE.md` 所在的資料夾），網址列輸入 `powershell` 按 Enter，貼上：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
git switch feature/v2-2-product-integration
& .\tools\Initialize-SyntheticScheduler.ps1
Set-Location frontend; npm.cmd ci; Set-Location ..
```

最佳化分析的歷史實驗資料（選用）：把 `V2_1_Analytics_Handover.zip` 放到 `.integration-private\analytics-handover\` 並解壓，再把其中 `ui-upgrade-2026-12-03\saved-reports\live-*.json` 複製到 `backend\.integration-private\scheduling-analytics\`（檔名不可改）。兩個資料夾都不進 Git。沒有這一步，分析頁仍有 3 份內建 10 人紀錄可用。

## 2. 啟動（每次使用）

在專案根目錄開 PowerShell：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -OneClick
```

- `-OneClick`：三端都用一鍵登入，**不需要輸入任何帳號或密碼**。啟動器只在程序內產生臨時認證，服務停止後失效。
- 10 人快速版：`-Cohort 10`（另有 `-Cohort 30`、`-Cohort 50`）。
- 初排比較預設用 4 個 CP-SAT worker；電腦較慢或同時開模擬器很卡時加 `-InitialWorkers 2`。
- 看到 `[OK] 全部檢查通過。` 就完成，約 1–3 分鐘。

| 入口 | 網址／位置 | 登入 |
|---|---|---|
| 健檢管理系統（管理者 Web） | http://127.0.0.1:5173/admin | 按「登入」 |
| 工作人員工作站（Web） | http://127.0.0.1:5173/staff | 按「登入」，再選擇檢查站 |
| 受檢者 Web | http://127.0.0.1:5173/patient | 輸入受檢者代碼（`P001`～`P100`）後按「登入」 |
| 排程成效分析（進階） | 管理者頁面「進階工具」 | 沿用管理者登入 |
| Patient App | Android Studio 開 `mobile-app\HealthCheckPatientAndroid`，debug 版啟動後直接進入「我的健檢進度」，位址 `http://10.0.2.2:8080/` | 輸入受檢者代碼後按「登入」 |
| Staff App | Android Studio 開 `mobile-app\HealthCheckStaffAndroid`，debug 版啟動後直接進入「工作人員工作站」，位址 `http://10.0.2.2:8080/` | 按「登入」，再輸入或掃描站點代碼 |

### 安裝 Android App 到模擬器

`mobile-app\build-debug.ps1` 只建置、不會安裝。模擬器開著時執行：

```powershell
cd mobile-app
.\build-debug.ps1
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r .\HealthCheckPatientAndroid\app\build\outputs\apk\debug\app-debug.apk
& $adb install -r .\HealthCheckStaffAndroid\app\build\outputs\apk\debug\app-debug.apk
```

如果 App 還出現帳密欄位或「V2 站點 Demo」按鈕，代表裝到的是舊版：關掉 App 後重新安裝，或確認 Android Studio 開啟的是本專案的 `mobile-app\HealthCheckStaffAndroid`／`HealthCheckPatientAndroid`。

### 一次完整操作

1. 管理者：「健檢排程」→「產生健檢排程」→ 看進度條（已完成策略 n / 5）→ 比較各方案 → 選擇一個 →「套用排程」。
2. 工作人員：選檢查站 → 輸入或點選受檢者 →「開始檢查」→「完成檢查」。系統會自動調整後續排程。
3. 受檢者：畫面出現「正在為您更新下一站」進度，調整完成後顯示「下一站已更新」與新的站點。

未加 `-OneClick` 時，啟動器沿用 V2.1 的帳密模式（見 [V2.1 期末整合報告](docs/v2/integration/v2_1_semester_final_integration_report.md)），但 V2.2 的三端畫面只支援一鍵登入（進階分析頁保留一個開發診斷用的帳密連線）。

## 3. 停止

```powershell
.\tools\Stop-IntegratedSchedulingDemo.ps1
```

只會停止啟動器自己開的後端與 Web。合成場次會重設；最佳化分析保存的紀錄不會消失。

## 4. 出問題時

1. `.\tools\Stop-IntegratedSchedulingDemo.ps1`
2. 再執行一次 §2 的啟動指令。
3. 還是不行：看 `backend\target\local-demo\backend.log` 最後幾行，再查 [指南 §5 常見問題](docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md#5-常見問題)。

## 5. 版本

| 項目 | 值 |
|---|---|
| V2.2 產品整合分支 | `feature/v2-2-product-integration`（基於後端 `feature/v2-2-backend-integration`） |
| 期末展示固定版本（V2.1，未修改） | Git 標籤 `v2.1-semester-demo` |
| 確認目前版本 | `git log -1 --oneline` |
