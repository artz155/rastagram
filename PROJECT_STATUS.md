# Project status

Last updated: 2026-11-24

## Current stage

**Stage 0 (research) and Stage 1вЂ“2 (foundation + performance foundation) are
complete. Stage 3 is partially complete. Stage 4 has not started.**

## Done and verified

* **Rust workspace** (`ayu-core`, `ayu-storage`, `ayu-ffi`, `ayu-plugins`)
  * lifecycle state machine with explicit effects, no timers;
  * Ghost Mode policy with independent switches and bounded audit log;
  * update sequencing (`pts`/`seq` gap detection) and bounded sync queue;
  * byte-budgeted LRU and paged message window;
  * SQLite schema v1 with WAL, keyset pagination, denormalised dialog rows,
    settings, plugin KV, additive migrations;
  * UniFFI facade (`AyuCore`) exposing chats/messages/Ghost/lifecycle/stats.
  * 93 tests pass; clippy `-D warnings` clean.
* **Android**
  * modules `:app`, `:core:ui`, `:core:data`, `:feature:chats`, `:benchmark`;
  * Compose chat list (search, archive switch, skeleton, empty state), chat
    history screen with paging and day separators, Ghost/diagnostics screen;
  * staged startup, process lifecycle + network observers, corruption quarantine;
  * generated UniFFI bindings committed; JNA dependency packaged;
  * 9 JVM tests pass, including 2 real FFI round-trips against `ayu_ffi.dll`.
* **APK**: `:app:assembleDebug` succeeds; `libayu_ffi.so` (arm64-v8a) is packaged.
* **WASM runtime** (`ayu-wasm`): no-import wasmi sandbox with fuel, memory and I/O caps, JSON event ABI, example plugin and 8 tests.
* **Plugin engine foundation**: `.ayup` inspection with ZIP/path/size limits,
  manifest validation, 12 permissions with risk levels, registry with grants,
  dependency checks, crash auto-disable and Safe Mode; static exteraGram
  `.py`/`.plugin` metadata parsing (documented keys, legacy `__min_version__`).
* **Docs & CI**: architecture, tech stack, performance plan, exteraGram
  compatibility, security, roadmap, ADRs, GitHub Actions.

## Last failures encountered

* JNA/UniFFI library loading on a real Android device has **not** been exercised
  yet; host JVM loading works.
* Earlier Gradle test workers crashed when the checkout lived under a non-ASCII
  path with a non-ASCII `GRADLE_USER_HOME`. The whole repository and the local
  toolchain/caches now live in `C:\AyuRust` (`.tools`, `.gradle-home`), which
  removes the issue; this is also documented in docs/BUILD.md.

## Next step (single most important)

Start **Stage 4 vertical slice** with `grammers-client 0.12` behind
`rust/ayu-mtproto`:

1. Create the crate with a `TelegramSession` actor (single Tokio runtime, no
   per-message tasks), login state machine (phone в†’ code в†’ 2FA), encrypted
   session storage via Android Keystore bridge (never SQLite plaintext).
2. Map dialogs/messages into `ayu-core` models and persist through `ayu-storage`.
3. Wire update sequencing (`SequenceGate`) into the session loop and apply
   Ghost policy before `readHistory`/`setTyping`/`updateStatus`.
4. Add the Compose login flow and replace the startup `SyncDeferred` phase with
   the real sync pipeline.

Before that, optionally close the remaining Stage 3 safety gap: run the Python
runtime out-of-process with Chaquopy and the WASM host with wasmtime limits.

See [TODO.md](../TODO.md) for the concrete backlog.
