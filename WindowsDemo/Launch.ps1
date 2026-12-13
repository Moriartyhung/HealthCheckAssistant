param([ValidateSet('Start','Patient','Staff','Stop','Check')]$Mode='Start')
$ErrorActionPreference='Stop'
try {
 Set-Location (Join-Path $PSScriptRoot '..')
 $state='backend\target\local-demo\state.json'
 if($Mode -eq 'Stop'){
   & powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\Stop-IntegratedSchedulingDemo.ps1
   if($LASTEXITCODE){throw '請查看上方停止訊息。'}
   return
 }
 $alive=@(if(Test-Path $state){(Get-Content $state -Raw -Encoding UTF8 | ConvertFrom-Json).processes | Where-Object {Get-Process -Id $_.pid -ErrorAction SilentlyContinue}})
 if($Mode -eq 'Check'){Write-Host "Active demo processes: $($alive.Count)"}
 if($Mode -eq 'Start'){
   if(!$alive.Count){
    Write-Host '正在啟動 100 人展示服務，請等待約 1–3 分鐘。'
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\Start-IntegratedSchedulingDemo.ps1 -Cohort 100 -WithWeb -OneClick -Engine V23 -InitialWorkers 4 -ReplanWorkers 2
    if($LASTEXITCODE){throw '服務未就緒，請查看上方訊息。'}
   } elseif($alive.Count -ne 2){throw '服務只啟動了一部分。請先確認不需要目前進度，再停止並重新啟動。'}
   Start-Process 'http://127.0.0.1:5173/admin'
 }
 $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { "$env:LOCALAPPDATA\Android\Sdk" }
 $adb = Join-Path $sdk 'platform-tools\adb.exe'
 $emu = Join-Path $sdk 'emulator\emulator.exe'
 if (!(Test-Path $adb)) { throw '找不到 adb，請設定 ANDROID_HOME。' }
 if (!(Test-Path $emu)) { throw '找不到 Android Emulator，請確認 SDK 安裝位置。' }
 if (!((& $emu -list-avds) -contains 'Pixel_6')) { throw '請在 Android Studio 的 Device Manager 建立名為 Pixel_6 的模擬器。' }
 $devices=& $adb devices
 if(!($devices -match '^emulator-5554\s') -and !(Get-Process 'qemu-system-x86_64' -ErrorAction SilentlyContinue)){
   if($Mode -eq 'Check'){throw 'Pixel 6 未開機'}
   Start-Process -FilePath $emu -ArgumentList '-avd Pixel_6 -no-snapshot-load -no-boot-anim' -WindowStyle Normal
 }
 Write-Host '正在連線 Pixel 6，第一次開機請等約 1–2 分鐘。'
 function Invoke-Pixel { & $adb -s emulator-5554 @args }
 for($i=0;$i -lt 100;$i++){
   if(((& $adb devices) -match '^emulator-5554\s+device') -and (Invoke-Pixel shell getprop sys.boot_completed) -match '^1'){break}
   Start-Sleep 2
 }
 if($i -ge 100){throw 'Pixel 6 仍離線。請關閉手機視窗後，再雙擊啟動捷徑。'}
 if((Invoke-Pixel shell getprop ro.boot.qemu.avd_name) -cne 'Pixel_6'){throw '請確認 Pixel 6 使用 emulator-5554。'}
 if($Mode -eq 'Check'){Invoke-Pixel shell pm list packages healthcheck; return}
 Invoke-Pixel shell cmd connectivity airplane-mode disable
 Invoke-Pixel shell svc wifi enable
 Invoke-Pixel shell input keyevent 82
 $role=if($Mode -eq 'Staff'){'staff'}else{'patient'}
 $result=Invoke-Pixel shell am start -n "com.healthcheck.$role/.MainActivity"
 if($LASTEXITCODE -or $result -match 'Error:'){throw '請確認已安裝展示 APK。'}
 Start-Sleep 1
 $shell=New-Object -ComObject WScript.Shell
 [void]$shell.AppActivate('Android Emulator - Pixel_6:5554')
} catch {Write-Host $_ -ForegroundColor Red; Read-Host '按 Enter 關閉'; exit 1}
