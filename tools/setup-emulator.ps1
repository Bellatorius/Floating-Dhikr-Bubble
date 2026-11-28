<#
  One-time setup for testing Floating Dhikr Bubble on this PC, without Android Studio.

  Downloads and installs (about 2.5 GB download, about 8 GB on disk):
    - Eclipse Temurin JDK 17            (api.adoptium.net)
    - Android command-line tools        (dl.google.com)
    - Android platform-tools, emulator, Android 15 (API 35) platform + build tools,
      and an Android 15 x86_64 system image (dl.google.com, via sdkmanager)
    - Gradle 8.11.1                     (services.gradle.org), for building the APK locally
  Then creates an emulator called "DhikrTest" (Pixel 7 screen).

  Everything goes under  %LOCALAPPDATA%\Android  so nothing is installed system-wide.
  Run it again any time; it skips what is already there.

  Usage:   powershell -ExecutionPolicy Bypass -File tools\setup-emulator.ps1
#>
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # makes Invoke-WebRequest much faster

$Root   = Join-Path $env:LOCALAPPDATA 'Android'
$Sdk    = Join-Path $Root 'Sdk'
$Jdk    = Join-Path $Root 'jdk-17'
$Gradle = Join-Path $Root 'gradle-8.11.1'
$Tmp    = Join-Path $Root 'downloads'
New-Item -ItemType Directory -Force $Sdk, $Tmp | Out-Null

function Get-Zip($url, $name) {
    $zip = Join-Path $Tmp $name
    if (-not (Test-Path $zip)) {
        Write-Host "Downloading $name ..."
        Invoke-WebRequest -Uri $url -OutFile $zip -UseBasicParsing
    }
    return $zip
}

# 1. JDK 17
if (-not (Test-Path (Join-Path $Jdk 'bin\java.exe'))) {
    $zip = Get-Zip 'https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse' 'jdk17.zip'
    $x = Join-Path $Tmp 'jdk17'
    Expand-Archive $zip $x -Force
    $inner = Get-ChildItem $x -Directory | Select-Object -First 1
    Move-Item $inner.FullName $Jdk
    Remove-Item $x -Recurse -Force
}
$env:JAVA_HOME = $Jdk
$env:PATH = "$Jdk\bin;$env:PATH"
Write-Host "JDK: $Jdk"

# 2. Android command-line tools
$cmdline = Join-Path $Sdk 'cmdline-tools\latest'
if (-not (Test-Path (Join-Path $cmdline 'bin\sdkmanager.bat'))) {
    $zip = Get-Zip 'https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip' 'cmdline-tools.zip'
    $x = Join-Path $Tmp 'cmdline'
    Expand-Archive $zip $x -Force
    New-Item -ItemType Directory -Force (Split-Path $cmdline) | Out-Null
    Move-Item (Join-Path $x 'cmdline-tools') $cmdline
    Remove-Item $x -Recurse -Force
}
$sdkmanager = Join-Path $cmdline 'bin\sdkmanager.bat'
$avdmanager = Join-Path $cmdline 'bin\avdmanager.bat'

# 3. SDK packages (accepting the Android SDK licences)
$image = 'system-images;android-35;google_apis;x86_64'
Write-Host 'Accepting Android SDK licences ...'
# Piping into a .bat from PowerShell does not reach it reliably, so feed the answers via cmd.
$yesFile = Join-Path $Tmp 'yes.txt'
Set-Content $yesFile (('y' + "`r`n") * 30) -Encoding ascii -NoNewline
cmd /c "`"$sdkmanager`" --sdk_root=`"$Sdk`" --licenses < `"$yesFile`"" | Out-Null
Write-Host 'Installing platform-tools, emulator, Android 15 platform, build tools and system image ...'
cmd /c "`"$sdkmanager`" --sdk_root=`"$Sdk`" platform-tools emulator platforms;android-35 build-tools;35.0.0 $image < `"$yesFile`""
if (-not (Test-Path (Join-Path $Sdk 'platform-tools\adb.exe'))) { throw 'SDK packages did not install (see messages above).' }

# 4. Gradle (for local builds)
if (-not (Test-Path (Join-Path $Gradle 'bin\gradle.bat'))) {
    $zip = Get-Zip 'https://services.gradle.org/distributions/gradle-8.11.1-bin.zip' 'gradle.zip'
    Expand-Archive $zip $Root -Force
}

# 5. The emulator
$avdList = & $avdmanager list avd -c
if ($avdList -notcontains 'DhikrTest') {
    Write-Host 'Creating emulator DhikrTest ...'
    'no' | & $avdmanager create avd -n DhikrTest -k $image -d pixel_7 --force
    $ini = Join-Path $env:USERPROFILE '.android\avd\DhikrTest.avd\config.ini'
    if (Test-Path $ini) {
        Add-Content $ini "hw.keyboard=yes`nhw.ramSize=3072`nhw.gpu.enabled=yes`nhw.gpu.mode=auto"
    }
}

# 6. Tell the project where the SDK is (local.properties is git-ignored)
$repo = Split-Path $PSScriptRoot
$sdkEscaped = $Sdk.Replace('\', '\\').Replace(':', '\:')
Set-Content (Join-Path $repo 'local.properties') "sdk.dir=$sdkEscaped" -Encoding ascii

Remove-Item $Tmp -Recurse -Force -ErrorAction SilentlyContinue
Write-Host ''
Write-Host 'Done. Start testing with:'
Write-Host '  powershell -ExecutionPolicy Bypass -File tools\run-emulator.ps1'
