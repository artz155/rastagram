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
- [x] Python runtime: Chaquopy CPython, `on_event` dispatch, `ayu.log`/`ayu.kv_get`/`ayu.kv_set`, grant-gated storage, crash counting; verified on the host interpreter.
- [ ] Python host APIs for messages/UI, out-of-process isolation and a hard timeout (CPython currently shares the app process).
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
- [x] Folders: `messages.getDialogFilters` synced into SQLite, membership resolved per dialog, folder chip strip with unread badges; pinned dialog order comes from `messages.getPinnedDialogs`.
- [x] Archive: folder 1 is fetched through raw `messages.getDialogs` (grammers' iterator only covers folder 0), with titles, unread, mute and last-message previews.
- [x] Pins rendered as their own section above "All chats".
- [x] Media pipeline: on-demand JPEG thumbnails for photos/videos/stickers, inline bubbles, full-screen viewer, photo upload, round-video (video note) recording with Media3 square crop and MTProto upload.
- [x] Chat-list avatars: profile photos downloaded on demand into the cache, initials shown until (or instead of) a photo.
- [x] Bottom navigation `Чаты / Настройки / Профиль` with an account screen and logout.
- [x] Anti-recall: recalled messages stay in the local cache with their text (media metadata cleared), marked by a trash glyph instead of disappearing.
- [x] Edit history: edited messages keep previous versions in `message_edits`; the bubble shows an "изм." marker.
- [ ] Reaction, forwarding, message editing UI, swipe-to-reply, in-chat search.
- [ ] Media cache: disk quota and eviction; downloads currently grow `cacheDir` until Android reclaims it.
- [x] Folder paging: horizontal swipe between folder pages with the chip strip synced to the pager.
- [ ] Theme parity: chat list and conversation are Telegram-shaped; tablet/landscape layouts and keyboard insets still need work.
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

## P5 - Parity wave 4 (30 features, report at the end)

- [x] Share message text through the Android share sheet.
- [x] Select all in multi-select mode.
- [x] Save files/audio to Downloads, photos/videos to the gallery.
- [x] Media cache quota (256 MB, 512 MB, 1 GB, 2 GB, unlimited) with oldest-first eviction and a test.
- [x] Chat wallpaper picker (global: pattern/plain/sunset/forest/ocean/mono).
- [x] Custom accent colour (7 palettes applied to bubbles, links and controls).
- [ ] Forward without the original author.
- [ ] Contact cards: send, render, add to contacts.
- [ ] Live location.
- [x] Story viewers list (who watched and which reaction they left).
- [ ] Story replies.
- [x] Kick/ban group members.
- [x] Promote/demote admins.
- [x] Participant search.
- [x] Invite links (create/revoke/copy).
- [x] Edit group/channel title (description and photo still pending).
- [x] Slow mode.
- [x] Chat export to JSON.
- [x] Settings backup and restore.
- [ ] Download list (active and finished files).
- [ ] Auto-download rules (photos/videos/files per network).
- [x] Jump to date in a chat.
- [x] In-app camera capture (system camera → composer).
- [x] Emoji panel with categories (recents still pending).
- [ ] Sticker set browsing.
- [ ] Voice waveform from the server.
- [x] Reaction details (who reacted).
- [ ] Channel statistics.
- [x] Notification sound/vibration per chat.
- [ ] Archived-chat settings (archive on mute).

## P3 - Telegram parity backlog (agreed with the owner)

- [ ] Stories: upload/view, story ring on avatars, profile story list.
- [ ] Profiles: full user/channel profile, bio, username, shared media, actions.
- [ ] Calls: audio/video calls and group calls (separate stage; needs a native voice engine).
- [ ] Multi-account switch, per-account sessions, QR login.
- [ ] Themes/wallpapers, chat settings (mute, per-chat notifications), language.

## P4 - AyuGram feature parity

- [x] Ghost Mode read receipts, anti-recall, edit history.
- [x] Setting to disable anti-recall (Settings → AyuGram); a retention cap is still pending.
- [ ] Ghost extras: hide typing, hide online while the app is open, story view suppression, "mark read on open" toggle.
- [x] Message actions: copy text, edit own messages (with history), forward through a chat picker.
- [x] Reactions: aggregated counts/chosen state synced into SQLite, chips under bubbles, quick reaction picker; sending verified on the device.
- [x] Server-side translation through `messages.translateText` (no API keys), rendered under the original bubble.
- [x] Pinned-message bar, per-chat mute in the chat menu, scheduled send (1 hour / tomorrow) in the composer.
- [x] App lock: PBKDF2 PIN gate, auto-lock when the process goes to the background, PIN setup/disable in Settings.
- [x] Stories: rings above the chat list, full-screen photo/video viewer with auto-advance, per-story tap navigation, download cache, retry states, and read receipts suppressed by Ghost Mode (`hide_story_views`).
- [x] Story posting: "Your story" ring with photo/video pickers, cache copy, metadata probe for videos and `stories.sendStory` upload.
- [x] Story reactions: server-side `stories.sendReaction`, optimistic toggle with rollback and a reaction bar in the viewer.
- [x] Premium status from the user profile (badge on the Profile tab), recent-sticker picker with previews and sending, and a chat long-press menu (pin, mute, mark read, delete).
- [x] Basics batch: in-chat search with jump-to-message, pin/unpin messages, mute timers (1h/8h/2d/forever), video and file attachments, new chat by @username, chat info screen, light/dark/system appearance, global server search merged with local hits, profile name/bio editing.
- [x] Bot inline keyboards & callbacks, bot command autocomplete, `entities`-форматирование, автоудаление, блокировка, общие чаты, приватность, сеансы, «был(а) в сети», «Черновик:» в списке чатов.
- [x] Reply-клавиатуры ботов, «без звука», транскрипция голосовых, имена отправителей в группах, «переслано от», спойлер-медиа, индикатор набора, кнопка «к новым», экран заблокированных, переключение языка.
- [x] Фильтры поиска по медиа, общие медиа в профиле с переходом к сообщению, добавление/удаление контактов, очистка истории, отправка «когда онлайн», бейджи админов, жалоба на спам, скорость голосовых, «прочитать все», per-ABI сборка (`-Payu.abiSplits=true`), самообновление по JSON-манифесту.
- [ ] Custom emoji rendering in message text (`MessageEntity::CustomEmoji`) and sticker-set browsing.
- [x] Message menu extras: Repeat, Save to gallery (MediaStore), Delete for everyone vs Delete here.
- [x] Multi-select: long-press → Select, tap to add, action bar with forward/copy/delete.
- [x] Scheduled messages: Rust send_message with schedule_date, API surfaced through FFI/repository (composer menu pending).
- [x] Per-chat mute through ccount.updateNotifySettings and local cache (UI toggle pending).
- [x] Self profile (name, @username, phone) on the Profile tab.
- [x] Message details dialog (id, date, status, media).
- [ ] Copy link; edit history shows text revisions only (no media revisions).
- [x] Deleted-messages viewer (Settings → AyuGram) listing anti-recall rows with chat titles.
- [x] Voice message recording and upload (tap the mic, timer, cancel/send).
- [x] Round-video recorder: pinch-to-zoom on the preview and lens switching mid-recording (segments concatenated by Media3); verified on device with a two-segment round video.
- [ ] Inline voice/video playback with a seek bar; today a voice note opens through `Download`.
- [ ] Inline translator (external HTTP API, opt-in), message filters by type.
- [ ] MTProto proxy support, connection transport selection.
- [ ] Custom themes/fonts/chat wallpapers, app icon packs.
- [ ] Chat export (JSON/HTML) and settings backup.
