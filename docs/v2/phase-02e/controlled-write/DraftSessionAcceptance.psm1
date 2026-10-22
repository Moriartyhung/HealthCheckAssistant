Set-StrictMode -Version Latest
$script:Code = 'E6-SAFETY-20261020-01'
$script:Version = 'TCHR2026_608BA873D2379FB0B04A'
$script:Base = 'http://127.0.0.1:8080'
$script:ListPath = '/api/v2/sessions?sessionCode=E6-SAFETY-20261020-01'
$script:RulesPath = '/api/v2/rulesets/TCHR2026_608BA873D2379FB0B04A'

function Stop-Hc([string]$Code) {
    $exception = [InvalidOperationException]::new('HC_E6_' + $Code)
    $exception.Data['HcCode'] = $Code
    throw $exception
}
function Get-HcField($Object,[string]$Name) {
    if ($null -eq $Object -or $null -eq $Object.PSObject.Properties[$Name]) { Stop-Hc 'RESPONSE_CONTRACT' }
    # Preserve JSON [] as an empty array rather than letting the PowerShell pipeline turn it into null.
    return ,$Object.PSObject.Properties[$Name].Value
}
function Assert-HcText($Value,[string]$Expected) {
    if ($Value -isnot [string] -or $Value -cne $Expected) { Stop-Hc 'RESPONSE_CONTRACT' }
}
function Assert-HcId($Value) {
    if ($Value -isnot [string] -or $Value -cnotmatch '^[1-9][0-9]{0,18}$') { Stop-Hc 'RESPONSE_ID' }
}
function Assert-HcFalse($Value) {
    if ($Value -isnot [bool] -or $Value) { Stop-Hc 'OPERATIONAL_CAPABILITY' }
}
function Get-HcBody($Response,[int]$Status) {
    if ((Get-HcField $Response 'Status') -ne $Status) { Stop-Hc 'HTTP_PRECONDITION' }
    $body = Get-HcField $Response 'Body'
    if ($null -eq $body) { Stop-Hc 'RESPONSE_JSON' }
    return $body
}
function Assert-HcRuleset($Response) {
    $body = Get-HcBody $Response 200
    Assert-HcText (Get-HcField $body 'versionCode') $script:Version
    Assert-HcText (Get-HcField $body 'status') 'DRAFT'
    Assert-HcId (Get-HcField $body 'rulesetId')
    $revision = Get-HcField $body 'rowVersion'
    if ($revision -isnot [string] -or $revision -cnotmatch '^(0|[1-9][0-9]{0,18})$') { Stop-Hc 'RULESET_REVISION' }
    Assert-HcFalse (Get-HcField $body 'operationallyUsable')
    Assert-HcFalse (Get-HcField $body 'schedulingReady')
    return $body
}
function Assert-HcList($Response,[int]$Expected) {
    $body = Get-HcBody $Response 200
    $total = Get-HcField $body 'total'
    $items = Get-HcField $body 'items'
    if ($Expected -eq 1 -and ($total -is [int] -or $total -is [long]) -and $total -eq 0 -and
            $items -is [array] -and $items.Count -eq 0) { Stop-Hc 'SESSION_NOT_FOUND_NO_RESUBMIT' }
    if (($total -isnot [int] -and $total -isnot [long]) -or $total -ne $Expected -or
            $null -eq $items -or @($items).Count -ne $Expected) { Stop-Hc 'SESSION_CODE_PRECONDITION' }
    if ($Expected -eq 1) { return @($items)[0] }
}
function Assert-HcReadiness($Value,[string]$Id) {
    Assert-HcText (Get-HcField $Value 'sessionId') $Id
    Assert-HcText (Get-HcField $Value 'rulesetStatus') 'DRAFT'
    Assert-HcText (Get-HcField $Value 'stateRev') '0'
    Assert-HcText (Get-HcField $Value 'rowVersion') '0'
    if ($null -ne (Get-HcField $Value 'activeCalRev')) { Stop-Hc 'ACTIVE_CALENDAR' }
    foreach ($name in @('canRegisterVisit','canOpen','canExecute','schedulingReady')) {
        Assert-HcFalse (Get-HcField $Value $name)
    }
    if ((Get-HcField $Value 'canSaveDraft') -isnot [bool]) { Stop-Hc 'RESPONSE_CONTRACT' }
    Assert-HcText (Get-HcField $Value 'assessmentStatus') 'PARTIALLY_EVALUATED'
}
function Assert-HcSession($Value,$Ruleset) {
    $id = Get-HcField $Value 'sessionId'; Assert-HcId $id
    Assert-HcText (Get-HcField $Value 'sessionCode') $script:Code
    Assert-HcText (Get-HcField $Value 'versionCode') $script:Version
    Assert-HcText (Get-HcField $Value 'rulesetId') (Get-HcField $Ruleset 'rulesetId')
    Assert-HcText (Get-HcField $Value 'mode') 'LIVE'
    Assert-HcText (Get-HcField $Value 'status') 'DRAFT'
    Assert-HcText (Get-HcField $Value 'timezoneRegion') 'Asia/Taipei'
    Assert-HcText (Get-HcField $Value 'stateRev') '0'
    Assert-HcText (Get-HcField $Value 'rowVersion') '0'
    foreach ($name in @('startsAt','endsAt','localDate','activeCalRev')) {
        if ($null -ne (Get-HcField $Value $name)) { Stop-Hc 'SESSION_STATE' }
    }
    Assert-HcReadiness (Get-HcField $Value 'readiness') $id
    return $id
}
function Get-HcVerification([scriptblock]$Send,$Ruleset) {
    $row = Assert-HcList (& $Send 'GET' $script:ListPath $null $null $false) 1
    $id = Assert-HcSession $row $Ruleset
    $detail = Get-HcBody (& $Send 'GET' ('/api/v2/sessions/' + $id) $null $null $false) 200
    $detailId = Assert-HcSession $detail $Ruleset
    if ($detailId -cne $id) { Stop-Hc 'RESPONSE_ID' }
    $readiness = Get-HcBody (& $Send 'GET' ('/api/v2/sessions/' + $id + '/readiness') $null $null $false) 200
    Assert-HcReadiness $readiness $id
    $latest = Assert-HcRuleset (& $Send 'GET' $script:RulesPath $null $null $false)
    if ($latest.rowVersion -cne $Ruleset.rowVersion -or $latest.rulesetId -cne $Ruleset.rulesetId) { Stop-Hc 'RULESET_CHANGED' }
    return $id
}
function Write-HcRecord([string]$Path,$Value) {
    $null = [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Path))
    $bytes = [Text.Encoding]::UTF8.GetBytes(($Value | ConvertTo-Json -Compress))
    $stream = [IO.File]::Open($Path,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
    try { $stream.Write($bytes,0,$bytes.Length); $stream.Flush() } finally { $stream.Dispose() }
}
function Invoke-DraftSessionAcceptance {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory)][ValidateSet('CheckDisabled','Preflight','Submit','Verify')][string]$Mode,
        [Parameter(Mandatory)][scriptblock]$Send,
        [Parameter(Mandatory)][scriptblock]$FreshSend,
        [Parameter(Mandatory)][string]$StateDirectory,
        [scriptblock]$Confirm
    )
    # ValidateSet is case-insensitive in Windows PowerShell. Never let a misspelling reach the submit branch.
    if ($Mode -cnotin @('CheckDisabled','Preflight','Submit','Verify')) { Stop-Hc 'MODE_EXACT' }
    $attempt = Join-Path $StateDirectory 'E6-SAFETY-20261020-01.attempt.json'
    $disabled = Join-Path $StateDirectory 'disabled-observation.json'
    if ($Mode -ceq 'CheckDisabled') {
        $body = Get-HcBody (& $Send 'GET' '/api/v2/security/csrf' $null $null $true) 503
        Assert-HcText (Get-HcField $body 'code') 'FEATURE_DISABLED'
        $record = [ordered]@{endpoint=$script:Base;code=$script:Code;state='DISABLED';observedUtc=[DateTime]::UtcNow.ToString('o')}
        # Observation is not an attempt marker. Re-observing may replace only this non-secret receipt.
        $null = [IO.Directory]::CreateDirectory($StateDirectory)
        [IO.File]::WriteAllText($disabled,($record | ConvertTo-Json -Compress),[Text.UTF8Encoding]::new($false))
        return [pscustomobject]@{State='DISABLED';HTTP=503;PostAttempts=0}
    }
    if ($Mode -ceq 'Submit') {
        if ([IO.File]::Exists($attempt)) { Stop-Hc 'ATTEMPT_ALREADY_RESERVED_USE_VERIFY' }
        if (-not [IO.File]::Exists($disabled)) { Stop-Hc 'DISABLED_OBSERVATION_REQUIRED' }
        try { $prior = [IO.File]::ReadAllText($disabled) | ConvertFrom-Json } catch { Stop-Hc 'DISABLED_OBSERVATION_INVALID' }
        Assert-HcText (Get-HcField $prior 'endpoint') $script:Base
        Assert-HcText (Get-HcField $prior 'code') $script:Code
        Assert-HcText (Get-HcField $prior 'state') 'DISABLED'
    }
    if ($Mode -cne 'Verify') {
        # In this exact server chain, 401 here proves the enabled gate was passed, not that POST is authorized.
        $probe = Get-HcBody (& $Send 'GET' '/api/v2/security/csrf' $null $null $true) 401
        Assert-HcText (Get-HcField $probe 'code') 'UNAUTHENTICATED'
    }
    $ruleset = Assert-HcRuleset (& $Send 'GET' $script:RulesPath $null $null $false)
    if ($Mode -ceq 'Verify') {
        $id = Get-HcVerification $FreshSend $ruleset
        return [pscustomobject]@{State='READONLY_VERIFIED_NOT_PROOF_OF_201';SessionId=$id;PostAttempts=0}
    }
    $null = Assert-HcList (& $Send 'GET' $script:ListPath $null $null $false) 0
    $csrfResponse = & $Send 'GET' '/api/v2/security/csrf' $null $null $false
    $csrf = Get-HcBody $csrfResponse 200
    Assert-HcText (Get-HcField $csrf 'headerName') 'X-HC-V2-CSRF'
    $token = Get-HcField $csrf 'token'
    $cookie = Get-HcField $csrfResponse 'Cookie'
    if ($token -isnot [string] -or [string]::IsNullOrWhiteSpace($token) -or $token.Length -gt 4096 -or
            $token -match '[\r\n]' -or $null -eq $cookie -or $cookie.Value -ceq $token -or
            -not $cookie.HttpOnly -or $cookie.Path -cne '/api/v2' -or -not $cookie.StrictSessionHostOnly) {
        Stop-Hc 'CSRF_CONTRACT'
    }
    if ($Mode -ceq 'Preflight') {
        return [pscustomobject]@{State='PREFLIGHT_ONLY';RulesetRowVersion=$ruleset.rowVersion;PostAttempts=0}
    }
    if ($null -eq $Confirm) { Stop-Hc 'INTERACTIVE_CONFIRMATION_REQUIRED' }
    $phrase = 'CREATE ONCE ORCL HEALTH_CHECK E6-SAFETY-20261020-01 V1=3/5/5/4/12/9 REV=' + $ruleset.rowVersion
    if ((& $Confirm $phrase) -cne $phrase) { Stop-Hc 'CONFIRMATION_CANCELLED' }
    # Refresh AFTER human interaction; a change requires a new review, never silently changes the approved revision.
    $fresh = Assert-HcRuleset (& $Send 'GET' $script:RulesPath $null $null $false)
    if ($fresh.rowVersion -cne $ruleset.rowVersion -or $fresh.rulesetId -cne $ruleset.rulesetId) { Stop-Hc 'RULESET_CHANGED' }
    $null = Assert-HcList (& $Send 'GET' $script:ListPath $null $null $false) 0
    $payload = [ordered]@{sessionCode=$script:Code;versionCode=$script:Version;expectedRulesetRowVersion=$fresh.rowVersion;
        startsAt=$null;endsAt=$null;timezoneRegion='Asia/Taipei'} | ConvertTo-Json -Compress
    # CreateNew is an atomic cross-process reservation. It is never automatically removed or reset.
    Write-HcRecord $attempt ([ordered]@{endpoint=$script:Base;database='orcl';schema='HEALTH_CHECK';sessionCode=$script:Code;
        versionCode=$script:Version;rulesetRowVersion=$fresh.rowVersion;state='ATTEMPT_RESERVED';reservedUtc=[DateTime]::UtcNow.ToString('o')})
    try {
        $response = & $Send 'POST' '/api/v2/sessions' $payload $token $false
        $created = Get-HcBody $response 201
        $id = Assert-HcSession $created $fresh
        $location = Get-HcField $response 'Location'
        $expected = '/api/v2/sessions/' + $id
        if ($location -cne $expected -and $location -cne ($script:Base + $expected)) { Stop-Hc 'LOCATION_CONTRACT' }
        $verifiedId = Get-HcVerification $FreshSend $fresh
        if ($verifiedId -cne $id) { Stop-Hc 'RESPONSE_ID' }
        return [pscustomobject]@{State='CREATED_201_AND_READONLY_VERIFIED';HTTP=201;SessionId=$id;PostAttempts=1}
    } catch {
        # No retry, including on 4xx/5xx, transport exceptions, or a malformed 201. The marker remains.
        $outcome = 'READBACK_FAILED'
        try {
            $recheck = Get-HcBody (& $FreshSend 'GET' $script:ListPath $null $null $false) 200
            $total = Get-HcField $recheck 'total'
            if ($total -eq 0) { $outcome = 'NOT_VISIBLE_NOT_PROOF_OF_ROLLBACK' }
            elseif ($total -eq 1) { $outcome = 'ROW_PRESENT_USE_VERIFY_AND_SQL' }
            else { $outcome = 'COUNT_UNEXPECTED' }
        } catch { $outcome = 'READBACK_FAILED' }
        Stop-Hc ('POST_UNCONFIRMED_' + $outcome)
    }
}

function New-HcHttpClient {
    Add-Type -AssemblyName System.Net.Http
    $handler = [System.Net.Http.HttpClientHandler]::new()
    $handler.AllowAutoRedirect=$false; $handler.UseDefaultCredentials=$false; $handler.UseProxy=$false
    $handler.UseCookies=$true; $handler.CookieContainer=[Net.CookieContainer]::new()
    $client = [System.Net.Http.HttpClient]::new($handler)
    $client.Timeout=[TimeSpan]::FromSeconds(20); $client.MaxResponseContentBufferSize=1048576
    return [pscustomobject]@{Client=$client;Handler=$handler}
}
function Invoke-HcHttp($Connection,[scriptblock]$AuthorizationProvider,$Counter,[string]$Method,[string]$Path,$Json,$Token,[bool]$Anonymous) {
    $base='http://127.0.0.1:8080'
    $allowedGet = $Path -cin @('/api/v2/security/csrf','/api/v2/rulesets/TCHR2026_608BA873D2379FB0B04A',
        '/api/v2/sessions?sessionCode=E6-SAFETY-20261020-01') -or $Path -cmatch '^/api/v2/sessions/[1-9][0-9]{0,18}(/readiness)?$'
    if (($Method -ceq 'GET' -and -not $allowedGet) -or ($Method -cne 'GET' -and $Method -cne 'POST')) { throw 'Unsafe request blocked.' }
    if ($Method -ceq 'POST') {
        if ($Path -cne '/api/v2/sessions' -or $Counter.Posts -ne 0 -or $Anonymous) { throw 'Unsafe request blocked.' }
        $Counter.Posts++
    }
    $request=[System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::new($Method),($base+$Path))
    $response=$null
    try {
        if (-not $Anonymous) {
            $header = & $AuthorizationProvider
            $request.Headers.Authorization=[System.Net.Http.Headers.AuthenticationHeaderValue]::Parse($header)
            $null=$request.Headers.TryAddWithoutValidation('Origin',$base)
            $header=$null
        }
        if ($Method -ceq 'POST') {
            $null=$request.Headers.TryAddWithoutValidation('X-HC-V2-CSRF',[string]$Token)
            $request.Content=[System.Net.Http.StringContent]::new([string]$Json,[Text.Encoding]::UTF8,'application/json')
        }
        $response=$Connection.Client.SendAsync($request).GetAwaiter().GetResult()
        $body=$null
        if ($null -ne $response.Content.Headers.ContentType -and $response.Content.Headers.ContentType.MediaType -ceq 'application/json') {
            try { $body=$response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json } catch { $body=$null }
        }
        $location=$null; if ($null -ne $response.Headers.Location) { $location=$response.Headers.Location.OriginalString }
        $cookie=$null
        if ($Path -ceq '/api/v2/security/csrf' -and [int]$response.StatusCode -eq 200) {
            $stored=$Connection.Handler.CookieContainer.GetCookies([uri]($base+'/api/v2/'))['HC_V2_CSRF']
            $headers=@(); if ($response.Headers.Contains('Set-Cookie')) {
                $headers=@($response.Headers.GetValues('Set-Cookie') | Where-Object { $_.StartsWith('HC_V2_CSRF=',[StringComparison]::Ordinal) })
            }
            if ($null -ne $stored -and $headers.Count -eq 1) {
                $cookie=[pscustomobject]@{Value=$stored.Value;HttpOnly=$stored.HttpOnly;Path=$stored.Path;
                    StrictSessionHostOnly=($headers[0] -match '(?i);\s*SameSite=Strict(?:;|$)' -and
                        $headers[0] -notmatch '(?i);\s*(Domain|Expires|Max-Age)=' -and $stored.Domain -ceq '127.0.0.1')}
            }
        }
        return [pscustomobject]@{Status=[int]$response.StatusCode;Body=$body;Location=$location;Cookie=$cookie}
    } finally { if ($null -ne $response) { $response.Dispose() }; $request.Dispose() }
}
function New-DraftSessionHttpTransport {
    param([Parameter(Mandatory)][scriptblock]$AuthorizationProvider)
    $connection=New-HcHttpClient
    $counter=@{Posts=0}; $invokeHttp=${function:Invoke-HcHttp}; $makeClient=${function:New-HcHttpClient}
    $send = {param($method,$path,$json,$token,$anonymous)
        & $invokeHttp $connection $AuthorizationProvider $counter $method $path $json $token $anonymous
    }.GetNewClosure()
    $fresh = {param($method,$path,$json,$token,$anonymous)
        if ($method -cne 'GET') { throw 'Fresh verification accepts GET only.' }
        $freshClient=& $makeClient
        try { & $invokeHttp $freshClient $AuthorizationProvider $counter $method $path $json $token $anonymous }
        finally { $freshClient.Client.Dispose() }
    }.GetNewClosure()
    $dispose = { $connection.Client.Dispose() }.GetNewClosure()
    return [pscustomobject]@{Send=$send;FreshSend=$fresh;Dispose=$dispose}
}

function Read-DraftSessionConfirmation {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory)][ValidateNotNullOrEmpty()][string]$Phrase,
        [scriptblock]$ReadLine={param($prompt) Read-Host -Prompt $prompt},
        [scriptblock]$CanInteract={ $Host.Name -ceq 'ConsoleHost' -and -not [Console]::IsInputRedirected }
    )
    # Injection points replace only console I/O in offline tests. The entry always uses these defaults.
    $interactive=& $CanInteract
    if ($interactive -isnot [bool] -or -not $interactive) { Stop-Hc 'INTERACTIVE_CONSOLE_REQUIRED' }
    Write-Host '[CONFIRMATION INPUT START] This script is now waiting for your input.'
    Write-Host 'Copy ONLY the complete line below, without quotes or a PS prompt. Ctrl+C cancels.'
    Write-Host $Phrase
    for ($attempt=1; $attempt -le 3; $attempt++) {
        $answer=$null
        try { $answer=& $ReadLine ('Paste the complete line NOW ('+$attempt+'/3)') }
        catch { Stop-Hc 'CONFIRMATION_INPUT_UNAVAILABLE' }
        if ($null -ne $answer -and $answer -isnot [string]) { Stop-Hc 'CONFIRMATION_INPUT_INVALID' }
        if ([string]::IsNullOrWhiteSpace($answer)) {
            if ($attempt -eq 3) { Stop-Hc 'CONFIRMATION_EMPTY_LIMIT' }
            Write-Host 'Empty input: NOT confirmed. No POST. Still waiting; paste the full line at the next prompt.'
            continue
        }
        # Do not trim, coerce, ignore case, or accept a shorter approval word.
        if ($answer -cne $Phrase) { Stop-Hc 'CONFIRMATION_MISMATCH' }
        Write-Host '[CONFIRMATION INPUT END] Exact line accepted.'
        return $answer
    }
}

function Invoke-DraftSessionConfirmationRehearsal {
    [CmdletBinding()]
    param([scriptblock]$ReadLine,[scriptblock]$CanInteract)
    Write-Host 'OFFLINE REHEARSAL ONLY: no API, credentials, cookies, state files, or POST.'
    $parameters=@{Phrase='CREATE ONCE ORCL HEALTH_CHECK E6-SAFETY-20261020-01 V1=3/5/5/4/12/9 REV=OFFLINE-REHEARSAL'}
    if ($PSBoundParameters.ContainsKey('ReadLine')) { $parameters.ReadLine=$ReadLine }
    if ($PSBoundParameters.ContainsKey('CanInteract')) { $parameters.CanInteract=$CanInteract }
    $null=Read-DraftSessionConfirmation @parameters
    return [pscustomobject]@{State='OFFLINE_CONFIRMATION_PASSED';ApiCalls=0;PostAttempts=0}
}

Export-ModuleMember -Function Invoke-DraftSessionAcceptance,New-DraftSessionHttpTransport,Read-DraftSessionConfirmation,Invoke-DraftSessionConfirmationRehearsal
