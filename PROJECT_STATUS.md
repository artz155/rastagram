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
  * SQLite schema v6 with WAL, keyset pagination, denormalised dialog rows,
    dialog folders, server pin order, media metadata, anti-recall flags and edit
    history, settings, plugin KV, additive migrations, corruption checks;
  * UniFFI facade (`AyuCore`) exposing chats/messages/Ghost/lifecycle/stats.
  * 120 tests pass; clippy `-D warnings` clean.
* **Android**
  * modules `:app`, `:core:ui`, `:core:data`, `:feature:chats`,
    `:feature:recorder`, `:benchmark`;
  * Telegram-style Compose chat list: compact bar with inline search, folder
    chip strip, pinned section, archive (folder 1), downloaded profile photos
    with initials fallback, unread pills, muted markers, skeleton/empty/error
    states; local message search with jump-to-chat;
  * bottom navigation `Чаты / Настройки / Профиль` with an account screen and
    logout;
  * conversation screen with day separators, media bubbles (photo, video,
    round video, sticker, voice, audio, document), reaction chips, on-demand thumbnails,
    full-screen photo viewer with zoom, in-app video/round-video player, inline voice playback, attachment picker for photo upload,
    voice recording with a timer, round-video recorder, anti-recall placeholders
    and "edited" markers, per-chat drafts, reply/delete actions and a foreground
    poller;
  * foreground sync service posts per-chat notifications for missed messages
    while the UI is not visible, skips muted dialogs, and stops on logout;
  * generated UniFFI bindings committed; JNA dependency packaged;
  * 12 JVM tests pass, including 4 real FFI round-trips against `ayu_ffi.dll`.
* **APK**: `:app:assembleDebug` succeeds; `libayu_ffi.so` (arm64-v8a) is packaged.
* **WASM runtime** (`ayu-wasm`): wasmi sandbox with fuel, memory and I/O caps,
  JSON event ABI, and permission-gated `ayu.kv_get`/`kv_set`/`log` host imports;
  10 tests cover pure transforms, traps, fuel, limits and denied host calls.
* **Telegram MTProto vertical slice** (`ayu-mtproto`, grammers 0.12):
  * one Tokio runtime per session, file-backed session storage (avoids the
    second bundled SQLite that collides with rusqlite);
  * phone → code → 2FA login FSM, dialog + last-message sync, pinned order and
    dialog folders from the server, history fetch, text send, replies and
    deletion, a live update stream (new/edit/delete, catch-up), photo/video/
    sticker metadata with JPEG thumbnails, photo and round-video upload, and
    Ghost-aware server read receipts through one UniFFI surface; the chat
    composer shows optimistic Sending/Failed rows;
  * round video notes recorded with CameraX and cropped to a 512×512 square by
    Media3 Transformer before upload;
  * Compose login gate with phone/code/2FA, resend, flood-wait cooldown and a
    privacy notice; API id/hash encrypted with an Android Keystore AES-GCM
    key; the MTProto session file is encrypted with a Keystore-wrapped
    AES-256-GCM data key and lives in app-private `filesDir`.
  * Verified by host compilation, FSM/folder tests and APK build. **No live
    account login has been completed yet**: api_id/api_hash are embedded at
    build time from a gitignored Gradle property, but the login code requires a
    real phone; the app was installed on an Android 16 device and starts.
* **Plugin engine foundation**: `.ayup`/`.elyx`/`.py` inspection with
  ZIP/path/size limits, Elyx refmap/metainfo import, manifest validation, 12
  permissions with risk levels, persisted registry with grants, dependency
  checks, crash auto-disable and Safe Mode; Compose installer with SAF file
  picking, permission review, enable/disable, grant/revoke, uninstall and a WASM
  test-event runner; static exteraGram metadata parsing; Ed25519 signatures over
  archive entries with a signer trust store and unsigned/invalid warnings.
* **Parity inventory**: `docs/AYUGRAM_PARITY.md` maps 43 AyuGram/exteraGram features (source paths, behaviour, our status, plan, effort) from `AyuGram/AyuGram4A`, `exteraSquad/exteraGram` and `AyuGram/AyuGramDocs`.
* **Feature matrix**: `docs/FEATURE_MATRIX.md` tracks every standard Telegram surface (accounts, chats, messages, media, stories, profiles, safety, appearance, calls, plugins) with an honest status.
* **QR login and test rig**: `auth.exportLoginToken` polling with DC migration and 2FA, a terminal client (`ayu-qr`) that renders the code and saves the session, and an in-app scan panel. `scripts/emulator.ps1` boots the headless AVD, installs builds, dumps the UI and collects logcat, so the app is testable without a phone (`docs/TESTING.md`).
* **Swipe to reply**: dragging a message to the right arms a reply (threshold 56 dp, only the horizontal axis is consumed so list scrolling and taps still work); verified on the emulator with the real account.
* **Debug-build crash fixed**: the 255-argument `UiStrings` constructor overflowed the dex `invoke-direct/range` argument counter, so `VerifyError` killed every debug build on first composition; the table is now map-backed with per-key getters and both variants run.
* **Audit**: `docs/AUDIT.md` maps the full requested checklist to implemented / partial / missing with reasons.
* **Python runtime** (Chaquopy CPython 3.8): `on_event` dispatch with a minimal `ayu` module (`log`, `kv_get`, `kv_set`), storage grant enforced inside the host, exceptions returned as JSON and counted as crashes; `plugins/examples/hello.py` and `docs/PLUGINS.md`. Verified against the host interpreter; on-device run pending.
* **Chat feature wave**: server-side translation (`messages.translateText`), per-chat mute (`account.updateNotifySettings`), scheduled send (composer menu), pinned-message bar, self profile (name/@username/phone), horizontal folder paging, and motion polish (screen transitions, list item animations, bubble appear, reaction chips) shared through `AyuMotion`.
* **Telegram basics batch**: in-chat search (`messages.search`) with jump/pin, PIN bar and pin/unpin actions; mute timers via `account.updateNotifySettings`; file and video attachments with metadata; new chat by username (`contacts.resolveUsername`); chat info screen; appearance mode (system/light/dark); global search (`messages.searchGlobal`) merged with local results; profile name/about editing (`account.updateProfile`).
* **Stickers & premium**: `messages.getRecentStickers` with cached documents, static previews, `sendMedia` document sending, a grid picker in the composer; self-profile `premium` flag shown on the Profile tab. Chat long-press menu: pin, mute (server), mark read, delete.
* **Messaging breadth**: polls (create/display/vote), location messages, photo albums (`sendMultiMedia`, grouped grids), scheduled-message list/cancel, inline notification reply, chat-row swipe actions with a Settings toggle, biometric app-lock unlock, broadcast-channel creation and a four-step text size setting.
* **App lock**: 4-8 digit PIN hashed with PBKDF2-HMAC-SHA256 (120k iterations, random salt), auto-locked via `ProcessLifecycleOwner`, setup/disable in Settings, full-screen keypad gate.
* **Stories**: `stories.getAllStories`/`getStoriesById`/`readStories` in Rust; chat-list story rings, full-screen photo and video viewer (ExoPlayer, 5 s photo advance, per-story progress, tap navigation, caption), on-disk media cache, loading/error/retry states, and read receipts gated by Ghost Mode `hide_story_views` with an explicit "view not sent" indicator. Posting: "Your story" ring with photo/video pickers, cache copy, MediaMetadataRetriever probe and `stories.sendStory`. Viewer reactions (`stories.sendReaction`) with optimistic toggle and rollback; author names come from the stories response when the chat cache has no row.
* **Licensing**: exteraGram and AyuGram4A are GPL-3.0, compatible with this project's GPL-3.0-or-later; their plugin formats are reused, their Java-bound runtime is not portable (documented in `docs/PLUGINS.md`).
* **Docs & CI**: architecture, tech stack, performance plan, exteraGram
  compatibility, security, roadmap, ADRs, GitHub Actions.

## Live verification (Android 16, Redmi 24030PN60G)

* Login with the embedded api_id/api_hash, the phone code and session restore
  after a reinstall all work; 60 dialogs, 3 dialog folders, pins and the archive
  sync into SQLite.
* Real chats render: text, day separators, photo/audio/document bubbles with
  thumbnails, unread pills, muted markers, folder chips and bottom navigation.
* Still unverified on device: 2FA password path, photo/video-note and voice
  uploads, media download/open, notifications from live messages, camera and
  microphone permissions.

## Remaining failures / risks

* Python plugin execution, WASM messages/UI host APIs and calls are not
  implemented; stories and multi-account are not started.
* Anti-recall currently has no off switch and no cache cap.
* On-device JNA loading works, but the app has only been run on one OEM build.

## Next step (single most important)

Finish the media layer: inline playback for voice/video with a disk quota, then
swipe-to-reply and multi-select. Stories/profiles, calls and multi-account are
separate stages.

See [TODO.md](TODO.md) for the concrete backlog.
