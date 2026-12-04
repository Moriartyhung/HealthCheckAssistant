<#
.SYNOPSIS
  安全停止 Start-IntegratedSchedulingDemo.ps1 這一次啟動的展示服務。

.DESCRIPTION
  只停止 backend\target\local-demo\state.json 記錄的程序（及其子程序），而且只有在程序編號與啟動時間都相符時才停止，
  避免誤停其他服務。不會依連接埠停止任何程式。
#>
[CmdletBinding()]
param([switch]$Quiet)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$statePath = Join-Path $root 'backend\target\local-demo\state.json'
function Say($message, $color) { if (-not $Quiet) { Write-Host $message -ForegroundColor $color } }

if (-not (Test-Path -LiteralPath $statePath)) { Say '[OK]   沒有由啟動器記錄的展示服務。' Green; exit 0 }
$state = Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json
foreach ($entry in @($state.processes)) {
    $process = Get-Process -Id $entry.pid -ErrorAction SilentlyContinue
    if (-not $process) { Say "[OK]   $($entry.name) 已經停止。" Green; continue }
    $recorded = [datetime]::Parse($entry.startTime, [Globalization.CultureInfo]::InvariantCulture, [Globalization.DateTimeStyles]::RoundtripKind)
    if ([math]::Abs(($process.StartTime - $recorded).TotalSeconds) -gt 2) {
        Say "[略過] PID $($entry.pid) 已不是本工具啟動的 $($entry.name)（啟動時間不同），不停止。" Yellow
        continue
    }
    & taskkill.exe /T /F /PID $entry.pid | Out-Null
    Say "[OK]   已停止 $($entry.name)（PID $($entry.pid) 及其子程序）。" Green
}
for ($i = 0; $i -lt 30 -and (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue); $i++) { Start-Sleep -Seconds 1 }
Remove-Item -LiteralPath $statePath
if (Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue) {
    Say '[注意] 8080 仍有程式在使用，它不是這次由啟動器啟動的服務，本工具不會停止它。' Yellow
} else {
    Say '[OK]   展示服務已停止。' Green
}
exit 0
