# Windows PowerShell 5.1+. Run manually in a new -NoProfile process. Never dot-source this entry point.
[CmdletBinding()]
param([ValidateSet('CheckDisabled','Preflight','Submit','Verify','RehearseConfirmation')][string]$Mode='CheckDisabled')
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
$VerbosePreference='SilentlyContinue'; $DebugPreference='SilentlyContinue'

function Read-HcBasicHeader {
    $userSecret=$null; $passwordSecret=$null; $userPtr=[IntPtr]::Zero; $passwordPtr=[IntPtr]::Zero
    $username=$null; $password=$null; $bytes=$null
    try {
        $userSecret=Read-Host 'V2 username (masked)' -AsSecureString
        $passwordSecret=Read-Host 'V2 password (masked)' -AsSecureString
        $userPtr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($userSecret)
        $passwordPtr=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($passwordSecret)
        $username=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($userPtr)
        $password=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordPtr)
        if ([string]::IsNullOrWhiteSpace($username) -or $username.Length -gt 64 -or $username -cne $username.Trim() -or
                $username.Contains(':') -or $username -match '[\x00-\x1f\x7f-\x9f]' -or
                [string]::IsNullOrWhiteSpace($password) -or $password.Length -lt 12 -or $password.Length -gt 256) {
            throw 'Credential input rejected.'
        }
        $bytes=[Text.Encoding]::UTF8.GetBytes($username+':'+$password)
        return 'Basic '+[Convert]::ToBase64String($bytes)
    } finally {
        if ($userPtr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($userPtr) }
        if ($passwordPtr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordPtr) }
        if ($null -ne $bytes) { [Array]::Clear($bytes,0,$bytes.Length) }
        if ($null -ne $userSecret) { $userSecret.Dispose() }
        if ($null -ne $passwordSecret) { $passwordSecret.Dispose() }
        $username=$null; $password=$null
    }
}

$transport=$null; $authCache=@{Header=$null}; $exitCode=0
try {
    Import-Module (Join-Path $PSScriptRoot 'DraftSessionAcceptance.psm1') -Force
    if ($Mode -cnotin @('CheckDisabled','Preflight','Submit','Verify','RehearseConfirmation')) {
        $modeError=[InvalidOperationException]::new('Exact mode spelling required.')
        $modeError.Data['HcCode']='MODE_EXACT'; throw $modeError
    }
    if ($Mode -ceq 'RehearseConfirmation') {
        # Branch BEFORE local state access, credentials, or transport construction. Never falls through.
        $result=Invoke-DraftSessionConfirmationRehearsal
    } else {
    if ([string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) { throw 'Local state directory unavailable.' }
    $stateDirectory=Join-Path $env:LOCALAPPDATA 'HealthCheckAssistant\Phase02E6'
    $readBasic=${function:Read-HcBasicHeader}
    $authorizationProvider={
        if ($null -eq $authCache.Header) { $authCache.Header=& $readBasic }
        return $authCache.Header
    }.GetNewClosure()
    $transport=New-DraftSessionHttpTransport -AuthorizationProvider $authorizationProvider
    $confirmation={param($phrase)
        Write-Host 'Target: http://127.0.0.1:8080 -> manually verified orcl / HEALTH_CHECK.'
        Write-Host 'Payload: fixed approved code/version; startsAt=null; endsAt=null; timezoneRegion=Asia/Taipei.'
        Write-Host 'Confirm SQL precheck PASS, retained row approved, and V1 counts 3/5/5/4/12/9.'
        Write-Host 'Exactly ONE POST attempt. No automatic retry or cleanup. Marker remains even on timeout.'
        return Read-DraftSessionConfirmation -Phrase $phrase
    }
    $result=Invoke-DraftSessionAcceptance -Mode $Mode -Send $transport.Send -FreshSend $transport.FreshSend `
        -StateDirectory $stateDirectory -Confirm $confirmation
    }
    # Result contains only whitelisted state/HTTP/session-id/revision, never response bodies or credentials.
    $result | ConvertTo-Json -Compress
} catch {
    $safeCode='UNEXPECTED_FAILURE'; $errorCursor=$_.Exception
    for ($i=0; $null -ne $errorCursor -and $i -lt 8; $i++) {
        if ($errorCursor.Data.Contains('HcCode') -and [string]$errorCursor.Data['HcCode'] -cmatch '^[A-Z0-9_]+$') {
            $safeCode=[string]$errorCursor.Data['HcCode']; break
        }
        $errorCursor=$errorCursor.InnerException
    }
    if ($Mode -ceq 'RehearseConfirmation') {
        [Console]::Error.WriteLine('STOP: '+$safeCode+'. OFFLINE rehearsal ended; no API, credentials, state files, or POST. You may rerun RehearseConfirmation.')
    } else {
        [Console]::Error.WriteLine('STOP: '+$safeCode+'. No retry. If an attempt marker exists, use Verify and fresh SQL review.')
    }
    if ($safeCode -ceq 'SESSION_NOT_FOUND_NO_RESUBMIT') {
        [Console]::Error.WriteLine('No session found for E6-SAFETY-20261020-01. This GET does not prove rollback; do not automatically resubmit.')
    } elseif ($safeCode -cin @('CONFIRMATION_CANCELLED','CONFIRMATION_EMPTY_LIMIT','CONFIRMATION_MISMATCH',
            'CONFIRMATION_INPUT_INVALID','CONFIRMATION_INPUT_UNAVAILABLE','INTERACTIVE_CONSOLE_REQUIRED')) {
        [Console]::Error.WriteLine('Confirmation was NOT accepted. This flow made no POST attempt and created no attempt marker.')
        [Console]::Error.WriteLine('The script is ending. Do NOT enter the confirmation line at a PS command prompt. Use RehearseConfirmation first.')
    }
    $exitCode=1
} finally {
    if ($null -ne $transport) { & $transport.Dispose }
    $authCache.Header=$null
}
exit $exitCode
