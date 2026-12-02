//! Forward-only schema migrations.
//!
//! Every migration is applied inside one transaction together with the
//! `user_version` bump. A failed migration leaves the database at the previous
//! version, so the next start retries instead of running against a half-applied
//! schema.

use rusqlite::Connection;

use crate::error::StorageResult;

pub const SCHEMA_VERSION: i64 = 20;

const MIGRATION_1: &str = r#"
CREATE TABLE IF NOT EXISTS chats (
    id                   INTEGER PRIMARY KEY,
    kind                 TEXT    NOT NULL,
    title                TEXT    NOT NULL DEFAULT '',
    last_message_preview TEXT    NOT NULL DEFAULT '',
    last_message_ts      INTEGER NOT NULL DEFAULT 0,
    unread_count         INTEGER NOT NULL DEFAULT 0,
    pinned               INTEGER NOT NULL DEFAULT 0,
    muted                INTEGER NOT NULL DEFAULT 0,
    archived             INTEGER NOT NULL DEFAULT 0,
    avatar_color         INTEGER NOT NULL DEFAULT 0,
    updated_at           INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_chats_dialog_order
    ON chats (archived, pinned DESC, last_message_ts DESC, id DESC);

CREATE TABLE IF NOT EXISTS messages (
    chat_id     INTEGER NOT NULL REFERENCES chats (id) ON DELETE CASCADE,
    id          INTEGER NOT NULL,
    sender_id   INTEGER,
    sent_at     INTEGER NOT NULL,
    text        TEXT    NOT NULL DEFAULT '',
    outgoing    INTEGER NOT NULL DEFAULT 0,
    status      TEXT    NOT NULL DEFAULT 'sent',
    reply_to    INTEGER,
    media_id    TEXT,
    media_kind  TEXT,
    media_size  INTEGER,
    media_mime  TEXT,
    PRIMARY KEY (chat_id, id)
) WITHOUT ROWID;

-- Keyset pagination for one chat: (chat_id, id DESC) is served by the primary
-- key scanned backwards, but the explicit index keeps plans stable.
CREATE INDEX IF NOT EXISTS idx_messages_chat_id_desc
    ON messages (chat_id, id DESC);

CREATE INDEX IF NOT EXISTS idx_messages_media
    ON messages (media_id) WHERE media_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS settings (
    key        TEXT PRIMARY KEY,
    value      TEXT NOT NULL,
    updated_at INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS plugin_kv (
    plugin_id TEXT NOT NULL,
    key       TEXT NOT NULL,
    value     TEXT NOT NULL,
    PRIMARY KEY (plugin_id, key)
) WITHOUT ROWID;

CREATE TABLE IF NOT EXISTS accounts (
    id         INTEGER PRIMARY KEY,
    user_id    INTEGER,
    dc_id      INTEGER NOT NULL DEFAULT 0,
    phone      TEXT,
    authorized INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL DEFAULT 0
);
"#;

pub fn migrate(conn: &mut Connection) -> StorageResult<i64> {
    // BEGIN IMMEDIATE serialises the version check with the writers, so two
    // connections cannot both apply the same ALTER (v2 is not idempotent).
    let tx = conn.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
    let mut version: i64 = tx.query_row("PRAGMA user_version", [], |row| row.get(0))?;
    if version > SCHEMA_VERSION {
        return Err(crate::StorageError::InvalidData(format!(
            "database schema {version} is newer than supported {SCHEMA_VERSION}"
        )));
    }
    if version < 1 {
        tx.execute_batch(MIGRATION_1)?;
        tx.pragma_update(None, "user_version", 1)?;
        version = 1;
    }
    if version < 2 {
        // Needed to order same-second messages by server id instead of
        // overwriting the dialog preview with an older backfilled message.
        tx.execute_batch(
            "ALTER TABLE chats ADD COLUMN last_message_id INTEGER NOT NULL DEFAULT 0;

             UPDATE chats
             SET last_message_id = COALESCE(
                 (SELECT MAX(m.id) FROM messages m
                  WHERE m.chat_id = chats.id AND m.sent_at = chats.last_message_ts),
                 0)
             WHERE last_message_id = 0 AND last_message_ts > 0;

             DROP INDEX IF EXISTS idx_chats_dialog_order;
             CREATE INDEX idx_chats_dialog_order
                 ON chats (archived, pinned DESC, last_message_ts DESC,
                           last_message_id DESC, id DESC);",
        )?;
        tx.pragma_update(None, "user_version", 2)?;
        version = 2;
    }
    if version < 3 {
        // Media metadata needed to lay out bubbles before any bytes arrive:
        // aspect ratio, duration and the original document name. `pin_order`
        // mirrors the server's pinned-dialog order instead of guessing from
        // timestamps.
        tx.execute_batch(
            "ALTER TABLE messages ADD COLUMN media_width INTEGER;
             ALTER TABLE messages ADD COLUMN media_height INTEGER;
             ALTER TABLE messages ADD COLUMN media_duration INTEGER;
             ALTER TABLE messages ADD COLUMN media_name TEXT;
             ALTER TABLE chats ADD COLUMN pin_order INTEGER NOT NULL DEFAULT 0;

             DROP INDEX IF EXISTS idx_chats_dialog_order;
             CREATE INDEX idx_chats_dialog_order
                 ON chats (archived, pinned DESC, pin_order ASC,
                           last_message_ts DESC, last_message_id DESC, id DESC);",
        )?;
        tx.pragma_update(None, "user_version", 3)?;
        version = 3;
    }
    if version < 4 {
        // Dialog folders are a server-side concept. The definitions are cached
        // so the tab strip renders before the first network round-trip, and
        // membership is resolved during sync into a comma-separated id list,
        // which keeps the list query index-friendly without a join table.
        tx.execute_batch(
            "ALTER TABLE chats ADD COLUMN folder_ids TEXT NOT NULL DEFAULT '';

             CREATE TABLE IF NOT EXISTS dialog_folders (
                 id         INTEGER PRIMARY KEY,
                 title      TEXT    NOT NULL DEFAULT '',
                 emoticon   TEXT,
                 sort_order INTEGER NOT NULL DEFAULT 0
             );",
        )?;
        tx.pragma_update(None, "user_version", 4)?;
        version = 4;
    }
    if version < 5 {
        // Anti-recall and edit tracking. Deleted messages stay in the table
        // with a flag, and every edit keeps the previous text so the history
        // survives a restart.
        tx.execute_batch(
            "ALTER TABLE messages ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0;
             ALTER TABLE messages ADD COLUMN edited INTEGER NOT NULL DEFAULT 0;

             CREATE TABLE IF NOT EXISTS message_edits (
                 chat_id   INTEGER NOT NULL,
                 message_id INTEGER NOT NULL,
                 text      TEXT    NOT NULL,
                 edited_at INTEGER NOT NULL,
                 PRIMARY KEY (chat_id, message_id, edited_at)
             ) WITHOUT ROWID;",
        )?;
        tx.pragma_update(None, "user_version", 5)?;
        version = 5;
    }
    if version < 6 {
        // Aggregated reactions, encoded as `emoticon<US>count<US>chosen<RS>...`
        // so the chat list and bubbles can render chips without a join table.
        tx.execute_batch("ALTER TABLE messages ADD COLUMN reactions TEXT NOT NULL DEFAULT '';")?;
        tx.pragma_update(None, "user_version", 6)?;
        version = 6;
    }
    if version < 7 {
        // Inline keyboards from bots, stored as JSON: `[]` means "no keyboard".
        tx.execute_batch("ALTER TABLE messages ADD COLUMN markup TEXT NOT NULL DEFAULT '';")?;
        tx.pragma_update(None, "user_version", 7)?;
        version = 7;
    }
    if version < 8 {
        // Server-side formatting (bold, links, code) as JSON.
        tx.execute_batch("ALTER TABLE messages ADD COLUMN entities TEXT NOT NULL DEFAULT '';")?;
        tx.pragma_update(None, "user_version", 8)?;
        version = 8;
    }
    if version < 9 {
        // Persistent bot reply keyboard carried by a message, as JSON.
        tx.execute_batch(
            "ALTER TABLE messages ADD COLUMN reply_keyboard TEXT NOT NULL DEFAULT '';",
        )?;
        tx.pragma_update(None, "user_version", 9)?;
        version = 9;
    }
    if version < 10 {
        // "Forwarded from" header, without resolving the source peer.
        tx.execute_batch(
            "ALTER TABLE messages ADD COLUMN forward_name TEXT;
             ALTER TABLE messages ADD COLUMN forward_id INTEGER;",
        )?;
        tx.pragma_update(None, "user_version", 10)?;
        version = 10;
    }
    if version < 11 {
        // Spoiler photos/videos are blurred until tapped.
        tx.execute_batch(
            "ALTER TABLE messages ADD COLUMN media_spoiler INTEGER NOT NULL DEFAULT 0;",
        )?;
        tx.pragma_update(None, "user_version", 11)?;
        version = 11;
    }
    if version < 12 {
        // Rebuild `message_edits` with a stable revision key. Consecutive edits
        // share the server timestamp (`message.date()`), so the old
        // (chat_id, message_id, edited_at) primary key silently dropped the
        // second revision. Existing text revisions are copied as-is; their
        // media id is unknown (NULL).
        tx.execute_batch(
            "CREATE TABLE message_edits_v12 (
                 revision_id INTEGER PRIMARY KEY,
                 chat_id     INTEGER NOT NULL,
                 message_id  INTEGER NOT NULL,
                 text        TEXT    NOT NULL,
                 edited_at   INTEGER NOT NULL,
                 media_id    TEXT
             );
             INSERT INTO message_edits_v12 (chat_id, message_id, text, edited_at)
                 SELECT chat_id, message_id, text, edited_at FROM message_edits;
             DROP TABLE message_edits;
             ALTER TABLE message_edits_v12 RENAME TO message_edits;
             CREATE INDEX idx_message_edits_message
                 ON message_edits (chat_id, message_id, edited_at);",
        )?;
        tx.pragma_update(None, "user_version", 12)?;
        version = 12;
    }
    if version < 13 {
        // Sender names arrive with the message itself; keeping them locally
        // means group authors stay visible when the chat is opened offline.
        tx.execute_batch("ALTER TABLE messages ADD COLUMN sender_name TEXT;")?;
        tx.pragma_update(None, "user_version", 13)?;
        version = 13;
    }
    if version < 14 {
        // Retention must count from the recall, not from the original send date:
        // an old message deleted yesterday should live its full window.
        // Recalled rows written before this column fall back to `sent_at`.
        tx.execute_batch("ALTER TABLE messages ADD COLUMN deleted_at INTEGER;")?;
        tx.pragma_update(None, "user_version", 14)?;
        version = 14;
    }
    if version < 15 {
        // Link previews ("web pages") of text messages. Four nullable columns
        // keep the bubble self-contained offline; media and polls keep their
        // own columns and never fill these.
        tx.execute_batch(
            "ALTER TABLE messages ADD COLUMN web_title TEXT;
             ALTER TABLE messages ADD COLUMN web_description TEXT;
             ALTER TABLE messages ADD COLUMN web_url TEXT;
             ALTER TABLE messages ADD COLUMN web_site TEXT;",
        )?;
        tx.pragma_update(None, "user_version", 15)?;
        version = 15;
    }
    if version < 16 {
        // Three non-downloadable media kinds: a phone card, a dice throw and a
        // static pin or venue. Nullable columns keep older rows "no card" and
        // leave the download/media fields untouched.
        tx.execute_batch(
            "ALTER TABLE messages ADD COLUMN contact_phone TEXT;
             ALTER TABLE messages ADD COLUMN contact_first TEXT;
             ALTER TABLE messages ADD COLUMN contact_last TEXT;
             ALTER TABLE messages ADD COLUMN contact_user_id INTEGER;
             ALTER TABLE messages ADD COLUMN dice_emoticon TEXT;
             ALTER TABLE messages ADD COLUMN dice_value INTEGER;
             ALTER TABLE messages ADD COLUMN geo_lat REAL;
             ALTER TABLE messages ADD COLUMN geo_long REAL;
             ALTER TABLE messages ADD COLUMN geo_title TEXT;
             ALTER TABLE messages ADD COLUMN geo_address TEXT;",
        )?;
        tx.pragma_update(None, "user_version", 16)?;
        version = 16;
    }
    if version < 17 {
        // The kind of the attachment that was current at revision time, so the
        // edit history can say "photo"/"video"/"file" instead of only showing
        // text. Rows written before this migration keep NULL: their media id
        // is known but the kind cannot be recovered offline.
        tx.execute_batch("ALTER TABLE message_edits ADD COLUMN media_kind TEXT;")?;
        tx.pragma_update(None, "user_version", 17)?;
        version = 17;
    }
    if version < 18 {
        // Voice/audio waveform: 5-bit amplitudes (0..=31) from
        // `documentAttributeAudio.waveform`, stored as a BLOB so the bubble can
        // draw the bars offline. Rows written before this migration keep NULL
        // and the UI falls back to a flat placeholder.
        tx.execute_batch("ALTER TABLE messages ADD COLUMN media_waveform BLOB;")?;
        tx.pragma_update(None, "user_version", 18)?;
        version = 18;
    }
    if version < 19 {
        // Two hot-path indexes, added after `EXPLAIN QUERY PLAN` showed a full
        // chat scan plus a temporary sort without them:
        //
        // * `chat_sent_at` serves "jump to date"
        //   (`message_id_at_or_before`) and the preview recompute after a
        //   history delete: both look for the newest row of one chat ordered by
        //   `sent_at`, which the primary key (chat_id, id) cannot answer.
        // * `deleted` is partial: anti-recall keeps recalled rows in `messages`,
        //   so the deleted-messages screen and the retention prune would
        //   otherwise scan the whole table. Live rows are not in the index, so
        //   the normal insert path pays nothing for it.
        tx.execute_batch(
            "CREATE INDEX IF NOT EXISTS idx_messages_chat_sent_at
                 ON messages (chat_id, sent_at DESC, id DESC);

             CREATE INDEX IF NOT EXISTS idx_messages_deleted
                 ON messages (sent_at DESC, id DESC) WHERE deleted = 1;",
        )?;
        tx.pragma_update(None, "user_version", 19)?;
        version = 19;
    }
    if version < 20 {
        // Messages in Saved Messages were stored as incoming because Telegram
        // does not set the `out` flag in the self chat. They are written by this
        // account, so edit/delivery rules must see them as outgoing; the self
        // chat also never has unread messages.
        tx.execute_batch(
            "UPDATE messages SET outgoing = 1
             WHERE chat_id IN (SELECT id FROM chats WHERE kind = 'saved');

             UPDATE chats SET unread_count = 0 WHERE kind = 'saved';",
        )?;
        tx.pragma_update(None, "user_version", 20)?;
        version = 20;
    }
    tx.commit()?;
    Ok(version)
}
