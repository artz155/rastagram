# TODO

Only current, actionable work. Completed items are removed rather than archived.

## P0 - Stage 0: TDLib engine spike

- [x] Build TDLib JSON interface for `arm64-v8a` (pinned commit, static OpenSSL) and package it only into the debug APK behind `-Payu.tdlibSpike=true`.
- [x] Debug spike screen: login, chat list, test send, live PSS and RTT.
- [ ] Measure on the device: APK delta, PSS in three states, send RTT, time to authorized session. Then decide TDLib migration vs staying on grammers.
- [ ] Replace OpenSSL 1.1.1w with 3.5 LTS before any release build.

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
- [x] exteraGram/AyuGram adapter (portable subset): `BasePlugin` lifecycle, settings persistence, `create_settings` parsing **and editable settings rows (switch/selector/text, persisted through `settings_apply`)**, hook/menu registration, `ui.settings` shims, bundled ping and server-status plugins; `.plugin` Python sources load (explicit SourceFileLoader), `android_utils` shim exists, and `on_send_message_hook` is executed for outgoing text (`run_send_hooks_map` → DEFAULT/MODIFY/CANCEL). `client_utils` and non-send hooks are still pending.
- [x] Plugin send-hook errors: failed hook errors are reported to the Rust registry (`lastFailure`/crash budget, crash count shown on the card) and shown as a transient chat notice while the message still sends; hooks are unregistered on disable/uninstall/safe mode (`SendHooksTest`, 4 tests).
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
- [x] Sender names come from the message itself, persist in SQLite (`sender_name`, schema 13) and survive offline opens.
- [x] The conversation scrolls to the message that was just sent.
- [x] AyuGram "Read until": long-press an incoming message → "Прочитать до этого сообщения"; sends `messages/channels.readHistory` up to that id even when Ghost hides ordinary reads, and records the decision in the audit log.
- [x] AyuGram backlog, batch 2: anti-recall retention window (7/30/90 days or unlimited) with pruning at startup and on change; deleted-messages viewer now has a search field over text and chat titles.
- [ ] AyuGram backlog, batch 2 (rest): preserve media with recalled messages, media revisions in edit history, deleted-viewer marker settings.
- [x] AyuForward without the original author for text and media: text is re-sent as new content; photos, videos/animations, documents, voice, audio and video notes are downloaded from the existing media cache and re-sent, with caption where the API allows. Albums, stickers and deleted messages are rejected explicitly.
- [x] Storage and cache screen: sizes for media, previews, stories and other cache directories plus the local DB, one-tap cache clearing (only inside `cacheDir`) and the current media quota. Ten JVM tests for the pure cache logic.
- [x] Own profile photo on the Profile tab and in the drawer header, taken from the cached Saved Messages avatar.
- [x] Chat-list appearance: folder tab modes (icons/titles/both), counter modes (all/unmuted/hidden), hide "All chats", hide archive row, block archive-unarchive swipe, hide the new-message FAB. Ten JVM policy tests.
- [x] Per-chat regex filters: `filters.in_chats` and `filters.chats` allowlist (200 ids), settings UI with editor; filters skip chats outside the allowlist. 16 filter tests.
- [x] Plugin hooks are unregistered when a plugin is disabled/uninstalled or safe mode turns on; hook errors are reported to the Rust crash counter.
- [x] Shared-media tabs in chat info: Media, Files, Voice, Links, Music (lazy loading, previews, open at message).
- [x] Per-chat notification settings: sound, vibration, text preview; global quiet hours with midnight wrap.
- [x] Link previews (web page cards) end-to-end with SQLite persistence.
- [x] Sticker disk cache with bounded parallel prefetch; deferred secondary requests when opening a chat; typing only in the foreground.
- [x] Anonymous admin author labels for posts made on behalf of the group.
- [x] Group permission summary (post/media/polls + admin/owner) in chat info.
- [x] Chat export to HTML with sharing.
- [x] Join requests (approve/decline) and admin log in chat info for channels/supergroups.
- [x] Custom application font (SAF import, signature/size validation, private copy, revert).
- [x] Chat folders management (create/edit/delete, include/exclude with search).
- [x] MessagingStyle notifications with group summary, Reply and Mark-as-read actions.
- [x] Server-side archive move for the archive settings (editPeerFolders).
- [x] Edit history shows media revisions (schema 17).
- [x] Cache housekeeping at launch: media quota, 128 MB thumbnail budget, temp/export cleanup.
- [x] Ghost "read after send" toggle and delete-history-until-message action.
- [x] Story replies (InputReplyToStory), profile shared media/actions, emoji recents, quick transitions, hide keyboard on scroll.
- [x] Configurable double-tap and swipe actions (backup-aware).
- [x] Multi-account slots (up to 5, isolated session/DB/key, drawer switcher, per-slot notification baseline).
- [x] Configurable chat-list swipe actions with RTL mirroring.
- [x] Sticker set management UI (reorder, uninstall, optimistic rollback).
- [x] Settings search, mark-as-unread, media viewer gestures, unsupported-media labels.
- [x] Bot button UX: modal callback alerts, allowed-scheme links, one in-flight tap per button, request-location/poll buttons wired.
- [x] Voice seek + playback speed, wallpaper blur/dim, sticker preview/install, auto-download rules, jump-to-date, contacts import/delete.
- [x] Edit own profile (name, bio, username).
- [x] Chat list multi-select for bulk delete/archive; real chat deletion (revoked history / leave).
- [x] Server draft sync (debounced save, draft restore, chat-list previews).
- [x] Settings backup covers all portable keys; secrets and session data excluded.
- [x] Story posting from the profile (upload + privacy).
- [x] QR login.
- [x] Search filters (media type, sender, period, direction).
- [x] Photo upload: own avatar and group/channel photo.
- [x] Markdown formatting in the composer (toolbar + entities).
- [x] Lint green across modules; location permission flow fixed.
- [x] Drawer parallax motion and message menu extras (copy text/link, select text, save cached media).
- [x] Configurable quick-reaction palette; forwarded-from names resolved from peer tables.
- [ ] AyuGram backlog, batch 4: extera appearance options (F21–F27), local premium cosmetics (F16), typed settings registry (F20).
- [ ] Resolve the "Forwarded from" name from `forward_from_id` when the server omits it.
- [ ] Own profile photo on the Profile tab and in the drawer header.
- [x] Channel posting rights: read-only channels hide the composer for subscribers; owner/admins with `post_messages` keep writing.
- [x] Telegram `.attheme` import: parser, private copy, app-wide palette, embedded wallpaper, disable restores the previous theme. On-device SAF import not verified.
- [x] Media cache: disk quota and eviction (quota + 128 MB thumbnail budget + temp cleanup at launch).
- [x] Folder paging: horizontal swipe between folder pages with the chip strip synced to the pager.
- [x] AyuGram-inspired shell: black/red dark palette with switchable accents, pixel-glyph icons, floating pill bottom navigation, centered profile header with photo/edit/settings action pills and phone/bio/username rows. Profile music/gifts tabs remain backend-gated; see `docs/AYUGRAM_DESIGN.md`.
- [ ] Theme parity: chat list and conversation are Telegram-shaped; tablet/landscape layouts and keyboard insets still need work.
- [x] Local music player: profile music card, full player screen, import audio via SAF, play/pause, previous/next, seek, persistent playlists; server `saved_music` profile sync is still pending.
- [ ] Sync Telegram `saved_music` profile tracks (metadata + download + `account.saveMusic`) into the local player.
- [ ] PIN attempt throttling and a live settings reload after backup restore.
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
- [x] Sticker set browsing.
- [x] Voice waveform from the server.
- [x] Reaction details (who reacted).
- [x] Channel statistics.
- [x] Notification sound/vibration per chat.
- [x] Archived-chat settings (server-side archive on mute, unarchive on unmute).

## P3 - Telegram parity backlog (agreed with the owner)

- [x] Stories: viewing with rings/profile list; replies.
- [x] Profiles: full user/channel profile, bio, username, shared media, actions.
- [ ] Calls: audio/video calls and group calls (separate stage; needs a native voice engine).
- [x] Multi-account switch, per-account sessions (QR login not yet).
- [x] Import Android Telegram `.attheme` files (colours, embedded wallpaper, unsupported-key report, disable restores previous theme).
- [ ] Appearance parity beyond the import: custom fonts and icon packs. See [design audit](docs/DESIGN_SETTINGS_AUDIT.md).
- [ ] Expand per-chat notification settings beyond the existing mute controls.

## P4 - AyuGram feature parity

- [x] Ghost Mode read receipts, anti-recall, edit history.
- [x] Setting to disable anti-recall (Settings → AyuGram); a retention cap is still pending.
- [ ] Ghost extras: hide typing, hide online while the app is open, story view suppression, "mark read on open" toggle.
- [x] Message actions: copy text, edit own messages (with history), forward through a chat picker.
- [x] Reactions: aggregated counts/chosen state synced into SQLite, chips under bubbles, quick reaction picker; sending verified on the device.
- [x] Server-side translation through `messages.translateText` (no API keys), rendered under the original bubble.
- [x] Offline translation with pre-downloaded ML Kit models (no Premium, no network after the download), target-language picker, server/offline/auto modes, optional auto-translation of incoming messages.
- [x] Invite-link management for groups/channels: list, create with lifetime/usage limit, copy, revoke, delete.
- [x] Recent-stickers row in the sticker panel with dedup, cache pruning and long-press removal.
- [x] Custom emoji in message text: document ids from TL, static thumbnails cached on disk, inline rendering with a plain-emoji fallback.
- [x] Scroll smoothness: 120 Hz display mode request, item-scoped avatar state, memoized timestamps/initials, no drawer layer while closed, distinct list state; repeatable frame-time harness.
- [x] Download manager: session-wide registry of active/finished/failed media downloads, Settings → Data → Downloads screen, open-source-message and clear actions.
- [x] Channel and supergroup statistics: broadcast/megagroup reports, metric cards, recent posts, top posters/admins/inviters, admin-only entry from Chat Info.
- [x] Contact cards: share a local contact from the composer and add a received card to the address book.
- [x] Sticker-set browsing by link (`t.me/addstickers/...`, `tg://addstickers?set=...`).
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
- [ ] MTProto proxy support, connection transport selection.
- [ ] Custom fonts and app icon packs; imported `.attheme` colours and wallpaper are done.
- [ ] Chat export (JSON/HTML) and settings backup.
