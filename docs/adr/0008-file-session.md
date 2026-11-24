# ADR 0008 — File-backed MTProto session instead of grammers' SQLite storage

Status: accepted, implemented (2026-11-24)

## Context

`grammers-session` offers `SqliteSession` behind its default `sqlite-storage`
feature. That storage uses `libsql`, which bundles its own SQLite amalgamation.
`ayu-storage` already uses `rusqlite` with the bundled SQLite. Linking both into
`libayu_ffi` produces hundreds of duplicate `sqlite3_*` symbols and the Android
build fails at link time.

## Decision

Disable `grammers-session/sqlite-storage` and implement `FileSession` in
`rust/ayu-mtproto`:

* the same `SessionData` fields (home DC, DC options, peer cache, update state)
  are serialized as JSON;
* writes are atomic (`.tmp` + rename) and happen only on session-state changes,
  not per message;
* the file lives in app-private storage; encryption at rest is a separate
  Stage 4 task.

## Consequences

Positive: one SQLite implementation in the binary, no symbol collision, no
libsql cross-compilation, easy to inspect and later encrypt.

Negative: JSON is larger than SQLite and rewrites the whole state on each
mutation; it also contains auth keys in plaintext until the encryption task is
done. A custom binary format or SQLCipher can replace the file without changing
the `Session` trait surface.

## Alternatives rejected

* Keep `SqliteSession` and drop `rusqlite`'s bundled SQLite: Android needs a
  bundled SQLite; system SQLite versions are not stable.
* Separate process for session storage: overkill for a few KiB of state and
  adds IPC to every auth-key read.
* Reuse `MemorySession` with ad-hoc serialization: no access to its internals
  and no persistence hook.
