#Requires -Version 5.1
<#
.SYNOPSIS
Keeps the release folder to one full APK per version, or three per version when
hardware splits exist.

.DESCRIPTION
Names files as `<version> uni.apk`, `<version> arm.apk` and `<version> x86.apk`.
For every version it keeps the newest universal APK and, when the newest version
has a complete triple, the newest arm/x86 split. Older versions keep a single
universal APK; incomplete splits are removed instead of being mislabelled.
Duplicate build IDs and stale split files are deleted. APKs are never modified.

.EXAMPLE
.\scripts\organize-releases.ps1
.\scripts\organize-releases.ps1 -OutputDir "D:\releases" -WhatIf
#>
[CmdletBinding(SupportsShouldProcess = $true)]
param(
    [string]$OutputDir = (Join-Path $env:USERPROFILE "Desktop\релизы приложух")
)

$ErrorActionPreference = "Stop"
if (-not (Test-Path -LiteralPath $OutputDir)) {
    throw "Release folder not found: $OutputDir"
}

function Get-Version([string]$name) {
    $match = [regex]::Match($name, '(?<!\d)(\d+\.\d+\.\d+)(?!\d)')
    if (-not $match.Success) { return $null }
    return [version]$match.Groups[1].Value
}

function Get-Abi([string]$name) {
    if ($name -match '(?i)x86') { return "x86" }
    if ($name -match '(?i)arm') { return "arm" }
    return "uni"
}

$apks = Get-ChildItem -LiteralPath $OutputDir -File -Filter "*.apk" | ForEach-Object {
    $version = Get-Version $_.Name
    if ($null -eq $version) {
        Write-Warning "Skipping APK without a version: $($_.Name)"
        return
    }
    [pscustomobject]@{
        File = $_
        Version = $version
        Abi = Get-Abi $_.Name
    }
}

if ($apks.Count -eq 0) {
    Write-Host "No release APKs in $OutputDir"
    return
}

$latest = ($apks | Measure-Object -Property Version -Maximum).Maximum
$keep = @()

foreach ($group in $apks | Group-Object Version) {
    $version = [version]$group.Name
    $byAbi = @{}
    foreach ($abi in @("uni", "arm", "x86")) {
        $best = $group.Group | Where-Object Abi -eq $abi |
            Sort-Object { $_.File.LastWriteTimeUtc }, { $_.File.Name } -Descending |
            Select-Object -First 1
        if ($null -ne $best) { $byAbi[$abi] = $best }
    }

    if ($version -eq $latest -and $byAbi.ContainsKey("uni") -and
        $byAbi.ContainsKey("arm") -and $byAbi.ContainsKey("x86")) {
        $keep += $byAbi.Values
    } elseif ($byAbi.ContainsKey("uni")) {
        # Historical versions stay as one complete universal APK.
        $keep += $byAbi["uni"]
    } else {
        Write-Warning "Version $version has no universal APK; keeping its newest split only"
        $keep += ($group.Group | Sort-Object { $_.File.LastWriteTimeUtc } -Descending | Select-Object -First 1)
    }
}

$keepPaths = @{}
foreach ($item in $keep) {
    $label = switch ($item.Abi) {
        "arm" { "arm" }
        "x86" { "x86" }
        default { "uni" }
    }
    $target = Join-Path $OutputDir "$($item.Version) $label.apk"
    $keepPaths[$item.File.FullName] = $true
    if ($item.File.FullName -ne $target) {
        if ($PSCmdlet.ShouldProcess($item.File.Name, "Rename to $(Split-Path -Leaf $target)")) {
            Move-Item -LiteralPath $item.File.FullName -Destination $target -Force
        }
    }
}

foreach ($item in $apks) {
    if ($keepPaths.ContainsKey($item.File.FullName)) { continue }
    if (Test-Path -LiteralPath $item.File.FullName) {
        if ($PSCmdlet.ShouldProcess($item.File.Name, "Remove duplicate/stale APK")) {
            Remove-Item -LiteralPath $item.File.FullName -Force
        }
    }
}

Write-Host "Release folder now:"
Get-ChildItem -LiteralPath $OutputDir -File -Filter "*.apk" |
    Sort-Object Name |
    ForEach-Object {
        $hash = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash
        "{0,-16} {1,12:N0} bytes  {2}" -f $_.Name, $_.Length, $hash
    }
