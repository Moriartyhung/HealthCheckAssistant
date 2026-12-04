# START HERE｜健檢現場流程助手 V2.1 期末展示版

> 第一次拿到這個專案、或很久沒碰，**只要看這一份**就能把整套系統開起來。
> 全部是**合成資料**、**不連 Oracle**、只在本機（127.0.0.1）執行。

| 你想做的事 | 看哪裡 |
|---|---|
| 啟動／停止整套系統 | 本頁 §2、§3 |
| 完整安裝步驟、Android Studio、常見問題 | [`docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md`](docs/v2/integration/LOCAL_END_TO_END_TEST_GUIDE.md) |
| 期末展示逐步流程與備案 | [`docs/v2/integration/V2_1_FINAL_DEMO_SCRIPT.md`](docs/v2/integration/V2_1_FINAL_DEMO_SCRIPT.md) |
| 本輪整合做了什麼、測試結果 | [`docs/v2/integration/v2_1_semester_final_integration_report.md`](docs/v2/integration/v2_1_semester_final_integration_report.md) |

---

## 1. 第一次使用（每台電腦一次，約 10 分鐘）

需要：JDK 17、Node.js 20 以上（建議 22／24）、Git、uv（建立求解環境用）、Android Studio（含 SDK 36）。

在檔案總管打開**專案根目錄**（就是這個 `START_HERE.md` 所在的資料夾），網址列輸入 `powershell` 按 Enter，貼上：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
git switch feature/v2-1-semester-final-integration
& .\tools\Initialize-SyntheticScheduler.ps1
Set-Location frontend; npm.cmd ci; Set-Location ..
```

最佳化分析的歷史實驗資料（選用）：把 `V2_1_Analytics_Handover.zip` 放到 `.integration-private\analytics-handover\` 並解壓，再把其中 `ui-upgrade-2026-12-03\saved-reports\live-*.json` 複製到 `backend\.integration-private\scheduling-analytics\`（檔名不可改）。兩個資料夾都不進 Git。沒有這一步，分析頁仍有 3 份內建 10 人紀錄可用。

## 2. 啟動（每次展示）

在專案根目錄開 PowerShell：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -SaveCredentials
```

- 第一次會問五個值：讀取帳號／密碼、寫入帳號／密碼、受檢者共用密碼（密碼 12 字元以上，自己決定）。`-SaveCredentials` 會加密存在本機（`%LOCALAPPDATA%`，不在專案內），下次不用再輸入，也可以省略這個參數。
- 10 人快速版：`-Cohort 10`。
- 看到 `[OK] 全部檢查通過。` 就完成，約 1–3 分鐘。

| 入口 | 網址／位置 | 登入 |
|---|---|---|
| 管理員 Web | http://127.0.0.1:5173/admin | 讀取帳號＋寫入帳號 |
| 工作人員 Web | http://127.0.0.1:5173/staff | 讀取帳號＋寫入帳號 |
| 受檢者 Web | http://127.0.0.1:5173/patient | `P001`～`P100`＋受檢者共用密碼 |
| 最佳化成效分析 | http://127.0.0.1:5173/admin/v2/scheduler-demo | 讀取帳號 |
| Patient App | Android Studio 開 `mobile-app\HealthCheckPatientAndroid`，debug，首頁「100 人合成排程」，位址 `http://10.0.2.2:8080/` | `P001`～`P100`＋受檢者共用密碼 |
| Staff App | Android Studio 開 `mobile-app\HealthCheckStaffAndroid`，debug，首頁「100 人合成排程站點作業」，位址 `http://10.0.2.2:8080/` | 讀取帳號＋寫入帳號 |

忘記帳號：

```powershell
.\tools\Start-IntegratedSchedulingDemo.ps1 -ShowAccounts -Cohort 100   # 帳號名稱
.\tools\Start-IntegratedSchedulingDemo.ps1 -CopyPassword Reader        # Reader／Writer／Patient 密碼複製到剪貼簿
.\tools\Start-IntegratedSchedulingDemo.ps1 -ResetCredentials           # 全部重設
```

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
| 期末整合分支 | `feature/v2-1-semester-final-integration` |
| 期末展示固定版本 | Git 標籤 `v2.1-semester-demo`（見整合報告「正式展示版本的固定及回退」） |
| 確認目前版本 | `git log -1 --oneline` |
