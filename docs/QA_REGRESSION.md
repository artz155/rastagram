# QA regression — AyuRust

Environment unless stated otherwise: emulator `ayutest` (x86_64, API 35,
software GPU), release APK installed with `adb install -r` over the previous
version. Physical device is not available, so anything that requires real
hardware, a second client, or another account is marked BLOCKED rather than
PASS.

## 0.1.14 (versionCode 15), 2026-12-01

Build under test: `0.1.14 uni.apk`, versionCode 15, firstInstallTime
2026-11-25 preserved (update did not wipe authorization).

| ID | Area | Check | Result | Evidence |
|---|---|---|---|---|
| BOOT-01 | Startup | Update over 0.1.13 keeps session | PASS | `firstInstallTime=2026-11-25`, chat list shows 19 dialogs without re-login |
| BOOT-02 | Startup | Cold launch, no crash | PASS | `TotalTime 2058 ms`; no `FATAL EXCEPTION` in logcat |
| LIST-01 | Chat list | Full list renders, folders and counters | PASS | 19 rows, folders "Все/Пенисы/Каналы 16", unread badges |
| LIST-02 | Chat list | Preview text of media-only last message | **PASS (fixed)** | `Bumba live` now shows "Фото" (last message `media_kind=photo`, no caption), "Ви" shows "Документ". The kind is resolved from the cached last message at read time and localised; text previews still win. |
| LIST-03 | Chat list | Unread counter vs history | PASS (suspicion cleared) | Bumba live had unread=2 and 50 cached messages; after opening, unread cleared to 0 |
| DRAFT-01 | Messaging | Sending must not leave a cloud draft | **PASS (fixed)** | Before: after `sendText`, restart showed "Черновик: QA repro draft 2" and restored the sent text into the composer. After the fix: explicit empty `messages.saveDraft` on a successful send, restart shows the delivered message and an empty composer. |
| SAVED-01 | Chat list | Saved Messages named after the account | **PASS (fixed)** | Row and chat header now show "Избранное" instead of the own user's name (`FMNKD`). |
| CHAT-01 | Chat | Open channel, cached history | PASS | "Локальная история · загружено 50", messages and media placeholders render |
| CHAT-02 | Chat | Channel read-only composer | PASS | "В этом канале могут писать только администраторы" |
| MSG-01 | Messaging | Send to Saved Messages | PASS | "QA audit 0.1.14 msg1" delivered, stored with status `sent`, composer cleared |
| MSG-02 | Messaging | Edit own message | NOT TESTED yet | |
| MSG-03 | Messaging | Delete own message | NOT TESTED yet | |
| SEARCH-01 | Search | Global chat/message search | NOT TESTED yet | |
| SET-01 | Settings | Diagnostics / sync state | NOT TESTED yet | |
| SET-02 | Settings | Downloads | NOT TESTED yet | |
| UI-01 | Theme | Light/dark themes | NOT TESTED yet | |
| STICK-01 | Stickers | Panel, sets, send | NOT TESTED yet | |
| MEDIA-01 | Media | Photo attach + send | NOT TESTED yet | |
| MEDIA-02 | Media | Voice message record/send | NOT TESTED yet | |
| MEDIA-03 | Media | Video note record/send | NOT TESTED yet | |
| PROF-01 | Profiles | Own/other profile, avatar viewer | NOT TESTED yet | |
| MUSIC-01 | Music | Profile music playback | NOT TESTED yet | |
| PLUG-01 | Plugins | Plugin screen and settings | NOT TESTED yet | |
| GHOST-01 | Ghost mode | Toggle and persistence | NOT TESTED yet | |
| STAB-01 | Stability | Background/foreground, process restart | NOT TESTED yet | |
| STAB-02 | Stability | Network loss and recovery | NOT TESTED yet | |
| STAB-03 | Stability | Long-run memory / ANR | NOT TESTED yet | |

### Root cause notes

* LIST-02 (fixed): dialog previews were copied from `message.text` only, so a
  photo/video/voice/sticker/document without a caption fell back to "No
  messages yet". `ChatSummary` now carries `last_message_media_kind`, resolved
  from the cached last message by a correlated lookup in the chat queries (no
  schema change) and localised by the row. The same change preserves the cached
  preview when a dialog page omits its top message.
* DRAFT-01 (fixed): Telegram keeps the last `messages.saveDraft` body; the app
  assumed the server dropped it on send. A debounced save could also land while
  the send was in flight. A successful send now saves an empty draft when this
  device had saved one, and the local draft is cleared only after delivery.
* MSG-03 (fixed while testing LIST-02): deleting the newest message did not
  recompute the dialog preview; `Store::delete_message` now moves the preview
  back to the newest remaining row.
* SAVED-01 (fixed): the Saved Messages dialog was titled with the account's own
  name; the UI now uses the localised "Избранное".
