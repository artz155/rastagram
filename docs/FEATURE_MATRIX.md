# Telegram feature matrix

Status of the standard Telegram Android surface in AyuRust. This is the working
checklist for "everything Telegram has", kept honest: ✅ implemented and built,
🟡 partially implemented, ❌ not yet, ⛔ not feasible without a different engine
(native VoIP / secret-chat crypto / Telegram-internal hooks).

## Accounts and onboarding
| Feature | Status |
|---|---|
| API id/hash setup and encrypted storage | ✅ |
| Phone + code + 2FA login, resend, flood wait | ✅ |
| Session persistence and logout | ✅ |
| Registration of a brand-new number | ❌ (`auth.signUp` not wired) |
| Multi-account switching | ✅ (account slots, isolated sessions/plugins) |
| Passcode / app lock | ✅ |
| Biometric unlock for the app lock | ✅ |
| Proxy (MTProto/SOCKS) | ✅ (validated proxy setting; Rust transport) |

## Chats
| Feature | Status |
|---|---|
| Dialog list, unread counts, muted state | ✅ (SYNC-03 cursor pages; 1000+ device run pending) |
| Full dialog history / archive pagination | 🟡 (cursor + cache-first implemented and unit-tested; real account verification pending) |
| Dialog search beyond the first page | ✅ (SQLite-wide title/preview LIKE; server-side dialog search not exposed) |
| Pinned chats, server pin order | ✅ |
| Folders with tab strip and unread badges | ✅ |
| Archive folder | ✅ |
| Pinned section + long-press actions (pin, mute, read, delete) | ✅ |
| Chat list swipe actions (right pin, left mute; toggle in Settings) | ✅ |
| Mute timers (1h/8h/2d/forever) | ✅ |
| New chat by @username | ✅ |
| Contact list and opening a contact | ✅ |
| Create group (contacts multi-select) | ✅ |
| Create channel (title + description) | ✅ |
| Invite by @username, participant search, invite link copying | ✅ |
| Kick/ban members, promote/demote admins | ✅ |
| Rename groups/channels, slow mode | ✅ |
| Chat export to JSON (share sheet) | ✅ |
| Secret chats | ⛔ (needs end-to-end crypto implementation) |

## Messages
| Feature | Status |
|---|---|
| Send text, replies, edit, delete, forward, copy | ✅ |
| Multi-select with bulk forward/delete, select all | ✅ |
| Scheduled send + list/cancel | ✅ |
| Pin/unpin message and pinned bar | ✅ |
| Reactions, chosen state, list of who reacted | ✅ |
| In-chat search with jump to message, jump to date | ✅ |
| Global server search merged with local | ✅ |
| Read receipts with Ghost Mode | ✅ (incoming read updates now update unread/outgoing state) |
| Cross-client read synchronization | 🟡 (read history/channel updates applied; dialog list refreshes per batch) |
| Typing indicators (sending and receiving) | ✅ |
| Text formatting (bold/italic/strike/code/links/mentions) | ✅ |
| Copy message link, share text to other apps | ✅ |
| Polls: create, display, vote | ✅ |
| Location sharing (coordinate fallback) | ✅ |
| Contact cards, live location | 🟡 (contact cards and static location; live location missing) |
| Inline bots, buttons, web pages preview | ✅ |

## Media
| Feature | Status |
|---|---|
| Photos: inline previews, viewer, camera capture, send | ✅ |
| Videos: previews, player, send | ✅ |
| Round video notes: record, zoom, lens switch, send | ✅ |
| Voice messages: record, inline playback, send | ✅ |
| Files/documents: download, open, send | ✅ |
| Stickers: recent picker, previews, send | ✅ (recent list + installed-set metadata persisted; thumbs cached) |
| Animated stickers (TGS/WebM playback) | ❌ (emoji/thumbnail fallback) |
| GIFs/animations | 🟡 (metadata + play as video) |
| Albums (up to 10 photos, grouped grid) | ✅ |
| Custom emoji in text | 🟡 (static inline thumbs; no TGS/WebM animation) |
| Emoji picker (7 categories, appends to the draft) | ✅ |
| Download manager / disk quota | ✅ (active/finished list, quota, oldest-first eviction) |
| Save photos/videos to gallery, files/audio to Downloads | ✅ |

## Stories
| Feature | Status |
|---|---|
| Rings, viewer, photo/video, auto-advance | ✅ |
| Ghost-aware read receipts | ✅ |
| Posting photo/video stories | ✅ |
| Reactions | ✅ |
| Story viewers list | ✅ (watchers and their reactions) |
| Story replies and comments | ❌ |

## People and profiles
| Feature | Status |
|---|---|
| Own profile, premium badge | ✅ |
| Edit own name/bio | ✅ |
| Other users' profile (name, @username, phone, bio, premium) | ✅ |
| Chat info screen (local data, mute/pin/delete) | ✅ |
| Avatars (profile photos), initials fallback | ✅ |
| Avatar history gallery (`photos.getUserPhotos`) | 🟡 (users only; paging + cache; channels/groups/video pending) |
| Local music card/player and playlists | ✅ (local files only) |
| Telegram profile music (`saved_music`) | 🟡 (read-only first page + playback; save/remove/reorder pending) |

## Safety and appearance
| Feature | Status |
|---|---|
| Ghost Mode: read receipts, typing, online, story views | ✅ |
| Anti-recall archive + deleted messages viewer | ✅ |
| Edited-message history | ✅ |
| Regex message filters | ✅ |
| Theme: system/light/dark, 7 accent palettes, 6 chat backgrounds | ✅ |
| Text size setting (4 steps) | ✅ |
| Custom themes, fonts, icon packs | ❌ (accent colour + wallpaper are built in) |
| Notifications with per-chat alerts, quick reply, muted skip | ✅ |
| Notification settings (master, preview, screen-off only, per-chat sound/vibration) | ✅ |
| Localisation | EN + RU (241 keys; chats, stories, settings, profiles, plugins, group/channel creation) |
| Settings backup and restore (local JSON) | ✅ |

## Calls and live features
| Feature | Status |
|---|---|
| Audio/video calls, group calls | ⛔ (state machines only; needs the native WebRTC/voip engine) |
| Live location | ❌ |
| Voice chats | ⛔ |

## Plugins
| Feature | Status |
|---|---|
| `.ayup` WASM sandbox, permissions, signatures | ✅ |
| Python `.py` plugins (Chaquopy, log/KV), exteraGram `BasePlugin` subset, bundled ping/server-status | ✅ |
| exteraGram `.elyx` metadata import | ✅ |
| Java/Xposed plugin API | ⛔ (Telegram Android classes do not exist here) |

## Deliberate non-goals
* Copying `TMessagesProj` wholesale would replace the Compose + Rust
  architecture; the matrix is closed feature by feature instead.
* Secret chats and calls require their own crypto/voip stacks and are not a UI
  task.
