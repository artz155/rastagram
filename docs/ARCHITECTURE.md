# Architecture

## Goals and non-goals

AyuRust must be fast at three moments that heavy clients usually ruin:

1. **Cold start after reboot** — the first frame must not wait for Rust, SQLite,
   MTProto or plugins.
2. **Initial chat load** — a large account must not freeze the UI while dialogs
   and history arrive.
3. **Background/idle** — no work should happen just because the process exists.

Non-goals for now: a fully Telegram-compatible client in Stage 1, Xposed-style
hooks, bundling Telegram API credentials, or claiming Ghost features the server
makes impossible.

## Process and module layout

```
:app (AyuApplication, MainActivity, AppContainer, Settings screen)
 ├── :feature:chats   Compose screens + ViewModels (no SQL, no network)
 ├── :core:ui         Theme, avatar, time formatting (pure UI)
 └── :core:data       AyuBridge interface, repositories, startup/lifecycle
                        │ UniFFI-generated Kotlin/JNA bindings
                        ▼
Rust workspace
 ├── ayu-ffi          facade object `AyuCore`; the only exported surface
 ├── ayu-mtproto      grammers client, Tokio runtime, login FSM, file session
 ├── ayu-core         domain model, policies (no I/O, no threads, no clock)
 ├── ayu-storage      SQLite ownership, migrations, repositories
 └── ayu-plugins      manifests, package inspection, permission registry
```

Dependency direction is acyclic: UI → data → FFI → core/storage/plugins.
`ayu-core` has no dependency on SQLite or FFI and is therefore trivially testable.

## Startup pipeline

```
Application.onCreate
  └─ AppContainer (lazy graph, no I/O)
  └─ StartupCoordinator.start()  ──► application Scope (Dispatchers.IO)
        Phase A  UI first frame: Compose draws skeleton from empty StateFlow
        Phase B  System.loadLibrary + AyuCore.open(path)
                 (WAL pragmas, schema migration on the IO thread)
        Phase C  ChatRepository.refresh() → first dialog page → StateFlow update
        Sync     updates stream after login; foreground poller applies them
```

Rules:

* The Activity never awaits a native call before `setContent`.
* Every bridge method switches to `Dispatchers.IO`; the native mutex is held
  only for the duration of a short SQLite operation.
* Startup failures are a UI state (`BridgeStatus.Unavailable`), not a crash.
* A corrupt SQLite file is renamed to `*.corrupt-<timestamp>` once and recreated;
  local history is cache, the account re-syncs.

Measured startup is not claimed yet; see [PERFORMANCE_PLAN.md](PERFORMANCE_PLAN.md).

## Lifecycle model

`ayu_core::lifecycle::AppLifecycle` is an event/time-injected state machine:
`Foreground → Background → Idle`, with `Reconnecting` for network loss.

* AndroidX `ProcessLifecycleOwner` delivers `onStart/onStop`.
* Rust returns typed effects (`ResumeSync`, `PauseSync`, `ReleaseCaches`,
  `ScheduleReconnect { delay }`, …). Kotlin executes them; there is no loop in
  Rust.
* One delayed coroutine is scheduled on background; it fires once at the idle
  threshold (10 min) and is cancelled on return. No periodic timer.
* Reconnect backoff is exponential with deterministic jitter, capped and
  attempt-limited; scheduling itself belongs to the platform (WorkManager/one-shot)
  and is wired with the MTProto session.
* `Terminated` is terminal; the process must be recreated.

## Storage

Single `rusqlite` connection owned by the Rust facade, WAL, `synchronous=NORMAL`,
5 s busy timeout, 8 MB page cache.

```sql
chats(id PK, kind, title, last_message_preview, last_message_ts, last_message_id,
      unread_count, pinned, pin_order, archived, muted, avatar_color,
      folder_ids, updated_at)
  INDEX (archived, pinned DESC, pin_order ASC, last_message_ts DESC,
         last_message_id DESC, id DESC)
messages(chat_id, id, sender_id, sent_at, text, outgoing, status,
         reply_to, media_id, media_kind, media_size, media_mime,
         media_width, media_height, media_duration, media_name,
         PRIMARY KEY(chat_id, id)) WITHOUT ROWID
  INDEX (chat_id, id DESC)
dialog_folders(id PK, title, emoticon, sort_order)
settings(key PK, value, updated_at)
plugin_kv(plugin_id, key, PK(plugin_id, key), value)
accounts(id PK, user_id, dc_id, phone, authorized, updated_at)
```

* Dialogs are denormalised: the chat list is one indexed query and never joins
  the message table.
* Folder membership is resolved once per sync into `folder_ids` (`",2,7,"`), so
  switching tabs is still a single indexed scan with a `LIKE` suffix match.
  `pin_order` mirrors `messages.getPinnedDialogs`; wall-clock order is only a
  tie-breaker.
* History uses keyset pagination (`id < before`), fetching `limit + 1` rows to
  know whether more local history exists.
* Inserting an old page never overwrites a newer dialog preview; same-second
  messages are ordered by `(last_message_ts, last_message_id)` because Telegram
  timestamps are second-granular.
* Incoming messages are idempotent and increment unread once.
* Migrations are forward-only, transactional, guarded by `PRAGMA user_version`;
  a newer schema refuses to open rather than corrupting data. v2 adds
  `last_message_id`, v3 adds media metadata and `pin_order`, v4 adds folders.
* Media bytes are never stored in the message row, only metadata. Downloaded
  bytes live in the app cache (`thumbs/`, `full/`, `media/`); quotas are not
  enforced yet.
* MTProto session keys will **not** live in this database; they require
  Keystore-backed encryption and are a Stage 4 design item.

## Kotlin↔Rust boundary

* UniFFI 0.32 proc-macro API; one `#[derive(uniffi::Object)] AyuCore`.
* Coarse calls returning `Vec<Record>` per page — no per-row JNI round trips.
* All calls synchronous from Rust's point of view; Kotlin wraps them in
  `Dispatchers.IO`. This avoids a Tokio runtime in the storage path.
* Generated bindings are committed; regeneration is an explicit script.
* `AyuBridge` is an interface so UI/repository logic is testable with fakes and
  so a future JNI backend can replace JNA without touching the UI.
* JNA is the current Kotlin backend (UniFFI default). It costs a small per-call
  overhead and ~1 MB per ABI; acceptable for page-sized calls. Replacing it with
  a JNI backend is tracked in TODO.

## Ghost Mode

Ghost Mode is **not** a service and has no thread, timer or polling loop. Each
feature is an independent boolean in `GhostSettings`; the network layer asks
`GhostPolicy::decide(action, lifecycle_state)` immediately before a
status-bearing MTProto call (`readHistory`, `readMessageContents`, `setTyping`,
`updateStatus(online)`, `readStories`). Suppressed calls are recorded in a
bounded 256-entry ring for diagnostics.

Protocol limits (documented in the settings UI and SECURITY.md): online state
while active, secret-chat read receipts, other sessions, and server-side unread
semantics cannot be bypassed by the client.

## Plugin engine

```
.ayup ZIP ──inspect──► Manifest (runtime, entry, permissions, deps)
                         │ user grants a subset (risk shown)
                         ▼
                    PluginRegistry ── enable/dependency check/crash budget
                         │ capability checks at host API boundary
              ┌──────────┴──────────┐
        Python host (Chaquopy)  WASM host (wasmi)
```

* Legacy exteraGram `.py`/`.plugin` metadata is parsed statically (documented
  top-level constants), then converted to a manifest with **zero permissions**.
* Package inspection enforces entry/size limits, rejects traversal, absolute
  paths and non-regular files. Ed25519 signatures cover every entry; the UI
reports valid/invalid and whether the signer key is trusted.
* Untrusted plugins can never receive `account.read`; grants are narrowed on
* Python plugins (`python` runtime) execute CPython in the app process via
  Chaquopy. The host module exposes only `log` and key/value storage; the
  storage grant is checked on every call, and exceptions become a JSON error
  that feeds the same crash budget as WASM traps.
* Xposed/Java plugin APIs from exteraGram/AyuGram cannot be loaded: they
  call Telegram Android classes this client does not have (see PLUGINS.md).
  update; three crashes disable a plugin; Safe Mode disables all.
* Plugins never get the MTProto session, auth keys, main DB handle or raw JVM
  reflection. Those are host-only capabilities.

## Threading rules

| Work | Thread |
|---|---|
| Compose composition/layout | main |
| ViewModel state reduction | main |
| Repository/native calls | `Dispatchers.IO` |
| SQLite | the caller's IO thread, single connection + mutex |
| Rust background policies | none (event-driven; caller supplies time) |
| Future MTProto session | dedicated Tokio runtime owned by Rust |

Never: SQL on main, network on main, per-message coroutine/thread, unbounded
collections holding history.

## Failure isolation

* Native library missing → `BridgeStatus.Unavailable`, UI still works.
* DB corrupt → quarantine + recreate once.
* Repository error → error state on the list, previous rows retained.
* Plugin crash → counted, auto-disable, Safe Mode on host request.
* Process death → state is in SQLite; UI rebuilds from Stage A.

Architecture decisions are recorded in [adr](adr).
