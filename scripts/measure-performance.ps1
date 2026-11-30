<#
.SYNOPSIS
Collects Android startup, memory, jank and idle evidence into tmp/performance.

.DESCRIPTION
Non-root evidence collection for an already installed and launched APK. It does
not change app settings, does not uninstall anything and refuses to run when the
requested device is missing. Intended for emulator and physical devices; the
report is only evidence, not a Macrobenchmark substitute.

.EXAMPLE
.\measure-performance.ps1 -Serial emulator-5560 -Package com.ayurust.app -Runs 5
#>
[CmdletBinding()]
param(
    [string]$Serial = "emulator-5560",
    [string]$Package = "com.ayurust.app",
    [ValidateRange(1, 20)]
    [int]$Runs = 5,
    [string]$OutputDir = "tmp/performance",
    [ValidateRange(0, 600)]
    [int]$IdleSeconds = 60,
    [switch]$Help
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = "Stop"

function Show-Usage {
    Write-Host "Usage: .\measure-performance.ps1 [-Serial emulator-5560] [-Package com.ayurust.app] [-Runs 5] [-IdleSeconds 60] [-OutputDir tmp/performance]"
    Write-Host ""
    Write-Host "Requires adb and a connected device. Writes JSON and Markdown evidence."
    Write-Host "Does not require root, does not change app settings and does not reinstall the APK."
}

if ($Help) {
    Show-Usage
    exit 0
}

function Resolve-Adb {
    if ($env:ANDROID_HOME) {
        $candidate = Join-Path $env:ANDROID_HOME "platform-tools\adb.exe"
        if (Test-Path $candidate) { return $candidate }
    }
    $command = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    throw "adb not found. Set ANDROID_HOME or add platform-tools to PATH."
}

function Invoke-Adb {
    param([string[]]$Arguments)
    $output = & $script:Adb -s $Serial @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "adb $($Arguments -join ' ') failed: $output"
    }
    return ($output -join "`n")
}

function Get-LaunchComponent {
    $output = Invoke-Adb @("shell", "cmd", "package", "resolve-activity", "--brief", "-c", "android.intent.category.LAUNCHER", $Package)
    $lines = @($output -split "`r?`n" | Where-Object { $_.Trim() -ne "" })
    for ($index = $lines.Count - 1; $index -ge 0; $index--) {
        $line = $lines[$index].Trim()
        if ($line -match "^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$") { return $line }
    }
    throw "Cannot resolve the launcher activity for $Package."
}

function Get-TotalTime {
    param([string]$Component, [switch]$Cold)
    if ($Cold) {
        # `am start -S` is unreliable here: the update service can keep a HOT
        # process and then TotalTime is measured against an already-running app.
        # Force-stop first, verify the process is gone, and require COLD state.
        Invoke-Adb @("shell", "am", "force-stop", $Package) | Out-Null
        Start-Sleep -Seconds 1
        $processId = ""
        try {
            $processId = (Invoke-Adb @("shell", "pidof", $Package)).Trim()
        } catch {
            # pidof exits non-zero when the package is already stopped.
        }
        if ($processId) {
            Invoke-Adb @("shell", "am", "force-stop", $Package) | Out-Null
            Start-Sleep -Seconds 1
        }
    }
    $output = Invoke-Adb @("shell", "am", "start", "-W", "-n", $Component)
    if ($Cold -and $output -notmatch "LaunchState:\s*COLD") {
        throw "Cold start returned a non-COLD launch state: $output"
    }
    $match = [regex]::Match($output, "TotalTime:\s*(\d+)")
    if (-not $match.Success) {
        throw "am start did not report TotalTime: $output"
    }
    return [int]$match.Groups[1].Value
}

function Get-MemInfo {
    $output = Invoke-Adb @("shell", "dumpsys", "meminfo", $Package)
    $pss = [regex]::Match($output, "TOTAL PSS:\s*(\d+)")
    $rss = [regex]::Match($output, "TOTAL RSS:\s*(\d+)")
    return @{
        PssKb = if ($pss.Success) { [int]$pss.Groups[1].Value } else { $null }
        RssKb = if ($rss.Success) { [int]$rss.Groups[1].Value } else { $null }
    }
}

function Get-IdleSignals {
    $alarms = Invoke-Adb @("shell", "dumpsys", "alarm")
    $power = Invoke-Adb @("shell", "dumpsys", "power")
    $jobs = Invoke-Adb @("shell", "dumpsys", "jobscheduler")
    $alarmCount = @($alarms -split "`r?`n" | Where-Object { $_ -match [regex]::Escape($Package) }).Count
    $wakeCount = @($power -split "`r?`n" | Where-Object {
        $_ -match [regex]::Escape($Package) -and $_ -match "WAKE_LOCK"
    }).Count
    $jobCount = @($jobs -split "`r?`n" | Where-Object {
        $_ -match [regex]::Escape($Package) -and $_ -match "RUNNING|running"
    }).Count
    return @{
        AlarmsMentioningPackage = $alarmCount
        WakeLockLinesMentioningPackage = $wakeCount
        RunningJobLinesMentioningPackage = $jobCount
    }
}

function Get-Jank {
    Invoke-Adb @("shell", "dumpsys", "gfxinfo", $Package, "reset") | Out-Null
    for ($index = 1; $index -le 8; $index++) {
        Invoke-Adb @("shell", "input", "swipe", "540", "1600", "540", "600", "120") | Out-Null
        Start-Sleep -Milliseconds 120
    }
    $output = Invoke-Adb @("shell", "dumpsys", "gfxinfo", $Package)
    $janky = [regex]::Match($output, "Janky frames:\s*(\d+)\s*\(([0-9.]+)%\)")
    $frames = [regex]::Match($output, "Total frames rendered:\s*(\d+)")
    $p50 = [regex]::Match($output, "50th percentile:\s*(\d+)ms")
    $p90 = [regex]::Match($output, "90th percentile:\s*(\d+)ms")
    $p95 = [regex]::Match($output, "95th percentile:\s*(\d+)ms")
    $p99 = [regex]::Match($output, "99th percentile:\s*(\d+)ms")
    $missed = [regex]::Match($output, "Number Missed Vsync:\s*(\d+)")
    $slowUi = [regex]::Match($output, "Number Slow UI thread:\s*(\d+)")
    $slowDraw = [regex]::Match($output, "Number Slow issue draw commands:\s*(\d+)")
    return @{
        Frames = if ($frames.Success) { [int]$frames.Groups[1].Value } else { $null }
        JankyFrames = if ($janky.Success) { [int]$janky.Groups[1].Value } else { $null }
        JankyPercent = if ($janky.Success) { [double]$janky.Groups[2].Value } else { $null }
        P50Ms = if ($p50.Success) { [int]$p50.Groups[1].Value } else { $null }
        P90Ms = if ($p90.Success) { [int]$p90.Groups[1].Value } else { $null }
        P95Ms = if ($p95.Success) { [int]$p95.Groups[1].Value } else { $null }
        P99Ms = if ($p99.Success) { [int]$p99.Groups[1].Value } else { $null }
        MissedVsync = if ($missed.Success) { [int]$missed.Groups[1].Value } else { $null }
        SlowUiThread = if ($slowUi.Success) { [int]$slowUi.Groups[1].Value } else { $null }
        SlowDraw = if ($slowDraw.Success) { [int]$slowDraw.Groups[1].Value } else { $null }
    }
}

function Get-Median {
    param([int[]]$Values)
    if ($Values.Count -eq 0) { return $null }
    $sorted = @($Values | Sort-Object)
    $middle = [int][Math]::Floor($sorted.Count / 2)
    if ($sorted.Count % 2 -eq 1) { return $sorted[$middle] }
    return [int][Math]::Round(($sorted[$middle - 1] + $sorted[$middle]) / 2.0)
}

$script:Adb = Resolve-Adb
$state = & $script:Adb -s $Serial get-state 2>&1
if ($LASTEXITCODE -ne 0 -or ($state -join "").Trim() -ne "device") {
    throw "Device '$Serial' is not online. adb devices was checked; no settings were changed."
}

$component = Get-LaunchComponent
$cold = @()
$warm = @()
for ($run = 1; $run -le $Runs; $run++) {
    Start-Sleep -Seconds 2
    $cold += Get-TotalTime -Component $component -Cold
    Invoke-Adb @("shell", "input", "keyevent", "KEYCODE_HOME") | Out-Null
    Start-Sleep -Seconds 1
    $warm += Get-TotalTime -Component $component
}

$memory = Get-MemInfo
$jank = Get-Jank
Invoke-Adb @("shell", "input", "keyevent", "KEYCODE_HOME") | Out-Null
if ($IdleSeconds -gt 0) { Start-Sleep -Seconds $IdleSeconds }
$idle = Get-IdleSignals

$timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
if ([System.IO.Path]::IsPathRooted($OutputDir)) {
    $directory = [System.IO.Path]::GetFullPath($OutputDir)
} else {
    $directory = [System.IO.Path]::GetFullPath((Join-Path (Get-Location).Path $OutputDir))
}
New-Item -ItemType Directory -Force -Path $directory | Out-Null

$result = [ordered]@{
    timestamp = $timestamp
    serial = $Serial
    package = $Package
    component = $component
    runs = $Runs
    idleSeconds = $IdleSeconds
    coldStartMs = $cold
    coldMedianMs = Get-Median $cold
    warmStartMs = $warm
    warmMedianMs = Get-Median $warm
    pssKb = $memory.PssKb
    rssKb = $memory.RssKb
    jank = $jank
    idle = $idle
    caveat = "Emulator/SwiftShader evidence only; not a physical-device Macrobenchmark."
}

$jsonPath = Join-Path $directory "performance-$timestamp.json"
$mdPath = Join-Path $directory "performance-$timestamp.md"
$result | ConvertTo-Json -Depth 6 | Set-Content -Path $jsonPath -Encoding UTF8

$markdown = @()
$markdown += "# AyuRust performance evidence"
$markdown += ""
$markdown += "- Timestamp: $timestamp"
$markdown += "- Device: $Serial"
$markdown += "- Package: $Package"
$markdown += "- Cold start ms: $($cold -join ', ') (median $($result.coldMedianMs))"
$markdown += "- Warm start ms: $($warm -join ', ') (median $($result.warmMedianMs))"
$markdown += "- PSS: $($result.pssKb) kB; RSS: $($result.rssKb) kB"
$markdown += "- Jank: $($jank.JankyFrames)/$($jank.Frames) frames ($($jank.JankyPercent)%), p50 $($jank.P50Ms) ms, p95 $($jank.P95Ms) ms"
$markdown += "- Idle: alarms $($idle.AlarmsMentioningPackage), wakelock lines $($idle.WakeLockLinesMentioningPackage), running job lines $($idle.RunningJobLinesMentioningPackage)"
$markdown += "- Caveat: emulator/SwiftShader only; not a physical-device Macrobenchmark."
$markdown | Set-Content -Path $mdPath -Encoding UTF8

Write-Host "Wrote $jsonPath"
Write-Host "Wrote $mdPath"
Write-Host "Cold median: $($result.coldMedianMs) ms; warm median: $($result.warmMedianMs) ms"
