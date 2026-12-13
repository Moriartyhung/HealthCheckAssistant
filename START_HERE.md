# START HERE｜V2.3 期末合成展示

## 2026-12-16 期末展示 V2.3

以 `v2.3-semester-demo` 重現本機合成場次。管理 Web 比較四種策略，Staff 與 Patient Android 同步檢查進度。100 人 Windows 完工中位數 6,840 秒，下界 6,645 秒，尚未證明全域最優。正式 Oracle 部署與實體場域驗收留待後續。

[環境與啟動](START_HERE.md) · [最終交接](docs/V2.3_FINAL_HANDOFF.md) · [操作手冊](docs/V2.3_FINAL_DEMO_GUIDE.md) · [合併前獨立驗收](docs/V2.3_INDEPENDENT_FREEZE_REVIEW.md)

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

## Windows 雙擊啟動（main 分支）

同學測試請使用最新 main。下方 §1 的 git switch 指令僅供重現凍結 Tag，切到該版會移除 [WindowsDemo](WindowsDemo/) 工具。請先依 §1 準備環境，並依本頁 Android 步驟安裝兩個 Debug APK。請在 Android Studio 建立名為 `Pixel_6` 的模擬器，只開這一台，使用預設的 `emulator-5554`。自訂 SDK 路徑時，請在 Windows 使用者環境變數設定 `ANDROID_HOME`，讓檔案總管也能讀到。

從檔案總管開啟專案裡的 **WindowsDemo**，直接雙擊下列 .cmd 檔。可在桌面建立捷徑，請保留原檔位置。

- **01** 啟動 100 人 V23 展示、管理頁與受檢者 App。已有展示服務時沿用現有場次。首次開機請等待手機完成啟動。
- **02／03** 切換受檢者與工作人員 App。兩者共用同一台模擬器，啟動時會關閉模擬器飛航模式並開啟 Wi-Fi。
- **04** 測試結束後停止後端和 Web，再自行關閉手機視窗。切換角色時請保留服務。

建議驗收順序為 01 → 管理端產生並套用 MIN_MAKESPAN → 02 查 P001 下一站 → 03 開始及完成檢查 → 02 核對進度 → 04。若手機離線，先關閉模擬器視窗再雙擊 02。若無法使用模擬器，可改用 §2 的三個 Web 入口。

## 1. 第一次使用（每台電腦一次，約 10 分鐘）

需要：JDK 17、Node.js 20 以上（建議 22／24）、Git、uv（建立求解環境用）、Android Studio（含 SDK 36）。

在檔案總管打開**專案根目錄**（就是這個 `START_HERE.md` 所在的資料夾），網址列輸入 `powershell` 按 Enter，貼上：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
# 僅重現凍結版時才執行 git switch --detach v2.3-semester-demo
& .\tools\Initialize-SyntheticScheduler.ps1
npm.cmd --prefix frontend ci
```

最佳化分析的歷史實驗資料（選用）：把 `V2_1_Analytics_Handover.zip` 放到 `.integration-private\analytics-handover\` 並解壓，再把其中 `ui-upgrade-2026-12-03\saved-reports\live-*.json` 複製到 `backend\.integration-private\scheduling-analytics\`（檔名不可改）。兩個資料夾都不進 Git。沒有這一步，分析頁仍有 3 份內建 10 人紀錄可用。

## 2. 啟動（每次使用）

在專案根目錄開 PowerShell：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -OneClick -Engine V23 -InitialWorkers 4 -ReplanWorkers 2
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

先啟動一台 Android 模擬器，關閉飛航模式，開啟 Wi-Fi。設定 ANDROID_HOME 為實際 SDK 目錄，並以 JDK 17 在專案根目錄執行。首次準備需可連網，請使用完整 Git clone，以取得鎖定的求解器原型。

~~~powershell
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
& $adb devices
foreach ($app in 'HealthCheckPatientAndroid','HealthCheckStaffAndroid') {
    Push-Location "mobile-app/$app"
    try {
        ./gradlew.bat testDebugUnitTest assembleDebug --max-workers=2
        if ($LASTEXITCODE) { throw "Build failed for $app" }
        & $adb install -r app/build/outputs/apk/debug/app-debug.apk
        if ($LASTEXITCODE) { throw "Install failed for $app" }
    } finally { Pop-Location }
}
~~~

### 一次完整操作

依[展示手冊](docs/V2.3_FINAL_DEMO_GUIDE.md)操作。管理者套用 MIN_MAKESPAN，準時完成維持版本，完成偏差達 120 秒時觀察重排。備用場次 30 人，切換引擎用 -Engine V22。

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
| V2.3 期末展示 | v2.3-semester-demo |
| V2.2 產品整合分支 | `feature/v2-2-product-integration`（基於後端 `feature/v2-2-backend-integration`） |
| 期末展示固定版本（V2.1，未修改） | Git 標籤 `v2.1-semester-demo` |
| 確認目前版本 | `git log -1 --oneline` |
