# V2.1 Stage 05｜Windows Chrome 人工驗收手冊

本手冊使用固定合成資料與本機測試身分。第五階段候選均為 `NOT_PUBLISHED`。人工結果由實際操作人填入[第五階段驗收報告](v2_1_stage05_dynamic_rescheduling_acceptance.md#人工驗收紀錄)。[Git 提交清單](v2_1_stage05_git_freeze_manifest.md)

## 啟動前確認

- 從包含 `backend`、`frontend` 和 `scheduler-offline` 的 Git 根目錄執行。此工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`。
- 使用 Java 17、已快取的 Maven 依賴、已安裝前端鎖定依賴的 Node／npm，以及 Windows Chrome。固定 Python 預設為 `backend/target/stage03c/python314/python.exe`，須有 OR-Tools 9.15.6755，且 `._pth` 指向已套用 03B／03C 覆蓋層的原型及鎖定套件。若現有路徑不同，調整下方變數。原型與依賴缺件時，依固定原型文件補齊後再啟動。 [固定原型環境](../../../scheduler-offline/README.md)
- 使用兩個新的本機 PowerShell 視窗。8080 與 5173 應為空閒。若已被占用，先確認程序來源，保留他人的工作。Vite 代理和展示 CSRF 的既有設定使用下列固定連接埠。

## PowerShell A｜封裝並啟動後端

測試帳號由操作者指定。密碼在提示出現時以遮罩輸入，選至少 12 個 ASCII 字元的獨立測試密碼。登入 Chrome 時使用同一組。請勿沿用正式帳密或貼入 PowerShell 命令、截圖與驗收紀錄。

```powershell
Set-Location 'D:\HealthCheckAssistant_V1_Latest\v2-local-review'
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-17'
$java = (Resolve-Path "$env:JAVA_HOME\bin\java.exe").Path
$env:V2_SCHEDULER_DEMO_PYTHON = (Resolve-Path 'backend\target\stage03c\python314\python.exe').Path
$env:V2_SCHEDULER_DEMO_SCRIPT_DIR = (Resolve-Path 'scheduler-offline').Path
$env:V2_SCHEDULER_DEMO_PYTHONPATH = $null
& $java -version
& $env:V2_SCHEDULER_DEMO_PYTHON -B -c "import sys, ortools; print(sys.version.split()[0], ortools.__version__); assert ortools.__version__ == '9.15.6755'"
if ($LASTEXITCODE) { throw '固定 Python 或 OR-Tools 版本不符。' }
if (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue) {
    throw '8080 已有服務，請確認程序歸屬。'
}

$env:SPRING_PROFILES_ACTIVE = 'v2-local-dev'
$env:SPRING_APPLICATION_JSON = $null
$env:SPRING_PROFILES_INCLUDE = $null
$env:V2_TEST_AUTH_ENABLED = 'true'
$env:V2_SCHEDULER_DEMO_ENABLED = 'true'
$env:V2_TEST_PERMISSIONS = 'V2_READ,V2_PREVIEW'
$env:DB_URL = 'jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE'
$env:DB_USERNAME = 'stage05_offline'
$env:DB_PASSWORD = [guid]::NewGuid().ToString('N')

Push-Location backend
try {
    & .\mvnw.cmd -o '-DskipTests' package
    if ($LASTEXITCODE) { throw '本機離線封裝失敗。' }
    $env:V2_TEST_USERNAME = Read-Host '本機合成測試帳號'
    $testPassword = Read-Host '本機合成測試密碼' -AsSecureString
    $env:V2_TEST_PASSWORD = [System.Net.NetworkCredential]::new('', $testPassword).Password
    Remove-Variable testPassword
    & $java -jar 'target/health-check-assistant-0.0.1.jar' `
        '--spring.config.location=classpath:/application.yml' `
        '--spring.profiles.active=v2-local-dev' `
        '--server.address=127.0.0.1' '--server.port=8080' `
        '--server.forward-headers-strategy=none' "--spring.datasource.url=$env:DB_URL"
    if ($LASTEXITCODE) { throw '本機展示後端無法啟動。' }
} finally {
    Remove-Item Env:V2_TEST_USERNAME,Env:V2_TEST_PASSWORD,Env:DB_PASSWORD -ErrorAction SilentlyContinue
    Pop-Location
}
```

等候 Spring Boot 顯示啟動成功。視窗保持開啟。驗收結束用 `Ctrl+C` 停止自己啟動的後端並關閉視窗。Maven 離線封裝缺件時，確認本機 wrapper 與 Maven cache。展示流程不用 Oracle。

| 設定來源 | 用途 |
| --- | --- |
| `v2-local-dev`、loopback 與停用 forwarded headers | 既有 Spring Security 本機展示閘門。只使用此 profile。 |
| `V2_TEST_AUTH_ENABLED`、`V2_TEST_USERNAME`、`V2_TEST_PASSWORD`、`V2_TEST_PERMISSIONS` | 後端只讀目前程序的環境變數。認證由操作者在本機配置，角色只給 `V2_READ,V2_PREVIEW`。 |
| `V2_SCHEDULER_DEMO_ENABLED`、`V2_SCHEDULER_DEMO_PYTHON`、`V2_SCHEDULER_DEMO_SCRIPT_DIR` | 啟用展示與固定子程序。Python 與腳本目錄取自本機絕對路徑。 |
| `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` | 主程式共用的 V1 DataSource 設定。此處填本機無服務的佔位端點與暫時帳密，使封裝可啟動且不使用正式 Oracle。合成展示不連這個資料來源。 |

[展示閘門](../../../backend/src/main/java/com/healthcheckassistant/v2/security/SchedulerDemoAccess.java) · [本機身分設定](../../../backend/src/main/java/com/healthcheckassistant/v2/security/V2LocalIdentitySource.java) · [既有 API 與啟動](v2_1_stage04_scheduler_demo.md)

## PowerShell B｜啟動前端

```powershell
Set-Location 'D:\HealthCheckAssistant_V1_Latest\v2-local-review\frontend'
$env:VITE_USE_MSW = 'false'
$env:VITE_API_BASE_URL = ''
if (Get-NetTCPConnection -LocalPort 5173 -State Listen -ErrorAction SilentlyContinue) {
    throw '5173 已有服務，請確認程序歸屬。'
}
if (!(Test-Path 'node_modules\.bin\vite.cmd')) { throw '請先依前端 lockfile 安裝依賴。' }
npm.cmd run dev
```

Chrome 開啟 [本機 Admin V2 排程展示](http://127.0.0.1:5173/admin/v2/scheduler-demo)。保持使用 `127.0.0.1:5173`。展示使用既有 Vite 代理到 `127.0.0.1:8080`。登入時不儲存密碼。驗收結束用 `Ctrl+C` 停止前端並關閉視窗。 [Vite 本機設定](../../../frontend/vite.config.ts)

## 人工驗收步驟

先在桌面寬度操作。證據請存於版本庫外，可用 `01` 到 `15` 對應項目。只收合成畫面。登入後再開始錄製，Network 只擷取請求路徑與狀態，避開認證、Cookie、CSRF header 和完整 HAR。工作狀態變動可能很快，第 12 項需準備錄影。

| 項目 | 操作 | 預期結果 | 建議證據 |
| --- | --- | --- | --- |
| 1 | 開啟 Admin V2 排程展示並輸入 PowerShell A 的本機測試帳密。 | 既有展示頁載入初排情境及策略，可開啟「動態重排」。 | 登入後畫面與網址。 |
| 2 | 初排區選「三人策略對照」`three-visits`，按「比較四種策略」。 | 顯示四筆結果，每筆 Java 驗證通過。依總等待、Makespan、最長等待、總逾時檢查策略目標 120／165／90／15。 | 四策略表與各策略詳情。 |
| 3 | 查看同一張四策略表的求解狀態及「相對差距」。 | 四筆皆為完整單行 `OPTIMAL`、`0.00%`。 | 表格左、右側各一張。 |
| 4 | 開啟「動態重排」。選 `routine / after-first / SYN-V1 / MIN_MAKESPAN`。中文標籤依序為「合成動態排程」「完成一筆同類檢查」及「最小化場次完工時間」。 | 選單可操作，顯示所選步驟的基準、觀測、政策版本及重排時點。 | 四個選單及版本欄。 |
| 5 | 按「查看基準下一站」，此時先不要提交。 | 「基準計畫下一站」是 S2 [75,95)；等待或可出發依畫面狀態，基準查詢只用 GET。 | 基準卡及 Network 路徑／方法。 |
| 6 | 按「執行動態重排」一次。 | 先取 CSRF，再 POST 202，輪詢得到完成工作。頁面分開保留基準與動態候選。 | 按下與完成間的影片，或 Network 先後順序與狀態欄。 |
| 7 | 工作完成後立即讀「動態候選下一站」。 | 站點 S1、[50,70)，候選對應同檢查 occurrence 2。尚未到可出發時間時明示等待。 | 兩張下一站卡同框。 |
| 8 | 在「Java 獨立驗算指標」查看候選欄。 | `MIN_MAKESPAN` 的 Objective Score 為 70，Makespan 為 70。 | 指標列截圖。 |
| 9 | 查看工作完成狀態及候選版本。 | Java 驗算通過，候選標示「模擬資料／尚未發布（`NOT_PUBLISHED`）」。T11 標為合成證據，動態權重仍待核定。 | 結果狀態、版本與 T11 區。 |
| 10 | 在原始及候選時間軸各切換「依受檢者」「依站點」，選一個色條查看秒數。 | 兩圖能各自切換並顯示時段詳情。同一指派在兩種分組的站點與起訖一致，原、新使用相同場次尺度。 | 每種分組一張或一段影片。 |
| 11 | 查看路線差異。再重播 `routine / capacity-drop / SYN-V2`。 | 原案例的 occurrence 1 為已完成，候選不重派。occurrence 2 顯示站點與時段差異。容量下降保留基準不可行診斷和候選獨立指標，隱藏比較差值。 | 差異表及容量診斷。 |
| 12 | 切回 `after-first`，選本次未執行的策略，提交並觀察工作中。若太快，可在 Chrome Network 暫用較慢的 throttling 設定後再測，完成即恢復。 | 求解／輪詢中「執行動態重排」停用，連續點擊不另發 POST。完成後按鈕恢復。 | 包含按鈕狀態與 POST 筆數的短片。 |
| 13 | 選 `after-first` 下本場尚未使用的策略並提交。保持同一前景分頁、選項與候選，不重新整理或切頁，從提交起等待約 140 秒再加一次查核週期。 | 候選首先顯示，觀測效期截止後顯示 `STALE_SNAPSHOT`，候選下一站及甘特圖撤下，重新提交停用，須重新載入動態情境。若工作重用導致先前已逾期，重啟本機後端再做。 | 候選出現與撤下各一張，記錄經過秒數。 |
| 14 | 重播 `edge-cases / missing-location`、`infeasible`、`expired-observation`。用下方一次性步驟單獨複驗版本衝突。 | 依序顯示 `DATA_INCOMPLETE`、`INFEASIBLE`、`STALE_SNAPSHOT`。錯版本的真實 POST 為 HTTP 409，畫面提示重新載入。拒絕狀態均無動態候選。 | 各狀態與 409 的 Network 狀態欄。 |
| 15 | Chrome DevTools 開啟裝置工具列，寬度設 390 px。驗證選單與操作按鈕，再將差異表與四策略表各水平捲至最右側。 | 主要操作都能觸及，表內可水平捲動，最右欄可見。四策略的 `OPTIMAL` 與 `0.00%` 不換行、不裁切。 | 390 px 設定及兩張最右側截圖。 |

### 版本衝突的一次性測試

先按「重新載入動態情境」，選回 `routine / after-first / SYN-V1 / MIN_MAKESPAN`。在同一個本機 Chrome 分頁的 DevTools Sources → Snippets 執行以下程式，再按一次「執行動態重排」。它只替換該次展示 POST 的快照標頭，交由真實後端驗證，執行後即恢復原本的 fetch。若安裝後決定取消，重新整理即可復原。觀測過期案例與 HTTP 409 分開記錄。

```javascript
(() => {
  const path = '/api/v2/scheduler-demo/scenarios/routine/replans/after-first/MIN_MAKESPAN'
  if (location.origin !== 'http://127.0.0.1:5173') throw new Error('僅供本機合成展示')
  const originalFetch = window.fetch
  window.fetch = function (input, init) {
    if (input !== path || init?.method !== 'POST') {
      return originalFetch.call(this, input, init)
    }
    window.fetch = originalFetch
    const headers = new Headers(init.headers)
    const header = 'X-HC-Scheduler-Snapshot'
    const snapshot = headers.get(header)
    if (!/^[0-9a-f]{64}$/.test(snapshot ?? '')) throw new Error('缺少原快照版本')
    headers.set(header, (snapshot[0] === '0' ? '1' : '0') + snapshot.slice(1))
    return originalFetch.call(this, input, {...init, headers})
  }
})()
```

預期 409 與重新載入提示，候選區為空。按「重新載入動態情境」後即可重新提交正常版本。

### 操作失敗的紀錄

在驗收報告記錄項目、Windows／Chrome／Java／Python 版本及 viewport、基準 HEAD、發生時間、操作重現步驟、實際錯誤碼／畫面、影響範圍與證據位置。帳密、Cookie、token 或含敏感標頭的 HAR 不納入。無法重現時保留待驗收，記下已嘗試的步驟。無頭重播證據沿用自動化分類。

## 後續正式整合依賴

| 順序 | 現有基礎與缺件 | 下一步的放行證據 |
| --- | --- | --- |
| 1. 正式唯讀來源與 Task occurrence | 現有 Oracle reader 依場次帶回 `HC_SESSION`、Calendar、`HC_VISIT`、`HC_VISIT_EXAM` 及規則、時窗、容量等資料。對應同一核定需求版本的 Visit、Task、Exam、variant、`OCCURRENCE_NO`，保留 Task ID 與雙向追溯欄位。Python 僅取得去識別 solver ID。 | DBA 授權唯讀 scope、來源與缺件盤點。Java 以一致讀取邊界產生帶來源版本及核定證據的投影，正式組裝仍受 `ACCESS_DENIED` 閘門。 [Oracle reader](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/oracle/OracleSchedulingReadRepository.java) · [來源契約](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/FormalSchedulingSource.java) |
| 2. 可信 Execution／Event 快照 | `HC_EXECUTION`、`HC_EXEC_EVENT` 和 `HC_VISIT_EVENT` 有 attempt、實際時點及事件結構。仍缺正式寫入責任、位置／延遲／剩餘服務時間的可信來源、重複事件處理及效期。 | 核定真實事件 producer 與授權，區分發生／接收時間，保存去重、順序、修正及撤銷規則。綁定同一快照的觀測、人工鎖、容量、政策版本，解前與解後重驗。 [觀測來源矩陣](v2_1_stage05a_state_observation_matrix.md) · [V2 DDL](../phase-02b/V2000_001_tables.sql) |
| 3. 基準、候選與稽核 | 目前展示工作在記憶體。正式 run／candidate／assignment 的 schema、保留政策、唯一鍵和引用完整性待另審。 | 保存不可變基準與候選、父版本、Source revision／hash、Java 驗算結果與差異。定義重試冪等、並行重排及留存／清理。 [動態契約](v2_1_stage05a_dynamic_rescheduling_contract.md) |
| 4. 核准與發布 | 05D 本機測試角色只供展示。正式核准人、發布人與可管理場次尚待業務和 DBA 指定。 | 明定核准、發布、撤回各自的權限與稽核。交易內重驗授權、版本與 writer ownership，原子切換有效版；處理並發、回復及權限撤銷。 [正式整合 Roadmap](scheduler_v02_formal_integration_roadmap.md) |
| 5. Patient／Staff Web 查詢 | 已有 Visit／Task 唯讀契約與 V1 工作頁。需正式讀取已發布有效版的專用契約。 | Patient 僅自己的 Visit、Staff 依站點或場次 scope，回傳有效版、下一站、效期與可行動狀態，驗證跨角色拒絕。 [Web 端點現況](../../../frontend/src/api/v2/plannedEndpoints.ts) |
| 6. Android／iOS 同步 | 兩平台已有 Visit／Task 讀取基礎及合成展示。正式排程結果同步需共用已發布版本契約。 | 定義全量重取、增量更新或輪詢機制，處理舊版、重放、斷線恢復與最少資料呈現。用同一合成發布／撤回 fixture 做四端驗收。 [Android Staff repository](../../../mobile-app/HealthCheckStaffAndroid/app/src/main/java/com/healthcheck/staff/v2/data/remote/RemoteStaffV2Repository.kt) · [iOS V2 read client](../../../ios-app/HealthCheckCore/Sources/HealthCheckCore/V2/V2ReadClient.swift) |
| 7. 失效、撤回與 Solver 失敗 | Stage 05 已驗證撤下失效的合成候選。正式流程需定義既有已發布版是否仍有效，以及何時回到人工流程。 | 明訂離線及撤回後何時允許既有有效版、何時清空推薦與回報現場。Solver timeout／UNKNOWN／Java 拒絕時保留稽核，禁止推送失效或未核准候選。驗收撤權、版本切換、錯序同步與讀快取失效。 [未核定事項](v2_1_stage05a_open_decisions.md) |
