# Serves the dist/ folder for self-update testing.
#
# 1. Build an APK and drop it into dist/.
# 2. Create dist/update.json:
#      { "versionCode": 2, "versionName": "0.1.1",
#        "url": "http://10.0.2.2:8099/AyuRust-0.1.0-debug.apk",
#        "notes": "Test build" }
#    versionCode must be greater than the installed build's versionCode.
# 3. Run this script.
# 4. In the emulator: Settings -> Updates -> Check for updates.
#
# 10.0.2.2 is the Android emulator alias for the host machine. A physical
# device needs the computer's LAN address and an open firewall port instead.

param(
    [int]$Port = 8099,
    [string]$Directory = (Join-Path $PSScriptRoot "..\dist")
)

$resolved = (Resolve-Path $Directory).Path
Write-Host "Serving $resolved on http://0.0.0.0:$Port (emulator: http://10.0.2.2:$Port)"
Push-Location $resolved
try {
    python -m http.server $Port --bind 0.0.0.0
} finally {
    Pop-Location
}
