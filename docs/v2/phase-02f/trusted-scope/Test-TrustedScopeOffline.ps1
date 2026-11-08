[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$JavaHome,
    [string]$MavenCommand,
    [switch]$Full
)
$ErrorActionPreference='Stop'
# Run in a separate PowerShell process with -File. No credentials, service startup or global environment changes.
$repoRoot=(Resolve-Path (Join-Path $PSScriptRoot '../../../..')).Path
$java=Join-Path $JavaHome 'bin/java.exe'
if(!(Test-Path -LiteralPath $java)){ throw 'Java 17 home not found' }
$version=(& $java --version | Out-String)
if($LASTEXITCODE -ne 0 -or $version -notmatch '(?m)^(java|openjdk) 17[.]'){ throw 'This acceptance runner requires Java 17' }
if(!$MavenCommand){
    $cached=Join-Path $env:USERPROFILE '.m2/wrapper/dists'
    $candidate=Get-ChildItem -LiteralPath $cached -Recurse -Filter mvn.cmd -ErrorAction SilentlyContinue |
        Where-Object { $_.FullName -match '3[.]9[.]11' } | Select-Object -First 1
    if(!$candidate){ throw 'Pass -MavenCommand with an existing Maven executable; this runner does not download tools' }
    $MavenCommand=$candidate.FullName
}
if(!(Test-Path -LiteralPath $MavenCommand)){ throw 'Maven executable not found' }
$agent=Join-Path $env:USERPROFILE '.m2/repository/org/mockito/mockito-core/5.17.0/mockito-core-5.17.0.jar'
if(!(Test-Path -LiteralPath $agent)){ throw 'Required Mockito agent is not cached; no download attempted' }
$build=Join-Path $repoRoot ('backend/target/phase02f3-verify-'+[Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $build | Out-Null
$gitArgs=@('-c',('safe.directory='+$repoRoot.Replace('\','/')),'-C',$repoRoot)
$files=@(git @gitArgs ls-files --cached --others --exclude-standard -- backend/src backend/pom.xml)
if($LASTEXITCODE -ne 0 -or !$files){ throw 'Cannot enumerate backend source' }
foreach($path in $files){
    $destination=Join-Path $build $path.Substring(8)
    New-Item -ItemType Directory -Force (Split-Path -Parent $destination) | Out-Null
    Copy-Item -LiteralPath (Join-Path $repoRoot $path) -Destination $destination
}
$variables=@{
    JAVA_HOME=$JavaHome; PATH=($JavaHome+'\bin;'+$env:PATH);
    DB_URL='jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE'; DB_USERNAME='OFFLINE'; DB_PASSWORD='OFFLINE';
    SPRING_DATASOURCE_URL='jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE';
    SPRING_DATASOURCE_USERNAME='OFFLINE'; SPRING_DATASOURCE_PASSWORD='OFFLINE';
    SPRING_SQL_INIT_MODE='never'; SPRING_PROFILES_ACTIVE='';
    SPRING_APPLICATION_JSON=''; SPRING_CONFIG_LOCATION=''; SPRING_CONFIG_ADDITIONAL_LOCATION='';
    SPRING_CONFIG_IMPORT=''; SPRING_PROFILES_INCLUDE='';
    MAVEN_OPTS=''; MAVEN_ARGS=''; JAVA_TOOL_OPTIONS=''; JDK_JAVA_OPTIONS='';
    V2_TEST_AUTH_ENABLED='false'; V2_DRAFT_SESSION_WRITE_ENABLED='false'; V2_LOCAL_VISIT_SCOPE_ENABLED='false'
}
$old=@{}
foreach($key in $variables.Keys){ $old[$key]=[Environment]::GetEnvironmentVariable($key,'Process') }
$log=Join-Path $build 'verification.log'
$selection=if($Full){'*Test'}else{'LocalVisitScope*Test,V2VisitScopeConfigurationTest,VisitRead*Test'}
try {
    foreach($key in $variables.Keys){ [Environment]::SetEnvironmentVariable($key,$variables[$key],'Process') }
    Push-Location $build
    try {
        # Windows PowerShell 5 treats redirected native stderr as ErrorRecord; Maven's exit code is authoritative.
        $ErrorActionPreference='Continue'
        & $MavenCommand -o "-Dtest=$selection" "-DargLine=-javaagent:`"$agent`"" package *> $log
        $code=$LASTEXITCODE
    } finally { $ErrorActionPreference='Stop'; Pop-Location }
} finally {
    foreach($key in $variables.Keys){ [Environment]::SetEnvironmentVariable($key,$old[$key],'Process') }
}
Get-Content -LiteralPath $log -Tail 15
Write-Output "Log: $log"
if($code -ne 0){ throw "Offline verification failed (exit $code)" }
$tests=0;$failures=0;$errors=0;$skipped=0
$reports=@(Get-ChildItem -LiteralPath (Join-Path $build 'target/surefire-reports') -Filter 'TEST-*.xml')
foreach($report in $reports){
    [xml]$xml=Get-Content -LiteralPath $report.FullName
    $tests+=[int]$xml.testsuite.tests; $failures+=[int]$xml.testsuite.failures
    $errors+=[int]$xml.testsuite.errors; $skipped+=[int]$xml.testsuite.skipped
}
[pscustomobject]@{Suites=$reports.Count;Tests=$tests;Failures=$failures;Errors=$errors;Skipped=$skipped} | ConvertTo-Json -Compress
if($tests -eq 0 -or $failures -or $errors -or $skipped){ throw 'Surefire verification is not fully green' }
