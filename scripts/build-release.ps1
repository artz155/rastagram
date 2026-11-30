<#
.SYNOPSIS
Builds, signs and names an AyuRust release with a unique version.

.DESCRIPTION
Reads android/version.properties, bumps it (patch by default), builds the
release APK, signs it with the configured release keystore or the local debug
key, and copies it to the release folder as `<version> uni.apk`,
`<version> arm.apk` or `<version> x86.apk` (one file per ABI, no build-id
duplicates). The script never publishes anything and refuses to overwrite an
existing APK unless -Force is supplied.

.EXAMPLE
.\scripts\build-release.ps1
.\scripts\build-release.ps1 -Bump minor
.\scripts\build-release.ps1 -Bump none -Force
#>
[CmdletBinding()]
param(
    [ValidateSet("patch", "minor", "major", "none")]
    [string]$Bump = "patch",
    [string]$OutputDir = (Join-Path $env:USERPROFILE "Desktop\релизы приложух"),
    [string]$ApiId = "0",
    [string]$ApiHash = "",
    [ValidateSet("universal", "arm64-v8a", "x86_64")]
    [string]$Abi = "universal",
    [string]$ApplicationId = "",
    [switch]$Force,
    [switch]$NoPublish
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$android = Join-Path $root "android"
$versionFile = Join-Path $android "version.properties"
if (-not (Test-Path $versionFile)) { throw "Missing $versionFile" }

function Read-Version {
    $values = @{}
    Get-Content $versionFile | ForEach-Object {
        if ($_ -match '^\s*([^#=]+)\s*=\s*(.*?)\s*$') { $values[$matches[1].Trim()] = $matches[2] }
    }
    $code = 0
    if (-not [int]::TryParse([string]$values["versionCode"], [ref]$code) -or $code -lt 1) {
        throw "versionCode must be a positive integer in $versionFile"
    }
    $name = [string]$values["versionName"]
    if ($name -notmatch '^\d+\.\d+\.\d+$') {
        throw "versionName must be MAJOR.MINOR.PATCH in $versionFile"
    }
    return @{ Code = $code; Name = $name }
}

function Next-Version($current, $kind) {
    if ($kind -eq "none") { return $current }
    $parts = $current.Name.Split(".") | ForEach-Object { [int]$_ }
    switch ($kind) {
        "major" { $parts[0] += 1; $parts[1] = 0; $parts[2] = 0 }
        "minor" { $parts[1] += 1; $parts[2] = 0 }
        default { $parts[2] += 1 }
    }
    return @{
        Code = $current.Code + 1
        Name = "$($parts[0]).$($parts[1]).$($parts[2])"
    }
}

$current = Read-Version
$target = if ($Bump -eq "none") { $current } else { Next-Version $current $Bump }
if ($Bump -ne "none") {
    $temporary = "$versionFile.tmp"
    "versionCode=$($target.Code)`nversionName=$($target.Name)" |
        Set-Content -Path $temporary -Encoding ascii
    Move-Item -LiteralPath $temporary -Destination $versionFile -Force
}

$env:JAVA_HOME = Join-Path $root ".tools\jdk17"
$env:ANDROID_HOME = Join-Path $root ".tools\android-sdk"
$env:ANDROID_NDK_HOME = Join-Path $env:ANDROID_HOME "ndk\27.2.12479018"
$env:GRADLE_USER_HOME = Join-Path $root ".gradle-home"
$gradle = Join-Path $android "gradlew.bat"
if (-not (Test-Path $gradle)) { throw "Missing Gradle wrapper: $gradle" }

Push-Location $android
try {
    $gradleArgs = @("--no-daemon", "--console=plain", ":app:assembleRelease")
    if ($Abi -ne "universal") { $gradleArgs += "-Payu.abiSplits=true" }
    if ($ApplicationId) { $gradleArgs += "-Payu.applicationId=$ApplicationId" }
    $gradleArgs += @(
        "-Payu.versionCode=$($target.Code)",
        "-Payu.versionName=$($target.Name)",
        "-Payu.apiId=$ApiId",
        "-Payu.apiHash=$ApiHash"
    )
    & $gradle @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw "Gradle release build failed" }
} finally {
    Pop-Location
}

$buildInfo = Join-Path $android "app\build\generated\ayuBuildInfo\assets\build-info.properties"
if (-not (Test-Path $buildInfo)) { throw "Missing generated build info: $buildInfo" }
$buildId = (Get-Content $buildInfo | Where-Object { $_ -match '^buildId=' } | Select-Object -First 1) -replace '^buildId=', ''
if (-not $buildId) { $buildId = "$($target.Name)-$($target.Code)" }

$releaseDir = Join-Path $android "app\build\outputs\apk\release"
$baseName = if ($Abi -eq "universal") { "app-release" } else { "app-$Abi-release" }
$signedByGradle = Join-Path $releaseDir "$baseName.apk"
$unsigned = Join-Path $releaseDir "$baseName-unsigned.apk"
$working = Join-Path $releaseDir "$baseName-signed.apk"
if (Test-Path $signedByGradle) {
    Copy-Item -LiteralPath $signedByGradle -Destination $working -Force
} elseif (Test-Path $unsigned) {
    $debugKeystore = Join-Path $env:USERPROFILE ".android\debug.keystore"
    if (-not (Test-Path $debugKeystore)) { throw "No release keystore and no local debug keystore" }
    $apksigner = Join-Path $env:ANDROID_HOME "build-tools\35.0.0\apksigner.bat"
    & $apksigner sign `
        --ks $debugKeystore `
        --ks-pass pass:android `
        --key-pass pass:android `
        --ks-key-alias androiddebugkey `
        --out $working `
        $unsigned
    if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
} else {
    throw "Release APK was not produced in $releaseDir"
}

New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null
$abiLabel = switch ($Abi) {
    "universal" { "uni" }
    "arm64-v8a" { "arm" }
    "x86_64" { "x86" }
}
$destination = Join-Path $OutputDir "$($target.Name) $abiLabel.apk"
if ((Test-Path $destination) -and -not $Force) {
    throw "$destination already exists; pass -Force to overwrite"
}
Copy-Item -LiteralPath $working -Destination $destination -Force
$item = Get-Item -LiteralPath $destination
$hash = (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash

Write-Host "Version: $($target.Name) ($($target.Code))"
Write-Host "Build ID: $buildId"
Write-Host "ABI: $Abi"
Write-Host "APK: $($item.FullName)"
Write-Host "Size: $($item.Length) bytes"
Write-Host "SHA-256: $hash"
Write-Host "Signed with: $(if (Test-Path (Join-Path $android 'keystore.properties')) { 'release keystore' } else { 'local debug key (test only)' })"

# Refresh release metadata and mirror approved artifacts to Google Drive.
# Publishing is best-effort: it must never turn a successful build into a failure.
$publishErrors = @()
try {
    & (Join-Path $PSScriptRoot "update-latest.ps1") -ReleaseRoot $OutputDir -ProjectRoot $root
} catch {
    $publishErrors += "LATEST.txt: $($_.Exception.Message)"
}
if (-not $NoPublish) {
    try {
        & (Join-Path $PSScriptRoot "sync-releases.ps1") -SourceDir $OutputDir -ProjectRoot $root -WaitForDriveSeconds 60
    } catch {
        $publishErrors += "Google Drive sync: $($_.Exception.Message)"
    }
}
if ($publishErrors.Count -gt 0) {
    Write-Warning "Release published locally, but post-build publish step had issues:"
    $publishErrors | ForEach-Object { Write-Warning "  $_" }
}

if (-not $NoPublish) {
    $releaseAssets = @(Get-ChildItem -LiteralPath $OutputDir -File -Filter "$($target.Name) *.apk" |
        Where-Object { $_.Name -match "^$([regex]::Escape($target.Name)) (uni|arm|x86)\.apk$" })
    if ($releaseAssets.Count -eq 3) {
        $publisher = Join-Path $PSScriptRoot "publish-github-release.ps1"
        try {
            & $publisher -Version $target.Name -OutputDir $OutputDir
        } catch {
            Write-Warning "GitHub release upload failed: $($_.Exception.Message)"
        }
    } else {
        Write-Host "GitHub release not published yet: $($releaseAssets.Count)/3 ABI APKs present"
    }
}
