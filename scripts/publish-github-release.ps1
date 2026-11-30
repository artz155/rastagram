#Requires -Version 5.1
<#
.SYNOPSIS
Builds a GitHub tag/release and uploads the signed AyuRust APKs with gh.

.DESCRIPTION
Reads android/version.properties, finds `<version> uni.apk`, `<version> arm.apk`,
`<version> x86.apk` in the release folder, creates/pushes `v<version>`, creates
or updates the GitHub Release, uploads sanitized asset names, verifies every
upload by downloading it and comparing SHA-256, and prints the release URL.

Authentication uses the existing gh login. If gh is not authenticated, a token
from Git Credential Manager is piped into `gh auth login --with-token`; the token
is never printed or written to the repository.

.EXAMPLE
.\scripts\publish-github-release.ps1
.\scripts\publish-github-release.ps1 -Version 0.1.10
#>
[CmdletBinding()]
param(
    [string]$Version = "",
    [string]$OutputDir = (Join-Path $env:USERPROFILE "Desktop\релизы приложух"),
    [string]$DebugOutputDir = (Join-Path $env:USERPROFILE "Desktop\AyuRust-debug-update"),
    [string]$Repository = "",
    [string]$TagPrefix = "v",
    [switch]$SkipTagPush
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$gh = Join-Path $root ".tools\gh\bin\gh.exe"
if (-not (Test-Path -LiteralPath $gh)) {
    $command = Get-Command gh -ErrorAction SilentlyContinue
    if ($command) { $gh = $command.Source } else { throw "GitHub CLI not found; install it or extract it to .tools\gh" }
}

if (-not $Version) {
    $versionFile = Join-Path $root "android\version.properties"
    if (-not (Test-Path $versionFile)) { throw "Missing $versionFile" }
    $nameLine = Get-Content $versionFile | Where-Object { $_ -match '^versionName=' } | Select-Object -First 1
    if (-not $nameLine) { throw "Missing versionName in $versionFile" }
    $Version = ($nameLine -replace '^versionName=', '').Trim()
}
if ($Version -notmatch '^\d+\.\d+\.\d+$') { throw "Invalid version: $Version" }

if (-not $Repository) {
    $remote = (git -C $root remote get-url origin 2>$null)
    if ($remote -notmatch 'github\.com[:/](?<owner>[^/]+)/(?<repo>[^/.]+)(?:\.git)?') {
        throw "Cannot derive GitHub repository from origin: $remote"
    }
    $Repository = "$($matches.owner)/$($matches.repo)"
}

# gh stores its token in the OS keyring after the first login. If that login
# is absent, take the token from Git Credential Manager and hand it to gh
# through stdin; never print it.
& $gh auth status *> $null
if ($LASTEXITCODE -ne 0) {
    $previousInteractive = $env:GCM_INTERACTIVE
    $env:GCM_INTERACTIVE = "never"
    try {
        $credential = "protocol=https`nhost=github.com`n`n" | git credential fill 2>$null
    } finally {
        $env:GCM_INTERACTIVE = $previousInteractive
    }
    $password = (($credential -split "`n") | Where-Object { $_ -like 'password=*' } | Select-Object -First 1)
    if (-not $password) { throw "No GitHub token: run 'gh auth login'" }
    $token = ($password -replace '^password=', '').Trim()
    $token | & $gh auth login --hostname github.com --with-token *> $null
    if ($LASTEXITCODE -ne 0) { throw "gh auth login failed" }
}

$tag = "$TagPrefix$Version"
$releaseDir = $OutputDir
$sourceAssets = @(Get-ChildItem -LiteralPath $releaseDir -File -Filter "$Version *.apk" |
    Where-Object { $_.Name -match "^$([regex]::Escape($Version)) (uni|arm|x86)\.apk$" })
if ($sourceAssets.Count -ne 3) {
    throw "Expected 3 release APKs for $Version in $releaseDir, found $($sourceAssets.Count); run organize-releases.ps1 first"
}

$debugSource = Join-Path $DebugOutputDir "$Version debug-update.apk"
if (Test-Path -LiteralPath $debugSource) { $sourceAssets += Get-Item -LiteralPath $debugSource }

# GitHub turns spaces into dots in asset names. Stage readable hyphenated names
# instead, leaving the local release folder exactly as the owner wants it.
$staging = Join-Path $env:TEMP ("ayu-release-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $staging | Out-Null
$uploadAssets = @()
foreach ($source in $sourceAssets) {
    $suffix = if ($source.Name -match ' (uni|arm|x86)\.apk$') {
        $matches[1]
    } elseif ($source.Name -match ' debug-update\.apk$') {
        "debug-update"
    } else {
        throw "Unexpected asset name: $($source.Name)"
    }
    $name = "$Version-$suffix.apk"
    $destination = Join-Path $staging $name
    Copy-Item -LiteralPath $source.FullName -Destination $destination -Force
    $uploadAssets += Get-Item -LiteralPath $destination
}

$checksums = @{}
foreach ($file in $uploadAssets) { $checksums[$file.Name] = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash }

# Create the local and remote tag. The remote tag is required for gh
# `--verify-tag`; moving it is intentional when republishing the same version.
& git -C $root tag -f $tag HEAD | Out-Null
if (-not $SkipTagPush) {
    & cmd /c "git -C `"$root`" push origin `"refs/tags/$tag`" --force 2>nul"
    if ($LASTEXITCODE -ne 0) { throw "Failed to push tag $tag" }
}

$previousTag = (& git -C $root tag --list "$TagPrefix*" --sort=-v:refname |
    Where-Object { $_ -ne $tag } | Select-Object -First 1)
$changes = if ($previousTag) {
    & git -C $root log --oneline --no-merges "$previousTag..HEAD"
} else {
    & git -C $root log --oneline --no-merges --max-count=30 HEAD
}
$changeLines = @($changes | Where-Object { $_ -and $_ -notmatch 'version\.properties' } | ForEach-Object { "- $_" })
if ($changeLines.Count -eq 0) { $changeLines = @("- Release $Version") }

$assetLines = @($uploadAssets | ForEach-Object { "- $($_.Name) ($($_.Length) bytes, SHA-256 $($checksums[$_.Name]))" })
$curatedPath = Join-Path $root "docs\release-notes\$Version.md"
$curated = if (Test-Path -LiteralPath $curatedPath) { (Get-Content -Raw -Encoding UTF8 $curatedPath).Trim() } else { "" }
$notes = @"
AyuRust $Version

$curated

Install over the previous release with the same package (com.ayurust.app) and
signing key. Do not uninstall the old app: the AyuRust session lives in its data
directory. $Version-debug-update.apk is only for an existing
com.ayurust.app.debug installation.

## Changes since previous version
$($changeLines -join "`n")

## APK assets
$($assetLines -join "`n")
"@
$notesPath = Join-Path $staging "release-notes.md"
[IO.File]::WriteAllText($notesPath, $notes, (New-Object System.Text.UTF8Encoding($false)))

$releaseExists = $false
# `gh release view` exits non-zero for a brand-new tag; with EAP=Stop that
# native stderr would terminate the publisher before it can create the release.
$viewPreference = $ErrorActionPreference
$ErrorActionPreference = "Continue"
& $gh release view $tag --repo $Repository 2>$null | Out-Null
$releaseExists = $LASTEXITCODE -eq 0
$ErrorActionPreference = $viewPreference

if ($releaseExists) {
    & $gh release edit $tag --repo $Repository --title "AyuRust $Version" --notes-file $notesPath --latest
    if ($LASTEXITCODE -ne 0) { throw "gh release edit failed" }
} else {
    & $gh release create $tag --repo $Repository --verify-tag --title "AyuRust $Version" --notes-file $notesPath --latest
    if ($LASTEXITCODE -ne 0) { throw "gh release create failed" }
}

# Remove stale assets (for example old space-normalized names) before upload.
$assetJson = & $gh release view $tag --repo $Repository --json assets
if ($LASTEXITCODE -ne 0) { throw "gh release view failed" }
$existing = @(($assetJson | ConvertFrom-Json).assets)
$desired = @($uploadAssets | ForEach-Object { $_.Name })
foreach ($asset in $existing) {
    if ($asset.name -notin $desired) {
        & $gh release delete-asset $tag $asset.name --repo $Repository --yes | Out-Null
    }
}

foreach ($file in $uploadAssets) {
    & $gh release upload $tag $file.FullName --repo $Repository --clobber
    if ($LASTEXITCODE -ne 0) { throw "Failed to upload $($file.Name)" }
}

# Verify the upload: read the asset list and download every file again.
$assetJson = & $gh release view $tag --repo $Repository --json assets
if ($LASTEXITCODE -ne 0) { throw "gh release view failed after upload" }
$uploaded = @(($assetJson | ConvertFrom-Json).assets)
foreach ($file in $uploadAssets) {
    $entry = $uploaded | Where-Object { $_.name -eq $file.Name } | Select-Object -First 1
    if (-not $entry) { throw "Upload verification failed: $($file.Name) is absent" }
    if ([int64]$entry.size -ne $file.Length) {
        throw "Upload verification failed: $($file.Name) size $($entry.size) != $($file.Length)"
    }
    $downloadDir = Join-Path $staging "verify"
    New-Item -ItemType Directory -Force -Path $downloadDir | Out-Null
    & $gh release download $tag --repo $Repository --pattern $file.Name --dir $downloadDir --clobber
    if ($LASTEXITCODE -ne 0) { throw "Upload verification failed to download $($file.Name)" }
    $downloaded = Join-Path $downloadDir $file.Name
    $actual = (Get-FileHash -LiteralPath $downloaded -Algorithm SHA256).Hash
    if ($actual -ne $checksums[$file.Name]) {
        throw "Upload verification failed: $($file.Name) checksum mismatch"
    }
    Write-Host "Verified $($file.Name) ($($file.Length) bytes)"
}

$url = (& $gh release view $tag --repo $Repository --json url | ConvertFrom-Json).url
Write-Host "Release: $url"
Write-Host "Tag: $tag"
foreach ($file in $uploadAssets) {
    Write-Host "Asset: $url/download/$($file.Name)"
}
Remove-Item -LiteralPath $staging -Recurse -Force -ErrorAction SilentlyContinue
