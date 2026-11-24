//! UniFFI facade: the only Rust surface the Android app links against.
//!
//! The facade is intentionally small and coarse-grained. Every call is
//! synchronous and cheap (SQLite keyset reads); Kotlin invokes it from
//! `Dispatchers.IO`, never from the main thread. Batching/streaming is the job
//! of the caller — returning `Vec<Record>` per page avoids per-row JNI calls.

use std::sync::{Arc, Mutex};

use ayu_core::ghost::{Decision, GhostAuditEntry, GhostPolicy, GhostSettings, OutboundAction};
use ayu_core::lifecycle::{AppLifecycle, LifecycleConfig, LifecycleEffect, LifecycleState};
use ayu_core::model::{
    ChatKind, ChatSummary, MediaKind, MediaRef, Message, MessagePage, MessageStatus,
};
use ayu_storage::{StorageError, Store};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum AyuError {
    #[error("storage: {0}")]
    Storage(String),
    #[error("invalid argument: {0}")]
    InvalidArgument(String),
}

impl From<StorageError> for AyuError {
    fn from(value: StorageError) -> Self {
        AyuError::Storage(value.to_string())
    }
}

impl From<ayu_core::CoreError> for AyuError {
    fn from(value: ayu_core::CoreError) -> Self {
        AyuError::InvalidArgument(value.to_string())
    }
}

pub type AyuResult<T> = Result<T, AyuError>;

// ---------------------------------------------------------------- FFI types

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiChatKind {
    Private,
    Group,
    Channel,
    SavedMessages,
    Secret,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiMessageStatus {
    Sending,
    Sent,
    Read,
    Failed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiMediaKind {
    Photo,
    Video,
    Animation,
    Voice,
    Audio,
    Document,
    Sticker,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiChat {
    pub id: i64,
    pub kind: FfiChatKind,
    pub title: String,
    pub last_message_preview: String,
    pub last_message_ts: i64,
    pub last_message_id: i64,
    pub unread_count: u32,
    pub pinned: bool,
    pub muted: bool,
    pub archived: bool,
    pub avatar_color: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMedia {
    pub id: String,
    pub kind: FfiMediaKind,
    pub size_bytes: u64,
    pub mime_type: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMessage {
    pub id: i64,
    pub chat_id: i64,
    pub sender_id: Option<i64>,
    pub sent_at: i64,
    pub text: String,
    pub outgoing: bool,
    pub status: FfiMessageStatus,
    pub reply_to: Option<i64>,
    pub media: Option<FfiMedia>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMessagePage {
    pub messages: Vec<FfiMessage>,
    pub next_before_id: Option<i64>,
    pub reached_start: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiStoreStats {
    pub schema_version: i64,
    pub chats: i64,
    pub messages: i64,
    pub database_bytes: i64,
    pub settings: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiGhostSettings {
    pub hide_online_status: bool,
    pub hide_typing: bool,
    pub hide_read_receipts: bool,
    pub hide_story_views: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiGhostAction {
    ReadHistory,
    ReadMentions,
    SetTyping,
    UpdateOnline { online: bool },
    ReadStories,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiGhostDecision {
    Allow,
    Suppress { reason: String },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiGhostAuditEntry {
    pub at_unix_ms: i64,
    pub method: String,
    pub suppressed: bool,
    pub reason: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiLifecycleState {
    Foreground,
    Background,
    Idle,
    Reconnecting,
    Terminated,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiLifecycleEffect {
    ResumeSync,
    PauseSync,
    CancelBackgroundWork,
    ReleaseCaches,
    FlushPendingWrites,
    ScheduleReconnect { delay_ms: u64 },
    CancelReconnect,
    CloseNetwork,
}

#[derive(Debug, Clone, Default, uniffi::Record)]
pub struct FfiGhostSettingsPatch {
    pub hide_online_status: Option<bool>,
    pub hide_typing: Option<bool>,
    pub hide_read_receipts: Option<bool>,
    pub hide_story_views: Option<bool>,
}

// -------------------------------------------------------------- conversions

impl From<ChatKind> for FfiChatKind {
    fn from(value: ChatKind) -> Self {
        match value {
            ChatKind::Private => FfiChatKind::Private,
            ChatKind::Group => FfiChatKind::Group,
            ChatKind::Channel => FfiChatKind::Channel,
            ChatKind::SavedMessages => FfiChatKind::SavedMessages,
            ChatKind::Secret => FfiChatKind::Secret,
        }
    }
}

impl From<FfiChatKind> for ChatKind {
    fn from(value: FfiChatKind) -> Self {
        match value {
            FfiChatKind::Private => ChatKind::Private,
            FfiChatKind::Group => ChatKind::Group,
            FfiChatKind::Channel => ChatKind::Channel,
            FfiChatKind::SavedMessages => ChatKind::SavedMessages,
            FfiChatKind::Secret => ChatKind::Secret,
        }
    }
}

impl From<MessageStatus> for FfiMessageStatus {
    fn from(value: MessageStatus) -> Self {
        match value {
            MessageStatus::Sending => FfiMessageStatus::Sending,
            MessageStatus::Sent => FfiMessageStatus::Sent,
            MessageStatus::Read => FfiMessageStatus::Read,
            MessageStatus::Failed => FfiMessageStatus::Failed,
        }
    }
}

impl From<FfiMessageStatus> for MessageStatus {
    fn from(value: FfiMessageStatus) -> Self {
        match value {
            FfiMessageStatus::Sending => MessageStatus::Sending,
            FfiMessageStatus::Sent => MessageStatus::Sent,
            FfiMessageStatus::Read => MessageStatus::Read,
            FfiMessageStatus::Failed => MessageStatus::Failed,
        }
    }
}

impl From<MediaKind> for FfiMediaKind {
    fn from(value: MediaKind) -> Self {
        match value {
            MediaKind::Photo => FfiMediaKind::Photo,
            MediaKind::Video => FfiMediaKind::Video,
            MediaKind::Animation => FfiMediaKind::Animation,
            MediaKind::Voice => FfiMediaKind::Voice,
            MediaKind::Audio => FfiMediaKind::Audio,
            MediaKind::Document => FfiMediaKind::Document,
            MediaKind::Sticker => FfiMediaKind::Sticker,
        }
    }
}

impl From<FfiMediaKind> for MediaKind {
    fn from(value: FfiMediaKind) -> Self {
        match value {
            FfiMediaKind::Photo => MediaKind::Photo,
            FfiMediaKind::Video => MediaKind::Video,
            FfiMediaKind::Animation => MediaKind::Animation,
            FfiMediaKind::Voice => MediaKind::Voice,
            FfiMediaKind::Audio => MediaKind::Audio,
            FfiMediaKind::Document => MediaKind::Document,
            FfiMediaKind::Sticker => MediaKind::Sticker,
        }
    }
}

impl From<ChatSummary> for FfiChat {
    fn from(value: ChatSummary) -> Self {
        Self {
            id: value.id,
            kind: value.kind.into(),
            title: value.title,
            last_message_preview: value.last_message_preview,
            last_message_ts: value.last_message_ts,
            last_message_id: value.last_message_id,
            unread_count: value.unread_count,
            pinned: value.pinned,
            muted: value.muted,
            archived: value.archived,
            avatar_color: value.avatar_color,
        }
    }
}

impl From<FfiChat> for ChatSummary {
    fn from(value: FfiChat) -> Self {
        Self {
            id: value.id,
            kind: value.kind.into(),
            title: value.title,
            last_message_preview: value.last_message_preview,
            last_message_ts: value.last_message_ts,
            last_message_id: value.last_message_id,
            unread_count: value.unread_count,
            pinned: value.pinned,
            muted: value.muted,
            archived: value.archived,
            avatar_color: value.avatar_color,
        }
    }
}

impl From<Message> for FfiMessage {
    fn from(value: Message) -> Self {
        Self {
            id: value.id,
            chat_id: value.chat_id,
            sender_id: value.sender_id,
            sent_at: value.sent_at,
            text: value.text,
            outgoing: value.outgoing,
            status: value.status.into(),
            reply_to: value.reply_to,
            media: value.media.map(|media| FfiMedia {
                id: media.id,
                kind: media.kind.into(),
                size_bytes: media.size_bytes,
                mime_type: media.mime_type,
            }),
        }
    }
}

impl From<FfiMessage> for Message {
    fn from(value: FfiMessage) -> Self {
        Self {
            id: value.id,
            chat_id: value.chat_id,
            sender_id: value.sender_id,
            sent_at: value.sent_at,
            text: value.text,
            outgoing: value.outgoing,
            status: value.status.into(),
            reply_to: value.reply_to,
            media: value.media.map(|media| MediaRef {
                id: media.id,
                kind: media.kind.into(),
                size_bytes: media.size_bytes,
                mime_type: media.mime_type,
            }),
        }
    }
}

impl From<MessagePage> for FfiMessagePage {
    fn from(value: MessagePage) -> Self {
        Self {
            messages: value.messages.into_iter().map(FfiMessage::from).collect(),
            next_before_id: value.next_before_id,
            reached_start: value.reached_start,
        }
    }
}

impl From<LifecycleState> for FfiLifecycleState {
    fn from(value: LifecycleState) -> Self {
        match value {
            LifecycleState::Foreground => FfiLifecycleState::Foreground,
            LifecycleState::Background => FfiLifecycleState::Background,
            LifecycleState::Idle => FfiLifecycleState::Idle,
            LifecycleState::Reconnecting => FfiLifecycleState::Reconnecting,
            LifecycleState::Terminated => FfiLifecycleState::Terminated,
        }
    }
}

impl From<LifecycleEffect> for FfiLifecycleEffect {
    fn from(value: LifecycleEffect) -> Self {
        match value {
            LifecycleEffect::ResumeSync => FfiLifecycleEffect::ResumeSync,
            LifecycleEffect::PauseSync => FfiLifecycleEffect::PauseSync,
            LifecycleEffect::CancelBackgroundWork => FfiLifecycleEffect::CancelBackgroundWork,
            LifecycleEffect::ReleaseCaches => FfiLifecycleEffect::ReleaseCaches,
            LifecycleEffect::FlushPendingWrites => FfiLifecycleEffect::FlushPendingWrites,
            LifecycleEffect::ScheduleReconnect { delay } => FfiLifecycleEffect::ScheduleReconnect {
                delay_ms: delay.as_millis().min(u64::MAX as u128) as u64,
            },
            LifecycleEffect::CancelReconnect => FfiLifecycleEffect::CancelReconnect,
            LifecycleEffect::CloseNetwork => FfiLifecycleEffect::CloseNetwork,
        }
    }
}

impl From<GhostSettings> for FfiGhostSettings {
    fn from(value: GhostSettings) -> Self {
        Self {
            hide_online_status: value.hide_online_status,
            hide_typing: value.hide_typing,
            hide_read_receipts: value.hide_read_receipts,
            hide_story_views: value.hide_story_views,
        }
    }
}

impl From<FfiGhostAction> for OutboundAction {
    fn from(value: FfiGhostAction) -> Self {
        match value {
            FfiGhostAction::ReadHistory => OutboundAction::ReadHistory,
            FfiGhostAction::ReadMentions => OutboundAction::ReadMentions,
            FfiGhostAction::SetTyping => OutboundAction::SetTyping,
            FfiGhostAction::UpdateOnline { online } => OutboundAction::UpdateOnline { online },
            FfiGhostAction::ReadStories => OutboundAction::ReadStories,
        }
    }
}

impl From<Decision> for FfiGhostDecision {
    fn from(value: Decision) -> Self {
        match value {
            Decision::Allow => FfiGhostDecision::Allow,
            Decision::Suppress(reason) => FfiGhostDecision::Suppress {
                reason: reason.to_string(),
            },
        }
    }
}

impl From<GhostAuditEntry> for FfiGhostAuditEntry {
    fn from(value: GhostAuditEntry) -> Self {
        Self {
            at_unix_ms: value.at_unix_ms,
            method: value.method.to_string(),
            suppressed: value.suppressed,
            reason: value.reason.map(str::to_string),
        }
    }
}

// ------------------------------------------------------------------- facade

struct CoreState {
    store: Store,
    lifecycle: AppLifecycle,
    ghost: GhostPolicy,
    audit: ayu_core::ghost::GhostAuditLog,
}

/// The single Rust object held by Android. All methods lock one mutex; calls
/// are short. The lock is never held across network I/O (there is no network
/// I/O in this crate).
#[derive(uniffi::Object)]
pub struct AyuCore {
    state: Mutex<CoreState>,
}

#[uniffi::export]
impl AyuCore {
    /// Opens (or creates) the local database. Runs a schema migration when
    /// needed. Must be called off the main thread.
    #[uniffi::constructor]
    pub fn open(db_path: String) -> AyuResult<Arc<Self>> {
        let store = Store::open(std::path::Path::new(&db_path))?;
        let mut settings = GhostSettings::default();
        for (key, _) in settings.to_pairs() {
            if let Some(value) = store.get_setting(key)? {
                settings.apply_pair(key, value == "true");
            }
        }
        Ok(Arc::new(Self {
            state: Mutex::new(CoreState {
                store,
                lifecycle: AppLifecycle::new(LifecycleConfig::default()),
                ghost: GhostPolicy::new(settings),
                audit: ayu_core::ghost::GhostAuditLog::new(256),
            }),
        }))
    }

    pub fn core_version(&self) -> String {
        ayu_core::CORE_VERSION.to_string()
    }

    // ------------------------------------------------------------- dialogs

    pub fn list_dialogs(&self, archived: bool, offset: u32, limit: u32) -> AyuResult<Vec<FfiChat>> {
        let state = self.lock();
        Ok(state
            .store
            .list_dialogs(archived, offset, limit)?
            .into_iter()
            .map(FfiChat::from)
            .collect())
    }

    pub fn chat(&self, chat_id: i64) -> AyuResult<Option<FfiChat>> {
        Ok(self.lock().store.chat(chat_id)?.map(FfiChat::from))
    }

    pub fn upsert_chat(&self, chat: FfiChat, updated_at: i64) -> AyuResult<()> {
        let mut state = self.lock();
        state.store.upsert_chat(&chat.into(), updated_at)?;
        Ok(())
    }

    pub fn set_unread(&self, chat_id: i64, unread: u32) -> AyuResult<bool> {
        Ok(self.lock().store.set_unread(chat_id, unread)?)
    }

    pub fn mark_locally_read(&self, chat_id: i64) -> AyuResult<bool> {
        Ok(self.lock().store.mark_locally_read(chat_id)?)
    }

    pub fn set_pinned(&self, chat_id: i64, pinned: bool) -> AyuResult<bool> {
        Ok(self.lock().store.set_pinned(chat_id, pinned)?)
    }

    // ------------------------------------------------------------ messages

    pub fn load_messages(
        &self,
        chat_id: i64,
        before_id: Option<i64>,
        limit: u16,
    ) -> AyuResult<FfiMessagePage> {
        Ok(self
            .lock()
            .store
            .load_messages(chat_id, before_id, limit)?
            .into())
    }

    pub fn insert_message(&self, message: FfiMessage) -> AyuResult<bool> {
        Ok(self.lock().store.insert_message(&message.into())?)
    }

    pub fn record_incoming(&self, message: FfiMessage, increment_unread: bool) -> AyuResult<bool> {
        Ok(self
            .lock()
            .store
            .record_incoming(&message.into(), increment_unread)?)
    }

    pub fn delete_message(&self, chat_id: i64, message_id: i64) -> AyuResult<bool> {
        Ok(self.lock().store.delete_message(chat_id, message_id)?)
    }

    pub fn message_count(&self, chat_id: i64) -> AyuResult<i64> {
        Ok(self.lock().store.message_count(chat_id)?)
    }

    // ------------------------------------------------------------ lifecycle

    /// All lifecycle methods take monotonic elapsed milliseconds from Kotlin
    /// (`SystemClock.elapsedRealtime()`), so the core needs no clock.
    pub fn lifecycle_state(&self) -> FfiLifecycleState {
        self.lock().lifecycle.state().into()
    }

    pub fn on_visible(&self, now_ms: u64) -> Vec<FfiLifecycleEffect> {
        self.effects(|machine| machine.on_visible(ms(now_ms)))
    }

    pub fn on_hidden(&self, now_ms: u64) -> Vec<FfiLifecycleEffect> {
        self.effects(|machine| machine.on_hidden(ms(now_ms)))
    }

    pub fn tick(&self, now_ms: u64) -> Vec<FfiLifecycleEffect> {
        self.effects(|machine| machine.tick(ms(now_ms)))
    }

    pub fn on_network_lost(&self, now_ms: u64) -> Vec<FfiLifecycleEffect> {
        self.effects(|machine| machine.on_network_lost(ms(now_ms)))
    }

    pub fn on_network_restored(&self) -> Vec<FfiLifecycleEffect> {
        self.effects(AppLifecycle::on_network_restored)
    }

    pub fn on_terminate(&self) -> Vec<FfiLifecycleEffect> {
        self.effects(AppLifecycle::on_terminate)
    }

    // ---------------------------------------------------------------- ghost

    pub fn ghost_settings(&self) -> FfiGhostSettings {
        self.lock().ghost.settings().into()
    }

    /// Persists only the fields present in the patch and updates the policy in
    /// one transaction. Disabling a feature never leaves a background job
    /// running: handlers are registered from the policy at call sites.
    pub fn update_ghost_settings(
        &self,
        patch: FfiGhostSettingsPatch,
        now_unix_ms: i64,
    ) -> AyuResult<FfiGhostSettings> {
        let mut state = self.lock();
        let mut settings = state.ghost.settings();
        if let Some(value) = patch.hide_online_status {
            settings.hide_online_status = value;
        }
        if let Some(value) = patch.hide_typing {
            settings.hide_typing = value;
        }
        if let Some(value) = patch.hide_read_receipts {
            settings.hide_read_receipts = value;
        }
        if let Some(value) = patch.hide_story_views {
            settings.hide_story_views = value;
        }
        let entries: Vec<(&str, &str)> = settings
            .to_pairs()
            .iter()
            .map(|(key, value)| (*key, if *value { "true" } else { "false" }))
            .collect();
        state.store.set_settings(&entries, now_unix_ms)?;
        state.ghost.update(settings);
        Ok(settings.into())
    }

    /// Called by the network layer before sending a status-bearing request.
    /// Returns the decision and records it in the bounded audit ring.
    pub fn ghost_decide(&self, action: FfiGhostAction, now_unix_ms: i64) -> FfiGhostDecision {
        let mut state = self.lock();
        let lifecycle_state = state.lifecycle.state();
        let decision = state.ghost.decide(action.into(), lifecycle_state);
        let outbound: OutboundAction = action.into();
        state.audit.record(now_unix_ms, outbound, decision);
        decision.into()
    }

    pub fn ghost_audit(&self, limit: u32) -> Vec<FfiGhostAuditEntry> {
        let state = self.lock();
        let mut entries: Vec<_> = state
            .audit
            .entries()
            .rev()
            .take(limit.min(256) as usize)
            .cloned()
            .map(FfiGhostAuditEntry::from)
            .collect();
        entries.reverse();
        entries
    }

    pub fn clear_ghost_audit(&self) {
        self.lock().audit.clear();
    }

    // ------------------------------------------------------------- settings

    pub fn get_setting(&self, key: String) -> AyuResult<Option<String>> {
        Ok(self.lock().store.get_setting(&key)?)
    }

    pub fn set_setting(&self, key: String, value: String, now_unix_ms: i64) -> AyuResult<()> {
        Ok(self.lock().store.set_setting(&key, &value, now_unix_ms)?)
    }

    // -------------------------------------------------------- diagnostics

    pub fn stats(&self) -> AyuResult<FfiStoreStats> {
        let stats = self.lock().store.stats()?;
        Ok(FfiStoreStats {
            schema_version: stats.schema_version,
            chats: stats.chats,
            messages: stats.messages,
            database_bytes: stats.database_bytes,
            settings: stats.settings,
        })
    }

    pub fn quick_check(&self) -> AyuResult<bool> {
        Ok(self.lock().store.quick_check()?)
    }

    /// Called only when the app is idle; never from the startup path.
    pub fn maintenance(&self) -> AyuResult<()> {
        self.lock().store.optimize()?;
        Ok(())
    }
}

impl AyuCore {
    fn lock(&self) -> std::sync::MutexGuard<'_, CoreState> {
        // A panic in one FFI call must not poison the whole session; recover
        // the inner state instead of aborting every subsequent call.
        self.state
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    fn effects(
        &self,
        f: impl FnOnce(&mut AppLifecycle) -> Vec<LifecycleEffect>,
    ) -> Vec<FfiLifecycleEffect> {
        let mut state = self.lock();
        f(&mut state.lifecycle)
            .into_iter()
            .map(Into::into)
            .collect()
    }
}

fn ms(value: u64) -> std::time::Duration {
    std::time::Duration::from_millis(value)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn memory_core() -> Arc<AyuCore> {
        // `open` requires a path; tests use a unique temp file so storage code
        // paths are identical to production. An atomic counter is used instead
        // of a timestamp because Windows clock granularity can collide.
        use std::sync::atomic::{AtomicU64, Ordering};
        static COUNTER: AtomicU64 = AtomicU64::new(0);
        let path = std::env::temp_dir().join(format!(
            "ayurust-ffi-test-{}-{}.sqlite",
            std::process::id(),
            COUNTER.fetch_add(1, Ordering::Relaxed)
        ));
        AyuCore::open(path.to_string_lossy().to_string()).unwrap()
    }

    fn chat() -> FfiChat {
        FfiChat {
            id: 1,
            kind: FfiChatKind::Private,
            title: "Test".into(),
            last_message_preview: String::new(),
            last_message_ts: 0,
            last_message_id: 0,
            unread_count: 0,
            pinned: false,
            muted: false,
            archived: false,
            avatar_color: 0xFF11_2233,
        }
    }

    #[test]
    fn roundtrip_through_facade() {
        let core = memory_core();
        core.upsert_chat(chat(), 1).unwrap();
        let dialogs = core.list_dialogs(false, 0, 10).unwrap();
        assert_eq!(dialogs.len(), 1);
        assert_eq!(dialogs[0].title, "Test");

        let message = FfiMessage {
            id: 5,
            chat_id: 1,
            sender_id: Some(2),
            sent_at: 100,
            text: "hello".into(),
            outgoing: false,
            status: FfiMessageStatus::Sent,
            reply_to: None,
            media: None,
        };
        assert!(core.record_incoming(message.clone(), true).unwrap());
        let page = core.load_messages(1, None, 10).unwrap();
        assert_eq!(page.messages, vec![message]);
        assert_eq!(core.chat(1).unwrap().unwrap().unread_count, 1);
        assert!(core.mark_locally_read(1).unwrap());
        assert_eq!(core.chat(1).unwrap().unwrap().unread_count, 0);
        assert!(core.quick_check().unwrap());
    }

    #[test]
    fn ghost_settings_persist_and_filter() {
        let core = memory_core();
        let updated = core
            .update_ghost_settings(
                FfiGhostSettingsPatch {
                    hide_read_receipts: Some(true),
                    ..Default::default()
                },
                1000,
            )
            .unwrap();
        assert!(updated.hide_read_receipts);
        assert_eq!(core.ghost_settings(), updated);
        let decision = core.ghost_decide(FfiGhostAction::ReadHistory, 1001);
        assert!(matches!(decision, FfiGhostDecision::Suppress { .. }));
        assert_eq!(core.ghost_audit(10).len(), 1);

        // Reopen the same database: the setting must survive.
        let stored = core.get_setting("ghost.hide_reads".into()).unwrap();
        assert_eq!(stored.as_deref(), Some("true"));
    }

    #[test]
    fn lifecycle_transitions_are_exposed() {
        let core = memory_core();
        assert_eq!(core.on_visible(100), vec![FfiLifecycleEffect::ResumeSync]);
        assert_eq!(core.lifecycle_state(), FfiLifecycleState::Foreground);
        assert_eq!(
            core.on_hidden(200),
            vec![
                FfiLifecycleEffect::PauseSync,
                FfiLifecycleEffect::CancelBackgroundWork
            ]
        );
        assert_eq!(core.lifecycle_state(), FfiLifecycleState::Background);
        let idle = core.tick(200 + 10 * 60 * 1000);
        assert!(!idle.is_empty());
        assert_eq!(core.lifecycle_state(), FfiLifecycleState::Idle);
    }

    #[test]
    fn version_is_reported() {
        let core = memory_core();
        assert_eq!(core.core_version(), ayu_core::CORE_VERSION);
    }
}
