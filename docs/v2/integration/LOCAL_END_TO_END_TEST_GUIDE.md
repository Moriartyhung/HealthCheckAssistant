# 本機端到端測試與期末展示操作指南（V2.1）

> 對象：第一次自己啟動整套系統的人，不需要 Android Studio 經驗。照著做就能在自己的 Windows 電腦上啟動後端、Web、兩個 Android App，跑完 100 人合成場次的完整展示。
>
> 全部資料都是**合成資料**（`SYNTHETIC`），不是真實病人，也**不連 Oracle**。畫面上的「模擬時間」是展示用的場次時間，不是臨床量測值。

最後更新：2026-12-04　｜　分支 `feature/v2-client-integration`　｜　本指南隨分支一起維護，Codex 整合時以此為基礎。

---

## 0. 一張表看懂

| 項目 | 內容 |
|---|---|
| 專案根目錄 | `C:\Users\attcg\Desktop\HealthCheckAssistant_NEW`（下文寫作「專案根目錄」） |
| Git 分支 | `feature/v2-client-integration`（以 `git log -1 --oneline` 確認最新版本） |
| 後端 | `http://127.0.0.1:8080`（只接受本機連線） |
| Web | `http://127.0.0.1:5173`（管理員 `/admin`、工作人員 `/staff`、受檢者 `/patient`） |
| Android 模擬器連後端 | `http://10.0.2.2:8080/`（10.0.2.2 是模擬器看到的「這台電腦」） |
| 啟動 | `.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb` |
| 停止 | `.\tools\Stop-IntegratedSchedulingDemo.ps1` |
| 期末展示建議規模 | 100 人（`-Cohort 100`）；10 人適合快速練習 |

---

## 1. 系統環境

### 1.1 必要軟體

| 軟體 | 版本 | 怎麼確認 |
|---|---|---|
| Windows PowerShell | 5.1（Windows 內建） | 開始功能表搜尋「PowerShell」 |
| JDK | 17 以上（目前用 Eclipse Adoptium 17） | `java -version` |
| Node.js | 22 LTS（20 以上可用） | `node --version` |
| Git | 任意新版 | `git --version` |
| uv | 只在第一次建立求解環境時需要 | `uv --version` |
| Android Studio | 2025 以後版本，含 Android SDK 36 | 開啟 Android Studio → More Actions → SDK Manager |

求解用的 Python（CPython 3.14.0＋OR-Tools 9.15.6755）由專案腳本自動建立在 `backend\target\stage06-synthetic-runtime`，**不需要自己安裝 Python**。

### 1.2 連接埠

| 連接埠 | 用途 |
|---|---|
| 8080 | 後端 |
| 5173 | Web（Vite 開發伺服器） |
| 1 | 離線 JDBC 佔位設定（不會真的連線，但必須沒有被占用） |

### 1.3 第一次使用前（只做一次）

開啟 **PowerShell**，複製貼上：

```powershell
cd C:\Users\attcg\Desktop\HealthCheckAssistant_NEW
git switch feature/v2-client-integration
git log -1 --oneline
# 建立求解環境（約 2–5 分鐘）
& .\tools\Initialize-SyntheticScheduler.ps1
# 安裝 Web 依賴（約 1–3 分鐘）
cd frontend; npm.cmd ci; cd ..
```

預期結果：`Initialize-SyntheticScheduler.ps1` 最後印出一行 `...\venv\Scripts\python.exe`；`npm.cmd ci` 結尾出現 `added ... packages`。

若 PowerShell 說「已停用指令碼執行」，先執行一次（只影響目前視窗）：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
```

---

## 2. 後端與 Web

### 2.1 展示帳號是什麼

| 帳號 | 用途 | 權限 |
|---|---|---|
| 讀取帳號（例如 `demo-admin`） | 管理員／工作人員畫面登入、看排程、產生初排 | `V2_READ`＋`V2_PREVIEW`，**不能**開始／完成檢查 |
| 寫入帳號（例如 `demo-writer`） | 工作人員開始／完成檢查（P2／P3）、產生與套用重排候選（P5／P6） | `V2_READ`＋`V2_EXECUTION_WRITE`，只接受本機連線 |
| 受檢者帳號 `P001`～`P100` | 受檢者看自己的排程與下一站 | 只能看自己；看別人、總覽、站點一律 403 |

- 帳號名稱與密碼**由你自己決定**，第一次啟動時腳本會問。密碼須 12～256 個英數或符號字元。
- 讀取帳號和寫入帳號不能相同；工作人員帳號不能取成 `P001` 這種格式。
- 受檢者 `P001`～`P100` 共用一個「受檢者共用密碼」。
- 密碼**不會**寫進專案資料夾、Git 或日誌。加上 `-SaveCredentials` 時，會用 Windows 內建的 DPAPI 加密存在 `%LOCALAPPDATA%\HealthCheckAssistant\local-demo-credentials.xml`，只有你這個 Windows 使用者能解開，之後啟動就不用再輸入。

### 2.2 啟動（100 人＋Web）

```powershell
cd C:\Users\attcg\Desktop\HealthCheckAssistant_NEW
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -SaveCredentials
```

第一次會依序詢問：讀取帳號名稱、讀取帳號密碼、寫入帳號名稱、寫入帳號密碼、受檢者共用密碼（密碼輸入時畫面不顯示）。之後再啟動只要：

```powershell
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb
```

10 人練習場次：把 `-Cohort 100` 改成 `-Cohort 10`。

**預期結果**（約 1–3 分鐘）：

```
[OK]   Java 17（...）
[OK]   Python 求解環境（...）
[OK]   Node.js v24...
[OK]   連接埠 8080、1、5173 可用
[OK]   後端已就緒：http://127.0.0.1:8080
[OK]   讀取帳號（管理員／工作人員畫面）
[OK]   寫入帳號（P1–P6）
[OK]   讀取帳號沒有寫入權限
[OK]   受檢者帳號 P001（Web）
[OK]   受檢者帳號 P001（App）
[OK]   受檢者不能看總覽
[OK]   Web 已就緒
================ 本機合成展示 ================
管理員 Web：  http://127.0.0.1:5173/admin
工作人員 Web：http://127.0.0.1:5173/staff
受檢者 Web：  http://127.0.0.1:5173/patient
[OK]   全部檢查通過。
```

後端與 Web 在**最小化的視窗**裡執行，啟動完成後這個 PowerShell 可以繼續用。日誌在 `backend\target\local-demo\backend.log` 與 `web.log`。

### 2.3 帳號查閱

```powershell
.\tools\Start-IntegratedSchedulingDemo.ps1 -ShowAccounts -Cohort 100   # 列出帳號名稱與 P001～P100（不顯示密碼）
.\tools\Start-IntegratedSchedulingDemo.ps1 -CopyPassword Patient       # 受檢者共用密碼複製到剪貼簿
.\tools\Start-IntegratedSchedulingDemo.ps1 -CopyPassword Reader        # 讀取帳號密碼
.\tools\Start-IntegratedSchedulingDemo.ps1 -CopyPassword Writer        # 寫入帳號密碼
.\tools\Start-IntegratedSchedulingDemo.ps1 -ResetCredentials           # 忘記密碼時：刪除已儲存的帳密，下次啟動重新輸入
```

這幾個指令只處理帳密，不會啟動任何服務。

### 2.4 確認服務正常

- 啟動腳本最後一行是 `[OK] 全部檢查通過。`
- 瀏覽器開 `http://127.0.0.1:5173/admin` 看得到「連線至本機合成展示」。
- 不想開瀏覽器也可以：`Invoke-WebRequest http://127.0.0.1:8080/api/v2/scheduler-demo/integrated` 會回 401（代表後端在線、要求登入）。

### 2.5 停止

```powershell
.\tools\Stop-IntegratedSchedulingDemo.ps1
```

預期：`[OK] 已停止 backend（PID ...）`、`[OK] 已停止 web（PID ...）`、`[OK] 展示服務已停止。`
它只停止啟動器自己記錄的程式（程序編號與啟動時間都要相符），**不會**依連接埠停掉其他程式。

### 2.6 舊的前景啟動方式（仍可用）

```powershell
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -Foreground   # 後端在目前視窗執行，Ctrl+C 停止；Web 需另外啟動
```

---

## 3. Android Studio

兩個 App 是**兩個獨立的 Android Studio 專案**，各開一個視窗。

| | Patient App（受檢者） | Staff App（工作人員） |
|---|---|---|
| 專案資料夾 | `C:\Users\attcg\Desktop\HealthCheckAssistant_NEW\mobile-app\HealthCheckPatientAndroid` | `C:\Users\attcg\Desktop\HealthCheckAssistant_NEW\mobile-app\HealthCheckStaffAndroid` |
| Module | `app` | `app` |
| Build Variant | `debug`（整合展示畫面只在 Debug 版） | `debug` |
| 套件名稱 | `com.healthcheck.patient` | `com.healthcheck.staff` |
| 後端位址 | `http://10.0.2.2:8080/`（`gradle.properties` 的 `healthcheck.baseUrl`，已設定好） | 同左 |
| 進入整合展示 | 首頁按「100 人合成排程（本機展示，Debug 限定）」 | 首頁按「100 人合成排程站點作業（本機展示，Debug 限定）」 |

建議模擬器：已建立的 **Pixel_3_XL（Android 16，API 36，x86_64）**。沒有的話：Device Manager → ＋ → Pixel 系列 → 系統映像選 **API 36（Google APIs, x86_64）**。

### 3.1 開啟專案（每個 App 各做一次）

1. 開啟 Android Studio → **File → Open**（第一次開啟畫面是 **Open**）。
2. 選上表的資料夾（選到 `HealthCheckPatientAndroid` 這一層，不要選裡面的 `app`）→ **OK**。
3. 問「Trust Project?」→ **Trust Project**。
4. 若問要開在「This Window」或「New Window」→ 第二個 App 選 **New Window**。

### 3.2 Gradle Sync

- 開啟後右下角會自動跑 Gradle Sync（第一次 3–10 分鐘）。
- 手動：**File → Sync Project with Gradle Files**（或工具列的大象圖示）。
- 成功：下方 **Build** 視窗出現 `BUILD SUCCESSFUL` 或 `Sync finished`。
- 若出現 JDK 錯誤：**File → Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK** 選 `jbr-21`（Android Studio 內建）。

### 3.3 Module 與 Build Variant

- 左側 **Project** 面板頂端下拉選 **Android**，可以看到 `app` 模組。
- **View → Tool Windows → Build Variants**，`app` 的 Active Build Variant 選 **debug**。

### 3.4 啟動模擬器

**View → Tool Windows → Device Manager** → 在 Pixel_3_XL 按 ▶。等手機畫面出現桌面。

### 3.5 執行 App

- 工具列中間的執行設定選 **app**，裝置選剛啟動的模擬器 → 按綠色 ▶ **Run 'app'**。
- 兩個 App 可以裝在**同一台模擬器**（套件名稱不同），在模擬器的「最近使用」（方形鍵）切換；也可以再開第二台模擬器各放一個。

### 3.6 只建置 APK（不用 Android Studio）

```powershell
cd C:\Users\attcg\Desktop\HealthCheckAssistant_NEW\mobile-app\HealthCheckPatientAndroid
.\gradlew.bat assembleDebug
cd ..\HealthCheckStaffAndroid
.\gradlew.bat assembleDebug
```

APK 位置：各專案的 `app\build\outputs\apk\debug\app-debug.apk`。安裝到正在執行的模擬器：

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

也可以把 APK 檔直接拖進模擬器視窗安裝。

### 3.7 自動檢查模擬器連線與權限（選用）

```powershell
cd C:\Users\attcg\Desktop\HealthCheckAssistant_NEW
powershell -NoProfile -ExecutionPolicy Bypass -File tools\v2_1_live_integration\Test-AndroidEmulatorAccess.ps1
```

它會自己啟動 10 人後端、使用正在執行的模擬器（沒有就在背景開機），從**模擬器內部**經 10.0.2.2 呼叫讀取、P2／P3／P5／P6，確認讀取帳號與受檢者不能寫入，安裝兩個 APK 並各截一張圖，最後停止後端。結果在 `backend\target\v2_1_live_integration\f3_emulator.log`。執行前請先用 2.5 停止其他展示。

---

## 4. 完整展示流程（從什麼都沒啟動開始）

| # | 操作 | 預期結果 |
|---|---|---|
| 1 | PowerShell：`.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb` | 最後 `[OK] 全部檢查通過。`，列出三個 Web 網址 |
| 2 | Android Studio 啟動模擬器，分別 Run Patient App 與 Staff App | 兩個 App 都出現首頁 |
| 3 | Chrome 開 `http://127.0.0.1:5173/admin`，填「測試帳號／測試密碼」＝讀取帳號、「寫入帳號／寫入密碼」＝寫入帳號 → **連線至展示服務** | 顯示「待產生初始排程」、100 位受檢者 |
| 4 | 按 **產生初始排程** | 「排程進度」依序出現 排隊中 → 計算中 → 確認結果中；顯示伺服器經過時間（100 人實測約 96 秒） |
| 5 | 完成後看結果 | 「初始排程已驗算，等待套用」；Solver **OPTIMAL** 或 **FEASIBLE**、Java 驗算 **PASSED**（FEASIBLE＝時間上限內找到的可行解，未證明最佳） |
| 6 | 按 **套用於本次展示** | 「展示排程已套用」，出現排程版本 `SYN-...` |
| 7 | 另開分頁 `http://127.0.0.1:5173/patient`，P001＋受檢者共用密碼登入 | 只看到 P001 自己的排程、下一站與預計時間；版本與管理頁相同 |
| 8 | Patient App：首頁「100 人合成排程」→ 位址 `http://10.0.2.2:8080/`、代碼 P002、受檢者共用密碼 → 登入 | 顯示 P002 自己的下一站；看不到 P001 |
| 9 | Staff App：首頁「100 人合成排程站點作業」→ 位址 `http://10.0.2.2:8080/`、讀取帳號＋密碼、寫入帳號＋密碼 → 連線 | 顯示站點輸入、合成受檢者共 100 位 |
| 10 | Staff App 輸入 P002 下一站的站點代碼 → **查看**，受檢者代碼填 P002 → 在 P002 那一列按 **開始** | 該列變「進行中」；Patient App（P002）數秒內顯示檢查進行中 |
| 11 | 同時：Web `/staff` 選 P001 下一站的站點 → P001 那列按 **開始** | 兩項同時進行；管理頁仍是同一版本（有檢查進行中時重排會延後） |
| 12 | **先完成預計結束較晚的那一項**，再完成另一項（刻意反向） | 兩項都成功；第一項完成後不重排，第二項完成後才開始重排 |
| 13 | 看管理頁「排程進度」 | 出現「重排」計算中 → 完成；新排程版本；已完成的兩項仍顯示原紀錄 |
| 14 | 看 Patient App、受檢者 Web、Staff App | 三端在數秒內都換成同一個新版本與新的下一站 |
| 15 | 管理頁「動態重排（P5／P6）」→ **產生重排候選** | 顯示候選版本、Solver、Java 驗算 PASSED、尚未套用；現行版本不變 |
| 16 | 按 **套用此候選** | 版本換成候選版本；三端一致 |
| 17 | PowerShell：`.\tools\Stop-IntegratedSchedulingDemo.ps1`；Android Studio 按紅色方塊停止 App、關閉模擬器 | 「展示服務已停止」；Patient App 顯示自動重試，5 次後出現「重新連線」 |

> 第 12 步在 F1 修正之前會造成重排失敗（受檢者端停止顯示下一站）；現在完成順序不限。第一筆完成的時間是模擬時間，系統保證它不會倒退。

---

## 5. 常見問題

| 問題 | 原因與處理 |
|---|---|
| **連接埠被占用**（`連接埠 8080 已被 java（PID 1234）使用`） | 先執行 `.\tools\Stop-IntegratedSchedulingDemo.ps1`。仍被占用代表是別的程式（例如之前在 IDE 啟動的後端），請自己關閉那個程式；啟動器不會強制停止它。查是誰：`Get-NetTCPConnection -LocalPort 8080 -State Listen \| Select OwningProcess`，再 `Get-Process -Id <PID>` |
| **找不到 Java** | 安裝 JDK 17（Eclipse Adoptium Temurin 17），或在啟動時加 `-JavaHome "C:\Program Files\Android\Android Studio\jbr"` |
| **找不到 Python／求解環境版本不符** | 重新執行 `& .\tools\Initialize-SyntheticScheduler.ps1` |
| **尚未安裝 Web 依賴** | `cd frontend; npm.cmd ci` |
| **Web 無法登入** | 確認網址是 `127.0.0.1:5173` 或 `localhost:5173`（用區網 IP 開不會啟用整合展示）；帳號大小寫要正確；用 `-ShowAccounts` 看帳號名稱，`-CopyPassword` 取密碼 |
| **Web 顯示 503 FEATURE_DISABLED** | 後端不是用啟動器開的；用 2.5 停止後重新以啟動器啟動 |
| **Android 模擬器無法連線** | App 位址要是 `http://10.0.2.2:8080/`（不是 127.0.0.1、不是區網 IP）；後端要在執行；用 3.7 的自動檢查確認 |
| **工作人員無法開始／完成**（按鈕不能按或 403） | 連線時要填「寫入帳號」；讀取帳號本來就不能寫入。若錯誤是「僅允許本機測試」，代表不是從本機或模擬器連入（例如用實體手機走 Wi-Fi），本專案的展示寫入只開放本機 |
| **開始被拒 STALE_PLAN** | 只有受檢者的「下一項」能開始；或排程剛更新，重新整理後再按 |
| **受檢者無法取得排程** | 管理頁尚未「套用」初排時，受檢者看到「尚未套用」屬正常；受檢者代碼要大寫 `P001`；超出場次人數（10 人場次沒有 P011）會登入失敗 |
| **重排失敗（REPLAN_FAILED）** | 管理頁會顯示錯誤代碼並保留原排程；按「重試重排」。仍失敗時停止後重新啟動（合成資料會重設），並把 `backend\target\local-demo\backend.log` 交給開發者 |
| **展示帳號設定錯誤**（啟動時 `[失敗] 寫入帳號不能和讀取帳號相同` 等） | 依訊息修正；已儲存的錯誤帳密用 `-ResetCredentials` 清除後重新啟動 |
| **後端沒有在時間內就緒** | 看腳本列出的日誌最後 25 行；常見是第一次編譯需要下載依賴（請確認網路）或 Java 版本不對 |

---

## 6. 開發者附錄：自動化測試

```powershell
cd C:\Users\attcg\Desktop\HealthCheckAssistant_NEW
$py = "$PWD\backend\target\stage06-synthetic-runtime\venv\Scripts\python.exe"
# Python
& $py -B -m unittest discover -s scheduler-offline
# Java 全回歸（離線，不連 Oracle）
cd backend; $env:DB_URL = 'jdbc:oracle:thin:@//127.0.0.1:1/UNUSED'
.\mvnw.cmd -B "-Dscheduler.dynamic.python=$py" "-Dscheduler.strategy.python=$py" "-Dscheduler.cpsat.python=$py" "-Dscheduler.cpsat.prototype=$PWD\target\stage06-synthetic-runtime\scheduler-prototype" "-Dscheduler.test.python=$py" test
Remove-Item Env:DB_URL; cd ..
# Web
cd frontend; npm.cmd test; npm.cmd run build; cd ..
# 三端 API 實測（10 人與 100 人，各自用隨機一次性帳密，自動啟停後端）
powershell -NoProfile -ExecutionPolicy Bypass -File tools\v2_1_live_integration\Invoke-V21LiveIntegration.ps1
```

三端實測結果：`backend\target\v2_1_live_integration\e2e_result_10.json`、`e2e_result_100.json`。
