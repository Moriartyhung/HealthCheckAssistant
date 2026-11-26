
param(
    [Parameter(Mandatory)]
    [string]$Python,
    [string]$JavaHome = $env:JAVA_HOME,
    [switch]$SinglePatient,
    [ValidateSet(10, 30, 50, 100)]
    [int]$Cohort = 10
)

$ErrorActionPreference = 'Stop'
$pythonExecutable = (Resolve-Path -LiteralPath $Python).Path
if ([string]::IsNullOrWhiteSpace($JavaHome)) {
    throw 'Set JAVA_HOME to a JDK 17 installation or pass -JavaHome.'
}
$JavaHome = (Resolve-Path -LiteralPath $JavaHome).Path
$null = Resolve-Path -LiteralPath (Join-Path $JavaHome 'bin\java.exe')
& $pythonExecutable -E -s -B -c "import sys, ortools, hc_sched; sys.exit(0 if sys.version_info[:3] == (3, 14, 0) and ortools.__version__ == '9.15.6755' else 1)"
if ($LASTEXITCODE -ne 0) { throw 'Expected the pinned CPython 3.14.0 and OR-Tools 9.15.6755 runtime.' }
if (Get-NetTCPConnection -LocalPort 8080,1 -State Listen -ErrorAction SilentlyContinue) {
    throw 'Port 8080 or the offline JDBC placeholder port 1 is occupied.'
}

$root = Split-Path -Parent $PSScriptRoot
$username = Read-Host 'Local synthetic demo username'
$password = Read-Host 'Local synthetic demo password (at least 12 ASCII characters)' -AsSecureString
$overrides = @{
    JAVA_HOME = $JavaHome
    SPRING_PROFILES_ACTIVE = 'v2-local-dev'
    SPRING_PROFILES_INCLUDE = $null
    SPRING_APPLICATION_JSON = $null
    V2_TEST_AUTH_ENABLED = 'true'
    V2_TEST_PERMISSIONS = 'V2_READ,V2_PREVIEW'
    V2_TEST_USERNAME = $username
    V2_TEST_PASSWORD = [System.Net.NetworkCredential]::new('', $password).Password
    V2_SCHEDULER_DEMO_ENABLED = 'true'
    V2_SCHEDULER_INTEGRATED_ENABLED = 'true'
    V2_SCHEDULER_INTEGRATED_SINGLE_PATIENT = $SinglePatient.IsPresent.ToString().ToLowerInvariant()
    V2_SCHEDULER_INTEGRATED_COHORT = $Cohort.ToString([Globalization.CultureInfo]::InvariantCulture)
    V2_SCHEDULER_DEMO_PYTHON = $pythonExecutable
    V2_SCHEDULER_DEMO_SCRIPT_DIR = (Join-Path $root 'scheduler-offline')
    V2_SCHEDULER_DEMO_PYTHONPATH = $null
    DB_URL = 'jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE'
    DB_USERNAME = 'integrated_demo_offline'
    DB_PASSWORD = [guid]::NewGuid().ToString('N')
}
Remove-Variable password
$previous = @{}
foreach ($name in $overrides.Keys) {
    $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}

Push-Location (Join-Path $root 'backend')
try {
    foreach ($name in $overrides.Keys) {
        [Environment]::SetEnvironmentVariable($name, $overrides[$name], 'Process')
    }

    $serverOptions = @(
        '--spring.config.location=classpath:/application.yml'
        '--spring.profiles.active=v2-local-dev'
        '--server.address=127.0.0.1'
        '--server.port=8080'
        '--server.forward-headers-strategy=none'
        '--spring.sql.init.mode=never'
        "--spring.datasource.url=$env:DB_URL"
    )
    & .\mvnw.cmd '-Dmaven.test.skip=true' spring-boot:run "-Dspring-boot.run.arguments=$($serverOptions -join ' ')"
    if ($LASTEXITCODE -ne 0) { throw 'The local synthetic demo backend did not start.' }
} finally {
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
    }
    Pop-Location
}
