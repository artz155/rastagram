# Changelog

All notable changes to AyuRust. Versions follow `android/version.properties`;
the release script appends one patch version per build.

## 0.1.2 — 2026-11-30

### Fixed
- Incoming read-history and read-channel updates now update the cached chat
  counters and outgoing delivery ticks instead of waiting for a manual dialog
  sync.
- Opening a chat paints the cached SQLite page before the network request and
  keeps it visible when the fetch fails.
- Clearing a stale "mark as unread" flag no longer wipes a real unread backlog.
- Recent stickers are mirrored locally, so the picker paints known stickers
  before the server list arrives.

## Unreleased

### Added
- Profile avatar history and Telegram saved music are next on the master plan.

## 0.1.1 — 2026-11-30

### Added
- Local music library, playlists, profile music card and player screen.
- Editable plugin settings, bundled settings demo, live read receipts.
- QR login, multi-account slots, offline translation, custom emoji thumbnails,
  voice waveforms, sticker-set links, contact cards, channel statistics and
  download manager.
- AyuGram-inspired black/red shell, pixel icons and floating bottom navigation.
- Versioned release script and unique APK names.

### Changed
- SQLite v19 hot-path indexes, prepared statements and keyset pagination.
- Security hardening for PIN length handling, plugin zip extraction, session
  file races, send-hook permissions and intent titles.

## 0.1.0 — 2026-11-25

First signed test build with the Rust core, Compose shell, login, chats,
messages, media, stories, folders, notifications and plugin runtimes.
