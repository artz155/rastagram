# ADR 0005 — Single SQLite owner, denormalised dialogs, keyset paging

Status: accepted, implemented (2026-11-24)

## Context

Chat lists and history are the first place a Telegram client freezes. Typical
causes: joining the message table for every dialog, OFFSET pagination over large
tables, one connection per screen, and loading whole history into memory.

## Decision

* Exactly one `rusqlite` connection, owned by the Rust facade, serialized by a
  mutex; Kotlin never sees SQL.
* WAL, `synchronous=NORMAL`, 5 s busy timeout, 8 MB page cache.
* `chats` stores `last_message_preview`, `last_message_ts`, `unread_count`,
  `pinned`; the dialog list is a single index scan ordered by
  `(archived, pinned DESC, last_message_ts DESC, id DESC)`.
* Message history is keyset-paginated by `(chat_id, id DESC)` with `LIMIT n+1`;
  no OFFSET, no `COUNT(*)` in the hot path.
* Message insert is idempotent (`INSERT OR IGNORE`) and only moves the dialog
  preview forward in time; old history cannot rewrite the visible row.
* Media bytes are never stored in message rows; only metadata.
* Migrations are forward-only, transactional, guarded by `user_version`; opening
  a newer schema fails instead of corrupting it.

## Consequences

Positive: predictable query plans, bounded page cost, no DB work on UI thread,
duplicate updates are harmless.

Negative: denormalisation must be maintained carefully (insert/update/delete
paths); new read models require migrations. Tests cover these paths.

## Rejected alternatives

* Room in Kotlin: second SQLite owner, duplicated schema, harder to isolate
  plugins, and it moves storage into the managed runtime.
* One connection per feature: contention and WAL writer conflicts.
* Storing JSON documents per chat: poor ordering/indexing for the list.
