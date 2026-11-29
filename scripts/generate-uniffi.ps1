# Regenerates the Kotlin UniFFI bindings from the host cdylib.
# The generated file is committed so Gradle builds do not require cargo.
param(
    [string]$OutDir = "android/core/data/src/main/java"
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Push-Location $repoRoot
try {
    # Link the host cdylib with the repository-local MinGW: the default GNU ld
    # toolchain cannot link from a non-ASCII user profile path on Windows.
    $mingw = Join-Path $repoRoot ".tools\mingw64\bin"
    if (Test-Path $mingw) { $env:PATH = "$mingw;$env:PATH" }
    # A caller-provided RUSTFLAGS is kept: this machine's rustup home lives
    # under a Cyrillic profile path that the MinGW linker cannot read, so the
    # build is driven with an explicit `--sysroot`.
    if ($null -eq $env:RUSTFLAGS) { $env:RUSTFLAGS = "" }
    cargo build -p ayu-ffi
    if ($LASTEXITCODE -ne 0) { throw "cargo build failed" }
    $targetDir = if ($env:CARGO_TARGET_DIR) { $env:CARGO_TARGET_DIR } else { Join-Path $repoRoot "target" }
    & (Join-Path $targetDir "debug\uniffi-bindgen.exe") generate `
        --library (Join-Path $targetDir "debug\ayu_ffi.dll") `
        --language kotlin `
        --out-dir $OutDir
    if ($LASTEXITCODE -ne 0) { throw "uniffi-bindgen failed" }
    # The Kotlin template emits trailing spaces; `git diff --check` rejects
    # them, so the committed binding is normalised after generation.
    $binding = Join-Path $OutDir "uniffi/ayu_ffi/ayu_ffi.kt"
    if (Test-Path $binding) {
        $content = [System.IO.File]::ReadAllText($binding)
        [System.IO.File]::WriteAllText($binding, ($content -replace '(?m)[ \t]+$', ''))
    }
} finally {
    Pop-Location
}
