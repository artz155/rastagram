# AyuRust master plan and current audit

Single queue for the autonomous stages. Statuses follow the master plan:
`MISSING`, `PARTIAL`, `IMPLEMENTED`, `TESTED`, `DEVICE_VERIFIED`, `BLOCKED`.
Only evidence in the repository or measurements on the emulator is accepted.

## Stage queue

| Stage | Status | Evidence / next action |
|---|---|---|
| A00 audit | DONE | This file + updated `FEATURE_MATRIX.md` |
| P00 profiling | PARTIAL | `docs/PERFORMANCE_REPORT.md`: 0.1.4 series cold p50 904 ms, warm p50 96 ms, PSS 38.3 MB; 0.1.7 smoke 885 ms; authorized-session PSS with chats/media/plugins not measurable (no logged-in session), so 38.3 MB is not final |
| SYNC-01 read sync | IMPLEMENTED | Rust read/channel/dialog updates + UniFFI read/message callbacks; Kotlin bounded `UpdateSignals` (256, DROP_OLDEST) + 3 burst/stream tests; adaptive reconcile (`SyncReconcilePolicy`) + 6 tests; no real two-client account |
| SYNC-02 folder sync | PARTIAL | `fetch_folders` + `folder_ids_for`; membership becomes complete only after SYNC-03 fetches every dialog |
| SYNC-02A folder UI | PARTIAL | Archive, user folders, pins, counters and local search work over loaded SQLite pages; server paging and search beyond the first pages depend on SYNC-03 |
| SYNC-03 full dialog pagination | IMPLEMENTED | Cursor pages for folder 0 + archive, per-page SQLite transaction, cache-first background loop, full-cache search, diagnostics, local keyset `loadMore`; Rust/JVM tests cover 0–10000 rows (including 5000), errors, resume, restart, concurrent guards and a new top chat during paging; 94/94 instrumentation includes 1000-row scroll-to-last; real account/device run pending; published in 0.1.10 |
| PERF-01 cache first | TESTED | `ChatOpenSequencer` + 4 JVM tests (slow/offline/rapid switch/cancel); ChatViewModel uses it; no on-device slow-network harness |
| PERF-02 Compose | PARTIAL | `RefreshCoalescer` (1 running + 1 trailing page read), chat fallback 2 s → 15 s, avatar `stat` cache, reply-preview map; emulator gfxinfo 27/86 janky (31.4%), p95 53 ms, draw-command bound under SwiftShader; device/Perfetto pending |
| PERF-03 Rust/SQLite/FFI | PARTIAL | v19 indexes, prepared statements, keyset paging; 100k-message bench missing |
| PERF-04 background | PARTIAL | foreground poll + update service; reconcile 60 s quiet / max 180 s under events; Doze/battery device run missing |
| MEDIA-01 cache/downloads | IMPLEMENTED | quota + registry; cancel from the message menu, cancelled rows on chat close, one-tap retry from Downloads (one-shot queue), `file_reference` refresh + single retry in `download_media`; physical-device verification pending |
| ANIM-01 animated engine | PARTIAL | shared format/scheduler/engine for TGS (Lottie) and opaque WebM (ExoPlayer pool 3), RAM 24 MB, visible-only decoding; full TGS/WebM sticker + custom-emoji download; WebM alpha unsupported |
| EMOJI-01 custom emoji | PARTIAL | static fallback + full TGS/WebM download/render; emoji picker with categories/search wired into draft; custom-emoji entity insertion pending |
| STICKER-01 sticker speed | PARTIAL | panel/cache/preview and send work (TGS 8,244 B delivered); the set takes ≈6 s to paint, tiles fall back to emoji glyphs and message bubbles show a placeholder (no animated/static bubble render). Next: download a static thumb keyed by the message document or wire the animated engine into `MessageBubble` |
| UI-00 design system | PARTIAL | black/red theme, PixelIcon, floating bar; not all screens use it |
| UI-01 home | IMPLEMENTED | chat list, segmented folders, seamless rows, red square FAB, drawer, composer match the AyuGram reference; emulator screenshots; physical-device pass pending |
| PROFILE-01 profiles | PARTIAL | user/group/channel info, shared media; birthday/gifts/pinned stories missing |
| PROFILE-02 avatar history | PARTIAL | users-only `photos.getUserPhotos` gallery, paging + cache; video avatars implemented; channels/groups history unsupported by layer 233 API |
| MUSIC-01 Telegram music | IMPLEMENTED | read-only list + save/remove/reorder (`account.saveMusic`), privacy key, file_reference refresh; JVM/Rust tests; device pass pending |
| MUSIC-02 unified player | IMPLEMENTED | MediaSessionService + `SimpleBasePlayer` over the existing controller, notification/lockscreen/seek; compile+logic only, device pass pending |
| UI-02 conversations | PARTIAL | functional bubbles; empty-frame/receipt repaint issues remain |
| UI-03 animations/120 Hz | PARTIAL | refresh mode + AyuMotion; real 120 FPS not proven |
| MEDIA-02 media/stories | PARTIAL | photo/video/stories done; cancellation/recovery gaps |
| CAM-01 video notes | PARTIAL | current CameraX 4:3 segments + Media3 re-encode; raw 4:3 fallback violates the note shape; lens switch stops recording. Architecture decision for the single-pass Camera2+EGL+MediaCodec pipeline in `docs/CAMERA_ARCHITECTURE.md`; implementation staged, no device measurements yet |
| LIPSYNC-01 music notes | PLANNED | depends on CAM-01; AudioPlaybackCapture with user consent, mic/music mix before AAC; no screen capture |
| FEATURE-01 parity | PARTIAL | see feature matrix |
| PLUGIN-01 plugins | PARTIAL | Python/WASM, editable settings, hooks; remaining API isolated |
| SECURITY-01 | PARTIAL | PIN throttle with persisted backoff + SAF byte caps + late-response generation tokens; 0 lint errors, unit tests; physical reboot/clock test pending |
| BUILD-01 versioning | DONE | `android/version.properties`, `scripts/build-release.ps1` |
| BUILD-02 APK | PARTIAL | 0.1.10 universal 95,284,773 B / arm 54,208,925 B / x86 56,568,176 B, versionCode 11, signed; names `<version> uni|arm|x86.apk`; 0.1.9 → 0.1.10 update kept `firstInstallTime`/data; debug-package update in `Desktop\AyuRust-debug-update\0.1.10 debug-update.apk`; physical-device session test pending |
| QA-01 regressions | PARTIAL | Rust 353 (core 40, storage 54, ffi 41, mtproto 166, plugins 42, wasm 10), JVM core:data 91 / core:ui 16 / chats 674 / app 322, instrumentation 95/95, lint 0; emulator audit of 0.1.15 fixes in `docs/QA_REGRESSION.md`, perf in `docs/PERFORMANCE.md`; physical install/update and a second client still pending |
| QA-02 AyuGram comparison | BLOCKED | physical device and owner's build required |

## A00 subsystem audit

| Area | Status | Implementation | Tests / evidence | Remaining |
|---|---|---|---|---|
| Read markers / unread sync | TESTED | `rust/ayu-mtproto/src/lib.rs` `RemoteUpdate::ReadHistory`; `ayu-ffi` apply; `store.rs` read methods | `read_updates_map_to_history_events`, `read_receipts_update_message_status_and_unread`; 92/92 instrumentation | open-chat repaint polls at typing cadence; folder counters still batch refresh |
| Cache-first history | IMPLEMENTED | `ChatViewModel.loadInitial` + background fetch | JVM suite; release smoke | dedicated slow/offline/fast-switch tests |
| Multi-account | IMPLEMENTED | `app/account/*`, slot-isolated sessions/KV | account tests, security boundary tests | live switch on device |
| Plugins | PARTIAL | `ayu_host.py`, `PluginRepository`, WASM runtime | Python settings/archive/lifecycle tests | non-send hooks, CPython isolation |
| Media cache/downloads | PARTIAL | `AvatarStore`, `StickerThumbCache`, `DownloadRegistry`, `storage` quota | download list tests, harness | retry/cancel/file_reference refresh |
| Music | PARTIAL | local player + read-only Telegram saved music | 7 JVM music tests, profile section test | save/remove/reorder, privacy, MediaSession |
| Profiles | PARTIAL | profile/info/shared media + user avatar-history gallery | UI tests | group/channel history, gifts, birthday, pinned stories |
| Calls | BLOCKED | pure call/group state machines only | 36 unit tests | signaling + WebRTC engine |
| Design | PARTIAL | theme, icon set, floating navigation | design harness | full screen-by-screen parity |
| Security | PARTIAL | PIN, sessions, plugin ZIP, intents | audit report + tests | PIN throttle, SAF streaming, late-response races |

## Current implementation notes

- Read updates are drained by the existing `telegram_poll_updates` loop. A
  server read receipt now marks cached outgoing messages read; inbox/channel
  updates replace the unread counter with the server's authoritative
  `still_unread_count`; dialog unread marks are folded into the existing badge.
- History opening now reads SQLite first, then fetches the server page in the
  background. A failed fetch leaves the cached page visible and does not mark
  the history as exhausted.
- Physical-device claims are intentionally absent: only the emulator is
  available in this environment.
