# AyuRust

A Telegram client for Android built around one rule: **do only necessary work, only when it is necessary**.

AyuRust combines a Kotlin/Jetpack Compose UI with a Rust core that owns persistence,
paging, lifecycle policy, Ghost Mode decisions and (from Stage 4) MTProto.
The project targets a fast cold start, no busy background loops, bounded memory,
and a permissioned plugin system with exteraGram compatibility where the protocol
and the law allow it.

> **Status: Stage 0-2 complete, Stage 3 (plugin engine) partially complete,
> Stage 4 (MTProto) vertical slice started.** This repository contains a
> buildable APK with real Telegram login/dialog sync, not a finished messenger.
> See [PROJECT_STATUS.md](PROJECT_STATUS.md) for the exact, verified state.

## What works today

| Area | State |
|---|---|
| Rust domain core: lifecycle FSM, LRU cache, Ghost policy, update sequencing, paged window | Implemented, unit-tested |
| SQLite storage: schema migrations, dialogs, keyset message paging, settings, plugin KV | Implemented, unit-tested |
| UniFFI bridge Kotlin в‡„ Rust | Implemented, **integration-tested on the JVM against the real Rust library** |
| Compose UI: Telegram-style chat list with folders/pins, media bubbles, photo viewer, round-video recorder, story rings and a full-screen story viewer, local search, login, Ghost Mode + diagnostics | Implemented, builds into an APK |
| Staged startup (UI first, Rust/DB on IO) + lifecycle/network observers | Implemented |
| Plugin system: `.ayup`/`.elyx`/`.py` inspection, Ed25519 signatures + trust store, manifests, 12 permissions, registry, Safe Mode, installer UI, WASM + Python runtimes | Implemented; see [docs/PLUGINS.md](docs/PLUGINS.md) |
| WASM plugin runtime | Sandboxed host ABI v2: pure JSON transforms plus permission-gated key/value storage; messages/UI host APIs pending |
| Python plugin runtime | CPython 3.8 via Chaquopy, `on_event` entry, `ayu.log`/`ayu.kv_get`/`ayu.kv_set`, grant-gated storage, crash counting; message/UI host APIs pending |
| MTProto: login (code/2FA), dialog + history sync, pinned order + dialog folders + archive, send text/replies/photos/round videos/voice notes, edit, forward, reactions, delete, live updates, media metadata + thumbnails + download, stories (list/view/read receipts) and Ghost-aware read receipts | Implemented in `ayu-mtproto`; live account testing pending |
| Rich messaging: polls + voting, location, albums, forwarded media, scheduled list/cancel, quick reply from notifications | Implemented in `ayu-mtproto` + Compose |
| AyuGram-style privacy: Ghost Mode (read receipts, typing, online), anti-recall with a toggle, edit history | Implemented; policies evaluated in Rust and audited |
| Notifications: foreground sync service, per-chat alerts, muted dialogs skipped | Implemented; Doze/on-device verification pending |
| Benchmarks | Macrobenchmark classes exist; **no measurements have been taken yet** |

The full Telegram surface (what exists, what is partial, what is deliberately out of scope) is tracked in [docs/FEATURE_MATRIX.md](docs/FEATURE_MATRIX.md).

The UI deliberately shows an empty state instead of fake chats: there is no mock
data path in production code.

## First run

1. Create an application at <https://my.telegram.org> and copy its `api_id` and
   `api_hash`.
2. Install the debug APK, enter both values on the login screen (the hash is
   encrypted with Android Keystore), then sign in with phone, code and the 2FA
   password if enabled. The session file is also encrypted at rest.
3. Dialogs and their last messages are pulled into SQLite after login. The chat
   list and history screens then read only from the local core.

For a build that ships developer credentials (normal for a Telegram client),
pass them at build time and the setup screen is skipped:

```powershell
./gradlew :app:assembleRelease -Payu.apiId=123456 -Payu.apiHash=0123456789abcdef0123456789abcdef
```

Live Telegram testing has **not** been performed in this environment: there are
no credentials and no Android device here. The login and sync code paths are
compiled and unit-tested, not proven against the network.

## Build

Prerequisites: JDK 17, Android SDK 35 + NDK r27, Rust stable with
`aarch64-linux-android` and `x86_64-linux-android` targets, `cargo`, Gradle wrapper.

```bash
# Rust core
cargo test --workspace

# Kotlin unit tests (the FFI integration test runs only when pointed at a host build)
cd android
./gradlew :core:data:testDebugUnitTest

# Host library + Kotlin bindings regeneration (only after changing the FFI)
cargo build -p ayu-ffi
powershell -File scripts/generate-uniffi.ps1     # Windows
# bash scripts/generate-uniffi.sh                # Linux/macOS (see docs/BUILD.md)

# APK with the Rust core cross-compiled for arm64-v8a + x86_64
# PowerShell: quote the property, otherwise the argument is split:
#   ./gradlew :app:assembleDebug "-Payu.buildRust=true"
./gradlew :app:assembleDebug -Payu.buildRust=true
```

For the full toolchain matrix, NDK discovery and CI notes see [docs/BUILD.md](docs/BUILD.md).
To run builds on a headless emulator when no phone is attached see
[docs/TESTING.md](docs/TESTING.md) (`scripts/emulator.ps1`).

## Architecture at a glance

```
Compose UI (:app, :feature:chats)
        в”‚  StateFlow, no SQL, no network
        в–ј
:core:data  repositories, startup coordinator, lifecycle observers
        в”‚  AyuBridge (suspend, always on Dispatchers.IO)
        в–ј
UniFFI facade (Rust: ayu-ffi)
        в”њв”Ђв”Ђ ayu-storage  SQLite (WAL, keyset pagination, additive migrations)
        в”њв”Ђв”Ђ ayu-core     lifecycle, Ghost policy, sync sequencing, caches
        в””в”Ђв”Ђ ayu-plugins  manifests, permissions, registry, package inspection
```

* Stage A shows the UI and whatever local data exists; Stage B opens SQLite off
  the main thread; Stage C loads the first page. Network sync belongs to Stage 4.
* No foreground service, no polling loop, no per-message thread.
* Ghost Mode is a call-site policy machine with independent switches and a
  bounded audit log вЂ” not a background worker.
* Plugins never receive the MTProto session or the main database handle.

Details and decisions: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md),
[docs/adr](docs/adr), [docs/PERFORMANCE_PLAN.md](docs/PERFORMANCE_PLAN.md).
Feature parity with AyuGram/exteraGram (source-backed checklist):
[docs/AYUGRAM_PARITY.md](docs/AYUGRAM_PARITY.md).

## Verified in this environment

* `cargo test --workspace`: **120 tests passed** (core 35, storage 20, plugins 41, FFI 4, WASM 10, MTProto 10).
* `cargo clippy --workspace --all-targets -- -D warnings`: clean.
* `./gradlew :app:assembleDebug`: **BUILD SUCCESSFUL**, debug APK ~75 MB
  (two ABIs, unstripped debug Rust, CPython runtime), release APK ~46 MB unsigned. Both contain
  `lib/arm64-v8a/libayu_ffi.so`, `lib/x86_64/libayu_ffi.so`, `libjnidispatch.so`
  and Compose UI; no other ABIs are packaged.
* JVM tests: 11 passed, including 4 that open a real SQLite database (and run WASM) through the
  generated Kotlin bindings and the Rust core.

Not yet verified: live Telegram network operations (login, sync, send) and anything
behind a signed-in session, because neither the PC emulator nor CI has an account.
The release APK does install and start on the headless emulator
(`scripts/emulator.ps1 start|install|run`), and the login screen renders there.
Macrobenchmark numbers and Python plugin execution are still unverified.

## Known limitations (honest list)

* Background sync uses a `dataSync` foreground service while logged in; Android
  may stop it under Doze/Android 15 time limits, and notifications show message
  previews. Per-chat notification settings and content hiding are not implemented.
* Per-chat notification settings, story comments/reactions and viewer lists, calls,
  multi-account, secret chats, polls and comment threads are not implemented yet.
* Anti-recall is always on and has no cache cap; forwarded copies are cached but
  media is not re-uploaded.
* Telegram integration requires your own `api_id`/`api_hash` from
  <https://my.telegram.org>; no credentials are shipped.
* Ghost Mode cannot hide state that Telegram derives server-side: while the app
  is active the account is online, secret-chat read receipts are protocol-level,
  and other sessions are unaffected. Suppressing `messages.readHistory` also keeps
  the dialog unread on the server.
* exteraGram compatibility targets metadata/import (Level 1) and a documented
  Python API subset (Level 2). Java reflection/Xposed-style hooks (Level 3) are
  not promised; they depend on Telegram's internal classes and cannot be emulated
  safely.
* Windows builds from a non-ASCII checkout path need
  `android.overridePathCheck=true` (already set); JVM test workers additionally
  require an ASCII `GRADLE_USER_HOME` on such machines.
* Only arm64-v8a and x86_64 are packaged; other ABIs are intentionally excluded
  until their Rust libraries are built and tested.

## License

GPL-3.0-or-later. exteraGram itself is GPL-2.0; AyuRust is an independent
clean-room implementation of the documented plugin surface and contains no
exteraGram source code. Read [docs/EXTERAGRAM_COMPATIBILITY.md](docs/EXTERAGRAM_COMPATIBILITY.md)
before importing third-party code.
