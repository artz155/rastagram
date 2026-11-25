#requires -Version 5.1
<#
.SYNOPSIS
    Headless Android emulator for AyuRust smoke tests when no phone is attached.

.DESCRIPTION
    Boots the `ayutest` AVD (Android 15 / API 35, google_apis, x86_64) through
    WHPX with the software GPU, so the app can be installed and driven with adb
    on a machine without a physical device. Runs fully headless; every check is
    done through adb (screenshots, uiautomator dumps, logcat).

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 start

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 install -Apk dist\AyuRust-0.1.0-release-test.apk
    powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 run
    powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 ui
#>
param(
    [ValidateSet('start', 'stop', 'restart', 'status', 'install', 'run', 'screenshot', 'ui', 'log', 'raw')]
    [string]$Action = 'status',
    [string]$Apk = 'dist\AyuRust-0.1.0-release-test.apk',
    [string]$Avd = 'ayutest',
    [int]$Port = 5554,
    [int]$TimeoutSec = 300,
    [string]$Name = 'screen',
    [string]$Tag = '',
    [string]$Shell = '',
    [switch]$Window
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$sdk = Join-Path $root '.tools\android-sdk'
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$emulator = Join-Path $sdk 'emulator\emulator.exe'
$avdHome = Join-Path $env:USERPROFILE '.android\avd'
$serial = "emulator-$Port"
$outDir = Join-Path $root 'dist\emulator'
$package = 'com.ayurust.app'
$activity = 'com.ayurust.app/.MainActivity'

New-Item -ItemType Directory -Force $outDir | Out-Null

function Invoke-External {
    param([string]$FilePath, [string[]]$Arguments)
    # PS 5.1 turns native stderr into a terminating error while
    # $ErrorActionPreference is 'Stop', and adb writes "device not found" there.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        return (& $FilePath @Arguments 2>&1 | ForEach-Object { "$_" })
    }
    finally {
        $ErrorActionPreference = $previous
    }
}

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$Args)
    return Invoke-External $adb (@('-s', $serial) + $Args)
}

function Get-EmulatorProcesses {
    Get-Process -ErrorAction SilentlyContinue |
        Where-Object { $_.ProcessName -like 'qemu-system-*' -or $_.ProcessName -eq 'emulator' }
}

function Get-BootState {
    $value = Invoke-Adb shell getprop sys.boot_completed
    return ("$value").Trim()
}

function Start-Emulator {
    if ((Get-BootState) -eq '1') {
        Write-Host "Emulator $serial is already running."
        return
    }
    if (Get-EmulatorProcesses) {
        Write-Host 'Cleaning up an emulator that is still shutting down...'
        Stop-Emulator
    }

    # A hard kill leaves lock files behind and the next start refuses to boot.
    $avdDir = Join-Path $avdHome "$Avd.avd"
    if (Test-Path $avdDir) {
        Get-ChildItem $avdDir -Filter '*.lock' -Force -ErrorAction SilentlyContinue |
            Remove-Item -Force -Recurse -ErrorAction SilentlyContinue
    }

    & $adb start-server | Out-Null
    $arguments = @(        '-avd', $Avd,
        '-port', "$Port",
        '-no-snapshot',
        '-no-boot-anim',
        '-no-audio',
        '-gpu', 'swiftshader_indirect',
        '-memory', '3072',
        '-netdelay', 'none',
        '-netspeed', 'full'
    )
    if (-not $Window) {
        $arguments += '-no-window'
    }

    $mode = if ($Window) { 'windowed' } else { 'headless' }
    Write-Host "Starting AVD '$Avd' on port $Port ($mode)..."
    $windowStyle = if ($Window) { 'Normal' } else { 'Hidden' }
    Start-Process -FilePath $emulator -ArgumentList $arguments `
        -RedirectStandardOutput (Join-Path $root 'emu.out') `
        -RedirectStandardError (Join-Path $root 'emu.err') `
        -WindowStyle $windowStyle | Out-Null

    $started = Get-Date
    $deadline = $started.AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        if ((Get-BootState) -eq '1') {
            Write-Host ("Booted {0} in {1:n0}s." -f $serial, ((Get-Date) - $started).TotalSeconds)
            Set-DeviceReady
            return
        }
        Start-Sleep -Seconds 5
    }
    throw "Emulator did not finish booting within $TimeoutSec seconds. See emu.out / emu.err."
}

function Stop-Emulator {
    $devices = Invoke-External $adb @('devices')
    if ($devices -match [regex]::Escape($serial)) {
        Invoke-Adb emu kill | Out-Null
    }
    Start-Sleep -Seconds 3
    Get-EmulatorProcesses | Stop-Process -Force -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 2
    $avdDir = Join-Path $avdHome "$Avd.avd"
    if (Test-Path $avdDir) {
        Get-ChildItem $avdDir -Filter '*.lock' -Force -ErrorAction SilentlyContinue |
            Remove-Item -Force -Recurse -ErrorAction SilentlyContinue
    }
    Write-Host 'Emulator stopped.'
}

function Set-DeviceReady {
    # Speed up UI automation and keep the screen on: the emulator has no
    # battery, and Compose animations make gesture assertions flaky.
    Invoke-Adb shell settings put global window_animation_scale 0 | Out-Null
    Invoke-Adb shell settings put global transition_animation_scale 0 | Out-Null
    Invoke-Adb shell settings put global animator_duration_scale 0 | Out-Null
    Invoke-Adb shell svc power stayon true | Out-Null
    Invoke-Adb shell wm dismiss-keyguard | Out-Null
}

function Assert-Booted {
    if ((Get-BootState) -ne '1') {
        throw "Emulator $serial is not running. Run: scripts\emulator.ps1 start"
    }
}

function Get-UiDump {
    Assert-Booted
    $remote = '/sdcard/ayurust-ui.xml'
    Invoke-Adb shell uiautomator dump $remote | Out-Null
    $local = Join-Path $outDir 'ui.xml'
    Invoke-Adb pull $remote $local | Out-Null
    if (-not (Test-Path $local)) { throw 'uiautomator produced no dump.' }
    return [xml](Get-Content $local -Raw)
}

switch ($Action) {
    'start' { Start-Emulator }
    'stop' { Stop-Emulator }
    'restart' { Stop-Emulator; Start-Emulator }
    'status' {
        Invoke-External $adb @('devices')
        "[$serial] boot_completed='$(Get-BootState)'"
    }
    'install' {
        Assert-Booted
        $apkPath = if ([IO.Path]::IsPathRooted($Apk)) { $Apk } else { Join-Path $root $Apk }
        if (-not (Test-Path $apkPath)) { throw "APK not found: $apkPath" }
        Invoke-Adb install -r $apkPath | Select-Object -Last 1
    }
    'run' {
        Assert-Booted
        Invoke-Adb shell am start -n $activity | Select-Object -First 2
        Start-Sleep -Seconds 6
        $crashes = Invoke-Adb logcat -d -b crash 2>$null | Select-String -Pattern 'FATAL EXCEPTION|AndroidRuntime'
        if ($crashes) {
            Write-Host '--- crash log ---'
            $crashes | Select-Object -Last 30 | ForEach-Object { $_.Line }
            throw 'The app crashed on launch.'
        }
        Write-Host 'App launched without a crash report.'
    }
    'screenshot' {
        Assert-Booted
        $file = Join-Path $outDir "$Name.png"
        # Binary output must go through cmd: PowerShell would mangle it.
        cmd /c "`"$adb`" -s $serial exec-out screencap -p > `"$file`""
        Get-Item $file | Select-Object FullName, Length
    }
    'ui' {
        $doc = Get-UiDump
        $doc.SelectNodes('//node') |
            Where-Object { $_.text -or $_.'content-desc' } |
            ForEach-Object {
                $label = if ($_.text) { $_.text } else { $_.'content-desc' }
                "{0}  [{1}]" -f $label, $_.bounds
            }
    }
    'log' {
        Assert-Booted
        if ($Tag) { Invoke-Adb logcat -d -s $Tag } else { Invoke-Adb logcat -d -t 200 }
    }
    'raw' {
        Assert-Booted
        if (-not $Shell) { throw 'Pass the command with -Shell "<adb shell command>".' }
        Invoke-Adb shell $Shell
    }
}
