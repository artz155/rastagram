use std::path::Path;

use ayu_core::model::{
    ChatKind, ChatSummary, FolderSummary, InlineButton, MediaKind, MediaRef, Message,
    MessageEntity, MessagePage, MessageStatus, Reaction, ReplyButton,
};
use rusqlite::{params, Connection, OptionalExtension, Row};
use std::time::Duration;

use crate::error::{StorageError, StorageResult};
use crate::migrations;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct StoreStats {
    pub schema_version: i64,
    pub chats: i64,
    pub messages: i64,
    pub database_bytes: i64,
    pub settings: i64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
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
        self.conn.execute(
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

    pub fn chat(&self, id: i64) -> StorageResult<Option<ChatSummary>> {
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, kind, title, last_message_preview, last_message_ts, last_message_id,
                    unread_count, pinned, muted, archived, avatar_color, folder_ids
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
                    unread_count, pinned, muted, archived, avatar_color, folder_ids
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

    pub fn count_dialogs(&self) -> StorageResult<i64> {
        Ok(self
            .conn
            .query_row("SELECT COUNT(*) FROM chats", [], |row| row.get(0))?)
    }

    pub fn set_unread(&mut self, chat_id: i64, unread: u32) -> StorageResult<bool> {
        let changed = self.conn.execute(
            "UPDATE chats SET unread_count = ?2 WHERE id = ?1",
            params![chat_id, unread],
        )?;
        Ok(changed > 0)
    }

    /// Clears the local unread counter. The network layer decides separately
    /// whether `messages.readHistory` is sent (Ghost Mode policy).
    pub fn mark_locally_read(&mut self, chat_id: i64) -> StorageResult<bool> {
        Ok(self.conn.execute(
            "UPDATE chats SET unread_count = 0 WHERE id = ?1",
            params![chat_id],
        )? > 0)
    }

    pub fn set_pinned(&mut self, chat_id: i64, pinned: bool) -> StorageResult<bool> {
        Ok(self.conn.execute(
            "UPDATE chats SET pinned = ?2 WHERE id = ?1",
            params![chat_id, pinned as i64],
        )? > 0)
    }

    /// Mirrors the server mute state so the notification service and list rows
    /// agree without waiting for the next dialog sync.
    pub fn set_muted(&mut self, chat_id: i64, muted: bool) -> StorageResult<bool> {
        Ok(self.conn.execute(
            "UPDATE chats SET muted = ?2 WHERE id = ?1",
            params![chat_id, muted as i64],
        )? > 0)
    }

    pub fn set_archived(&mut self, chat_id: i64, archived: bool) -> StorageResult<bool> {
        Ok(self.conn.execute(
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
        tx.execute("UPDATE chats SET pin_order = 0", [])?;
        let mut stmt = tx.prepare("UPDATE chats SET pin_order = ?2, pinned = 1 WHERE id = ?1")?;
        for (index, chat_id) in order.iter().enumerate() {
            stmt.execute(params![chat_id, index as i64])?;
        }
        drop(stmt);
        tx.commit()?;
        Ok(())
    }

    /// Replaces the cached folder definitions. Folders are few (Telegram caps
    /// them at 10 on most accounts), so a delete-and-insert is cheaper and less
    /// error-prone than diffing.
    pub fn replace_folders(&mut self, folders: &[FolderSummary]) -> StorageResult<()> {
        let tx = self.conn.transaction()?;
        tx.execute("DELETE FROM dialog_folders", [])?;
        {
            let mut stmt = tx.prepare(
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
        }
        tx.commit()?;
        Ok(())
    }

    /// Folder definitions in display order, with the unread total of each
    /// folder's non-archived chats.
    pub fn folders(&self) -> StorageResult<Vec<FolderSummary>> {
        let mut stmt = self.conn.prepare_cached(
            "SELECT f.id, f.title, f.emoticon, f.sort_order,
                    COALESCE((SELECT SUM(c.unread_count) FROM chats c
                              WHERE c.archived = 0
                                AND c.folder_ids LIKE '%,' || f.id || ',%'), 0)
             FROM dialog_folders f
             ORDER BY f.sort_order ASC, f.id ASC",
        )?;
        let rows = stmt.query_map([], |row| {
            let unread: i64 = row.get(4)?;
            Ok(FolderSummary {
                id: row.get(0)?,
                title: row.get(1)?,
                emoticon: row.get(2)?,
                sort_order: row.get(3)?,
                unread_count: unread.clamp(0, u32::MAX as i64) as u32,
            })
        })?;
        let mut result = Vec::new();
        for row in rows {
            result.push(row?);
        }
        Ok(result)
    }

    /// Stores the folder membership resolved during one sync pass.
    pub fn set_chat_folders(&mut self, chat_id: i64, folder_ids: &[i64]) -> StorageResult<bool> {
        Ok(self.conn.execute(
            "UPDATE chats SET folder_ids = ?2 WHERE id = ?1",
            params![chat_id, encode_folder_ids(folder_ids)],
        )? > 0)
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
                    unread_count, pinned, muted, archived, avatar_color, folder_ids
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

    /// Drops every cached message of a chat and resets its preview/counters.
    pub fn clear_chat_messages(&mut self, chat_id: i64) -> StorageResult<()> {
        let tx = self.conn.transaction()?;
        tx.execute("DELETE FROM messages WHERE chat_id = ?1", params![chat_id])?;
        tx.execute(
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
            tx.execute(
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
        Ok(self.conn.execute(
            "UPDATE messages SET status = ?3 WHERE chat_id = ?1 AND id = ?2",
            params![chat_id, message_id, status.as_str()],
        )? > 0)
    }

    pub fn delete_message(&mut self, chat_id: i64, message_id: i64) -> StorageResult<bool> {
        Ok(self.conn.execute(
            "DELETE FROM messages WHERE chat_id = ?1 AND id = ?2",
            params![chat_id, message_id],
        )? > 0)
    }

    /// Anti-recall: keeps the row (and its text) but flags it as removed on the
    /// server. Returns false when the message was never cached.
    pub fn mark_message_deleted(&mut self, chat_id: i64, message_id: i64) -> StorageResult<bool> {
        Ok(self.conn.execute(
            "UPDATE messages SET deleted = 1, media_id = NULL, media_kind = NULL,
                                 media_size = NULL, media_mime = NULL, media_width = NULL,
                                 media_height = NULL, media_duration = NULL, media_name = NULL
             WHERE chat_id = ?1 AND id = ?2",
            params![chat_id, message_id],
        )? > 0)
    }

    /// Applies an edited message: keeps the previous text in `message_edits` and
    /// rewrites the row's mutable fields. Missing rows are inserted so an edit
    /// received before the original message is not lost.
    pub fn apply_edit(&mut self, message: &Message) -> StorageResult<bool> {
        let previous: Option<String> = self
            .conn
            .query_row(
                "SELECT text FROM messages WHERE chat_id = ?1 AND id = ?2",
                params![message.chat_id, message.id],
                |row| row.get(0),
            )
            .optional()?;
        let text_changed = previous
            .as_deref()
            .map_or(message.edited, |text| text != message.text);
        let edited_at = message.sent_at;
        match previous {
            Some(ref text) if text == &message.text => {}
            Some(text) => {
                self.conn.execute(
                    "INSERT OR IGNORE INTO message_edits (chat_id, message_id, text, edited_at)
                     VALUES (?1, ?2, ?3, ?4)",
                    params![message.chat_id, message.id, text, edited_at],
                )?;
            }
            None => {
                return self.insert_message(message).map(|_| true);
            }
        }
        let media = message.media.as_ref();
        Ok(self.conn.execute(
            "UPDATE messages
             SET text = ?3, outgoing = ?4, status = ?5, reply_to = ?6,
                 media_id = ?7, media_kind = ?8, media_size = ?9, media_mime = ?10,
                 media_width = ?11, media_height = ?12, media_duration = ?13, media_name = ?14,
                 media_spoiler = ?22,
                 edited = CASE WHEN ?15 THEN 1 ELSE edited END, reactions = ?16,
                 markup = ?17, entities = ?18, reply_keyboard = ?19, forward_name = ?20, forward_id = ?21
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
                text_changed as i64,
                encode_reactions(&message.reactions),
                encode_markup(&message.markup),
                encode_entities(&message.entities),
                encode_reply_keyboard(message.reply_keyboard.as_deref()),
                message.forward_from_name,
                message.forward_from_id,
                media.map(|m| m.spoiler as i64).unwrap_or(0),
            ],
        )? > 0)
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
             ORDER BY edited_at ASC",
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
        let mut stmt = self.conn.prepare_cached(
            "SELECT id, chat_id, sender_id, sent_at, text, outgoing, status, reply_to,
                    media_id, media_kind, media_size, media_mime,
                    media_width, media_height, media_duration, media_name, media_spoiler,
                    deleted, edited, reactions, markup, entities, reply_keyboard,
                    forward_name, forward_id
             FROM messages
             WHERE chat_id = ?1 AND (?2 IS NULL OR id < ?2)
             ORDER BY id DESC
             LIMIT ?3",
        )?;
        let rows = stmt.query_map(params![chat_id, before_id, fetch], map_message)?;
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

    /// Recalled messages kept by anti-recall, newest first, with chat titles.
    pub fn deleted_messages(&self, limit: u16) -> StorageResult<Vec<(String, Message)>> {
        let limit = limit.clamp(1, 500) as i64;
        let mut stmt = self.conn.prepare_cached(
            "SELECT m.id, m.chat_id, m.sender_id, m.sent_at, m.text, m.outgoing,
                    m.status, m.reply_to, m.media_id, m.media_kind, m.media_size,
                    m.media_mime, m.media_width, m.media_height, m.media_duration,
                    m.media_name, m.media_spoiler, m.deleted, m.edited, m.reactions, m.markup, m.entities, m.reply_keyboard,
                    m.forward_name, m.forward_id, c.title
             FROM messages m
             JOIN chats c ON c.id = m.chat_id
             WHERE m.deleted = 1
             ORDER BY m.sent_at DESC, m.id DESC
             LIMIT ?1",
        )?;
        let rows = stmt.query_map(params![limit], |row| {
            let message = map_message(row)?;
            let chat_title: String = row.get(25)?;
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
                    m.forward_name, m.forward_id, c.title
             FROM messages m
             JOIN chats c ON c.id = m.chat_id
             WHERE m.text <> '' AND m.text LIKE ?1 ESCAPE '!'
             ORDER BY m.sent_at DESC, m.id DESC
             LIMIT ?2",
        )?;
        let rows = stmt.query_map(params![pattern, limit], |row| {
            let message = map_message(row)?;
            let chat_title: String = row.get(25)?;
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
            tx.execute(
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
        Ok(self.conn.execute(
            "DELETE FROM plugin_kv WHERE plugin_id = ?1 AND key = ?2",
            params![plugin_id, key],
        )? > 0)
    }

    /// Removes all data owned by an uninstalled plugin. Never touches settings
    /// or message tables.
    pub fn plugin_clear(&mut self, plugin_id: &str) -> StorageResult<usize> {
        Ok(self.conn.execute(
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
    let inserted = tx.execute(
        "INSERT OR IGNORE INTO messages
            (chat_id, id, sender_id, sent_at, text, outgoing, status, reply_to,
             media_id, media_kind, media_size, media_mime,
             media_width, media_height, media_duration, media_name, media_spoiler,
             deleted, edited, reactions, markup, entities, reply_keyboard,
             forward_name, forward_id)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17,
                 ?18, ?19, ?20, ?21, ?22, ?23, ?24, ?25)",
        params![
            message.chat_id,
            message.id,
            message.sender_id,
            message.sent_at,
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
            media.map(|m| m.spoiler as i64).unwrap_or(0),
            message.deleted as i64,
            message.edited as i64,
            encode_reactions(&message.reactions),
            encode_markup(&message.markup),
            encode_entities(&message.entities),
            encode_reply_keyboard(message.reply_keyboard.as_deref()),
            message.forward_from_name,
            message.forward_from_id,
        ],
    )? > 0;
    if inserted {
        // Preview/denormalisation moves only forward in time; inserting an old
        // history page must not rewrite the visible dialog row.
        tx.execute(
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
    }
    Ok(inserted)
}

fn map_chat(row: &Row<'_>) -> rusqlite::Result<Result<ChatSummary, StorageError>> {
    let kind: String = row.get(1)?;
    let Some(kind) = ChatKind::from_code(&kind) else {
        return Ok(Err(StorageError::InvalidData(format!(
            "unknown chat kind {kind:?}"
        ))));
    };
    let unread: i64 = row.get(6)?;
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
            })
        }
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
        }
    }

    #[test]
    fn opens_and_migrates() {
        let db = TempDb::path();
        let store = Store::open(&db.0).unwrap();
        assert_eq!(store.schema_version(), 11);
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
        });
        store.insert_message(&msg).unwrap();
        let page = store.load_messages(10, None, 10).unwrap();
        let stored = &page.messages[0];
        let media = stored.media.as_ref().unwrap();
        assert_eq!(media.id, "123");
        assert_eq!(media.size_bytes, 4096);
        assert_eq!(media.width, Some(1280));
        assert_eq!(media.height, Some(720));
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
                     ALTER TABLE messages DROP COLUMN deleted;
                     ALTER TABLE messages DROP COLUMN edited;
                     DROP TABLE IF EXISTS message_edits;
                     ALTER TABLE messages DROP COLUMN reactions;
                     ALTER TABLE messages DROP COLUMN markup;
                     ALTER TABLE messages DROP COLUMN entities;
                     ALTER TABLE messages DROP COLUMN reply_keyboard;
                     ALTER TABLE messages DROP COLUMN forward_name;
                     ALTER TABLE messages DROP COLUMN forward_id;
                     PRAGMA user_version = 1;",
                )
                .unwrap();
        }
        let store = Store::open(&db.0).unwrap();
        assert_eq!(store.schema_version(), 11);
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
            assert_eq!(version, 11);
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
            },
            MessageEntity {
                kind: EntityKind::TextUrl,
                offset: 5,
                length: 4,
                url: Some("https://example.com".into()),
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
}
