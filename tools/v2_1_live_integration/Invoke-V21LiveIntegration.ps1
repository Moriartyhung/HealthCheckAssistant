# V2.1 three-client live integration: start the local synthetic backend with the official launcher
# (tools\Start-IntegratedSchedulingDemo.ps1), run e2e_live.mjs against it, stop it with tools\Stop-IntegratedSchedulingDemo.ps1.
# Cohort 10, then cohort 100 (override with $env:HC_COHORTS = '10').
# Credentials are random for this run only. They are kept in a DPAPI-encrypted file under backend\target (ignored by Git,
# readable only by the current Windows user) for the launcher, passed to Node through this process's environment, never
# printed or logged, and the file is deleted at the end. No Oracle.
# Usage (from the clone root): powershell -NoProfile -ExecutionPolicy Bypass -File tools\v2_1_live_integration\Invoke-V21LiveIntegration.ps1
# Needs the synthetic runtime (tools\Initialize-SyntheticScheduler.ps1), JDK 17+, Node 22+ and free ports 8080 and 1.
# Logs and results go to backend\target\v2_1_live_integration (ignored by Git).
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$out = Join-Path $root 'backend\target\v2_1_live_integration'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$status = Join-Path $out 'e_e2e_status.log'
"START $(Get-Date -Format o)" | Set-Content $status
$start = Join-Path $root 'tools\Start-IntegratedSchedulingDemo.ps1'
$stop = Join-Path $root 'tools\Stop-IntegratedSchedulingDemo.ps1'
$credentialFile = Join-Path $out 'e2e-credentials.xml'

function Random([int]$n) { -join ((1..$n) | ForEach-Object { [char[]]'abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789' | Get-Random }) }
function Credential([string]$user, [string]$pass) {
    New-Object Management.Automation.PSCredential($user, (ConvertTo-SecureString $pass -AsPlainText -Force))
}

$cohorts = if ($env:HC_COHORTS) { $env:HC_COHORTS -split ',' | ForEach-Object { [int]$_ } } else { 10, 100 }
try {
    foreach ($cohort in $cohorts) {
        $read = @{ user = 'e2e-reader-' + (Random 6); pass = Random 24 }
        $write = @{ user = 'e2e-writer-' + (Random 6); pass = Random 24 }
        $patientPass = Random 24
        [pscustomobject]@{ Reader = (Credential $read.user $read.pass); Writer = (Credential $write.user $write.pass)
            Patient = (Credential 'P001' $patientPass) } | Export-Clixml -LiteralPath $credentialFile

        & $start -Cohort $cohort -CredentialFile $credentialFile -NoPrompt *> (Join-Path $out "e_launcher_$cohort.log")
        $launcher = $LASTEXITCODE
        Copy-Item -LiteralPath (Join-Path $root 'backend\target\local-demo\backend.log') -Destination (Join-Path $out "e_backend_$cohort.log") -ErrorAction SilentlyContinue
        "LAUNCHER_EXIT=$launcher $cohort $(Get-Date -Format o)" | Add-Content $status
        if ($launcher -eq 0) {
            $env:HC_COHORT = "$cohort"; $env:HC_OUT = $out
            $env:HC_READ_USER = $read.user; $env:HC_READ_PASS = $read.pass
            $env:HC_WRITE_USER = $write.user; $env:HC_WRITE_PASS = $write.pass
            $env:HC_PATIENT_PASS = $patientPass
            & node (Join-Path $PSScriptRoot 'e2e_live.mjs') *> (Join-Path $out "e_e2e_$cohort.log")
            "E2E_EXIT=$LASTEXITCODE $cohort $(Get-Date -Format o)" | Add-Content $status
        }
        & $stop *>> (Join-Path $out "e_launcher_$cohort.log")
        Copy-Item -LiteralPath (Join-Path $root 'backend\target\local-demo\backend.log') -Destination (Join-Path $out "e_backend_$cohort.log") -ErrorAction SilentlyContinue
        "BACKEND_STOPPED $cohort $(Get-Date -Format o)" | Add-Content $status
        foreach ($k in 'HC_READ_PASS', 'HC_WRITE_PASS', 'HC_PATIENT_PASS') { [Environment]::SetEnvironmentVariable($k, $null, 'Process') }
        if ($launcher -ne 0) { break }
    }
} finally {
    if (Test-Path -LiteralPath $credentialFile) { Remove-Item -LiteralPath $credentialFile }
    foreach ($k in 'HC_READ_PASS', 'HC_WRITE_PASS', 'HC_PATIENT_PASS') { [Environment]::SetEnvironmentVariable($k, $null, 'Process') }
}
"END $(Get-Date -Format o)" | Add-Content $status
