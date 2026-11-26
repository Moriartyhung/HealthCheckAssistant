# HealthCheckAssistant 交接給 Claude

專題展示健檢受檢者、站點工作人員與管理端的協作，並用合成資料驗證多人共用站點、初排與完成事件後的重排。後續兩項開發是 100 人排程與 Android API 接線，建議使用不同功能分支。先在原 Repository 的 main 建立基準：

~~~powershell
git clone https://github.com/Moriartyhung/HealthCheckAssistant.git
Set-Location .\HealthCheckAssistant
git switch main
git pull --ff-only origin main
git switch -c feature/cohort-100
# Android 工作另從 main 建立 feature/android-api-integration
~~~

走功能分支 → Commit → Push → PR → 審核 → Merge。原 Repository 是 Moriartyhung/HealthCheckAssistant，組員以自己的 Collaborator 身分操作。

## 目前成果與專案位置

| 位置 | 已有功能 |
| --- | --- |
| `backend/` | Java 17、Spring Boot。V1 Patient／Next／Admin／WS1／WS2；V2 規則、場次與有授權範圍的 Visit／Task 唯讀。Stage 05／06 的 Draft、Python 子程序轉接、獨立 Java 驗算及展示 API 位於 `backend/src/main/java/com/healthcheckassistant/v2/scheduling/`。 |
| `scheduler-offline/` | Stage 05 策略、動態求解、分析與合成 Fixture 產生器。CP-SAT 初排原型鎖定 `daed618c771807c2d51896226f9ced43f5cca4b9`，取自同一 Repository 的 `feature/v2-ortools-prototype`，套用既有 `stage03b-model.patch`、`stage03c-hooks.patch`。 |
| `frontend/` | React、TypeScript、Vite、MSW。`/admin`、`/patient`、`/staff` 共用一個 10 人合成場次。管理端進階工具連到 `/admin/v2/scheduler-demo`，獨立分析策略、甘特圖、求解與驗算指標。V2 規則、場次及受檢者作業可由 `/admin/v2`、`/admin/v2/sessions`、`/admin/v2/visits` 直接開啟。 |
| `mobile-app/` | `HealthCheckPatientAndroid`（`com.healthcheck.patient`）及 `HealthCheckStaffAndroid`（`com.healthcheck.staff`）。各自獨立 Gradle／Kotlin／Compose 專案，Retrofit API 在 `app/src/main/java/` 各自套件內的 `data/api` 與 `v2/data/remote`。 |

10 人功能提交為 `a3c6921`，側欄與管理端入口整理為 `0404a3b`。Stage 06 已有合成端到端四情境及 Java 可信來源唯讀轉接層，正式 Oracle 權威資料接線與受控驗收仍受限。`06D-2`、`06B`、`5D-2` 均為 **BLOCKED**。

## Windows 安裝及 10 人展示

安裝 Git、Windows PowerShell、tar、JDK 17、uv、Node.js 22.12+（建議 24 LTS）及隨 Node 的 npm。第一次須可讀 GitHub，並可取得 uv 的 CPython 3.14.0、PyPI 鎖定 wheels、Maven 依賴及 npm 套件。Maven Wrapper 為 3.9.11，Solver 鎖定 OR-Tools 9.15.6755。各終端命令以 Clone 根目錄為起點。

後端 PowerShell：

~~~powershell
$env:JAVA_HOME = Read-Host 'JDK 17 安裝根目錄'
& "$env:JAVA_HOME\bin\java.exe" -version
$python = & .\tools\Initialize-SyntheticScheduler.ps1
& .\tools\Start-IntegratedSchedulingDemo.ps1 -Python $python
~~~

初始化會從 Git 物件匯出固定原型，缺物件時從 origin 取得既有原型分支。原型、補丁後的程式、依賴與 venv 都會重建至忽略的 `backend/target/stage06-synthetic-runtime/`。可以改傳自己準備的 `-Python` 絕對路徑，該環境須能匯入已套既有補丁的原型及鎖定套件。若不設 `JAVA_HOME`，啟動器可用 `-JavaHome` 指定。依提示設定本機展示帳密，勿寫入檔案。服務在 `127.0.0.1:8080`，只啟用本機展示設定，JDBC 一律拒絕。

前端 PowerShell：

~~~powershell
Set-Location .\frontend
npm.cmd ci
$env:VITE_USE_MSW = 'false'
$env:VITE_API_BASE_URL = ''
$env:VITE_SCHEDULER_INTEGRATED_ENABLED = 'true'
npm.cmd run dev
~~~

1. 開啟 [管理端](http://127.0.0.1:5173/admin)，輸入本機帳密，產生初排並在 Java 驗算通過後套用。P001～P010 共 39 項，S001 抽血站由 10 人共用，容量為 1。
2. 到 [受檢者端](http://127.0.0.1:5173/patient) 選 P001、查看進度與下一站。到 [工作人員端](http://127.0.0.1:5173/staff) 查 P001 與該站，執行 WS1／WS2。
3. 等新版排程套用後，查 P002 的新下一站，再完成一項。管理端應顯示 P001 1/3、P002 1/4，其餘仍為零。重排失敗會保留完成事件並暫停下一站指引，可由管理端重試。
4. 各終端按 Ctrl+C 停止，後端重啟會重設資料；加 `-SinglePatient` 可啟用原單人三項展示。

純 Web Mock 使用新終端，從 `frontend/` 執行 `npm.cmd run dev:mock`，走同樣三個網址。先停止占用 5173 的舊前端。Mock 資料在同一瀏覽器分頁內共用，重整重設，不需要 Spring Boot 或 Oracle。獨立 Stage 05 分析可在整合展示後端運行時直接開啟 [演算法分析](http://127.0.0.1:5173/admin/v2/scheduler-demo)，使用獨立展示情境。

## 開發前回歸

從 Clone 根目錄執行。下列 Maven 測試使用合成資料、Mock 或離線替身，勿掛載正式 Oracle 設定。建議用新的 PowerShell，先清除既有資料庫與 Spring 設定。

~~~powershell
$env:JAVA_HOME = Read-Host 'JDK 17 安裝根目錄'
$python = & .\tools\Initialize-SyntheticScheduler.ps1
$prototype = (Resolve-Path .\backend\target\stage06-synthetic-runtime\scheduler-prototype).Path
& $python -B -m pytest -q (Join-Path $prototype 'tests') -p no:cacheprovider
& $python -B .\backend\src\test\benchmark\test_stage03_model.py
& $python -B -m unittest discover -s scheduler-offline
& $python -B .\scheduler-offline\generate_demo_fixtures.py --check
Get-ChildItem Env: | Where-Object Name -Match '^(DB_|SPRING_DATASOURCE_|SPRING_PROFILES_|SPRING_APPLICATION_JSON$|PYTHONPATH$|PYTHONHOME$)' | ForEach-Object { Remove-Item "Env:$($_.Name)" }
$env:DB_URL = 'jdbc:oracle:thin:@//127.0.0.1:1/UNUSED'
Push-Location .\backend
.\mvnw.cmd -B "-Dscheduler.dynamic.python=$python" "-Dscheduler.strategy.python=$python" "-Dscheduler.cpsat.python=$python" "-Dscheduler.cpsat.prototype=$prototype" "-Dscheduler.test.python=$python" '-Dscheduler.dynamic.benchmark=true' test
Pop-Location
Push-Location .\frontend
npm.cmd ci
npm.cmd test
npm.cmd run build
Pop-Location
~~~

功能基準為 Java 1,340 通過、1 個選用初排 benchmark 跳過，Python 492/492，Stage 05 動態 12/12，Stage 06 合成 4/4，前端 259 通過、1 個實際後端測試預設跳過。該測試可在全新 10 人後端啟動後，以本機展示帳密設定 `HC_SYNTHETIC_ROLES_PORT`（預設 8080）、`HC_SYNTHETIC_ROLES_USER`、`HC_SYNTHETIC_ROLES_PASSWORD` 並於 `frontend/` 執行 `npm.cmd test -- src/pages/integrated/IntegratedDemoWorkspace.test.tsx -t 'reads the real Python'`。測後關閉該終端以清除臨時環境變數。

交接稽核使用從 GitHub 複製的乾淨工作目錄，加入待合併功能提交後，由初始化腳本下載 CPython、匯出原型、安裝套件並重建環境。Java、Python、前端上述基準已驗證。預設 8080 在稽核主機已有服務，因此三角色端到端使用同一隔離設定、另設本機 18080 驗證。兩個 Android Gradle 專案都在 SDK 位置檢查停止，APK、模擬器及真機連線需在安裝 SDK 的環境驗證。

## A. 100 人排程

- 現有展示目錄 `DemoScenarioCatalog` 上限 50 位、250 任務、500 候選，動態 `dynamic_contract.py` 的 visits／位置觀測 50、tasks／基準指派／執行歷史 250、候選 500。Java `DynamicReplanFlow` 和展示子程序有 512,000 bytes 的相應輸入／回應門檻。須分別量測原始與 prepared Draft、候選及回應大小，保持 Java／Python 契約相容及超限拒絕。
- 現有展示單 worker、5 秒求解預算／12 秒 Java 子程序預算。10 人動態展示接受通過 Java 驗算的 `FEASIBLE` 或 `OPTIMAL`，保留單人政策。沒有可用解、驗算拒絕、逾時及過期時不可套用。歷史 100 人／400 任務基準使用不同目標，10、30、60 秒有 Java 接受的 `FEASIBLE`，5 秒案例因 checker 拒絕。100 人每人 5～8 項、完成事件後的全場重排仍待實測。逐次記錄輸入大小、求解／往返時間、狀態、Java 驗算、原因及峰值記憶體。詳見 [既有基準](v2/integration/v2_1_cpsat_benchmark.md)。
- 重用固定種子生成、初排＋驗算及動態 Draft。站點容量按 offering 的資源需求及開放時窗對全場計算，前置與移動限制應保留。以 `visitId` 與 `taskId`／occurrence 隔離受檢者，WS1 確認碼須綁定受檢者、檢查、站點和計畫版本，WS2 完成只能記一次。
- 重排使用同場所有未完成需求、每人位置、可用時點、完成歷史、已知固定占用。採用新版前重核基準與觀測 revision。失敗保持已完成紀錄，停止提供舊指引。目前 WS1 只判斷資格，展示逐筆模擬 WS2，沒有多站的實際開始事件。若加入同時在做，須先建模及驗證進行中占用。
- 保留 `SYNTHETIC / NOT_PUBLISHED`。展示候選、套用與重試只更新本機記憶體。Oracle 正式來源、寫入、發布與封鎖項目需獨立授權驗收。

## B. Android App 與 API

Android Studio 分別開啟兩個 App 根目錄。Gradle Wrapper 8.14.3、AGP 8.13.0、Kotlin 2.2.20、JVM 17、compile／target SDK 36、最低 API 26。從 SDK Manager 安裝 Android SDK Platform 36、Build Tools 36.0.0、Platform Tools。用 Emulator 時另裝 Emulator 及系統映像。由 IDE 產生各專案的 `local.properties`，或設定 `ANDROID_HOME`。Gradle 可使用自己的快取，首次需要 Google Maven、Maven Central 與 Gradle 發行站。

~~~powershell
foreach ($app in 'HealthCheckPatientAndroid', 'HealthCheckStaffAndroid') {
    Push-Location (Join-Path .\mobile-app $app)
    try {
        .\gradlew.bat testDebugUnitTest assembleDebug
        if ($LASTEXITCODE) { throw "Android build failed: $app" }
    } finally { Pop-Location }
}
~~~

APK 在各 App 的 `app/build/outputs/apk/debug/app-debug.apk`。預設 Debug 連線位址為 `http://10.0.2.2:8080/`，可在 App 的「伺服器設定」切換，或在 Gradle 用 `-Phealthcheck.baseUrl=…` 覆寫。已有偏好時需在 App 改值。HTTP 僅 Debug，Release 需 HTTPS。Android 專案使用自己的 Debug V2 合成資料，兩個 App 的現有 Demo 狀態各自在記憶體。

| 範圍 | 後端已有 | Android 仍需完成 |
| --- | --- | --- |
| V1 受檢者 | `GET /api/patients/{patientId}/exams`、`GET /api/patients/{patientId}/next` | Retrofit 已串接這兩個 V1 路徑。用核准的測試服務做真機回歸。 |
| V1 工作人員 | `POST /api/ws1/check`（JSON `patientId`、`stationId`），`POST /api/ws2/complete`（JSON `code1`） | Retrofit 已串接。純 Web Mock 及 Stage 05 展示後端不提供相同共享資料，不能用 V1 URL 取得整合展示排程。 |
| 10 人展示 | `GET /api/v2/scheduler-demo/integrated`，同前綴 POST `/initial`、`/apply`、`/ws1`、`/ws2`、`/retry`。請以 `IntegratedDemoController` 與 Web `v2SchedulerIntegratedDemoApi.ts` 為準。WS1 傳 `X-HC-Demo-Patient`、`X-HC-Demo-Station`、`X-HC-Demo-Plan-Version`，WS2 另傳 `X-HC-Demo-Code`。Web 變更需要 `GET /api/v2/scheduler-demo/csrf` 並帶 cookie、CSRF 及符合本機 Origin。 | 兩個 App 尚無整合展示 API 客戶端。先重用既有 DTO 架構與測試替身，另設 Android 合成模式。待核准接線方案後才做跨端連線，保留本機 Web Basic／CSRF、loopback 及正式隔離。 |
| 正式 V2 | `GET /api/v2/sessions/{sessionId}/visits`、`GET /api/v2/visits/{visitId}/tasks` 已有受權限／scope 限制的唯讀後端。場次與規則唯讀也已有。Android Retrofit 宣告的 execution 讀取、check-in／queue／start／complete／abort 目前仍未提供相應的正式 HTTP 流程。 | `V2AuthProvider` 缺核定認證時 fail-closed。需要核定 Mobile 認證、受檢者 scope、可信站點身分與後端契約。勿以本機測試帳密代替。 |

### 模擬器與實體裝置

- Android Studio Emulator 在同一 Windows 主機使用 `10.0.2.2` 存取 Windows loopback。可用來測試已批准的開發端點。能連上 TCP 不代表 Android 已具備整合展示的認證與 CSRF 接線。 [Android 模擬器網路](https://developer.android.com/studio/run/emulator-networking-address)
- USB 真機需 Platform Tools、USB 偵錯和裝置授權。針對已核准的本機測試服務，可用 `adb devices` 確認連線，再執行 `adb reverse tcp:8080 tcp:8080`，在 Debug App 使用 `http://127.0.0.1:8080/`，測後執行 `adb reverse --remove tcp:8080`。 [Android USB 轉接](https://developer.android.com/develop/ui/views/layout/webapps/access-local-server)
- LAN 真機需要同一可達的測試網、核准的測試服務 LAN 位址或 DNS、允許該服務埠的 Windows 防火牆規則。現有整合展示維持 loopback，正式 App 使用核定 HTTPS 位址，勿將本機展示對外開放。

`backend/target`、`node_modules`、`dist`、Android SDK／Gradle 快取、APK、測試日誌和本機密碼均由各機重建。`database/` 的 SQL 與已追蹤技術文件供查閱。交接不需要連 Oracle、執行 DDL／DML 或解除 `06D-2`／`06B`／`5D-2`。
