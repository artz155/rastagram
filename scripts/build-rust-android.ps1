# Cross-compiles the Rust core for Android and copies libayu_ffi.so into the
# Gradle jniLibs directory. Requires: rustup target(s), Android NDK, cargo.
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File scripts/build-rust-android.ps1 `
#       -OutDir android/app/build/rustJniLibs
#
# NDK discovery order: ANDROID_NDK_HOME, ANDROID_NDK_ROOT, newest under
# ANDROID_HOME/ndk or ANDROID_SDK_ROOT/ndk.

param(
    [Parameter(Mandatory = $true)][string]$OutDir,
    [string]$Profile = "release",
    [string[]]$Abis = @("arm64-v8a", "x86_64")
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$apiLevel = 26

# Use the repository-local Rust toolchain. The default rustup home contains a
# non-ASCII user name, which GNU ld cannot link from on Windows.
$localRustup = Join-Path $repoRoot ".tools\rustup"
$localCargo = Join-Path $repoRoot ".tools\cargo"
if (Test-Path $localRustup) { $env:RUSTUP_HOME = $localRustup }
if (Test-Path $localCargo) {
    $env:CARGO_HOME = $localCargo
    $env:PATH = "$localCargo\bin;$env:PATH"
}
# Cargo also builds host build-scripts while targeting Android. Some crates pull
# windows-sys for the host and need dlltool/ar from the local mingw toolchain.
$hostMingw = Join-Path $repoRoot ".tools\mingw64\bin"
if (Test-Path $hostMingw) {
    $env:PATH = "$hostMingw;$env:PATH"
}

function Resolve-Ndk {
    foreach ($candidate in @($env:ANDROID_NDK_HOME, $env:ANDROID_NDK_ROOT)) {
        if ($candidate -and (Test-Path $candidate)) { return (Resolve-Path $candidate).Path }
    }
    foreach ($sdk in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)) {
        if (-not $sdk) { continue }
        $ndkRoot = Join-Path $sdk "ndk"
        if (Test-Path $ndkRoot) {
            $newest = Get-ChildItem $ndkRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1
            if ($newest) { return $newest.FullName }
        }
    }
    throw "Android NDK not found. Set ANDROID_NDK_HOME or install NDK via sdkmanager."
}

$ndk = Resolve-Ndk
$hostTag = if ($IsWindows -or $env:OS -eq "Windows_NT") { "windows-x86_64" } else { "linux-x86_64" }
$bin = Join-Path $ndk "toolchains\llvm\prebuilt\$hostTag\bin"
if (-not (Test-Path $bin)) {
    $bin = Join-Path $ndk "toolchains\llvm\prebuilt\linux-x86_64\bin"
}
$clang = Join-Path $bin "clang.exe"
$llvmAr = Join-Path $bin "llvm-ar.exe"
if (-not (Test-Path $clang)) {
    $clang = Join-Path $bin "clang"
    $llvmAr = Join-Path $bin "llvm-ar"
}
if (-not (Test-Path $clang)) { throw "NDK clang not found under $bin" }

$targetMap = @{
    "arm64-v8a" = "aarch64-linux-android"
    "x86_64"    = "x86_64-linux-android"
    "armeabi-v7a" = "armv7-linux-androideabi"
}

$targetDir = if ($env:CARGO_TARGET_DIR) { $env:CARGO_TARGET_DIR } else { Join-Path $repoRoot "target" }
$profileFlag = if ($Profile -eq "release") { @("--release") } else { @() }

foreach ($abi in $Abis) {
    if (-not $targetMap.ContainsKey($abi)) { throw "Unsupported ABI: $abi" }
    $triple = $targetMap[$abi]
    $envKey = $triple.Replace("-", "_")
    $upper = $triple.ToUpper().Replace("-", "_")

    Set-Item -Path "Env:CC_$envKey" -Value $clang
    Set-Item -Path "Env:CFLAGS_$envKey" -Value "--target=$triple$apiLevel"
    Set-Item -Path "Env:AR_$envKey" -Value $llvmAr
    Set-Item -Path "Env:CARGO_TARGET_${upper}_LINKER" -Value $clang
    $env:RUSTFLAGS = "-Clink-arg=--target=$triple$apiLevel"

    Write-Host "==> cargo build $triple ($abi)"
    Push-Location $repoRoot
    try {
        $cargoArgs = @("build", "-p", "ayu-ffi", "--target", $triple)
        if ($Profile -eq "release") { $cargoArgs += "--release" }
        & cargo @cargoArgs
        if ($LASTEXITCODE -ne 0) { throw "cargo build failed for $triple" }
    } finally {
        Pop-Location
    }

    $profileDir = if ($Profile -eq "release") { "release" } else { "debug" }
    $library = Join-Path $targetDir "$triple\$profileDir\libayu_ffi.so"
    if (-not (Test-Path $library)) { throw "Expected library not found: $library" }
    $dest = Join-Path $OutDir $abi
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    Copy-Item $library (Join-Path $dest "libayu_ffi.so") -Force
    Write-Host "    -> $dest\libayu_ffi.so"
}

Write-Host "Rust Android build complete."
