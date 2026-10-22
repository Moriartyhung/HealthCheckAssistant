# Offline tests only. No live HTTP calls, Oracle, or credential prompts.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
Import-Module (Join-Path $PSScriptRoot 'DraftSessionAcceptance.psm1') -Force
$root = Join-Path ([IO.Path]::GetTempPath()) ('hc-e6-offline-' + [guid]::NewGuid().ToString('N'))
$calls = [Collections.Generic.List[string]]::new()
$transport = { param($method,$path,$body,$token,$anonymous) $calls.Add($method); [pscustomobject]@{
    Status=503; Body=[pscustomobject]@{code='FEATURE_DISABLED'}; Location=$null; Cookie=$null } }.GetNewClosure()
$result = Invoke-DraftSessionAcceptance -Mode CheckDisabled -Send $transport -FreshSend $transport -StateDirectory $root
if ($result.State -cne 'DISABLED' -or $calls.Count -ne 1 -or $calls[0] -cne 'GET') {
    throw 'FAIL: disabled observation must use one GET and no POST.'
}
Write-Output 'PASS: disabled observation uses GET only.'

$script:passed=1
function Assert-Test($condition,[string]$name) { if(-not $condition){throw ('FAIL: '+$name)} }
function New-Fixture {
    $rules=[pscustomobject]@{rulesetId='9999999999999999998';versionCode='TCHR2026_608BA873D2379FB0B04A';status='DRAFT';rowVersion='0';operationallyUsable=$false;schedulingReady=$false}
    $ready=[pscustomobject]@{sessionId='9999999999999999999';rulesetStatus='DRAFT';stateRev='0';rowVersion='0';activeCalRev=$null;
        canSaveDraft=$true;canRegisterVisit=$false;canOpen=$false;canExecute=$false;schedulingReady=$false;assessmentStatus='PARTIALLY_EVALUATED'}
    $row=[pscustomobject]@{sessionId='9999999999999999999';sessionCode='E6-SAFETY-20261020-01';rulesetId=$rules.rulesetId;versionCode=$rules.versionCode;
        mode='LIVE';status='DRAFT';startsAt=$null;endsAt=$null;localDate=$null;timezoneRegion='Asia/Taipei';activeCalRev=$null;stateRev='0';rowVersion='0';readiness=$ready}
    $state=[pscustomobject]@{Calls=[Collections.Generic.List[string]]::new();Posts=0;Exists=$false;Payload=$null;Rules=$rules;Row=$row;
        Disabled=$false;Probe=401;Csrf=200;BadCookie=$false;BadLocation=$false;Timeout=$false;NotVisible=$false;PostStatus=201;
        ChangeRevision=$false;RaceCode=$false;RulesReads=0;ListReads=0;FailFresh=$false}
    $send={param($method,$path,$body,$token,$anonymous)
        $state.Calls.Add($method+' '+$path)
        $response=[pscustomobject]@{Status=200;Body=$null;Location=$null;Cookie=$null}
        if($path -ceq '/api/v2/security/csrf') {
            if($anonymous){$response.Status=$state.Probe;$response.Body=[pscustomobject]@{code='UNAUTHENTICATED'}
                if($state.Disabled){$response.Status=503;$response.Body.code='FEATURE_DISABLED'}}
            else {$response.Status=$state.Csrf;$response.Body=[pscustomobject]@{headerName='X-HC-V2-CSRF';token='synthetic-masked-token'}
                $response.Cookie=[pscustomobject]@{Value='synthetic-cookie';HttpOnly=$true;Path='/api/v2';StrictSessionHostOnly=(-not $state.BadCookie)}}
        } elseif($path -like '/api/v2/rulesets/*') {
            $state.RulesReads++; if($state.ChangeRevision -and $state.RulesReads -gt 1){$state.Rules.rowVersion='1'}
            # Each HTTP JSON parse creates a new object; do not alias the previous snapshot in the fake.
            $response.Body=$state.Rules | ConvertTo-Json -Compress | ConvertFrom-Json
        } elseif($method -ceq 'POST') {
            $state.Posts++;$state.Payload=$body;$state.Exists=(-not $state.NotVisible)
            if($state.Timeout){throw 'synthetic timeout - must never appear in tool output'}
            $response.Status=$state.PostStatus;$response.Body=$state.Row;$response.Location='/api/v2/sessions/9999999999999999999'
            if($state.BadLocation){$response.Location='http://untrusted.invalid/collect'}
        } elseif($path.StartsWith('/api/v2/sessions?',[StringComparison]::Ordinal)) {
            $state.ListReads++; if($state.RaceCode -and $state.ListReads -gt 1){$state.Exists=$true}
            if($state.Exists){$response.Body=[pscustomobject]@{items=@($state.Row);total=1}}
            else {$response.Body=[pscustomobject]@{items=@();total=0}}
        } elseif($path -like '*/readiness') {$response.Body=$state.Row.readiness}
        else {$response.Body=$state.Row}
        return $response
    }.GetNewClosure()
    $fresh={param($method,$path,$body,$token,$anonymous)
        if($state.FailFresh){throw 'synthetic read failure'}
        & $send $method $path $body $token $anonymous
    }.GetNewClosure()
    $directory=Join-Path $root ([guid]::NewGuid().ToString('N'))
    $null=[IO.Directory]::CreateDirectory($directory)
    [IO.File]::WriteAllText((Join-Path $directory 'disabled-observation.json'),
        '{"endpoint":"http://127.0.0.1:8080","code":"E6-SAFETY-20261020-01","state":"DISABLED"}')
    return [pscustomobject]@{State=$state;Send=$send;Fresh=$fresh;Directory=$directory}
}
function Run-Fixture($fixture,[string]$mode='Submit',[scriptblock]$confirm={param($phrase) $phrase}) {
    Invoke-DraftSessionAcceptance -Mode $mode -Send $fixture.Send -FreshSend $fixture.Fresh -StateDirectory $fixture.Directory -Confirm $confirm
}
function Expect-Stop($fixture,[string]$name,[string]$code,[scriptblock]$action) {
    $caught=$false
    try { & $action | Out-Null } catch { $caught=$true; Assert-Test ($_.Exception.Message -like ('*'+$code+'*')) ($name+' expected safe stop') }
    Assert-Test $caught ($name+' must stop')
    $script:passed++;Write-Output ('PASS: '+$name)
}
$f=New-Fixture
$r=Run-Fixture $f
Assert-Test ($r.State -ceq 'CREATED_201_AND_READONLY_VERIFIED' -and $f.State.Posts -eq 1) 'success exactly once'
$payload=$f.State.Payload | ConvertFrom-Json
Assert-Test ($payload.expectedRulesetRowVersion -is [string] -and $payload.expectedRulesetRowVersion -ceq '0' -and
    $null -eq $payload.startsAt -and $null -eq $payload.endsAt -and @($payload.PSObject.Properties).Count -eq 6) 'fixed payload'
$script:passed++;Write-Output 'PASS: successful fixed payload with fresh readback.'

$f=New-Fixture; $f.State.Disabled=$true
Expect-Stop $f 'mode spelling cannot fall into submit' 'MODE_EXACT' { Run-Fixture $f 'checkdisabled' }
Assert-Test ($f.State.Calls.Count -eq 0) 'invalid mode must not even send GET'

$f=New-Fixture; $f.State.Disabled=$true
Expect-Stop $f 'disabled gate blocks enabled flow' 'HTTP_PRECONDITION' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 0) 'disabled no POST'

foreach($status in @(200,403,404,500,302)) {
    $f=New-Fixture; $f.State.Probe=$status
    Expect-Stop $f ('unexpected anonymous probe '+$status) 'HTTP_PRECONDITION' { Run-Fixture $f }
    Assert-Test ($f.State.Posts -eq 0) 'probe failure no POST'
}
foreach($status in @(401,403,503)) {
    $f=New-Fixture;$f.State.Csrf=$status
    Expect-Stop $f ('csrf identity/gate '+$status) 'HTTP_PRECONDITION' { Run-Fixture $f }
    Assert-Test ($f.State.Posts -eq 0) 'csrf failure no POST'
}
$f=New-Fixture;$f.State.BadCookie=$true
Expect-Stop $f 'cookie contract rejected' 'CSRF_CONTRACT' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 0) 'cookie failure no POST'

$f=New-Fixture;$f.State.Exists=$true
Expect-Stop $f 'existing code stops' 'SESSION_CODE_PRECONDITION' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 0) 'existing row no POST'

$f=New-Fixture;$f.State.Rules.status='APPROVED'
Expect-Stop $f 'approved is outside approved DRAFT test' 'RESPONSE_CONTRACT' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 0) 'non-DRAFT no POST'

$f=New-Fixture;$f.State.Rules.rowVersion=0
Expect-Stop $f 'numeric rowVersion is not silently coerced' 'RULESET_REVISION' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 0) 'invalid revision no POST'

$f=New-Fixture
Expect-Stop $f 'confirmation cancelled' 'CONFIRMATION_CANCELLED' { Run-Fixture $f 'Submit' {param($phrase) 'no'} }
Assert-Test ($f.State.Posts -eq 0 -and -not [IO.File]::Exists((Join-Path $f.Directory 'E6-SAFETY-20261020-01.attempt.json'))) 'cancel no reservation or POST'

$f=New-Fixture;$f.State.ChangeRevision=$true
Expect-Stop $f 'parent changed after confirmation' 'RULESET_CHANGED' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 0) 'changed revision no POST'

$f=New-Fixture;$f.State.RaceCode=$true
Expect-Stop $f 'code appeared after confirmation' 'SESSION_CODE_PRECONDITION' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 0) 'racing existing code no POST'

$f=New-Fixture
$r=Run-Fixture $f 'Preflight'
Assert-Test ($r.State -ceq 'PREFLIGHT_ONLY' -and $f.State.Posts -eq 0) 'preflight no POST'
$script:passed++;Write-Output 'PASS: preflight obtains CSRF but never POSTs.'

$f=New-Fixture;$f.State.Timeout=$true
Expect-Stop $f 'timeout with committed row queries instead of retry' 'POST_UNCONFIRMED_ROW_PRESENT' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 1 -and $f.State.Calls[$f.State.Calls.Count-1] -ceq 'GET /api/v2/sessions?sessionCode=E6-SAFETY-20261020-01') 'timeout final GET'
Expect-Stop $f 'relaunch after timeout cannot retry' 'ATTEMPT_ALREADY_RESERVED' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 1) 'no second POST'

$f=New-Fixture;$f.State.Timeout=$true;$f.State.NotVisible=$true
Expect-Stop $f 'timeout not visible is not proof of rollback' 'POST_UNCONFIRMED_NOT_VISIBLE' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 1) 'not visible no retry'

$f=New-Fixture;$f.State.Timeout=$true;$f.State.FailFresh=$true
Expect-Stop $f 'timeout plus failed lookup remains unknown' 'POST_UNCONFIRMED_READBACK_FAILED' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 1) 'failed lookup no retry'

foreach($status in @(400,401,403,409,500,302)) {
    $f=New-Fixture;$f.State.PostStatus=$status
    Expect-Stop $f ('non-201 stops and looks up '+$status) 'POST_UNCONFIRMED' { Run-Fixture $f }
    Assert-Test ($f.State.Posts -eq 1) 'non-201 no retry'
}
$f=New-Fixture;$f.State.BadLocation=$true
Expect-Stop $f 'untrusted Location is never followed' 'POST_UNCONFIRMED' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 1 -and -not ($f.State.Calls -match 'untrusted')) 'no credential forwarding'

$f=New-Fixture;$f.State.Exists=$true;$f.State.Row.readiness.canSaveDraft=$false
$r=Run-Fixture $f 'Verify'
Assert-Test ($r.State -ceq 'READONLY_VERIFIED_NOT_PROOF_OF_201' -and $f.State.Posts -eq 0 -and -not ($f.State.Calls -match '/security/csrf')) 'verify works without enabled gate'
$script:passed++;Write-Output 'PASS: Verify is read-only and does not need the write gate.'

$f=New-Fixture
Expect-Stop $f 'Verify clearly reports an absent session' 'SESSION_NOT_FOUND_NO_RESUBMIT' { Run-Fixture $f 'Verify' }
Assert-Test ($f.State.Posts -eq 0 -and -not [IO.File]::Exists((Join-Path $f.Directory 'E6-SAFETY-20261020-01.attempt.json'))) 'missing Verify never reserves or posts'
$f=New-Fixture
$malformedLookup={param($method,$path,$body,$token,$anonymous)
    [pscustomobject]@{Status=200;Body=[pscustomobject]@{total=0;items=$null};Location=$null;Cookie=$null}
}
Expect-Stop $f 'malformed list is not reported as a confirmed absence' 'SESSION_CODE_PRECONDITION' {
    Invoke-DraftSessionAcceptance -Mode Verify -Send $f.Send -FreshSend $malformedLookup -StateDirectory $f.Directory
}
Assert-Test ($f.State.Posts -eq 0) 'malformed lookup never writes'

# Real confirmation logic; only the console input boundary is replaced. No credentials are used.
$confirmationPhrase='CREATE ONCE ORCL HEALTH_CHECK E6-SAFETY-20261020-01 V1=3/5/5/4/12/9 REV=0'
function New-InputFixture($answers) {
    $inputState=@{Answers=@($answers);Reads=0}
    $reader={param($prompt)
        if ($inputState.Reads -ge $inputState.Answers.Count) { throw 'unexpected extra read' }
        $answer=$inputState.Answers[$inputState.Reads]; $inputState.Reads++
        return ,$answer
    }.GetNewClosure()
    return [pscustomobject]@{State=$inputState;Reader=$reader}
}
foreach($answers in @(
    @{Values=@($confirmationPhrase);Reads=1},
    @{Values=@('',$confirmationPhrase);Reads=2},
    @{Values=@($null,'   ',$confirmationPhrase);Reads=3}
)) {
    $inputFixture=New-InputFixture $answers.Values
    $confirmed=Read-DraftSessionConfirmation -Phrase $confirmationPhrase -ReadLine $inputFixture.Reader -CanInteract {$true}
    Assert-Test ($confirmed -is [string] -and $confirmed -ceq $confirmationPhrase -and $inputFixture.State.Reads -eq $answers.Reads) 'exact confirmation after bounded blank prompts'
    $script:passed++;Write-Output ('PASS: exact confirmation on input '+$answers.Reads)
}
$inputFixture=New-InputFixture @('',' ','')
Expect-Stop $null 'three empty inputs safely cancel' 'CONFIRMATION_EMPTY_LIMIT' {
    Read-DraftSessionConfirmation -Phrase $confirmationPhrase -ReadLine $inputFixture.Reader -CanInteract {$true}
}
Assert-Test ($inputFixture.State.Reads -eq 3) 'empty retry is bounded'
foreach($badInput in @($confirmationPhrase.ToLowerInvariant(),($confirmationPhrase+' '),('"'+$confirmationPhrase+'"'),'no')) {
    $inputFixture=New-InputFixture @($badInput,$confirmationPhrase)
    Expect-Stop $null 'nonempty mismatch cannot approve or retry' 'CONFIRMATION_MISMATCH' {
        Read-DraftSessionConfirmation -Phrase $confirmationPhrase -ReadLine $inputFixture.Reader -CanInteract {$true}
    }
    Assert-Test ($inputFixture.State.Reads -eq 1) 'mismatch stops before next input'
}
Expect-Stop $null 'noninteractive console refuses before reading' 'INTERACTIVE_CONSOLE_REQUIRED' {
    Read-DraftSessionConfirmation -Phrase $confirmationPhrase -ReadLine {throw 'must not read'} -CanInteract {$false}
}
Expect-Stop $null 'input failure is a safe pre-POST stop' 'CONFIRMATION_INPUT_UNAVAILABLE' {
    Read-DraftSessionConfirmation -Phrase $confirmationPhrase -ReadLine {throw 'synthetic console failure'} -CanInteract {$true}
}
Expect-Stop $null 'multiple input objects cannot approve' 'CONFIRMATION_INPUT_INVALID' {
    Read-DraftSessionConfirmation -Phrase $confirmationPhrase -ReadLine {$confirmationPhrase;$confirmationPhrase} -CanInteract {$true}
}
$rehearsalInput=@{Reads=0}
$rehearsalReader={param($prompt) $rehearsalInput.Reads++; 'CREATE ONCE ORCL HEALTH_CHECK E6-SAFETY-20261020-01 V1=3/5/5/4/12/9 REV=OFFLINE-REHEARSAL'}.GetNewClosure()
$r=Invoke-DraftSessionConfirmationRehearsal -ReadLine $rehearsalReader -CanInteract {$true}
Assert-Test ($r.State -ceq 'OFFLINE_CONFIRMATION_PASSED' -and $r.PostAttempts -eq 0 -and $r.ApiCalls -eq 0 -and $rehearsalInput.Reads -eq 1) 'offline rehearsal succeeds without a transport or state directory'
$script:passed++;Write-Output 'PASS: rehearsal is separate from real revision and submission.'
Expect-Stop $null 'rehearsal never silently approves mismatch' 'CONFIRMATION_MISMATCH' {
    Invoke-DraftSessionConfirmationRehearsal -ReadLine { 'no' } -CanInteract {$true}
}
$f=New-Fixture
$emptyConfirm={param($phrase)
    Read-DraftSessionConfirmation -Phrase $phrase -ReadLine {''} -CanInteract {$true}
}
Expect-Stop $f 'exhausted confirmation cannot reserve or POST' 'CONFIRMATION_EMPTY_LIMIT' { Run-Fixture $f 'Submit' $emptyConfirm }
Assert-Test ($f.State.Posts -eq 0 -and -not [IO.File]::Exists((Join-Path $f.Directory 'E6-SAFETY-20261020-01.attempt.json'))) 'new confirmation failure preserves pre-reservation order'
$f=New-Fixture
$mismatchConfirm={param($phrase)
    Read-DraftSessionConfirmation -Phrase $phrase -ReadLine {'no'} -CanInteract {$true}
}
Expect-Stop $f 'nonempty confirmation mismatch cannot reserve or POST' 'CONFIRMATION_MISMATCH' { Run-Fixture $f 'Submit' $mismatchConfirm }
Assert-Test ($f.State.Posts -eq 0 -and -not [IO.File]::Exists((Join-Path $f.Directory 'E6-SAFETY-20261020-01.attempt.json'))) 'mismatch never reserves'
$f=New-Fixture
$inputFixture=New-InputFixture @('','',$confirmationPhrase)
$acceptedConfirm={param($phrase)
    Read-DraftSessionConfirmation -Phrase $phrase -ReadLine $inputFixture.Reader -CanInteract {$true}
}.GetNewClosure()
$r=Run-Fixture $f 'Submit' $acceptedConfirm
Assert-Test ($r.State -ceq 'CREATED_201_AND_READONLY_VERIFIED' -and $f.State.Posts -eq 1 -and $inputFixture.State.Reads -eq 3) 'accepted third input preserves exactly one simulated submission'
$script:passed++;Write-Output 'PASS: shared confirmation integrates with the one-attempt flow.'

$f=New-Fixture;$f.State.Row.readiness.canExecute=$true
Expect-Stop $f 'operational readiness never accepted' 'POST_UNCONFIRMED' { Run-Fixture $f }
Assert-Test ($f.State.Posts -eq 1) 'invalid returned state never retries'

$f=New-Fixture
$confirmRace={param($phrase)
    [IO.File]::WriteAllText((Join-Path $f.Directory 'E6-SAFETY-20261020-01.attempt.json'),'reserved by another offline worker')
    return $phrase
}.GetNewClosure()
$caught=$false;try {Run-Fixture $f 'Submit' $confirmRace | Out-Null}catch{$caught=$true}
Assert-Test ($caught -and $f.State.Posts -eq 0) 'atomic reservation blocks concurrent worker'
$script:passed++;Write-Output 'PASS: atomic cross-process reservation refuses an existing marker.'

# Constructing a real transport is safe; only invalid paths/methods are invoked and must fail BEFORE networking.
$wire=New-DraftSessionHttpTransport -AuthorizationProvider {throw 'Credential provider must not be called.'}
try {
    $stopped=$false;try {& $wire.Send 'GET' 'http://untrusted.invalid/' $null $null $false | Out-Null}catch{$stopped=$true}
    Assert-Test $stopped 'transport route allowlist'
    $stopped=$false;try {& $wire.FreshSend 'POST' '/api/v2/sessions' '{}' $null $false | Out-Null}catch{$stopped=$true}
    Assert-Test $stopped 'fresh readback rejects POST before network'
} finally {& $wire.Dispose}
$script:passed++;Write-Output 'PASS: HTTP transport rejects nonlocal paths and fresh POST offline.'
Write-Output ('TOTAL PASS: '+$script:passed+' offline cases; no network, Oracle, live credentials, or HTTP POST.')
