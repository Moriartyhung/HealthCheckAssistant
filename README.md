# 健檢現場流程助手 2026

## V3 協作開發

[兩人分工與整合里程碑](docs/collaboration/v3/README.md) · [同學與 Claude 的工作單](docs/collaboration/v3/PILOT.md) · [共用資料約定與三站測例](docs/collaboration/v3/CONTRACT.md)

V3 目前是開發規劃。A 線負責完整排程與驗算，B 線從免安裝網頁開始，接續站務掃碼、資料庫、實機與雲端部署。既有 V2.3 展示操作如下。

## 2026-12-16 期末展示 V2.3

以 `v2.3-semester-demo` 重現本機合成場次。管理 Web 比較四種策略，Staff 與 Patient Android 同步檢查進度。100 人 Windows 完工中位數 6,840 秒，下界 6,645 秒，尚未證明全域最優。正式 Oracle 部署與實體場域驗收留待後續。

[環境與啟動](START_HERE.md) · [最終交接](docs/V2.3_FINAL_HANDOFF.md) · [操作手冊](docs/V2.3_FINAL_DEMO_GUIDE.md) · [合併前獨立驗收](docs/V2.3_INDEPENDENT_FREEZE_REVIEW.md)

## 歷史版本紀錄

**Health Check Assistant 2026 — V1.1 preserved / V2.0 integration**

Version: V2.0 integration through Phase 02E-7（保留 V1.1.0 基礎版本）

本次更新 Web 患者 CRUD 與檢查安排，整合 frontend / backend / mobile-app / database 至同一 Repository，保留 Spring Boot REST API 與 Oracle 架構。Web 與 Android 共用 API；真實跨端驗證範圍以驗收文件為準。發布副本的 Build / Test 結果見 Release notes。

此 Repository 保存 V1 基礎系統，後續 Android App、專題文件與 V2 都沿用同一個 Repository，以 commit 與版本 tag 保留歷史。

協助工作人員確認檢查資格、受檢者查看健檢進度與下一站，以及管理者監看當日進度。
目前完成 Frontend Prototype v1、Backend v1 核心流程與患者管理／檢查安排 API 與 Integration 的模式切換/API wiring。Frontend development 預設透過 Vite proxy 呼叫真 Backend；Mock Demo 需明確啟用。V1.1 發布副本驗證：前端 31 項測試與 build、後端 158 項測試與 package 通過；兩個 Android App 的 Debug 編譯與既有單元測試通過。真 Oracle 瀏覽器驗收已通過 Patient、Next、Admin 與 WS1；WS2 無效碼已經 Vite proxy 驗證。成功 WS1→WS2 E2E 尚待合法時段，詳見 [驗收報告](docs/FINAL_E2E_TEST_REPORT.md)。

## V1 功能與驗證範圍

- Web 前端 CRUD：管理者可新增、查詢、修改、刪除患者，以及安排／調整患者檢查項目；保留 Staff、Patient、Admin 的資格判斷、完成更新與進度查詢流程。
- Spring Boot REST API：Patient Exams、WS1、WS2、Next Exam、Admin Progress，加上管理者患者 CRUD 與檢查目錄／安排 API。
- Oracle Database：Schema、Seed 與 ERD，後端以 JdbcTemplate 存取。
- Web / API / Oracle 串接：Web 預設使用真 API，已保存只讀查詢及拒絕情境驗收紀錄。
- WS1 / WS2 核心流程：資格與前置條件判斷、確認碼、交易式完成更新及重複提交保護。
- Android App API 串接已驗證、跨端資料同步測試：依專題負責人提供的 V1 完成說明；Android 原始碼已納入 `mobile-app/`；原有本機測試日誌未上傳，此次編譯結果見 `mobile-app/README.md`。
- 現有 Repository 驗收紀錄仍將真實 Oracle WS1→WS2 成功、成功後同步更新與相同確認碼 409 列為待合法時段驗證；Mock／單元測試成功不視為真 Oracle E2E 完成。

## V1 系統架構

```text
Web Frontend ──→ Spring Boot REST API ──→ Oracle Database
Android App ──→ Spring Boot REST API ──→ Oracle Database
```

Web 與 App 都透過 Spring Boot REST API，不直接存取 Oracle。Android App 已加入 `mobile-app/`，包含受檢者與工作人員兩個獨立 Android Studio 專案。

技術：React、TypeScript、Vite、Tailwind CSS、shadcn/ui、TanStack Query、MSW、qr-scanner。

```text
frontend/       前端、API layer、MSW 與測試
backend/        Spring Boot Patient / WS1 / WS2 / Next / Admin APIs、Maven Wrapper 與測試
database/       既有 SQL、ERD 與交接規格
mobile-app/     Android 受檢者 / 工作人員 App
docs/           API contract、執行紀錄
PROJECT_STATUS.md
health_check_schema.sql / health_check_seed.sql / Health_Check_ERD.png
api-docs.json / 啟動方式.txt
README.md / .gitignore
```

保留目前可運作的 `frontend/`、`backend/`、`database/` 名稱與路徑，不搬動程式。`docs/` 已包含 API 與測試文件；後續 Word / PDF / PPT 也放在這裡。Android 原始碼已納入 `mobile-app/`。Web 使用實際既有路徑 `frontend/`。


## Android App 啟動

`mobile-app/` 包含兩個完整專案，請在 Android Studio 分別開啟：

- `mobile-app/HealthCheckPatientAndroid`：受檢者，`com.healthcheck.patient`。
- `mobile-app/HealthCheckStaffAndroid`：工作人員，`com.healthcheck.staff`。

專案既有環境：Android Gradle Plugin 8.13.0、Gradle Wrapper 8.14.3、Kotlin 2.2.20、JDK 17+、Android SDK Platform 36，最低裝置版本 Android 8.0 / API 26。使用支援該 AGP 的 Android Studio，透過 SDK Manager 準備 SDK，並讓 IDE 產生各專案自己的 `local.properties`（不提交）。可使用 Emulator 或符合版本的 Android 真機。

先依上方方式啟動 Spring Boot Backend（8080）並完成 Oracle 連線。兩個專案的 `gradle.properties` 中 `healthcheck.baseUrl` 目前皆為 `http://192.168.0.100:8080/`，未修改。各自 `app/build.gradle.kts` 注入 `BuildConfig.DEFAULT_BASE_URL`；執行期設定與 Retrofit 位於各專案 `app/src/main/java/com/healthcheck/patient/data/api/ApiConfig.kt` 或 `com/healthcheck/staff/data/api/ApiConfig.kt`。

App 右上角「伺服器設定」可覆寫 URL，儲存在 SharedPreferences。只有 Emulator 與 Backend 在同一台電腦時才使用 `http://10.0.2.2:8080/`；真機或另一台電腦的 Backend 使用可連線的 LAN IP。Debug 允許 HTTP，Release 不允許 HTTP。這些均為既有行為。

分別進入兩個 Android 專案目錄後執行：

```powershell
.\gradlew.bat assembleDebug
```

各自 APK 輸出：`app/build/outputs/apk/debug/app-debug.apk`。更多說明與本次驗證見 [mobile-app/README.md](mobile-app/README.md)。Web 與 Android App 都不直接存取 Oracle Database，而是透過 Spring Boot REST API 存取資料。

## Oracle Database 初始化

使用 Oracle 19c 或相容環境，由管理者先建立專題帳號並授予建表與 USERS tablespace 配額，再以該帳號（預設 `HEALTH_CHECK`）連線至**新的空白 Schema**。SQL 不建立使用者，也不內含帳號密碼。

在 SQL Developer 選擇正確檔案編碼後使用「執行指令碼」，依序執行：

1. [database/health_check_schema.sql](database/health_check_schema.sql)
2. [database/health_check_seed.sql](database/health_check_seed.sql)

Seed 保留原始 Big5 編碼，請勿直接以 UTF-8 解讀或覆寫；Schema／Seed 的根目錄原檔與 `database/` 副本位元一致。Seed 末尾含 `COMMIT`。這些初始化 INSERT 不供重複執行；不要在有既存成果的資料庫重新灌入。Spring Boot 的 `spring.sql.init.mode=never`，不會自動執行這兩份 SQL。

## 設定與敏感資料

`backend/src/main/resources/application.yml` 使用 `${DB_PASSWORD}`，沒有硬編碼真實密碼；DB URL 預設為 localhost、帳號預設 `HEALTH_CHECK`。保留本機可運作設定。已提供 [backend/.env.example](backend/.env.example)（帳號、連線與密碼均為空白的未填範本）與 [frontend/.env.example](frontend/.env.example)；Spring Boot 不會自動讀取 `.env`，請使用下方 PowerShell 環境變數啟動。

`.gitignore` 排除真實 `.env`、local 設定、私鑰、IDE 資料、build output、Node dependencies 與本機 Maven 工具／cache；保留已確認不含秘密的 `.env.mock`、Maven Wrapper、lockfile 與正式 SQL。任何前端 `VITE_*` 值都可能進入瀏覽器，不能放資料庫密碼或 Token。

## Real API mode（預設）

Node.js 22.12+ 或 24 LTS、npm、Java 17+。Backend 使用 Maven Wrapper（不是 Gradle），首次執行需下載 Maven 與 dependencies。需要兩個 PowerShell；Backend 密碼只在本機安全輸入，不寫入 Frontend 或設定檔。兩個終端都從 Clone 根目錄執行。

Terminal 1：

```powershell
Set-Location .\backend
$env:DB_URL = 'jdbc:oracle:thin:@localhost:1521:orcl'
$env:DB_USERNAME = 'HEALTH_CHECK'
$env:DB_PASSWORD = [System.Net.NetworkCredential]::new('', (Read-Host 'Oracle password' -AsSecureString)).Password
.\mvnw.cmd spring-boot:run
```

Backend 為 http://localhost:8080，Swagger 為 http://localhost:8080/swagger-ui/index.html。DB_URL 設定與 Maven cache 使用見 backend/README.md。

Terminal 2：

```powershell
Set-Location .\frontend
npm ci --include=dev
npm run dev
```

開啟 http://127.0.0.1:5173，使用 `/staff`、`/patient`、`/admin`。

```powershell
npm test
npm run build
```

未配置 lint；build 包含 TypeScript 檢查。`.env.example` 提供 `VITE_API_BASE_URL=`、`VITE_USE_MSW=false`，未設定時即為 Real mode。`/api` 由 Vite 代理到 8080，固定使用 5173（佔用時明確報錯）。切換環境後重新啟動 Vite。

`VITE_API_BASE_URL` 是選用的 Backend origin，例如 `http://localhost:8080`，不包含 `/api`；所有 API 共用同一個設定。預設留空，使用同源 proxy。跨網域 origin 需由部署環境處理 CORS，本次未增加 Spring CORS。

`npm run preview` 不啟用 MSW；目前 Vite preview 沿用 server.proxy，Backend 8080 啟動時可在本機預覽真 API。這只是本機預覽行為，正式部署仍需由部署端將 `/api` 反向代理到 Backend（或設定已允許 CORS 的 Backend origin）。

## Mock mode（獨立 Demo）

Backend 不在時：

```powershell
Set-Location .\frontend
npm run dev:mock
```

`.env.mock` 明確設定 `VITE_USE_MSW=true`。也可在 ignored `.env.local` 設定後執行 `npm run dev`；請將 base URL 留空。只有 development 且值恰為 `true` 才啟動 MSW。Production 永遠不啟動 Mock。切回 Real mode 會自動解除本專案 `/mockServiceWorker.js` 註冊，不需要每次手動 unregister。

## Mock Demo 操作

1. Staff 使用 P001、S002 → 判斷 → 顯示 code1 → 確定完成此站點。
2. 切至 Patient，以 P001 查看 1/5、20% 與下一站建議。
3. 切至 Admin，查看 P001、P002，資料每 5 秒自動更新。
4. Staff 使用 P001、S005 可展示前置檢查阻擋；完成 S001–S004 後才允許 S005。
5. P999 或 S999 可展示 API 錯誤；輸入有效代碼即可繼續。

Mock 初始 P001 有 5 項、P002 有 3 項，皆待完成。檢查時間固定 **10:30**，進度僅保存在當前瀏覽器頁面的記憶體；重新整理會重設，不跨分頁同步。WS2 成功會 invalidate patient/next/admin queries。

QR 內容為純文字病歷號（如 `P001`）或站點代碼（如 `S002`）。掃描成功、停止、切換頁面與錯誤時會清理 camera；沒有相機或拒絕權限時使用手動輸入。相機需 localhost 或 HTTPS，手機無法直接用 HTTP 區域網路位址掃描。

正式部署需 SPA fallback 到 index.html，並將 `/api` 交由 Backend。此版無登入與權限驗證。

## 資料庫成果保護

初始三份成果位於 workspace 根目錄，本次保留原檔並新增相同位元內容副本至 database；未修改 SQL、ERD 或 Oracle Schema。SHA-256 已核對一致，詳見 PROJECT_STATUS.md。

API 定義見 [docs/API_CONTRACT.md](docs/API_CONTRACT.md)。整合方式依 [MSW 文件](https://mswjs.io/docs/integrations/browser/)、[shadcn/ui Vite 文件](https://ui.shadcn.com/docs/installation/vite) 與 [qr-scanner 官方文件](https://github.com/nimiq/qr-scanner)，並以已安裝套件型別為準（MSW 3 使用 `onUnhandledFrame`）。

Backend 啟動、環境變數、Swagger 與 Oracle smoke test 步驟見 [backend/README.md](backend/README.md)。目前提供 `GET /api/patients/{patientId}/exams` 、`POST /api/ws1/check` 、`POST /api/ws2/complete` 與 `GET /api/patients/{patientId}/next`，以及 `GET /api/admin/progress`。

## V2.0 整合進度與合作入口

V1.1與Android成果及Git歷史保留。V2.0已完成至Phase 02E-7：規則與場次唯讀API／React頁面，以及限定的單筆DRAFT建立驗收。Phase 02F尚未開始；V2.1 OR-Tools、多目標求解與動態排程尚未開始。

- `/admin/v2`：規則查閱；`/admin/v2/sessions`：場次列表、詳情與readiness。
- DRAFT不代表正式可排程，MODE=LIVE不代表已開場；寫入預設關閉。本機Basic不是正式網路登入系統。
- 初次Clone的同學**不需要正式Oracle、DB_PASSWORD或正式測試帳密**。先執行前端Vitest及build；V1可使用既有Mock Demo。現有V2頁面在MSW模式停用，尚無V2瀏覽器離線預覽，不可為此放寬認證。
- 所有Oracle DDL、Migration、匯入及受控寫入工具都是人工審查的交付來源，禁止在安裝、CI或Claude工作中自動執行。歷史核准設定已轉為未核准模板，不能沿用過去核准。
- 一律使用功能分支及Pull Request，不直接推main，不使用force push，不更動v1.0 tag。

[同學與Claude合作指南](docs/collaboration/README.md) · [整合計畫](docs/v2/integration/01_integration_plan.md) · [整合檢查報告](docs/v2/integration/02_integration_report.md)

本機V1／V2既有實際環境驗收的範圍與限制，仍以docs/v2各階段報告為準；這不是全功能正式營運版本。

## Stage 06 合成排程端到端示範

從完整 clone 的根目錄執行。環境需有 Windows x64、PowerShell、JDK 17、Git、`tar` 與 `uv`，並將 `JAVA_HOME` 指向 JDK 17。首次執行會準備 CPython 3.14.0、固定原型 `daed618`、兩份既有補丁、OR-Tools 鎖定套件與 Maven 依賴。

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\tools\Invoke-Stage06SyntheticDemo.ps1
```

若 clone 時只下載了開發分支，先執行 `git fetch origin refs/heads/feature/v2-ortools-prototype`，讓固定原型提交可供唯讀匯出。

輸入由 [6B 合成 Fixture](backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleExecutionDemandWiringTest.java) 提供，包含一個場次、一個 Visit、三次檢查、選做證據、進行中佔用與站點時窗。流程依序驗證可信來源、讀取 Oracle 形狀的 Facts、對帳需求、產生並準備 Stage 05 Draft，再呼叫實際 Python CP-SAT，由 Java 獨立驗算。

輸出在 `backend/target/stage06-synthetic-e2e/`。`prepared-request.json` 保留成功路徑的完整 Solver 請求，`report.json` 記錄情境、驗算結果、Solver 呼叫次數與成功的候選排程。腳本成功時也會在終端印出報告。

| 情境 | 預期結果 |
| --- | --- |
| `success` | `CANDIDATE_READY / PASSED`，回傳經驗算的候選排程。 |
| `missing-evidence` | `DATA_INCOMPLETE / SELECTION_EVIDENCE_MISSING`，未呼叫 Solver。 |
| `stale-version` | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`，未呼叫 Solver。 |
| `hard-constraint` | 在測試內把實際 Solver 回覆的候選時段移入 Offering 的 BLOCK 時窗。Java 回傳 `CHECK_FAILED / FAILED`，沒有候選排程。 |

示範來源與資料僅限測試，JDBC 由記憶體 Fixture 提供。全程維持 `SYNTHETIC / NOT_PUBLISHED`，正式排程與發布維持關閉，06D-2、06B、5D-2 維持 `BLOCKED`。

Windows 本機回歸紀錄（2026-11-24）

| 範圍 | PASS | FAIL | SKIP |
| --- | ---: | ---: | ---: |
| 完整 Java（含本示範及 Stage 05 動態測試） | 1,320 | 0 | 1 |
| Python（固定原型 481、03B 補丁 1、離線策略 10） | 492 | 0 | 0 |
| Stage 05 動態情境 | 12 | 0 | 0 |
| Stage 06 示範情境 | 4 | 0 | 0 |

Java 唯一跳過的是選用的 `SyntheticCpsatBenchmarkTest`。示範命令連續執行兩次，兩份輸出 JSON 的 SHA-256 各自一致。

## V2.2 三端產品整合（目前主要流程）

V2.2 以 V2 作為唯一主要流程，三端改用一鍵登入，不再有 V1／V2 選擇、讀寫兩組帳密或 WS1／WS2 確認碼。

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -OneClick
```

- 管理者 [http://127.0.0.1:5173/admin](http://127.0.0.1:5173/admin)：按「登入」→「健檢排程」→「產生健檢排程」→ 依進度條等待規則式基準與四種最佳化策略完成 → 比較卡片、長條圖、時間軸與比較表 → 選擇方案 →「套用排程」。
- 工作人員 [http://127.0.0.1:5173/staff](http://127.0.0.1:5173/staff)：按「登入」→ 選檢查站 →「開始檢查」／「完成檢查」，完成後系統自動進行動態排程調整。
- 受檢者 [http://127.0.0.1:5173/patient](http://127.0.0.1:5173/patient)：輸入受檢者代碼後按「登入」，完成檢查後會看到「正在為您更新下一站」及「下一站已更新」。
- Android（debug 版）啟動後直接進入一鍵登入的整合畫面，位址 `http://10.0.2.2:8080/`。

完整說明、指標定義、測試結果與已知限制見 [`docs/V2.2_PRODUCT_INTEGRATION_REPORT.md`](docs/V2.2_PRODUCT_INTEGRATION_REPORT.md)。下方 V2.1 的帳密操作說明保留作為歷史紀錄。

## 三角色與 Stage 05 動態排程整合展示

需要 Windows、JDK 17、Node.js 與 uv。從 Clone 根目錄執行。完整安裝與測試見 [Claude 交接手冊](docs/HANDOFF_TO_CLAUDE.md)。

後端 PowerShell：

~~~powershell
$env:JAVA_HOME = Read-Host 'JDK 17 安裝根目錄'
$python = & .\tools\Initialize-SyntheticScheduler.ps1
& .\tools\Start-IntegratedSchedulingDemo.ps1 -Python $python
~~~

前端 PowerShell（從 Clone 根目錄執行）：

~~~powershell
Set-Location .\frontend
npm.cmd ci
$env:VITE_USE_MSW = 'false'
$env:VITE_API_BASE_URL = ''
$env:VITE_SCHEDULER_INTEGRATED_ENABLED = 'true'
npm.cmd run dev
~~~

開啟 [管理端](http://127.0.0.1:5173/admin)，輸入後端的本機展示帳密。使用左側導覽（小螢幕在底部）切到 [受檢者端](http://127.0.0.1:5173/patient) 與 [工作人員端](http://127.0.0.1:5173/staff)。舊的 /demo/integrated/* 網址會導向原角色頁。管理端會看到 P001～P010 共 10 人。按「產生初始排程」，確認 Java 驗算通過後按「套用於本次展示」。用「篩選站點」選 S001，可查看容量為一的共用抽血站安排。切到受檢者端選擇代碼並查看個人下一站與預計時間，再切到工作人員端，以該代碼及目前下一站執行 WS1／WS2。等新版套用後，選另一位受檢者並依新版的下一站重做一次。回管理端確認兩位受檢者各完成一項，其餘人的完成數維持原值。

多人展示按已驗算指派的結束時間模擬 WS2 完成。WS1 僅判斷資格，展示逐筆接受完成事件。每次完成以原進度和全場剩餘檢查呼叫實際 Python CP-SAT。求解策略為 MIN_MAKESPAN。多人展示可接受 FEASIBLE，但 Java 硬約束驗算及基準版本檢查均通過後才更新三端。重排期間或失敗時暫停下一站指引，管理端可重試並保留已完成紀錄。啟動腳本加上 `-SinglePatient` 可切回單人三項檢查展示，其固定時計仍模擬較原排程晚 15 秒。

### 100 人整合動態排程

啟動腳本加上 `-Cohort 100` 改用 100 位合成受檢者（另有 `30`、`50`；預設 `10` 為原 10 人展示）：

~~~powershell
& .\tools\Start-IntegratedSchedulingDemo.ps1 -Python $python -Cohort 100
~~~

資料由 `scheduler-offline/generate_demo_fixtures.py` 以固定種子產生（`integrated-scale-100`）：每人 4 項共同必要檢查加 1～4 項必要加選，共 5～8 項、全場 632 項；每人另有 1 項「選做未選」只顯示、不排入（原型沒有可信的選做證據來源，故不排入任何未經證據核實的選做項目）。12 個站點共用容量，抽血有 3 條線（容量 3／2／2）。

初排沿用原型 CP-SAT 模型、上限 90 秒（Java 子程序 105 秒），通常取得 FEASIBLE，不宣稱最佳。V2.2 管理端初排比較以已驗算的規則式基準作為 CP-SAT 起始解，並使用 4 個 worker（`V2_SCHEDULER_INITIAL_WORKERS`，1～8），見 [排程求解效益改善報告](docs/V2.2_SCHEDULER_IMPROVEMENT_REPORT.md)。每次 WS2 後以全場剩餘檢查重排，以上一版已驗算排程整體平移作為 CP-SAT 起始提示，上限 10 秒（Java 25 秒）；模型、硬約束與目標不變。只有 Java 硬約束驗算與版本檢查都通過才更新三端；重排中、失敗或逾時時暫停下一站指引並保留完成紀錄，可由管理端重試。管理端名單與排程清單有分頁與篩選。

後端開關為 `V2_SCHEDULER_INTEGRATED_ENABLED=true`，同時受 Stage 05 的本機 profile、測試身分、loopback 與 CSRF 保護。展示資料在後端程序記憶體，重啟後清除。所有排程為 `SYNTHETIC / NOT_PUBLISHED`，整合模式會拒絕所有 JDBC 連線。兩個 PowerShell 視窗各按 Ctrl+C 停止服務。原本 `dev:mock` 與 Stage 05 固定情境仍有各自的展示入口。
