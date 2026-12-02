# QA regression — AyuRust

Environment unless stated otherwise: emulator `ayutest` (x86_64, API 35,
software GPU, headless), release APK installed with `adb install -r` over the
previous version. Physical device is not available, so anything that requires
real hardware, a second client, or another account is marked BLOCKED rather
than PASS. `adb root` was used only to copy the SQLite snapshot for diagnosis;
the app data was not wiped.

## 0.1.14 audit session (2026-12-02)

Build: `0.1.14` code with the dialog/draft/Saved-Messages fixes, `versionCode
15`, installed over the previous 0.1.14. The owner's account was already
authorized; `firstInstallTime` stayed 2026-11-25.

### Core

| ID | Check | Result | Evidence |
|---|---|---|---|
| BOOT-01 | Update keeps session/data | PASS | No login screen; 19 dialogs, folders and drafts restored |
| BOOT-02 | Cold launch, no crash | PASS | `TotalTime` 802/755/799 ms; no `FATAL EXCEPTION` |
| LIST-01 | Chat list, folders, counters | PASS | "Все/Пенисы/Каналы 16→26"; server unread badges update |
| LIST-02 | Media-only last message preview | **PASS (fixed)** | "Фото" for Bumba live, "Документ" for Ви, "Голосовое сообщение" for Saved Messages. Preview kind is resolved from the cached last message, text still wins |
| LIST-03 | Unread counter vs cached history | PASS | Bumba live unread=2 and 50 cached messages; opening cleared the badge |
| LIST-04 | Restored folder stays in sync with the strip | **PASS (fixed, re-verify)** | The pager's initial page emission cleared the folder restored from settings before the sync effect moved the pager there; the strip could highlight "Все" while the repository filtered a user folder, hiding chats. The pager now ignores the first emission; the restored folder scroll and the pill stay in sync. `ChatRepositoryFolderPersistenceTest` still covers the storage side |
| DRAFT-01 | Sent message must not leave a cloud draft | **PASS (fixed)** | Previously "Черновик: …" and the sent text reappeared after restart. Now an explicit empty `messages.saveDraft` clears it; the composer is empty after restart |
| CHAT-01 | Cached channel history | PASS | "Локальная история · загружено 50"; media placeholders and link previews render |
| CHAT-02 | Channel read-only composer | PASS | "В этом канале могут писать только администраторы" |
| MSG-01 | Send to Saved Messages | PASS | Delivered, status `sent`, composer cleared, ticks shown |
| MSG-02 | Edit own message | **PASS (fixed)** | The menu now offers "Изменить"; the edit banner restores the text, saving updates the bubble and adds "изменено" |
| MSG-03 | Delete own message | **PASS (fixed)** | Delete removes the row and refreshes the count; `Store::delete_message` now recomputes the preview when the newest row goes away |
| MSG-04 | Action dialog reachability | **PASS (fixed)** | With edit history the dialog overflowed and "Удалить" was clipped; the action column now scrolls and Delete for all / Delete for me / Clear history are reachable |
| SAVED-01 | Saved Messages title | **PASS (fixed)** | Row and chat header show "Избранное" instead of the account name. Opening it from global search still passes the stored title (`FMNKD`) — minor cosmetic follow-up |
| SAVED-02 | Messages in the self chat are outgoing | **PASS (fixed)** | Telegram returns `out=false`; the storage layer and the session mark the self chat outgoing. Ticks and green bubbles now appear, Edit is offered, "Прочитать до этого сообщения" is gone; migration 20 backfills old rows and zeroes the counter |
| SEARCH-01 | Chat and message search | PASS | "Bumba" finds the chat row; the dedicated message screen finds "QA audit 0.1.14 msg1" in Saved Messages |
| THEME-01 | System / light / dark theme | PASS | Switched to dark and back; readable contrast, red accents preserved |
| GHOST-01 | Ghost switches and persistence | PARTIAL | Toggle works and is stored; the server effect (hiding online/read) needs a second client and was not verifiable. Reverted after the test |
| SET-01 | Data & diagnostics | PASS | Schema 20, 19 chats, 253 messages, 2 folders, server dialogs 18 / local 19, dialog sync COMPLETE, last full sync 02.12 22:54 |
| SET-02 | Downloads screen | PASS | Opens, shows transfer rows/empty state; retry/cancel wiring covered by JVM tests, no failed transfer was staged on the device |

### Media and profiles

| ID | Check | Result | Evidence |
|---|---|---|---|
| MEDIA-01 | Attach menu and photo picker | PARTIAL | Menu opens with Camera / Video note / Album / Video / File / Poll / Contact / Location / Emoji; photo picker was not driven end-to-end on the emulator |
| MEDIA-02 | Voice message | PASS | Recorded 9 s, sent, green bubble with waveform/play, status `sent`, media `audio/mp4` 81,941 B |
| MEDIA-03 | Video note (current CameraX pipeline) | PASS (functional) | 3.75 s recording → 512×512, H.264/AAC, 104,001 B, 3 s note, sent with ticks. Post-processing took ≈4 s for a 3.75 s clip (logcat 23:06:10 → 23:06:14). Known architectural defects are listed below and in `CAMERA_ARCHITECTURE.md` |
| STICK-01 | Sticker panel and send | **PARTIAL/FAIL** | Sets load but "Hot Cherry" took ≈6 s to paint and its tiles fall back to emoji glyphs (no static preview). A sent sticker is delivered (`application/x-tgsticker`, 8,244 B, status `sent`) but the message bubble shows a placeholder and does not animate: the bubble path uses `MediaThumbnail` only, the animated engine is not wired into message stickers |
| PROF-01 | Own profile | PASS | Name/premium, "В сети", phone/username rows, story entry; avatar opens a full-screen viewer |
| MUSIC-01/02 | Profile music + MediaSession | PASS | "OFFICE SONG — Kai Angel · 1:42" plays; `dumpsys media_session` reports `PLAYING`, metadata and position; pause works |
| PLUG-01 | Plugins screen | NOT TESTED | The installed plugin registry is empty and no fixture was installed; plugin APIs have JVM/Rust tests only |

### Stability and performance

| ID | Check | Result | Evidence |
|---|---|---|---|
| STAB-01 | Background/foreground, process restart | PASS | Repeated force-stop/launch cycles; no crash, data and drafts preserved |
| STAB-02 | Network loss/recovery | NOT TESTED | Not exercised in this session; simulator has no airplane-mode run |
| STAB-03 | Long-run memory / ANR | NOT TESTED | No 30-minute soak or device run |
| PERF-01 | Cold/warm start, PSS, jank | PASS (emulator) | Cold 802/755/799 ms, warm 183/141 ms, PSS 76,650 KiB, 27/86 janky frames (31.4%), p95 53 ms. Details in `docs/PERFORMANCE.md` |

### Root causes fixed in this session

* Dialog previews were copied from `message.text` only, so captions-less media
  showed "Нет сообщений". `ChatSummary` now carries the last message's media
  kind, resolved by a correlated lookup at read time (no schema change), and the
  UI localises it as Фото/Видео/Стикер/Голосовое сообщение/… A dialog page
  without its top message now preserves the cached preview instead of wiping it.
* Telegram keeps the last `messages.saveDraft` body. A successful send now saves
  an empty draft when this device had one, and the local draft is cleared only
  after delivery, so a failed send survives a restart.
* Deleting the newest message did not recompute the dialog preview;
  `Store::delete_message` now moves it back to the newest remaining row.
* Telegram reports `out=false` for the self chat. The session marks history,
  search and update rows outgoing; storage enforces the same invariant on every
  insert; migration 20 repairs cached rows and resets the self chat's unread.
  This restores ticks, Edit and correct read-until availability in Saved
  Messages.
* The message action dialog grew past the screen with edit history and clipped
  Delete; it is now vertically scrollable.
* A persisted user folder could be cleared by the pager's initial page emission
  before the strip scrolled to it, leaving the filter and the highlighted tab
  out of sync and hiding chats. The pager now ignores its first emission; the
  repository still restores the folder (covered by
  `ChatRepositoryFolderPersistenceTest`).

### Known issues not fixed

* Animated stickers (TGS) in message bubbles render as a placeholder; the panel
  also falls back to emoji glyphs when static previews fail. Needs the animated
  engine or a static-thumb download keyed by the message document.
* Opening Saved Messages from global search shows the stored title (`FMNKD`) in
  the chat header; the list row is correct.
* After opening/closing the sticker panel or keyboard, the chat list can keep
  its old anchor and show older messages; the newest message is present and
  reachable by scrolling.
* Camera pipeline defects: 4:3 recording + Media3 re-encode, lens switch stops
  the recording into segments, raw 4:3 fallback when the transform fails. A
  single-pass Camera2 + EGL + MediaCodec design is documented; implementation
  is next.
* Physical-device-only checks: camera focus/exposure/orientation, 120 Hz,
  Bluetooth/media output, Doze/battery, real A/V sync, second-client read sync,
  ANR/soak.
