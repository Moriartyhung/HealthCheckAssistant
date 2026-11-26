$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$python = & (Join-Path $PSScriptRoot 'Initialize-SyntheticScheduler.ps1')

Push-Location (Join-Path $root 'backend')
try {
    .\mvnw.cmd -B '-Dtest=Stage06SyntheticE2eTest' "-Dscheduler.dynamic.python=$python" test
    if ($LASTEXITCODE -ne 0) { throw "The Stage 06 demo failed (exit $LASTEXITCODE)." }
    Get-Content -Raw -LiteralPath 'target/stage06-synthetic-e2e/report.json'
} finally {
    Pop-Location
}
