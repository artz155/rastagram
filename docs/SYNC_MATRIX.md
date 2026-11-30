# Sync matrix

Server-to-UI synchronization stages. Statuses are evidence-based: a stage is
`IMPLEMENTED` only when the code path exists end to end, `TESTED` when the
listed automated tests cover it, and `DEVICE_VERIFIED` only after a real
account/device run. `BLOCKED` names what is missing.

| Stage | Status | Scope | Evidence / next action |
|---|---|---|---|
| SYNC-01 read sync | IMPLEMENTED | `messages.readHistory`, channel read history, dialog unread marks → SQLite → UniFFI callbacks → Kotlin flows | Rust mapping + 3 `UpdateSignals` burst tests + 6 adaptive-reconcile tests; real two-client verification still pending |
| SYNC-02 dialog folders | PARTIAL | `messages.getDialogFilters`, archive membership, per-folder included/excluded peers | `fetch_folders` + `folder_ids_for` are implemented; membership is only complete after SYNC-03 has fetched every dialog |
| SYNC-02A folder UI | PARTIAL | All chats, archive, user folders, pinned order, counters, search | UI filters the loaded SQLite pages; server pagination and cross-folder search outside the first pages are the current gap |
| SYNC-03 full dialog pagination | IMPLEMENTED | `messages.getDialogs` cursor pages for folder 0 and archive, server count, resumable cursor, cache-first UI | Unit-tested for 0/99/100/101/200/1000/10000 rows, mid/beyond errors, resume, restart, dedup and canceled/repeated loops; device account run pending |

## SYNC-03 invariants

1. A page is requested with the TL `offset_date` / `offset_id` /
   `offset_peer` pair taken from the last row of the previous page; pages are
   never restarted from the top during one synchronization.
2. `exclude_pinned` becomes true after the first page in the underlying
   iterator; global pins are fetched separately and are not duplicated into the
   regular page.
3. Archive uses raw `messages.getDialogs` with `folder_id = 1`. It is not the
   same namespace as `DialogFilter.id` from `messages.getDialogFilters`.
4. A network failure preserves the already committed SQLite rows and leaves
   the cursor resumable. It never sets `endReached`.
5. Duplicate peers are deduplicated by the stable dialog id; the server count
   and SQLite count are separate diagnostics.
6. The initial screen reads SQLite immediately; the page loop runs in the
   background and applies each page in one transaction.
7. After a complete pass the periodic sync uses updates plus a cheap first-page
   refresh. A full pass is repeated only after an explicit recovery, account
   switch, or stale-cache policy, not every 60 seconds.
8. User folders are computed from the complete dialog set plus
   `folder_ids_for`; a folder must not be limited to the first global page.

## Telegram API limits

- `messages.getDialogs` returns at most 100 dialogs per request (server may
  return fewer); `limit` is clamped to that bound.
- `DialogsSlice.count` is the account-wide total for the requested folder when
  available; `Dialogs` is a complete small result.
- Archive is folder id `1`; custom folders use filter ids returned by
  `messages.getDialogFilters` (1 is reserved for the archive and is not a
  user filter).
- A server `FLOOD_WAIT` must be surfaced as a retryable error, not as an empty
  or complete list.
