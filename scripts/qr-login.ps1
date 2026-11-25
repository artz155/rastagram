#requires -Version 5.1
# Opens the terminal QR login in a UTF-8 console so the block characters render.
# Usage: powershell -ExecutionPolicy Bypass -File scripts\qr-login.ps1
chcp 65001 > $null
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$exe = Join-Path $PSScriptRoot '..\target\debug\ayu-qr.exe'
if (-not (Test-Path $exe)) {
    Write-Host "ayu-qr.exe is not built. Run: cargo build -p ayu-qr"
    return
}
& $exe @args
