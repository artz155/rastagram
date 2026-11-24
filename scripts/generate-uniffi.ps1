# Regenerates the Kotlin UniFFI bindings from the host cdylib.
# The generated file is committed so Gradle builds do not require cargo.
param(
    [string]$OutDir = "android/core/data/src/main/java"
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Push-Location $repoRoot
try {
    $env:RUSTFLAGS = ""
    cargo build -p ayu-ffi
    if ($LASTEXITCODE -ne 0) { throw "cargo build failed" }
    $targetDir = if ($env:CARGO_TARGET_DIR) { $env:CARGO_TARGET_DIR } else { Join-Path $repoRoot "target" }
    & (Join-Path $targetDir "debug\uniffi-bindgen.exe") generate `
        --library (Join-Path $targetDir "debug\ayu_ffi.dll") `
        --language kotlin `
        --out-dir $OutDir
    if ($LASTEXITCODE -ne 0) { throw "uniffi-bindgen failed" }
} finally {
    Pop-Location
}
