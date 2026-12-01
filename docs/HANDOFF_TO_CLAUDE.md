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
| `frontend/` | React、TypeScript、Vite、MSW。`/admin`、`/patient`、`/staff` 共用一個合成場次（預設 10 人，啟動腳本 `-Cohort 30／50／100` 可切換）。管理端進階工具連到 `/admin/v2/scheduler-demo`，獨立分析策略、甘特圖、求解與驗算指標。V2 規則、場次及受檢者作業可由 `/admin/v2`、`/admin/v2/sessions`、`/admin/v2/visits` 直接開啟。 |
| `mobile-app/` | `HealthCheckPatientAndroid`（`com.healthcheck.patient`）及 `HealthCheckStaffAndroid`（`com.healthcheck.staff`）。各自獨立 Gradle／Kotlin／Compose 專案，Retrofit API 在 `app/src/main/java/` 各自套件內的 `data/api` 與 `v2/data/remote`。 |

10 人功能提交為 `a3c6921`，側欄與管理端入口整理為 `0404a3b`。100 人整合動態排程在 `feature/cohort-100`（見 A 節）。Stage 06 已有合成端到端四情境及 Java 可信來源唯讀轉接層，正式 Oracle 權威資料接線與受控驗收仍受限。`06B` 為 **BLOCKED**（暫時凍結）；`5D-2`（2026-12-01 14:03）與 `06D-2`（2026-12-01 16:15）已人工核准 **PASS／CLOSED**（見 `docs/v2/integration/v2_1_stage06d5d2_r2_closure.md`、`docs/v2/integration/v2_1_stage06d2_closure.md`）。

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

功能基準為 Java 1,351 項執行、0 失敗、3 項跳過（1 個選用初排 benchmark，及 2 個須另設 `-Dscheduler.cohort.python` 的實際規模測試，見 A 節），Python 原型 481、Stage 03 1、`scheduler-offline` 14 項全數通過，Stage 05 動態 12/12，Stage 06 合成 4/4，前端 261 通過、1 個實際後端測試預設跳過。該測試可在全新 10 人後端啟動後，以本機展示帳密設定 `HC_SYNTHETIC_ROLES_PORT`（預設 8080）、`HC_SYNTHETIC_ROLES_USER`、`HC_SYNTHETIC_ROLES_PASSWORD` 並於 `frontend/` 執行 `npm.cmd test -- src/pages/integrated/IntegratedDemoWorkspace.test.tsx -t 'reads the real Python'`。測後關閉該終端以清除臨時環境變數。

交接稽核使用從 GitHub 複製的乾淨工作目錄，加入待合併功能提交後，由初始化腳本下載 CPython、匯出原型、安裝套件並重建環境。Java、Python、前端上述基準已驗證。預設 8080 在稽核主機已有服務，因此三角色端到端使用同一隔離設定、另設本機 18080 驗證。兩個 Android Gradle 專案都在 SDK 位置檢查停止，APK、模擬器及真機連線需在安裝 SDK 的環境驗證。

## A. 100 人整合動態排程（`feature/cohort-100`，待 PR 合併）

100 位合成受檢者真正參與同一場初排與每次完成後的全場重排：管理端初排 → Java 驗算 → 套用 → 受檢者端下一站與預計時間 → 工作人員端 WS1／WS2 → 完成事件 → Python CP-SAT 重排全場剩餘檢查 → Java 驗算與版本檢查 → 三角色讀同一新版。

### 兩組上限不可混用

| 範圍 | 受檢者 | 任務 | 候選 | 位元組 | 求解時間 |
| --- | ---: | ---: | ---: | ---: | --- |
| Stage 05 獨立分析頁 `/admin/v2/scheduler-demo`（`DemoScenarioCatalog.Limits.ANALYSIS`、`SchedulerDemoConfiguration.ANALYSIS_LIMITS`） | 50 | 250 | 500 | 512,000（fixture／子程序輸入與輸出） | fixture ≤ 5 秒，子程序 12 秒 |
| 三角色整合展示初排 fixture（`DemoScenarioCatalog.Limits.INTEGRATED`） | 100 | 800 | 1,000 | 1,200,000（fixture 檔） | fixture ≤ 90 秒 |
| 動態重排契約 `hc-scheduler-dynamic/0.1`（Java `DynamicReplanFlow.MAX_*`＝Python `dynamic_contract.MAX_*`，由 `DynamicContractLimitsTest` 比對） | 100 | 800 | 2,000 | 2,000,000（Draft 與回覆） | `wallTimeSec` 1～30 秒、`numWorkers` 必須為 1 |
| 整合展示子程序（`SchedulerDemoConfiguration.INTEGRATED_LIMITS`） | — | — | — | 輸入／輸出各 2,000,000，stderr 32,000 | 見下表 |

超過任一上限一律拒絕（Java `INPUT_INVALID`／fixture 載入失敗、Python `INPUT_INVALID`），由 `IntegratedCohortFixtureTest`、`DynamicContractLimitsTest`、`scheduler-offline/test_dynamic_limits.py` 驗證。地平線仍為 14,400 秒。

### 求解時間預算

| 場次（`-Cohort`） | Fixture | 初排 CP-SAT／Java 子程序上限 | 重排 CP-SAT／Java 子程序上限 |
| --- | --- | --- | --- |
| 1（`-SinglePatient`） | `integrated-workflow` | 5／20 秒 | 5／20 秒 |
| 10（預設） | `integrated-cohort-10` | 5／20 秒 | 5／20 秒 |
| 30 | `integrated-scale-030` | 10／25 秒 | 10／25 秒 |
| 50 | `integrated-scale-050` | 20／35 秒 | 20／35 秒 |
| 100 | `integrated-scale-100` | 90／105 秒 | 10／25 秒 |

Java 子程序上限＝CP-SAT 上限＋固定 15 秒（`IntegratedDemoFixture.Cohort.TRANSPORT_MARGIN`）。初排沿用原型，單一 worker；在參考 Windows 機器上 100 人約 60 秒才有第一個可行解，30 秒為 UNKNOWN，故設 90 秒。重排在待排任務 ≥ 250 時，以上一版已驗算排程整體平移過重排時點作為 CP-SAT hint（`dynamic_replan.WARM_START_MIN_TASKS`）；模型、硬約束與目標不變。無 hint 時 100 人 30 秒為 UNKNOWN，有 hint 時 10 秒與 30 秒結果相同。上限是在參考機器量得，較慢機器可能回 UNKNOWN，此時依下述失敗處理，不會套用。

### FEASIBLE 套用條件與失敗處理

- 初排：只有 Java `OfflineStrategyValidator`（含 `SchedulerIndependentResultValidator` 的跨受檢者站點容量、前置與路徑檢查）通過後才進入 `INITIAL_READY`；`apply` 另須帶相同的候選版本。
- 重排：多人場次的 `objectivePolicy.acceptFeasible=true`，`OPTIMAL` 或 `FEASIBLE` 皆須通過 `DynamicReplanVerifier`（含 `capacityConflict`）、候選全集比對及基準／觀測 revision 檢查後才換版；單人展示維持只接受 `OPTIMAL`。畫面以「FEASIBLE（可行解，未證明最佳）」標示，不宣稱最佳。
- 驗算拒絕 `CHECK_FAILED`、Solver 不可用 `SOLVER_ERROR`、逾時 `SOLVER_TIMEOUT`、無解 `INFEASIBLE`／`UNKNOWN`、回覆過期（重排期間版本或觀測 revision 變更）：保留完成紀錄與原版本，不套用、不顯示下一站，WS1 回 `PLAN_NOT_ACTIVE`，管理端可重試。過期版本、錯誤站點、跨受檢者或已使用的確認碼分別回 `STALE_PLAN`、資格不符、`CONFIRMATION_MISMATCH`、`CODE_ALREADY_USED`。

### 合成 Fixture

| 檔案（`backend/src/main/resources/scheduler-demo-fixtures/`） | 大小（bytes） | 受檢者／必要檢查 | 用途 |
| --- | ---: | --- | --- |
| `integrated-scale-010.json` | 129,247 | 10／67 | 規模基準的 10 人點（與 30／50／100 同一產生器，供比較） |
| `integrated-scale-030.json` | 312,936 | 30／192 | `-Cohort 30` 展示及規模基準 |
| `integrated-scale-050.json` | 535,028 | 50／329 | `-Cohort 50` 展示及規模基準 |
| `integrated-scale-100.json` | 1,067,367 | 100／632 | `-Cohort 100` 展示、正確性與規模基準 |

來源為 `backend/src/test/benchmark/benchmark.py` 的 `generate_integrated`（`SYN-INTEGRATED-R2`，資料種子 `20261118 + 2 × 人數`），範本為 `shared-contract-fixtures/hc-scheduler-0.2/F01/normal.json`。每人 4 項共同必要檢查加 1～4 項必要加選（5～8 項），另 1 項選做為 `EXCLUDED`：原型沒有可信的選做證據來源，故選做只顯示、不排入；動態 Draft 以 `NOT_SELECTED`、`required=false`、`PENDING` 表示，不產生候選。站點容量依該規模的實際負載以 45% 使用率計算（100 人 12 站共 28 容量，抽血 3 線 3／2／2），前置為身高體重→血壓、血壓→心電圖（若有）。四份檔案皆為固定基準，`generate_demo_fixtures.py --check` 逐位元組比對，不可只刪其一。修改產生器後從 Clone 根目錄重建並檢查：

~~~powershell
& $python -B .\scheduler-offline\generate_demo_fixtures.py
& $python -B .\scheduler-offline\generate_demo_fixtures.py --check
~~~

### 驗證與結果

實際 Python CP-SAT＋Java 驗算的規模測試（不在一般回歸中，約 6 分鐘），結果寫入 `backend/target/cohort-scale-benchmark.jsonl`：

~~~powershell
Push-Location .\backend
.\mvnw.cmd -B '-Dtest=IntegratedCohortScaleTest' "-Dscheduler.cohort.python=$python" test
Pop-Location
~~~

| 受檢者／項 | 初排（端到端） | 重排 ×3（端到端） | Java | 初排輸入／輸出 bytes | 重排輸入／輸出 bytes |
| --- | --- | --- | --- | --- | --- |
| 10／67 | OPTIMAL，1.8 秒 | OPTIMAL，2.0～3.9 秒 | 全數 PASSED | 80,090／14,958 | 約 38,500／12,300 |
| 30／192 | FEASIBLE，11.5 秒 | FEASIBLE，約 11.4 秒 | 全數 PASSED | 193,426／39,954 | 約 95,000／34,000 |
| 50／329 | FEASIBLE，21.7 秒 | FEASIBLE，約 21.5 秒 | 全數 PASSED | 329,718／67,267 | 約 162,000／58,000 |
| 100／632 | FEASIBLE，92.4 秒（CP-SAT 90.0） | FEASIBLE，11.9～12.2 秒 | 全數 PASSED | 656,743／127,967 | 約 317,000／110,600 |

100 人測試另驗證：三次完成來自三位不同受檢者、其他人完成數不變、已完成項不再指派、Draft 含全部 100 人與累計完成紀錄、獨立重算的站點容量／前置／路徑無衝突、竄改結果被 Java 拒絕、Solver 不可用與逾時保留完成並可重試。峰值記憶體及前端每秒輪詢回應大小尚未量得。

### 已知限制

- 100 人只取得 FEASIBLE，與最佳解有差距；目前沒有「最少變動」目標，且展示逐筆完成、沒有進行中狀態，每次重排多數剩餘項目時間會平移（測試中全場完成時間 9,165 → 9,585 秒）。
- 重排期間（100 人約 12 秒）三角色暫停下一站，WS1／WS2 回 `PLAN_NOT_ACTIVE`。
- 100 人的 HTTP／瀏覽器層 WS1／WS2 尚未有自動化測試；HTTP 自動測試涵蓋預設 10 人。
- 合成場次時間基準為 fixture 的 epoch（畫面顯示 00:00 起算）。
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
| 整合展示（10／30／50／100 人同一份狀態） | Web：`GET /api/v2/scheduler-demo/integrated`，同前綴 POST `/initial`、`/apply`、`/ws1`、`/ws2`、`/retry`。Android：同前綴 `/mobile/directory`、`/mobile/patients/{patientId}`、`/mobile/stations/{stationId}` 唯讀，`POST /mobile/ws1`、`/mobile/ws2` 與 Web 共用同一個 `IntegratedDemoService`。 | **已接線（`feature/android-api-integration`）**：兩個 App 的 Debug 版有「100 人合成排程」入口，見下節。Release 版不含此功能。 |
| 正式 V2 | `GET /api/v2/sessions/{sessionId}/visits`、`GET /api/v2/visits/{visitId}/tasks` 已有受權限／scope 限制的唯讀後端。場次與規則唯讀也已有。Android Retrofit 宣告的 execution 讀取、check-in／queue／start／complete／abort 目前仍未提供相應的正式 HTTP 流程。 | `V2AuthProvider` 缺核定認證時 fail-closed。需要核定 Mobile 認證、受檢者 scope、可信站點身分與後端契約。勿以本機測試帳密代替。 |

### Android 與 100 人合成排程整合（Debug 限定）

- **後端唯讀模型**（`IntegratedDemoService.MobilePatient`／`MobileStation`／`MobileDirectory`）：受檢者查詢只含該受檢者的檢查、完成進度、下一站與預計時間；站點查詢只含該站的已套用安排；名錄只有代碼與站點名稱。100 人時受檢者查詢約 1.9 KB、站點約 20 KB，Web 全場狀態約 177 KB。`guidanceAvailable` 只在排程 `ACTIVE`（已驗算並套用）時為 true；重排中、失敗、尚未套用時不回傳下一站與站點安排。
- **認證與限制**：沿用同一組本機展示 Basic 帳密與 `V2_READ`＋`V2_PREVIEW`、只限 loopback、CSRF token（先 `GET /api/v2/scheduler-demo/csrf`，再以 cookie＋`X-HC-SCHEDULER-CSRF` 送 POST）。`/integrated/mobile/**` 另要求 `X-HC-Demo-Client: android-synthetic` 且不得帶 `Origin`；瀏覽器 POST 必帶 Origin，自訂標頭也需未開放的 CORS 預檢，所以網頁無法使用這些路徑。Web 路徑仍要求原本的本機 Origin。未放寬正式 API、CSRF 或網路範圍；後端仍只綁 `127.0.0.1`，模擬器經 `10.0.2.2` 以本機身分連入。由 `IntegratedMobileApiTest` 驗證。
- **App**：`app/src/debug/java/.../integrated/`（Client、Models、ViewModel、Screen），`src/release` 只有空的入口，已確認 Release APK 不含此程式。帳密與 CSRF cookie 只在記憶體，不寫入 SharedPreferences，也不加 HTTP log。受檢者 App 每 2 秒查詢所選受檢者；工作人員 App 每 2 秒查詢所選站點，支援 QR 與手動輸入，WS1 確認綁定受檢者、站點與排程版本，版本改變即作廢，WS2 不會用舊版確認碼送出。
- **測試**：後端 `IntegratedMobileApiTest`（加 `-Dscheduler.dynamic.python` 跑真實流程，再加 `-Dscheduler.mobile.cohort=100` 跑 100 人）；兩個 App 的 `testDebug/.../integrated/`（MockWebServer）。

模擬器驗收：

1. 後端：`& .\tools\Start-IntegratedSchedulingDemo.ps1 -Python $python -Cohort 100`；前端照前述啟動。
2. Web 管理端產生並套用初排（100 人約 1.5 分鐘）。
3. 安裝兩個 Debug APK（`adb install -r ...\app-debug.apk`），各自按「100 人合成排程」，位址 `http://10.0.2.2:8080/`，輸入同一組本機展示帳密。
4. 受檢者 App 輸入代碼查看下一站；工作人員 App 選該站點與受檢者，WS1 → WS2；Web 管理端與受檢者 App 約 12 秒內換成新版。

### 模擬器與實體裝置

- Android Studio Emulator 在同一 Windows 主機使用 `10.0.2.2` 存取 Windows loopback。可用來測試已批准的開發端點。能連上 TCP 不代表 Android 已具備整合展示的認證與 CSRF 接線。 [Android 模擬器網路](https://developer.android.com/studio/run/emulator-networking-address)
- USB 真機需 Platform Tools、USB 偵錯和裝置授權。針對已核准的本機測試服務，可用 `adb devices` 確認連線，再執行 `adb reverse tcp:8080 tcp:8080`，在 Debug App 使用 `http://127.0.0.1:8080/`，測後執行 `adb reverse --remove tcp:8080`。 [Android USB 轉接](https://developer.android.com/develop/ui/views/layout/webapps/access-local-server)
- LAN 真機需要同一可達的測試網、核准的測試服務 LAN 位址或 DNS、允許該服務埠的 Windows 防火牆規則。現有整合展示維持 loopback，正式 App 使用核定 HTTPS 位址，勿將本機展示對外開放。

`backend/target`、`node_modules`、`dist`、Android SDK／Gradle 快取、APK、測試日誌和本機密碼均由各機重建。`database/` 的 SQL 與已追蹤技術文件供查閱。交接不需要連 Oracle、執行 DDL／DML 或解除 `06B`。
