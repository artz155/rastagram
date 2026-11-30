//! SQLite storage for AyuRust.
//!
//! Design rules:
//! * the UI layer never sees SQL — it goes through the FFI facade;
//! * all writes happen on the caller's dedicated I/O thread; this crate does
//!   not spawn threads;
//! * dialogs are denormalised (`last_message_*`, `unread_count`) so the chat
//!   list is one indexed query, never a join over the message table;
//! * message bodies are paged with keyset pagination (`id < ?`), not OFFSET;
//! * schema changes are additive migrations guarded by `PRAGMA user_version`.

pub mod error;
mod migrations;
pub mod store;

pub use error::{StorageError, StorageResult};
pub use store::{DialogSyncRow, EditedRevision, MessageSearchHit, Store, StoreStats};
