# TODO

Only current, actionable work. Completed items are removed rather than archived.

## P0 - Stage 4: MTProto vertical slice

- [x] `rust/ayu-mtproto` (grammers-client 0.12): one Tokio runtime and sender pool per session, file-backed session storage.
- [x] Login: send code, sign in, 2FA password, explicit errors to Kotlin.
- [x] Login polish: resend code, flood-wait countdown, privacy notice before the first request.
- [x] Encrypt the session file at rest with an Android Keystore-wrapped AES-256-GCM key; `api_hash` is Keystore-encrypted too.
- [x] Fetch dialogs and last messages; map Bot API chat ids and upsert through `ayu-storage`.
- [x] Fetch history pages on demand and persist them.
- [x] Real-time updates: grammers ordered stream with catch-up; new/edit/delete applied to SQLite by a foreground poller.
- [x] Server read receipts on chat open, suppressed by Ghost Mode `hideReadReceipts`.
- [x] Send text through MTProto and persist the returned message.
- [x] Message composer in `ChatScreen`; sends through MTProto with optimistic Sending and failed states.
- [x] Compose login screen (credentials/phone/code/password) wired to `AppContainer`; syncs dialogs after login.
- [ ] Instrumented test with a throwaway test account/API key supplied via env (never commit credentials).

## P1 — Finish Stage 3 safety

- [x] WASM runtime using wasmi: sandbox, memory/fuel caps, JSON ABI, example plugin, tests.
- [x] ABI v2: permission-gated storage key/value host functions with per-call authorization.
- [ ] Python runtime: Chaquopy 16 / CPython 3.11 in a dedicated process; JSON-RPC over a limited channel; kill on timeout; Safe Mode on repeated crashes.
- [x] Plugin installer UI: inspect `.ayup`/`.py`, show permissions + risk, grant/revoke, uninstall; update keeps grants narrowed.
- [ ] exteraGram Level 2 adapter: `BasePlugin` lifecycle subset (`on_plugin_load/unload`, settings storage, message hooks) implemented clean-room.
- [x] Ed25519 package signatures over all archive entries, trust store and installer warnings; external signing CLI still pending.
- [x] Elyx (`.elyx`/`.eaf`) import: refmap/metainfo YAML or JSON, entry point, requirements and dependencies mapped to a manifest (Level 1).

## P1 — Performance foundation completion

- [x] Repeatable 500-dialog/10k-message host fixture and storage benchmark (`cargo run --release -p ayu-storage --example bench`). Android `ChatLoad`/`MessageBurst` benchmarks still pending.
- [ ] Baseline Profile generation module + startup profile (`androidx.baselineprofile`).
- [ ] Perfetto trace capture script for startup and background idle; document wakeup counts.
- [ ] Memory-pressure handling for image/media caches once media exists.
- [ ] Add `RecyclerView`-free scroll jank test with real avatars/media.

## P2 — Product surface

- [x] Notifications pipeline: foreground sync service, per-chat alerts, muted dialogs skipped; Doze/per-chat settings still pending.
- [x] Per-chat drafts persisted locally and restored in the composer.
- [x] Local message search across synced history, with chat titles and jump-to-chat.
- [x] Text replies with reply context in the composer and bubble.
- [x] Delete a message from the long-press menu (server + local cache).
- [ ] Folders/archive UI, read state, reactions, pins, forwarding.
- [x] On-demand media download from the message menu into the app cache and open with the system viewer.
- [ ] Media pipeline: thumbnails, lazy download queue, disk quota; metadata and single-file download exist, uploads do not.
- [ ] Theme parity, tablet/landscape layouts, keyboard insets polish.
- [ ] Settings sync between devices (optional, versioned).

## P2 — Quality gates

- [ ] Instrumented UI tests for chat list, paging, Ghost switches.
- [x] Corruption tests: garbage and truncated databases never open/report healthy. WAL damage and native OOM fault injection still pending.
- [ ] Threat model review for the Python IPC boundary.
- [x] Release signing config from a gitignored `keystore.properties`; reproducible instructions in `docs/BUILD.md`.
- [ ] Legal review of exteraGram compatibility claims and GPL-2.0/GPL-3.0 boundary.

## Known environment tasks

- [ ] Verify JNA loads `libayu_ffi.so` on a physical arm64 device (not just host JVM).
- [ ] Decide whether to replace JNA with a JNI UniFFI backend to cut APK size and call overhead.
