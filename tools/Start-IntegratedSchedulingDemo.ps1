<#
.SYNOPSIS
  V2.1 本機合成展示環境的唯一啟動器（後端＋選用的 Web）。不連 Oracle。

.DESCRIPTION
  一次設定好整合展示需要的所有開關：讀取帳號（V2_READ＋V2_PREVIEW）、A2 寫入帳號（P1–P6，V2_READ＋V2_EXECUTION_WRITE）、
  U1 受檢者帳號（P001～P0nn）、U2 求解進度（隨整合展示自動提供）、10／30／50／100 人場次，
  以及同一個後端上的最佳化成效分析（/admin/v2/scheduler-demo，API /api/v2/scheduler-demo/analytics/*）。
  分析的本機保存紀錄放在 backend\.integration-private\scheduling-analytics（後端預設位置，不進 Git）。

  帳密規則：
  - 不寫進任何受 Git 追蹤的檔案，不輸出到畫面或日誌。
  - 預設每次啟動以隱藏輸入詢問；加上 -SaveCredentials 會以 Windows DPAPI 加密（只有目前的 Windows 使用者能解開）
    存到 %LOCALAPPDATA%\HealthCheckAssistant\local-demo-credentials.xml（不在專案資料夾內），之後啟動自動使用。
  - 帳密只放進本次啟動的子程序環境變數；啟動完成後立即從目前的 PowerShell 移除。

  啟動後會：
  - 以最小化視窗執行後端（127.0.0.1:8080），日誌寫到 backend\target\local-demo\backend.log；
  - 加上 -WithWeb 時另外執行 Vite（127.0.0.1:5173），日誌寫到 backend\target\local-demo\web.log；
  - 把本次啟動的程序編號寫到 backend\target\local-demo\state.json，供 Stop-IntegratedSchedulingDemo.ps1 只停止這些程序。

.EXAMPLE
  # 第一次：準備求解環境（只需一次），再啟動 100 人展示並儲存帳密
  & .\tools\Initialize-SyntheticScheduler.ps1
  .\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -SaveCredentials

.EXAMPLE
  .\tools\Start-IntegratedSchedulingDemo.ps1 -ShowAccounts          # 只列出帳號名稱，不啟動
  .\tools\Start-IntegratedSchedulingDemo.ps1 -CopyPassword Patient  # 把受檢者共用密碼複製到剪貼簿，不啟動
  .\tools\Stop-IntegratedSchedulingDemo.ps1                         # 安全停止本次啟動的服務
#>
[CmdletBinding()]
param(
    # 求解用 Python；省略時使用 Initialize-SyntheticScheduler.ps1 建立的 backend\target\stage06-synthetic-runtime。
    [string]$Python,
    [string]$JavaHome = $env:JAVA_HOME,
    [switch]$SinglePatient,
    [ValidateSet(10, 30, 50, 100)]
    [int]$Cohort = 100,
    # V2.2：管理端初排比較的 CP-SAT worker 數（預設 4）。電腦核心較少或同機執行模擬器很慢時可改為 2。
    [ValidateRange(1, 8)]
    [int]$InitialWorkers = 4,
    # V2.3：排程引擎。V23（預設）＝V2.3 排程核心；V22＝保留的 V2.2 求解器（比較基準）。
    [ValidateSet('V23', 'V22')]
    [string]$Engine = 'V23',
    # V2.3：動態重排的 CP-SAT worker 數（V22 引擎固定 1）。
    [ValidateRange(1, 8)]
    [int]$ReplanWorkers = 2,
    # 同時啟動 Web（Vite 開發伺服器）。
    [switch]$WithWeb,
    # 舊版行為：後端在目前視窗前景執行（Ctrl+C 停止）。不能與 -WithWeb 一起使用。
    [switch]$Foreground,
    # 以 DPAPI 加密儲存本次輸入的帳密（存在專案資料夾外）。
    [switch]$SaveCredentials,
    # 使用本機合成身分的一鍵登入。相容性檢查用帳密於每次啟動隨機建立。
    [switch]$OneClick,
    # 刪除已儲存的帳密後結束。
    [switch]$ResetCredentials,
    # 只列出帳號名稱與受檢者代碼後結束（不顯示密碼）。
    [switch]$ShowAccounts,
    # 把指定帳號的密碼複製到剪貼簿後結束（不顯示在畫面上）。
    [ValidateSet('Reader', 'Writer', 'Patient')]
    [string]$CopyPassword,
    # 測試用：指定另一個 DPAPI 帳密檔，且不詢問任何問題。
    [string]$CredentialFile,
    [switch]$NoPrompt
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$stateDir = Join-Path $root 'backend\target\local-demo'
$statePath = Join-Path $stateDir 'state.json'
# 後端以 backend 為工作目錄執行，分析的 scheduler.analytics.savedDir 預設即為此目錄（相對路徑，任何電腦都適用）。
$analyticsSavedDir = Join-Path $root 'backend\.integration-private\scheduling-analytics'
$defaultCredentialFile = Join-Path $env:LOCALAPPDATA 'HealthCheckAssistant\local-demo-credentials.xml'
if (-not $CredentialFile) { $CredentialFile = $defaultCredentialFile }
$ascii = '^[\x21-\x7E]{12,256}$'

function Write-Ok($message) { Write-Host "[OK]   $message" -ForegroundColor Green }
function Write-Bad($message) { Write-Host "[失敗] $message" -ForegroundColor Red }
function Write-Step($message) { Write-Host "[..]   $message" -ForegroundColor Cyan }
function Stop-WithError($message) { Write-Bad $message; exit 1 }

function Get-Plain([Security.SecureString]$secure) {
    return [Net.NetworkCredential]::new('', $secure).Password
}

function Read-Credentials {
    if (Test-Path -LiteralPath $CredentialFile) {
        $saved = Import-Clixml -LiteralPath $CredentialFile
        if ($saved.Reader -and $saved.Writer -and $saved.Patient) {
            Write-Ok "使用已儲存的展示帳密（$CredentialFile）"
            return $saved
        }
        Write-Bad '已儲存的帳密檔不完整，改為重新輸入。'
    }
    if ($NoPrompt) { Stop-WithError "找不到帳密檔 $CredentialFile，且指定了 -NoPrompt。" }
    Write-Host ''
    Write-Host '請設定本機展示帳密（只用於本機合成資料；密碼輸入時不會顯示）：' -ForegroundColor Yellow
    Write-Host '  1. 讀取帳號：管理員／工作人員畫面登入用（V2_READ＋V2_PREVIEW）'
    Write-Host '  2. 寫入帳號：工作人員開始／完成檢查、重排候選與套用（P2／P3／P5／P6）'
    Write-Host '  3. 受檢者共用密碼：P001～P100 都用這個密碼登入'
    Write-Host '  密碼須 12～256 個英數或符號字元，不能有空白。'
    $readerName = Read-Host '讀取帳號名稱（例如 demo-admin）'
    $reader = New-Object Management.Automation.PSCredential($readerName, (Read-Host '讀取帳號密碼' -AsSecureString))
    $writerName = Read-Host '寫入帳號名稱（例如 demo-writer，不能和讀取帳號相同）'
    $writer = New-Object Management.Automation.PSCredential($writerName, (Read-Host '寫入帳號密碼' -AsSecureString))
    $patient = New-Object Management.Automation.PSCredential('P001', (Read-Host '受檢者共用密碼' -AsSecureString))
    return [pscustomobject]@{ Reader = $reader; Writer = $writer; Patient = $patient }
}

function Test-Credentials($creds) {
    $name = '^[A-Za-z0-9._@-]{1,64}$'
    if ($creds.Reader.UserName -notmatch $name) { return '讀取帳號名稱只能用英數與 . _ @ -，最多 64 字元。' }
    if ($creds.Writer.UserName -notmatch $name) { return '寫入帳號名稱只能用英數與 . _ @ -，最多 64 字元。' }
    if ($creds.Reader.UserName -match '^P[0-9]{3}$' -or $creds.Writer.UserName -match '^P[0-9]{3}$') { return '工作人員帳號不能使用受檢者代碼格式（P001）。' }
    if ($creds.Reader.UserName -ieq $creds.Writer.UserName) { return '寫入帳號不能和讀取帳號相同。' }
    foreach ($entry in @(@('讀取帳號密碼', $creds.Reader), @('寫入帳號密碼', $creds.Writer), @('受檢者共用密碼', $creds.Patient))) {
        if ((Get-Plain $entry[1].Password) -notmatch $ascii) { return "$($entry[0]) 須為 12～256 個可見 ASCII 字元。" }
    }
    return $null
}

function Save-Credentials($creds) {
    $dir = Split-Path -Parent $CredentialFile
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $creds | Export-Clixml -LiteralPath $CredentialFile
    Write-Ok "帳密已用 DPAPI 加密儲存在 $CredentialFile（不在專案資料夾內，不會進 Git）。"
}

function Get-PortOwner([int]$port) {
    $listen = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $listen) { return $null }
    $process = Get-Process -Id $listen.OwningProcess -ErrorAction SilentlyContinue
    $label = if ($process) { $process.ProcessName } else { '未知程式' }
    return "$label（PID $($listen.OwningProcess)）"
}

function Invoke-Probe([string]$path, [string]$user, [string]$password, [hashtable]$extra) {
    $headers = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${user}:$password")) }
    if ($extra) { foreach ($k in $extra.Keys) { $headers[$k] = $extra[$k] } }
    try {
        return (Invoke-WebRequest -UseBasicParsing -Uri ("http://127.0.0.1:8080" + $path) -Headers $headers -TimeoutSec 10).StatusCode
    } catch {
        if ($_.Exception.Response) { return [int]$_.Exception.Response.StatusCode }
        return 0
    }
}

# ---------------------------------------------------------------- account utilities (no start)

if ($ResetCredentials) {
    if (Test-Path -LiteralPath $CredentialFile) { Remove-Item -LiteralPath $CredentialFile; Write-Ok '已刪除儲存的展示帳密。' }
    else { Write-Ok '沒有儲存的展示帳密。' }
    exit 0
}
if ($ShowAccounts -or $CopyPassword) {
    if (-not (Test-Path -LiteralPath $CredentialFile)) { Stop-WithError '尚未儲存展示帳密。請先以 -SaveCredentials 啟動一次。' }
    $saved = Import-Clixml -LiteralPath $CredentialFile
    if ($CopyPassword) {
        Set-Clipboard -Value (Get-Plain $saved.$CopyPassword.Password)
        Write-Ok "已把 $CopyPassword 密碼複製到剪貼簿（畫面不顯示）。貼上後建議清除剪貼簿。"
        exit 0
    }
    Write-Host "讀取帳號（管理員／工作人員畫面）：$($saved.Reader.UserName)"
    Write-Host "寫入帳號（開始／完成、重排候選與套用）：$($saved.Writer.UserName)"
    Write-Host "受檢者帳號：P001～P$('{0:D3}' -f $Cohort)（$Cohort 人場次；100 人場次為 P001～P100），全部使用同一個受檢者共用密碼"
    Write-Host '密碼不會顯示。需要時用 -CopyPassword Reader｜Writer｜Patient 複製到剪貼簿。'
    exit 0
}

# ---------------------------------------------------------------- environment checks

if ($Foreground -and $WithWeb) { Stop-WithError '-Foreground 不能和 -WithWeb 一起使用。' }
if (Test-Path -LiteralPath $statePath) {
    $old = Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json
    $alive = @($old.processes | Where-Object { Get-Process -Id $_.pid -ErrorAction SilentlyContinue })
    if ($alive.Count -gt 0) { Stop-WithError '上一次啟動的展示服務還在執行。請先執行 .\tools\Stop-IntegratedSchedulingDemo.ps1。' }
    Remove-Item -LiteralPath $statePath
}

Write-Step '檢查 Java'
if ([string]::IsNullOrWhiteSpace($JavaHome)) {
    $javaCommand = Get-Command java -ErrorAction SilentlyContinue
    if ($javaCommand) { $JavaHome = Split-Path -Parent (Split-Path -Parent $javaCommand.Source) }
}
if ([string]::IsNullOrWhiteSpace($JavaHome) -or -not (Test-Path -LiteralPath (Join-Path $JavaHome 'bin\java.exe'))) {
    Stop-WithError '找不到 JDK 17 以上。請安裝 JDK 17（或使用 Android Studio 內建的 jbr），並設定 JAVA_HOME 或加上 -JavaHome。'
}
$JavaHome = (Resolve-Path -LiteralPath $JavaHome).Path
$javaVersion = (& cmd.exe /c "`"$(Join-Path $JavaHome 'bin\java.exe')`" -version 2>&1") -join ' '
if ($javaVersion -notmatch 'version "(\d+)') { Stop-WithError "無法判斷 Java 版本：$javaVersion" }
if ([int]$Matches[1] -lt 17) { Stop-WithError "需要 JDK 17 以上，目前是 $($Matches[1])（$JavaHome）。" }
Write-Ok "Java $($Matches[1])（$JavaHome）"

Write-Step '檢查求解用 Python（CPython 3.14.0＋OR-Tools 9.15.6755）'
if (-not $Python) { $Python = Join-Path $root 'backend\target\stage06-synthetic-runtime\venv\Scripts\python.exe' }
if (-not (Test-Path -LiteralPath $Python)) {
    Stop-WithError "找不到 $Python。請先執行一次：`$python = & .\tools\Initialize-SyntheticScheduler.ps1"
}
$pythonExecutable = (Resolve-Path -LiteralPath $Python).Path
& $pythonExecutable -E -s -B -c "import sys, ortools, hc_sched; sys.exit(0 if sys.version_info[:3] == (3, 14, 0) and ortools.__version__ == '9.15.6755' else 1)"
if ($LASTEXITCODE -ne 0) { Stop-WithError '求解環境版本不符。請重新執行 .\tools\Initialize-SyntheticScheduler.ps1。' }
Write-Ok "Python 求解環境（$pythonExecutable）"

if ($WithWeb) {
    Write-Step '檢查 Node.js 與 Web 依賴'
    $node = Get-Command node -ErrorAction SilentlyContinue
    if (-not $node) { Stop-WithError '找不到 Node.js。請安裝 Node.js 22 LTS。' }
    $nodeVersion = (& node --version).Trim()
    if ($nodeVersion -notmatch '^v(\d+)' -or [int]$Matches[1] -lt 20) { Stop-WithError "需要 Node.js 20 以上，目前是 $nodeVersion。" }
    if (-not (Get-Command npm.cmd -ErrorAction SilentlyContinue)) { Stop-WithError '找不到 npm。' }
    if (-not (Test-Path -LiteralPath (Join-Path $root 'frontend\node_modules'))) {
        Stop-WithError '尚未安裝 Web 依賴。請在 frontend 資料夾執行一次：npm.cmd ci'
    }
    Write-Ok "Node.js $nodeVersion"
}

Write-Step '檢查連接埠'
$ports = @(8080, 1)
if ($WithWeb) { $ports += 5173 }
foreach ($port in $ports) {
    $owner = Get-PortOwner $port
    if ($owner) {
        Stop-WithError "連接埠 $port 已被 $owner 使用。本工具不會停止其他程式；請自行確認後關閉，或先執行 .\tools\Stop-IntegratedSchedulingDemo.ps1。"
    }
}
Write-Ok "連接埠 $($ports -join '、') 可用（1 是離線 JDBC 佔位，不會真的連線）"

function New-SyntheticCredential([string]$name) {
    $secret = ConvertTo-SecureString ([guid]::NewGuid().ToString('N')) -AsPlainText -Force
    return [pscredential]::new($name, $secret)
}

if ($OneClick -and ($SaveCredentials -or $SinglePatient)) {
    Stop-WithError '-OneClick 請搭配多人場次，且不使用 -SaveCredentials。'
}
$creds = if ($OneClick) {
    [pscustomobject]@{
        Reader = New-SyntheticCredential 'legacy-demo-reader'
        Writer = New-SyntheticCredential 'legacy-demo-writer'
        Patient = New-SyntheticCredential 'P001'
    }
} else { Read-Credentials }
$problem = Test-Credentials $creds
if ($problem) { Stop-WithError $problem }
if ($SaveCredentials) { Save-Credentials $creds }

# ---------------------------------------------------------------- start

$readerPassword = Get-Plain $creds.Reader.Password
$writerPassword = Get-Plain $creds.Writer.Password
$patientPassword = Get-Plain $creds.Patient.Password
$overrides = [ordered]@{
    JAVA_HOME = $JavaHome
    SPRING_PROFILES_ACTIVE = 'v2-local-dev'
    SPRING_PROFILES_INCLUDE = $null
    SPRING_APPLICATION_JSON = $null
    V2_TEST_AUTH_ENABLED = 'true'
    V2_TEST_PERMISSIONS = 'V2_READ,V2_PREVIEW'
    V2_TEST_USERNAME = $creds.Reader.UserName
    V2_TEST_PASSWORD = $readerPassword
    V2_SCHEDULER_DEMO_ENABLED = 'true'
    V2_SCHEDULER_INTEGRATED_ENABLED = 'true'
    V2_SCHEDULER_INTEGRATED_SINGLE_PATIENT = $SinglePatient.IsPresent.ToString().ToLowerInvariant()
    V2_SCHEDULER_INTEGRATED_COHORT = $Cohort.ToString([Globalization.CultureInfo]::InvariantCulture)
    V2_SCHEDULER_INITIAL_WORKERS = $InitialWorkers.ToString([Globalization.CultureInfo]::InvariantCulture)
    V2_SCHEDULER_ENGINE = $Engine
    V2_SCHEDULER_REPLAN_WORKERS = $ReplanWorkers.ToString([Globalization.CultureInfo]::InvariantCulture)
    V2_SCHEDULER_DEMO_PYTHON = $pythonExecutable
    V2_SCHEDULER_DEMO_SCRIPT_DIR = (Join-Path $root 'scheduler-offline')
    V2_SCHEDULER_DEMO_PYTHONPATH = $null
    V2_DEMO_PLANSTORE_ENABLED = 'true'
    V2_DEMO_ONE_CLICK_ENABLED = $OneClick.IsPresent.ToString().ToLowerInvariant()
    V2_EXECUTION_TEST_USERNAME = $creds.Writer.UserName
    V2_EXECUTION_TEST_PASSWORD = $writerPassword
    V2_DEMO_PATIENT_ACCOUNTS_ENABLED = $(if ($SinglePatient) { 'false' } else { 'true' })
    V2_DEMO_PATIENT_PASSWORD = $(if ($SinglePatient) { $null } else { $patientPassword })
    HC_PLANSTORE_ORACLE_ENABLED = $null
    DB_URL = 'jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE'
    DB_USERNAME = 'integrated_demo_offline'
    DB_PASSWORD = [guid]::NewGuid().ToString('N')
}
$serverArgs = '--spring.config.location=classpath:/application.yml --spring.profiles.active=v2-local-dev --server.address=127.0.0.1 --server.port=8080 --server.forward-headers-strategy=none --spring.sql.init.mode=never --spring.datasource.url=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE'
$previous = @{}
foreach ($name in $overrides.Keys) { $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process') }
function Restore-Environment {
    foreach ($name in $previous.Keys) { [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process') }
}

New-Item -ItemType Directory -Force -Path $stateDir | Out-Null
New-Item -ItemType Directory -Force -Path $analyticsSavedDir | Out-Null
$backendLog = Join-Path $stateDir 'backend.log'
$webLog = Join-Path $stateDir 'web.log'
$started = @()
try {
    foreach ($name in $overrides.Keys) { [Environment]::SetEnvironmentVariable($name, $overrides[$name], 'Process') }
    if ($Foreground) {
        Write-Step "後端以前景執行（$Cohort 人場次）。按 Ctrl+C 停止。"
        Push-Location (Join-Path $root 'backend')
        try { & .\mvnw.cmd '-Dmaven.test.skip=true' spring-boot:run "-Dspring-boot.run.arguments=$serverArgs" }
        finally { Pop-Location }
        exit $LASTEXITCODE
    }
    Write-Step "啟動後端（$Cohort 人場次）"
    $backend = Start-Process -FilePath 'cmd.exe' -WorkingDirectory (Join-Path $root 'backend') -WindowStyle Minimized -PassThru `
        -ArgumentList '/c', "mvnw.cmd -B -Dmaven.test.skip=true spring-boot:run `"-Dspring-boot.run.arguments=$serverArgs`" > `"$backendLog`" 2>&1"
    $started += [pscustomobject]@{ name = 'backend'; pid = $backend.Id; startTime = $backend.StartTime.ToString('o') }
    if ($WithWeb) {
        [Environment]::SetEnvironmentVariable('VITE_SCHEDULER_INTEGRATED_ENABLED', 'true', 'Process')
        [Environment]::SetEnvironmentVariable('VITE_USE_MSW', 'false', 'Process')
        foreach ($name in 'V2_TEST_PASSWORD', 'V2_EXECUTION_TEST_PASSWORD', 'V2_DEMO_PATIENT_PASSWORD', 'DB_PASSWORD') {
            [Environment]::SetEnvironmentVariable($name, $null, 'Process')
        }
        Write-Step '啟動 Web（Vite）'
        $web = Start-Process -FilePath 'cmd.exe' -WorkingDirectory (Join-Path $root 'frontend') -WindowStyle Minimized -PassThru `
            -ArgumentList '/c', "npm.cmd run dev > `"$webLog`" 2>&1"
        $started += [pscustomobject]@{ name = 'web'; pid = $web.Id; startTime = $web.StartTime.ToString('o') }
        [Environment]::SetEnvironmentVariable('VITE_SCHEDULER_INTEGRATED_ENABLED', $null, 'Process')
        [Environment]::SetEnvironmentVariable('VITE_USE_MSW', $null, 'Process')
    }
} finally {
    Restore-Environment
}
[pscustomobject]@{ startedAt = (Get-Date).ToString('o'); cohort = $Cohort; processes = $started } |
    ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $statePath -Encoding UTF8

Write-Step '等待後端就緒（第一次編譯約 1～3 分鐘）'
$ready = $false
for ($i = 0; $i -lt 180 -and -not $ready; $i++) {
    Start-Sleep -Seconds 2
    if (-not (Get-Process -Id $backend.Id -ErrorAction SilentlyContinue)) { break }
    $ready = (Invoke-Probe '/api/v2/scheduler-demo/integrated' $creds.Reader.UserName $readerPassword $null) -eq 200
}
if (-not $ready) {
    Write-Bad "後端沒有在時間內就緒。日誌最後 25 行（$backendLog）："
    if (Test-Path -LiteralPath $backendLog) { Get-Content -LiteralPath $backendLog -Tail 25 | ForEach-Object { Write-Host "  $_" } }
    & (Join-Path $PSScriptRoot 'Stop-IntegratedSchedulingDemo.ps1') -Quiet
    exit 1
}
Write-Ok '後端已就緒：http://127.0.0.1:8080'

$checks = [ordered]@{
    '讀取帳號（管理員／工作人員畫面）' = (Invoke-Probe '/api/v2/scheduler-demo/integrated' $creds.Reader.UserName $readerPassword $null) -eq 200
    '寫入帳號（P1–P6）' = (Invoke-Probe '/api/v2/plan-store/csrf' $creds.Writer.UserName $writerPassword $null) -eq 200
    '讀取帳號沒有寫入權限' = (Invoke-Probe '/api/v2/plan-store/csrf' $creds.Reader.UserName $readerPassword $null) -in 401, 403
    '最佳化成效分析（同一個後端）' = (Invoke-Probe '/api/v2/scheduler-demo/analytics/scenarios' $creds.Reader.UserName $readerPassword $null) -eq 200
}
if (-not $SinglePatient) {
    $checks['受檢者帳號 P001（Web）'] = (Invoke-Probe '/api/v2/scheduler-demo/integrated/me' 'P001' $patientPassword $null) -eq 200
    $checks['受檢者帳號 P001（App）'] = (Invoke-Probe '/api/v2/scheduler-demo/integrated/mobile/me' 'P001' $patientPassword @{ 'X-HC-Demo-Client' = 'android-synthetic' }) -eq 200
    $checks['受檢者不能看總覽'] = (Invoke-Probe '/api/v2/scheduler-demo/integrated' 'P001' $patientPassword $null) -eq 403
    $checks['受檢者不能使用最佳化分析'] = (Invoke-Probe '/api/v2/scheduler-demo/analytics/scenarios' 'P001' $patientPassword $null) -in 401, 403
}
$allOk = $true
foreach ($entry in $checks.GetEnumerator()) {
    if ($entry.Value) { Write-Ok $entry.Key } else { Write-Bad $entry.Key; $allOk = $false }
}
Remove-Variable readerPassword, writerPassword, patientPassword

if ($WithWeb) {
    Write-Step '等待 Web 就緒'
    $webReady = $false
    for ($i = 0; $i -lt 60 -and -not $webReady; $i++) {
        Start-Sleep -Seconds 2
        try { $webReady = (Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:5173/' -TimeoutSec 5).StatusCode -eq 200 } catch { }
    }
    if ($webReady) { Write-Ok 'Web 已就緒' } else { Write-Bad "Web 沒有在時間內就緒，請看 $webLog"; $allOk = $false }
}

Write-Host ''
Write-Host '================ 本機合成展示 ================' -ForegroundColor Yellow
Write-Host "場次規模：$Cohort 人（合成資料，非真實病人；不連 Oracle）"
Write-Host "排程引擎：$Engine（V23＝V2.3 排程核心；V22＝V2.2 比較基準）"
Write-Host "初排比較：規則式基準＋四種 CP-SAT 策略（基準作為起始解，$InitialWorkers 個 worker）"
if ($WithWeb) {
    Write-Host '管理員 Web：  http://127.0.0.1:5173/admin'
    Write-Host '工作人員 Web：http://127.0.0.1:5173/staff'
    Write-Host '受檢者 Web：  http://127.0.0.1:5173/patient'
    Write-Host '最佳化成效分析：http://127.0.0.1:5173/admin/v2/scheduler-demo'
}
Write-Host 'Android 模擬器的伺服器位址：http://10.0.2.2:8080/'
if ($OneClick) {
    Write-Host '已啟用本機合成身分一鍵登入。'
} else {
    Write-Host "帳號名稱：.\tools\Start-IntegratedSchedulingDemo.ps1 -ShowAccounts -Cohort $Cohort"
}
Write-Host '停止服務：.\tools\Stop-IntegratedSchedulingDemo.ps1'
Write-Host "日誌：$stateDir"
$savedCount = @(Get-ChildItem -LiteralPath $analyticsSavedDir -Filter 'live-*.json' -File -ErrorAction SilentlyContinue).Count
Write-Host "最佳化分析本機紀錄：$analyticsSavedDir（$savedCount 份；另有 3 份內建 10 人展示紀錄）"
if (-not $allOk) { Write-Bad '部分檢查沒有通過，請看上方訊息。'; exit 2 }
Write-Ok '全部檢查通過。'
exit 0
