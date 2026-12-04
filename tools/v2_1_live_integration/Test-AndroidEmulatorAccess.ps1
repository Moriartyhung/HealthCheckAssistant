<#
.SYNOPSIS
  V2.1 F3: checks, from inside an Android emulator, that the local synthetic backend is reachable at
  http://10.0.2.2:8080/ with the same rules as on the PC: reads work, the write account can run P2/P3/P5/P6,
  the read account and patient accounts cannot write. Also installs both Debug APKs and saves a screenshot of each.

.DESCRIPTION
  - Starts the backend with tools\Start-IntegratedSchedulingDemo.ps1 (10 people) and random one-run credentials kept in a
    DPAPI file under backend\target (deleted at the end); stops it with tools\Stop-IntegratedSchedulingDemo.ps1.
  - Uses a running emulator if there is one (and leaves it running); otherwise boots the first AVD without a window and
    shuts down only that emulator at the end.
  - HTTP requests are sent from inside the emulator with its own network stack (toybox nc), so the backend sees exactly what
    an App would send through 10.0.2.2. This checks the network and permission path, not the App screens.
  Results: backend\target\v2_1_live_integration\f3_emulator.log, f3_patient.png, f3_staff.png (ignored by Git).
#>
[CmdletBinding()]
param([string]$Avd, [int]$BootTimeoutSec = 420)

$ErrorActionPreference = 'Stop'
# adb returns the backend's UTF-8 JSON; decode it as UTF-8, not the console code page.
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$out = Join-Path $root 'backend\target\v2_1_live_integration'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$log = Join-Path $out 'f3_emulator.log'
$credentialFile = Join-Path $out 'f3-credentials.xml'
"START $(Get-Date -Format o)" | Set-Content -LiteralPath $log -Encoding UTF8
function Log($text) { $text | Add-Content -LiteralPath $log -Encoding UTF8; Write-Host $text }
$results = New-Object System.Collections.Generic.List[object]
function Check($name, [bool]$ok, $detail) {
    $results.Add([pscustomobject]@{ step = $name; ok = $ok; detail = $detail })
    Log ("{0} [{1}] {2}" -f $(if ($ok) { 'PASS' } else { 'FAIL' }), $name, $detail)
}

$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$emulator = Join-Path $sdk 'emulator\emulator.exe'
if (-not (Test-Path $adb) -or -not (Test-Path $emulator)) { Log "Android SDK not found at $sdk"; exit 1 }

function Random([int]$n) { -join ((1..$n) | ForEach-Object { [char[]]'abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789' | Get-Random }) }
function Credential([string]$user, [string]$pass) { New-Object Management.Automation.PSCredential($user, (ConvertTo-SecureString $pass -AsPlainText -Force)) }
function Basic($user, $pass) { [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${user}:$pass")) }

$read = @{ user = 'f3-reader-' + (Random 6); pass = Random 24 }
$write = @{ user = 'f3-writer-' + (Random 6); pass = Random 24 }
$patientPass = Random 24
$serial = $null
$startedEmulator = $null
try {
    [pscustomobject]@{ Reader = (Credential $read.user $read.pass); Writer = (Credential $write.user $write.pass)
        Patient = (Credential 'P001' $patientPass) } | Export-Clixml -LiteralPath $credentialFile
    & (Join-Path $root 'tools\Start-IntegratedSchedulingDemo.ps1') -Cohort 10 -CredentialFile $credentialFile -NoPrompt *> (Join-Path $out 'f3_launcher.log')
    if ($LASTEXITCODE -ne 0) { Log "launcher failed ($LASTEXITCODE), see f3_launcher.log"; exit 1 }
    Log 'backend up (launcher checks passed)'
    # Native tools (adb, emulator) write progress to stderr; do not turn that into terminating errors.
    $ErrorActionPreference = 'Continue'

    # ------------------------------------------------------------ emulator
    # Start the adb server detached, so it does not keep this script's redirected output open.
    $null = (Start-Process -FilePath $adb -ArgumentList 'start-server' -WindowStyle Hidden -PassThru).WaitForExit(30000)
    $running = @(& $adb devices | Select-String '^(emulator-\d+)\s+device' | ForEach-Object { $_.Matches[0].Groups[1].Value })
    if ($running.Count -gt 0) {
        $serial = $running[0]
        Log "using the running emulator $serial (left running)"
    } else {
        if (-not $Avd) { $Avd = (& $emulator -list-avds | Where-Object { $_ -match '\S' } | Select-Object -First 1).Trim() }
        Log "booting AVD $Avd without a window"
        $startedEmulator = Start-Process -FilePath $emulator -PassThru -WindowStyle Hidden `
            -ArgumentList '-avd', $Avd, '-no-window', '-no-audio', '-no-boot-anim', '-no-snapshot-save', '-gpu', 'swiftshader_indirect'
        $deadline = (Get-Date).AddSeconds($BootTimeoutSec)
        while ((Get-Date) -lt $deadline -and -not $serial) {
            Start-Sleep -Seconds 3
            $serial = @(& $adb devices | Select-String '^(emulator-\d+)\s+device' | ForEach-Object { $_.Matches[0].Groups[1].Value }) | Select-Object -First 1
        }
        while ($serial -and (Get-Date) -lt $deadline -and ((& $adb -s $serial shell getprop sys.boot_completed 2>$null) -join '').Trim() -ne '1') { Start-Sleep -Seconds 3 }
        if (-not $serial) { Log 'emulator did not come up'; exit 1 }
        Start-Sleep -Seconds 5
    }
    Log ("device: " + ((& $adb -s $serial shell getprop ro.build.version.release) -join '') + ' API ' + ((& $adb -s $serial shell getprop ro.build.version.sdk) -join ''))
    Log ('tools in emulator: ' + ((& $adb -s $serial shell 'which nc toybox curl 2>/dev/null') -join ' '))

    # One raw HTTP/1.0 request sent from inside the emulator to 10.0.2.2:8080 (the address the Apps use).
    function Emu([string]$method, [string]$path, [string]$auth, [string[]]$headers) {
        $lines = @("$method $path HTTP/1.0", 'Host: 10.0.2.2:8080', 'Accept: application/json')
        if ($auth) { $lines += "Authorization: Basic $auth" }
        if ($headers) { $lines += $headers }
        if ($method -eq 'POST') { $lines += 'Content-Length: 0' }
        $request = ($lines -join '\r\n') + '\r\n\r\n'
        $raw = (& $adb -s $serial shell "printf '$request' | nc -w 20 10.0.2.2 8080") -join "`n" -replace "`r", ''
        $status = if ($raw -match '^HTTP/1\.\d (\d{3})') { [int]$Matches[1] } else { 0 }
        # adb may turn each CRLF into separate line breaks, so find the JSON body by its first brace on a new line.
        $split = $raw.IndexOf("`n{")
        $body = if ($split -ge 0) { $raw.Substring($split + 1).Trim() } else { '' }
        $json = $null
        try { if ($body.StartsWith('{')) { $json = $body | ConvertFrom-Json } } catch { }
        if ($env:HC_F3_DEBUG) { "--- $method $path`n$raw" | Add-Content -LiteralPath (Join-Path $out 'f3_raw.log') -Encoding UTF8 }
        return [pscustomobject]@{ status = $status; raw = $raw; json = $json }
    }
    $mobile = 'X-HC-Demo-Client: android-synthetic'
    # The emulator's network comes up a little after boot: wait until 10.0.2.2:8080 answers.
    $probeDeadline = (Get-Date).AddSeconds(180)
    do {
        $ping = Emu GET '/api/v2/scheduler-demo/integrated' $null @()
        if ($ping.status -eq 0) { Start-Sleep -Seconds 3 }
    } while ($ping.status -eq 0 -and (Get-Date) -lt $probeDeadline)
    Log "10.0.2.2:8080 reachable from the emulator: HTTP $($ping.status) without login"
    $reader = Basic $read.user $read.pass
    $writer = Basic $write.user $write.pass
    $patient = Basic 'P001' $patientPass

    $r = Emu GET '/api/v2/scheduler-demo/integrated/mobile/directory' $reader @($mobile)
    Check 'F3-1 模擬器讀取（工作人員帳號）' ($r.status -eq 200) "HTTP $($r.status)"
    $r = Emu GET '/api/v2/scheduler-demo/integrated/mobile/me' $patient @($mobile)
    Check 'F3-2 模擬器讀取（受檢者 P001）' ($r.status -eq 200 -and $r.json.patientId -eq 'P001') "HTTP $($r.status) $($r.json.patientId)"

    # Initial plan through the admin Web path (local Origin, scheduler CSRF), sent from the emulator as well.
    $sc = Emu GET '/api/v2/scheduler-demo/csrf' $reader @()
    $schedulerCookie = if ($sc.raw -match 'HC_V2_SCHEDULER_CSRF=([^;\s]+)') { $Matches[1] } else { '' }
    $admin = @('Origin: http://127.0.0.1:5173', "Cookie: HC_V2_SCHEDULER_CSRF=$schedulerCookie", "X-HC-SCHEDULER-CSRF: $($sc.json.token)")
    $r = Emu POST '/api/v2/scheduler-demo/integrated/initial' $reader $admin
    Log "initial submit: HTTP $($r.status)"
    $h = @{ Authorization = "Basic $reader" }
    do { Start-Sleep -Seconds 1; $v = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/v2/scheduler-demo/integrated' -Headers $h } while ($v.status -eq 'INITIAL_RUNNING')
    $r = Emu POST '/api/v2/scheduler-demo/integrated/apply' $reader ($admin + @("X-HC-Demo-Plan-Version: $($v.candidateVersion)"))
    $v = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/v2/scheduler-demo/integrated' -Headers $h
    Check 'F3-0 初排與套用' ($v.status -eq 'ACTIVE') "apply HTTP $($r.status)，狀態 $($v.status)，Solver $($v.solverStatus)"

    # Write chain from the emulator.
    $c = Emu GET '/api/v2/plan-store/csrf' $writer @()
    Check 'F3-3 寫入帳號通過「僅限本機」檢查' ($c.status -eq 200 -and $c.json.token) "HTTP $($c.status)（模擬器經 10.0.2.2 連入，後端看到的來源是本機）"
    $cookie = if ($c.raw -match 'HC_V2_PLANSTORE_CSRF=([^;\s]+)') { $Matches[1] } else { '' }
    $r = Emu GET '/api/v2/plan-store/csrf' $reader @()
    Check 'F3-4 讀取帳號不能寫入' ($r.status -eq 403 -and $r.raw -notmatch '僅允許本機') "HTTP $($r.status) $($r.json.code)"
    $r = Emu GET '/api/v2/plan-store/csrf' $patient @()
    Check 'F3-5 受檢者不能使用工作人員寫入' ($r.status -in 401, 403) "HTTP $($r.status) $($r.json.code)"

    $me = (Emu GET '/api/v2/scheduler-demo/integrated/mobile/me' $patient @($mobile)).json
    $sid = $v.sessionId
    $task = $me.next.taskId
    $state = (Emu GET "/api/v2/sessions/$sid/plan-state" $reader @()).json
    $wh = @("Cookie: HC_V2_PLANSTORE_CSRF=$cookie", "X-HC-V2-CSRF: $($c.json.token)")
    $r = Emu POST "/api/v2/sessions/$sid/tasks/$task/start" $writer ($wh + @("Idempotency-Key: f3-s-$(Random 8)", "X-HC-State-Rev: $($state.revision)"))
    Check 'F3-6 P2 開始（從模擬器）' ($r.status -eq 200 -and $r.json.outcome -eq 'APPLIED') "HTTP $($r.status) $($r.json.outcome) $($r.json.code) 任務 $task"
    $r = Emu POST "/api/v2/sessions/$sid/tasks/$task/complete" $patient ($wh + @("Idempotency-Key: f3-p-$(Random 8)", "X-HC-State-Rev: $($r.json.revision)"))
    Check 'F3-7 受檢者不能完成檢查' ($r.status -in 401, 403) "HTTP $($r.status) $($r.json.code)"
    $state = (Emu GET "/api/v2/sessions/$sid/plan-state" $reader @()).json
    $r = Emu POST "/api/v2/sessions/$sid/tasks/$task/complete" $writer ($wh + @("Idempotency-Key: f3-c-$(Random 8)", "X-HC-State-Rev: $($state.revision)"))
    Check 'F3-8 P3 完成（從模擬器）' ($r.status -eq 200 -and $r.json.outcome -eq 'APPLIED') "HTTP $($r.status) $($r.json.outcome) $($r.json.code)"
    do { Start-Sleep -Seconds 1; $v = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/v2/scheduler-demo/integrated' -Headers $h } while ($v.status -eq 'REPLANNING')
    Check 'F3-9 完成後自動重排' ($v.status -eq 'ACTIVE') "$($v.status) $($v.errorCode)"
    $state = (Emu GET "/api/v2/sessions/$sid/plan-state" $reader @()).json
    $p5 = Emu POST "/api/v2/sessions/$sid/replans" $writer ($wh + @("X-HC-State-Rev: $($state.revision)"))
    Check 'F3-10 P5 重排候選（從模擬器）' ($p5.status -eq 200 -and $p5.json.javaValidation -eq 'PASSED') "HTTP $($p5.status) $($p5.json.solverStatus) $($p5.json.code)"
    if ($p5.status -eq 200) {
        $p6 = Emu POST "/api/v2/sessions/$sid/plans/$($p5.json.candidateVersion)/activate" $writer ($wh + @("X-HC-State-Rev: $($p5.json.baseRevision)"))
        Check 'F3-11 P6 套用（從模擬器）' ($p6.status -eq 200 -and $p6.json.outcome -eq 'ACTIVATED') "HTTP $($p6.status) $($p6.json.outcome)"
        $app = (Emu GET '/api/v2/scheduler-demo/integrated/mobile/me' $patient @($mobile)).json
        Check 'F3-12 受檢者 App 路徑看到新版本' ($app.planVersion -eq $p5.json.candidateVersion) "$($app.planVersion)"
    }

    # ------------------------------------------------------------ APKs: install and launch (screens are not driven)
    foreach ($app in @(@('patient', 'HealthCheckPatientAndroid', 'com.healthcheck.patient'), @('staff', 'HealthCheckStaffAndroid', 'com.healthcheck.staff'))) {
        $apk = Join-Path $root "mobile-app\$($app[1])\app\build\outputs\apk\debug\app-debug.apk"
        if (-not (Test-Path $apk)) { Check "F3-APK $($app[0])" $false "找不到 $apk"; continue }
        $install = (& $adb -s $serial install -r $apk 2>&1) -join ' '
        & $adb -s $serial shell monkey -p $app[2] -c android.intent.category.LAUNCHER 1 *> $null
        Start-Sleep -Seconds 6
        $shot = Join-Path $out "f3_$($app[0]).png"
        & $adb -s $serial shell screencap -p /sdcard/f3.png
        & $adb -s $serial pull /sdcard/f3.png $shot *> $null
        $front = (& $adb -s $serial shell dumpsys activity activities 2>$null | Select-String 'topResumedActivity|mResumedActivity' | Select-Object -First 1) -join ''
        Check "F3-APK $($app[0]) 安裝與啟動" ($install -match 'Success' -and $front -match [regex]::Escape($app[2])) "$install；前景 $($front.Trim())"
    }
} finally {
    & (Join-Path $root 'tools\Stop-IntegratedSchedulingDemo.ps1') -Quiet
    if ($startedEmulator -and $serial) { & $adb -s $serial emu kill *> $null; Log "emulator $serial shut down" }
    if (Test-Path -LiteralPath $credentialFile) { Remove-Item -LiteralPath $credentialFile }
    $failed = @($results | Where-Object { -not $_.ok }).Count
    $results | ConvertTo-Json -Depth 3 | Set-Content -LiteralPath (Join-Path $out 'f3_emulator.json') -Encoding UTF8
    Log "SUMMARY pass=$($results.Count - $failed) fail=$failed"
}
