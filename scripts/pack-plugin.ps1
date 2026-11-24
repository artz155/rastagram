# Builds a .ayup package from a plugin source directory.
#
#   powershell -ExecutionPolicy Bypass -File scripts/pack-plugin.ps1 `
#       -Source plugins/examples/hello_ayurust -Output out/hello.ayup
param(
    [Parameter(Mandatory = $true)][string]$Source,
    [Parameter(Mandatory = $true)][string]$Output
)

$ErrorActionPreference = "Stop"
$sourcePath = (Resolve-Path $Source).Path
if (-not (Test-Path (Join-Path $sourcePath "manifest.json"))) {
    throw "manifest.json not found in $sourcePath"
}
$outPath = [System.IO.Path]::GetFullPath($Output)
$outDir = Split-Path -Parent $outPath
if ($outDir) { New-Item -ItemType Directory -Force -Path $outDir | Out-Null }
if (Test-Path $outPath) { Remove-Item $outPath -Force }

Add-Type -AssemblyName System.IO.Compression.FileSystem
[System.IO.Compression.ZipFile]::CreateFromDirectory(
    $sourcePath,
    $outPath,
    [System.IO.Compression.CompressionLevel]::Optimal,
    $false
)
Write-Host "Wrote $outPath"
