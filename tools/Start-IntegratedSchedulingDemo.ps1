
param(
    [Parameter(Mandatory)]
    [string]$Python,
    [string]$JavaHome = 'C:\Program Files\Java\jdk-17'
)

$ErrorActionPreference = 'Stop'
$pythonExecutable = (Resolve-Path -LiteralPath $Python).Path
$null = Resolve-Path -LiteralPath (Join-Path $JavaHome 'bin\java.exe')
& $pythonExecutable -E -s -B -c "import sys, ortools, hc_sched; sys.exit(0 if sys.version_info[:3] == (3, 14, 0) and ortools.__version__ == '9.15.6755' else 1)"
if ($LASTEXITCODE -ne 0) { throw 'Expected the pinned CPython 3.14.0 and OR-Tools 9.15.6755 runtime.' }
if (Get-NetTCPConnection -LocalPort 8080,1 -State Listen -ErrorAction SilentlyContinue) {
    throw 'Port 8080 or the offline JDBC placeholder port 1 is occupied.'
}

$root = Split-Path -Parent $PSScriptRoot
Push-Location (Join-Path $root 'backend')
try {
    $env:JAVA_HOME = $JavaHome
    $env:SPRING_PROFILES_ACTIVE = 'v2-local-dev'
    $env:SPRING_PROFILES_INCLUDE = $null
    $env:SPRING_APPLICATION_JSON = $null
    $env:V2_TEST_AUTH_ENABLED = 'true'
    $env:V2_TEST_PERMISSIONS = 'V2_READ,V2_PREVIEW'
    $env:V2_TEST_USERNAME = Read-Host 'Local synthetic demo username'
    $password = Read-Host 'Local synthetic demo password (at least 12 ASCII characters)' -AsSecureString
    $env:V2_TEST_PASSWORD = [System.Net.NetworkCredential]::new('', $password).Password
    Remove-Variable password
    $env:V2_SCHEDULER_DEMO_ENABLED = 'true'
    $env:V2_SCHEDULER_INTEGRATED_ENABLED = 'true'
    $env:V2_SCHEDULER_DEMO_PYTHON = $pythonExecutable
    $env:V2_SCHEDULER_DEMO_SCRIPT_DIR = (Join-Path $root 'scheduler-offline')
    $env:V2_SCHEDULER_DEMO_PYTHONPATH = $null
    $env:DB_URL = 'jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE'
    $env:DB_USERNAME = 'integrated_demo_offline'
    $env:DB_PASSWORD = [guid]::NewGuid().ToString('N')

    $serverOptions = @(
        '--spring.config.location=classpath:/application.yml'
        '--spring.profiles.active=v2-local-dev'
        '--server.address=127.0.0.1'
        '--server.port=8080'
        '--server.forward-headers-strategy=none'
        '--spring.sql.init.mode=never'
        "--spring.datasource.url=$env:DB_URL"
    )
    & .\mvnw.cmd -o '-Dmaven.test.skip=true' spring-boot:run "-Dspring-boot.run.arguments=$($serverOptions -join ' ')"
    if ($LASTEXITCODE -ne 0) { throw 'The local synthetic demo backend did not start.' }
} finally {
    Remove-Item Env:V2_TEST_USERNAME,Env:V2_TEST_PASSWORD,Env:DB_PASSWORD -ErrorAction SilentlyContinue
    Pop-Location
}
