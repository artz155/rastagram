# TODO

Only current, actionable work. Completed items are removed rather than archived.

## P0 — Stage 4: MTProto vertical slice

- [ ] Add `rust/ayu-mtproto` (grammers-client 0.12) with a single session actor and Tokio runtime owned by Rust (no runtime per request).
- [ ] Login flow: send code, sign in, 2FA password, resend/flood-wait handling; explicit error mapping to Kotlin.
- [ ] Session storage encrypted with a Keystore-held key; never put `api_hash` or auth keys in SQLite/plugins.
- [ ] Fetch dialogs and last messages; upsert through `ayu-storage`; emit incremental UI updates.
- [ ] Fetch history pages on demand and persist them; preserve keyset pagination invariants.
- [ ] Real-time updates: drive `SequenceGate`, request `updates.getDifference` on gaps, dedupe, apply to storage.
- [ ] Send text messages with optimistic local row + status transitions (Sending → Sent/Read/Failed).
- [ ] Compose login screen + auth state in `AppContainer`; remove `SyncDeferred` messaging.
- [ ] Instrumented test with a throwaway test account/API key supplied via env (never commit credentials).

## P1 — Finish Stage 3 safety

- [x] WASM runtime using wasmi: no imports, memory cap, fuel cap, JSON ABI, example plugin, tests.
- [ ] ABI v2: permission-gated host functions (storage, messages, UI) with per-call authorization.
- [ ] Python runtime: Chaquopy 16 / CPython 3.11 in a dedicated process; JSON-RPC over a limited channel; kill on timeout; Safe Mode on repeated crashes.
- [ ] Plugin installer UI: inspect `.ayup`/`.py`, show permissions + risk, grant/revoke, uninstall, update keeps grants narrowed.
- [ ] exteraGram Level 2 adapter: `BasePlugin` lifecycle subset (`on_plugin_load/unload`, settings storage, message hooks) implemented clean-room.
- [ ] Signature scheme for `.ayup` (Ed25519 + trust store) and clear "unsigned" warnings.
- [ ] Elyx (`.elyx`/`.eaf`) import: detect `refmap.yml`, parse `metainfo.yml`, map to manifest (Level 1 only).

## P1 — Performance foundation completion

- [ ] Seed a repeatable 10k-message/500-dialog database fixture and add `ChatLoad`/`MessageBurst` benchmarks.
- [ ] Baseline Profile generation module + startup profile (`androidx.baselineprofile`).
- [ ] Perfetto trace capture script for startup and background idle; document wakeup counts.
- [ ] Memory-pressure handling for image/media caches once media exists.
- [ ] Add `RecyclerView`-free scroll jank test with real avatars/media.

## P2 — Product surface

- [ ] Notifications pipeline with per-chat settings and Doze-safe delivery.
- [ ] Folders/archive UI, drafts, read state, reactions, pins, forwarding.
- [ ] Media pipeline (thumbnails, lazy download queue, disk quota).
- [ ] Theme parity, tablet/landscape layouts, keyboard insets polish.
- [ ] Settings sync between devices (optional, versioned).

## P2 — Quality gates

- [ ] Instrumented UI tests for chat list, paging, Ghost switches.
- [ ] Corruption/fault-injection tests (truncated DB, WAL damage, native OOM).
- [ ] Threat model review for the Python IPC boundary.
- [ ] Release signing config + reproducible build instructions.
- [ ] Legal review of exteraGram compatibility claims and GPL-2.0/GPL-3.0 boundary.

## Known environment tasks

- [ ] Verify JNA loads `libayu_ffi.so` on a physical arm64 device (not just host JVM).
- [ ] Decide whether to replace JNA with a JNI UniFFI backend to cut APK size and call overhead.
