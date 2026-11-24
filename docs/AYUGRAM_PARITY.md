# AyuGram / exteraGram feature parity

Source-backed inventory of user-facing features in the AyuGram and exteraGram
Android clients, mapped onto AyuRust (Kotlin/Compose UI, Rust core, grammers
MTProto, SQLite, UniFFI). Paths are relative to each repository root.

**Repositories (verified 2026-11-24).** The originally named `AyuGram/AyuGram` and
`exteraDev/exteraGram` return 404. The Android client is `AyuGram/AyuGram4A`, branch
`rewrite`, head `7013145` (last commit 2023-07-28, last push 2023-09-11), GPL-2.0,
a fork of `exteraSquad/exteraGram`.
Documentation is `AyuGram/AyuGramDocs` @ `42f5f32`. exteraGram now lives at
`exteraSquad/exteraGram` @ `b4d852f` ("release exteraGram 13.2.2 source",
2026-11-24); its README says GPL-2.0 while 13.2.2 file headers say
GPL-3.0-or-later with `ADDITIONAL_TERMS.md` — check before reusing anything.
The public AyuGram4A tree is frozen at 2023, so post-2023 behaviour (story ghost,
Peek, DB export/import, secret-chat screenshots) is documented but has no
readable implementation; those rows are marked *docs-only*.

Legend: **A** = AyuGram-only (ToS-breaking), **E** = exteraGram, **T** = stock
Telegram surface both forks inherit. Effort S/M/L is for AyuRust.

Prefixes: `A4A/` = `TMessagesProj/src/main/java/com/radolyn/ayugram/`;
`EX/` = `TMessagesProj/src/main/java/com/exteragram/messenger/`;
`TG/` = `TMessagesProj/src/main/java/org/telegram/`.

## Repository map

| Area | Location |
|---|---|
| AyuGram settings | `A4A/ui/preferences/AyuGramPreferencesActivity.java`; sub-screens `MessageSavingPreferencesActivity.java`, `RegexFiltersPreferencesActivity.java`, `AyuSyncPreferencesActivity.java` |
| AyuGram prefs + keys | `A4A/AyuConfig.java` (`ayuconfig` SharedPreferences), `A4A/AyuConstants.java`, strings `TMessagesProj/src/main/res/values/ayu.xml` |
| Ghost / anti-recall | `A4A/utils/AyuGhostUtils.java`, `A4A/utils/AyuState.java`, `A4A/messages/AyuMessagesController.java` |
| AyuGram DB | `A4A/database/AyuDatabase.java` (Room v21, file `ayu-data`), `database/entities/{DeletedMessage,EditedMessage,DeletedMessageReaction}.java`, schemas in `TMessagesProj/schemas/` |
| AyuForward / filters | `A4A/AyuForwarder.java`, `A4A/AyuFilter.java`, `A4A/ui/preferences` |
| Upstream hooks | `TG/messenger/MessagesController.java:6108-6172,15192-15233`; `TG/ui/ChatActivity.java:15795-15907,19994,24237-24306,25866-25874`; `TG/ui/LaunchActivity.java:637-653`; premium hook `TG/messenger/UserConfig.java:575` |
| extera settings | `EX/preferences/MainPreferencesActivity.kt` (General/Appearance/Chats/Plugins/Other), `BasePreferencesActivity.kt`, `SettingsRegistry.java`, `config/PrefClasses.kt` |
| extera config | `EX/ExteraConfig.kt` (typed delegates, aliases, backup keys, migrations) |
| extera extras | `EX/translator/`, `EX/icons/`, `EX/appicons/AppIconController.java`, `EX/adblock/`, `EX/export/`, `EX/utils/ui/FontUtils.java` |
| String catalogue | `TMessagesProj/src/main/res/values/{ayu,extera}.xml` |

## Feature inventory and parity table

| # | Feature | Where it lives | Behaviour to match | Our status | Plan in our stack | Effort |
|---|---|---|---|---|---|---|
| F1 | **A** Ghost: no read receipts | `A4A/AyuConfig.java` (`sendReadPackets`), `AyuGhostUtils.markReadOnServer`, docs `shared/ghost.md` | Never send `messages.readHistory` / `readMessageContents`; local unread clears; "Read until" force-reads to a chosen message | Done: `GhostSettings.hide_read_receipts`, `mark_read` gated in `ayu-ffi`, toggle in `SettingsScreen.kt` | Add per-chat override and the "Read until" action | S |
| F2 | **A** Ghost: no online + immediate offline | `AyuConfig.sendOnlinePackets/sendOfflinePacketAfterOnline`; docs `shared/ghost.md` | Suppress `account.updateStatus(true)`; go offline right after a blink; sending still forces online (server limit, documented) | Switch stored only; no `account.updateStatus` call in `ayu-mtproto`, so it hides by omission | Foreground/idle hooks call raw `account.updateStatus`; persist desired state; audit decisions | M |
| F3 | **A** Ghost: no typing | `AyuConfig.sendUploadProgress` (label "Don't send typing"); docs ghost | Suppress all `messages.setTyping` incl. "choosing a sticker"; no typing activity | No `messages.setTyping` call in `ayu-mtproto`; switch is inert, behaviour accidental | Add throttled typing behind `OutboundAction::SetTyping` policy so enabled means visible | S |
| F4 | **A** Ghost: read on interact | `AyuConfig.markReadAfterSend`; docs "Read on Interact" | After replying/sending, read the chat and blink online to look normal | Not implemented; chat open always marks read | On send success: `mark_read` + offline if enabled; explicit in Settings | S |
| F5 | **A** Ghost: scheduled messages | `AyuConfig.useScheduledMessages`; docs formula: text 12 s, media `max(6, ceil(MB*4.5))` s | Send as scheduled message so no online event; cancel from input status | No scheduled messages in `ayu-mtproto` | Raw `messages.sendMessage` with `schedule_date`; pending/cancel UI in composer | M |
| F6 | **A** Ghost: story views | Core policy already: `GhostSettings.hide_story_views`; docs `shared/ghost.md` | Skip `stories.readStories`; reacting/reply marks viewed (server limitation) | Flag stored; stories not implemented | After stories: gate read, show honest limitation | S |
| F7 | **A** Ghost affordances | `AyuConstants.DRAWER_TOGGLE_GHOST/DRAWER_KILL_APP`; `LaunchActivity.java:637-653`; `showGhostToggleInDrawer`, docs "Alert Before Opening Story" | Drawer master toggle, kill button, pre-story alert | No drawer/alert; settings toggles only | Navigation drawer + master switch; story pre-open sheet later | M |
| F8 | **A** Peek online | Docs `android/peek.md` only | Add user to privacy exclusions, go online, read last-seen, remove; works across accounts | No privacy calls, no multi-account | Raw `account.setPrivacy` + `updateStatus`; cache exclusions; rate limit | L |
| F9 | **A** Save deleted (anti-recall) | `AyuConfig.saveDeletedMessages/saveMedia*`; `AyuMessagesController.onMessageDeleted`; hooks `MessagesController.java:6108-6172,15192-15233`; Room `DeletedMessage` | Keep text, entities, forward/reply state, reactions, media copy; per-chat-type media toggles; bot toggle | Partial: row kept with `messages.deleted=1` and text; media fields nulled; reactions column kept; no toggles | Migration v7: `deleted_entities`, `deleted_media_path`; copy media on delete; per-chat policy | M |
| F10 | **A** Deleted viewer | Menu/history injection `ChatActivity.java:15795-15907`; docs "View Deleted" chat | Merge deleted rows into history; separate searchable viewer; custom marker | Viewer screen (Settings → Deleted messages) + inline trash marker; no search/marker settings yet | Query existing `messages WHERE deleted=1`; add screen + marker setting | M |
| F11 | **A** Keep locally, delete date, save media | Strings `DeleteKeepLocally`, `DeleteDateMenuText`; `ChatActivity.java:19994`; menu adds Save to Gallery/Downloads | Deleting on server can keep a local copy; delete-by-date; save media from menu | Delete for everyone vs Delete here; Save to gallery (MediaStore) from the menu; delete-by-date pending | Split "delete for all / delete here"; set `deleted=1` instead of deleting; MediaStore export | M |
| F12 | **A** Edited-message history | `EditedMessage`, `onMessageEdited`; menu `OPTION_HISTORY`; `AyuMessageHistory`; DB stores entities/media/thumb | Store every revision incl. media change; reuse old media path; history screen | Partial: `message_edits(text, edited_at)`, an "edited" marker and a text-only history dialog; media revisions not stored | Add `entities`, `media_id` to `message_edits`; history sheet; dedupe identical text | M |
| F13 | **A** Retention + DB controls | Settings rows Clear Ayu Database, WAL; docs `tg://ayu/db_export` and `db_import`; no cap found in `AyuConfig`/DAO | Unlimited local history until manual clear/export; WAL toggle; separate cache clear | No cap/toggle/export; SQLite maintenance only | Settings keys `antirecall.enabled`, `retention_days`; prune on idle; JSON export | M |
| F14 | **A** AyuForward | `A4A/AyuForwarder.java`; docs `android/forward.md` | For `noforwards`/deleted messages: download media, send as new message without author, batch groups, cancel | Server forward only (`forward_messages`), author header preserved | Download → `send_photo/video/document` with new `InputMessage`, strip fwd header, progress/cancel | L |
| F15 | **A** Message filters | `A4A/AyuFilter.java`, `RegexFiltersPreferencesActivity`, `AyuConfig.regexFilters*`; docs `android/filters` | Regex over text + `<type>`/`<button>`; hide via opacity/1px (media not downloaded); shared/per-chat, blocked users, URL import allowlist | Basic: newline-separated regexes in settings, collapsed rows with tap-to-reveal; per-chat/blocked-user rules pending | Client-side matcher at render/notify; filters JSON in `settings`; per-message cache; skip media download | M |
| F16 | **A** Local Telegram Premium | `AyuConfig.localPremium`; `UserConfig.java:575-577`, `MessagesController.java:646`; docs ghost | Client-side premium UI: emoji status, quote/profile colours/icons; no raised server limits | None | Local entitlement flag in profile/UI only; copy states it is cosmetic | S |
| F17 | **A** No ads / proxy sponsor | `AyuConfig.disableAds`; `ChatActivity.java:18879,18891,19940`; docs android/index | Drop `isSponsored()` messages and mark them read; no proxy sponsor channel | No sponsored-message code path at all | Nothing unless sponsored messages are added; then filter by `sponsored_*` and never request | S |
| F18 | **A** AyuSync | `A4A/sync/AyuSyncController`, `AyuSyncWebSocketClient`, `AyuSyncPreferencesActivity` | Sync read states + saved history between devices via self-hosted WS server, token, force-sync | No cross-device sync | Optional WS client outside core; server URL/token in settings; id-based merge | L |
| F19 | **A** ToS extras | `OPTION_TTL`; docs: secret-chat screenshots, TTL expire, banned chats kept; `Chat::Forbidden` mapping in `ayu-mtproto` | Screenshot secret chats, expire TTL media, keep kicked/banned dialogs readable | No secret chats/TTL; forbidden chat titles cached | Defer to secret-chat stage; keep title and disable composer for forbidden | S |
| F20 | **E** Settings architecture | `EX/preferences/*.kt`, `SettingsRegistry.java`, `config/PrefClasses.kt` | Typed settings with defaults, aliases, backup keys, migrations, categories | One `SettingsScreen.kt`; string KV in `settings` table | Kotlin `SettingsRegistry` (key, type, default) over existing KV; aliases + deep links | M |
| F21 | **E** Chat-list appearance | `EX/preferences/appearance/AppearancePreferencesActivity.kt`; `ExteraConfig.kt` `avatarCorners`, `centerTitle`, `hideActionBarStatus`, `hideStories`, `senderMiniAvatars`, `hideDialogsSearchBar` | Avatar radius, hide status, centre title, mini sender avatars, hide search/floating button, title text mode | Avatars + titles + search; no radius/status/mini/hide options | Compose modifiers/params in `core/ui`; avatar shape; flags in chat list | M |
| F22 | **E** Folder tabs | `Appearance.kt` `tabIcons`, `tabCounterMode`, `hideAllChats`; ours `FolderTabs.kt` | Titles/icons/both, counter all/unmuted/hidden, hide "All chats" | Chips + unread badges + pager; no modes/hide | Enum-driven chip composable; hide first page; badge aggregation | S |
| F23 | **E** Themes, fonts, icon packs, launcher icon | `ExteraConfig.customThemes/useSystemFonts`; `utils/ui/FontUtils.java`; `icons/IconManager.kt`, `icons/ui/IconPacksActivity.kt`; `appicons/AppIconController.java` | Custom chat themes, system font, replaceable icon packs, launcher icon switch | Fixed Material3 `Theme.kt`; no font/icon/launcher switching | Theme tokens from settings; painter-based icon overlay (no resource patching); activity aliases | L |
| F24 | **E** Archive behaviour | `ExteraConfig.hideArchiveFolder`, `archiveOnPull`, `disableUnarchiveSwipe` | Hide archive, pull-down to open, disable swipe-unarchive | Archive tab synced; no gestures/toggles | Chat-list gesture handlers + flags; empty-archive behaviour | S |
| F25 | **E** In-chat appearance | `EX/preferences/chats/ChatsPreferencesActivity.kt` (sticker size/shape/time, recent stickers, hide reactions by kind, reply colours/emoji/background) | Sticker scale/shape/time, unlimited recents, hide reactions per chat kind, reply styling | Sticker bubble + reactions; fixed sizing; reply context without colour/emoji styling | Bubble layout params from settings; reaction visibility by `chats.kind`; reply colours | M |
| F26 | **E** Message menu extras | `EX/preferences/chats/Chats.kt` menu group; `ChatActivity` menu builder | Copy photo, save, repeat, clear, history, report, details, generate, hide share, group menu | Reply/Copy/Repeat/Edit/Forward/Save to gallery/Delete for everyone/Delete here; multi-select (forward/copy/delete) done; copy link pending; details dialog done | Menu model with capability checks; add copy link, save, repeat, details, select | M |
| F27 | **E** Gestures and bottom bar | `Chats.kt` `doubleTapAction*`, `swipeActions`, `bottomButton`; `DoubleTapUtils`, `SwipeActionsHelper` | Configurable double tap in/out, swipe actions, bottom button mode | None (swipe-to-reply is TODO) | Swipe-to-reply first; then double-tap reaction/seek; bottom-button mode | M |
| F28 | **E** Camera / video notes | `Chats.kt` camera group; `ExteraConfig.kt` camera enums | Camera1/2/X, 60 fps, stabilisation, mirror, front/rear/ask, remember, wide angle, hide tile | CameraX recorder with pinch zoom + mid-record lens switch; no quality/FPS/remember | CameraX use-case config + persisted choice; Media3 transform stays | M |
| F29 | **E** Speed boost | `ExteraConfig.downloadSpeedBoost/uploadSpeedBoost`; `General.kt` BlurOff/Fast/Ultra | More parallel connections for download/upload, with slow-network warning | Single-stream grammers download/upload | Parallel range download if grammers exposes it; upload workers; metered guard | M |
| F30 | **E** Profile and time extras | `General.kt` `relativeLastSeen`, `hidePhoneNumber`, `defaultProfileTab`, `showIdAndDc`; `disableNumberRounding`, `formatTimeWithSeconds` | Relative last seen, hide phone, profile tab default, ID/DC display, seconds | Account screen only; no profile; no seconds option | Profile stage (P3); formatter flags; ID/DC row | M |
| F31 | **E** Translator | `EX/translator/TranslationProviders.kt`, `ChatTranslator.kt`, `providers/{Google,Microsoft,Yandex,Telegram}Translator.kt`; `General.kt` provider/target/do-not-translate | Per-message and per-chat translation, provider choice, target language, skip languages, entity-preserving output, translate-before-send | None | Opt-in HTTP provider, consent prompt, per-message cache, entity mapping; no text leaves device without opt-in | M |
| F32 | **E** Chat/UI micro-options | `Chats.kt`: hide keyboard on scroll, comma after mention, hide send-as, online dot, forwards count, greeting sticker, quick transitions, AI/inline tools | Behaviour/visibility tweaks; AI and inline tools optional | Keyboard insets only | Individual Compose/behaviour flags; skip AI/inline unless requested | S |
| F33 | **E** Drawer, blur, transitions | `Appearance.kt` drawer/immersion, `forceSnow`, glass/header blur, `transitionAnimation`, `sectionRadius` | Optional drawer, snow, blur, spring/AOSP transitions, section styling | Bottom nav only; flat Material3 | Optional drawer; `RenderEffect` blur API 31+; animation spec setting | M |
| F34 | **E** Export data/settings | `Other.kt` ExportData/ExportSettings; `EX/export/ExportSettings.java`, `export/ui/ExportActivity.kt`, `backup/PreferencesUtils` | Chat export HTML/JSON with media limits; settings backup/restore | None | Store-driven exporter (HTML/JSON), settings KV dump, no secrets | M |
| F35 | **T** Multi-account | Stock `UserConfig`/`AccountInstance`; extera drawer toggles; AyuSync spans accounts | Switch accounts, per-account sessions/settings | One session (`Mutex<Option<TelegramSession>>`); `accounts` table unused | Account registry, per-account DB + session file, FFI handle, switcher | L |
| F36 | **T** Stories | Telegram core; `ExteraConfig.hideStories`; AyuGram ghost story docs | Post/view, rings, profile list, read receipts; hide + ghost suppression | Not started (TODO P3) | Raw `stories.*`, media cache, viewer, gated `stories.readStories`, avatar ring | L |
| F37 | **T** Calls | Stock VoIP/group calls | Audio/video/group calls | Not implemented | Defer; needs native voice engine + ConnectionService | L |
| F38 | **T** Passcode / app lock | Stock `PasscodeActivity`, `SharedConfig.passcodeHash`, `FLAG_SECURE` | PIN/passcode, biometrics, screen-capture protection | Keystore only for API key/session | BiometricPrompt + PIN fallback, `FLAG_SECURE` option, auto-lock | M |
| F39 | **T** Cache/storage | Stock `CacheControlActivity`; AyuGram Clear Ayu DB/WAL; extera `customSavePath` | Per-category cache sizes, clear, custom save folder | SQLite maintenance; media grows `cacheDir` unbounded | Quota + LRU for media/thumbnails, storage screen, save-path setting | M |
| F40 | **T** Notifications | Stock settings activities; AyuGram push service (`keepAliveService`, docs notifications); extera vibration/delay | Per-chat mute/preview/sound, quiet hours, reliable background delivery | Foreground service, per-chat alerts, muted skipped; no settings/Doze | Per-chat notify settings from `chats.muted`, channel importance, quiet hours, preview toggle | M |
| F41 | **T** Proxy/connection | Stock `ProxyListActivity`/`ProxySettingsActivity`; `ExteraConfig.doNotUseProxy` (VPN/mobile/Wi-Fi), rotation controller | MTProxy/SOCKS5, per-network bypass, rotation | None | grammers connection config, MTProxy secret parser, per-network rules, flood-wait tests | L |
| F42 | **T** Folders/archive sync | `ayu-mtproto` `fetch_folders`, raw `getDialogs` folder 1 | Server folders, pins, archive | Done (`dialog_folders`, `chats.folder_ids`, pager) | Keep; add folder editing later | S |
| F43 | **T** Reactions + baseline actions | `messages.reactions`, chips, quick picker; edit/forward/copy/delete | Aggregated reactions, chosen state, edit/forward/copy | Done; send ack not live-verified | Verify ack with a reaction-enabled chat; custom emoji rendering | S |

## Stack mapping (what each kind of work touches)

* **Client-only:** F1/F3 UI policy, F7, F10, F12 UI, F15, F16, F20-F34, F38, F39, F40 settings.
  Settings live in the existing `settings(key, value, updated_at)` table; adding a
  key needs no schema change.
* **MTProto (raw `tl` invoke through `ayu-mtproto`):** F2/F3/F4/F5 (`account.updateStatus`,
  `messages.setTyping`, `messages.readHistory`, `messages.sendMessage` with schedule),
  F8 (`account.setPrivacy`), F14 (re-send media), F18 (WS outside MTProto), F31 (HTTP),
  F35 (session per account), F36 (`stories.*`), F41 (transport config).
* **Storage/migrations (`rust/ayu-storage/src/migrations.rs`, currently v6):**
  F9 media/entities, F11 soft-delete split, F12 revision entities/media, F13 retention,
  F15 filter cache (optional), F18 sync cursors, F36 media cache, F35 accounts,
  F39 quota metadata, F40 per-chat notify settings.
* **Rust core policy (`ayu-core`):** ghost decisions already exist; extend
  `OutboundAction` with scheduled sends and story reads; keep all checks at call sites.
* **UI:** settings screens are plain Compose routes; extera's row model
  (`SwitchGroup`, `uCheck`, `uButton`) maps to a small settings DSL in `:core:ui`.

## Priority order (10 highest-value gaps)

1. **Ghost completion (F2, F3, F4).** Read receipts work; online/typing are inert.
   Wire `account.updateStatus` and `messages.setTyping` through the existing ghost
   policy, add "read after reply", and make the switches honest. S/M.
2. **Anti-recall controls and fidelity (F9, F11, F13).** Add off switch, per-chat/bot
   rules, media/entity/reaction copy, "keep locally", retention cap and clear/export.
   Storage and UI already exist; this makes the flagship feature safe to ship. M.
3. **Deleted and edited history UI (F10, F12).** Data is stored but invisible: add a
   "View deleted" screen, a revision sheet, media revisions, and markers from settings. M.
4. **Message actions parity (F14, F26).** Multi-select, copy link, save to gallery,
   repeat, details, delete-for-me/all, and forwarding restricted/deleted messages
   without an author. M/L.
5. **Regex filters (F15).** Pure client-side, high perceived value: hide ads, blocked
   users, per-chat rules, import allowlist. M.
6. **Notification and cache hygiene (F40, F39).** Per-chat notify settings, quiet
   hours, preview hiding, media quota/eviction. Operational quality, prevents device
   storage blow-ups. M.
7. **Proxy/connection settings (F41).** MTProxy/SOCKS5, per-network bypass, transport
   choice. Required for users in restricted networks. L.
8. **Translator (F31).** Opt-in provider, per-chat/per-message translation, cached,
   entity-preserving. M.
9. **Local premium + chat appearance (F16, F25, F21, F22).** Cosmetic but defining for
   the fork's audience; cheap once the settings registry exists. S/M.
10. **Stories with ghost reads (F36, F6).** The largest remaining Telegram surface;
    also completes the ghost story toggle already exposed in our core. L. Multi-account
    (F35) follows as its own stage.

## Unverified or docs-only (do not treat as implemented)

* Official current AyuGram Android source: `AyuGram4A` last commit 2023-07-28, last
  push 2023-09-11; features in release notes/docs after that have no public
  implementation to cite.
* Story ghost (F6), Peek (F8), DB export/import (F13), secret-chat screenshots/TTL
  expire (F19): documented in `AyuGramDocs` and strings, no class found in the public
  AyuGram4A tree.
* "View Deleted" chat (F10) is described in docs; the public tree only shows history
  injection and the edit-revision viewer.
* Anti-recall duration/limits: no retention setting or cap exists in `AyuConfig`,
  `AyuDatabase` v21 or `DeletedMessageDao`; server-side delete-for-everyone windows
  were not modelled. Docs do not promise a limit.
* AyuSync protocol semantics beyond classes/prefs (message merge, auth handshake) were
  not fetched; treat F18 as an interface sketch.
* Local Premium (F16): the code hook is `UserConfig.isPremium`; the documented emoji
  status/colour/icon surface was not traced end-to-end.
* exteraGram 13.2.2 landed during this research (`b4d852f`); several 2026 behaviours
  (F31, F33, F34) are inferred from pref names/screens, not from runtime tests.
* Filter hiding mechanics (0 opacity, 1px) come from docs, not from the matcher code.
* Stock-Telegram rows (F35-F38, F40-F41) cite classes that exist in the tree; their
  detailed behaviour is assumed from Telegram, not re-read line by line.
* Our own status comes from `PROJECT_STATUS.md`, `TODO.md`, `README.md` plus spot
  reads (`ghost.rs`, `migrations.rs`, `ayu-mtproto/src/lib.rs`, `SettingsScreen.kt`);
  no live-device verification was performed for this document.
* `delete_messages` revoke semantics (F11/F26) and reaction server acknowledgement
  (F43) were not verified against a live account.

## Primary sources fetched

* `AyuGram/AyuGram4A@7013145`: `AyuConfig.java`, `AyuConstants.java`, `AyuGhostUtils.java`,
  `AyuMessagesController.java`, `AyuForwarder.java`, `AyuFilter.java`, `AyuDatabase.java`,
  entities/DAOs, all `ui/preferences/*`, `res/values/ayu.xml`, plus patched
  `MessagesController`, `ChatActivity`, `LaunchActivity`, `UserConfig` (line refs above).
* `exteraSquad/exteraGram@b4d852f`: `ExteraConfig.kt`, `preferences/*`, `translator/*`,
  `icons/*`, `adblock/*`, `export/*`; string catalogue `res/values/extera.xml` was read
  from the pre-13.2.2 snapshot and only its existence in 13.2.2 was re-checked.
* `AyuGram/AyuGramDocs@42f5f32`: `android/index.md`, `android/saving.md`,
  `android/forward.md`, `android/peek.md`, `android/notifications.md`,
  `android/filters/index.md`, `android/various.md`, `shared/ghost.md`, `shared/features.md`.
* `AyuGram/AyuGramDesktop@dev` README (feature names only; Android behaviour is not
  inherited where docs/android differs).
