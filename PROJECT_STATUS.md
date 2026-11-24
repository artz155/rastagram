# Project status

Last updated: 2026-11-24

## Current stage

**Stage 0 (research), Stage 1-2 (foundation) are complete. Stage 3 safety is
substantially complete. Stage 4 has a working vertical slice: login, dialog
sync, history paging, text send, live updates, read receipts, drafts, local
search and background notifications.**

## Done and verified

* **Rust workspace** (`ayu-core`, `ayu-storage`, `ayu-ffi`, `ayu-plugins`)
  * lifecycle state machine with explicit effects, no timers;
  * Ghost Mode policy with independent switches and bounded audit log;
  * update sequencing (`pts`/`seq` gap detection) and bounded sync queue;
  * byte-budgeted LRU and paged message window;
  * SQLite schema v2 with WAL, keyset pagination, denormalised dialog rows,
    settings, plugin KV, additive migrations, corruption checks;
  * UniFFI facade (`AyuCore`) exposing chats/messages/Ghost/lifecycle/stats.
  * 111 tests pass; clippy `-D warnings` clean.
* **Android**
  * modules `:app`, `:core:ui`, `:core:data`, `:feature:chats`, `:benchmark`;
  * Compose chat list (search, archive switch, skeleton, empty state), local
    message search with jump-to-chat, chat history screen with paging and day
    separators, Ghost/diagnostics screen;
  * foreground sync service posts per-chat notifications for missed messages
    while the UI is not visible, skips muted dialogs, and stops on logout;
  * generated UniFFI bindings committed; JNA dependency packaged;
  * 11 JVM tests pass, including 4 real FFI round-trips against `ayu_ffi.dll`.
* **APK**: `:app:assembleDebug` succeeds; `libayu_ffi.so` (arm64-v8a) is packaged.
* **WASM runtime** (`ayu-wasm`): wasmi sandbox with fuel, memory and I/O caps,
  JSON event ABI, and permission-gated `ayu.kv_get`/`kv_set`/`log` host imports;
  10 tests cover pure transforms, traps, fuel, limits and denied host calls.
* **Telegram MTProto vertical slice** (`ayu-mtproto`, grammers 0.12):
  * one Tokio runtime per session, file-backed session storage (avoids the
    second bundled SQLite that collides with rusqlite);
  * phone → code → 2FA login FSM, dialog + last-message sync, history fetch,
    text send, replies and deletion, a live update stream (new/edit/delete,
    catch-up), photo/video/sticker metadata with on-demand download and
    Ghost-aware server read receipts through one UniFFI surface; the chat
    composer shows optimistic Sending/Failed rows;
  * Compose login gate with phone/code/2FA, resend, flood-wait cooldown and a
    privacy notice; API id/hash encrypted with an Android Keystore AES-GCM
    key; the MTProto session file is encrypted with a Keystore-wrapped
    AES-256-GCM data key and lives in app-private `filesDir`.
  * Verified by host compilation, 4 FSM tests and APK build. **No live account
    has been exercised yet** (no credentials/device in this environment).
* **Plugin engine foundation**: `.ayup`/`.elyx`/`.py` inspection with
  ZIP/path/size limits, Elyx refmap/metainfo import, manifest validation, 12
  permissions with risk levels, persisted registry with grants, dependency
  checks, crash auto-disable and Safe Mode; Compose installer with SAF file
  picking, permission review, enable/disable, grant/revoke, uninstall and a WASM
  test-event runner; static exteraGram metadata parsing; Ed25519 signatures over
  archive entries with a signer trust store and unsigned/invalid warnings.
* **Docs & CI**: architecture, tech stack, performance plan, exteraGram
  compatibility, security, roadmap, ADRs, GitHub Actions.

## Last failures encountered

* **No live Telegram account has been exercised**: login, dialog sync and send
  compile and build into the APK, but this environment has no api_id/api_hash,
  test account or Android device. Treat the network path as unverified until
  the instrumented test in TODO.md passes.
* JNA/UniFFI library loading on a real Android device has **not** been exercised
  yet; host JVM loading works.
* Earlier Gradle test workers crashed when the checkout lived under a non-ASCII
  path with a non-ASCII `GRADLE_USER_HOME`. The whole repository and the local
  toolchain/caches now live in `C:\AyuRust` (`.tools`, `.gradle-home`); the
  Android Rust build script also pins the local `RUSTUP_HOME` and mingw PATH.

## Next step (single most important)

Run the Stage 4 vertical slice against a real test account and device, then fix
what that run exposes:

1. Enter api_id/api_hash and log in on a device; verify code, 2FA, dialog sync,
   history paging, send, updates, notifications and session restore after a
   process kill.
2. Verify JNA loading of `libayu_ffi.so`, Keystore session encryption and
   foreground-service/notification permission behavior on arm64.
3. Record failures and fix them before adding media, Python plugins or more
   product surface.

See [TODO.md](TODO.md) for the concrete backlog.
