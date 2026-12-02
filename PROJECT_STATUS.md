# Project status

Last updated: 2026-12-02

## Current increment: 0.1.15 stability audit (independent QA re-check)

* Re-checked every report point on `ayutest` with the owner's authorized
  account. Fixed: media-only dialog previews ("Фото", "Документ", "Голосовое
  сообщение", … instead of "Нет сообщений"), the leftover cloud draft that
  restored already-sent text after a restart, stale dialog previews after
  deleting the newest message, Saved Messages messages stored as incoming
  (`out=false` from Telegram) which hid Edit and showed "Прочитать до этого
  сообщения", the clipped message-action dialog, and the folder-pager race that
  could filter the list while highlighting "Все".
* Migration 20 backfills the self chat (`outgoing=1`, unread=0).
* Verified on the emulator: send/edit/delete in Saved Messages, voice (9 s),
  video note (3.75 s → 512×512 H.264/AAC, 104 KB, ≈4 s post-processing), profile
  music with MediaSession PLAYING, theme switch, diagnostics (schema 20, dialog
  sync COMPLETE), global chat/message search, cold start 755–802 ms, warm
  141–183 ms, PSS 76,650 KiB, 27/86 janky frames.
* Open: animated stickers in message bubbles still show a placeholder; the
  sticker panel takes ≈6 s to paint and falls back to emoji glyphs. Camera
  pipeline defects and the single-pass redesign are documented in
  `docs/CAMERA_ARCHITECTURE.md`; implementation is the next stage.
* Evidence: `docs/QA_REGRESSION.md`, `docs/PERFORMANCE.md`.

## Current increment: dialog previews, drafts and delete recompute

* The chat list no longer says "Нет сообщений" for a media-only last message:
  `ChatSummary` carries the last message's media kind, resolved from the cached
  message row by the dialog query (no schema change), and the row localises it
  as Фото/Видео/Стикер/… Text previews still win, and saving a page whose top
  message was omitted no longer wipes the cached preview and timestamp.
* A successful send now clears the cloud draft explicitly. Telegram keeps the
  last `messages.saveDraft` body and a debounced save can land during the send,
  which made the next launch show "Черновик: <sent text>" and restore the sent
  text into the composer. The local draft is cleared only after delivery, so a
  failed send still survives a restart.
* Deleting the newest message recomputes the dialog preview instead of leaving
  the deleted text on the chat-list row.
* Saved Messages is titled "Избранное" instead of the account's own name, and
  its messages are stored as outgoing. Telegram returns `out = false` in the
  self chat, so Edit was hidden and "read until" was offered to the author;
  migration 20 repairs cached rows and zeroes the self chat's unread counter.

## Current increment: AyuGram visual language pass

* The main surfaces now follow the reference AyuGram look: the accent marks the
  drawer, search, overflow and back icons; the folder strip is one segmented
  container instead of loose pills; the new-message action is a compact red
  square; and chat rows sit on a seamless surface without per-row dividers.
* The composer was decluttered to match AyuGram: silent sending and the camera
  moved into the attachment menu (video notes stay there too), leaving attach,
  a wider input, emoji, schedule and send/mic on the main row.
* Settings icon tiles are soft accent-tinted squares with coloured glyphs
  instead of saturated red/green blocks. Section captions in the chat list lost
  the grey band and became quiet labels above the rows.
* The drawer header no longer uses a pink account block: it is a flat surface
  with a larger avatar, name and subtitle, and menu rows use accent icons on a
  transparent background. Selection moved from a permanent top-bar icon into
  the overflow menu.
* The own profile shows the online state under the name, keeps the reference's
  plain information rows, and tints the music card with the accent instead of a
  neutral surface. Other users have a full-bleed cover hero: photo behind a
  bottom gradient, name/status/premium overlay, floating back button and the
  message/mute/block/share actions directly below.

## Current increment: chat composer, scroll, avatars and sticker fallback

* The composer now clears locally on send, so a slow state round-trip cannot
  leave the previous text in the field. Its minimum height grew from 48 to
  56 dp and it accepts six lines before scrolling.
* The chat list remembers the first visible row and pixel offset per
  archive/main list and folder. Opening a conversation deep in the list and
  coming back restores the exact position instead of jumping to the top.
* Tapping a profile photo opens a full-screen viewer, for both the own profile
  and other users; the camera badge remains the separate "change photo"
  action. The other-user avatar now shows a progress indicator while loading,
  and a truncated cache file is deleted instead of permanently falling back to
  initials.
* When the account has no recent stickers, the sticker panel loads the first
  installed regular set as a fallback grid. Installed sets are now browsable via
  a chip row in the panel; each preview is cached per set, documents are cached
  in Rust, and tapping a sticker sends it without another server lookup.

## Current increment: resilient media downloads

* Documents and audio can be cancelled from the message menu while a transfer is
  running; the bubble shows a spinner, and the Downloads list records `Cancelled`
  instead of leaving a stale `Downloading` row after the chat closes.
* Failed or cancelled rows in Settings → Data → Downloads now have **Retry**:
  it queues a one-shot intent, opens the source chat and restarts the exact
  message once its page is loaded. Messages outside the first page keep the
  intent until they are loaded.
* `download_media` in Rust now refreshes a stale `file_reference` by fetching the
  source message again and retries the transfer exactly once; unrelated errors
  surface immediately. The retry helper is unit-tested, along with queue
  cancellation and the one-shot retry queue.

## Current increment: animated media, music writes and adaptive sync

* A shared animated-media engine renders TGS through Lottie and opaque WebM
  through a bounded ExoPlayer pool (3 decoders, 24 MB composition budget,
  visible-first scheduling, pause for invisible/background/power-save). Static
  WebP/JPEG thumbs remain the fallback; WebM alpha is honestly unsupported.
* Custom emoji, sticker recents and the sticker panel use the engine; the emoji
  picker component has categories/search, while draft insertion and full
  animated file downloads are the next slice.
* Telegram profile music is writable: save/remove/reorder via `account.saveMusic`,
  saved-music privacy presets and one-shot `file_reference` refresh. A Media3
  `MediaSessionService` adapts the existing app-wide player for notification,
  lockscreen and media buttons without a second decoder.
* User profile galleries gained video avatars; channels/groups still expose only
  the current photo in Telegram's layer, so their history remains unsupported.
* Read/message callbacks now feed a 256-entry drop-oldest signal buffer with
  burst tests; the foreground reconcile stays at 60 s when quiet and at most
  180 s while events flow.
* Chats: one in-flight page refresh plus one trailing pass, 15 s fallback instead
  of 2 s polling, O(N) reply previews and cached avatar probing.
* Custom emoji and stickers now download their full TGS/WebM assets (JPEG/WebP
  preview remains the fallback), so the engine can animate real content rather
  than only pre-cached files. The sticker panel has an emoji tab with categories,
  search and draft insertion; full custom-emoji entities still fall back to the
  plain emoji.
* PIN attempts are persisted and throttled (5 → 30 s, 10 → 5 min) with a
  wall-clock high-water mark for restarts; SAF imports stream through hard byte
  caps and late responses are generation-checked.
* Release folder policy: `<version> uni.apk`, `<version> arm.apk`,
  `<version> x86.apk`; duplicate build IDs are removed by
  `scripts/organize-releases.ps1`.
* 0.1.7 verification: Rust 336, JVM core 81 / app 322 / chats 666,
  instrumentation **93/93**, lint 0; universal/arm/x86 signed with the same key
  and contain only their declared native ABIs. Update install over 0.1.6 kept
  `firstInstallTime`/app data; a logged-in session could not be tested because
  the emulator has no authenticated account.
* SYNC-03: the server dialog list is now cursor-paged instead of one 200-row
  request. Folder 0 uses a grammers `DialogIter` cursor, archive uses raw
  `messages.getDialogs` keyset offsets, and each page is committed to SQLite in
  one transaction. The UI shows cached rows immediately, pages in the
  background, keeps `endReached` closed while sync is incomplete, searches the
  whole local cache and reports server/local counts, pages, state and last
  error in Settings diagnostics. Coverage spans 0–10000 dialogs (including
  5000), mid-sync failures, resume, restart, duplicates, concurrent sync guards
  and a 1000-row instrumentation scroll to the oldest chat. A real 1000-dialog
  account/device run is still required.
* 0.1.14 adds the full-bleed cover header for other users (photo, gradient,
  name/status overlay, floating back, actions below). Verification: Rust 349,
  JVM core 91 / app 322 / chats 670, instrumentation **95/95**, lint 0, release
  smoke 1390 ms. Published:
  `https://github.com/artz155/rastagram/releases/tag/v0.1.14` (versionCode 15).
* 0.1.13 is the AyuGram visual-language pass (red top-bar accents, segmented
  folder strip, seamless rows, red square FAB, decluttered composer, flat
  drawer header, soft settings tiles). Rust 349 / JVM core 91 / app 322 /
  670 chats, instrumentation **95/95**, lint 0, release smoke 802 ms. Published:
  `https://github.com/artz155/rastagram/releases/tag/v0.1.13` (versionCode 14).
* 0.1.12 adds installed-set tabs to the sticker panel; verification: Rust 349,
  JVM core 91 / app 322 / chats 670, instrumentation **95/95**, lint 0, release
  smoke 733 ms. Published:
  `https://github.com/artz155/rastagram/releases/tag/v0.1.12` (versionCode 13).
* 0.1.11 verification: Rust 349, JVM core 91 / app 322 / chats 670,
  instrumentation **95/95**, lint 0 in app/feature/core-ui/core-data.
  The complete signed triple is in the release folder (versionCode 12).
* 0.1.11 is published as a GitHub Release:
  `https://github.com/artz155/rastagram/releases/tag/v0.1.11`; all three APKs
  were re-downloaded and their SHA-256 verified by the publisher.
* 0.1.10 adds local keyset pagination on top of the server cursor
  (`last_message_ts`, `last_message_id`, id, non-pinned tail), so a new chat
  above the viewport cannot shift the offset or skip the oldest row. Release
  folder has the complete `0.1.10 uni/arm/x86` triple (versionCode 11).
  `0.1.9` remains as the previous complete triple. Debug-channel update:
  `Desktop\AyuRust-debug-update\0.1.10 debug-update.apk`.
* 0.1.10 is published as a GitHub Release:
  `https://github.com/artz155/rastagram/releases/tag/v0.1.10`. The publisher
  tags `v<version>`, generates a changelog from the previous tag, uploads
  ASCII-named assets, verifies each downloaded SHA-256 and prints the direct
  asset URLs. `build-release.ps1` now publishes automatically after the third
  ABI is present.
* 0.1.8 is the update-compatible build: same `com.ayurust.app` package and
  cert, versionCode 9. A separate `Desktop\AyuRust-debug-update\0.1.8
  debug-update.apk` (`com.ayurust.app.debug`, same cert, code 9) updates an
  older debug install in place; verified on the emulator with `firstInstallTime`
  unchanged. Debug and release packages have separate Android data directories,
  so a release APK can never inherit a debug build's session.

## Current increment: profile galleries, server music and event-driven reads

* User avatar history now fetches `photos.getUserPhotos` in Rust, downloads the
  largest downloadable thumbnail per photo into a per-user cache and renders a
  paged Compose gallery (channels/groups and video avatars remain).
* Read-only Telegram profile music uses `users.getSavedMusic`, shows track
  metadata in own/other profiles and plays downloaded files through the existing
  `MusicPlayerController`; save/remove/reorder remain.
* Installed sticker sets now have a local metadata mirror for instant/offline
  first paint in the set manager.
* Read-history updates are delivered through a UniFFI callback into a Kotlin
  `SharedFlow` after the SQLite commit; the open chat no longer polls a sequence.
* Chat opening is now driven by `ChatOpenSequencer` with tests for slow network,
  offline, rapid switching and cancellation.
* Build metadata (`buildId`, Git SHA, timestamp) is embedded in
  `assets/build-info.properties`; the release script supports universal and
  ARM64-only APKs with unique names.

## Current increment: read receipts and cache-first history

* Rust now maps `updateReadHistoryInbox/Outbox`,
  `updateReadChannelInbox/Outbox` and `updateDialogUnreadMark` into a
  `RemoteUpdate::ReadHistory` event. The FFI applies it to SQLite: outgoing
  messages up to the peer's receipt become read, inbox/channel counters use the
  server's authoritative `still_unread_count`, and a cleared unread mark no
  longer wipes a real backlog.
* A per-chat read-event counter is exposed through UniFFI and delivered as a
  Kotlin `SharedFlow` callback after the SQLite commit. The open chat repaints
  only its status fields; the dialog list refreshes once per applied batch.
* Opening a chat now paints the cached page first and fetches the server page in
  the background. Read receipts no longer block history, and a failed fetch
  leaves the cache visible instead of marking the history exhausted.
* Recent sticker metadata is mirrored locally (`StickerListCache`), so the
  picker paints known stickers before the server list arrives and while offline.
* Release `0.1.2` (versionCode 3) is built and signed with the local test key;
  the release script copies it as `AyuRust-0.1.2-release.apk`.

Last updated: 2026-11-30

## Current increment: storage hot paths

* Prepared-statement cache (capacity 64) covers write paths; keyset pagination
  uses an explicit bound instead of `? IS NULL OR`, folder counts are one pass,
  and migration v19 adds `(chat_id, sent_at DESC, id DESC)` plus a partial
  deleted index.
* Bench (500 chats / 10k messages): seed 179→75 ms, 1000 inserts 17.3→8.6 ms;
  deep message pages, jump-to-date and deleted-screen improved substantially.
  Schema migration v18→v19 was verified on the emulator DB (user_version 19,
  both indexes present).

## Current increment: local music player

* The profile has a music card that opens a full player: SAF audio import with
  persisted URI permission, title/artist/duration metadata, play/pause,
  previous/next, seek and a shared app-wide queue.
* Playlists are stored locally (SharedPreferences JSON); create a playlist,
  filter the track list by playlist, and add tracks from the track row. Pure
  queue/playlist rules have 7 JVM tests.
* This is local playback only: Telegram's `saved_music` profile field and
  server-side profile music are not synced yet; the UI says so explicitly.

## Current increment: AyuGram-inspired shell

* Dark mode now uses a pure black canvas with the red accent as the default for
  new installs; light mode and all existing accent presets (blue, red, green,
  purple, orange, pink, teal) still switch through Appearance.
* The Material navigation bar is replaced by a floating rounded pill with 7×7
  pixel glyphs; the selected tab gets an accent-tinted capsule, matching the
  reference screenshots.
* The Profile tab has a centered header, photo/edit/settings action pills and
  compact phone/bio/username rows; the edit dialog and photo picker are the
  existing implementations. A debug-only harness renders this signed-out.

## Current increment: plugin send-hook error visibility

* When a Python send hook fails, the repository already reports the plugin id and
  exception type to the Rust crash budget; the chat now also shows a transient
  notice with the first failure, while the message still sends. The plugin card
  receives the same failure through `lastFailure` and shows the consecutive
  crash count.
* `SendHooksTest` now covers the registry report path (4 tests), alongside the
  existing unregister-on-disable test. No message text is logged or included in
  the error string.

## Current increment: beta readiness

* Storage migrations pass 46/46, including the v17 → v18 waveform column; the
  settings backup/restore suite remains 18/18 on the emulator.
* A per-ABI release build now has an arm64-v8a APK (53.4 MB) containing only
  `lib/arm64-v8a/`; `libayu_ffi.so` is ELF64 AArch64 and `apksigner` verifies
  v2/v3. A universal build was smoke-tested on the x86_64 emulator.
* CI runs all three JVM suites and lint for app/chats/core-ui before building
  the debug APK with Rust. Beta checklist and owner-only signing/publishing
  gates are documented in `docs/BETA_READINESS.md`.

## Current increment: editable plugin settings

* `create_settings()` rows with a `key` are now editable in the plugin card:
  switches toggle inline, selectors open their option list, text and number
  rows open a dialog. Values come back typed, so a plugin still receives a
  `bool` or `int` after the UI sent a string.
* Saves go through a `settings_apply` host event, persist in the host-owned
  plugin settings file (independent of the `storage` grant, which still gates
  only `ayu.kv_*`) and fire `on_settings_reload()`. The refreshed rows are
  returned in the same response, so the card updates without a second run.
* `scripts/test_plugin_settings.py` exercises the real `ayu_host.run` path with
  a fixture plugin: keys/values/options, type coercion, persistence without the
  grant, unknown keys and malformed payloads.

## Current increment: real voice waveforms

* Voice notes now draw the amplitude envelope published by Telegram instead of a
  pattern derived from the media id. The native core reads
  `DocumentAttributeAudio.waveform` (5-bit samples, capped at 4096 bytes) into
  `MediaRef.waveform`, the SQLite cache gained a `media_waveform` column
  (migration 17 → 18) and redelivered messages backfill it without overwriting
  stored samples.
* The bubble folds the samples into 24 bars with a pure, JVM-tested
  `WaveformLogic`; bars behind the playback cursor use the accent colour. Older
  cached notes and audio files without a waveform keep the previous synthetic
  fallback.

## Current increment: sticker sets by link

* The sticker-set manager can open a set from `t.me/addstickers/<name>`,
  `tg://addstickers?set=<name>` or a bare name. A strict parser normalizes the
  link (lowercase, 1–64 letters/digits/underscore) and the native core calls
  `messages.getStickerSet` with `InputStickerSetShortName`, returning the same
  preview grid and install button as installed sets.
* Invalid links are rejected locally with an inline error; unknown sets keep the
  dialog open instead of navigating to an empty screen.

## Current increment: contact cards

* The composer's attachment menu can share a contact card: a searchable list of
  local contacts (contacts without a phone stay visible but disabled) is sent
  through `messages.sendMedia` as `InputMediaContact`. Rust normalizes the phone
  (spaces/dashes/parentheses, leading `+`, 3–20 digits) and requires a name.
* Received contact cards gained an "Add to contacts" action next to "Message";
  known users go through `contacts.addContact`, phone-only cards through
  `contacts.importContacts`. Everything is wired to the existing contact store,
  so imported cards appear in the Contacts screen immediately.

## Current increment: channel and supergroup statistics

* Admins of channels/supergroups get a "Statistics" row in Chat Info. The
  native core picks `stats.getBroadcastStats` or `stats.getMegagroupStats`,
  resolves top-account names from the report's user table and maps the period,
  followers/members, per-post views/shares/reactions, notification percentage
  and recent-post counters through FFI.
* The new screen renders metric cards, the reporting period, recent posts
  (tap opens the post) and top posters/admins/inviters; non-admins get the
  server error with a retry action. Formatting (K/M/B counts, signed growth,
  Russian month abbreviations) is pure JVM-tested logic.

## Current increment: download manager

* Media downloads requested from chats are mirrored into a process-wide
  `DownloadRegistry` (active / finished / failed, newest first, capped at 200).
  Settings → Data → Downloads lists them, opens the source message, removes
  entries and clears finished ones without touching the downloaded files.
* The chat ViewModel marks the registry on start, success (path and byte size)
  and failure, so a download survives closing its conversation. Ordering and
  merge rules live in a pure `DownloadList` with JVM tests; a debug harness and
  instrumented test drive the real screen.

## Current increment: scroll smoothness and high refresh rate

* `MainActivity` selects the fastest supported display mode up to 120 Hz
  (`preferredDisplayModeId`), so Compose is not pinned to a 60 Hz mode on
  90/120 Hz panels.
* The chat list no longer allocates a `graphicsLayer` while the drawer is
  closed; the parallax layer exists only while it actually moves.
* Avatars are passed as a `State<Map>` and read inside each row, so a finished
  avatar download recomposes one row instead of the whole list; the app root
  collects only the self avatar for the drawer.
* Dialog timestamps and avatar initials/gradients are memoized, and identical
  `ChatListState` emissions are dropped with `distinctUntilChanged`.
* A debug-only 150-dialog harness and a benchmark-variant copy make frame-time
  measurements repeatable (`dumpsys gfxinfo`). On the software-rendered
  emulator 61% of samples are `goldfish_pipe`/kernel, so device numbers are
  required; the app code itself is below 2% of the profile.

## Current increment: custom emoji rendering

* `MessageEntity` keeps the Telegram document id for `customEmoji` (serde
  default, so old cached JSON stays readable). The native core resolves the
  documents with `messages.getCustomEmojiDocuments`, prefers a static JPEG
  thumbnail and caches it as `custom_emoji/<id>.jpg`; animated `.tgs`/`.webm`
  without a thumb keep the plain emoji character.
* Chat bubbles turn cached emoji into Compose inline content (`InlineTextContent`
  + Coil), preserving bold/italic/link spans around them. The chat view model
  fetches at most 80 missing documents per page, prunes deleted files and skips
  non-image MIME types.
* A debug harness renders a magenta custom-emoji PNG through the real
  `ChatScreen` and an instrumented test asserts the pixels, so the inline path
  is verified without a Telegram account.

## Current increment: offline translation, invites and recent stickers

* Message translation now has an on-device path: ML Kit Translate models are
  downloaded explicitly in Settings → Chats → Translation, the target language
  and the "offline first / server fallback / server only" mode are configurable,
  and long texts are chunked. Offline translations show a `EN → RU · offline`
  hint under the bubble. Incoming-message auto-translation is opt-in and capped
  per page. The `translation` prefs group is part of the settings backup.
  Model downloads come from Google's ML Kit service (the models then run fully
  offline); on a device where the download is unavailable, AUTO falls back to
  the Telegram server and OFFLINE reports the missing model.
* Groups and channels expose invite-link management in Chat Info: list active
  and revoked links, create one with a title, lifetime and usage cap, copy,
  revoke and delete. `FfiInviteLink` and the four MTProto calls are covered by
  Rust tests; UI option mapping is covered by JVM tests.
* The sticker panel shows a "Recent" row (last 20 stickers, deduplicated,
  pruned when the cached file disappears, long-press removes) above the sets.

## Current increment: reaction palette and forward names

* Quick reactions are configurable (1–8 single emoji, deduplicated, reorderable,
  reset to default) and both pickers read the same stored list; the editor is in
  Settings → Chats.
* Forwarded messages resolve the missing "Forwarded from" name from the peer
  table (`users`/`chats` in history/updates), the session's peer cache and a
  name cache filled by dialogs/history; an empty refresh never wipes a stored
  name.

## Current increment: drawer motion and message actions

* The drawer is a custom overlay now: progress-driven parallax (≤20 dp), 0.98
  content scale, 0.32 scrim, spring overshoot on open, drag from the logical
  start edge and back over the scrim, instant settle when animations are off.
* Message menu gained "Copy text", "Select text" (selection dialog with copy
  all), "Copy link" for media (t.me/c or t.me/username) and "Save to gallery"
  only for already downloaded files; a downloaded file now lands in the media
  map so the save action shows up immediately.

## Current increment: lint clean and location sharing fixed

* `:app:lintDebug` and every library module now pass with zero errors:
  UniFFI Kotlin bindings are generated with the Android-aware Cleaner
  (`uniffi.toml`), `ACCESS_NETWORK_STATE` and location permissions are declared
  where used, obsolete SDK guards and unused resources were removed, and date
  formatters are cached per locale instead of per class load.
* Sending the current location now asks for the runtime location permission
  before reading the last fix (previously the manifest lacked the permission and
  the branch always fell back to the manual dialog).

## Current increment: avatars and markdown composer

* Avatars can be uploaded: own photo through `photos.uploadProfilePhoto` and a
  group/channel photo through `channels.editPhoto` / `messages.editChatPhoto`;
  the picker validates jpg/png/webp up to 10 MB, shows progress, and the app
  refetches the avatar and drops the Coil cache afterwards.
* Markdown composer (setting, default off): B/I/S/M/code wraps the selection
  with markers and the message is sent with parsed entities.

## Current increment: QR login, search filters and 80 green UI tests

* Adding an account can use a QR code: `auth.exportLoginToken` is started,
  polled every 2 s and refreshed 5 s before expiry; `importLoginToken` handles
  success, `SESSION_PASSWORD_NEEDED` (existing 2FA form) and DC migration, where
  the token is kept and the flow restarts. Phone login stays available.
* Message search has filters (media type, sender for groups, period, direction)
  applied locally to the returned hits, with a result count, separate empty
  states, reset and state surviving rotation.
* Verified: 64 `core:data`, 209 `app`, 379 `feature:chats` JVM tests and 80/80
  instrumentation tests on the emulator.

## Current increment: stories published, 80 instrumentation tests

* Own stories can be published from the profile: pick a photo/video, caption up
  to 200 characters, "Everyone" or "Contacts" privacy; the file is uploaded and
  sent with `stories.sendStory` (24 h period), then the profile feed refreshes.
  Known limit: video dimensions/duration are not probed before upload.
* The instrumentation suite now has 80 tests and is green on the emulator.

## Current increment: drafts, backups and green instrumentation

* Server drafts are saved with a 1.5 s debounce (`messages.saveDraft`), loaded
  from `messages.getAllDrafts` on chat-list start, and a server draft fills the
  composer only when the local one is empty and untouched.
* Settings backup covers every portable key added since: wallpaper blur/dim,
  folder tab/counter modes, archive toggles, auto-download rules and their size
  caps; secrets, session keys, phones, font paths and theme files stay out.
* Instrumentation on the emulator is green again (73/73) after fixing the
  centred-title bounds and relaxing the corner probe to the actual wallpaper
  colour; the background layer change needed no app-side rollback.

## Current increment: group info, calendar jump and drafts

* Admins can rename a group/channel and change its description
  (`channels.editTitle` / `messages.editChatTitle`, `messages.editChatAbout`)
  with validation and an inline error that keeps the input.
* "Go to date" uses a Material date picker and the loaded window only; a miss
  reports it instead of silently loading history.

## Current increment: profile editing, bulk actions and real deletion

* Own profile editor: name, surname, bio (70 chars) and username
  (`account.updateProfile` / `account.updateUsername`), prefilled from
  `getMe` + `getFullUser`; clearing the bio now reaches the server.
* Chat list multi-select (limit 100) entered from the long-press sheet or the
  top bar: bulk delete or archive/unarchive with per-chat sequential calls, a
  single failure summary, and no double dispatch while a batch is running.
* Deleting a chat is now real: private chats get a revoked
  `messages.deleteHistory`, groups/channels are left; the local row is dropped
  only after the server confirms.
* Contacts can be imported by phone (`contacts.importContacts`), deleted and
  searched; "Go to date" scrolls to the chosen day in the loaded window.

## Current increment: media, bots and contacts

* Voice and audio bubbles have a seekable progress bar (tap/drag) and a 1x /
  1.5x / 2x speed button; speed changes keep the current position and do not
  start a paused track.
* Chat wallpaper supports blur (0–25 dp) and dim (0–80 %), applied only to the
  background layer with a cached decoded image; the message list is never
  blurred.
* Sticker sets open a preview screen (`messages.getStickerSet`, metadata only,
  120 items) with install (`messages.installStickerSet`) and
  installed-state handling.
* Auto-download rules per media kind (photos on by default; videos/files off),
  Wi-Fi-only options and size caps; downloads go through the existing queue
  with deduplication and an offline guard.
* "Go to date" scrolls to the earliest loaded message of the chosen day and
  highlights it; contacts can be imported by phone
  (`contacts.importContacts`), searched and deleted.
* Bot UX: callback answers with `alert` open a modal, callback URLs pass the
  same scheme allowlist as buttons, a button ignores repeat taps while its
  callback is in flight, and request-location/request-poll buttons open the
  existing composers.
* Settings search covers the catalog (accent/locale tolerant), including the
  new auto-download and wallpaper entries.

## Current increment: search, unread marks and media viewing

* Settings catalog has a search field (accent/locale-insensitive, searches
  titles, descriptions and section names), results jump to the owning page.
* "Mark as unread" works through `messages.markDialogUnread`, with an
  optimistic badge and rollback; opening a chat clears the mark explicitly
  because read receipts alone do not.
* The media viewer is a pager over the loaded photos/videos of a chat: pinch
  zoom 1–5x, double-tap zoom to a point, drag-to-dismiss at 1x, swipe between
  items, `Show in chat` and save/forward actions. Video keeps the same player
  but no zoom.
* Unsupported attachments (games, invoices, stories, giveaways, paid media,
  to-dos, video streams, widgets, geo live) render a readable `[label]` instead
  of an empty bubble, in history and in chat-list previews.

## Current increment: accounts, chat-list swipes, stickers

* Multi-account: up to five isolated slots (session file, SQLite DB and session
  key per slot; slot 0 keeps the old paths so existing installs migrate in
  place). Drawer lists accounts, active slot is marked, add/switch/delete
  restart the activity; the background service restores the active slot and
  notification baselines are per slot. Other caches/appearance stay shared.
* Chat-list rows have configurable swipe actions (none / archive / mute / pin /
  delete), mirrored in RTL, with safe defaults equal to the previous
  pin/mute behaviour, backup-aware.
* Stickers: managing installed sets is complete — the panel opens a screen that
  lists sets with counts, reorders them (full id list to
  `messages.reorderStickerSets`) and uninstalls with confirmation, optimistically
  rolling back on failure.

## Current increment: stories, profile, emoji and micro-UX

* Story replies use the real `messages.sendMessage` with `InputReplyToStory`
  (layer 233); the viewer has a compact reply field, pauses the photo timer
  while typing, shows send errors inline and keeps late responses from
  overwriting a newer draft.
* User profile shows shared media inline, copies @username and phone, can open
  the chat, mute, block and share the contact; actions are hidden when the data
  is missing.
* Emoji picker keeps the last 24 used emoji in a "Recently used" row, persisted
  in settings (`emoji.recent`).
* New appearance switches: quick transitions (never overrides the system
  reduced-motion setting) and hide keyboard when scrolling to older messages.
* Chat folders, story replies, profile actions and emoji recents have JVM tests.

## Current increment: gestures, ghost reads and history deletion

* Gestures: double tap (none / reply / reaction) and left/right swipe (none /
  reply / pin) are configurable, with safe migration from the old booleans; NONE
  does not intercept the gesture, so vertical scrolling and long-press keep
  working. Policies have JVM tests; the settings are included in the backup
  schema.
* Ghost "read after send": an explicit toggle that sends a read receipt for the
  message just sent, even when ordinary receipts are hidden; failures never turn
  the delivered message into an error.
* Delete history until a message: `messages.deleteHistory` might delete for
  everyone only within Telegram's 48-hour window (documented), local rows up to
  that id are removed and the chat preview falls back to the newest remaining
  message.

## Current increment: folders, notifications and archive persistence

* Chat folders can be created, renamed, given an emoticon, filled with
  included/excluded chats, and deleted from a dedicated screen; the server call
  is `messages.updateDialogFilter` with validation (1–32 chars, ≤8 emoji code
  points, ≤100 peers each side, ids 2–255 only).
* Notifications use `MessagingStyle` with up to five cached messages per chat, a
  quiet group summary, Reply and "Mark as read" actions; preview=false keeps the
  text and sender off the lock screen.
* Archive-on-mute / unarchive-on-unmute / keep-archived-on-open now perform the
  real server move through `folders.editPeerFolders`, so the state survives
  restarts and reaches other devices; a failed move rolls the local view back.
* Edit history keeps the previous media kind (schema 17) and shows `[photo]` /
  `[video]` / `[files]` for a revision, so media edits no longer look like empty
  text revisions.
* Cache maintenance runs once per launch: media quota, a 128 MB budget for
  conversation thumbnails (oldest first), abandoned anonymous-forward temp files
  and expired exports. Chat-list avatars download with at most three concurrent
  requests and retry a failed chat after a cooldown instead of blacklisting it
  forever.
* Verified on the emulator: 72 instrumentation tests, 71 passed first run; the
  one failure was the folder-tab default in the harness and now passes (13/13 in
  that class), with a full re-run in progress.

## Current increment: join requests, admin log and custom font

* Supergroup management in chat info: pending join requests (approve/decline
  through `messages.hideChatJoinRequest`) and the last 50 admin-log events with
  human-readable action labels (52 types localized EN/RU). Both sections are
  channel-only, hidden on error, and never show a false "empty" state. Rust
  parsers and FFI mappings have tests.
* Custom application font: a `.ttf`/`.otf` picked through SAF is signature and
  size checked, copied into `filesDir/fonts` and applied to every typography
  style; switching back to the system font deletes the private copy. Font
  validation and path safety have JVM tests.

## Current increment: supergroup roles and export

* Anonymous admins: Rust flags posts sent on behalf of the group; bubbles from
  such authors now show "Анонимный админ"/"Anonymous admin" instead of "Unknown
  sender" (the id comparison also covers rows cached before the flag existed).
* Group permissions: `telegram_group_permissions` exposes whether ordinary
  members may post/send media/create polls and whether the account is an
  admin/owner; chat info shows a "Права участников" section, hidden on error so
  no false "yes/no" is shown.
* Chat export to HTML: menu action writes a self-contained document (escaping,
  limits 5000 messages / 8 MB, edited/deleted markers, media placeholders) to
  `cache/media/exports` and shares it as `text/html` through the existing
  FileProvider. Ten JVM tests.
* Review fixes: a plugin hook in flight can no longer be double-sent and no
  longer wipes newly typed text; shared-media previews reuse the conversation
  thumbnail path with a 3-request semaphore and only 12 eager tiles; export
  skips filtered/optimistic rows; "clear all cache" keeps updates, outbox,
  voice-out and exports; sticker ids are de-duplicated and temp files are
  cleaned up; leaving a chat clears the pending jump target.

## Current increment: previews, notifications and performance

* Link previews: `messageMediaWebPage` (title, description, url, site, type,
  large-media flag) is parsed in Rust, stored in SQLite (schema 15), exposed
  through FFI and rendered as a compact card under the bubble text; tapping
  opens the link through the existing external-link handler (http/https only).
* Per-chat notifications: sound, vibration and text preview toggles stored as
  `notify.<chatId>.*`, plus global quiet hours (`notify.quiet_*`, midnight
  wrap). Muted chats stay skipped; preview=false shows no text or sender.
  Twelve JVM tests; old SharedPreferences values are not migrated.
* Performance: chat open now loads history/canPost first and defers
  participants, bot commands and pinned message with spacing; typing polling
  only runs in the foreground and after the first page. Sticker thumbnails are
  prefetched from a disk cache in batches of 4 (25 visible), reused across
  restarts, and cancelled when the panel closes. Fifteen JVM tests.

## Current increment: shared media, storage, own avatar and anonymous media forward

* Chat info gains shared-media tabs (media, files, voice, links, music) fed by
  the existing `searchMedia` API, with lazy loading and per-tab caching.
* Storage screen reports cache categories, the local database and the media
  quota, and clears only inside `cacheDir`; ten JVM tests cover the pure logic.
* The signed-in account's photo now appears on the Profile tab and in the drawer
  header (cached from the Saved Messages avatar).
* Anonymous forward handles media: photos, videos/animations, documents, voice,
  audio and video notes are downloaded from the media cache and re-sent with a
  caption where supported; albums, stickers and deleted messages are rejected.
  Twenty-two JVM tests cover the plan and the file lifecycle.
* Sticker loading and chat-open latency rework: bounded parallel prefetch with
  deduplication and disk reuse, deferred secondary network calls, typing polling
  only while the chat is active.

## Current increment: filters, chat-list appearance and plugin lifecycle

* Chat-list appearance (exteraGram-style): folder tabs render icons, titles or
  both (default keeps today's icon+title), folder counters count all unread,
  unmuted only or hide; the "All chats" tab, the drawer archive row and the
  new-message FAB can be hidden, and the archive unarchive swipe can be blocked.
  Ten JVM policy tests; six new Appearance keys keep old defaults.
* Regex filters gained scope controls: `filters.in_chats` (apply inside
  conversations) and `filters.chats` (comma-separated allowlist, 200 ids max,
  negatives allowed). Settings has a switch and an editor dialog; chats outside
  the allowlist ignore the rules entirely. 16 filter tests.
* Plugins: disabling, uninstalling or enabling safe mode now unregisters the
  plugin's send hooks immediately, and hook failures returned by the chain are
  reported to the Rust crash counter. Re-enabling resets the warm-up so hooks
  register again on the next send.

## Current increment: sender names and send auto-scroll

* Group authors no longer depend on a live participant request: the name is
  taken from the sender peer delivered with the message, stored in a new
  `messages.sender_name` column (schema 13) and shown from the cache when the
  chat opens offline. The participant snapshot still wins when it is fresher,
  and a blank name falls back to the localized "unknown sender".
* The conversation follows a message the moment it is sent: `sending` turns on
  with the optimistic row, and the list animates to the newest item instead of
  leaving the user in older history.
* Verified: Rust workspace tests (storage round-trip for sender/forward names
  plus a joined-search column check), 39 `:core:data`, 35 `:app` and 56
  `:feature:chats` JVM tests, both debug APKs (with and without the TDLib
  spike), `git diff --check`.
* AyuGram "Read until" landed: the message menu sends
  `messages/channels.readHistory` up to the chosen message even when Ghost Mode
  hides ordinary receipts, and the override is written to the Ghost audit log.
  Three repository tests cover the call, a suppressed/false answer and a bridge
  failure. `:core:data` now has 42 JVM tests.
* Anti-recall retention: the Ghost screen offers "Хранить удалённые" 7/30/90
  days or unlimited (capped at 3650). Choosing a window stores
  `privacy.anti_recall_days`, prunes immediately, and the startup coordinator
  applies it once per launch. Pruning removes only rows with `deleted = 1`;
  live messages are never touched. The deleted-messages viewer gained a search
  field over message text and chat titles.
* Verified after this batch: Rust workspace tests (29 storage incl. the new
  prune and backfill tests, 18 FFI), 44/35/58 JVM tests, debug APK built with
  the Rust core.
* Independent review found and the code now fixes: sender names are backfilled
  when a cached live row meets history (`COALESCE` on insert/apply_edit);
  `loadInitial` preserves `canPost` and `senderNames`; retention counts from a
  new `deleted_at` column (schema 14) instead of the send date; the send
  auto-scroll skips edit mode; "Read until" is audited only after the server
  accepts it and reports failures to the UI; the anonymous-forward checkbox is
  disabled for media/deleted rows; the deleted viewer loads 500 rows; pruning
  also removes orphaned edit revisions.
* Plugins: `.plugin` Python sources now load (explicit `SourceFileLoader`), the
  `android_utils` shim exists, and send hooks execute through
  `run_send_hooks_map` (DEFAULT/MODIFY/CANCEL with per-hook error isolation).
  `ChatViewModel.send` applies the chain before showing the optimistic row;
  `PluginRepository` warms enabled Python plugins once so their hooks register.
  Host self-test: 37 checks on CPython; the Chaquopy path itself was not run.
* AyuForward without the author: the forward sheet has a "Без автора (текст)"
  checkbox. Eligible text is re-sent through `sendText` to the chosen chat, so
  no "Forwarded from" header is created. Deleted messages, empty text and media
  are rejected instead of silently turning into a server forward; media needs a
  download→upload path and is tracked separately. Two unit tests cover the
  eligibility rules; `:feature:chats` now has 58 JVM tests.
* Still open from this area: resolving the "Forwarded from" label from
  `forward_from_id` when the server sends no name.

## Current increment: TDLib spike (stage 0 of the engine decision)

* TDLib `1b9efe84` (2026-11-23) built for `arm64-v8a` with the JSON interface,
  static OpenSSL 1.1.1w, NDK 27.2, API 26. `libtdjson.so` is 17.96 MB stripped
  (17.13 MB in the APK). Segments are 16 KB aligned (`Align 0x4000`).
* Debug-only spike screen `TdSpikeActivity` (JNA → `libtdjson.so`): phone/code/2FA
  login, chat list, one-tap test message, live PSS, RTT. The library is copied
  only with `-Payu.tdlibSpike=true`; release and the production bridge are
  untouched.
* Debug APK grew 81.73 → 98.88 MB with the single arm64 library. Memory readings
  (open chat / chat list / 15 minutes in background) and send RTT are still to be
  measured on the user's device; `docs/TDLIB_SPIKE.md` lists the exact commands.

## Current increment: daily-use channel rights and Telegram theme import

* Channels now ask the server for the account's posting right when the chat
  opens (`channels.getParticipant` against the account itself). A subscriber sees
  a read-only bar instead of the composer; the owner and admins with
  `post_messages` keep writing, and a megagroup mutes its members through
  `default_banned_rights.send_messages`. The decision is a pure Rust helper with
  a unit test; a JVM test covers the FFI/repository mapping and a failed check
  keeps the last known state. Verified offline only.
* Android Telegram `.attheme` import: strict UTF-8 parser with a 16 MiB cap,
  signed-ARGB and `#RRGGBB`/`#AARRGGBB` colours, `WPS`-delimited embedded
  wallpaper (JPEG/PNG, 8 MiB cap) and `WLS` links recorded but never fetched.
  The original file and the extracted wallpaper are copied into app-private
  storage; every original key is kept and the Settings row reports how many
  colours were applied and how many had no target. The palette replaces the
  Material scheme app-wide (own light/dark detection), the embedded wallpaper is
  drawn centre-cropped under a scrim in the conversation, and disabling the
  import restores the previously selected mode, accent and wallpaper.
  Import metadata lives in its own preferences file, so the settings backup
  schema is untouched. 11 JVM tests cover the parser and mapping; the SAF picker
  path has not been exercised on a device.
* The chat long-press action sheet is a Material 3 bottom sheet with a working
  second level for mute durations and a delete confirmation; the debug
  instrumentation tests compile but were not run.

## Current increment: design and home updates

* Added a chat-list side drawer inspired by AyuGram. The debug build and
  chat module JVM tests passed; the drawer has not been verified on a phone.
* The home update feed serves `0.1.1-home` (version code 2) at
  `http://192.168.1.52:18099/update.json`. After the host restart, the same
  manifest and APK were verified from the PC without rebuilding. The APK
  signer matches the previous local release. The home build checks for
  newer versions in the background; 10 JVM policy tests passed. A forced
  `JobScheduler` run on `e01` fetched a synthetic loopback manifest and posted
  an Android notification; a second check did not repost it. Natural periodic
  scheduling and delivery over the home network to a phone remain unverified.
  On this PC, the origin runs through the Windows task `AyuRust Home Update
  Origin`. It has no automatic trigger; start it manually after a Windows
  reboot. It is independent of the OpenCode session.
* Settings now has six sections and a direct Ghost entry from the drawer.
  Stories, folder counters and folder icons can be hidden independently.
  The list title can be centred, and the theme can be picked directly.
  Backups export only supported UI preferences; restore validates known
  values before writing and limits input to 256 KiB.
* Verified: 34 app and 53 chats JVM tests, both debug APK
  builds and 68 instrumentation tests on the
  isolated `e01` AVD. No Telegram account was
  used. The Ghost drawer entry is optional and defaults to visible;
  the separate settings route and Ghost flags are unchanged.
  Less rounded text bubbles are optional and default to off. Five JVM tests
  cover corner geometry and exclusions; the emulator run verified that older
  backups without the preference leave the current setting unchanged. A
  separate pixel test on `e01` confirmed the text corner changes while the
  photo bubble corner and both sampled centres stay unchanged.
  Regular and pinned chat avatars can use a rounded square instead of a circle.
  Pixel probes distinguish the shapes on both a pinned photo and regular initials.
  The optional compact list reduces row height and avatar size in both groups.
  At 200% font scale, tests measured the compact rows expanding to fit text.
  The bottom navigation bar is optional; the drawer retains access to Settings
  and Profile. When visible, its tabs are disabled while the drawer is open.
  Offline UI tests cover RTL drawer anchoring and 200% font-scale scrolling.
  A separate 19-test settings run checked the catalog in a 360 dp-high viewport.
  Settings switches now toggle on a tap anywhere on the row.
  Backup import runs off the UI thread and was exercised through a local
  Android content provider. The settings row was tested with controlled
  success, invalid file and cancellation results; the system picker was not.
  A separate action saves a restorable JSON document without removing Share.
  Reaction strips under messages and albums can be hidden without affecting
  reaction data or context actions.
  Stickers can use smaller previews in messages, without changing the picker.
  A reduced-motion option suppresses AyuMotion animations without overriding Android.
  Swipe-to-reply can be disabled independently of chat-list gestures and Reply in the menu.
  Optional double-tap reply is off by default and limited to eligible text bubbles.
  The chat-list search entry can move to the overflow menu without disabling search.
  The drawer archive shortcut is optional; the overflow action stays available.
  Appearance entries are grouped into theme and display, chat list, and navigation.
  Built-in chat wallpaper options show swatches rendered with the actual conversation background.
  Offline tests verified the wallpaper and accent pickers at 200% text scale.
  Text size choices show localized percentages; two targeted EN/RU Android tests passed.
  Optional underline-style folder tabs preserve tap/swipe selection and unread badges.
  Chat-list message and draft previews can be hidden independently of search and notifications.
  Confirmed reset is limited to the five theme and display preferences.
  See `docs/DESIGN_SETTINGS_AUDIT.md`.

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
