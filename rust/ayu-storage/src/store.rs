use std::path::Path;

use ayu_core::model::{
    ChatKind, ChatSummary, ContactCard, DiceRoll, FolderSummary, GeoPlace, InlineButton, MediaKind,
    MediaRef, Message, MessageEntity, MessagePage, MessageStatus, Reaction, ReplyButton,
    WebPagePreview,
};
use rusqlite::{params, Connection, OptionalExtension, Row, TransactionBehavior};
use std::time::Duration;

use crate::error::{StorageError, StorageResult};
use crate::migrations;

/// One stored edit revision.
///
/// `media_id`/`media_kind` describe the attachment that was current *before*
/// the edit. They are set for every revision of a message that had media at
/// revision time — including text edits with a photo — and are `None` for
/// text-only messages. Rows written before schema v12 have no media id, and
/// rows written before v17 have no media kind (the id is known, the kind is
/// not recoverable offline).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EditedRevision {
    pub edited_at: i64,
    pub text: String,
    pub media_id: Option<String>,
    pub media_kind: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct StoreStats {
    pub schema_version: i64,
    pub chats: i64,
    pub messages: i64,
    pub database_bytes: i64,
    pub settings: i64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct MessageSearchHit {
    pub chat_title: String,
    pub message: Message,
}

/// Sole owner of the SQLite connection. Not `Sync`: the FFI facade serialises
/// access on a dedicated dispatcher. This is deliberate вЂ” a single writer keeps
/// SQLite contention at zero.
pub struct Store {
    conn: Connection,
    schema_version: i64,
}

/// One dialog as produced by a server sync page. `folder_ids = None` means the
/// folder definitions were unavailable and the cached membership must survive.
#[derive(Debug, Clone)]
pub struct DialogSyncRow {
    pub chat: ChatSummary,
    pub folder_ids: Option<Vec<i64>>,
    pub message: Option<Message>,
}

/// Stable position in the chat list for keyset paging.
///
/// Pinned chats are always the first few rows and are loaded by offset; this
/// cursor only describes the non-pinned tail, where new chats can be inserted
/// above a page while the user is scrolling.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct DialogCursor {
    pub last_message_ts: i64,
    pub last_message_id: i64,
    pub id: i64,
}

impl From<&ChatSummary> for DialogCursor {
    fn from(chat: &ChatSummary) -> Self {
        Self {
            last_message_ts: chat.last_message_ts,
            last_message_id: chat.last_message_id,
            id: chat.id,
        }
    }
}

impl Store {
    pub fn open(path: &Path) -> StorageResult<Self> {
        if let Some(parent) = path.parent() {
            if !parent.as_os_str().is_empty() {
                std::fs::create_dir_all(parent)?;
            }
        }
        let conn = Connection::open(path)?;
        Self::from_connection(conn)
    }

    /// In-memory database used by tests and by the "no local data yet" startup
    /// path. Never used for a real account.
    pub fn open_in_memory() -> StorageResult<Self> {
        Self::from_connection(Connection::open_in_memory()?)
    }

    fn from_connection(mut conn: Connection) -> StorageResult<Self> {
        conn.busy_timeout(Duration::from_secs(5))?;
        // `PRAGMA journal_mode = WAL` needs an exclusive moment. Two processes
        // (e.g. activity + worker) or threads can open the same file at once;
        // SQLite reports BUSY immediately for this pragma on some platforms even
        // with a busy timeout. Retry briefly instead of failing startup.
        let deadline = std::time::Instant::now() + Duration::from_secs(10);
        loop {
            match Self::prepare(&mut conn) {
                Ok(schema_version) => {
                    return Ok(Self {
                        conn,
                        schema_version,
                    })
                }
                Err(error) if is_busy(&error) && std::time::Instant::now() < deadline => {
                    std::thread::sleep(Duration::from_millis(25));
                }
                Err(error) => return Err(error),
            }
        }
    }

    fn prepare(conn: &mut Connection) -> StorageResult<i64> {
        // The store runs ~25 distinct statements (dialog page, message page,
        // insert, edit, unread, plugin KV, maintenance); the rusqlite default of
        // 16 entries would evict and re-parse them in a loop.
        conn.set_prepared_statement_cache_capacity(64);
        // `execute_batch` also accepts pragmas that return a row.
        conn.execute_batch(
            "PRAGMA journal_mode = WAL;
             PRAGMA synchronous = NORMAL;
             PRAGMA temp_store = MEMORY;
             PRAGMA foreign_keys = ON;
             PRAGMA cache_size = -8192;",
        )?;
        migrations::migrate(conn)
    }

    pub fn schema_version(&self) -> i64 {
        self.schema_version
    }

    /// Cheap consistency check used by the diagnostics screen and after a
    /// suspected crash. Not run on every start: `quick_check` scans pages.
    pub fn quick_check(&self) -> StorageResult<bool> {
        let result: String = self
            .conn
            .query_row("PRAGMA quick_check", [], |row| row.get(0))?;
        Ok(result == "ok")
    }

    pub fn stats(&self) -> StorageResult<StoreStats> {
        let chats = self.count("chats")?;
        let messages = self.count("messages")?;
        let settings = self.count("settings")?;
        let page_count: i64 = self
            .conn
            .query_row("PRAGMA page_count", [], |row| row.get(0))?;
        let page_size: i64 = self
            .conn
            .query_row("PRAGMA page_size", [], |row| row.get(0))?;
        Ok(StoreStats {
            schema_version: self.schema_version,
            chats,
            messages,
            database_bytes: page_count.saturating_mul(page_size),
            settings,
        })
    }

    fn count(&self, table: &str) -> StorageResult<i64> {
        // `table` is a compile-time literal from this module only.
        let sql = format!("SELECT COUNT(*) FROM {table}");
        Ok(self.conn.query_row(&sql, [], |row| row.get(0))?)
    }

    // ---------------------------------------------------------------- chats

    pub fn upsert_chat(&mut self, chat: &ChatSummary, updated_at: i64) -> StorageResult<()> {
        upsert_chat_conn(&self.conn, chat, updated_at)
    }

    pub fn chat(&self, id: i64) -> StorageResult<Option<ChatSummary>> {
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, kind, title, last_message_preview, last_message_ts, last_message_id,
                    unread_count, pinned, muted, archived, avatar_color, folder_ids,
                    (SELECT m.media_kind FROM messages m
                     WHERE m.chat_id = chats.id AND m.id = chats.last_message_id)
             FROM chats WHERE id = ?1",
        )?;
        let chat = stmt.query_row(params![id], map_chat).optional()?;
        chat.transpose()
    }

    /// One indexed query, no joins. `offset` paging is acceptable because the
    /// dialog list is small (thousands at most) and the index covers ordering.
    pub fn list_dialogs(
        &self,
        archived: bool,
        offset: u32,
        limit: u32,
    ) -> StorageResult<Vec<ChatSummary>> {
        let limit = limit.clamp(1, 200) as i64;
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, kind, title, last_message_preview, last_message_ts, last_message_id,
                    unread_count, pinned, muted, archived, avatar_color, folder_ids,
                    (SELECT m.media_kind FROM messages m
                     WHERE m.chat_id = chats.id AND m.id = chats.last_message_id)
             FROM chats
             WHERE archived = ?1
             ORDER BY pinned DESC, pin_order ASC, last_message_ts DESC,
                      last_message_id DESC, id DESC
             LIMIT ?2 OFFSET ?3",
        )?;
        let rows = stmt.query_map(params![archived as i64, limit, offset as i64], map_chat)?;
        let mut result = Vec::with_capacity(limit as usize);
        for row in rows {
            result.push(row??);
        }
        Ok(result)
    }

    /// Keyset page of non-pinned dialogs after [cursor].
    ///
    /// Pinned dialogs are always ahead of this cursor. A new chat inserted at
    /// the top of the list while the user scrolls therefore cannot shift the
    /// page or produce a duplicate, unlike `LIMIT/OFFSET`.
    pub fn list_dialogs_after(
        &self,
        archived: bool,
        cursor: DialogCursor,
        limit: u32,
    ) -> StorageResult<Vec<ChatSummary>> {
        let limit = limit.clamp(1, 200) as i64;
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, kind, title, last_message_preview, last_message_ts, last_message_id,
                    unread_count, pinned, muted, archived, avatar_color, folder_ids,
                    (SELECT m.media_kind FROM messages m
                     WHERE m.chat_id = chats.id AND m.id = chats.last_message_id)
             FROM chats
             WHERE archived = ?1 AND pinned = 0 AND (
                   last_message_ts < ?2
                   OR (last_message_ts = ?2 AND last_message_id < ?3)
                   OR (last_message_ts = ?2 AND last_message_id = ?3 AND id < ?4)
             )
             ORDER BY last_message_ts DESC, last_message_id DESC, id DESC
             LIMIT ?5",
        )?;
        let rows = stmt.query_map(
            params![
                archived as i64,
                cursor.last_message_ts,
                cursor.last_message_id,
                cursor.id,
                limit
            ],
            map_chat,
        )?;
        let mut result = Vec::with_capacity(limit as usize);
        for row in rows {
            result.push(row??);
        }
        Ok(result)
    }

    pub fn count_dialogs(&self) -> StorageResult<i64> {
        Ok(self
            .conn
            .query_row("SELECT COUNT(*) FROM chats", [], |row| row.get(0))?)
    }

    /// Applies one server dialog page in a single transaction: rows, last
    /// messages, folder memberships, and (on the first page) the pinned order
    /// and folder definitions. A failure rolls the whole page back, so a retry
    /// cannot leave a half-applied page behind.
    pub fn apply_dialog_page(
        &mut self,
        rows: &[DialogSyncRow],
        pinned: &[i64],
        folders: Option<&[FolderSummary]>,
        updated_at: i64,
    ) -> StorageResult<usize> {
        let tx = self.conn.transaction()?;
        for row in rows {
            upsert_chat_conn(&tx, &row.chat, updated_at)?;
            if let Some(folder_ids) = &row.folder_ids {
                set_chat_folders_conn(&tx, row.chat.id, folder_ids)?;
            }
            if let Some(message) = &row.message {
                insert_message_tx(&tx, message)?;
            }
        }
        if !pinned.is_empty() {
            apply_pinned_order_tx(&tx, pinned)?;
        }
        if let Some(folders) = folders {
            replace_folders_tx(&tx, folders)?;
        }
        tx.commit()?;
        Ok(rows.len())
    }

    pub fn set_unread(&mut self, chat_id: i64, unread: u32) -> StorageResult<bool> {
        let changed = exec_cached(
            &self.conn,
            "UPDATE chats SET unread_count = ?2 WHERE id = ?1",
            params![chat_id, unread],
        )?;
        Ok(changed > 0)
    }

    /// Clears the local unread counter. The network layer decides separately
    /// whether `messages.readHistory` is sent (Ghost Mode policy).
    pub fn mark_locally_read(&mut self, chat_id: i64) -> StorageResult<bool> {
        Ok(exec_cached(
            &self.conn,
            "UPDATE chats SET unread_count = 0 WHERE id = ?1",
            params![chat_id],
        )? > 0)
    }

    /// Clears the one-message "mark as unread" badge without wiping a real
    /// unread backlog that arrived after the mark was set.
    pub fn clear_dialog_unread_mark(&mut self, chat_id: i64) -> StorageResult<bool> {
        Ok(exec_cached(
            &self.conn,
            "UPDATE chats SET unread_count = 0 WHERE id = ?1 AND unread_count <= 1",
            params![chat_id],
        )? > 0)
    }

    /// Marks outgoing messages up to the peer's read receipt as read. Returns
    /// how many cached rows changed; a receipt for an uncached page is a no-op.
    pub fn mark_outgoing_read_through(&mut self, chat_id: i64, max_id: i64) -> StorageResult<u32> {
        let changed = exec_cached(
            &self.conn,
            "UPDATE messages SET status = 'read'
             WHERE chat_id = ?1 AND outgoing = 1 AND id <= ?2 AND status != 'read'",
            params![chat_id, max_id],
        )?;
        Ok(changed as u32)
    }

    pub fn set_pinned(&mut self, chat_id: i64, pinned: bool) -> StorageResult<bool> {
        Ok(exec_cached(
            &self.conn,
            "UPDATE chats SET pinned = ?2 WHERE id = ?1",
            params![chat_id, pinned as i64],
        )? > 0)
    }

    /// Mirrors the server mute state so the notification service and list rows
    /// agree without waiting for the next dialog sync.
    pub fn set_muted(&mut self, chat_id: i64, muted: bool) -> StorageResult<bool> {
        Ok(exec_cached(
            &self.conn,
            "UPDATE chats SET muted = ?2 WHERE id = ?1",
            params![chat_id, muted as i64],
        )? > 0)
    }

    pub fn set_archived(&mut self, chat_id: i64, archived: bool) -> StorageResult<bool> {
        Ok(exec_cached(
            &self.conn,
            "UPDATE chats SET archived = ?2 WHERE id = ?1",
            params![chat_id, archived as i64],
        )? > 0)
    }

    /// Applies the server's pinned-dialog order. `order` is the peer list as
    /// returned by `messages.getPinnedDialogs` (most recent pin first). Chats
    /// that are no longer pinned get order 0 so a stale order cannot leak into
    /// the next session.
    pub fn apply_pinned_order(&mut self, order: &[i64]) -> StorageResult<()> {
        let tx = self.conn.transaction()?;
        apply_pinned_order_tx(&tx, order)?;
        tx.commit()?;
        Ok(())
    }

    /// Replaces the cached folder definitions. Folders are few (Telegram caps
    /// them at 10 on most accounts), so a delete-and-insert is cheaper and less
    /// error-prone than diffing.
    pub fn replace_folders(&mut self, folders: &[FolderSummary]) -> StorageResult<()> {
        let tx = self.conn.transaction()?;
        replace_folders_tx(&tx, folders)?;
        tx.commit()?;
        Ok(())
    }

    /// Folder definitions in display order, with the unread total of each
    /// folder's non-archived chats.
    ///
    /// One pass over `chats` instead of a correlated `LIKE` subquery per
    /// folder. The old plan re-scanned every dialog once per folder and built a
    /// temporary B-tree; the cost grows with `folders x chats` (measured 1.8x
    /// slower than this with 3 folders and 500 dialogs, worse with more).
    pub fn folders(&self) -> StorageResult<Vec<FolderSummary>> {
        let mut result = Vec::new();
        {
            let mut stmt = self.conn.prepare_cached(
                "SELECT id, title, emoticon, sort_order FROM dialog_folders
                 ORDER BY sort_order ASC, id ASC",
            )?;
            let rows = stmt.query_map([], |row| {
                Ok(FolderSummary {
                    id: row.get(0)?,
                    title: row.get(1)?,
                    emoticon: row.get(2)?,
                    sort_order: row.get(3)?,
                    unread_count: 0,
                })
            })?;
            for row in rows {
                result.push(row?);
            }
        }
        if result.is_empty() {
            return Ok(result);
        }
        let mut totals = vec![0u32; result.len()];
        let mut stmt = self.conn.prepare_cached(
            "SELECT folder_ids, unread_count FROM chats
             WHERE archived = 0 AND folder_ids <> ''",
        )?;
        let rows = stmt.query_map([], |row| {
            Ok((row.get::<_, String>(0)?, row.get::<_, i64>(1)?))
        })?;
        for row in rows {
            let (raw, unread) = row?;
            let unread = unread.clamp(0, u32::MAX as i64) as u32;
            for folder_id in parse_folder_ids(&raw) {
                if let Some(index) = result.iter().position(|folder| folder.id == folder_id) {
                    totals[index] = totals[index].saturating_add(unread);
                }
            }
        }
        for (folder, total) in result.iter_mut().zip(totals) {
            folder.unread_count = total;
        }
        Ok(result)
    }

    /// Stores the folder membership resolved during one sync pass.
    pub fn set_chat_folders(&mut self, chat_id: i64, folder_ids: &[i64]) -> StorageResult<bool> {
        set_chat_folders_conn(&self.conn, chat_id, folder_ids)
    }

    /// Same as [`Store::list_dialogs`], restricted to one folder.
    pub fn list_dialogs_in_folder(
        &self,
        folder_id: i64,
        archived: bool,
        offset: u32,
        limit: u32,
    ) -> StorageResult<Vec<ChatSummary>> {
        let limit = limit.clamp(1, 200) as i64;
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, kind, title, last_message_preview, last_message_ts, last_message_id,
                    unread_count, pinned, muted, archived, avatar_color, folder_ids,
                    (SELECT m.media_kind FROM messages m
                     WHERE m.chat_id = chats.id AND m.id = chats.last_message_id)
             FROM chats
             WHERE archived = ?1 AND folder_ids LIKE '%,' || ?2 || ',%'
             ORDER BY pinned DESC, pin_order ASC, last_message_ts DESC,
                      last_message_id DESC, id DESC
             LIMIT ?3 OFFSET ?4",
        )?;
        let rows = stmt.query_map(params![archived, folder_id, limit, offset], map_chat)?;
        let mut chats = Vec::new();
        for row in rows {
            chats.push(row??);
        }
        Ok(chats)
    }

    /// Local dialog search over the whole SQLite cache (not just the currently
    /// loaded chat-list page). Matches the title and the last message preview.
    pub fn search_dialogs(
        &self,
        query: &str,
        archived: bool,
        limit: u16,
    ) -> StorageResult<Vec<ChatSummary>> {
        let query = query.trim();
        if query.is_empty() {
            return Ok(Vec::new());
        }
        let escaped = query
            .replace('!', "!!")
            .replace('%', "!%")
            .replace('_', "!_");
        let pattern = format!("%{escaped}%");
        let limit = limit.clamp(1, 200) as i64;
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, kind, title, last_message_preview, last_message_ts, last_message_id,
                    unread_count, pinned, muted, archived, avatar_color, folder_ids,
                    (SELECT m.media_kind FROM messages m
                     WHERE m.chat_id = chats.id AND m.id = chats.last_message_id)
             FROM chats
             WHERE archived = ?1
               AND (title LIKE ?2 ESCAPE '!' OR last_message_preview LIKE ?2 ESCAPE '!')
             ORDER BY pinned DESC, pin_order ASC, last_message_ts DESC,
                      last_message_id DESC, id DESC
             LIMIT ?3",
        )?;
        let rows = stmt.query_map(params![archived as i64, pattern, limit], map_chat)?;
        let mut result = Vec::new();
        for row in rows {
            result.push(row??);
        }
        Ok(result)
    }

    /// Drops every cached message of a chat and resets its preview/counters.
    pub fn clear_chat_messages(&mut self, chat_id: i64) -> StorageResult<()> {
        let tx = self.conn.transaction()?;
        exec_cached(
            &tx,
            "DELETE FROM messages WHERE chat_id = ?1",
            params![chat_id],
        )?;
        exec_cached(
            &tx,
            "UPDATE chats
             SET last_message_preview = '', last_message_ts = 0, last_message_id = 0,
                 unread_count = 0
             WHERE id = ?1",
            params![chat_id],
        )?;
        tx.commit()?;
        Ok(())
    }

    pub fn delete_chat(&mut self, chat_id: i64) -> StorageResult<bool> {
        Ok(self
            .conn
            .execute("DELETE FROM chats WHERE id = ?1", params![chat_id])?
            > 0)
    }

    // ------------------------------------------------------------- messages

    /// Inserts a message idempotently and updates the dialog denormalisation.
    /// Returns `true` when the row was new.
    pub fn insert_message(&mut self, message: &Message) -> StorageResult<bool> {
        let tx = self.conn.transaction()?;
        let inserted = insert_message_tx(&tx, message)?;
        tx.commit()?;
        Ok(inserted)
    }

    /// Incoming-message path: inserts and increments the unread counter once.
    /// Duplicate deliveries (same chat/message id) never double count.
    pub fn record_incoming(
        &mut self,
        message: &Message,
        increment_unread: bool,
    ) -> StorageResult<bool> {
        let tx = self.conn.transaction()?;
        let inserted = insert_message_tx(&tx, message)?;
        if inserted && increment_unread {
            exec_cached(
                &tx,
                "UPDATE chats
                 SET unread_count = unread_count + 1
                 WHERE id = ?1 AND archived = 0",
                params![message.chat_id],
            )?;
        }
        tx.commit()?;
        Ok(inserted)
    }

    pub fn update_message_status(
        &mut self,
        chat_id: i64,
        message_id: i64,
        status: MessageStatus,
    ) -> StorageResult<bool> {
        Ok(exec_cached(
            &self.conn,
            "UPDATE messages SET status = ?3 WHERE chat_id = ?1 AND id = ?2",
            params![chat_id, message_id, status.as_str()],
        )? > 0)
    }

    pub fn delete_message(&mut self, chat_id: i64, message_id: i64) -> StorageResult<bool> {
        let tx = self.conn.transaction()?;
        let removed = exec_cached(
            &tx,
            "DELETE FROM messages WHERE chat_id = ?1 AND id = ?2",
            params![chat_id, message_id],
        )? > 0;
        if removed {
            // Deleting the visible top message must move the dialog preview back
            // to the newest remaining row instead of leaving the deleted text on
            // the chat-list row.
            let dialog_last: i64 = tx
                .query_row(
                    "SELECT last_message_id FROM chats WHERE id = ?1",
                    params![chat_id],
                    |row| row.get(0),
                )
                .optional()?
                .unwrap_or(0);
            if dialog_last == message_id {
                recompute_dialog_preview(&tx, chat_id)?;
            }
        }
        tx.commit()?;
        Ok(removed)
    }

    /// Deletes every cached message of a chat with `id <= max_id` and returns
    /// how many rows were removed. When the visible last message is inside the
    /// removed range, the dialog preview moves back to the newest remaining row.
    pub fn delete_messages_until(&mut self, chat_id: i64, max_id: i64) -> StorageResult<usize> {
        let tx = self.conn.transaction()?;
        let removed = exec_cached(
            &tx,
            "DELETE FROM messages WHERE chat_id = ?1 AND id <= ?2",
            params![chat_id, max_id],
        )?;
        if removed > 0 {
            recompute_dialog_preview(&tx, chat_id)?;
        }
        tx.commit()?;
        Ok(removed)
    }

    /// Anti-recall: keeps the row (and its text) but flags it as removed on the
    /// server. Returns false when the message was never cached.
    pub fn mark_message_deleted(&mut self, chat_id: i64, message_id: i64) -> StorageResult<bool> {
        exec_cached(
            &self.conn,
            "UPDATE messages SET deleted = 1,
                                 deleted_at = CAST(strftime('%s','now') AS INTEGER),
                                 media_id = NULL, media_kind = NULL,
                                 media_size = NULL, media_mime = NULL, media_width = NULL,
                                 media_height = NULL, media_duration = NULL, media_name = NULL,
                                 media_waveform = NULL
             WHERE chat_id = ?1 AND id = ?2",
            params![chat_id, message_id],
        )?;
        Ok(self.conn.changes() > 0)
    }
    /// Same as [`mark_message_deleted`] but with an explicit recall timestamp,
    /// used by tests and backfills where the wall clock must be deterministic.
    pub fn mark_message_deleted_at(
        &mut self,
        chat_id: i64,
        message_id: i64,
        deleted_at: i64,
    ) -> StorageResult<bool> {
        Ok(exec_cached(
            &self.conn,
            "UPDATE messages SET deleted = 1, deleted_at = ?3,
                                 media_id = NULL, media_kind = NULL,
                                 media_size = NULL, media_mime = NULL, media_width = NULL,
                                 media_height = NULL, media_duration = NULL, media_name = NULL,
                                 media_waveform = NULL
             WHERE chat_id = ?1 AND id = ?2",
            params![chat_id, message_id, deleted_at],
        )? > 0)
    }

    /// Applies an edited message: keeps the previous state in `message_edits`
    /// and rewrites the row's mutable fields. Missing rows are inserted so an
    /// edit received before the original message is not lost.
    ///
    /// The read, the revision insert and the row update run inside one
    /// `IMMEDIATE` transaction: with two connections on the same file, both
    /// would otherwise read the old state and append duplicate revisions.
    pub fn apply_edit(&mut self, message: &Message) -> StorageResult<bool> {
        let tx = self
            .conn
            .transaction_with_behavior(TransactionBehavior::Immediate)?;
        let previous: Option<(String, Option<String>, Option<String>)> = tx
            .query_row(
                "SELECT text, media_id, media_kind FROM messages WHERE chat_id = ?1 AND id = ?2",
                params![message.chat_id, message.id],
                |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
            )
            .optional()?;
        let Some((previous_text, previous_media_id, previous_media_kind)) = previous else {
            insert_message_tx(&tx, message)?;
            tx.commit()?;
            return Ok(true);
        };
        let previous_media = previous_media_id.as_deref();
        let incoming_media = message.media.as_ref().map(|media| media.id.as_str());
        let text_changed = previous_text.as_str() != message.text;
        let media_changed = previous_media != incoming_media;
        let changed = text_changed || media_changed;
        let edited_at = message.sent_at;
        // The row update and its revision are one write: a crash must not leave
        // the new caption/media without the revision that explains it.
        let media = message.media.as_ref();
        if changed {
            // Keep the state that was current before this edit. Revisions use
            // their own key, so consecutive edits that share the server
            // timestamp are both stored; a duplicate delivery has equal text
            // and media and is skipped above.
            exec_cached(
                &tx,
                "INSERT INTO message_edits
                    (chat_id, message_id, text, edited_at, media_id, media_kind)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                params![
                    message.chat_id,
                    message.id,
                    previous_text,
                    edited_at,
                    previous_media_id,
                    previous_media_kind
                ],
            )?;
        }
        let updated = exec_cached(
            &tx,
            "UPDATE messages
             SET text = ?3, outgoing = ?4, status = ?5, reply_to = ?6,
                 media_id = ?7, media_kind = ?8, media_size = ?9, media_mime = ?10,
                 media_width = ?11, media_height = ?12, media_duration = ?13, media_name = ?14,
                 media_spoiler = ?22,
                 edited = CASE WHEN ?15 THEN 1 ELSE edited END, reactions = ?16,
                 markup = ?17, entities = ?18, reply_keyboard = ?19,
                 forward_name = COALESCE(NULLIF(TRIM(?20), ''), forward_name),
                 forward_id = COALESCE(?21, forward_id),
                 sender_name = COALESCE(?23, sender_name),
                 web_title = ?24, web_description = ?25, web_url = ?26, web_site = ?27,
                 contact_phone = ?28, contact_first = ?29, contact_last = ?30,
                 contact_user_id = ?31,
                 dice_emoticon = ?32, dice_value = ?33,
                 geo_lat = ?34, geo_long = ?35, geo_title = ?36, geo_address = ?37,
                 media_waveform = ?38
             WHERE chat_id = ?1 AND id = ?2",
            params![
                message.chat_id,
                message.id,
                message.text,
                message.outgoing as i64,
                message.status.as_str(),
                message.reply_to,
                media.map(|m| m.id.as_str()),
                media.map(|m| m.kind.as_str()),
                media.map(|m| m.size_bytes as i64),
                media.map(|m| m.mime_type.as_str()),
                media.and_then(|m| m.width).map(i64::from),
                media.and_then(|m| m.height).map(i64::from),
                media.and_then(|m| m.duration_secs).map(i64::from),
                media.and_then(|m| m.file_name.as_deref()),
                changed as i64,
                encode_reactions(&message.reactions),
                encode_markup(&message.markup),
                encode_entities(&message.entities),
                encode_reply_keyboard(message.reply_keyboard.as_deref()),
                message.forward_from_name,
                message.forward_from_id,
                media.map(|m| m.spoiler as i64).unwrap_or(0),
                message.sender_name,
                message
                    .web_page
                    .as_ref()
                    .and_then(|web| web.title.as_deref()),
                message
                    .web_page
                    .as_ref()
                    .and_then(|web| web.description.as_deref()),
                message.web_page.as_ref().and_then(|web| web.url.as_deref()),
                message
                    .web_page
                    .as_ref()
                    .and_then(|web| web.site_name.as_deref()),
                message
                    .contact
                    .as_ref()
                    .map(|contact| contact.phone.as_str()),
                message
                    .contact
                    .as_ref()
                    .map(|contact| contact.first_name.as_str()),
                message
                    .contact
                    .as_ref()
                    .map(|contact| contact.last_name.as_str()),
                message.contact.as_ref().map(|contact| contact.user_id),
                message.dice.as_ref().map(|dice| dice.emoticon.as_str()),
                message.dice.as_ref().map(|dice| dice.value),
                message.location.as_ref().map(|geo| geo.lat),
                message.location.as_ref().map(|geo| geo.long),
                message
                    .location
                    .as_ref()
                    .and_then(|geo| geo.title.as_deref()),
                message
                    .location
                    .as_ref()
                    .and_then(|geo| geo.address.as_deref()),
                media.and_then(|m| m.waveform.as_deref()),
            ],
        )?;
        tx.commit()?;
        Ok(updated > 0)
    }

    /// Previous versions of an edited message, oldest first.
    pub fn message_edits(
        &self,
        chat_id: i64,
        message_id: i64,
    ) -> StorageResult<Vec<(i64, String)>> {
        let mut stmt = self.conn.prepare_cached(
            "SELECT edited_at, text FROM message_edits
             WHERE chat_id = ?1 AND message_id = ?2
             ORDER BY edited_at ASC, revision_id ASC",
        )?;
        let rows = stmt.query_map(params![chat_id, message_id], |row| {
            Ok((row.get::<_, i64>(0)?, row.get::<_, String>(1)?))
        })?;
        let mut result = Vec::new();
        for row in rows {
            result.push(row?);
        }
        Ok(result)
    }

    /// Revisions with the attachment that was current before each edit.
    ///
    /// Kept separate from [`Self::message_edits`] so the FFI-facing text-only
    /// tuple stays stable; rows written before schema v12 have no media id and
    /// rows written before v17 have no media kind.
    pub fn message_revisions(
        &self,
        chat_id: i64,
        message_id: i64,
    ) -> StorageResult<Vec<EditedRevision>> {
        let mut stmt = self.conn.prepare_cached(
            "SELECT edited_at, text, media_id, media_kind FROM message_edits
             WHERE chat_id = ?1 AND message_id = ?2
             ORDER BY edited_at ASC, revision_id ASC",
        )?;
        let rows = stmt.query_map(params![chat_id, message_id], |row| {
            Ok(EditedRevision {
                edited_at: row.get(0)?,
                text: row.get(1)?,
                media_id: row.get(2)?,
                media_kind: row.get(3)?,
            })
        })?;
        let mut result = Vec::new();
        for row in rows {
            result.push(row?);
        }
        Ok(result)
    }

    /// Keyset pagination, newest first. Fetches `limit + 1` rows to decide
    /// whether more local history exists without a second query.
    pub fn load_messages(
        &self,
        chat_id: i64,
        before_id: Option<i64>,
        limit: u16,
    ) -> StorageResult<MessagePage> {
        let limit = limit.clamp(1, ayu_core::pagination::MAX_PAGE_SIZE) as i64;
        let fetch = limit + 1;
        // `id < ?2` written as `id <= ?3` with a sentinel: `?2 IS NULL OR id < ?2`
        // is not a usable range constraint for a *bound* parameter (the planner
        // only sees a constant at prepare time), so every deep page would walk
        // the chat index from the newest row down to the cursor. Message ids are
        // positive, so `before_id - 1` (or `i64::MAX` for the first page) is the
        // exact same predicate and keeps the index seek.
        let upper = before_id.map(|id| id.saturating_sub(1)).unwrap_or(i64::MAX);
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, chat_id, sender_id, sent_at, text, outgoing, status, reply_to,
                    media_id, media_kind, media_size, media_mime,
                    media_width, media_height, media_duration, media_name, media_spoiler,
                    deleted, edited, reactions, markup, entities, reply_keyboard,
                    forward_name, forward_id, sender_name,
                    web_title, web_description, web_url, web_site,
                    contact_phone, contact_first, contact_last, contact_user_id,
                    dice_emoticon, dice_value, geo_lat, geo_long, geo_title, geo_address,
                    media_waveform
             FROM messages
             WHERE chat_id = ?1 AND id <= ?2
             ORDER BY id DESC
             LIMIT ?3",
        )?;
        let rows = stmt.query_map(params![chat_id, upper, fetch], map_message)?;
        let mut messages = Vec::with_capacity(limit as usize);
        for row in rows {
            messages.push(row??);
        }
        let has_more = messages.len() as i64 > limit;
        if has_more {
            messages.truncate(limit as usize);
        }
        let next_before_id = if has_more {
            messages.last().map(|message| message.id)
        } else {
            None
        };
        Ok(MessagePage {
            messages,
            next_before_id,
            reached_start: !has_more,
        })
    }

    /// Deletes anti-recall rows whose recall is older than `cutoff_unix` and
    /// returns how many rows were removed. Live messages are never touched.
    ///
    /// Rows recalled before `deleted_at` existed fall back to their send date.
    pub fn prune_deleted_messages(&self, cutoff_unix: i64) -> StorageResult<usize> {
        let tx = self.conn.unchecked_transaction()?;
        let removed = exec_cached(
            &tx,
            "DELETE FROM messages
             WHERE deleted = 1 AND COALESCE(deleted_at, sent_at) < ?1",
            params![cutoff_unix],
        )?;
        // Revisions belong to the row and have no foreign key to it.
        exec_cached(
            &tx,
            "DELETE FROM message_edits
             WHERE NOT EXISTS (
                 SELECT 1 FROM messages
                 WHERE messages.chat_id = message_edits.chat_id
                   AND messages.id = message_edits.message_id
             )",
            [],
        )?;
        tx.commit()?;
        Ok(removed)
    }

    /// Recalled messages kept by anti-recall, newest first, with chat titles.
    pub fn deleted_messages(&self, limit: u16) -> StorageResult<Vec<(String, Message)>> {
        let limit = limit.clamp(1, 500) as i64;
        let mut stmt = self.conn.prepare_cached(
            "SELECT m.id, m.chat_id, m.sender_id, m.sent_at, m.text, m.outgoing,
                    m.status, m.reply_to, m.media_id, m.media_kind, m.media_size,
                    m.media_mime, m.media_width, m.media_height, m.media_duration,
                    m.media_name, m.media_spoiler, m.deleted, m.edited, m.reactions, m.markup, m.entities, m.reply_keyboard,
                    m.forward_name, m.forward_id, m.sender_name,
                    m.web_title, m.web_description, m.web_url, m.web_site,
                    m.contact_phone, m.contact_first, m.contact_last, m.contact_user_id,
                    m.dice_emoticon, m.dice_value, m.geo_lat, m.geo_long, m.geo_title, m.geo_address,
                    m.media_waveform,
                    c.title
             FROM messages m
             JOIN chats c ON c.id = m.chat_id
             WHERE m.deleted = 1
             ORDER BY m.sent_at DESC, m.id DESC
             LIMIT ?1",
        )?;
        let rows = stmt.query_map(params![limit], |row| {
            let message = map_message(row)?;
            let chat_title: String = row.get(41)?;
            Ok(message.map(|message| (chat_title, message)))
        })?;
        let mut result = Vec::new();
        for row in rows {
            result.push(row??);
        }
        Ok(result)
    }

    /// Local substring search across message text. The UI keeps queries short;
    /// this is a bounded scan over the messages table, not a full-text index.
    pub fn search_messages(&self, query: &str, limit: u16) -> StorageResult<Vec<MessageSearchHit>> {
        let query = query.trim();
        if query.is_empty() {
            return Ok(Vec::new());
        }
        let escaped = query
            .replace('!', "!!")
            .replace('%', "!%")
            .replace('_', "!_");
        let pattern = format!("%{escaped}%");
        let limit = limit.clamp(1, 200) as i64;
        let mut stmt = self.conn.prepare_cached(
            "SELECT m.id, m.chat_id, m.sender_id, m.sent_at, m.text, m.outgoing,
                    m.status, m.reply_to, m.media_id, m.media_kind, m.media_size,
                    m.media_mime, m.media_width, m.media_height, m.media_duration,
                    m.media_name, m.media_spoiler, m.deleted, m.edited, m.reactions, m.markup, m.entities, m.reply_keyboard,
                    m.forward_name, m.forward_id, m.sender_name,
                    m.web_title, m.web_description, m.web_url, m.web_site,
                    m.contact_phone, m.contact_first, m.contact_last, m.contact_user_id,
                    m.dice_emoticon, m.dice_value, m.geo_lat, m.geo_long, m.geo_title, m.geo_address,
                    m.media_waveform,
                    c.title
             FROM messages m
             JOIN chats c ON c.id = m.chat_id
             WHERE m.text <> '' AND m.text LIKE ?1 ESCAPE '!'
             ORDER BY m.sent_at DESC, m.id DESC
             LIMIT ?2",
        )?;
        let rows = stmt.query_map(params![pattern, limit], |row| {
            let message = map_message(row)?;
            let chat_title: String = row.get(41)?;
            Ok(message.map(|message| MessageSearchHit {
                chat_title,
                message,
            }))
        })?;
        let mut result = Vec::new();
        for row in rows {
            result.push(row??);
        }
        Ok(result)
    }

    pub fn message_count(&self, chat_id: i64) -> StorageResult<i64> {
        Ok(self.conn.query_row(
            "SELECT COUNT(*) FROM messages WHERE chat_id = ?1",
            params![chat_id],
            |row| row.get(0),
        )?)
    }

    /// Id of the newest cached message sent at or before [unix_seconds].
    pub fn message_id_at_or_before(
        &self,
        chat_id: i64,
        unix_seconds: i64,
    ) -> StorageResult<Option<i64>> {
        Ok(self
            .conn
            .query_row(
                "SELECT id FROM messages
                 WHERE chat_id = ?1 AND sent_at <= ?2
                 ORDER BY sent_at DESC, id DESC LIMIT 1",
                params![chat_id, unix_seconds],
                |row| row.get(0),
            )
            .optional()?)
    }

    // ------------------------------------------------------------- settings

    pub fn get_setting(&self, key: &str) -> StorageResult<Option<String>> {
        Ok(self
            .conn
            .query_row(
                "SELECT value FROM settings WHERE key = ?1",
                params![key],
                |row| row.get(0),
            )
            .optional()?)
    }

    pub fn set_setting(&mut self, key: &str, value: &str, updated_at: i64) -> StorageResult<()> {
        self.conn.execute(
            "INSERT INTO settings (key, value, updated_at) VALUES (?1, ?2, ?3)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at",
            params![key, value, updated_at],
        )?;
        Ok(())
    }

    /// Persists several settings atomically. Used by Ghost Mode so a crash
    /// cannot leave the UI and the persisted policy disagreeing.
    pub fn set_settings(&mut self, entries: &[(&str, &str)], updated_at: i64) -> StorageResult<()> {
        let tx = self.conn.transaction()?;
        for (key, value) in entries {
            exec_cached(&tx,
                "INSERT INTO settings (key, value, updated_at) VALUES (?1, ?2, ?3)
                 ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at",
                params![key, value, updated_at],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    // ------------------------------------------------------ plugin storage

    pub fn plugin_get(&self, plugin_id: &str, key: &str) -> StorageResult<Option<String>> {
        Ok(self
            .conn
            .query_row(
                "SELECT value FROM plugin_kv WHERE plugin_id = ?1 AND key = ?2",
                params![plugin_id, key],
                |row| row.get(0),
            )
            .optional()?)
    }

    pub fn plugin_entries(&self, plugin_id: &str) -> StorageResult<Vec<(String, String)>> {
        let mut statement = self
            .conn
            .prepare("SELECT key, value FROM plugin_kv WHERE plugin_id = ?1 ORDER BY key")?;
        let rows = statement.query_map(params![plugin_id], |row| {
            Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
        })?;
        let mut result = Vec::new();
        for row in rows {
            result.push(row?);
        }
        Ok(result)
    }

    pub fn plugin_set(&mut self, plugin_id: &str, key: &str, value: &str) -> StorageResult<()> {
        self.conn.execute(
            "INSERT INTO plugin_kv (plugin_id, key, value) VALUES (?1, ?2, ?3)
             ON CONFLICT(plugin_id, key) DO UPDATE SET value = excluded.value",
            params![plugin_id, key, value],
        )?;
        Ok(())
    }

    pub fn plugin_delete(&mut self, plugin_id: &str, key: &str) -> StorageResult<bool> {
        Ok(exec_cached(
            &self.conn,
            "DELETE FROM plugin_kv WHERE plugin_id = ?1 AND key = ?2",
            params![plugin_id, key],
        )? > 0)
    }

    /// Removes all data owned by an uninstalled plugin. Never touches settings
    /// or message tables.
    pub fn plugin_clear(&mut self, plugin_id: &str) -> StorageResult<usize> {
        Ok(exec_cached(
            &self.conn,
            "DELETE FROM plugin_kv WHERE plugin_id = ?1",
            params![plugin_id],
        )?)
    }

    // ----------------------------------------------------------- maintenance

    /// Runs at most once while the app is idle. `PRAGMA optimize` is cheap and
    /// keeps the query planner statistics fresh without a full VACUUM.
    pub fn optimize(&self) -> StorageResult<()> {
        self.conn.execute_batch("PRAGMA optimize;")?;
        Ok(())
    }

    /// Folds the WAL back into the main database. Only called on explicit
    /// user action or when the app is idle and charging.
    pub fn checkpoint(&self) -> StorageResult<()> {
        self.conn
            .execute_batch("PRAGMA wal_checkpoint(TRUNCATE);")?;
        Ok(())
    }
}

/// Encodes folder membership so `LIKE '%,<id>,%'` matches whole ids only and a
/// chat without folders stays an empty string instead of `",,"`.
fn encode_folder_ids(ids: &[i64]) -> String {
    let mut encoded = String::new();
    for id in ids {
        encoded.push(',');
        encoded.push_str(&id.to_string());
    }
    if !encoded.is_empty() {
        encoded.push(',');
    }
    encoded
}

fn parse_folder_ids(raw: &str) -> Vec<i64> {
    raw.split(',')
        .filter(|part| !part.is_empty())
        .filter_map(|part| part.parse().ok())
        .collect()
}

/// Runs one statement through the connection-level prepared-statement cache.
/// Hot paths (message insert, dialog upsert, unread/status updates) execute the
/// same SQL thousands of times per session; re-parsing it on every call is pure
/// overhead that the cache removes.
fn exec_cached(
    conn: &Connection,
    sql: &str,
    params: impl rusqlite::Params,
) -> rusqlite::Result<usize> {
    conn.prepare_cached(sql)?.execute(params)
}

fn upsert_chat_conn(conn: &Connection, chat: &ChatSummary, updated_at: i64) -> StorageResult<()> {
    exec_cached(
        conn,
        "INSERT INTO chats (id, kind, title, last_message_preview, last_message_ts,
                            last_message_id, unread_count, pinned, muted, archived,
                            avatar_color, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)
         ON CONFLICT(id) DO UPDATE SET
            kind = excluded.kind,
            title = excluded.title,
            last_message_preview = excluded.last_message_preview,
            last_message_ts = excluded.last_message_ts,
            last_message_id = excluded.last_message_id,
            unread_count = excluded.unread_count,
            pinned = excluded.pinned,
            muted = excluded.muted,
            archived = excluded.archived,
            avatar_color = excluded.avatar_color,
            updated_at = excluded.updated_at",
        params![
            chat.id,
            chat.kind.as_str(),
            chat.title,
            chat.last_message_preview,
            chat.last_message_ts,
            chat.last_message_id,
            chat.unread_count,
            chat.pinned as i64,
            chat.muted as i64,
            chat.archived as i64,
            chat.avatar_color,
            updated_at,
        ],
    )?;
    Ok(())
}

fn set_chat_folders_conn(
    conn: &Connection,
    chat_id: i64,
    folder_ids: &[i64],
) -> StorageResult<bool> {
    Ok(exec_cached(
        conn,
        "UPDATE chats SET folder_ids = ?2 WHERE id = ?1",
        params![chat_id, encode_folder_ids(folder_ids)],
    )? > 0)
}

fn apply_pinned_order_tx(conn: &Connection, order: &[i64]) -> StorageResult<()> {
    exec_cached(conn, "UPDATE chats SET pin_order = 0", [])?;
    let mut stmt = conn.prepare("UPDATE chats SET pin_order = ?2, pinned = 1 WHERE id = ?1")?;
    for (index, chat_id) in order.iter().enumerate() {
        stmt.execute(params![chat_id, index as i64])?;
    }
    Ok(())
}

fn replace_folders_tx(conn: &Connection, folders: &[FolderSummary]) -> StorageResult<()> {
    exec_cached(conn, "DELETE FROM dialog_folders", [])?;
    let mut stmt = conn.prepare(
        "INSERT INTO dialog_folders (id, title, emoticon, sort_order)
         VALUES (?1, ?2, ?3, ?4)",
    )?;
    for folder in folders {
        stmt.execute(params![
            folder.id,
            folder.title,
            folder.emoticon,
            folder.sort_order
        ])?;
    }
    Ok(())
}

fn is_busy(error: &StorageError) -> bool {
    matches!(
        error,
        StorageError::Sqlite(rusqlite::Error::SqliteFailure(code, _))
            if matches!(
                code.code,
                rusqlite::ErrorCode::DatabaseBusy | rusqlite::ErrorCode::DatabaseLocked
            )
    )
}

fn insert_message_tx(tx: &rusqlite::Transaction<'_>, message: &Message) -> StorageResult<bool> {
    let media = message.media.as_ref();
    // Telegram reports `out = false` for messages in Saved Messages. The chat
    // row knows the kind, so the invariant lives here and covers history,
    // live updates and send results alike.
    let outgoing = message.outgoing || is_saved_chat(tx, message.chat_id)?;
    let inserted = exec_cached(
        tx,
        "INSERT OR IGNORE INTO messages
            (chat_id, id, sender_id, sent_at, text, outgoing, status, reply_to,
             media_id, media_kind, media_size, media_mime,
             media_width, media_height, media_duration, media_name, media_spoiler,
             deleted, edited, reactions, markup, entities, reply_keyboard,
             forward_name, forward_id, sender_name,
             web_title, web_description, web_url, web_site,
             contact_phone, contact_first, contact_last, contact_user_id,
             dice_emoticon, dice_value, geo_lat, geo_long, geo_title, geo_address,
             media_waveform)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17,
                  ?18, ?19, ?20, ?21, ?22, ?23, ?24, ?25, ?26, ?27, ?28, ?29, ?30,
                 ?31, ?32, ?33, ?34, ?35, ?36, ?37, ?38, ?39, ?40, ?41)",
        params![
            message.chat_id,
            message.id,
            message.sender_id,
            message.sent_at,
            message.text,
            outgoing as i64,
            message.status.as_str(),
            message.reply_to,
            media.map(|m| m.id.as_str()),
            media.map(|m| m.kind.as_str()),
            media.map(|m| m.size_bytes as i64),
            media.map(|m| m.mime_type.as_str()),
            media.and_then(|m| m.width).map(i64::from),
            media.and_then(|m| m.height).map(i64::from),
            media.and_then(|m| m.duration_secs).map(i64::from),
            media.and_then(|m| m.file_name.as_deref()),
            media.map(|m| m.spoiler as i64).unwrap_or(0),
            message.deleted as i64,
            message.edited as i64,
            encode_reactions(&message.reactions),
            encode_markup(&message.markup),
            encode_entities(&message.entities),
            encode_reply_keyboard(message.reply_keyboard.as_deref()),
            message.forward_from_name,
            message.forward_from_id,
            message.sender_name,
            message
                .web_page
                .as_ref()
                .and_then(|web| web.title.as_deref()),
            message
                .web_page
                .as_ref()
                .and_then(|web| web.description.as_deref()),
            message.web_page.as_ref().and_then(|web| web.url.as_deref()),
            message
                .web_page
                .as_ref()
                .and_then(|web| web.site_name.as_deref()),
            message
                .contact
                .as_ref()
                .map(|contact| contact.phone.as_str()),
            message
                .contact
                .as_ref()
                .map(|contact| contact.first_name.as_str()),
            message
                .contact
                .as_ref()
                .map(|contact| contact.last_name.as_str()),
            message.contact.as_ref().map(|contact| contact.user_id),
            message.dice.as_ref().map(|dice| dice.emoticon.as_str()),
            message.dice.as_ref().map(|dice| dice.value),
            message.location.as_ref().map(|geo| geo.lat),
            message.location.as_ref().map(|geo| geo.long),
            message
                .location
                .as_ref()
                .and_then(|geo| geo.title.as_deref()),
            message
                .location
                .as_ref()
                .and_then(|geo| geo.address.as_deref()),
            media.and_then(|m| m.waveform.as_deref()),
        ],
    )? > 0;
    if inserted {
        // Preview/denormalisation moves only forward in time; inserting an old
        // history page must not rewrite the visible dialog row.
        exec_cached(
            tx,
            "UPDATE chats
             SET last_message_preview = CASE
                     WHEN ?2 > last_message_ts
                       OR (?2 = last_message_ts AND ?4 > last_message_id)
                     THEN ?3 ELSE last_message_preview END,
                 last_message_ts = CASE WHEN ?2 > last_message_ts THEN ?2 ELSE last_message_ts END,
                 last_message_id = CASE
                     WHEN ?2 > last_message_ts
                       OR (?2 = last_message_ts AND ?4 > last_message_id)
                     THEN ?4 ELSE last_message_id END,
                 updated_at = CASE WHEN ?2 > updated_at THEN ?2 ELSE updated_at END
             WHERE id = ?1",
            params![message.chat_id, message.sent_at, message.text, message.id],
        )?;
    } else if message.sender_name.is_some()
        || message.forward_from_name.is_some()
        || message.forward_from_id.is_some()
        || message.web_page.is_some()
        || message.contact.is_some()
        || message.dice.is_some()
        || message.location.is_some()
        || message
            .media
            .as_ref()
            .is_some_and(|media| media.waveform.is_some())
    {
        // The row was cached earlier from a live update or by an older schema
        // that did not carry the peer name / forward source / link preview /
        // contact card / waveform. History arrives with them, so fill the
        // missing columns without overwriting what is there.
        let web = message.web_page.as_ref();
        let contact = message.contact.as_ref();
        let dice = message.dice.as_ref();
        let geo = message.location.as_ref();
        exec_cached(
            tx,
            "UPDATE messages
             SET sender_name = COALESCE(sender_name, ?3),
                 web_title = COALESCE(web_title, ?4),
                 web_description = COALESCE(web_description, ?5),
                 web_url = COALESCE(web_url, ?6),
                 web_site = COALESCE(web_site, ?7),
                 contact_phone = COALESCE(contact_phone, ?8),
                 contact_first = COALESCE(contact_first, ?9),
                 contact_last = COALESCE(contact_last, ?10),
                 contact_user_id = COALESCE(contact_user_id, ?11),
                 dice_emoticon = COALESCE(dice_emoticon, ?12),
                 dice_value = COALESCE(dice_value, ?13),
                 geo_lat = COALESCE(geo_lat, ?14),
                 geo_long = COALESCE(geo_long, ?15),
                 geo_title = COALESCE(geo_title, ?16),
                 geo_address = COALESCE(geo_address, ?17),
                 forward_name = COALESCE(forward_name, NULLIF(TRIM(?18), '')),
                 forward_id = COALESCE(forward_id, ?19),
                 media_waveform = COALESCE(media_waveform, ?20)
             WHERE chat_id = ?1 AND id = ?2",
            params![
                message.chat_id,
                message.id,
                message.sender_name,
                web.and_then(|web| web.title.as_deref()),
                web.and_then(|web| web.description.as_deref()),
                web.and_then(|web| web.url.as_deref()),
                web.and_then(|web| web.site_name.as_deref()),
                contact.map(|contact| contact.phone.as_str()),
                contact.map(|contact| contact.first_name.as_str()),
                contact.map(|contact| contact.last_name.as_str()),
                contact.map(|contact| contact.user_id),
                dice.map(|dice| dice.emoticon.as_str()),
                dice.map(|dice| dice.value),
                geo.map(|geo| geo.lat),
                geo.map(|geo| geo.long),
                geo.and_then(|geo| geo.title.as_deref()),
                geo.and_then(|geo| geo.address.as_deref()),
                message.forward_from_name,
                message.forward_from_id,
                media.and_then(|media| media.waveform.as_deref()),
            ],
        )?;
    }
    Ok(inserted)
}

/// Whether the chat is the account's Saved Messages. Messages there always
/// belong to this account even when Telegram omits the `out` flag.
fn is_saved_chat(conn: &Connection, chat_id: i64) -> StorageResult<bool> {
    let kind: Option<String> = conn
        .prepare_cached("SELECT kind FROM chats WHERE id = ?1")?
        .query_row(params![chat_id], |row| row.get(0))
        .optional()?;
    Ok(kind.as_deref() == Some(ChatKind::SavedMessages.as_str()))
}

/// Recomputes the denormalised preview columns from the newest remaining row.
/// The media kind is not stored on the chat: `map_chat` resolves it from this
/// same message id on every read, so deleting the top message also restores the
/// photo/sticker label of the message below it.
fn recompute_dialog_preview(conn: &Connection, chat_id: i64) -> StorageResult<()> {
    let last: Option<(String, i64, i64)> = conn
        .query_row(
            "SELECT text, sent_at, id FROM messages
             WHERE chat_id = ?1 ORDER BY sent_at DESC, id DESC LIMIT 1",
            params![chat_id],
            |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
        )
        .optional()?;
    let (preview, sent_at, message_id) = last.unwrap_or_default();
    exec_cached(
        conn,
        "UPDATE chats
         SET last_message_preview = ?2, last_message_ts = ?3, last_message_id = ?4
         WHERE id = ?1",
        params![chat_id, preview, sent_at, message_id],
    )?;
    Ok(())
}

fn map_chat(row: &Row<'_>) -> rusqlite::Result<Result<ChatSummary, StorageError>> {
    let kind: String = row.get(1)?;
    let Some(kind) = ChatKind::from_code(&kind) else {
        return Ok(Err(StorageError::InvalidData(format!(
            "unknown chat kind {kind:?}"
        ))));
    };
    let unread: i64 = row.get(6)?;
    let media_kind: Option<String> = row.get(12)?;
    Ok(Ok(ChatSummary {
        id: row.get(0)?,
        kind,
        title: row.get(2)?,
        last_message_preview: row.get(3)?,
        last_message_ts: row.get(4)?,
        last_message_id: row.get(5)?,
        unread_count: unread.clamp(0, u32::MAX as i64) as u32,
        pinned: row.get::<_, i64>(7)? != 0,
        muted: row.get::<_, i64>(8)? != 0,
        archived: row.get::<_, i64>(9)? != 0,
        avatar_color: row.get(10)?,
        folder_ids: parse_folder_ids(&row.get::<_, String>(11)?),
        // Unknown kinds from a newer schema are ignored rather than failing the
        // whole page; the row falls back to the stored preview text.
        last_message_media_kind: media_kind.as_deref().and_then(MediaKind::from_code),
    }))
}

fn map_message(row: &Row<'_>) -> rusqlite::Result<Result<Message, StorageError>> {
    let status: String = row.get(6)?;
    let Some(status) = MessageStatus::from_code(&status) else {
        return Ok(Err(StorageError::InvalidData(format!(
            "unknown message status {status:?}"
        ))));
    };
    let media_id: Option<String> = row.get(8)?;
    let media = match media_id {
        None => None,
        Some(id) => {
            let kind: String = row.get(9)?;
            let Some(kind) = MediaKind::from_code(&kind) else {
                return Ok(Err(StorageError::InvalidData(format!(
                    "unknown media kind {kind:?}"
                ))));
            };
            Some(MediaRef {
                id,
                kind,
                size_bytes: row.get::<_, Option<i64>>(10)?.unwrap_or(0).max(0) as u64,
                mime_type: row.get::<_, Option<String>>(11)?.unwrap_or_default(),
                width: row
                    .get::<_, Option<i64>>(12)?
                    .and_then(|value| u32::try_from(value).ok()),
                height: row
                    .get::<_, Option<i64>>(13)?
                    .and_then(|value| u32::try_from(value).ok()),
                duration_secs: row
                    .get::<_, Option<i64>>(14)?
                    .and_then(|value| u32::try_from(value).ok()),
                file_name: row.get::<_, Option<String>>(15)?,
                spoiler: row.get::<_, i64>(16)? != 0,
                waveform: row.get::<_, Option<Vec<u8>>>(40)?,
            })
        }
    };
    let web_title: Option<String> = row.get(26)?;
    let web_description: Option<String> = row.get(27)?;
    let web_url: Option<String> = row.get(28)?;
    let web_site: Option<String> = row.get(29)?;
    let web_page = if web_title.is_none()
        && web_description.is_none()
        && web_url.is_none()
        && web_site.is_none()
    {
        None
    } else {
        Some(WebPagePreview {
            title: web_title,
            description: web_description,
            url: web_url,
            site_name: web_site,
        })
    };
    let contact_phone: Option<String> = row.get(30)?;
    let contact = match contact_phone {
        None => None,
        Some(phone) => Some(ContactCard {
            phone,
            first_name: row.get::<_, Option<String>>(31)?.unwrap_or_default(),
            last_name: row.get::<_, Option<String>>(32)?.unwrap_or_default(),
            user_id: row.get::<_, Option<i64>>(33)?.unwrap_or(0),
        }),
    };
    let dice = match row.get::<_, Option<String>>(34)? {
        None => None,
        Some(emoticon) => Some(DiceRoll {
            emoticon,
            value: row
                .get::<_, Option<i64>>(35)?
                .and_then(|value| i32::try_from(value).ok())
                .unwrap_or(0),
        }),
    };
    let location = match row.get::<_, Option<f64>>(36)? {
        None => None,
        Some(lat) => Some(GeoPlace {
            lat,
            long: row.get::<_, Option<f64>>(37)?.unwrap_or(0.0),
            title: row.get(38)?,
            address: row.get(39)?,
        }),
    };
    Ok(Ok(Message {
        id: row.get(0)?,
        chat_id: row.get(1)?,
        sender_id: row.get(2)?,
        sent_at: row.get(3)?,
        text: row.get(4)?,
        outgoing: row.get::<_, i64>(5)? != 0,
        status,
        reply_to: row.get(7)?,
        media,
        deleted: row.get::<_, i64>(17)? != 0,
        edited: row.get::<_, i64>(18)? != 0,
        reactions: decode_reactions(&row.get::<_, String>(19)?),
        markup: decode_markup(&row.get::<_, String>(20)?),
        entities: decode_entities(&row.get::<_, String>(21)?),
        reply_keyboard: decode_reply_keyboard(&row.get::<_, String>(22)?),
        forward_from_name: row.get(23)?,
        forward_from_id: row.get(24)?,
        sender_name: row.get(25)?,
        web_page,
        contact,
        dice,
        location,
    }))
}

/// Reactions are stored in one text column: `emoticon<US>count<US>chosen<RS>...`.
/// Control characters cannot appear in an emoticon, so no escaping is needed.
fn encode_reactions(reactions: &[Reaction]) -> String {
    reactions
        .iter()
        .map(|reaction| {
            format!(
                "{}\u{1f}{}\u{1f}{}",
                reaction.emoticon,
                reaction.count,
                if reaction.chosen { 1 } else { 0 }
            )
        })
        .collect::<Vec<_>>()
        .join("\u{1e}")
}

fn decode_reactions(raw: &str) -> Vec<Reaction> {
    raw.split('\u{1e}')
        .filter(|chunk| !chunk.is_empty())
        .filter_map(|chunk| {
            let mut parts = chunk.split('\u{1f}');
            let emoticon = parts.next()?.to_string();
            let count = parts.next()?.parse::<u32>().unwrap_or(0);
            let chosen = parts.next().is_some_and(|value| value == "1");
            Some(Reaction {
                emoticon,
                count,
                chosen,
            })
        })
        .collect()
}

/// Inline keyboards are stored as JSON so a schema change never needs another
/// migration; an empty string means "no keyboard".
fn encode_markup(markup: &[Vec<InlineButton>]) -> String {
    if markup.is_empty() {
        return String::new();
    }
    serde_json::to_string(markup).unwrap_or_default()
}

fn decode_markup(raw: &str) -> Vec<Vec<InlineButton>> {
    if raw.is_empty() {
        return Vec::new();
    }
    serde_json::from_str(raw).unwrap_or_default()
}

fn encode_entities(entities: &[MessageEntity]) -> String {
    if entities.is_empty() {
        return String::new();
    }
    serde_json::to_string(entities).unwrap_or_default()
}

fn decode_entities(raw: &str) -> Vec<MessageEntity> {
    if raw.is_empty() {
        return Vec::new();
    }
    serde_json::from_str(raw).unwrap_or_default()
}

/// `None` (no keyboard update) vs `Some(vec![])` (hide) must survive storage, so
/// the column stores an explicit JSON `null`.
fn encode_reply_keyboard(keyboard: Option<&[Vec<ReplyButton>]>) -> String {
    match keyboard {
        None => String::new(),
        Some(rows) => serde_json::to_string(rows).unwrap_or_default(),
    }
}

fn decode_reply_keyboard(raw: &str) -> Option<Vec<Vec<ReplyButton>>> {
    if raw.is_empty() {
        return None;
    }
    serde_json::from_str(raw).ok()
}

#[cfg(test)]
mod tests {
    use super::*;
    use ayu_core::model::{EntityKind, InlineButtonKind};
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};

    static COUNTER: AtomicU64 = AtomicU64::new(0);

    struct TempDb(PathBuf);

    impl TempDb {
        fn path() -> Self {
            let unique = COUNTER.fetch_add(1, Ordering::Relaxed);
            let path = std::env::temp_dir().join(format!(
                "ayurust-test-{}-{unique}.sqlite",
                std::process::id()
            ));
            let _ = std::fs::remove_file(&path);
            Self(path)
        }
    }

    impl Drop for TempDb {
        fn drop(&mut self) {
            let _ = std::fs::remove_file(&self.0);
            let _ = std::fs::remove_file(self.0.with_extension("sqlite-wal"));
            let _ = std::fs::remove_file(self.0.with_extension("sqlite-shm"));
        }
    }

    fn chat(id: i64, title: &str) -> ChatSummary {
        ChatSummary {
            id,
            kind: ChatKind::Private,
            title: title.to_string(),
            last_message_preview: String::new(),
            last_message_ts: 0,
            last_message_id: 0,
            unread_count: 0,
            folder_ids: Vec::new(),
            last_message_media_kind: None,
            pinned: false,
            muted: false,
            archived: false,
            avatar_color: 0xFF00_0000,
        }
    }

    fn message(chat_id: i64, id: i64, text: &str, sent_at: i64, outgoing: bool) -> Message {
        Message {
            id,
            chat_id,
            sender_id: Some(7),
            sent_at,
            text: text.to_string(),
            outgoing,
            status: MessageStatus::Sent,
            reply_to: None,
            media: None,
            deleted: false,
            edited: false,
            reactions: Vec::new(),
            markup: Vec::new(),
            entities: Vec::new(),
            reply_keyboard: None,
            forward_from_name: None,
            forward_from_id: None,
            sender_name: None,
            web_page: None,
            contact: None,
            dice: None,
            location: None,
        }
    }

    #[test]
    fn opens_and_migrates() {
        let db = TempDb::path();
        let store = Store::open(&db.0).unwrap();
        assert_eq!(store.schema_version(), migrations::SCHEMA_VERSION);
        assert!(store.quick_check().unwrap());
    }

    #[test]
    fn searches_messages_with_literal_wildcards() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(1, "Alice"), 100).unwrap();
        store
            .insert_message(&message(1, 10, "a needle here", 10, false))
            .unwrap();
        store
            .insert_message(&message(1, 11, "100% done", 11, true))
            .unwrap();
        let hits = store.search_messages("needle", 10).unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].chat_title, "Alice");
        assert_eq!(hits[0].message.id, 10);
        assert_eq!(store.search_messages("%", 10).unwrap()[0].message.id, 11);
        assert_eq!(store.search_messages("100%", 10).unwrap()[0].message.id, 11);
    }

    #[test]
    fn opens_and_migrates_handles_garbage() {
        let db = TempDb::path();
        std::fs::write(&db.0, b"this is not a sqlite database").unwrap();
        let result = Store::open(&db.0);
        assert!(result.is_err(), "garbage must not open as a database");
    }

    #[test]
    fn truncated_database_never_reports_healthy() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "one"), 100).unwrap();
        }
        let bytes = std::fs::read(&db.0).unwrap();
        std::fs::write(&db.0, &bytes[..bytes.len().min(128)]).unwrap();
        if let Ok(store) = Store::open(&db.0) {
            assert!(!store.quick_check().unwrap_or(false));
        }
    }

    #[test]
    fn dialogs_are_ordered_and_paginated() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(1, "one"), 100).unwrap();
        store.upsert_chat(&chat(2, "two"), 100).unwrap();
        store.upsert_chat(&chat(3, "three"), 100).unwrap();
        store.set_pinned(2, true).unwrap();
        let page = store.list_dialogs(false, 0, 2).unwrap();
        assert_eq!(page.iter().map(|c| c.id).collect::<Vec<_>>(), vec![2, 3]);
        let next = store.list_dialogs(false, 2, 2).unwrap();
        assert_eq!(next.iter().map(|c| c.id).collect::<Vec<_>>(), vec![1]);
    }

    #[test]
    fn keyset_dialog_paging_ignores_a_new_chat_inserted_at_the_top() {
        let mut store = Store::open_in_memory().unwrap();
        for id in 1..=5 {
            store.upsert_chat(&chat(id, "chat"), 100).unwrap();
        }
        let first = store.list_dialogs(false, 0, 2).unwrap();
        assert_eq!(
            first.iter().map(|chat| chat.id).collect::<Vec<_>>(),
            vec![5, 4]
        );
        let cursor = DialogCursor::from(first.last().unwrap());

        // A newly active dialog appears above the page. OFFSET paging would
        // repeat 4 here; keyset paging continues strictly below it.
        store.upsert_chat(&chat(6, "new"), 200).unwrap();
        let next = store.list_dialogs_after(false, cursor, 10).unwrap();
        assert_eq!(
            next.iter().map(|chat| chat.id).collect::<Vec<_>>(),
            vec![3, 2, 1]
        );
    }

    #[test]
    fn deleting_a_history_range_moves_the_preview_back() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        store
            .record_incoming(&message(10, 1, "old", 100, false), false)
            .unwrap();
        store
            .record_incoming(&message(10, 2, "newer", 200, false), false)
            .unwrap();
        store
            .record_incoming(&message(10, 3, "newest", 300, false), false)
            .unwrap();
        assert_eq!(
            store.chat(10).unwrap().unwrap().last_message_preview,
            "newest"
        );

        assert_eq!(2, store.delete_messages_until(10, 2).unwrap());
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!("newest", stored.last_message_preview);
        assert_eq!(300, stored.last_message_ts);

        assert_eq!(1, store.delete_messages_until(10, 3).unwrap());
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!("", stored.last_message_preview);
        assert_eq!(0, stored.last_message_ts);
        assert_eq!(0, stored.last_message_id);
    }

    #[test]
    fn incoming_messages_update_preview_and_unread_once() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        assert!(store
            .record_incoming(&message(10, 1, "hello", 100, false), true)
            .unwrap());
        assert!(!store
            .record_incoming(&message(10, 1, "hello", 100, false), true)
            .unwrap());
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!(stored.last_message_preview, "hello");
        assert_eq!(stored.last_message_ts, 100);
        assert_eq!(stored.unread_count, 1);

        assert!(store
            .record_incoming(&message(10, 2, "older", 50, false), true)
            .unwrap());
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!(stored.last_message_preview, "hello");
        assert_eq!(stored.last_message_ts, 100);
        assert_eq!(stored.unread_count, 2);
    }

    #[test]
    fn message_pages_use_keyset_cursor() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        for id in 1..=5 {
            store
                .insert_message(&message(10, id, &format!("m{id}"), id, false))
                .unwrap();
        }
        let first = store.load_messages(10, None, 2).unwrap();
        assert_eq!(
            first.messages.iter().map(|m| m.id).collect::<Vec<_>>(),
            vec![5, 4]
        );
        assert_eq!(first.next_before_id, Some(4));
        assert!(!first.reached_start);

        let second = store.load_messages(10, first.next_before_id, 2).unwrap();
        assert_eq!(
            second.messages.iter().map(|m| m.id).collect::<Vec<_>>(),
            vec![3, 2]
        );
        let last = store.load_messages(10, second.next_before_id, 2).unwrap();
        assert_eq!(
            last.messages.iter().map(|m| m.id).collect::<Vec<_>>(),
            vec![1]
        );
        assert!(last.reached_start);
        assert_eq!(last.next_before_id, None);
    }

    #[test]
    fn media_metadata_roundtrips_without_bytes() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut msg = message(10, 1, "photo", 100, false);
        msg.media = Some(MediaRef {
            id: "123".into(),
            kind: MediaKind::Photo,
            size_bytes: 4096,
            mime_type: "image/jpeg".into(),
            width: Some(1280),
            height: Some(720),
            duration_secs: None,
            file_name: None,
            spoiler: false,
            waveform: None,
        });
        store.insert_message(&msg).unwrap();
        let page = store.load_messages(10, None, 10).unwrap();
        let stored = &page.messages[0];
        let media = stored.media.as_ref().unwrap();
        assert_eq!(media.id, "123");
        assert_eq!(media.size_bytes, 4096);
        assert_eq!(media.width, Some(1280));
        assert_eq!(media.height, Some(720));
        assert_eq!(None, media.waveform);
    }

    #[test]
    fn dialog_reads_the_media_kind_of_its_last_message() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut photo = message(10, 7, "", 100, false);
        photo.media = Some(photo_media());
        store.insert_message(&photo).unwrap();
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!(7, stored.last_message_id);
        assert_eq!(stored.last_message_media_kind, Some(MediaKind::Photo));

        // A newer text message hides the kind, and deleting it brings the photo
        // (and its kind) back without storing the kind on the chat row.
        store.insert_message(&message(10, 8, "hello", 101, false)).unwrap();
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!(stored.last_message_preview, "hello");
        assert_eq!(stored.last_message_media_kind, None);
        // Deleting the top text message moves the preview (and its live media
        // kind) back to the photo below it.
        store.delete_message(10, 8).unwrap();
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!("", stored.last_message_preview);
        assert_eq!(7, stored.last_message_id);
        assert_eq!(stored.last_message_media_kind, Some(MediaKind::Photo));
    }

    #[test]
    fn messages_in_saved_messages_are_stored_outgoing() {
        let mut store = Store::open_in_memory().unwrap();
        let mut saved = chat(10, "Saved Messages");
        saved.kind = ChatKind::SavedMessages;
        store.upsert_chat(&saved, 0).unwrap();
        store
            .insert_message(&message(10, 1, "note", 100, false))
            .unwrap();
        assert!(store.load_messages(10, None, 10).unwrap().messages[0].outgoing);

        // A private chat keeps the server's incoming direction.
        store.upsert_chat(&chat(20, "Alice"), 0).unwrap();
        store
            .insert_message(&message(20, 1, "hi", 100, false))
            .unwrap();
        assert!(!store.load_messages(20, None, 10).unwrap().messages[0].outgoing);
    }

    #[test]
    fn saved_messages_are_migrated_to_outgoing_and_read() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            let mut saved = chat(10, "Saved Messages");
            saved.kind = ChatKind::SavedMessages;
            store.upsert_chat(&saved, 0).unwrap();
            store
                .insert_message(&message(10, 1, "note", 100, false))
                .unwrap();
            // Simulate a database written before v20: Telegram reports messages
            // in the self chat as incoming, and the unread counter may have
            // counted them.
            store
                .conn
                .execute_batch(
                    "UPDATE messages SET outgoing = 0 WHERE chat_id = 10;
                     UPDATE chats SET unread_count = 3 WHERE id = 10;
                     PRAGMA user_version = 19;",
                )
                .unwrap();
        }
        let store = Store::open(&db.0).unwrap();
        assert_eq!(store.schema_version(), migrations::SCHEMA_VERSION);
        let page = store.load_messages(10, None, 10).unwrap();
        assert!(page.messages[0].outgoing);
        assert_eq!(store.chat(10).unwrap().unwrap().unread_count, 0);
    }

    fn photo_media() -> MediaRef {
        MediaRef {
            id: "photo-1".into(),
            kind: MediaKind::Photo,
            size_bytes: 1024,
            mime_type: "image/jpeg".into(),
            width: Some(800),
            height: Some(600),
            duration_secs: None,
            file_name: None,
            spoiler: false,
            waveform: None,
        }
    }

    fn voice(waveform: Option<Vec<u8>>) -> MediaRef {
        MediaRef {
            id: "900".into(),
            kind: MediaKind::Voice,
            size_bytes: 2048,
            mime_type: "audio/ogg".into(),
            width: None,
            height: None,
            duration_secs: Some(4),
            file_name: None,
            spoiler: false,
            waveform,
        }
    }

    /// The waveform is a BLOB column of its own: it must survive the roundtrip
    /// byte for byte, sit next to a media row without one, and keep working
    /// through `deleted_messages` and search (both re-select the column list).
    #[test]
    fn voice_waveform_roundtrips_and_absent_waveform_stays_none() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut note = message(10, 1, "", 100, false);
        note.media = Some(voice(Some(vec![0, 5, 31])));
        store.insert_message(&note).unwrap();
        let mut silent = message(10, 2, "searchable note", 101, false);
        silent.media = Some(voice(None));
        store.insert_message(&silent).unwrap();

        let page = store.load_messages(10, None, 10).unwrap();
        let loaded = page
            .messages
            .iter()
            .find(|row| row.id == 1)
            .and_then(|row| row.media.as_ref())
            .expect("voice note");
        assert_eq!(Some(&vec![0, 5, 31]), loaded.waveform.as_ref());
        let loaded = page
            .messages
            .iter()
            .find(|row| row.id == 2)
            .and_then(|row| row.media.as_ref())
            .expect("voice note");
        assert_eq!(None, loaded.waveform);

        let hits = store.search_messages("searchable", 10).unwrap();
        assert_eq!(1, hits.len());
        assert_eq!(None, hits[0].message.media.as_ref().unwrap().waveform);

        // Recall drops the media metadata, waveform included.
        assert!(store.mark_message_deleted(10, 1).unwrap());
        assert!(store.load_messages(10, None, 10).unwrap().messages[1]
            .media
            .is_none());
    }

    /// A voice note first cached before schema v18 (no BLOB) is filled in when
    /// the same message arrives again from history with a waveform; bytes that
    /// are already stored are never overwritten by a later delivery.
    #[test]
    fn redelivered_voice_note_backfills_the_waveform() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut legacy = message(10, 3, "", 100, false);
        legacy.media = Some(voice(None));
        store.insert_message(&legacy).unwrap();

        let mut fresh = legacy.clone();
        fresh.media = Some(voice(Some(vec![0, 5, 31])));
        store.insert_message(&fresh).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(
            Some(&vec![0, 5, 31]),
            stored
                .media
                .as_ref()
                .and_then(|media| media.waveform.as_ref())
        );

        let mut second = legacy;
        second.media = Some(voice(Some(vec![1, 2, 3])));
        store.insert_message(&second).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(
            Some(&vec![0, 5, 31]),
            stored
                .media
                .as_ref()
                .and_then(|media| media.waveform.as_ref())
        );
    }

    #[test]
    fn sender_and_forward_names_roundtrip() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut msg = message(10, 2, "hello", 100, false);
        msg.sender_name = Some("Соня".into());
        msg.forward_from_name = Some("SIRUS".into());
        msg.forward_from_id = Some(-1_000_000_000_123);
        store.insert_message(&msg).unwrap();

        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(stored.sender_name.as_deref(), Some("Соня"));
        assert_eq!(stored.forward_from_name.as_deref(), Some("SIRUS"));
        assert_eq!(stored.forward_from_id, Some(-1_000_000_000_123));

        // The joined searches must keep their chat-title column aligned.
        let hits = store.search_messages("hello", 10).unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].message.sender_name.as_deref(), Some("Соня"));
        assert_eq!(hits[0].chat_title, "chat");
    }

    /// A history refresh can arrive without the peer table that produced the
    /// label; it must not erase a name that is already cached.
    #[test]
    fn history_refresh_keeps_a_resolved_forward_name() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut resolved = message(10, 1, "forwarded", 100, false);
        resolved.forward_from_name = Some("Channel".into());
        resolved.forward_from_id = Some(-1_005_000);
        store.record_incoming(&resolved, true).unwrap();

        let mut blank = message(10, 1, "forwarded", 100, false);
        blank.forward_from_id = Some(-1_005_000);
        store.apply_edit(&blank).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(Some("Channel"), stored.forward_from_name.as_deref());

        // Whitespace is not a name and must not overwrite one either.
        blank.forward_from_name = Some("   ".into());
        store.apply_edit(&blank).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(Some("Channel"), stored.forward_from_name.as_deref());
    }

    /// A live update caches the row before the peer table resolves the name;
    /// the follow-up history insert must fill it in.
    #[test]
    fn later_name_fills_a_cached_forward_without_one() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut blank = message(10, 1, "forwarded", 100, false);
        blank.forward_from_id = Some(-1_005_000);
        store.insert_message(&blank).unwrap();
        assert_eq!(
            None,
            store.load_messages(10, None, 10).unwrap().messages[0]
                .forward_from_name
                .as_deref()
        );

        let mut resolved = message(10, 1, "forwarded", 100, false);
        resolved.forward_from_name = Some("Channel".into());
        resolved.forward_from_id = Some(-1_005_000);
        assert!(!store.insert_message(&resolved).unwrap());
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(Some("Channel"), stored.forward_from_name.as_deref());
    }

    #[test]
    fn deleting_chat_cascades_messages() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        store
            .insert_message(&message(10, 1, "a", 1, false))
            .unwrap();
        assert_eq!(store.message_count(10).unwrap(), 1);
        assert!(store.delete_chat(10).unwrap());
        assert_eq!(store.message_count(10).unwrap(), 0);
    }

    #[test]
    fn settings_and_plugin_storage_are_isolated() {
        let mut store = Store::open_in_memory().unwrap();
        store.set_setting("ghost.hide_typing", "true", 1).unwrap();
        assert_eq!(
            store.get_setting("ghost.hide_typing").unwrap().as_deref(),
            Some("true")
        );
        store.plugin_set("plugin.a", "token", "1").unwrap();
        store.plugin_set("plugin.b", "token", "2").unwrap();
        assert_eq!(
            store.plugin_get("plugin.a", "token").unwrap().as_deref(),
            Some("1")
        );
        assert_eq!(store.plugin_clear("plugin.a").unwrap(), 1);
        assert_eq!(
            store.plugin_get("plugin.b", "token").unwrap().as_deref(),
            Some("2")
        );
    }

    #[test]
    fn same_second_messages_order_by_id() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        store
            .insert_message(&message(10, 2, "newer", 100, false))
            .unwrap();
        store
            .insert_message(&message(10, 1, "older", 100, false))
            .unwrap();
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!(stored.last_message_preview, "newer");
        assert_eq!(stored.last_message_id, 2);

        store
            .insert_message(&message(10, 3, "newest", 100, false))
            .unwrap();
        let stored = store.chat(10).unwrap().unwrap();
        assert_eq!(stored.last_message_preview, "newest");
        assert_eq!(stored.last_message_id, 3);
    }

    #[test]
    fn v1_database_is_migrated_to_latest() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(10, "chat"), 0).unwrap();
            store
                .insert_message(&message(10, 5, "hello", 100, false))
                .unwrap();
            store
                .conn
                .execute_batch(
                    "DROP INDEX IF EXISTS idx_chats_dialog_order;
                     ALTER TABLE chats DROP COLUMN last_message_id;
                     ALTER TABLE chats DROP COLUMN pin_order;
                     ALTER TABLE chats DROP COLUMN folder_ids;
                     DROP TABLE IF EXISTS dialog_folders;
                     ALTER TABLE messages DROP COLUMN media_width;
                     ALTER TABLE messages DROP COLUMN media_height;
                     ALTER TABLE messages DROP COLUMN media_duration;
                     ALTER TABLE messages DROP COLUMN media_name;
                     ALTER TABLE messages DROP COLUMN media_spoiler;
                     -- v19 indexes reference columns this test removes, so they
                     -- must go first (a real v1 database never had them).
                     DROP INDEX IF EXISTS idx_messages_deleted;
                     ALTER TABLE messages DROP COLUMN deleted;
                     ALTER TABLE messages DROP COLUMN edited;
                     DROP TABLE IF EXISTS message_edits;
                     ALTER TABLE messages DROP COLUMN reactions;
                     ALTER TABLE messages DROP COLUMN markup;
                     ALTER TABLE messages DROP COLUMN entities;
                     ALTER TABLE messages DROP COLUMN reply_keyboard;
                     ALTER TABLE messages DROP COLUMN forward_name;
                     ALTER TABLE messages DROP COLUMN forward_id;
                     ALTER TABLE messages DROP COLUMN sender_name;
                     ALTER TABLE messages DROP COLUMN deleted_at;
                     ALTER TABLE messages DROP COLUMN web_title;
                     ALTER TABLE messages DROP COLUMN web_description;
                     ALTER TABLE messages DROP COLUMN web_url;
                     ALTER TABLE messages DROP COLUMN web_site;
                     ALTER TABLE messages DROP COLUMN contact_phone;
                     ALTER TABLE messages DROP COLUMN contact_first;
                     ALTER TABLE messages DROP COLUMN contact_last;
                     ALTER TABLE messages DROP COLUMN contact_user_id;
                     ALTER TABLE messages DROP COLUMN dice_emoticon;
                     ALTER TABLE messages DROP COLUMN dice_value;
                     ALTER TABLE messages DROP COLUMN geo_lat;
                     ALTER TABLE messages DROP COLUMN geo_long;
                     ALTER TABLE messages DROP COLUMN geo_title;
                     ALTER TABLE messages DROP COLUMN geo_address;
                     ALTER TABLE messages DROP COLUMN media_waveform;
                     PRAGMA user_version = 1;",
                )
                .unwrap();
        }
        let store = Store::open(&db.0).unwrap();
        assert_eq!(store.schema_version(), migrations::SCHEMA_VERSION);
        assert!(store.quick_check().unwrap());
        // Backfilled from the existing message, not left at 0.
        let migrated = store.chat(10).unwrap().unwrap();
        assert_eq!(migrated.last_message_id, 5);
        assert_eq!(migrated.last_message_preview, "hello");
    }

    #[test]
    fn concurrent_open_migrates_exactly_once() {
        let db = TempDb::path();
        let path = db.0.clone();
        let handles: Vec<_> = (0..4)
            .map(|_| {
                let path = path.clone();
                std::thread::spawn(move || Store::open(&path).map(|store| store.schema_version()))
            })
            .collect();
        for handle in handles {
            let version = handle
                .join()
                .expect("thread panicked")
                .expect("open failed");
            assert_eq!(version, migrations::SCHEMA_VERSION);
        }
    }

    #[test]
    fn pinned_order_follows_server_instead_of_timestamps() {
        let mut store = Store::open_in_memory().unwrap();
        for (id, title, ts) in [(1, "one", 10), (2, "two", 30), (3, "three", 20)] {
            store.upsert_chat(&chat(id, title), 0).unwrap();
            store
                .insert_message(&message(id, ts, "x", ts, false))
                .unwrap();
        }
        store.set_pinned(1, true).unwrap();
        store.set_pinned(3, true).unwrap();
        // Server says 3 was pinned last, so it sits above 1 even though 1 has
        // a newer message.
        store.apply_pinned_order(&[3, 1]).unwrap();
        let listed: Vec<i64> = store
            .list_dialogs(false, 0, 10)
            .unwrap()
            .into_iter()
            .map(|chat| chat.id)
            .collect();
        assert_eq!(listed, vec![3, 1, 2]);
        // A later sync without those pins clears the order.
        store.apply_pinned_order(&[]).unwrap();
        store.set_pinned(1, false).unwrap();
        store.set_pinned(3, false).unwrap();
        let listed: Vec<i64> = store
            .list_dialogs(false, 0, 10)
            .unwrap()
            .into_iter()
            .map(|chat| chat.id)
            .collect();
        assert_eq!(listed, vec![2, 3, 1]);
    }

    #[test]
    fn folders_filter_dialogs_and_sum_unread() {
        let mut store = Store::open_in_memory().unwrap();
        for (id, title) in [(1, "work"), (2, "family"), (3, "news"), (4, "archived")] {
            store.upsert_chat(&chat(id, title), 0).unwrap();
            store
                .insert_message(&message(id, id, title, id, false))
                .unwrap();
        }
        store.set_unread(1, 4).unwrap();
        store.set_unread(2, 1).unwrap();
        store.set_archived(4, true).unwrap();
        store.set_chat_folders(1, &[2]).unwrap();
        store.set_chat_folders(2, &[2]).unwrap();
        store.set_chat_folders(3, &[3]).unwrap();
        store.set_chat_folders(4, &[2]).unwrap();
        store
            .replace_folders(&[
                FolderSummary {
                    id: 2,
                    title: "Work".into(),
                    emoticon: Some("\u{1F4BC}".into()),
                    sort_order: 0,
                    unread_count: 0,
                },
                FolderSummary {
                    id: 3,
                    title: "News".into(),
                    emoticon: None,
                    sort_order: 1,
                    unread_count: 0,
                },
            ])
            .unwrap();

        let work: Vec<i64> = store
            .list_dialogs_in_folder(2, false, 0, 10)
            .unwrap()
            .into_iter()
            .map(|chat| chat.id)
            .collect();
        assert_eq!(
            work,
            vec![2, 1],
            "archived chat must stay out of the folder"
        );

        let folders = store.folders().unwrap();
        assert_eq!(folders.len(), 2);
        assert_eq!(folders[0].title, "Work");
        // Only non-archived chats contribute to the badge.
        assert_eq!(folders[0].unread_count, 5);
        assert_eq!(folders[1].unread_count, 0);

        // Membership is also exposed on the unfiltered list so the UI can page
        // between folders without another query.
        let all = store.list_dialogs(false, 0, 10).unwrap();
        let with_folders: Vec<(i64, Vec<i64>)> = all
            .into_iter()
            .map(|chat| (chat.id, chat.folder_ids))
            .collect();
        assert!(with_folders.contains(&(1, vec![2])));
        assert!(with_folders.contains(&(3, vec![3])));
    }

    #[test]
    fn anti_recall_keeps_the_text_and_clears_media() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut msg = message(10, 1, "secret plans", 100, false);
        msg.media = Some(MediaRef {
            id: "55".into(),
            kind: MediaKind::Photo,
            size_bytes: 10,
            mime_type: "image/jpeg".into(),
            width: None,
            height: None,
            duration_secs: None,
            file_name: None,
            spoiler: false,
            waveform: None,
        });
        store.insert_message(&msg).unwrap();
        assert!(store.mark_message_deleted(10, 1).unwrap());

        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert!(stored.deleted);
        assert_eq!(stored.text, "secret plans");
        assert!(
            stored.media.is_none(),
            "media metadata is dropped on recall"
        );
        // A second recall event for the same id is a no-op but not an error.
        assert!(store.mark_message_deleted(10, 1).unwrap());
    }

    #[test]
    fn retention_prunes_only_old_deleted_rows() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        for (id, sent_at) in [(1, 100), (2, 200), (3, 300)] {
            store
                .insert_message(&message(10, id, "kept", sent_at, false))
                .unwrap();
        }
        store
            .insert_message(&message(10, 4, "live", 100, false))
            .unwrap();
        assert!(store.mark_message_deleted_at(10, 1, 1_000).unwrap());
        assert!(store.mark_message_deleted_at(10, 2, 2_000).unwrap());
        assert!(store.mark_message_deleted_at(10, 3, 3_000).unwrap());

        // Cutoff 2_500 counts from the recall time: two old recalls go, the
        // newest one stays even though the message itself was sent long ago.
        assert_eq!(store.prune_deleted_messages(2_500).unwrap(), 2);
        let kept: Vec<i64> = store
            .deleted_messages(10)
            .unwrap()
            .into_iter()
            .map(|(_, message)| message.id)
            .collect();
        assert_eq!(kept, vec![3]);
        // A live message with the same old timestamp is untouched.
        assert_eq!(store.load_messages(10, None, 10).unwrap().messages.len(), 2);
        // Running it again is a no-op.
        assert_eq!(store.prune_deleted_messages(2_500).unwrap(), 0);
    }

    #[test]
    fn history_backfills_sender_name_without_rewriting_the_row() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        // Live update arrives without the peer name.
        let mut live = message(10, 1, "hi", 100, false);
        live.sender_name = None;
        store.insert_message(&live).unwrap();
        // History for the same id carries it; the insert is ignored but the name
        // gap is filled.
        let mut history = message(10, 1, "hi", 100, false);
        history.sender_name = Some("Соня".into());
        assert!(!store.insert_message(&history).unwrap());
        assert_eq!(
            store.load_messages(10, None, 10).unwrap().messages[0]
                .sender_name
                .as_deref(),
            Some("Соня")
        );
        // A later edit without a name must not erase the known author.
        let mut edit = message(10, 1, "edited", 200, false);
        edit.sender_name = None;
        store.apply_edit(&edit).unwrap();
        assert_eq!(
            store.load_messages(10, None, 10).unwrap().messages[0]
                .sender_name
                .as_deref(),
            Some("Соня")
        );
    }

    #[test]
    fn edits_keep_the_previous_text() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        store
            .insert_message(&message(10, 1, "first version", 100, true))
            .unwrap();

        let mut edited = message(10, 1, "second version", 200, true);
        edited.edited = true;
        assert!(store.apply_edit(&edited).unwrap());

        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(stored.text, "second version");
        assert!(stored.edited);
        assert_eq!(
            store.message_edits(10, 1).unwrap(),
            vec![(200, "first version".to_string())]
        );

        // Same text again must not create a duplicate history entry.
        store.apply_edit(&edited).unwrap();
        assert_eq!(store.message_edits(10, 1).unwrap().len(), 1);
    }

    #[test]
    fn data_survives_reopen() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "persisted"), 10).unwrap();
            store.insert_message(&message(1, 5, "hi", 5, true)).unwrap();
        }
        {
            let store = Store::open(&db.0).unwrap();
            assert_eq!(store.count_dialogs().unwrap(), 1);
            let page = store.load_messages(1, None, 10).unwrap();
            assert_eq!(page.messages.len(), 1);
        }
    }

    #[test]
    fn stats_reflect_data() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(1, "a"), 0).unwrap();
        store.insert_message(&message(1, 2, "x", 2, false)).unwrap();
        let stats = store.stats().unwrap();
        assert_eq!(stats.chats, 1);
        assert_eq!(stats.messages, 1);
        assert!(stats.database_bytes > 0);
    }

    #[test]
    fn reactions_roundtrip_through_storage() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut msg = message(10, 1, "nice", 100, false);
        msg.reactions = vec![
            Reaction {
                emoticon: "👍".into(),
                count: 2,
                chosen: true,
            },
            Reaction {
                emoticon: "🔥".into(),
                count: 1,
                chosen: false,
            },
        ];
        store.insert_message(&msg).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(stored.reactions, msg.reactions);

        // Reacting again rewrites the aggregate without touching the text.
        let mut updated = msg.clone();
        updated.reactions = vec![Reaction {
            emoticon: "🔥".into(),
            count: 3,
            chosen: true,
        }];
        store.apply_edit(&updated).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(stored.reactions.len(), 1);
        assert_eq!(stored.reactions[0].count, 3);
        // Recording a reaction must not flag the message as text-edited.
        assert!(!stored.edited);
    }

    #[test]
    fn inline_markup_roundtrips_through_storage() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "bot"), 0).unwrap();
        let mut msg = message(10, 2, "/start", 100, false);
        msg.markup = vec![
            vec![
                InlineButton {
                    text: "Open".into(),
                    kind: InlineButtonKind::Url("https://example.com".into()),
                },
                InlineButton {
                    text: "Press".into(),
                    kind: InlineButtonKind::Callback {
                        data: vec![1, 2, 3],
                    },
                },
            ],
            vec![InlineButton {
                text: "Copy".into(),
                kind: InlineButtonKind::Copy("text".into()),
            }],
        ];
        store.insert_message(&msg).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(stored.markup, msg.markup);

        // An edit without a keyboard clears it, like Telegram does.
        let mut edited = msg.clone();
        edited.markup = Vec::new();
        store.apply_edit(&edited).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert!(stored.markup.is_empty());
    }

    #[test]
    fn entities_roundtrip_through_storage() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut msg = message(10, 3, "bold link", 100, false);
        msg.entities = vec![
            MessageEntity {
                kind: EntityKind::Bold,
                offset: 0,
                length: 4,
                url: None,
                document_id: None,
            },
            MessageEntity {
                kind: EntityKind::TextUrl,
                offset: 5,
                length: 4,
                url: Some("https://example.com".into()),
                document_id: None,
            },
        ];
        store.insert_message(&msg).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(stored.entities, msg.entities);

        let mut edited = msg.clone();
        edited.entities.clear();
        store.apply_edit(&edited).unwrap();
        let stored = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert!(stored.entities.is_empty());
    }

    /// The incoming path in `telegram_poll_updates` calls
    /// `mark_message_deleted` for every `RemoteUpdate::MessageDeleted` while
    /// anti-recall keeps the row. Telegram may deliver the same deletion twice;
    /// after a reopen exactly one row must remain with its original text, and a
    /// different dialog that happens to use the same message id must be intact.
    #[test]
    fn duplicate_incoming_delete_keeps_one_row_and_original_text() {
        let db = TempDb::path();
        let mut store = Store::open(&db.0).unwrap();
        store.upsert_chat(&chat(1, "First"), 1).unwrap();
        store.upsert_chat(&chat(2, "Second"), 1).unwrap();
        store
            .insert_message(&message(1, 7, "original text", 100, false))
            .unwrap();
        store
            .insert_message(&message(2, 7, "other dialog", 100, false))
            .unwrap();

        // Two identical incoming deletions (the FFI loop applies each update).
        store.mark_message_deleted(1, 7).unwrap();
        store.mark_message_deleted(1, 7).unwrap();
        drop(store);

        let store = Store::open(&db.0).unwrap();
        let history = store.load_messages(1, None, 10).unwrap();
        assert_eq!(1, history.messages.len());
        let kept = &history.messages[0];
        assert_eq!(7, kept.id);
        assert_eq!(1, kept.chat_id);
        assert_eq!("original text", kept.text);
        assert!(kept.deleted);

        let deleted = store.deleted_messages(10).unwrap();
        assert_eq!(1, deleted.len());
        assert_eq!(1, deleted[0].1.chat_id);
        assert_eq!(7, deleted[0].1.id);

        let untouched = store.load_messages(2, None, 10).unwrap();
        assert_eq!(1, untouched.messages.len());
        assert_eq!("other dialog", untouched.messages[0].text);
        assert!(!untouched.messages[0].deleted);
    }

    fn photo(id: &str) -> MediaRef {
        MediaRef {
            id: id.to_string(),
            kind: MediaKind::Photo,
            size_bytes: 1024,
            mime_type: "image/jpeg".into(),
            width: Some(800),
            height: Some(600),
            duration_secs: None,
            file_name: None,
            spoiler: false,
            waveform: None,
        }
    }

    /// Two consecutive media-only edits share the server timestamp
    /// (`message.date()`), which the old primary key treated as a duplicate.
    /// Both previous attachments must survive, in order, through a reopen.
    #[test]
    fn consecutive_media_edits_with_same_timestamp_both_survive() {
        let db = TempDb::path();
        let mut store = Store::open(&db.0).unwrap();
        store.upsert_chat(&chat(1, "Media"), 1).unwrap();
        let mut original = message(1, 5, "caption", 100, false);
        original.media = Some(photo("A"));
        store.insert_message(&original).unwrap();

        let mut b = original.clone();
        b.sent_at = 100;
        b.media = Some(photo("B"));
        store.apply_edit(&b).unwrap();
        store.apply_edit(&b).unwrap();

        let mut c = original.clone();
        c.sent_at = 100;
        c.media = Some(photo("C"));
        store.apply_edit(&c).unwrap();
        store.apply_edit(&c).unwrap();
        drop(store);

        let store = Store::open(&db.0).unwrap();
        let current = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!("caption", current.text);
        assert_eq!(Some("C"), current.media.as_ref().map(|m| m.id.as_str()));
        assert!(current.edited);

        let revisions = store.message_revisions(1, 5).unwrap();
        assert_eq!(2, revisions.len(), "photos A and B must both be kept");
        assert_eq!(Some("A"), revisions[0].media_id.as_deref());
        assert_eq!(Some("B"), revisions[1].media_id.as_deref());
        assert_eq!(Some("photo"), revisions[0].media_kind.as_deref());
        assert_eq!(Some("photo"), revisions[1].media_kind.as_deref());
        assert_eq!(100, revisions[0].edited_at);
        assert_eq!(100, revisions[1].edited_at);
        // The text-only view used by the FFI sees the same two revisions.
        assert_eq!(2, store.message_edits(1, 5).unwrap().len());
    }

    /// The revision keeps the kind of the attachment that was current before
    /// the edit, so the history can label it even when the message row has
    /// already switched to a different kind.
    #[test]
    fn apply_edit_records_previous_media_kind() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(1, "Kinds"), 1).unwrap();
        let mut original = message(1, 5, "caption", 100, false);
        original.media = Some(photo("A"));
        store.insert_message(&original).unwrap();

        let mut video = photo("B");
        video.kind = MediaKind::Video;
        video.mime_type = "video/mp4".into();
        let mut edited = message(1, 5, "new caption", 101, false);
        edited.media = Some(video);
        store.apply_edit(&edited).unwrap();

        let revisions = store.message_revisions(1, 5).unwrap();
        assert_eq!(1, revisions.len());
        assert_eq!(Some("A"), revisions[0].media_id.as_deref());
        assert_eq!(Some("photo"), revisions[0].media_kind.as_deref());
    }

    /// A later text-only edit appends a revision but must not touch the kind
    /// recorded on earlier ones; the appended revision inherits the kind that
    /// is still current on the message.
    #[test]
    fn text_only_edit_keeps_previous_revision_media_kind() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(1, "Text"), 1).unwrap();
        let mut original = message(1, 5, "caption", 100, false);
        original.media = Some(photo("A"));
        store.insert_message(&original).unwrap();

        let mut video = photo("B");
        video.kind = MediaKind::Video;
        video.mime_type = "video/mp4".into();
        let mut replaced = message(1, 5, "caption", 100, false);
        replaced.media = Some(video.clone());
        store.apply_edit(&replaced).unwrap();

        // Same attachment, new text: only the caption changes.
        let mut text_only = message(1, 5, "better caption", 101, false);
        text_only.media = Some(video);
        store.apply_edit(&text_only).unwrap();

        let revisions = store.message_revisions(1, 5).unwrap();
        assert_eq!(2, revisions.len());
        assert_eq!("caption", revisions[0].text);
        assert_eq!(Some("A"), revisions[0].media_id.as_deref());
        assert_eq!(Some("photo"), revisions[0].media_kind.as_deref());
        assert_eq!("caption", revisions[1].text);
        assert_eq!(Some("B"), revisions[1].media_id.as_deref());
        assert_eq!(Some("video"), revisions[1].media_kind.as_deref());
    }

    /// Two connections on the same file apply the same edit concurrently. The
    /// IMMEDIATE transaction makes the second one read the already-updated row,
    /// so only the original state is recorded once.
    #[test]
    fn concurrent_identical_edit_from_two_connections_adds_one_revision() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "Race"), 1).unwrap();
            let mut original = message(1, 5, "caption", 100, false);
            original.media = Some(photo("A"));
            store.insert_message(&original).unwrap();
        }
        let mut first = Store::open(&db.0).unwrap();
        let mut second = Store::open(&db.0).unwrap();
        let mut edited = message(1, 5, "caption", 100, false);
        edited.media = Some(photo("B"));
        let first_edit = edited.clone();
        let second_edit = edited;
        let barrier = std::sync::Arc::new(std::sync::Barrier::new(2));
        let first_barrier = barrier.clone();
        let second_barrier = barrier.clone();
        let one = std::thread::spawn(move || {
            first_barrier.wait();
            first.apply_edit(&first_edit)
        });
        let two = std::thread::spawn(move || {
            second_barrier.wait();
            second.apply_edit(&second_edit)
        });
        assert!(one.join().expect("first store panicked").unwrap());
        assert!(two.join().expect("second store panicked").unwrap());

        let store = Store::open(&db.0).unwrap();
        let current = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!(Some("B"), current.media.as_ref().map(|m| m.id.as_str()));
        let revisions = store.message_revisions(1, 5).unwrap();
        assert_eq!(
            1,
            revisions.len(),
            "the duplicate edit must not add a revision"
        );
        assert_eq!(Some("A"), revisions[0].media_id.as_deref());
    }

    /// A real file database at schema v11 with one text revision, then reopened
    /// so the v12 migration rebuilds `message_edits`. The legacy row must
    /// survive without a media id, and the first edit after the upgrade must be
    /// recorded even though it carries the same server timestamp.
    #[test]
    fn v11_revisions_survive_migration_and_first_edit_after_upgrade() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "Legacy"), 1).unwrap();
            let mut current = message(1, 5, "caption", 100, false);
            current.media = Some(photo("A"));
            store.insert_message(&current).unwrap();
            // v11 shape: no revision id, no media column, timestamp in the key.
            store
                .conn
                .execute_batch(
                    "DROP TABLE message_edits;
                     CREATE TABLE message_edits (
                         chat_id    INTEGER NOT NULL,
                         message_id INTEGER NOT NULL,
                         text       TEXT    NOT NULL,
                         edited_at  INTEGER NOT NULL,
                         PRIMARY KEY (chat_id, message_id, edited_at)
                     ) WITHOUT ROWID;
                     INSERT INTO message_edits (chat_id, message_id, text, edited_at)
                         VALUES (1, 5, 'original caption', 100);
                     ALTER TABLE messages DROP COLUMN sender_name;
                     ALTER TABLE messages DROP COLUMN deleted_at;
                     ALTER TABLE messages DROP COLUMN web_title;
                     ALTER TABLE messages DROP COLUMN web_description;
                     ALTER TABLE messages DROP COLUMN web_url;
                     ALTER TABLE messages DROP COLUMN web_site;
                     ALTER TABLE messages DROP COLUMN contact_phone;
                     ALTER TABLE messages DROP COLUMN contact_first;
                     ALTER TABLE messages DROP COLUMN contact_last;
                     ALTER TABLE messages DROP COLUMN contact_user_id;
                     ALTER TABLE messages DROP COLUMN dice_emoticon;
                     ALTER TABLE messages DROP COLUMN dice_value;
                     ALTER TABLE messages DROP COLUMN geo_lat;
                     ALTER TABLE messages DROP COLUMN geo_long;
                     ALTER TABLE messages DROP COLUMN geo_title;
                     ALTER TABLE messages DROP COLUMN geo_address;
                     ALTER TABLE messages DROP COLUMN media_waveform;
                     PRAGMA user_version = 11;",
                )
                .unwrap();
        }

        let mut store = Store::open(&db.0).unwrap();
        assert_eq!(store.schema_version(), migrations::SCHEMA_VERSION);
        let legacy = store.message_revisions(1, 5).unwrap();
        assert_eq!(1, legacy.len());
        assert_eq!("original caption", legacy[0].text);
        assert_eq!(100, legacy[0].edited_at);
        assert_eq!(None, legacy[0].media_id);

        let mut edited = message(1, 5, "caption", 100, false);
        edited.media = Some(photo("B"));
        store.apply_edit(&edited).unwrap();
        drop(store);

        let store = Store::open(&db.0).unwrap();
        let revisions = store.message_revisions(1, 5).unwrap();
        assert_eq!(2, revisions.len());
        assert_eq!("original caption", revisions[0].text);
        assert_eq!(None, revisions[0].media_id);
        assert_eq!(None, revisions[0].media_kind);
        assert_eq!("caption", revisions[1].text);
        assert_eq!(Some("A"), revisions[1].media_id.as_deref());
        assert_eq!(Some("photo"), revisions[1].media_kind.as_deref());
        let current = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!(Some("B"), current.media.as_ref().map(|m| m.id.as_str()));
    }

    /// Schema v16 stored the revision media id without its kind. The upgrade
    /// must keep those rows readable (kind unknown) and start filling the kind
    /// on the next edit.
    #[test]
    fn v16_revisions_gain_media_kind_on_upgrade() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "V16"), 1).unwrap();
            let mut current = message(1, 5, "caption", 100, false);
            current.media = Some(photo("A"));
            store.insert_message(&current).unwrap();
            let mut edited = message(1, 5, "edited caption", 101, false);
            edited.media = Some(photo("B"));
            store.apply_edit(&edited).unwrap();
            // Rebuild the v16 shape: revisions have a media id but no kind.
            store
                .conn
                .execute_batch(
                    "ALTER TABLE message_edits DROP COLUMN media_kind;
                     ALTER TABLE messages DROP COLUMN media_waveform;
                     PRAGMA user_version = 16;",
                )
                .unwrap();
        }

        let mut store = Store::open(&db.0).unwrap();
        assert_eq!(migrations::SCHEMA_VERSION, store.schema_version());
        let legacy = store.message_revisions(1, 5).unwrap();
        assert_eq!(1, legacy.len());
        assert_eq!("caption", legacy[0].text);
        assert_eq!(Some("A"), legacy[0].media_id.as_deref());
        assert_eq!(None, legacy[0].media_kind);

        let mut edited = message(1, 5, "third caption", 102, false);
        edited.media = Some(photo("C"));
        store.apply_edit(&edited).unwrap();

        let revisions = store.message_revisions(1, 5).unwrap();
        assert_eq!(2, revisions.len());
        assert_eq!(None, revisions[0].media_kind, "legacy row stays untouched");
        assert_eq!(Some("B"), revisions[1].media_id.as_deref());
        assert_eq!(Some("photo"), revisions[1].media_kind.as_deref());
    }

    /// Schema v17 had no waveform column. The upgrade must leave existing rows
    /// readable with `None` and let new writes persist the bytes.
    #[test]
    fn v17_messages_gain_waveform_on_upgrade() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "V17"), 1).unwrap();
            let mut legacy = message(1, 1, "old note", 100, false);
            legacy.media = Some(voice(None));
            store.insert_message(&legacy).unwrap();
            store
                .conn
                .execute_batch(
                    "ALTER TABLE messages DROP COLUMN media_waveform;
                     PRAGMA user_version = 17;",
                )
                .unwrap();
        }

        let mut store = Store::open(&db.0).unwrap();
        assert_eq!(migrations::SCHEMA_VERSION, store.schema_version());
        let page = store.load_messages(1, None, 10).unwrap();
        let media = page.messages[0].media.as_ref().expect("legacy media");
        assert_eq!(MediaKind::Voice, media.kind);
        assert_eq!(None, media.waveform, "legacy row has no waveform");

        let mut fresh = message(1, 2, "", 101, false);
        fresh.media = Some(voice(Some(vec![0, 5, 31])));
        store.insert_message(&fresh).unwrap();
        drop(store);

        let store = Store::open(&db.0).unwrap();
        let page = store.load_messages(1, None, 10).unwrap();
        let media = page
            .messages
            .iter()
            .find(|row| row.id == 2)
            .and_then(|row| row.media.as_ref())
            .expect("new voice note");
        assert_eq!(Some(&vec![0, 5, 31]), media.waveform.as_ref());
    }

    fn web_page() -> WebPagePreview {
        WebPagePreview {
            title: Some("Preview title".into()),
            description: Some("Short description".into()),
            url: Some("https://example.com/story".into()),
            site_name: Some("Example".into()),
        }
    }

    /// The preview columns come after `sender_name`, which earlier migrations
    /// introduced; a row must map every column back to the right field.
    #[test]
    fn web_page_roundtrips_alongside_names_and_recall_state() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        let mut msg = message(10, 1, "https://example.com/story", 100, false);
        msg.web_page = Some(web_page());
        msg.sender_name = Some("Alice".into());
        msg.forward_from_name = Some("Channel".into());
        msg.forward_from_id = Some(-1_005_000);
        msg.deleted = true;
        store.insert_message(&msg).unwrap();

        let loaded = &store.load_messages(10, None, 10).unwrap().messages[0];
        assert_eq!(loaded, &msg);
        assert_eq!(Some(&web_page()), loaded.web_page.as_ref());
        assert_eq!(Some("Alice"), loaded.sender_name.as_deref());
        assert_eq!(Some("Channel"), loaded.forward_from_name.as_deref());
        assert_eq!(Some(-1_005_000), loaded.forward_from_id);
        assert!(loaded.deleted);

        // `deleted_messages` and `search_messages` append the chat title after
        // the message columns; the offset must still point at it.
        let recalled = store.deleted_messages(10).unwrap();
        assert_eq!(1, recalled.len());
        assert_eq!("chat", recalled[0].0);
        assert_eq!(msg.id, recalled[0].1.id);
        let hits = store.search_messages("example", 10).unwrap();
        assert_eq!(1, hits.len());
        assert_eq!("chat", hits[0].chat_title);
        assert_eq!(Some(&web_page()), hits[0].message.web_page.as_ref());
    }

    #[test]
    fn web_page_survives_reopen() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "Alice"), 0).unwrap();
            let mut msg = message(1, 7, "read this", 50, false);
            msg.web_page = Some(web_page());
            store.insert_message(&msg).unwrap();
        }
        let store = Store::open(&db.0).unwrap();
        let loaded = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!(Some(&web_page()), loaded.web_page.as_ref());
    }

    /// A row cached before previews were persisted (or arriving first as a live
    /// update) gains the preview from a later history fetch, but an existing
    /// preview is never overwritten.
    #[test]
    fn history_backfills_a_missing_web_page() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(1, "Alice"), 0).unwrap();
        store
            .insert_message(&message(1, 5, "text", 100, false))
            .unwrap();
        let mut with_preview = message(1, 5, "text", 100, false);
        with_preview.web_page = Some(web_page());
        assert!(!store.insert_message(&with_preview).unwrap());
        let loaded = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!(Some(&web_page()), loaded.web_page.as_ref());

        let mut other = message(1, 5, "text", 100, false);
        other.web_page = Some(WebPagePreview {
            title: Some("Replacement".into()),
            ..web_page()
        });
        store.insert_message(&other).unwrap();
        let loaded = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!(Some(&web_page()), loaded.web_page.as_ref());
    }

    /// A database written by schema v14 has no preview columns. Reopening must
    /// add them without touching the existing row, and new rows must carry the
    /// preview.
    #[test]
    fn v14_database_gains_web_page_columns() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "Legacy"), 0).unwrap();
            let mut msg = message(1, 3, "old message", 100, false);
            msg.sender_name = Some("Alice".into());
            msg.web_page = Some(web_page());
            store.insert_message(&msg).unwrap();
            store
                .conn
                .execute_batch(
                    "ALTER TABLE messages DROP COLUMN web_title;
                     ALTER TABLE messages DROP COLUMN web_description;
                     ALTER TABLE messages DROP COLUMN web_url;
                     ALTER TABLE messages DROP COLUMN web_site;
                     ALTER TABLE messages DROP COLUMN contact_phone;
                     ALTER TABLE messages DROP COLUMN contact_first;
                     ALTER TABLE messages DROP COLUMN contact_last;
                     ALTER TABLE messages DROP COLUMN contact_user_id;
                     ALTER TABLE messages DROP COLUMN dice_emoticon;
                     ALTER TABLE messages DROP COLUMN dice_value;
                     ALTER TABLE messages DROP COLUMN geo_lat;
                     ALTER TABLE messages DROP COLUMN geo_long;
                     ALTER TABLE messages DROP COLUMN geo_title;
                     ALTER TABLE messages DROP COLUMN geo_address;
                     ALTER TABLE message_edits DROP COLUMN media_kind;
                     ALTER TABLE messages DROP COLUMN media_waveform;
                     PRAGMA user_version = 14;",
                )
                .unwrap();
        }

        let mut store = Store::open(&db.0).unwrap();
        assert_eq!(migrations::SCHEMA_VERSION, store.schema_version());
        let legacy = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!(None, legacy.web_page);
        assert_eq!(Some("Alice"), legacy.sender_name.as_deref());
        assert_eq!("old message", legacy.text);

        let mut msg = message(1, 4, "new message", 101, false);
        msg.web_page = Some(web_page());
        assert!(store.insert_message(&msg).unwrap());
        let page = store.load_messages(1, None, 10).unwrap();
        assert_eq!(Some(&web_page()), page.messages[0].web_page.as_ref());
        assert!(store.quick_check().unwrap());
    }

    fn contact_card() -> ContactCard {
        ContactCard {
            phone: "+15551234567".into(),
            first_name: "Alice".into(),
            last_name: "Smith".into(),
            user_id: 42,
        }
    }

    fn dice_roll() -> DiceRoll {
        DiceRoll {
            emoticon: "🎲".into(),
            value: 4,
        }
    }

    fn geo_place() -> GeoPlace {
        GeoPlace {
            lat: 55.75,
            long: 37.62,
            title: Some("Cafe".into()),
            address: Some("Main street 1".into()),
        }
    }

    /// The ten card columns follow `web_site`, so every column must map back to
    /// its field and the chat title appended by `deleted_messages` /
    /// `search_messages` must sit after all 40 message columns.
    #[test]
    fn cards_roundtrip_alongside_names_and_recall_state() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();

        let mut contact = message(10, 1, "Alice Smith", 100, false);
        contact.contact = Some(contact_card());
        contact.sender_name = Some("Bob".into());
        contact.deleted = true;
        store.insert_message(&contact).unwrap();

        let mut dice = message(10, 2, "🎲 4", 101, false);
        dice.dice = Some(dice_roll());
        store.insert_message(&dice).unwrap();

        let mut geo = message(10, 3, "Cafe", 102, false);
        geo.location = Some(geo_place());
        store.insert_message(&geo).unwrap();

        let page = store.load_messages(10, None, 10).unwrap();
        let by_id = |id: i64| {
            page.messages
                .iter()
                .find(|message| message.id == id)
                .expect("stored row")
        };
        assert_eq!(by_id(1).contact.as_ref(), Some(&contact_card()));
        assert_eq!(Some("Bob"), by_id(1).sender_name.as_deref());
        assert_eq!(by_id(2).dice.as_ref(), Some(&dice_roll()));
        assert_eq!(by_id(3).location.as_ref(), Some(&geo_place()));
        // Columns of the other card kinds stay empty for a row.
        assert_eq!(None, by_id(1).dice);
        assert_eq!(None, by_id(1).location);
        assert_eq!(None, by_id(2).contact);
        assert_eq!(None, by_id(2).location);
        assert_eq!(None, by_id(3).contact);
        assert_eq!(None, by_id(3).dice);

        let recalled = store.deleted_messages(10).unwrap();
        assert_eq!(1, recalled.len());
        assert_eq!("chat", recalled[0].0);
        assert_eq!(Some(&contact_card()), recalled[0].1.contact.as_ref());
        let hits = store.search_messages("Cafe", 10).unwrap();
        assert_eq!(1, hits.len());
        assert_eq!("chat", hits[0].chat_title);
        assert_eq!(Some(&geo_place()), hits[0].message.location.as_ref());
    }

    #[test]
    fn cards_survive_reopen() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "Alice"), 0).unwrap();
            let mut too = message(1, 1, "Alice Smith", 50, false);
            too.contact = Some(contact_card());
            store.insert_message(&too).unwrap();
            let mut roll = message(1, 2, "🎲 4", 51, false);
            roll.dice = Some(dice_roll());
            store.insert_message(&roll).unwrap();
            let mut place = message(1, 3, "Cafe", 52, false);
            place.location = Some(geo_place());
            store.insert_message(&place).unwrap();
        }
        let store = Store::open(&db.0).unwrap();
        let page = store.load_messages(1, None, 10).unwrap();
        let by_id = |id: i64| {
            page.messages
                .iter()
                .find(|message| message.id == id)
                .expect("stored row")
        };
        assert_eq!(Some(&contact_card()), by_id(1).contact.as_ref());
        assert_eq!(Some(&dice_roll()), by_id(2).dice.as_ref());
        assert_eq!(Some(&geo_place()), by_id(3).location.as_ref());
    }

    /// An edit rewrites the card columns too; a stale row must not keep the
    /// previous dice value or venue.
    #[test]
    fn apply_edit_rewrites_card_fields() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(1, "Alice"), 0).unwrap();
        let mut roll = message(1, 1, "🎲 4", 50, false);
        roll.dice = Some(dice_roll());
        store.insert_message(&roll).unwrap();

        let mut edited = roll.clone();
        edited.text = "🎲 6".into();
        edited.dice = Some(DiceRoll {
            emoticon: "🎲".into(),
            value: 6,
        });
        assert!(store.apply_edit(&edited).unwrap());

        let loaded = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!(Some(6), loaded.dice.as_ref().map(|dice| dice.value));
        assert_eq!("🎲 6", loaded.text);
    }

    /// A database written by schema v15 has no card columns. Reopening must add
    /// them and keep the existing row readable.
    #[test]
    fn v15_database_gains_card_columns() {
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(1, "Legacy"), 0).unwrap();
            let mut msg = message(1, 3, "old message", 100, false);
            msg.sender_name = Some("Alice".into());
            store.insert_message(&msg).unwrap();
            store
                .conn
                .execute_batch(
                    "ALTER TABLE messages DROP COLUMN contact_phone;
                     ALTER TABLE messages DROP COLUMN contact_first;
                     ALTER TABLE messages DROP COLUMN contact_last;
                     ALTER TABLE messages DROP COLUMN contact_user_id;
                     ALTER TABLE messages DROP COLUMN dice_emoticon;
                     ALTER TABLE messages DROP COLUMN dice_value;
                     ALTER TABLE messages DROP COLUMN geo_lat;
                     ALTER TABLE messages DROP COLUMN geo_long;
                     ALTER TABLE messages DROP COLUMN geo_title;
                     ALTER TABLE messages DROP COLUMN geo_address;
                     ALTER TABLE message_edits DROP COLUMN media_kind;
                     ALTER TABLE messages DROP COLUMN media_waveform;
                     PRAGMA user_version = 15;",
                )
                .unwrap();
        }

        let mut store = Store::open(&db.0).unwrap();
        assert_eq!(migrations::SCHEMA_VERSION, store.schema_version());
        let legacy = &store.load_messages(1, None, 10).unwrap().messages[0];
        assert_eq!(None, legacy.contact);
        assert_eq!(None, legacy.dice);
        assert_eq!(None, legacy.location);
        assert_eq!(Some("Alice"), legacy.sender_name.as_deref());

        let mut msg = message(1, 4, "🎲 6", 101, false);
        msg.dice = Some(DiceRoll {
            emoticon: "🎲".into(),
            value: 6,
        });
        assert!(store.insert_message(&msg).unwrap());
        let page = store.load_messages(1, None, 10).unwrap();
        assert_eq!(
            Some(6),
            page.messages[0].dice.as_ref().map(|dice| dice.value)
        );
        assert!(store.quick_check().unwrap());
    }

    /// v19 adds the two indexes that the hot read paths depend on. They must be
    /// created on a fresh database and added to an existing one, without
    /// touching any other schema object.
    #[test]
    fn v19_hot_path_indexes_exist_after_migration() {
        let index_names = |store: &Store| -> Vec<String> {
            let mut stmt = store
                .conn
                .prepare("SELECT name FROM sqlite_master WHERE type = 'index' ORDER BY name")
                .unwrap();
            let rows = stmt.query_map([], |row| row.get::<_, String>(0)).unwrap();
            rows.map(|row| row.unwrap()).collect()
        };

        let fresh = Store::open_in_memory().unwrap();
        let names = index_names(&fresh);
        assert!(names.contains(&"idx_messages_chat_sent_at".to_string()));
        assert!(names.contains(&"idx_messages_deleted".to_string()));

        // A database that already holds rows upgrades in place and keeps them.
        let db = TempDb::path();
        {
            let mut store = Store::open(&db.0).unwrap();
            store.upsert_chat(&chat(10, "chat"), 0).unwrap();
            store
                .insert_message(&message(10, 1, "old", 100, false))
                .unwrap();
            assert!(store.mark_message_deleted_at(10, 1, 500).unwrap());
            store
                .conn
                .execute_batch(
                    "DROP INDEX idx_messages_chat_sent_at;
                     DROP INDEX idx_messages_deleted;
                     PRAGMA user_version = 18;",
                )
                .unwrap();
        }
        let store = Store::open(&db.0).unwrap();
        assert_eq!(store.schema_version(), migrations::SCHEMA_VERSION);
        let names = index_names(&store);
        assert!(names.contains(&"idx_messages_chat_sent_at".to_string()));
        assert!(names.contains(&"idx_messages_deleted".to_string()));
        assert_eq!(store.load_messages(10, None, 10).unwrap().messages.len(), 1);
        assert_eq!(store.deleted_messages(10).unwrap().len(), 1);
        assert!(store.quick_check().unwrap());
    }

    /// "Jump to date" picks the newest message at or before a timestamp, and
    /// must prefer the higher server id when two messages share a timestamp
    /// (the ordering the dialog preview also uses).
    #[test]
    fn message_id_at_or_before_prefers_higher_id_on_ties() {
        let mut store = Store::open_in_memory().unwrap();
        store.upsert_chat(&chat(10, "chat"), 0).unwrap();
        store
            .insert_message(&message(10, 3, "third", 300, false))
            .unwrap();
        store
            .insert_message(&message(10, 1, "first", 100, false))
            .unwrap();
        store
            .insert_message(&message(10, 2, "second", 100, false))
            .unwrap();

        assert_eq!(Some(3), store.message_id_at_or_before(10, 300).unwrap());
        assert_eq!(Some(2), store.message_id_at_or_before(10, 200).unwrap());
        assert_eq!(Some(2), store.message_id_at_or_before(10, 100).unwrap());
        assert_eq!(None, store.message_id_at_or_before(10, 99).unwrap());
        assert_eq!(None, store.message_id_at_or_before(11, 300).unwrap());
    }

    #[test]
    fn dialog_page_applies_as_one_transaction() {
        let db = TempDb::path();
        let mut store = Store::open(&db.0).unwrap();
        // Force the second chat insert to fail. A per-row loop would leave
        // chat 1 behind; the batch API must roll the whole page back.
        store
            .conn
            .execute_batch(
                "CREATE TRIGGER fail_second_chat BEFORE INSERT ON chats
                 WHEN NEW.id = 2 BEGIN SELECT RAISE(ABORT, 'boom'); END;",
            )
            .unwrap();
        let rows = vec![
            DialogSyncRow {
                chat: chat(1, "first"),
                folder_ids: Some(vec![7]),
                message: Some(message(1, 10, "hello", 100, false)),
            },
            DialogSyncRow {
                chat: chat(2, "second"),
                folder_ids: Some(vec![7]),
                message: Some(message(2, 11, "hello", 100, false)),
            },
        ];
        assert!(store.apply_dialog_page(&rows, &[], None, 1).is_err());
        let stats = store.stats().unwrap();
        assert_eq!(0, stats.chats);
        assert_eq!(0, stats.messages);
    }

    #[test]
    fn dialog_page_sets_folders_only_when_definitions_are_known() {
        let db = TempDb::path();
        let mut store = Store::open(&db.0).unwrap();
        let rows = vec![DialogSyncRow {
            chat: chat(1, "first"),
            folder_ids: Some(vec![7]),
            message: None,
        }];
        store.apply_dialog_page(&rows, &[], None, 1).unwrap();
        assert_eq!(vec![7], store.chat(1).unwrap().unwrap().folder_ids);
        // A failed folder fetch must not erase the cached membership.
        let rows = vec![DialogSyncRow {
            chat: chat(1, "first"),
            folder_ids: None,
            message: None,
        }];
        store.apply_dialog_page(&rows, &[], None, 2).unwrap();
        assert_eq!(vec![7], store.chat(1).unwrap().unwrap().folder_ids);
    }
}
