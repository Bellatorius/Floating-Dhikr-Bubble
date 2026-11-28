<#
  Builds (or downloads) the app, starts the "DhikrTest" emulator, installs the app, grants
  its permissions and opens it. Run tools\setup-emulator.ps1 once first.

  Usage:
    powershell -ExecutionPolicy Bypass -File tools\run-emulator.ps1            # build here, then run
    powershell -ExecutionPolicy Bypass -File tools\run-emulator.ps1 -Latest    # use the newest GitHub release
    powershell -ExecutionPolicy Bypass -File tools\run-emulator.ps1 -Screenshot shot.png   # just take a screenshot

  In the emulator, the mouse is your finger: click = tap, hold the button = long press,
  drag = drag. Vibration can't be felt on a PC.
#>
param(
    [switch]$Latest,
    [switch]$NoInstall,
    [string]$Screenshot
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$Root   = Join-Path $env:LOCALAPPDATA 'Android'
$Sdk    = Join-Path $Root 'Sdk'
$env:JAVA_HOME = Join-Path $Root 'jdk-17'
$env:ANDROID_HOME = $Sdk
$adb      = Join-Path $Sdk 'platform-tools\adb.exe'
$emulator = Join-Path $Sdk 'emulator\emulator.exe'
$gradle   = Join-Path $Root 'gradle-8.11.1\bin\gradle.bat'
$repo     = Split-Path $PSScriptRoot
$pkg      = 'com.dhikr.bubble'

if (-not (Test-Path $adb)) { throw 'Android SDK not found. Run tools\setup-emulator.ps1 first.' }

function Wait-Boot {
    & $adb wait-for-device | Out-Null
    while ((& $adb shell getprop sys.boot_completed 2>$null) -notmatch '1') { Start-Sleep -Seconds 2 }
}

if ($Screenshot) {
    # cmd keeps the PNG bytes intact (PowerShell's > would re-encode them)
    cmd /c "`"$adb`" exec-out screencap -p > `"$Screenshot`""
    Write-Host "Saved $Screenshot"
    return
}

# 1. Get the APK
if (-not $NoInstall) {
    if ($Latest) {
        $out = Join-Path $repo 'build\latest-apk'
        New-Item -ItemType Directory -Force $out | Out-Null
        Get-ChildItem $out -Filter *.apk -ErrorAction SilentlyContinue | Remove-Item
        Push-Location $repo
        gh release download --pattern '*.apk' --dir $out --clobber
        Pop-Location
        $apk = (Get-ChildItem $out -Filter *.apk | Select-Object -First 1).FullName
    } else {
        Push-Location $repo
        & $gradle assembleRelease --console=plain -q
        if ($LASTEXITCODE -ne 0) { Pop-Location; throw 'Build failed.' }
        Pop-Location
        $apk = Join-Path $repo 'app\build\outputs\apk\release\app-release.apk'
    }
    Write-Host "APK: $apk"
}

# 2. Start the emulator if it isn't running
$running = (& $adb devices) -match 'emulator-\d+\s+device'
if (-not $running) {
    Write-Host 'Starting emulator (first boot takes a minute or two) ...'
    Start-Process $emulator -ArgumentList '-avd', 'DhikrTest', '-netdelay', 'none', '-netspeed', 'full', '-no-boot-anim'
}
Wait-Boot
Write-Host 'Emulator ready.'

# 3. Install, grant permissions, open
if (-not $NoInstall) {
    & $adb install -r -g $apk
    & $adb shell appops set $pkg SYSTEM_ALERT_WINDOW allow
    & $adb shell pm grant $pkg android.permission.POST_NOTIFICATIONS 2>$null
}
& $adb shell am start -n "$pkg/.MainActivity" | Out-Null
Write-Host 'App opened in the emulator.'
