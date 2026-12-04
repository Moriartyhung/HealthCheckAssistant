# V2.1 E: start the local synthetic backend (same settings as tools\Start-IntegratedSchedulingDemo.ps1, plus the A2 write
# account and the U1 patient accounts), run e2e_live.mjs, stop the backend. Cohort 10, then cohort 100 once.
# Credentials are random for this run only, live in this process's memory and the child processes' environment,
# and are never written to a file or a log. No Oracle: JDBC points at the offline placeholder like the official launcher.
$ErrorActionPreference = 'Stop'
# Usage (from the clone root): powershell -NoProfile -ExecutionPolicy Bypass -File tools\v2_1_live_integration\Invoke-V21LiveIntegration.ps1
# Optional: $env:HC_COHORTS = '10' (default '10,100'). Needs the synthetic runtime (tools\Initialize-SyntheticScheduler.ps1), Node 22+
# and a free port 8080. Logs and results go to backend\target\v2_1_live_integration (ignored by Git).
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$out = Join-Path $root 'backend\target\v2_1_live_integration'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$python = Join-Path $root 'backend\target\stage06-synthetic-runtime\venv\Scripts\python.exe'
$status = Join-Path $out 'e_e2e_status.log'
"START $(Get-Date -Format o)" | Set-Content $status

function Random([int]$n) { -join ((1..$n) | ForEach-Object { [char[]]'abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789' | Get-Random }) }

$cohorts = if ($env:HC_COHORTS) { $env:HC_COHORTS -split ',' | ForEach-Object { [int]$_ } } else { 10, 100 }
foreach ($cohort in $cohorts) {
    if (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue) { "PORT_8080_BUSY $cohort" | Add-Content $status; break }
    $read = @{ user = 'e2e-reader-' + (Random 6); pass = Random 24 }
    $write = @{ user = 'e2e-writer-' + (Random 6); pass = Random 24 }
    $patientPass = Random 24
    $vars = @{
        SPRING_PROFILES_ACTIVE = 'v2-local-dev'; SPRING_PROFILES_INCLUDE = $null; SPRING_APPLICATION_JSON = $null
        V2_TEST_AUTH_ENABLED = 'true'; V2_TEST_PERMISSIONS = 'V2_READ,V2_PREVIEW'
        V2_TEST_USERNAME = $read.user; V2_TEST_PASSWORD = $read.pass
        V2_SCHEDULER_DEMO_ENABLED = 'true'; V2_SCHEDULER_INTEGRATED_ENABLED = 'true'
        V2_SCHEDULER_INTEGRATED_SINGLE_PATIENT = 'false'; V2_SCHEDULER_INTEGRATED_COHORT = "$cohort"
        V2_SCHEDULER_DEMO_PYTHON = $python; V2_SCHEDULER_DEMO_SCRIPT_DIR = (Join-Path $root 'scheduler-offline'); V2_SCHEDULER_DEMO_PYTHONPATH = $null
        V2_DEMO_PLANSTORE_ENABLED = 'true'; V2_EXECUTION_TEST_USERNAME = $write.user; V2_EXECUTION_TEST_PASSWORD = $write.pass
        V2_DEMO_PATIENT_ACCOUNTS_ENABLED = 'true'; V2_DEMO_PATIENT_PASSWORD = $patientPass
        HC_PLANSTORE_ORACLE_ENABLED = $null
        DB_URL = 'jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE'; DB_USERNAME = 'integrated_demo_offline'; DB_PASSWORD = [guid]::NewGuid().ToString('N')
    }
    foreach ($k in $vars.Keys) { [Environment]::SetEnvironmentVariable($k, $vars[$k], 'Process') }
    $runArgs = '--spring.config.location=classpath:/application.yml --spring.profiles.active=v2-local-dev --server.address=127.0.0.1 --server.port=8080 --server.forward-headers-strategy=none --spring.sql.init.mode=never --spring.datasource.url=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE'
    $log = Join-Path $out "e_backend_$cohort.log"
    $backend = Start-Process -FilePath 'cmd.exe' -WorkingDirectory (Join-Path $root 'backend') -WindowStyle Minimized -PassThru `
        -ArgumentList '/c', "mvnw.cmd -B -Dmaven.test.skip=true spring-boot:run `"-Dspring-boot.run.arguments=$runArgs`" > `"$log`" 2>&1"
    "BACKEND_STARTED $cohort $(Get-Date -Format o)" | Add-Content $status
    $auth = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("$($read.user):$($read.pass)"))
    $up = $false
    for ($i = 0; $i -lt 180 -and -not $up; $i++) {
        Start-Sleep -Seconds 2
        try { $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:8080/api/v2/scheduler-demo/integrated' -Headers @{ Authorization = $auth } -TimeoutSec 5; $up = $r.StatusCode -eq 200 } catch { }
    }
    "BACKEND_UP=$up $cohort $(Get-Date -Format o)" | Add-Content $status
    if ($up) {
        $env:HC_COHORT = "$cohort"; $env:HC_OUT = $out
        $env:HC_READ_USER = $read.user; $env:HC_READ_PASS = $read.pass
        $env:HC_WRITE_USER = $write.user; $env:HC_WRITE_PASS = $write.pass
        $env:HC_PATIENT_PASS = $patientPass
        & node (Join-Path $PSScriptRoot 'e2e_live.mjs') *> (Join-Path $out "e_e2e_$cohort.log")
        "E2E_EXIT=$LASTEXITCODE $cohort $(Get-Date -Format o)" | Add-Content $status
    }
    & taskkill.exe /T /F /PID $backend.Id | Out-Null
    for ($i = 0; $i -lt 30 -and (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue); $i++) { Start-Sleep -Seconds 1 }
    "BACKEND_STOPPED $cohort $(Get-Date -Format o)" | Add-Content $status
    foreach ($k in 'HC_READ_PASS', 'HC_WRITE_PASS', 'HC_PATIENT_PASS', 'V2_TEST_PASSWORD', 'V2_EXECUTION_TEST_PASSWORD', 'V2_DEMO_PATIENT_PASSWORD') { [Environment]::SetEnvironmentVariable($k, $null, 'Process') }
    if (-not $up) { break }
}
"END $(Get-Date -Format o)" | Add-Content $status
