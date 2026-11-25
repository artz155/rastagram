# Testing without a phone

The physical device is not always available (ADB can be off), so the project
ships a headless Android emulator setup that runs on the development PC.

## What is installed

| Piece | Value |
| --- | --- |
| AVD name | `ayutest` |
| Android | 15 (API 35), `google_apis`, `x86_64` |
| Device profile | Pixel 6 (1080×2400, 420 dpi) |
| Acceleration | WHPX (Windows Hypervisor Platform) |
| Renderer | SwiftShader (software GPU, no host GPU needed) |
| Display | headless — driven only through `adb` |

`ayurust.avd` (the older AVD) is broken: its userdata only boots together with
its own encryption key, and the boot hangs (`device offline`). `ayutest` is the
AVD to use. Recreate it any time with:

```powershell
$env:JAVA_HOME = "C:\AyuRust\.tools\jdk17"
$env:ANDROID_HOME = "C:\AyuRust\.tools\android-sdk"
echo no | .tools\android-sdk\cmdline-tools\latest\bin\avdmanager.bat create avd `
    -n ayutest -k "system-images;android-35;google_apis;x86_64" -d pixel_6 --force
```

## Commands

```powershell
# Boot (cold, ~1–2 minutes) and prepare the device (no animations, screen on)
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 start

# Install a build
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 install -Apk dist\AyuRust-0.1.0-release-test.apk

# Launch and fail if the crash buffer has an AndroidRuntime entry
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 run

# What is on screen, as text (Compose semantics through uiautomator)
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 ui

# PNG into dist\emulator\<name>.png
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 screenshot -Name chats

# logcat tail, or one tag (e.g. AyuFolder, AyuSync)
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 log -Tag AyuFolder

# Arbitrary shell command
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 raw -Shell "input swipe 1000 2430 200 2430 300"

# Stop
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 stop
```

`-Window` shows the emulator window instead of running headless. That is the
only practical way to type a Telegram login code by hand.

## What can and cannot be verified this way

Verifiable without an account:

* the APK installs and the process starts without `AndroidRuntime` crashes;
* startup, login screen, permission prompts and their layout;
* `logcat` behaviour of the Rust bridge during initialisation.

Not verifiable without an account:

* anything behind `telegram.authorized` — chat list, folders, conversation,
  settings, stories. The emulator has no Telegram session and logging in needs
  a code delivered to the account owner's Telegram/SMS.

To make the emulator a full test rig, sign in once:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 restart -Window
```

The session is stored in the AVD and survives reboots, so later headless runs
can drive the whole app.

## Troubleshooting

* **"Another emulator instance is running"** — a previous `qemu-system-*-headless`
  survived. `Get-Process | Where-Object ProcessName -like 'qemu-system-*' | Stop-Process -Force`,
  then delete `%USERPROFILE%\.android\avd\ayutest.avd\*.lock`.
* **`device offline` forever** — the AVD's userdata/key pair is inconsistent.
  Wipe it: `scripts\emulator.ps1 stop`, delete `userdata-qemu.img*` in the AVD
  folder, boot again. This drops the login session.
* **Boot log** is written to `emu.out` / `emu.err` in the repository root.
* LaForge (APK → Windows app) is installed on this PC but unusable: its shared
  Android 14 runtime crashes under WHPX, so it never finishes setup.
