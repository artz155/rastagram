# Sets a fully project-local Android + Rust toolchain (Windows).
# Everything lives under <repo>/.tools and <repo>/.gradle-home; both are ignored
# by Git. Dot-source this file before running Gradle/Cargo:
#
#   . .\scripts\env.ps1
#   cargo test --workspace
#   cd android; .\gradlew.bat :app:assembleDebug -Payu.buildRust=true

$repoRoot = Split-Path -Parent $PSScriptRoot

$env:JAVA_HOME = Join-Path $repoRoot ".tools\jdk17"
$env:ANDROID_HOME = Join-Path $repoRoot ".tools\android-sdk"
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:GRADLE_USER_HOME = Join-Path $repoRoot ".gradle-home"
$env:CARGO_HOME = Join-Path $repoRoot ".tools\cargo"
$env:RUSTUP_HOME = Join-Path $repoRoot ".tools\rustup"
$env:CARGO_TARGET_DIR = Join-Path $repoRoot "target"

$ndkRoot = Join-Path $env:ANDROID_HOME "ndk"
if (Test-Path $ndkRoot) {
    $ndk = Get-ChildItem $ndkRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1
    if ($ndk) { $env:ANDROID_NDK_HOME = $ndk.FullName }
}

$env:PATH = @(
    (Join-Path $env:CARGO_HOME "bin"),
    (Join-Path $env:JAVA_HOME "bin"),
    (Join-Path $repoRoot ".tools\mingw64\bin"),
    $env:PATH
) -join ";"

Write-Host "AyuRust env: JDK=$env:JAVA_HOME"
Write-Host "AyuRust env: SDK=$env:ANDROID_HOME"
Write-Host "AyuRust env: NDK=$env:ANDROID_NDK_HOME"
Write-Host "AyuRust env: CARGO_TARGET_DIR=$env:CARGO_TARGET_DIR"
