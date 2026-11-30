# Build and verification

Everything project-specific is kept inside this repository:

```
AyuRust/
├── .tools/          JDK 17, Android SDK+NDK, Rust, MinGW, Gradle  (git-ignored)
├── .gradle-home/    Gradle user home                               (git-ignored)
├── target/          Cargo target directory                         (git-ignored)
├── android/         Gradle project
├── rust/            Cargo workspace
└── scripts/         env + cross-compilation helpers
```

The checkout path is ASCII (`C:\AyuRust`) by design: Rust's GNU linker and the
Android Gradle test worker both mishandle non-ASCII paths on Windows.

## Windows quick start

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -Command ". .\scripts\env.ps1; cargo test --workspace"
cmd /c "scripts\env.cmd && cargo test --workspace"
```

PowerShell blocks dot-sourcing scripts by default. Either allow it for the
current process (`Set-ExecutionPolicy -Scope Process Bypass`) or use `env.cmd`.

Requirements already provided by `.tools`:

| Tool | Version |
|---|---|
| JDK | Temurin 17.0.21.1 |
| Android SDK | platform 35, build-tools 35.0.0 |
| NDK | 27.2.12479018 |
| Rust | stable (rustc 1.100.0), targets `aarch64-linux-android`, `x86_64-linux-android` |
| Gradle | 8.11.1 (wrapper) |

If `.tools` is missing, install equivalents system-wide and set `ANDROID_HOME`,
`ANDROID_NDK_HOME`, `JAVA_HOME`, then run Gradle normally.

## Rust

```bash
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo fmt --all --check
```

Host requirements: a C toolchain for `rusqlite` (`bundled` compiles SQLite) and
the Rust GNU/MSVC linker matching the installed toolchain. On Windows GNU,
`.tools/mingw64/bin` must be on `PATH` (handled by the env scripts).

On a shared desktop the build is throttled to about half of the machine:
`android/gradle.properties` caps Gradle at 4 workers and 2 GB of heap, and
`CARGO_BUILD_JOBS=4` (set it before `cargo build`/`gradlew`) keeps rustc from
occupying every core. Raise the values if the machine is dedicated to builds.

## Android

```bash
cd android

# Kotlin/JVM tests. The FFI integration test is skipped unless a host library
# is available at target/debug (see below).
./gradlew :core:data:testDebugUnitTest

# Debug APK with arm64-v8a + x86_64 Rust core
./gradlew :app:assembleDebug -Payu.buildRust=true
# PowerShell: quote the property
#   ./gradlew :app:assembleDebug "-Payu.buildRust=true"
```

Without `-Payu.buildRust=true` the APK builds without `libayu_ffi.so`; the app
then reports `BridgeStatus.Unavailable` and still renders its UI (graceful
degradation, useful for UI-only work). Developer credentials can be embedded
with `-Payu.apiId=... -Payu.apiHash=...`; without them the app shows a one-time
setup screen and stores the hash encrypted with Android Keystore.

`-Payu.buildRust=true` runs `scripts/build-rust-android.ps1` (Windows) or
`.sh` (Linux), which discovers the NDK via `ANDROID_NDK_HOME` or the newest
`$ANDROID_HOME/ndk/*`.

### Host FFI integration test

```bash
cargo build -p ayu-ffi
# Windows
set AYU_FFI_DLL_DIR=%CD%\target\debug
# Linux
export AYU_FFI_DLL_DIR=$PWD/target/debug
cd android && ./gradlew :core:data:testDebugUnitTest
```

The test opens a real SQLite file through the generated UniFFI Kotlin/JNA
bindings. It is the current proof that the Kotlin↔Rust boundary works without a
device. Device-side JNA loading still needs a physical/manual test.

### Regenerating bindings

Only after changing the `ayu-ffi` API:

```powershell
cargo build -p ayu-ffi
powershell -ExecutionPolicy Bypass -File scripts/generate-uniffi.ps1
```

The generated file `android/core/data/src/main/java/uniffi/ayu_ffi/ayu_ffi.kt`
is committed so ordinary Android builds do not need Cargo on the build machine.
UniFFI 0.32's Kotlin backend uses JNA; keep `jna` in `core:data` and the ProGuard
rules that preserve `uniffi.**` and `com.sun.jna.**`.

Regenerating the bindings changes the required native symbols. The next APK
must therefore be built with `-Payu.buildRust=true`: an APK that packages the
previous `src/main/jniLibs`-style library still installs and starts, but every
bridge call fails with "Rust core is not available" because the old
`libayu_ffi.so` does not export the new functions.

## Verifying a release APK

```powershell
python scripts\verify-apk.py `
  "C:\Users\...\0.1.6 uni.apk" `
  "C:\Users\...\0.1.5 uni.apk"
```

The script prints versionCode/versionName, APK SHA-256, `classes.dex`, both
`libayu_ffi.so` ABIs, `assets/dexopt/baseline.prof`, and the generated
`assets/build-info.properties` (version, build id, Git SHA, timestamp).

Evidence from 0.1.6: universal APK is 94,546,294 bytes, SHA-256
`A8D25596…2DEF35D3`; its `classes.dex` and both Rust libraries differ from
0.1.5. The embedded build id is
`0.1.6-f9302d7f57df-20261130-051405` (clean Git SHA `f9302d7f57df`). The ARM64-only
APK is 53,597,422 bytes and contains only `lib/arm64-v8a/`.

## Versioning and release naming

The build version lives in `android/version.properties` (`versionCode`,
`versionName`). Gradle reads it by default; `-Payu.versionCode` and
`-Payu.versionName` still override it for one-off builds.

For every patch use the release script, not a raw Gradle command:

```powershell
# 0.1.1 -> 0.1.2, versionCode +1
.\scripts\build-release.ps1

# explicit steps
.\scripts\build-release.ps1 -Bump minor
.\scripts\build-release.ps1 -Bump none -Force
```

The script builds `:app:assembleRelease`, signs with
`android/keystore.properties` when present (otherwise the local debug key for
testing), and copies the result to
`%USERPROFILE%\Desktop\релизы приложух\<version> uni.apk` (or `arm.apk` /
`x86.apk` for ABI builds). The folder keeps **one file per version and ABI**:
build the universal APK with `-Abi universal`, then `-Abi arm64-v8a` and
`-Abi x86_64` with `-Bump none -Force` when hardware splits are published.
Run `.\scripts\organize-releases.ps1` after a group of builds; it keeps the
newest universal per version plus the complete universal/arm/x86 triple when
all three exist, removes duplicate build IDs and renames the survivors.
It refuses to overwrite an existing file unless `-Force` is passed, so patched
APKs never share a name.

## Release signing

## GitHub Releases

Every published version is uploaded to the private repository
`https://github.com/artz155/rastagram/releases`. The release tag is
`v<version>`; the assets are `<version>-uni.apk`, `<version>-arm.apk`,
`<version>-x86.apk` and (when present) `<version>-debug-update.apk`.

```powershell
.\scripts\publish-github-release.ps1
```

The publisher uses the existing `gh` login, creates/pushes the tag, generates a
changelog since the previous version tag, creates or updates the release,
deletes stale assets, uploads all APKs, downloads each uploaded asset and
verifies its SHA-256, then prints the direct release URL. It never prints the
token. Do not change `com.ayurust.app` or the signing key: that would make the
APK a separate install and lose the Telegram session.

## Update-channel compatibility

An update only replaces the existing app when **package name, signing key and a
higher versionCode** all match. The normal release package is
`com.ayurust.app`; debug builds use `com.ayurust.app.debug` and therefore live in
a separate data directory with a separate session. Never change the release
package or signing key after a public build.

If the previous install is the debug package, build a one-off update with the
same package instead of asking the user to log in again:

```powershell
.\scripts\build-release.ps1 -Bump none -Force -ApplicationId com.ayurust.app.debug `
  -OutputDir "$env:USERPROFILE\Desktop\AyuRust-debug-update"
```

It is signed with the same local key, keeps the debug package's data directory
and updates its session in place. Do not put this file into the normal release
folder: that folder keeps only `uni/arm/x86` for the public package.

## Release signing

Release builds are unsigned unless `android/keystore.properties` exists. Copy
`android/keystore.properties.example`, create a keystore outside version
control, and fill in:

```properties
storeFile=release.keystore
storePassword=...
keyAlias=ayurust
keyPassword=...
```

Then `./gradlew :app:assembleRelease -Payu.buildRust=true` signs the APK with
that key. `keystore.properties`, `*.jks` and `*.keystore` are gitignored. Never
commit signing material; CI should inject it as a secret file.

## Benchmarks

```bash
cd android
./gradlew :benchmark:assembleBenchmark
./gradlew :benchmark:connectedBenchmarkAndroidTest
```

Requires a device/emulator. `StartupBenchmark` is ready; `ChatScrollBenchmark`
needs locally stored dialogs to be meaningful. No numbers are claimed until a
run is recorded in [PERFORMANCE_PLAN.md](PERFORMANCE_PLAN.md).

## CI

`.github/workflows/ci.yml` runs:

1. `cargo fmt --check`, `cargo clippy -D warnings`, `cargo test --workspace`;
2. Android SDK/NDK setup, `:core:data:testDebugUnitTest`,
   `:app:assembleDebug -Payu.buildRust=true`.

## Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `error calling dlltool` / linker cannot find rlibs | Rust GNU host without MinGW on `PATH`, or non-ASCII checkout path. Use `.tools/mingw64/bin` and an ASCII repo path. |
| Gradle test worker `ClassNotFoundException` | Non-ASCII `GRADLE_USER_HOME`. Use a project-local/ASCII `GRADLE_USER_HOME`. |
| `Your project path contains non-ASCII characters` | `android.overridePathCheck=true` is set; prefer moving the checkout to an ASCII path. |
| `Unable to strip libayu_ffi.so` | Non-fatal; the unstripped library is packaged. |
| APK launches but core is unavailable | APK built without `-Payu.buildRust=true`, or the packaged `libayu_ffi.so` predates the current UniFFI bindings. Rebuild with `-Payu.buildRust=true`. |

## Per-ABI APKs

Run Gradle with `-Payu.abiSplits=true` to emit `app-arm64-v8a-<variant>.apk` and `app-x86_64-<variant>.apk` alongside the universal APK. Without the flag the single universal APK is built exactly as before, which keeps the emulator scripts and side-loading commands unchanged.

Release evidence (unsigned unless signed manually):

| Artifact | Bytes |
|---|---|
| `app-arm64-v8a-release-unsigned.apk` | 53,448,953 |
| arm64 signed with debug key | 53,499,044 (SHA-256 `1E20A1C7…53FDEE`) |
| `app-universal-release-unsigned.apk` | 94,311,809 |
| `app-x86_64-release.apk` | 55,775,436 |
| `app-universal-debug.apk` | 116,367,814 |

The arm64 split contains only `lib/arm64-v8a/`, and
`lib/arm64-v8a/libayu_ffi.so` is ELF64 AArch64. Verify before installing:

```powershell
apksigner verify --verbose --print-certs AyuRust-arm64.apk
unzip -l app-arm64-v8a-release-unsigned.apk | Select-String "lib/"
adb install -r app-arm64-v8a-release-unsigned.apk
```

`apksigner verify` v2/v3 must report `true`. The debug key used for the signed
sample has SHA-256 prefix `d7788ece…`; the production release key is owner-only
and `android/keystore.properties` must stay untracked. CI does not sign release
builds without a key.

## Self-update

The app can check a static JSON manifest and install a newer APK (Settings -> Updates). The manifest format is:

```json
{ "versionCode": 2, "versionName": "0.1.1",
  "url": "https://example.com/AyuRust.apk",
  "notes": "What changed" }
```
`versionCode` must be greater than the installed build's versionCode. The APK has to be signed with the same key as the installed app. The URL is bundled with `-Payu.updateUrl=<manifest url>` and can also be changed at runtime in the Updates dialog, so a plain static file host (GitHub raw, S3, nginx) is enough; no API is required. `scripts/update-server.ps1` serves `dist/` on port 8099 for emulator tests (`http://10.0.2.2:8099/update.json`).

## Publishing to GitHub

GitHub supports only public and private repositories; there is no per-link access for a repository. A private repository is visible to the owner and to explicitly invited collaborators. `scripts/publish-github.ps1` creates a private `rastagram` repository through the GitHub API and pushes the current branch: set `GH_TOKEN` to a token with repository administration and contents write access, then run the script. The token is read from the environment and is never written to disk or printed.
