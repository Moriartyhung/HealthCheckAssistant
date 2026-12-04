# 本機跨端操作測試指南

盤點日期為 2026 年 12 月 3 日（臺灣）。使用 10 人合成場次測試 Web 管理端、Web 站點端與 Android Patient App 共用的排程狀態。

## 1. 版本與可驗收範圍

工作樹為 `D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics`，分支為 `feature/scheduling-optimization-analytics`，程式基準為 `719d2cf0a5a71c045745cf957420f9dd5e1ddd92`。此版本包含 PR #16 的 Android 合成接線與 PR #18 合併點。後端、Web、Python 與 Android 請全部使用這個工作樹。

| 流程 | 目前狀態 |
| --- | --- |
| 本機三角色整合展示 | Web 產生初排、Java 驗算、套用至同一個展示場次。Android Debug 可查看已套用排程。站點送出 WS2 完成後，Android 查得到最新進度與重排後下一站。 |
| 獨立的「開始檢查」同步 | Web 的 WS1 是資格判斷，只核發確認碼。App 的待檢、進度和下一站應維持原狀。展示後端於 WS2 才一併記錄模擬開始和完成，因此沒有單獨可觀測的「進行中」階段。 |
| 最佳化成效分析 | `/admin/v2/scheduler-demo` 的分析區使用 `/api/v2/scheduler-demo/analytics/*`，結果可比較、保存、匯出。站點及 Android 讀取的是 `/api/v2/scheduler-demo/integrated/*` 的已套用排程。載入歷史或執行分析都不會改變整合展示版本。 |
| 正式 V2.1 產品作業 | 目前無法驗收正式受檢者個人登入、正式場次排程啟用，以及獨立開始／完成後的 App 同步。本機展示使用合成帳號與記憶體排程。P1–P4 的既有 Oracle 測試路徑有專用啟用條件，A1 目前是契約清單。須等 Claude 的 A1／A2、P5／P6 與前後端接線成果整合，再用同一個新版驗收。 |

## 2. 啟動順序與連接埠

| 順序 | 服務 | 位址 |
| --- | --- | --- |
| 已在運作 | 最佳化分析展示，保留原服務 | `127.0.0.1:5173` Web、`127.0.0.1:18091` 後端。現有 Web 啟動設定關閉三角色模式。 |
| 1 | 跨端 Spring Boot（10 人合成） | `127.0.0.1:8080`，`v2-local-dev` |
| 2 | 跨端 Vite | 監聽 IPv6 `[::1]:5173`，瀏覽器使用 `http://localhost:5173`，由專案 Vite 設定代理至 `127.0.0.1:8080`。 |
| 3 | Android Emulator | App 連線 `http://10.0.2.2:8080/` |

Oracle、資料庫初始化、MSW 及其他服務都不必啟動。啟動器為合成展示配置拒絕 JDBC 的資料來源，排程保存在記憶體。Python 由 Spring Boot 在求解時啟動子程序。本機已核對 JDK 17.0.12、Node 24.11.0、CPython 3.14.0 與 OR-Tools 9.15.6755。

兩個 Vite listener 使用不同 loopback 位址共用 5173。後端只接受 `http://localhost:5173` 和 `http://127.0.0.1:5173` 作為 Web 寫入來源。本指南固定使用 `localhost` 連跨端前端，原分析頁繼續使用 `127.0.0.1`。直接把瀏覽器網址改成 `[::1]` 或 5174 會不符合來源檢查。

### PowerShell 視窗 A｜跨端後端

~~~powershell
Set-Location 'D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics'
git status --short --branch
git rev-parse HEAD
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
& "$env:JAVA_HOME\bin\java.exe" -version
$pythonPath = '.\backend\target\stage06-synthetic-runtime\venv\Scripts\python.exe'
$python = if (Test-Path -LiteralPath $pythonPath) {
    (Resolve-Path -LiteralPath $pythonPath).Path
} else {
    & .\tools\Initialize-SyntheticScheduler.ps1
}
& .\tools\Start-IntegratedSchedulingDemo.ps1 -Python $python -Cohort 10
~~~

依提示輸入帳號 `demo_e2e`，再自行設定至少 12 個 ASCII 字元的本機密碼。三端使用同一組。待 Spring Boot 啟動 8080 後保留此視窗。既有 Python 已驗證可用，首次建立環境才需透過初始化腳本下載依賴。8080 若被占用，先辨識占用來源，勿把 App 接到其他版本的後端。

### PowerShell 視窗 B｜跨端 Web

~~~powershell
Set-Location 'D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics\frontend'
if (-not (Test-Path -LiteralPath '.\node_modules\vite\package.json')) {
    npm.cmd ci
    if ($LASTEXITCODE -ne 0) { throw '安裝前端依賴失敗' }
}
$env:VITE_USE_MSW = 'false'
$env:VITE_API_BASE_URL = ''
$env:VITE_SCHEDULER_INTEGRATED_ENABLED = 'true'
$crossDeviceVite = @"
import { createServer } from "vite";
const app = await createServer({
  cacheDir: "node_modules/.vite-cross-device",
  server: { host: "::1", port: 5173, strictPort: true }
});
await app.listen();
app.printUrls();
"@
$crossDeviceVite | node --input-type=module -
~~~

可用第三個 PowerShell 核對。第一行應回 `::1 200`。第二行提示輸入剛設定的密碼，應回合成場次 JSON。

~~~powershell
curl.exe --noproxy '*' -sS -o NUL -w "%{remote_ip} %{http_code}\n" 'http://localhost:5173/admin'
curl.exe --noproxy '*' -fsS -u demo_e2e 'http://localhost:5173/api/v2/scheduler-demo/integrated'
~~~

若第一行顯示 `127.0.0.1`，或頁面沒有「本機合成場次」，檢查 IPv6 listener 和 localhost 解析。若寫入回 403，核對瀏覽器網址精確為 `http://localhost:5173`，並重新連線。結束時只需在這次另開的兩個終端按 Ctrl+C；重啟跨端後端會重置該合成場次。

## 3. Android Studio 初次操作

1. 開啟 Android Studio，從歡迎畫面按 **Open**，選取 **`D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics\mobile-app\HealthCheckPatientAndroid`**。這一層有 `settings.gradle.kts` 和 `gradlew.bat`，專案名稱為 `HealthCheckPatientAndroid`。
2. 在 **Settings → Languages & Frameworks → Android SDK** 確認 SDK 路徑為 `C:\Users\USER\AppData\Local\Android\Sdk`。本機已有 Android SDK Platform 36、Emulator、Platform-Tools 及 API 34 Google APIs x86_64 映像。編譯使用 36，App 最低支援 26，因此既有 API 34 模擬器可用。
3. 在 **Settings → Build, Execution, Deployment → Build Tools → Gradle** 選專案 Gradle Wrapper（8.14.3），Gradle JDK 可指定 `C:\Program Files\Java\jdk-17`。執行 **Sync Project with Gradle Files**。若 IDE 提示 SDK 路徑，允許它寫入本機 `local.properties` 即可。無須修改受 Git 追蹤的 Gradle 設定或程式碼。
4. 在 **Tools → Device Manager** 啟動既有的 **Pixel 6**（AVD `Pixel_6`）。若清單沒有，從 **Create Device → Pixel 6 → API 34 Google APIs x86_64** 建立。
5. 在 **Build Variants** 選 `:app` 的 `debug`。工具列選 **app** 和 **Pixel 6**，按綠色 **Run**。若沒有組態，可在 **Run → Edit Configurations → + → Android App** 選 `:app` 及預設 Activity。App 套件為 `com.healthcheck.patient`。
6. App 首頁按 **「100 人合成排程」**。這個名稱固定，後端選 10 人也從此處進入。在展示服務位址輸入 `http://10.0.2.2:8080/`。`10.0.2.2` 是模擬器通往 Windows loopback 的別名，模擬器內 `localhost` 指的是模擬器本身。使用這個 Debug 入口連線，不走首頁 V1 病歷號查詢、獨立 V2 Demo 或 Release 版。

若想以 PowerShell 建置及執行，先啟動 Pixel 6，並確認只有一台模擬器連線。

~~~powershell
Set-Location 'D:\HealthCheckAssistant_V1_Latest\scheduling-optimization-analytics\mobile-app\HealthCheckPatientAndroid'
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$env:ANDROID_HOME = 'C:\Users\USER\AppData\Local\Android\Sdk'
.\gradlew.bat :app:assembleDebug
if ($LASTEXITCODE -ne 0) { throw 'Patient Debug APK 建置失敗' }
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
& $adb devices
& $adb -e install -r '.\app\build\outputs\apk\debug\app-debug.apk'
if ($LASTEXITCODE -ne 0) { throw 'APK 安裝失敗，請確認模擬器連線' }
& $adb -e shell am start -n 'com.healthcheck.patient/.MainActivity'
~~~

## 4. 帳號、受檢者及站點

| 角色 | 入口 | 帳號 |
| --- | --- | --- |
| Web 管理端 | [localhost:5173/admin](http://localhost:5173/admin) | `demo_e2e` 與啟動時設定的密碼 |
| Web 站點端 | [localhost:5173/staff](http://localhost:5173/staff) | 同一組。新分頁可能需重登。 |
| Android Patient | 「100 人合成排程」、`http://10.0.2.2:8080/` | 同一組。登入後輸入合成代碼。 |
| Web 受檢者（交叉對照） | [localhost:5173/patient](http://localhost:5173/patient) | 同一組。選同一個合成代碼。 |

合成受檢者為 `P001` 至 `P010`，各代碼沒有個人帳密。第一輪用 `P001`，可用 `P002` 核對完成紀錄是否隔離。實際站點請以 App 顯示的下一站代碼為準。

| 代碼 | 站點 | 代碼 | 站點 |
| --- | --- | --- | --- |
| S001 | 合成抽血站 | S005 | 合成心電圖站 |
| S002 | 合成視力站 | S006 | 合成影像檢查站 |
| S003 | 合成身高體重站 | S007 | 合成超音波站 |
| S004 | 合成血壓站 | S008 | 合成聽力站 |

## 5. 操作步驟與預期結果

| 步驟 | 操作 | 預期 |
| --- | --- | --- |
| 1 | 管理端登入，在「展示排程」按「產生初始排程」。等 Java 驗算通過，再按「套用於本次展示」。 | 候選先顯示「等待套用」。套用後顯示「展示排程已套用」與目前版本，10 人共 39 項。記下版本。 |
| 2 | App 以展示帳密連線，在「合成受檢者代碼」輸入 `P001` 並按「查看」。 | 顯示 P001，本機合成標記與進度。全新場次應為 0 項完成。 |
| 3 | 在管理端篩選 P001，比對 App 排程版本與下一站、檢查名稱及預計時段。 | 套用後兩端一致。若 App 已在等待，下一次輪詢會帶入安排。 |
| 4 | Web 站點輸入病歷號 `P001` 並查詢，在「站點代碼」填 App 的下一站，按「判斷是否可進行檢查」。 | 正確站點顯示「允許檢查」與確認碼。填入錯站時會拒絕。 |
| 5 | 約等兩次 App 輪詢，暫時不按完成。 | App 仍顯示原進度及下一站。這是 WS1 資格確認的預期結果，獨立進行中狀態留待正式接線。 |
| 6 | Web 站點按「確定完成此站點」一次。 | Web 顯示完成成功。App 輪詢後已完成數增加 1，該項目移入已完成。重排期間可能暫停下一站。 |
| 7 | 等管理端回到「展示排程已套用」，再查看 App。 | 兩端版本更新，App 顯示剩餘的下一項檢查和預計時段。下一項應與已完成項目不同，站點可能相同。若無剩餘項目，App 顯示已完成。 |
| 8 | 選 `P002`，或在 Web 受檢者頁對照 `P001`。 | P002 的完成數不受 P001 操作影響。Web 與 App 查同一人時版本一致。 |

Android 展示頁選定受檢者後約每 2 秒輪詢。重排失敗時，完成紀錄保留且暫停下一站，由管理端按「重試重排」。測試時可記錄受檢者、站點、錯誤代碼和前後版本。

## 6. 已確認的驗證證據

- 既有 18091 的整合狀態、Android 合成名錄及 P001 查詢回 HTTP 200。這是唯讀查詢，未變更展示狀態。
- 本機實測兩個 Vite listener 並存，`localhost:5173` 連到 `::1` 且三角色開關開啟，`127.0.0.1:5173` 仍是原來的分析服務。已結束臨時 IPv6 listener，使用者可照指南啟動自己的實例。
- `IntegratedMobileApiTest` 用 10 人合成資料及真實 Python 求解器通過 2 項測試，涵蓋 Web 初排套用、Android API 讀取、站點完成和重排後共同版本。該測試的站點寫入走 Android API，與 Web WS1／WS2 呼叫同一服務。此次未代替使用者執行 Android Studio 建置或模擬器操作。
- [既有 Claude 交接手冊](../../HANDOFF_TO_CLAUDE.md) · [Android README](../../../mobile-app/README.md) · [V2.1 A1 清單](v2_1_a1_api_alignment_list.md) · [V2.1 整合計畫](v2_1_product_completion_plan.md)
