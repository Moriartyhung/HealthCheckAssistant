# 本機端到端測試與期末展示操作指南（V2.1 期末整合版）

> 對象：第一次自己啟動整套系統的人，不需要 Android Studio 經驗。照著做就能在任何一台 Windows 電腦上啟動後端、Web、兩個 Android App 與最佳化成效分析頁，跑完 100 人合成場次的完整展示。
>
> 全部資料都是**合成資料**（`SYNTHETIC`），不是真實病人，也**不連 Oracle**。畫面上的「模擬時間」是展示用的場次時間，不是臨床量測值。
>
> 只想快速開始？先看專案根目錄的 [`START_HERE.md`](../../../START_HERE.md)。期末展示的逐步台詞與備案在 [`V2_1_FINAL_DEMO_SCRIPT.md`](V2_1_FINAL_DEMO_SCRIPT.md)。

最後更新：2026-12-04　｜　分支 `feature/v2-1-semester-final-integration`（Claude `feature/v2-client-integration`＋Codex `feature/scheduling-optimization-analytics` 的期末整合）

---

## 0. 一張表看懂

| 項目 | 內容 |
|---|---|
| 專案根目錄 | 你 clone 下來的資料夾（有 `START_HERE.md`、`backend`、`frontend` 的那一層），例如 `C:\Users\<你的帳號>\Desktop\HealthCheckAssistant_NEW`。下文寫作 `<專案根目錄>`，所有腳本都以這個資料夾為基準，**不依賴特定電腦的路徑** |
| Git 分支 | `feature/v2-1-semester-final-integration`（以 `git log -1 --oneline` 確認版本） |
| 後端（產品＋最佳化分析共用） | `http://127.0.0.1:8080`（只接受本機連線） |
| Web | `http://127.0.0.1:5173`：管理員 `/admin`、工作人員 `/staff`、受檢者 `/patient`、最佳化成效分析 `/admin/v2/scheduler-demo` |
| Android 模擬器連後端 | `http://10.0.2.2:8080/`（10.0.2.2 是模擬器看到的「這台電腦」） |
| 啟動 | `.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb` |
| 停止 | `.\tools\Stop-IntegratedSchedulingDemo.ps1` |
| 最佳化分析本機紀錄 | `<專案根目錄>\backend\.integration-private\scheduling-analytics`（不進 Git；見 §4A.4） |
| 期末展示建議規模 | 100 人（`-Cohort 100`）；10 人適合快速練習與備案 |

一套啟動方式就包含六個入口：管理員 Web、工作人員 Web、受檢者 Web、Patient App、Staff App、最佳化成效分析頁。**不需要**另外啟動分析專用後端（Codex 開發期間用過的 18091 埠與 IPv6 雙 Vite 做法已由統一啟動器取代，見 §7）。

---

## 1. 系統環境

### 1.1 必要軟體

| 軟體 | 版本 | 怎麼確認 |
|---|---|---|
| Windows PowerShell | 5.1（Windows 內建） | 開始功能表搜尋「PowerShell」 |
| JDK | 17 以上（Eclipse Adoptium／Oracle JDK 17 皆可） | `java -version` |
| Node.js | 22 LTS（20 以上可用；24 已驗證） | `node --version` |
| Git | 任意新版 | `git --version` |
| uv | 只在第一次建立求解環境時需要 | `uv --version` |
| Android Studio | 2025 以後版本，含 Android SDK 36 | 開啟 Android Studio → More Actions → SDK Manager |

求解用的 Python（CPython 3.14.0＋OR-Tools 9.15.6755）由專案腳本自動建立在 `backend\target\stage06-synthetic-runtime`，**不需要自己安裝 Python**。產品排程與最佳化分析共用這一套求解環境。

### 1.2 連接埠

| 連接埠 | 用途 |
|---|---|
| 8080 | 後端（產品 P1–P6、受檢者帳號、排程進度、最佳化分析 API 全部在這裡） |
| 5173 | Web（Vite 開發伺服器） |
| 1 | 離線 JDBC 佔位設定（不會真的連線，但必須沒有被占用） |

### 1.3 第一次使用前（每台電腦只做一次）

在檔案總管打開 `<專案根目錄>`，在網址列輸入 `powershell` 按 Enter，就會在這個資料夾開啟 PowerShell。然後複製貼上：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
git switch feature/v2-1-semester-final-integration
git log -1 --oneline
# 建立求解環境（約 2–5 分鐘）
& .\tools\Initialize-SyntheticScheduler.ps1
# 安裝 Web 依賴（約 1–3 分鐘）
Set-Location frontend; npm.cmd ci; Set-Location ..
```

預期結果：`Initialize-SyntheticScheduler.ps1` 最後印出一行 `...\venv\Scripts\python.exe`；`npm.cmd ci` 結尾出現 `added ... packages`。

`Set-ExecutionPolicy -Scope Process` 只影響目前這個視窗；之後每開一個新的 PowerShell 都先執行一次。

---

## 2. 後端與 Web

### 2.1 展示帳號是什麼

| 帳號 | 用途 | 權限 |
|---|---|---|
| 讀取帳號（例如 `demo-admin`） | 管理員／工作人員畫面登入、看排程、產生初排、**最佳化成效分析頁** | `V2_READ`＋`V2_PREVIEW`，**不能**開始／完成檢查 |
| 寫入帳號（例如 `demo-writer`） | 工作人員開始／完成檢查（P2／P3）、產生與套用重排候選（P5／P6） | `V2_READ`＋`V2_EXECUTION_WRITE`，只接受本機連線 |
| 受檢者帳號 `P001`～`P100` | 受檢者看自己的排程與下一站 | 只能看自己；看別人、總覽、站點、最佳化分析一律 403 |

- 帳號名稱與密碼**由你自己決定**，第一次啟動時腳本會問。密碼須 12～256 個英數或符號字元。
- 讀取帳號和寫入帳號不能相同；工作人員帳號不能取成 `P001` 這種格式。
- 受檢者 `P001`～`P100` 共用一個「受檢者共用密碼」，但每位受檢者是**獨立帳號**，只能看到自己的資料。
- 密碼**不會**寫進專案資料夾、Git 或日誌。加上 `-SaveCredentials` 時，會用 Windows 內建的 DPAPI 加密存在 `%LOCALAPPDATA%\HealthCheckAssistant\local-demo-credentials.xml`，只有你這個 Windows 使用者能解開，之後啟動就不用再輸入。換一台電腦要重新設定一次。

### 2.2 啟動（100 人＋Web）

```powershell
Set-Location '<專案根目錄>'
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -SaveCredentials
```

第一次會依序詢問：讀取帳號名稱、讀取帳號密碼、寫入帳號名稱、寫入帳號密碼、受檢者共用密碼（密碼輸入時畫面不顯示）。之後再啟動只要：

```powershell
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb
```

10 人練習／備案場次：把 `-Cohort 100` 改成 `-Cohort 10`。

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
[OK]   最佳化成效分析（同一個後端）
[OK]   受檢者帳號 P001（Web）
[OK]   受檢者帳號 P001（App）
[OK]   受檢者不能看總覽
[OK]   受檢者不能使用最佳化分析
[OK]   Web 已就緒
================ 本機合成展示 ================
管理員 Web：  http://127.0.0.1:5173/admin
工作人員 Web：http://127.0.0.1:5173/staff
受檢者 Web：  http://127.0.0.1:5173/patient
最佳化成效分析：http://127.0.0.1:5173/admin/v2/scheduler-demo
...
最佳化分析本機紀錄：...\backend\.integration-private\scheduling-analytics（1 份；另有 3 份內建 10 人展示紀錄）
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
它只停止啟動器自己記錄的程式（程序編號與啟動時間都要相符），**不會**依連接埠停掉其他程式。停止後合成場次會重設（排程存在記憶體），最佳化分析的本機保存紀錄**不會**消失。

### 2.6 舊的前景啟動方式（仍可用）

```powershell
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -Foreground   # 後端在目前視窗執行，Ctrl+C 停止；Web 需另外啟動
```

---

## 3. Android Studio

兩個 App 是**兩個獨立的 Android Studio 專案**，各開一個視窗。

> 開啟後確認 Android Studio 視窗上方的分支是 `feature/v2-1-semester-final-integration`、路徑在 `<專案根目錄>\mobile-app\...` 之下。若開到舊的專案資料夾，模擬器會裝到舊版 App（首頁沒有「100 人合成排程」、伺服器顯示區網 IP）。最快的修正：在專案根目錄 PowerShell 執行 §3.6 的 `adb install -r`，直接安裝本分支建好的 APK。

| | Patient App（受檢者） | Staff App（工作人員） |
|---|---|---|
| 專案資料夾 | `<專案根目錄>\mobile-app\HealthCheckPatientAndroid` | `<專案根目錄>\mobile-app\HealthCheckStaffAndroid` |
| Module | `app` | `app` |
| Build Variant | `debug`（整合展示畫面只在 Debug 版） | `debug` |
| 套件名稱 | `com.healthcheck.patient` | `com.healthcheck.staff` |
| 後端位址 | `http://10.0.2.2:8080/`（`gradle.properties` 的 `healthcheck.baseUrl`，已設定好） | 同左 |
| 進入整合展示 | 首頁按「100 人合成排程（本機展示，Debug 限定）」 | 首頁按「100 人合成排程站點作業（本機展示，Debug 限定）」 |

按鈕名稱固定寫「100 人」，後端用 `-Cohort 10` 啟動時也從同一個按鈕進入。

建議模擬器：**Pixel_3_XL（Android 16，API 36，x86_64）**。沒有的話：Device Manager → ＋ → Pixel 系列 → 系統映像選 **API 36（Google APIs, x86_64）**。App 最低支援 API 26，所以 API 34 的模擬器（例如 Pixel 6）也可以用。

### 3.1 開啟專案（每個 App 各做一次）

1. 開啟 Android Studio → **File → Open**（第一次開啟畫面是 **Open**）。
2. 選上表的資料夾（選到 `HealthCheckPatientAndroid` 這一層，裡面有 `settings.gradle.kts` 與 `gradlew.bat`；不要選裡面的 `app`）→ **OK**。
3. 問「Trust Project?」→ **Trust Project**。
4. 若問要開在「This Window」或「New Window」→ 第二個 App 選 **New Window**。

### 3.2 Gradle Sync 與 SDK

- 開啟後右下角會自動跑 Gradle Sync（第一次 3–10 分鐘）。
- 手動：**File → Sync Project with Gradle Files**（或工具列的大象圖示）。
- 成功：下方 **Build** 視窗出現 `BUILD SUCCESSFUL` 或 `Sync finished`。
- 若出現 JDK 錯誤：**File → Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK** 選 `jbr-21`（Android Studio 內建）或 JDK 17。
- 若提示找不到 SDK：**File → Settings → Languages & Frameworks → Android SDK** 確認 SDK 路徑（預設 `%LOCALAPPDATA%\Android\Sdk`），允許 Android Studio 寫入本機 `local.properties`。**不需要**修改受 Git 追蹤的 Gradle 設定或程式碼。

### 3.3 Module 與 Build Variant

- 左側 **Project** 面板頂端下拉選 **Android**，可以看到 `app` 模組。
- **View → Tool Windows → Build Variants**，`app` 的 Active Build Variant 選 **debug**。

### 3.4 啟動模擬器

**View → Tool Windows → Device Manager** → 在模擬器按 ▶。等手機畫面出現桌面。

### 3.5 執行 App

- 工具列中間的執行設定選 **app**，裝置選剛啟動的模擬器 → 按綠色 ▶ **Run 'app'**。
- 兩個 App 可以裝在**同一台模擬器**（套件名稱不同），在模擬器的「最近使用」（方形鍵）切換；也可以再開第二台模擬器各放一個。
- 模擬器裡的 `localhost` 指的是模擬器自己，所以位址一定要用 `10.0.2.2`。

### 3.6 只建置 APK（不用 Android Studio）

```powershell
Set-Location '<專案根目錄>\mobile-app\HealthCheckPatientAndroid'
.\gradlew.bat assembleDebug
Set-Location ..\HealthCheckStaffAndroid
.\gradlew.bat assembleDebug
```

APK 位置：各專案的 `app\build\outputs\apk\debug\app-debug.apk`。安裝到正在執行的模擬器：

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

也可以把 APK 檔直接拖進模擬器視窗安裝。

### 3.7 自動檢查模擬器連線與權限（選用）

```powershell
Set-Location '<專案根目錄>'
powershell -NoProfile -ExecutionPolicy Bypass -File tools\v2_1_live_integration\Test-AndroidEmulatorAccess.ps1
```

它會自己啟動 10 人後端、使用正在執行的模擬器（沒有就在背景開機），從**模擬器內部**經 10.0.2.2 呼叫讀取、P2／P3／P5／P6，確認讀取帳號與受檢者不能寫入，安裝兩個 APK 並各截一張圖，最後停止後端。結果在 `backend\target\v2_1_live_integration\f3_emulator.log`。執行前請先用 2.5 停止其他展示。

---

## 4. 完整展示流程（從什麼都沒啟動開始）

| # | 操作 | 預期結果 |
|---|---|---|
| 1 | PowerShell：`.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb` | 最後 `[OK] 全部檢查通過。`，列出四個 Web 網址 |
| 2 | Android Studio 啟動模擬器，分別 Run Patient App 與 Staff App | 兩個 App 都出現首頁 |
| 3 | Chrome 開 `http://127.0.0.1:5173/admin`，填「測試帳號／測試密碼」＝讀取帳號、「寫入帳號／寫入密碼」＝寫入帳號 → **連線至展示服務** | 顯示「待產生初始排程」、100 位受檢者 |
| 4 | 按 **產生初始排程** | 「排程進度」依序出現 排隊中 → 計算中 → 確認結果中；顯示伺服器經過時間（100 人實測約 96 秒） |
| 5 | 完成後看結果 | 「初始排程已驗算，等待套用」；Solver **OPTIMAL** 或 **FEASIBLE**、Java 驗算 **PASSED**（FEASIBLE＝時間上限內找到的可行解，未證明最佳） |
| 6 | 按 **套用於本次展示** | 「展示排程已套用」，出現排程版本 `SYN-...` |
| 7 | 另開分頁 `http://127.0.0.1:5173/patient`，P001＋受檢者共用密碼登入 | 只看到 P001 自己的排程、下一站與預計時間；版本與管理頁相同 |
| 8 | Patient App：首頁「100 人合成排程」→ 位址 `http://10.0.2.2:8080/`、代碼 P002、受檢者共用密碼 → 登入 | 顯示 P002 自己的下一站；看不到 P001 |
| 9 | Staff App：首頁「100 人合成排程站點作業」→ 位址 `http://10.0.2.2:8080/`、讀取帳號＋密碼、寫入帳號＋密碼 → 連線 | 顯示站點輸入、合成受檢者共 100 位。注意：連線時只驗證讀取帳號，寫入密碼打錯要到第一次按「開始」才會出現「寫入帳號或密碼錯誤（UNAUTHENTICATED）」；建議用 `-CopyPassword Writer` 貼上 |
| 10 | Staff App 輸入 P002 下一站的站點代碼 → **查看**，受檢者代碼填 P002 → 在 P002 那一列按 **開始**（清單可在灰色區域內上下滑動） | Staff App 該列變「進行中」並出現「完成」。Patient App 與受檢者 Web **不顯示單項「進行中」**，維持原下一站；完成後才更新已完成數、下一站與版本 |
| 11 | 同時：Web `/staff` 選 P001 下一站的站點 → P001 那列按 **開始** | 兩項同時進行；管理頁仍是同一版本（有檢查進行中時重排會延後） |
| 12 | **先完成預計結束較晚的那一項**，再完成另一項（刻意反向） | 兩項都成功；第一項完成後不重排，第二項完成後才開始重排 |
| 13 | 看管理頁「排程進度」 | 出現「重排」計算中 → 完成；新排程版本；已完成的兩項仍顯示原紀錄 |
| 14 | 看 Patient App、受檢者 Web、Staff App | 三端在數秒內都換成同一個新版本與新的下一站 |
| 15 | 管理頁「動態重排（P5／P6）」→ **產生重排候選** | 顯示候選版本、Solver、Java 驗算 PASSED、尚未套用；現行版本不變 |
| 16 | 按 **套用此候選** | 版本換成候選版本；三端一致 |
| 17 | 接著做 §4A 最佳化成效分析（不需要重新啟動） | 分析不會改變第 16 步的排程版本 |
| 18 | PowerShell：`.\tools\Stop-IntegratedSchedulingDemo.ps1`；Android Studio 按紅色方塊停止 App、關閉模擬器 | 「展示服務已停止」；Patient App 顯示自動重試，5 次後出現「重新連線」 |

> 第 12 步在 F1 修正之前會造成重排失敗（受檢者端停止顯示下一站）；現在完成順序不限。完成時間是模擬時間，系統保證它不會倒退。

---

## 4A. 最佳化成效分析（同一個後端與 Web）

分析頁比較「一般派工」與四種 OR-Tools CP-SAT 策略，用的是**獨立的合成分析情境**（10／30／50／100 人），**不會**讀寫產品排程（PlanStore）、不改變管理頁的排程版本，也不影響三端。

### 4A.1 進入

1. 管理員 Web `/admin` 捲到最下方「進階工具」按「**排程演算法分析**」，或直接開 `http://127.0.0.1:5173/admin/v2/scheduler-demo`。
2. 「測試帳號／測試密碼」填**讀取帳號**（需要 `V2_READ`＋`V2_PREVIEW`；寫入帳號與受檢者帳號不能用）→ 連線。
3. 往下捲到「**最佳化成效分析**」（若是收合狀態，按「**開啟成效分析**」）。

### 4A.2 載入歷史紀錄（不需等待，展示首選）

1. 受檢者規模選 **10 人**，在「先前實測紀錄」選「**10 人 · 最長等待暖啟動 · 第 2 次**」→ **載入實測結果**。
2. 依序點五個分頁：**成效總覽**、**策略比較**、**排程甘特圖**、**站點分析**、**求解證據**。
3. 在策略選單切換四種策略：最小總等待（`MIN_TOTAL_WAITING_TIME`）、最小完工（`MIN_MAKESPAN`）、最小最長等待（`MIN_MAX_WAITING_TIME`）、最小總逾期（`MIN_TOTAL_TARDINESS`）。
4. 甘特圖可切「依受檢者／依站點」、縮放、同步捲動；滑鼠移到色塊看完整檢查名稱與起訖時間。
5. 求解證據頁看 Solver 狀態（OPTIMAL／FEASIBLE／UNKNOWN）、最佳界限、相對差距、Java 獨立驗算與保底來源。

可載入的紀錄：3 份內建 10 人紀錄（「10 人 · 四種策略冷啟動」「10 人 · 最長等待暖啟動 · 第 1 次／第 2 次」，隨 Git 提供），加上 `backend\.integration-private\scheduling-analytics` 內的本機保存紀錄（交接包提供「10 人 · 暖啟動 · 15 秒 · 本機保存」）。

### 4A.3 即時比較（冷／暖啟動、自訂預算）

1. 受檢者規模選 10 人、求解方式選**冷啟動**或**暖啟動**、「每種策略求解預算」選 5／15／30／60／90 秒（或「沿用規模預設」；每策略上限 90 秒，四策略合計上限 360 秒）→ **執行即時比較**。
2. 「批次比較進度」顯示目前求解階段、已完成數／五個階段、實際經過時間（10 人、5 秒預算約半分鐘內完成）。
3. 「比較完成」後按**保存實驗結果**，再從「先前實測紀錄」選剛保存的那筆 → **載入實測結果**，確認歷史紀錄載入功能。
4. 同一時間只能跑一個分析工作；第二個會回 429，等前一個結束即可。

> 即時分析只在合成分析情境上求解，不會覆寫產品排程，也不會覆寫既有保存紀錄（每次保存是新的 `live-<UUID>.json`；本機最多保存 24 份、24 MB）。

### 4A.4 匯出

在結果區的匯出按鈕依序下載：**匯出 Excel**（六頁：實驗基本資訊、最佳化成效摘要、四種策略比較、站點利用率、求解與驗算證據、完整排程明細）、**匯出 CSV**（共同統計，秒數精度）、**匯出 JSON**（完整報告）、**匯出比較圖 SVG**／**匯出站點圖 SVG**、甘特圖分頁的**匯出甘特圖 SVG**。檔案在 Chrome 的「下載」資料夾。

### 4A.5 歷史實驗資料（交接包）

Codex 的原始實驗資料以 `V2_1_Analytics_Handover.zip` 交接（85 個檔案，SHA-256 `98084c5d…e3c1`），配置方式：

| 內容 | 放在哪裡 | 用途 |
|---|---|---|
| ZIP 原檔與完整解壓內容 | `<專案根目錄>\.integration-private\analytics-handover\` | 原始實驗資料保存（10／30／50／100 人冷暖實驗個別紀錄、輸入、環境、summary、結案下載檔），只供查閱，不要修改 |
| `ui-upgrade-2026-12-03\saved-reports\live-*.json` | 複製一份到 `<專案根目錄>\backend\.integration-private\scheduling-analytics\` | 分析頁可直接載入 |

兩個 `.integration-private` 目錄都被 `.gitignore` 排除，不會進 Git。換一台電腦時，把 ZIP 放到同樣位置、解壓，再把 `live-*.json` 複製到分析保存目錄即可，**檔名不可修改**；原始實驗 JSON 改名也不會變成可載入的報告。要改用其他目錄，可在後端 JVM 參數加 `-Dscheduler.analytics.savedDir=<目錄>`（一般不需要）。

---

## 5. 常見問題

| 問題 | 原因與處理 |
|---|---|
| **連接埠被占用**（`連接埠 8080 已被 java（PID 1234）使用`） | 先執行 `.\tools\Stop-IntegratedSchedulingDemo.ps1`。仍被占用代表是別的程式（例如之前在 IDE 啟動的後端，或舊的 18091／5173 分析服務），請自己關閉那個程式；啟動器不會強制停止它。查是誰：`Get-NetTCPConnection -LocalPort 8080 -State Listen \| Select OwningProcess`，再 `Get-Process -Id <PID>` |
| **找不到 Java** | 安裝 JDK 17，或在啟動時加 `-JavaHome "<JDK 資料夾>"`（例如 Android Studio 內建的 `...\Android Studio\jbr`） |
| **找不到 Python／求解環境版本不符** | 重新執行 `& .\tools\Initialize-SyntheticScheduler.ps1` |
| **尚未安裝 Web 依賴**（或分析頁 Excel 匯出失敗：找不到 exceljs） | `Set-Location frontend; npm.cmd ci` |
| **Web 無法登入** | 確認網址是 `127.0.0.1:5173` 或 `localhost:5173`（用區網 IP 開不會啟用整合展示）；帳號大小寫要正確；用 `-ShowAccounts` 看帳號名稱，`-CopyPassword` 取密碼 |
| **Web 顯示 503 FEATURE_DISABLED** | 後端不是用啟動器開的；用 2.5 停止後重新以啟動器啟動 |
| **分析頁 403** | 要用**讀取帳號**登入分析頁；寫入帳號與受檢者帳號沒有分析權限 |
| **分析頁 429** | 已有一個分析工作在跑，等它完成再送出 |
| **分析頁看不到交接的歷史紀錄** | 確認 `backend\.integration-private\scheduling-analytics\live-*.json` 存在且檔名沒改；放入後要重新啟動後端（啟動器結尾會顯示份數） |
| **Android 模擬器無法連線** | App 位址要是 `http://10.0.2.2:8080/`（不是 127.0.0.1、不是區網 IP）；後端要在執行；用 3.7 的自動檢查確認 |
| **工作人員按「開始」出現瀏覽器登入對話框或「寫入帳號或密碼錯誤（UNAUTHENTICATED）」** | 寫入密碼打錯（連線時不會先驗證寫入帳號）。對話框按「取消」→「斷開展示連線」→ `.\tools\Start-IntegratedSchedulingDemo.ps1 -CopyPassword Writer` → 重新連線時用 Ctrl+V 貼上寫入密碼 |
| **App 切到背景再回來顯示「無法連線到本機展示服務」** | Android 會限制背景 App 的網路；回到前景後 Patient App 會自動重試（最多 5 次），Staff App 按「查看」即可。持續失敗才檢查後端 |
| **工作人員無法開始／完成**（按鈕不能按或 403） | 連線時要填「寫入帳號」；讀取帳號本來就不能寫入。若錯誤是「僅允許本機測試」，代表不是從本機或模擬器連入（例如用實體手機走 Wi-Fi），本專案的展示寫入只開放本機 |
| **開始被拒 STALE_PLAN** | 只有受檢者的「下一項」能開始；或排程剛更新，重新整理後再按 |
| **受檢者無法取得排程** | 管理頁尚未「套用」初排時，受檢者看到「尚未套用」屬正常；受檢者代碼要大寫 `P001`；超出場次人數（10 人場次沒有 P011）會登入失敗 |
| **重排失敗（REPLAN_FAILED）** | 管理頁會顯示錯誤代碼並保留原排程；按「重試重排」。仍失敗時停止後重新啟動（合成資料會重設），並把 `backend\target\local-demo\backend.log` 交給開發者 |
| **展示帳號設定錯誤**（啟動時 `[失敗] 寫入帳號不能和讀取帳號相同` 等） | 依訊息修正；已儲存的錯誤帳密用 `-ResetCredentials` 清除後重新啟動 |
| **後端沒有在時間內就緒** | 看腳本列出的日誌最後 25 行；常見是第一次編譯需要下載依賴（請確認網路）或 Java 版本不對 |

---

## 6. 開發者附錄：自動化測試

```powershell
Set-Location '<專案根目錄>'
$py = "$PWD\backend\target\stage06-synthetic-runtime\venv\Scripts\python.exe"
$proto = "$PWD\backend\target\stage06-synthetic-runtime\scheduler-prototype"
# Python（含 Codex 的 baseline_dispatch／analytics_warm_start 測試）
& $py -B -m pytest -q "$proto\tests" -p no:cacheprovider
& $py -B -m unittest discover -s scheduler-offline
& $py -B scheduler-offline\generate_demo_fixtures.py --check
# Java 全回歸（離線，不連 Oracle；含 SchedulingAnalytics* 與 IntegratedDemo* 真實求解測試）
Set-Location backend; $env:DB_URL = 'jdbc:oracle:thin:@//127.0.0.1:1/UNUSED'
.\mvnw.cmd -B "-Dscheduler.dynamic.python=$py" "-Dscheduler.strategy.python=$py" "-Dscheduler.cpsat.python=$py" "-Dscheduler.cpsat.prototype=$proto" "-Dscheduler.test.python=$py" test
Remove-Item Env:DB_URL; Set-Location ..
# Web（分析非同步測試在較慢電腦上建議 --maxWorkers=2）
Set-Location frontend; npm.cmd test -- --maxWorkers=2; npm.cmd run build; Set-Location ..
# 兩個 App
Set-Location mobile-app\HealthCheckPatientAndroid; .\gradlew.bat testDebugUnitTest assembleDebug; Set-Location ..\..
Set-Location mobile-app\HealthCheckStaffAndroid; .\gradlew.bat testDebugUnitTest assembleDebug; Set-Location ..\..
# 三端 API 實測（10 人與 100 人，各自用隨機一次性帳密，自動經統一啟動器啟停後端）
powershell -NoProfile -ExecutionPolicy Bypass -File tools\v2_1_live_integration\Invoke-V21LiveIntegration.ps1
```

三端實測結果：`backend\target\v2_1_live_integration\e2e_result_10.json`、`e2e_result_100.json`。

Web 的 100 人 Excel 匯出測試（`schedulerAnalyticsExcel.test.ts`）只有在環境變數 `ANALYTICS_LARGE_REPORT` 指向 100 人**保存格式**報告時才會執行，否則依測試設定略過；交接包目前沒有這份保存格式檔案（只有 100 人 Excel 下載結果，位於交接包 `closeout-2026-12-03\downloads\integrated-scale-100-WARM.xlsx`）。

---

## 7. 本指南的來源與已取代的作法

本指南由兩份同名文件合併：

- Claude `feature/v2-client-integration` 版：統一啟動器、帳號、Android Studio、三端完整流程（本指南 §0–§6 的主體）。
- Codex `feature/scheduling-optimization-analytics` 版（2026-12-03 盤點）：分析頁與產品排程隔離的說明、Android SDK／API 34 模擬器的替代設定、分析 API 路徑（併入 §3、§4A）。

Codex 版中下列作法**已被取代**，期末展示不要再用：

| 舊作法 | 取代為 |
|---|---|
| 分析專用後端 `127.0.0.1:18091` ＋ 分析專用 Web `127.0.0.1:5173` | 同一個 8080 後端與 5173 Web（統一啟動器） |
| 跨端 Vite 另開 IPv6 `[::1]:5173` listener、跨端網址只能用 `localhost` | 單一 Vite；`127.0.0.1` 與 `localhost` 都可 |
| 單一帳號 `demo_e2e` 三端共用、受檢者用代碼不需帳密 | 讀取／寫入帳號分離；`P001`～`P100` 獨立受檢者帳號 |
| WS1 只核發確認碼、沒有獨立「進行中」 | P2 開始／P3 完成，三端都看得到「進行中」 |
| 寫死 `D:\...`、`C:\Users\USER\...` 等路徑 | 一律以 `<專案根目錄>` 與 `%LOCALAPPDATA%` 表示 |
