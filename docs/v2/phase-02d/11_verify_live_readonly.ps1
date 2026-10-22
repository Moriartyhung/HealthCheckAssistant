# Run manually in the user's own PowerShell session. GET only; never prints credentials or raw responses.
[CmdletBinding()]
param([ValidateRange(1,65535)][int]$Port = 8080, [switch]$CheckReadOnlyIdentity)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
Add-Type -AssemblyName System.Net.Http
$version = 'TCHR2026_608BA873D2379FB0B04A'
$base = "http://127.0.0.1:$Port"
$handler = $null; $client = $null; $basic = $null; $readBasic = $null; $credential = $null

function Assert-Live([bool]$Condition, [string]$Label) {
    if (!$Condition) { throw ('CHECK_FAILED: ' + $Label) }
    Write-Output ('PASS ' + $Label)
}
function Invoke-LiveGet([string]$Path, [string]$Authorization) {
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::Get, ($base + $Path))
    $response = $null
    try {
        if ($Authorization) { $request.Headers.Authorization = [System.Net.Http.Headers.AuthenticationHeaderValue]::new('Basic', $Authorization) }
        $response = $client.SendAsync($request).GetAwaiter().GetResult()
        $content = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        $json = $null
        try { $json = ConvertFrom-Json -InputObject $content -ErrorAction Stop } catch { }
        [pscustomobject]@{ Status = [int]$response.StatusCode; Json = $json; Challenge = $response.Headers.WwwAuthenticate.ToString() }
    } catch { throw ('TRANSPORT_FAILED: GET ' + $Path + ' (no response body or credentials logged)') }
    finally { if ($response) { $response.Dispose() }; $request.Dispose() }
}
function Get-Checked([string]$Path, [string]$Authorization, [int]$Expected) {
    $result = Invoke-LiveGet $Path $Authorization
    Write-Host ('GET ' + $Path + ' HTTP=' + $result.Status)
    if ($result.Status -ne $Expected) { throw ('UNEXPECTED_HTTP: ' + $Path + ' expected=' + $Expected + ' actual=' + $result.Status) }
    return $result
}
function Convert-Credential([System.Management.Automation.PSCredential]$Value) {
    # Header exists in this PowerShell process only. Never emit it or pass it as a command-line argument.
    return [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Value.UserName + ':' + $Value.GetNetworkCredential().Password))
}

try {
    # Verify the explicit port before contacting it. Do not choose an arbitrary listener or inspect process environments.
    $listeners = @(Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction Stop)
    $javaListeners = @($listeners | Where-Object {
        $_.LocalAddress -in @('127.0.0.1','0.0.0.0','::') -and
        (Get-Process -Id $_.OwningProcess -ErrorAction Stop).ProcessName -in @('java','javaw')
    })
    Assert-Live ($javaListeners.Count -gt 0) 'explicit port has a Java listener reachable on IPv4 loopback'
    Write-Host ('TIME=' + (Get-Date -Format o) + ' BASE=' + $base)
    $javaListeners | Select-Object LocalAddress,LocalPort,OwningProcess | Format-Table | Out-Host
    $handler = [System.Net.Http.HttpClientHandler]::new()
    $handler.AllowAutoRedirect = $false; $handler.UseProxy = $false; $handler.UseCookies = $false
    $client = [System.Net.Http.HttpClient]::new($handler)
    $client.Timeout = [TimeSpan]::FromSeconds(15)

    $paths = @('/api/v2/rulesets', "/api/v2/rulesets/$version",
        "/api/v2/rulesets/$version/exam-definitions", "/api/v2/rulesets/$version/locations",
        "/api/v2/rulesets/$version/checkpoints", "/api/v2/rulesets/$version/offerings",
        "/api/v2/rulesets/$version/exam-rules", "/api/v2/rulesets/$version/travel-times")
    foreach ($path in $paths) {
        $result = Get-Checked $path $null 401
        Assert-Live ($result.Json.code -eq 'UNAUTHENTICATED' -and $result.Challenge -match 'Basic') ('anonymous rejected: ' + $path)
    }

    if (![string]::IsNullOrWhiteSpace($env:V2_TEST_USERNAME) -and ![string]::IsNullOrWhiteSpace($env:V2_TEST_PASSWORD)) {
        $secure = ConvertTo-SecureString -String $env:V2_TEST_PASSWORD -AsPlainText -Force
        $credential = [System.Management.Automation.PSCredential]::new($env:V2_TEST_USERNAME, $secure)
    } else {
        $credential = Get-Credential -Message 'Enter the existing local V2 READ+PREVIEW identity; never paste it into chat'
    }
    if ($null -eq $credential) { throw 'NO_LEGAL_CREDENTIAL: stopped' }
    $basic = Convert-Credential $credential
    $credential = $null; $secure = $null
    $draft = Get-Checked '/api/v2/rulesets?status=DRAFT' $basic 200
    Assert-Live ($draft.Json.total -eq 1 -and @($draft.Json.items).Count -eq 1) 'HC_RULESET DRAFT API count=1 (not global table COUNT)'
    $summary = $draft.Json.items[0]
    Assert-Live ($summary.versionCode -ceq $version -and $summary.status -ceq 'DRAFT' -and $summary.previewOnly -eq $true -and $summary.operationallyUsable -eq $false -and $summary.schedulingReady -eq $false) 'DRAFT remains preview-only and not operational/scheduling ready'
    $detail = Get-Checked "/api/v2/rulesets/$version" $basic 200
    Assert-Live ($detail.Json.versionCode -ceq $version -and $detail.Json.status -ceq 'DRAFT' -and $null -eq $detail.Json.approvedAt -and $null -eq $detail.Json.approvedBy) 'ruleset detail remains unapproved DRAFT'
    $default = Get-Checked '/api/v2/rulesets' $basic 200
    $approved = Get-Checked '/api/v2/rulesets?status=APPROVED' $basic 200
    Assert-Live ($default.Json.total -eq 0 -and @($default.Json.items).Count -eq 0 -and $approved.Json.total -eq 0 -and @($approved.Json.items).Count -eq 0) 'default and explicit APPROVED are empty; no DRAFT fallback'

    $datasets = @{}
    foreach ($spec in @(
        @{ Path='exam-definitions'; Count=28; Table='HC_EXAM_DEF' },
        @{ Path='locations'; Count=5; Table='HC_LOCATION' },
        @{ Path='checkpoints'; Count=43; Table='HC_CHECKPOINT' },
        @{ Path='offerings'; Count=43; Table='HC_OFFERING' },
        @{ Path='exam-rules'; Count=28; Table='HC_EXAM_RULE' },
        @{ Path='travel-times'; Count=4; Table='HC_TRAVEL_TIME' }
    )) {
        $result = Get-Checked ("/api/v2/rulesets/$version/" + $spec.Path) $basic 200
        Assert-Live ($result.Json.total -eq $spec.Count -and @($result.Json.items).Count -eq $spec.Count -and $result.Json.versionCode -ceq $version -and $result.Json.rulesetStatus -ceq 'DRAFT' -and $result.Json.previewOnly -eq $true) ($spec.Table + ' version-scoped API count=' + $spec.Count + ', DRAFT')
        $datasets[$spec.Path] = $result.Json.items
    }
    $source = @(Get-Content -LiteralPath (Join-Path $PSScriptRoot '../reference/checkpoint_utf8.txt') -Encoding UTF8 | Where-Object { ![string]::IsNullOrWhiteSpace($_) })
    Assert-Live ($source.Count -eq 43) 'source checkpoint rows=43'
    foreach ($line in $source) {
        $parts = $line.Split(';')
        Assert-Live ($parts.Count -eq 3) 'source row has three fields'
        $checkpoint = @($datasets['checkpoints'] | Where-Object { $_.checkpointCode -ceq $parts[1] })
        $offering = @($datasets['offerings'] | Where-Object { $_.checkpointCode -ceq $parts[1] })
        Assert-Live ($checkpoint.Count -eq 1 -and $checkpoint[0].checkpointName -ceq $parts[0] -and $offering.Count -eq 1 -and $offering[0].sourceMinutes -eq [long]$parts[2] -and $offering[0].durationSec -eq (60 * [long]$parts[2])) ('source checkpoint name/code/minutes: ' + $parts[1])
    }
    $hard = @($datasets['exam-rules'] | Where-Object { $_.strength -eq 'HARD' })
    $soft = @($datasets['exam-rules'] | Where-Object { $_.strength -eq 'SOFT' })
    Assert-Live ($hard.Count -eq 2 -and $soft.Count -eq 26) 'HARD=2 SOFT=26'
    Assert-Live (@($datasets['travel-times'] | Where-Object { $_.recordKind -ne 'HINT' }).Count -eq 0) 'four travel records are HINT, not a full matrix'
    $hints = Get-Checked "/api/v2/rulesets/$version/travel-times?recordKind=EDGE" $basic 200
    Assert-Live ($hints.Json.total -eq 0 -and @($hints.Json.items).Count -eq 0) 'no fabricated travel EDGE'

    $v1exams = Get-Checked '/api/admin/exams' $null 200
    $v1progress = Get-Checked '/api/admin/progress' $null 200
    Assert-Live (@($v1exams.Json).Count -eq 5) 'V1 catalog API items=5'
    Assert-Live (@($v1progress.Json).Count -eq 3) 'V1 progress API items=3; no patient identities printed'

    if ($CheckReadOnlyIdentity) {
        # Requires a separately provisioned, authorized V2_READ-only identity. This script does not create/change one.
        $credential = Get-Credential -Message 'Existing separate V2_READ-only identity (not the PREVIEW account)'
        if ($null -eq $credential) { throw 'NO_READ_ONLY_CREDENTIAL: stopped' }
        $readBasic = Convert-Credential $credential
        $credential = $null
        $null = Get-Checked '/api/v2/rulesets?status=APPROVED' $readBasic 200
        foreach ($path in @('/api/v2/rulesets?status=DRAFT', "/api/v2/rulesets/$version", "/api/v2/rulesets/$version/offerings")) {
            $result = Get-Checked $path $readBasic 403
            Assert-Live ($result.Json.code -eq 'FORBIDDEN') ('READ-only DRAFT isolation: ' + $path)
        }
    } else { Write-Output 'UNVERIFIED: missing-PREVIEW live 403; no separate READ-only identity supplied' }
    Write-Output 'Completed selected HTTP checks only. No global Oracle COUNT/SESSION_USER verification; no database writes.'
} catch {
    # Never emit the caught ErrorRecord/request object which could include an Authorization header.
    $safe = $_.Exception.Message
    if ($safe -notmatch '^(CHECK_FAILED:|TRANSPORT_FAILED:|UNEXPECTED_HTTP:|NO_LEGAL_CREDENTIAL:|NO_READ_ONLY_CREDENTIAL:)') {
        $safe = 'LOCAL_CHECK_ABORTED: listener, credential input, or response structure check failed; no complete success claimed'
    }
    Write-Output ('STOP ' + $safe)
    throw $safe
} finally {
    $basic = $null; $readBasic = $null; $credential = $null; $secure = $null
    if ($client) { $client.Dispose() }; if ($handler) { $handler.Dispose() }
}
