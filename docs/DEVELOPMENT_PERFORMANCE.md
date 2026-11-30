# Development performance

Generated: 2026-11-30T03:53:25
Session: `ses_df4f09383ffeKg1Z3zly1VLcW1`; OpenCode DB: `C:\Users\артемка\.local\share\opencode\opencode.db`.

The numbers are wall-clock proxies from the OpenCode session database.
`model_generation` is assistant turn time minus tool time, so it contains
API wait, prompt processing and reasoning; reasoning is not separated.

| Phase | Wall time | Share | Calls |
|---|---:|---:|---:|
| model_generation | 379.3m | 28.6% | 5495 |
| apk_build | 280.7m | 21.2% | 228 |
| shell_other | 203.5m | 15.4% | 3045 |
| editing | 118.1m | 8.9% | 3323 |
| rust_tests | 92.0m | 6.9% | 206 |
| rust_build | 75.5m | 5.7% | 322 |
| jvm_tests | 60.9m | 4.6% | 130 |
| kotlin_compile | 41.7m | 3.1% | 87 |
| waiting_user | 37.3m | 2.8% | 2 |
| rust_checks | 12.4m | 0.9% | 95 |
| review | 10.9m | 0.8% | 260 |
| reading | 4.1m | 0.3% | 504 |
| context_management | 3.6m | 0.3% | 145 |
| delegation | 2.9m | 0.2% | 27 |
| instrumented_tests | 50.0s | 0.1% | 1 |
| gradle_other | 49.8s | 0.1% | 7 |
| other | 25.5s | 0.0% | 33 |

## Slowest tool calls

| Duration | Phase | Tool | Command |
|---:|---|---|---|
| 15.0m | shell_other | shell | `Set-Location "C:\AyuRust"; powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 start; powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 install -Apk "dist\Ayu` |
| 10.0m | shell_other | shell | `Set-Location "C:\AyuRust"; powershell -ExecutionPolicy Bypass -File scripts\emulator.ps1 start 2>&1 \| Select-Object -Last 2; $adb=".tools\android-sdk\platform-tools\adb.exe"; & $a` |
| 9.1m | rust_tests | shell | `Set-Location "C:\AyuRust"; $env:RUSTUP_HOME="C:\AyuRust\.tools\rustup"; $env:CARGO_HOME="C:\AyuRust\.tools\cargo"; $env:PATH="$env:CARGO_HOME\bin;C:\AyuRust\.tools\mingw64\bin;$env` |
| 9.0m | shell_other | shell | `Set-Location "C:\AyuRust"; $adb=".tools\android-sdk\platform-tools\adb.exe"; $deadline=(Get-Date).AddMinutes(8); $boot=""; while((Get-Date) -lt $deadline){ & $adb -s emulator-5554 ` |
| 8.4m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:GRADLE_USER_HOME="C:\AyuRust\.gradle-home"; $en` |
| 8.2m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:ANDROID_NDK_HOME="C:\AyuRust\.tools\android-sdk` |
| 8.2m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:ANDROID_NDK_HOME="C:\AyuRust\.tools\android-sdk` |
| 7.4m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:GRADLE_USER_HOME="C:\AyuRust\.gradle-home"; $en` |
| 7.1m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:GRADLE_USER_HOME="C:\AyuRust\.gradle-home"; .\g` |
| 6.8m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:ANDROID_NDK_HOME="C:\AyuRust\.tools\android-sdk` |
| 6.7m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:ANDROID_NDK_HOME="C:\AyuRust\.tools\android-sdk` |
| 6.6m | rust_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:ANDROID_NDK_HOME="C:\AyuRust\.tools\android-sdk` |
| 6.6m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:ANDROID_NDK_HOME="C:\AyuRust\.tools\android-sdk` |
| 6.5m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:ANDROID_NDK_HOME="C:\AyuRust\.tools\android-sdk` |
| 6.4m | apk_build | shell | `Set-Location "C:\AyuRust\android"; $env:JAVA_HOME="C:\AyuRust\.tools\jdk17"; $env:ANDROID_HOME="C:\AyuRust\.tools\android-sdk"; $env:ANDROID_NDK_HOME="C:\AyuRust\.tools\android-sdk` |

## Bottleneck notes

- Rust cross-compilation and cold Gradle configuration dominate tool time.
- Reading whole large files repeatedly is visible as `reading`; targeted `grep` + line ranges should replace it.
- APK/connected-test runs should be batched; do not rebuild an APK after each edit.
- `model_generation` includes API wait and reasoning. A high share means fewer, larger
  edits and a tighter task prompt will help more than faster local commands.

Reproduce with `python scripts/dev-metrics.py --write`.
