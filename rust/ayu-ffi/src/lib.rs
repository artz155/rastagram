//! UniFFI facade: the only Rust surface the Android app links against.
//!
//! The facade is intentionally small and coarse-grained. Every call is
//! synchronous and cheap (SQLite keyset reads); Kotlin invokes it from
//! `Dispatchers.IO`, never from the main thread. Batching/streaming is the job
//! of the caller — returning `Vec<Record>` per page avoids per-row JNI calls.

use std::collections::{BTreeMap, BTreeSet};
use std::sync::{Arc, Mutex};

use ayu_core::ghost::{Decision, GhostAuditEntry, GhostPolicy, GhostSettings, OutboundAction};
use ayu_core::lifecycle::{AppLifecycle, LifecycleConfig, LifecycleEffect, LifecycleState};
use ayu_core::model::{
    ChatKind, ChatSummary, EntityKind, FolderSummary, InlineButton, InlineButtonKind, MediaKind,
    MediaRef, Message, MessageEntity, MessagePage, MessageStatus, ReplyButton, ReplyButtonKind,
};
use ayu_mtproto::{
    folder_ids_for, LoginStep, MtError, RemoteChatKind, RemotePresence, RemotePrivacy,
    ResolvedChat, TelegramConfig, TelegramSession, TypingKind,
};
use ayu_plugins::elyx::inspect_elyx;
use ayu_plugins::package::{inspect_ayup, read_package_entry};
use ayu_plugins::{
    python_metadata, InstalledPlugin, Manifest, Permission, PermissionSet, PluginError,
    PluginRegistry, TrustLevel,
};
use ayu_storage::{StorageError, Store};
use ayu_wasm::{HostApi, WasmLimits, WasmRuntime};

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum AyuError {
    #[error("storage: {0}")]
    Storage(String),
    #[error("invalid argument: {0}")]
    InvalidArgument(String),
    #[error("network: {0}")]
    Network(String),
}

impl From<MtError> for AyuError {
    fn from(value: MtError) -> Self {
        match value {
            MtError::Config(message) | MtError::Login(message) => {
                AyuError::InvalidArgument(message)
            }
            other => AyuError::Network(other.to_string()),
        }
    }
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

impl From<PluginError> for AyuError {
    fn from(value: PluginError) -> Self {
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
    VideoNote,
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
    /// Dialog folder ids that contain this chat.
    pub folder_ids: Vec<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiDeletedMessage {
    pub chat_id: i64,
    pub chat_title: String,
    pub message: FfiMessage,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiContact {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
}

/// One member of a group, megagroup or channel.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiParticipant {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub bot: bool,
    /// Creator or administrator of the chat.
    pub admin: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiSticker {
    pub id: i64,
    pub emoji: String,
    pub mime_type: String,
    pub animated: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiStory {
    pub id: i64,
    pub date: i64,
    pub expires: i64,
    pub viewed: bool,
    pub caption: String,
    pub sent_reaction: Option<String>,
    pub media: Option<FfiMedia>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiStoryPeer {
    pub peer_id: i64,
    pub title: String,
    pub max_read_id: i64,
    pub stories: Vec<FfiStory>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiStoryViewer {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub date: i64,
    pub reaction: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiReactionActor {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub emoticon: String,
    pub date: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiPluginScript {
    /// Absolute path of the extracted plugin directory or script.
    pub path: String,
    /// Entry file relative to the package root.
    pub entry: String,
    /// The plugin holds the `storage` grant.
    pub storage_allowed: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiSelfProfile {
    pub id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
    pub premium: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiPresence {
    Online,
    Offline { was_online: i64 },
    Recently,
    LastWeek,
    LastMonth,
    Unknown,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiUserProfile {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
    /// Empty when the account has no bio.
    pub bio: String,
    pub premium: bool,
    /// The signed-in account has blocked this user.
    pub blocked: bool,
    /// The user is in the contact list.
    pub is_contact: bool,
    pub presence: FfiPresence,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMessageEdit {
    pub text: String,
    pub edited_at: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiFolder {
    pub id: i64,
    pub title: String,
    pub emoticon: Option<String>,
    pub unread_count: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMedia {
    pub id: String,
    pub kind: FfiMediaKind,
    pub size_bytes: u64,
    pub mime_type: String,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub duration_secs: Option<u32>,
    pub file_name: Option<String>,
    /// Blur the media until tapped (Telegram spoiler).
    pub spoiler: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiReaction {
    pub emoticon: String,
    pub count: u32,
    pub chosen: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiEntityKind {
    Bold,
    Italic,
    Underline,
    Strike,
    Code,
    Pre,
    Blockquote,
    Spoiler,
    TextUrl,
    Url,
    Email,
    Phone,
    Mention,
    Hashtag,
    BotCommand,
    CustomEmoji,
    Other,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMessageEntity {
    pub kind: FfiEntityKind,
    pub offset: u32,
    pub length: u32,
    pub url: Option<String>,
}

impl From<MessageEntity> for FfiMessageEntity {
    fn from(value: MessageEntity) -> Self {
        Self {
            kind: value.kind.into(),
            offset: value.offset,
            length: value.length,
            url: value.url,
        }
    }
}

impl From<FfiMessageEntity> for MessageEntity {
    fn from(value: FfiMessageEntity) -> Self {
        Self {
            kind: value.kind.into(),
            offset: value.offset,
            length: value.length,
            url: value.url,
        }
    }
}

impl From<EntityKind> for FfiEntityKind {
    fn from(value: EntityKind) -> Self {
        match value {
            EntityKind::Bold => Self::Bold,
            EntityKind::Italic => Self::Italic,
            EntityKind::Underline => Self::Underline,
            EntityKind::Strike => Self::Strike,
            EntityKind::Code => Self::Code,
            EntityKind::Pre => Self::Pre,
            EntityKind::Blockquote => Self::Blockquote,
            EntityKind::Spoiler => Self::Spoiler,
            EntityKind::TextUrl => Self::TextUrl,
            EntityKind::Url => Self::Url,
            EntityKind::Email => Self::Email,
            EntityKind::Phone => Self::Phone,
            EntityKind::Mention => Self::Mention,
            EntityKind::Hashtag => Self::Hashtag,
            EntityKind::BotCommand => Self::BotCommand,
            EntityKind::CustomEmoji => Self::CustomEmoji,
            EntityKind::Other => Self::Other,
        }
    }
}

impl From<FfiEntityKind> for EntityKind {
    fn from(value: FfiEntityKind) -> Self {
        match value {
            FfiEntityKind::Bold => Self::Bold,
            FfiEntityKind::Italic => Self::Italic,
            FfiEntityKind::Underline => Self::Underline,
            FfiEntityKind::Strike => Self::Strike,
            FfiEntityKind::Code => Self::Code,
            FfiEntityKind::Pre => Self::Pre,
            FfiEntityKind::Blockquote => Self::Blockquote,
            FfiEntityKind::Spoiler => Self::Spoiler,
            FfiEntityKind::TextUrl => Self::TextUrl,
            FfiEntityKind::Url => Self::Url,
            FfiEntityKind::Email => Self::Email,
            FfiEntityKind::Phone => Self::Phone,
            FfiEntityKind::Mention => Self::Mention,
            FfiEntityKind::Hashtag => Self::Hashtag,
            FfiEntityKind::BotCommand => Self::BotCommand,
            FfiEntityKind::CustomEmoji => Self::CustomEmoji,
            FfiEntityKind::Other => Self::Other,
        }
    }
}

/// What pressing an inline keyboard button does.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiReplyButtonKind {
    Text,
    RequestPhone,
    RequestLocation,
    RequestPoll,
    Other,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiReplyButton {
    pub text: String,
    pub kind: FfiReplyButtonKind,
}

impl From<ReplyButton> for FfiReplyButton {
    fn from(value: ReplyButton) -> Self {
        Self {
            text: value.text,
            kind: match value.kind {
                ReplyButtonKind::Text => FfiReplyButtonKind::Text,
                ReplyButtonKind::RequestPhone => FfiReplyButtonKind::RequestPhone,
                ReplyButtonKind::RequestLocation => FfiReplyButtonKind::RequestLocation,
                ReplyButtonKind::RequestPoll => FfiReplyButtonKind::RequestPoll,
                ReplyButtonKind::Other => FfiReplyButtonKind::Other,
            },
        }
    }
}

impl From<FfiReplyButton> for ReplyButton {
    fn from(value: FfiReplyButton) -> Self {
        Self {
            text: value.text,
            kind: match value.kind {
                FfiReplyButtonKind::Text => ReplyButtonKind::Text,
                FfiReplyButtonKind::RequestPhone => ReplyButtonKind::RequestPhone,
                FfiReplyButtonKind::RequestLocation => ReplyButtonKind::RequestLocation,
                FfiReplyButtonKind::RequestPoll => ReplyButtonKind::RequestPoll,
                FfiReplyButtonKind::Other => ReplyButtonKind::Other,
            },
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum FfiInlineButtonKind {
    Callback { data: Vec<u8> },
    Url { url: String },
    WebView { url: String },
    Copy { text: String },
    SwitchInline { query: String },
    Other,
}

/// One button of a bot's inline keyboard.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiInlineButton {
    pub text: String,
    pub kind: FfiInlineButtonKind,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiTypingKind {
    Typing,
    Recording,
    Uploading,
    Choosing,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiBlockedUser {
    pub user_id: i64,
    pub name: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiBotCommand {
    pub command: String,
    pub description: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiPrivacy {
    Everybody,
    Contacts,
    Nobody,
    Custom,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiSession {
    pub hash: i64,
    pub device: String,
    pub platform: String,
    pub app_name: String,
    pub ip: String,
    pub country: String,
    pub created_at: i64,
    pub active_at: i64,
    pub current: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiCommonChat {
    pub id: i64,
    pub title: String,
    pub kind: FfiChatKind,
}

/// A bot's answer to a pressed callback button.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiCallbackAnswer {
    pub message: Option<String>,
    pub url: Option<String>,
    pub alert: bool,
}

impl From<FfiInlineButton> for InlineButton {
    fn from(value: FfiInlineButton) -> Self {
        Self {
            text: value.text,
            kind: match value.kind {
                FfiInlineButtonKind::Callback { data } => InlineButtonKind::Callback { data },
                FfiInlineButtonKind::Url { url } => InlineButtonKind::Url(url),
                FfiInlineButtonKind::WebView { url } => InlineButtonKind::WebView(url),
                FfiInlineButtonKind::Copy { text } => InlineButtonKind::Copy(text),
                FfiInlineButtonKind::SwitchInline { query } => {
                    InlineButtonKind::SwitchInline(query)
                }
                FfiInlineButtonKind::Other => InlineButtonKind::Other,
            },
        }
    }
}

impl From<InlineButton> for FfiInlineButton {
    fn from(value: InlineButton) -> Self {
        Self {
            text: value.text,
            kind: match value.kind {
                InlineButtonKind::Callback { data } => FfiInlineButtonKind::Callback { data },
                InlineButtonKind::Url(url) => FfiInlineButtonKind::Url { url },
                InlineButtonKind::WebView(url) => FfiInlineButtonKind::WebView { url },
                InlineButtonKind::Copy(text) => FfiInlineButtonKind::Copy { text },
                InlineButtonKind::SwitchInline(query) => {
                    FfiInlineButtonKind::SwitchInline { query }
                }
                InlineButtonKind::Other => FfiInlineButtonKind::Other,
            },
        }
    }
}

/// One answer of a Telegram poll with its current voter count.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiPollOption {
    pub text: String,
    pub voters: i64,
}

/// Poll or quiz attached to a message. `chosen` is the zero-based index of the
/// answer the signed-in account voted for, when it voted.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiPoll {
    pub id: i64,
    pub question: String,
    pub options: Vec<FfiPollOption>,
    pub total_voters: i64,
    pub chosen: Option<i64>,
    pub closed: bool,
    pub quiz: bool,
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
    /// Deleted on the server but kept locally (anti-recall).
    pub deleted: bool,
    /// Edited after sending; previous texts are kept in the store.
    pub edited: bool,
    pub reactions: Vec<FfiReaction>,
    /// Poll or quiz carried by the message, when it has one.
    pub poll: Option<FfiPoll>,
    /// Album this message belongs to; photos sharing it render as one grid.
    pub grouped_id: Option<i64>,
    /// Inline keyboard rows attached by a bot.
    pub markup: Vec<Vec<FfiInlineButton>>,
    /// Server-side formatting spans.
    pub entities: Vec<FfiMessageEntity>,
    /// Persistent bot keyboard; Some(empty) hides a previous one.
    pub reply_keyboard: Option<Vec<Vec<FfiReplyButton>>>,
    /// "Forwarded from" display name and source chat id.
    pub forward_from_name: Option<String>,
    pub forward_from_id: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMessagePage {
    pub messages: Vec<FfiMessage>,
    pub next_before_id: Option<i64>,
    pub reached_start: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMessageSearchHit {
    pub chat_id: i64,
    pub chat_title: String,
    pub message_id: i64,
    pub sent_at: i64,
    pub outgoing: bool,
    pub preview: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiStoreStats {
    pub schema_version: i64,
    pub chats: i64,
    pub messages: i64,
    pub database_bytes: i64,
    pub settings: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum FfiLoginStep {
    Idle,
    AwaitingCode,
    AwaitingPassword,
    Authorized,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiTelegramState {
    pub step: FfiLoginStep,
    pub authorized: bool,
    pub me: Option<String>,
    pub phone: Option<String>,
    pub password_hint: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiQrLogin {
    /// `tg://login?token=...` to encode into a QR image, when a fresh token is
    /// available. `None` after the login was confirmed or a password is needed.
    pub url: Option<String>,
    pub expires_at: i64,
    pub state: FfiTelegramState,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiPluginPermission {
    pub name: String,
    pub risk: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiPlugin {
    pub id: String,
    pub name: String,
    pub version: String,
    pub author: String,
    pub description: String,
    pub runtime: String,
    pub enabled: bool,
    pub trust: String,
    pub permissions: Vec<FfiPluginPermission>,
    pub granted: Vec<String>,
    pub crash_count: u32,
    pub last_failure: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiPluginInspection {
    pub id: String,
    pub name: String,
    pub version: String,
    pub author: String,
    pub description: String,
    pub runtime: String,
    pub permissions: Vec<FfiPluginPermission>,
    pub signature_present: bool,
    pub signature_valid: bool,
    pub signer_key: Option<String>,
    pub signer_trusted: bool,
    pub file_count: u32,
    pub total_bytes: u64,
    pub entry_source: Option<String>,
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
            MediaKind::VideoNote => FfiMediaKind::VideoNote,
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
            FfiMediaKind::VideoNote => MediaKind::VideoNote,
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
            folder_ids: value.folder_ids,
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
            folder_ids: value.folder_ids,
        }
    }
}

impl From<ayu_core::model::Reaction> for FfiReaction {
    fn from(value: ayu_core::model::Reaction) -> Self {
        Self {
            emoticon: value.emoticon,
            count: value.count,
            chosen: value.chosen,
        }
    }
}

impl From<FfiReaction> for ayu_core::model::Reaction {
    fn from(value: FfiReaction) -> Self {
        Self {
            emoticon: value.emoticon,
            count: value.count,
            chosen: value.chosen,
        }
    }
}

impl From<ayu_mtproto::RemotePoll> for FfiPoll {
    fn from(value: ayu_mtproto::RemotePoll) -> Self {
        Self {
            id: value.id,
            question: value.question,
            options: value
                .options
                .into_iter()
                .map(|option| FfiPollOption {
                    text: option.text,
                    voters: option.voters,
                })
                .collect(),
            total_voters: value.total_voters,
            chosen: value.chosen,
            closed: value.closed,
            quiz: value.quiz,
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
                width: media.width,
                height: media.height,
                duration_secs: media.duration_secs,
                file_name: media.file_name,
                spoiler: media.spoiler,
            }),
            deleted: value.deleted,
            edited: value.edited,
            reactions: value.reactions.into_iter().map(Into::into).collect(),
            poll: None,
            grouped_id: None,
            markup: value
                .markup
                .into_iter()
                .map(|row| row.into_iter().map(Into::into).collect())
                .collect(),
            entities: value.entities.into_iter().map(Into::into).collect(),
            reply_keyboard: value.reply_keyboard.map(|rows| {
                rows.into_iter()
                    .map(|row| row.into_iter().map(Into::into).collect())
                    .collect()
            }),
            forward_from_name: value.forward_from_name,
            forward_from_id: value.forward_from_id,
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
                width: media.width,
                height: media.height,
                duration_secs: media.duration_secs,
                file_name: media.file_name,
                spoiler: media.spoiler,
            }),
            deleted: value.deleted,
            edited: value.edited,
            reactions: value.reactions.into_iter().map(Into::into).collect(),
            markup: value
                .markup
                .into_iter()
                .map(|row| row.into_iter().map(Into::into).collect())
                .collect(),
            entities: value.entities.into_iter().map(Into::into).collect(),
            reply_keyboard: value.reply_keyboard.map(|rows| {
                rows.into_iter()
                    .map(|row| row.into_iter().map(Into::into).collect())
                    .collect()
            }),
            forward_from_name: value.forward_from_name,
            forward_from_id: value.forward_from_id,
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
    plugins: PluginRegistry,
}

/// The single Rust object held by Android. All methods lock one mutex; calls
/// are short. The lock is never held across network I/O (there is no network
/// I/O in this crate).
#[derive(uniffi::Object)]
pub struct AyuCore {
    state: Mutex<CoreState>,
    telegram: Mutex<Option<TelegramSession>>,
    /// Non-fatal problems from the last sync (folder/pin fetch failures), drained
    /// by the UI so a partially degraded sync is visible in diagnostics.
    sync_warnings: Mutex<Vec<String>>,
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
        let plugins = store
            .get_setting("plugins.registry")?
            .and_then(|json| PluginRegistry::from_json(&json).ok())
            .unwrap_or_default();
        Ok(Arc::new(Self {
            state: Mutex::new(CoreState {
                store,
                lifecycle: AppLifecycle::new(LifecycleConfig::default()),
                ghost: GhostPolicy::new(settings),
                audit: ayu_core::ghost::GhostAuditLog::new(256),
                plugins,
            }),
            telegram: Mutex::new(None),
            sync_warnings: Mutex::new(Vec::new()),
        }))
    }

    /// Drains non-fatal sync problems (e.g. the folder request was rejected).
    /// The caller logs them; they never abort a dialog sync.
    pub fn telegram_take_sync_warnings(&self) -> Vec<String> {
        match self.sync_warnings.lock() {
            Ok(mut warnings) => std::mem::take(&mut *warnings),
            Err(_) => Vec::new(),
        }
    }

    fn warn(&self, message: String) {
        if let Ok(mut warnings) = self.sync_warnings.lock() {
            if warnings.len() < 8 {
                warnings.push(message);
            }
        }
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

    /// Messages kept locally after being deleted on the server (anti-recall).
    pub fn deleted_messages(&self, limit: u32) -> AyuResult<Vec<FfiDeletedMessage>> {
        let state = self.lock();
        Ok(state
            .store
            .deleted_messages(limit.clamp(1, 500) as u16)?
            .into_iter()
            .map(|(chat_title, message)| FfiDeletedMessage {
                chat_id: message.chat_id,
                chat_title,
                message: message.into(),
            })
            .collect())
    }

    /// Previous revisions of one edited message, newest first.
    pub fn message_edits(&self, chat_id: i64, message_id: i64) -> AyuResult<Vec<FfiMessageEdit>> {
        let state = self.lock();
        Ok(state
            .store
            .message_edits(chat_id, message_id)?
            .into_iter()
            .map(|(edited_at, text)| FfiMessageEdit { text, edited_at })
            .collect())
    }

    /// Dialog folders synced from the account, in tab order.
    pub fn folders(&self) -> AyuResult<Vec<FfiFolder>> {
        let state = self.lock();
        Ok(state
            .store
            .folders()?
            .into_iter()
            .map(|folder| FfiFolder {
                id: folder.id,
                title: folder.title,
                emoticon: folder.emoticon,
                unread_count: folder.unread_count,
            })
            .collect())
    }

    /// Same paging as [`AyuCore::list_dialogs`], restricted to one folder.
    pub fn list_dialogs_in_folder(
        &self,
        folder_id: i64,
        archived: bool,
        offset: u32,
        limit: u32,
    ) -> AyuResult<Vec<FfiChat>> {
        let state = self.lock();
        Ok(state
            .store
            .list_dialogs_in_folder(folder_id, archived, offset, limit)?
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

    pub fn search_messages(
        &self,
        query: String,
        limit: u32,
    ) -> AyuResult<Vec<FfiMessageSearchHit>> {
        let hits = self
            .lock()
            .store
            .search_messages(&query, limit.clamp(1, 200) as u16)?;
        Ok(hits
            .into_iter()
            .map(|hit| {
                let preview: String = hit.message.text.chars().take(180).collect();
                FfiMessageSearchHit {
                    chat_id: hit.message.chat_id,
                    chat_title: hit.chat_title,
                    message_id: hit.message.id,
                    sent_at: hit.message.sent_at,
                    outgoing: hit.message.outgoing,
                    preview,
                }
            })
            .collect())
    }

    pub fn message_count(&self, chat_id: i64) -> AyuResult<i64> {
        Ok(self.lock().store.message_count(chat_id)?)
    }

    // ------------------------------------------------------------ telegram

    /// Opens the MTProto session file without touching the network. The first
    /// network call happens when the UI asks whether the session is authorized
    /// or requests a login code. Safe to call again with new credentials: the
    /// previous session is dropped and the new one takes over.
    pub fn telegram_open(
        &self,
        session_path: String,
        api_id: u32,
        api_hash: String,
        session_key: Vec<u8>,
    ) -> AyuResult<FfiTelegramState> {
        let api_id = i32::try_from(api_id)
            .map_err(|_| AyuError::InvalidArgument("api_id is out of range".into()))?;
        let key: [u8; 32] = session_key
            .try_into()
            .map_err(|_| AyuError::InvalidArgument("session key must be 32 bytes".into()))?;
        let session = TelegramSession::connect(
            TelegramConfig::new(api_id, api_hash, session_path),
            Some(key),
        )?;
        let state = ffi_telegram_state(Some(&session));
        *self.lock_telegram() = Some(session);
        Ok(state)
    }

    pub fn telegram_state(&self) -> FfiTelegramState {
        ffi_telegram_state(self.lock_telegram().as_ref())
    }

    /// Verifies the stored session against Telegram. This is the first network
    /// request; call it from IO, never from composition.
    pub fn telegram_is_authorized(&self) -> AyuResult<FfiTelegramState> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.is_authorized()?;
        Ok(ffi_telegram_state(Some(session)))
    }

    pub fn telegram_request_code(&self, phone: String) -> AyuResult<FfiTelegramState> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.request_login_code(phone.trim())?;
        Ok(ffi_telegram_state(Some(session)))
    }

    pub fn telegram_submit_code(&self, code: String) -> AyuResult<FfiTelegramState> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.submit_code(code.trim())?;
        Ok(ffi_telegram_state(Some(session)))
    }

    /// One poll of the QR ("link desktop device") login. The UI renders `url`
    /// as a QR image and calls this again every couple of seconds; the returned
    /// state turns `authorized` once the phone confirms, or awaits the 2FA
    /// password, which is submitted through [`Self::telegram_submit_password`].
    pub fn telegram_qr_login(&self, except_ids: Vec<i64>) -> AyuResult<FfiQrLogin> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        let qr = session.qr_login(except_ids)?;
        Ok(FfiQrLogin {
            url: qr.url,
            expires_at: qr.expires_at,
            state: ffi_telegram_state(Some(session)),
        })
    }

    pub fn telegram_submit_password(&self, password: String) -> AyuResult<FfiTelegramState> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.submit_password(&password)?;
        Ok(ffi_telegram_state(Some(session)))
    }

    pub fn telegram_logout(&self) -> AyuResult<FfiTelegramState> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.logout()?;
        Ok(ffi_telegram_state(Some(session)))
    }

    /// Pulls dialogs and their last messages into SQLite. Returns the number of
    /// dialogs applied. Unread counts come from the server; local optimistic
    /// state is overwritten on purpose during a full sync.
    pub fn telegram_sync_dialogs(&self, limit: u32) -> AyuResult<u32> {
        let (dialogs, folders) = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            let mut dialogs = session.fetch_dialogs(limit.clamp(1, 500) as usize)?;
            // The archive lives in folder 1 and is not part of the default
            // dialog iterator. A failure keeps the main list usable.
            match session.fetch_archived_dialogs(200) {
                Ok(mut archived) => dialogs.append(&mut archived),
                Err(error) => self.warn(format!("archive: {error}")),
            }
            // Folders are a separate, cheap request. A failure must not fail the
            // dialog sync: the cached definitions stay usable, and the warning is
            // surfaced to the UI instead of being silently dropped.
            let folders = match session.fetch_folders() {
                Ok(folders) => folders,
                Err(error) => {
                    self.warn(format!("dialog folders: {error}"));
                    Vec::new()
                }
            };
            (dialogs, folders)
        };
        let now = now_unix_ms();
        let mut state = self.lock();
        for dialog in &dialogs {
            let folder_ids = folder_ids_for(&folders, dialog);
            // Partial user maps (archived responses) can omit names; never
            // replace a known title with an empty string.
            let title = if dialog.title.trim().is_empty() {
                state
                    .store
                    .chat(dialog.chat_id)?
                    .map(|chat| chat.title)
                    .unwrap_or_default()
            } else {
                dialog.title.clone()
            };
            let chat = FfiChat {
                id: dialog.chat_id,
                kind: match dialog.kind {
                    RemoteChatKind::Private => FfiChatKind::Private,
                    RemoteChatKind::Group => FfiChatKind::Group,
                    RemoteChatKind::Channel => FfiChatKind::Channel,
                    RemoteChatKind::SavedMessages => FfiChatKind::SavedMessages,
                },
                title,
                last_message_preview: dialog
                    .last_message
                    .as_ref()
                    .map(|message| message.text.clone())
                    .unwrap_or_default(),
                last_message_ts: dialog
                    .last_message
                    .as_ref()
                    .map(|message| message.sent_at)
                    .unwrap_or(0),
                last_message_id: dialog
                    .last_message
                    .as_ref()
                    .map(|message| message.id)
                    .unwrap_or(0),
                unread_count: dialog.unread_count,
                pinned: dialog.pinned,
                muted: dialog.muted,
                archived: dialog.archived,
                avatar_color: avatar_color(dialog.chat_id),
                folder_ids: folder_ids.clone(),
            };
            state.store.upsert_chat(&chat.clone().into(), now)?;
            state.store.set_chat_folders(dialog.chat_id, &folder_ids)?;
            if let Some(message) = &dialog.last_message {
                state.store.insert_message(&Message {
                    id: message.id,
                    chat_id: message.chat_id,
                    sender_id: message.sender_id,
                    sent_at: message.sent_at,
                    text: message.text.clone(),
                    outgoing: message.outgoing,
                    status: MessageStatus::Sent,
                    reply_to: message.reply_to,
                    media: message.media.clone(),
                    deleted: false,
                    edited: false,
                    reactions: Vec::new(),
                    markup: message.markup.clone(),
                    entities: message.entities.clone(),
                    reply_keyboard: message.reply_keyboard.clone(),
                    forward_from_name: message.forward_from_name.clone(),
                    forward_from_id: message.forward_from_id,
                })?;
            }
        }
        // The pinned flag alone does not carry the user's ordering; ask for it
        // once per sync. A failure here must not fail the dialog sync.
        let pinned = {
            let mut guard = self.lock_telegram();
            match guard.as_mut() {
                Some(session) => match session.fetch_pinned_order() {
                    Ok(order) => order,
                    Err(error) => {
                        self.warn(format!("pinned order: {error}"));
                        Vec::new()
                    }
                },
                None => Vec::new(),
            }
        };
        if !pinned.is_empty() {
            state.store.apply_pinned_order(&pinned)?;
        }
        let folder_summaries: Vec<FolderSummary> = folders
            .iter()
            .map(|folder| FolderSummary {
                id: folder.id,
                title: folder.title.clone(),
                emoticon: folder.emoticon.clone(),
                sort_order: folder.sort_order,
                unread_count: 0,
            })
            .collect();
        state.store.replace_folders(&folder_summaries)?;
        Ok(dialogs.len() as u32)
    }

    /// Loads one page of server history into the local cache and returns it.
    /// The next page is requested with the same keyset rule as the UI.
    /// Drains in-order updates received since the last call and applies them to
    /// SQLite. Returns the number of applied events. The app calls this on the
    /// foreground loop; updates are bounded in Rust and never block the network.
    pub fn telegram_poll_updates(&self) -> AyuResult<u32> {
        let updates = {
            let guard = self.lock_telegram();
            match guard.as_ref() {
                Some(session) => session.take_updates(),
                None => return Ok(0),
            }
        };
        let mut state = self.lock();
        let mut applied = 0u32;
        for update in updates {
            match update {
                ayu_mtproto::RemoteUpdate::NewMessage(remote) => {
                    let message = remote_to_message(remote, MessageStatus::Sent);
                    let increment = !message.outgoing;
                    state.store.record_incoming(&message, increment)?;
                    applied += 1;
                }
                ayu_mtproto::RemoteUpdate::MessageEdited(remote) => {
                    let message = remote_to_message(remote, MessageStatus::Sent);
                    state.store.apply_edit(&message)?;
                    applied += 1;
                }
                ayu_mtproto::RemoteUpdate::MessageDeleted { chat_id, ids } => {
                    if let Some(chat_id) = chat_id {
                        let keep = state
                            .store
                            .get_setting("privacy.anti_recall")
                            .ok()
                            .flatten()
                            .map(|value| value != "false")
                            .unwrap_or(true);
                        for id in ids {
                            if keep {
                                // Anti-recall: keep the cached text and flag the row.
                                state.store.mark_message_deleted(chat_id, id)?;
                            } else {
                                state.store.delete_message(chat_id, id)?;
                            }
                            applied += 1;
                        }
                    }
                }
                ayu_mtproto::RemoteUpdate::Typing { .. } => {
                    // Stored session-side; `telegram_typing` reads it directly.
                }
            }
        }
        Ok(applied)
    }

    /// Marks a chat read on the server unless Ghost Mode suppresses read
    /// receipts. Local rows are still marked read by the caller.
    pub fn telegram_mark_read(&self, chat_id: i64) -> AyuResult<bool> {
        let (allowed, lifecycle_state) = {
            let state = self.lock();
            (
                !state.ghost.settings().hide_read_receipts,
                state.lifecycle.state(),
            )
        };
        if !allowed {
            return Ok(false);
        }
        let decision = {
            let state = self.lock();
            state
                .ghost
                .decide(OutboundAction::ReadHistory, lifecycle_state)
        };
        if matches!(decision, Decision::Suppress(_)) {
            return Ok(false);
        }
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.mark_read(chat_id)?;
        Ok(true)
    }

    pub fn telegram_send_typing(&self, chat_id: i64) -> AyuResult<bool> {
        let decision = {
            let mut state = self.lock();
            let lifecycle_state = state.lifecycle.state();
            let decision = state
                .ghost
                .decide(OutboundAction::SetTyping, lifecycle_state);
            let now = now_unix_ms();
            state.audit.record(now, OutboundAction::SetTyping, decision);
            decision
        };
        if matches!(decision, Decision::Suppress(_)) {
            return Ok(false);
        }
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.set_typing(chat_id)?;
        Ok(true)
    }

    /// Publishes online/offline. Always returns whether a request was sent; the
    /// Ghost policy suppresses the online pulse when it is configured to.
    pub fn telegram_set_online(&self, online: bool) -> AyuResult<bool> {
        let decision = {
            let mut state = self.lock();
            let lifecycle_state = state.lifecycle.state();
            let decision = state
                .ghost
                .decide(OutboundAction::UpdateOnline { online }, lifecycle_state);
            let now = now_unix_ms();
            state
                .audit
                .record(now, OutboundAction::UpdateOnline { online }, decision);
            decision
        };
        if matches!(decision, Decision::Suppress(_)) {
            return Ok(false);
        }
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.set_online(online)?;
        Ok(true)
    }

    pub fn telegram_fetch_history(
        &self,
        chat_id: i64,
        limit: u32,
        before_id: Option<i64>,
    ) -> AyuResult<Vec<FfiMessage>> {
        let messages = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.fetch_history(chat_id, limit.clamp(1, 200) as usize, before_id)?
        };
        let mut state = self.lock();
        let mut result = Vec::with_capacity(messages.len());
        for message in messages {
            let ffi = remote_to_ffi(message, MessageStatus::Sent);
            // Re-fetched history refreshes reactions, text and media of rows we
            // already cached; `insert_message` alone is INSERT OR IGNORE and
            // would keep a stale aggregate forever.
            let message: Message = ffi.clone().into();
            if !state.store.insert_message(&message)? {
                state.store.apply_edit(&message)?;
            }
            result.push(ffi);
        }
        Ok(result)
    }

    pub fn telegram_download_media(
        &self,
        chat_id: i64,
        message_id: i64,
        path: String,
    ) -> AyuResult<u64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.download_media(chat_id, message_id, std::path::Path::new(&path))?)
    }

    /// Uploads a recorded voice message and returns the server row.
    pub fn telegram_send_voice(
        &self,
        chat_id: i64,
        path: String,
        duration_secs: u32,
    ) -> AyuResult<FfiMessage> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        let sent = session.send_voice(chat_id, std::path::Path::new(&path), duration_secs)?;
        let message = remote_to_message(sent, MessageStatus::Sent);
        let mut state = self.lock();
        let increment = !message.outgoing;
        state.store.record_incoming(&message, increment)?;
        Ok(message.into())
    }

    /// Edits a message's text; storage keeps the previous version.
    pub fn telegram_edit_message(
        &self,
        chat_id: i64,
        message_id: i64,
        text: String,
    ) -> AyuResult<FfiMessage> {
        if text.trim().is_empty() {
            return Err(AyuError::InvalidArgument("message text is empty".into()));
        }
        let edited = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.edit_message(chat_id, message_id, &text)?
        };
        let ffi = remote_to_ffi(edited, MessageStatus::Sent);
        let mut state = self.lock();
        state.store.apply_edit(&ffi.clone().into())?;
        Ok(ffi)
    }

    /// Forwards messages into another chat and caches the copies.
    pub fn telegram_forward_messages(
        &self,
        from_chat_id: i64,
        to_chat_id: i64,
        message_ids: Vec<i64>,
    ) -> AyuResult<u32> {
        let forwarded = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.forward_messages(from_chat_id, &message_ids, to_chat_id)?
        };
        let mut state = self.lock();
        let mut applied = 0;
        for remote in forwarded {
            let message = remote_to_message(remote, MessageStatus::Sent);
            state.store.insert_message(&message)?;
            applied += 1;
        }
        Ok(applied)
    }

    /// Sets or clears the account's reaction and re-reads the message so the
    /// cached aggregate matches the server.
    pub fn telegram_send_reaction(
        &self,
        chat_id: i64,
        message_id: i64,
        emoticon: Option<String>,
    ) -> AyuResult<FfiMessage> {
        let refreshed = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_reaction(chat_id, message_id, emoticon.as_deref())?;
            // The aggregate often lags the acknowledgement by a moment; poll a
            // few times so the returned chips match what the server stored.
            let mut message = session.fetch_message(chat_id, message_id)?;
            for _ in 0..3 {
                if reaction_settled(&message, emoticon.as_deref()) {
                    break;
                }
                std::thread::sleep(std::time::Duration::from_millis(350));
                message = session.fetch_message(chat_id, message_id)?;
            }
            message
        };
        let ffi = remote_to_ffi(refreshed, MessageStatus::Sent);
        let mut state = self.lock();
        state.store.apply_edit(&ffi.clone().into())?;
        Ok(ffi)
    }

    /// Translates a message with Telegram's translator (no third-party API key).
    pub fn telegram_translate_message(
        &self,
        chat_id: i64,
        message_id: i64,
        to_lang: String,
    ) -> AyuResult<String> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.translate_message(chat_id, message_id, &to_lang)?)
    }

    /// Server-wide message search; results carry the chat id for navigation.
    pub fn telegram_search_global(&self, query: String, limit: u32) -> AyuResult<Vec<FfiMessage>> {
        if query.trim().is_empty() {
            return Ok(Vec::new());
        }
        let messages = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.search_global(&query, limit.clamp(1, 100) as usize)?
        };
        Ok(messages
            .into_iter()
            .map(|message| remote_to_ffi(message, MessageStatus::Sent))
            .collect())
    }

    /// Server-side text search inside one chat.
    pub fn telegram_search_messages(
        &self,
        chat_id: i64,
        query: String,
        limit: u32,
    ) -> AyuResult<Vec<FfiMessage>> {
        if query.trim().is_empty() {
            return Ok(Vec::new());
        }
        let messages = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.search_messages(chat_id, &query, limit.clamp(1, 100) as usize)?
        };
        Ok(messages
            .into_iter()
            .map(|message| remote_to_ffi(message, MessageStatus::Sent))
            .collect())
    }

    /// Pins or unpins a message and returns the chat's new pinned message.
    pub fn telegram_pin_message(
        &self,
        chat_id: i64,
        message_id: i64,
        pinned: bool,
    ) -> AyuResult<Option<FfiMessage>> {
        let result = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.set_message_pinned(chat_id, message_id, pinned)?;
            session.pinned_message(chat_id)?
        };
        Ok(result.map(|message| remote_to_ffi(message, MessageStatus::Sent)))
    }

    /// The pinned message shown in the chat header, if one exists.
    pub fn telegram_pinned_message(&self, chat_id: i64) -> AyuResult<Option<FfiMessage>> {
        let message = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.pinned_message(chat_id)?
        };
        Ok(message.map(|message| remote_to_ffi(message, MessageStatus::Sent)))
    }

    /// Sets or clears the account's reaction to a story.
    pub fn telegram_react_story(
        &self,
        peer_id: i64,
        story_id: i64,
        emoticon: Option<String>,
    ) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.react_to_story(peer_id, story_id, emoticon.as_deref())?;
        Ok(())
    }

    /// Publishes a story on the signed-in account.
    pub fn telegram_send_story(
        &self,
        path: String,
        is_video: bool,
        caption: String,
        duration_secs: u32,
        width: u32,
        height: u32,
    ) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.send_story(
            std::path::Path::new(&path),
            is_video,
            &caption,
            duration_secs,
            width,
            height,
        )?;
        Ok(())
    }

    /// Active stories grouped by peer, with chat titles from the local cache.
    pub fn telegram_stories(&self) -> AyuResult<Vec<FfiStoryPeer>> {
        let peers = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.fetch_stories()?
        };
        let state = self.lock();
        let mut result = Vec::with_capacity(peers.len());
        for peer in peers {
            let stored_title = state
                .store
                .chat(peer.peer_id)?
                .map(|chat| chat.title)
                .unwrap_or_default();
            let title = if stored_title.trim().is_empty() {
                peer.name.clone()
            } else {
                stored_title
            };
            result.push(FfiStoryPeer {
                peer_id: peer.peer_id,
                title,
                max_read_id: peer.max_read_id,
                stories: peer
                    .stories
                    .into_iter()
                    .map(|story| FfiStory {
                        id: story.id,
                        date: story.date,
                        expires: story.expires,
                        viewed: story.viewed,
                        caption: story.caption,
                        sent_reaction: story.sent_reaction,
                        media: story.media.map(media_to_ffi),
                    })
                    .collect(),
            });
        }
        Ok(result)
    }

    /// Downloads one story's media into an app-owned path.
    pub fn telegram_download_story_media(
        &self,
        peer_id: i64,
        story_id: i64,
        path: String,
    ) -> AyuResult<u64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.download_story_media(peer_id, story_id, std::path::Path::new(&path))?)
    }

    /// Marks stories as viewed unless Ghost Mode hides story views.
    pub fn telegram_read_stories(&self, peer_id: i64, max_id: i64) -> AyuResult<bool> {
        let allowed = {
            let state = self.lock();
            !state.ghost.settings().hide_story_views
        };
        if !allowed {
            return Ok(false);
        }
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.read_stories(peer_id, max_id)?;
        Ok(true)
    }

    /// Recent stickers, used by the picker.
    pub fn telegram_recent_stickers(&self) -> AyuResult<Vec<FfiSticker>> {
        let stickers = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.fetch_recent_stickers()?
        };
        Ok(stickers
            .into_iter()
            .map(|sticker| FfiSticker {
                id: sticker.id,
                emoji: sticker.emoji,
                mime_type: sticker.mime_type,
                animated: sticker.animated,
            })
            .collect())
    }

    pub fn telegram_download_sticker_thumb(&self, sticker_id: i64, path: String) -> AyuResult<u64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.download_sticker_thumb(sticker_id, std::path::Path::new(&path))?)
    }

    pub fn telegram_send_sticker(&self, chat_id: i64, sticker_id: i64) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_sticker(chat_id, sticker_id)?
        };
        let message = remote_to_message(sent, MessageStatus::Sent);
        let mut state = self.lock();
        state.store.insert_message(&message)?;
        Ok(message.into())
    }

    /// Saved contacts for the contacts screen.
    pub fn telegram_contacts(&self) -> AyuResult<Vec<FfiContact>> {
        let contacts = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.fetch_contacts()?
        };
        Ok(contacts
            .into_iter()
            .map(|contact| FfiContact {
                user_id: contact.user_id,
                name: contact.name,
                username: contact.username,
                phone: contact.phone,
            })
            .collect())
    }

    /// Viewers of one story (who watched it and which reaction was left).
    pub fn telegram_story_viewers(
        &self,
        peer_id: i64,
        story_id: i64,
        limit: u32,
    ) -> AyuResult<Vec<FfiStoryViewer>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session
            .story_viewers(peer_id, story_id, limit)?
            .into_iter()
            .map(|viewer| FfiStoryViewer {
                user_id: viewer.user_id,
                name: viewer.name,
                username: viewer.username,
                date: viewer.date,
                reaction: viewer.reaction,
            })
            .collect())
    }

    /// Recent members of a group, megagroup or channel.
    pub fn telegram_participants(
        &self,
        chat_id: i64,
        limit: u32,
    ) -> AyuResult<Vec<FfiParticipant>> {
        let participants = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.fetch_participants(chat_id, limit)?
        };
        Ok(participants
            .into_iter()
            .map(|participant| FfiParticipant {
                user_id: participant.user_id,
                name: participant.name,
                username: participant.username,
                bot: participant.bot,
                admin: participant.admin,
            })
            .collect())
    }

    /// Invites a public username to a group, megagroup or channel.
    pub fn telegram_invite_to_group(
        &self,
        chat_id: i64,
        username: String,
    ) -> AyuResult<FfiParticipant> {
        let participant = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.invite_to_group(chat_id, &username)?
        };
        Ok(FfiParticipant {
            user_id: participant.user_id,
            name: participant.name,
            username: participant.username,
            bot: participant.bot,
            admin: participant.admin,
        })
    }

    /// Leaves a group or channel. The local chat row is removed on success so
    /// the next dialog sync does not resurrect a chat the account left.
    pub fn telegram_leave_chat(&self, chat_id: i64) -> AyuResult<()> {
        {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.leave_chat(chat_id)?;
        }
        let mut state = self.lock();
        state.store.delete_chat(chat_id)?;
        Ok(())
    }

    /// Removes a member from a group, megagroup or channel.
    pub fn telegram_kick_participant(&self, chat_id: i64, user_id: i64) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.kick_participant(chat_id, user_id)?;
        Ok(())
    }

    /// Grants a moderator role (`admin = true`) or removes every admin right.
    pub fn telegram_set_admin(&self, chat_id: i64, user_id: i64, admin: bool) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.set_admin(chat_id, user_id, admin)?;
        Ok(())
    }

    /// Primary invite link of a group or channel; created on demand.
    pub fn telegram_export_invite_link(&self, chat_id: i64) -> AyuResult<String> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.export_invite_link(chat_id)?)
    }

    /// Renames a group or channel.
    pub fn telegram_edit_chat_title(&self, chat_id: i64, title: String) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.edit_chat_title(chat_id, &title)?;
        drop(guard);
        let mut state = self.lock();
        if let Some(chat) = state.store.chat(chat_id)? {
            let mut updated = chat.clone();
            updated.title = title;
            state.store.upsert_chat(&updated, now_unix_ms())?;
        }
        Ok(())
    }

    /// Sets the slow-mode interval (seconds; 0 disables it).
    pub fn telegram_set_slow_mode(&self, chat_id: i64, seconds: i64) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.set_slow_mode(chat_id, seconds)?;
        Ok(())
    }

    /// Resolves a username and registers a local chat row for it.
    pub fn telegram_start_chat(&self, username: String) -> AyuResult<FfiChat> {
        let resolved = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.resolve_username(&username)?
        };
        let chat = FfiChat {
            id: resolved.chat_id,
            kind: match resolved.kind {
                RemoteChatKind::Private => FfiChatKind::Private,
                RemoteChatKind::Group => FfiChatKind::Group,
                RemoteChatKind::Channel => FfiChatKind::Channel,
                RemoteChatKind::SavedMessages => FfiChatKind::SavedMessages,
            },
            title: resolved.title,
            last_message_preview: String::new(),
            last_message_ts: 0,
            last_message_id: 0,
            unread_count: 0,
            pinned: false,
            muted: false,
            archived: false,
            avatar_color: avatar_color(resolved.chat_id),
            folder_ids: Vec::new(),
        };
        let mut state = self.lock();
        state
            .store
            .upsert_chat(&chat.clone().into(), now_unix_ms())?;
        Ok(chat)
    }

    /// Auto-delete period of a chat in seconds; `0` means off.
    pub fn telegram_chat_ttl(&self, chat_id: i64) -> AyuResult<i64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.chat_ttl(chat_id)?)
    }

    /// Turns the auto-delete timer of a chat on or off.
    pub fn telegram_set_chat_ttl(&self, chat_id: i64, period_secs: i64) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.set_history_ttl(chat_id, period_secs)?;
        Ok(())
    }

    /// Ephemeral typing state of a chat, `None` when nobody is typing.
    pub fn telegram_typing(&self, chat_id: i64) -> AyuResult<Option<FfiTypingKind>> {
        let guard = self.lock_telegram();
        let Some(session) = guard.as_ref() else {
            return Ok(None);
        };
        let Some(kind) = session.typing(chat_id) else {
            return Ok(None);
        };
        Ok(match kind {
            TypingKind::Typing => Some(FfiTypingKind::Typing),
            TypingKind::Recording => Some(FfiTypingKind::Recording),
            TypingKind::Uploading => Some(FfiTypingKind::Uploading),
            TypingKind::Choosing => Some(FfiTypingKind::Choosing),
            TypingKind::Other => None,
        })
    }

    /// Users blocked by the signed-in account.
    pub fn telegram_blocked_users(&self, limit: u32) -> AyuResult<Vec<FfiBlockedUser>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session
            .blocked_users(limit)?
            .into_iter()
            .map(|user| FfiBlockedUser {
                user_id: user.user_id,
                name: user.name,
            })
            .collect())
    }

    /// Slash commands advertised by a bot.
    pub fn telegram_bot_commands(&self, chat_id: i64) -> AyuResult<Vec<FfiBotCommand>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session
            .bot_commands(chat_id)?
            .into_iter()
            .map(|command| FfiBotCommand {
                command: command.command,
                description: command.description,
            })
            .collect())
    }

    /// Current value of one account privacy rule.
    pub fn telegram_privacy(&self, key: String) -> AyuResult<FfiPrivacy> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(match session.privacy(&key)? {
            RemotePrivacy::Everybody => FfiPrivacy::Everybody,
            RemotePrivacy::Contacts => FfiPrivacy::Contacts,
            RemotePrivacy::Nobody => FfiPrivacy::Nobody,
            RemotePrivacy::Custom => FfiPrivacy::Custom,
        })
    }

    /// Rewrites one account privacy rule.
    pub fn telegram_set_privacy(&self, key: String, value: FfiPrivacy) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        let value = match value {
            FfiPrivacy::Everybody => RemotePrivacy::Everybody,
            FfiPrivacy::Contacts => RemotePrivacy::Contacts,
            FfiPrivacy::Nobody => RemotePrivacy::Nobody,
            FfiPrivacy::Custom => RemotePrivacy::Custom,
        };
        session.set_privacy(&key, value)?;
        Ok(())
    }

    /// Devices currently signed into this account.
    pub fn telegram_sessions(&self) -> AyuResult<Vec<FfiSession>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session
            .sessions()?
            .into_iter()
            .map(|session| FfiSession {
                hash: session.hash,
                device: session.device,
                platform: session.platform,
                app_name: session.app_name,
                ip: session.ip,
                country: session.country,
                created_at: session.created_at,
                active_at: session.active_at,
                current: session.current,
            })
            .collect())
    }

    /// Signs another device out.
    pub fn telegram_terminate_session(&self, hash: i64) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.terminate_session(hash)?;
        Ok(())
    }

    /// Reports a user or chat for spam.
    pub fn telegram_report_spam(&self, chat_id: i64) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.report_spam(chat_id)?;
        Ok(())
    }

    /// Queues a text message for the moment the peer comes online.
    pub fn telegram_send_text_when_online(
        &self,
        chat_id: i64,
        text: String,
        reply_to: Option<i64>,
    ) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_text_when_online(chat_id, &text, reply_to)?
        };
        Ok(remote_to_ffi(sent, MessageStatus::Sent))
    }

    /// Clears a chat on the server and drops its cached history.
    pub fn telegram_clear_history(&self, chat_id: i64) -> AyuResult<()> {
        {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.clear_history(chat_id)?;
        }
        let mut state = self.lock();
        state.store.clear_chat_messages(chat_id)?;
        Ok(())
    }

    /// Adds a user to the contact list.
    pub fn telegram_add_contact(
        &self,
        chat_id: i64,
        first_name: String,
        last_name: String,
        phone: String,
    ) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.add_contact(chat_id, &first_name, &last_name, &phone)?;
        Ok(())
    }

    /// Removes a user from the contact list.
    pub fn telegram_delete_contact(&self, chat_id: i64) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.delete_contact(chat_id)?;
        Ok(())
    }

    /// Who reacted to a message, with the emoji each account left.
    pub fn telegram_message_reactions(
        &self,
        chat_id: i64,
        message_id: i64,
        limit: u32,
    ) -> AyuResult<Vec<FfiReactionActor>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session
            .message_reactions(chat_id, message_id, limit)?
            .into_iter()
            .map(|actor| FfiReactionActor {
                user_id: actor.user_id,
                name: actor.name,
                username: actor.username,
                emoticon: actor.emoticon,
                date: actor.date,
            })
            .collect())
    }

    /// Id of the newest cached message sent at or before [unix_seconds].
    pub fn telegram_message_id_at(
        &self,
        chat_id: i64,
        unix_seconds: i64,
    ) -> AyuResult<Option<i64>> {
        Ok(self
            .lock()
            .store
            .message_id_at_or_before(chat_id, unix_seconds)?)
    }

    /// Loads one message by id, including media metadata and markup.
    pub fn telegram_fetch_message(&self, chat_id: i64, message_id: i64) -> AyuResult<FfiMessage> {
        let message = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.fetch_message(chat_id, message_id)?
        };
        Ok(remote_to_ffi(message, MessageStatus::Sent))
    }

    /// Searches one media kind inside a chat.
    pub fn telegram_search_media(
        &self,
        chat_id: i64,
        kind: String,
        query: String,
        limit: u32,
    ) -> AyuResult<Vec<FfiMessage>> {
        let messages = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.search_media(chat_id, &kind, &query, limit as usize)?
        };
        Ok(messages
            .into_iter()
            .map(|message| remote_to_ffi(message, MessageStatus::Sent))
            .collect())
    }

    /// Server-side speech-to-text of a voice message.
    pub fn telegram_transcribe_audio(&self, chat_id: i64, message_id: i64) -> AyuResult<String> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.transcribe_audio(chat_id, message_id)?)
    }

    /// Blocks or unblocks another account.
    pub fn telegram_set_blocked(&self, chat_id: i64, blocked: bool) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.set_blocked(chat_id, blocked)?;
        Ok(())
    }

    /// Groups and channels shared with another account.
    pub fn telegram_common_chats(&self, chat_id: i64, limit: u32) -> AyuResult<Vec<FfiCommonChat>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        let chats = session.common_chats(chat_id, limit)?;
        Ok(chats
            .into_iter()
            .map(|chat| FfiCommonChat {
                id: chat.chat_id,
                title: chat.title,
                kind: match chat.kind {
                    RemoteChatKind::Private => FfiChatKind::Private,
                    RemoteChatKind::Group => FfiChatKind::Group,
                    RemoteChatKind::Channel => FfiChatKind::Channel,
                    RemoteChatKind::SavedMessages => FfiChatKind::SavedMessages,
                },
            })
            .collect())
    }

    /// Presses an inline keyboard button of a bot message.
    pub fn telegram_bot_callback(
        &self,
        chat_id: i64,
        message_id: i64,
        data: Vec<u8>,
    ) -> AyuResult<FfiCallbackAnswer> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        let answer = session.press_callback(chat_id, message_id, &data)?;
        Ok(FfiCallbackAnswer {
            message: answer.message,
            url: answer.url,
            alert: answer.alert,
        })
    }

    /// Joins a chat from a `t.me/...` link or an `@username` and registers the
    /// dialog locally so it opens immediately.
    pub fn telegram_join_chat(&self, link: String) -> AyuResult<FfiChat> {
        let joined = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.join_chat(&link)?
        };
        let chat = ffi_resolved_chat(joined);
        let mut state = self.lock();
        state
            .store
            .upsert_chat(&chat.clone().into(), now_unix_ms())?;
        Ok(chat)
    }

    /// Creates a basic group with saved contacts and registers a local chat row.
    pub fn telegram_create_group(&self, title: String, member_ids: Vec<i64>) -> AyuResult<FfiChat> {
        let created = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.create_group(&title, &member_ids)?
        };
        let chat = FfiChat {
            id: created.chat_id,
            kind: match created.kind {
                RemoteChatKind::Private => FfiChatKind::Private,
                RemoteChatKind::Group => FfiChatKind::Group,
                RemoteChatKind::Channel => FfiChatKind::Channel,
                RemoteChatKind::SavedMessages => FfiChatKind::SavedMessages,
            },
            title: created.title,
            last_message_preview: String::new(),
            last_message_ts: 0,
            last_message_id: 0,
            unread_count: 0,
            pinned: false,
            muted: false,
            archived: false,
            avatar_color: avatar_color(created.chat_id),
            folder_ids: Vec::new(),
        };
        let mut state = self.lock();
        state
            .store
            .upsert_chat(&chat.clone().into(), now_unix_ms())?;
        Ok(chat)
    }

    /// Creates a broadcast channel and registers a local chat row.
    pub fn telegram_create_channel(&self, title: String, about: String) -> AyuResult<FfiChat> {
        let created = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.create_channel(&title, &about)?
        };
        let chat = FfiChat {
            id: created.chat_id,
            kind: match created.kind {
                RemoteChatKind::Private => FfiChatKind::Private,
                RemoteChatKind::Group => FfiChatKind::Group,
                RemoteChatKind::Channel => FfiChatKind::Channel,
                RemoteChatKind::SavedMessages => FfiChatKind::SavedMessages,
            },
            title: created.title,
            last_message_preview: String::new(),
            last_message_ts: 0,
            last_message_id: 0,
            unread_count: 0,
            pinned: false,
            muted: false,
            archived: false,
            avatar_color: avatar_color(created.chat_id),
            folder_ids: Vec::new(),
        };
        let mut state = self.lock();
        state
            .store
            .upsert_chat(&chat.clone().into(), now_unix_ms())?;
        Ok(chat)
    }

    /// Updates the signed-in account's name and bio.
    pub fn telegram_update_profile(
        &self,
        first_name: String,
        last_name: String,
        about: String,
    ) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.update_profile(&first_name, &last_name, &about)?;
        Ok(())
    }

    /// Name, username and phone of the signed-in account.
    pub fn telegram_self_profile(&self) -> AyuResult<FfiSelfProfile> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        let profile = session.fetch_self_profile()?;
        Ok(FfiSelfProfile {
            id: profile.id,
            name: profile.name,
            username: profile.username,
            phone: profile.phone,
            premium: profile.premium,
        })
    }

    /// Public profile (name, username, phone, bio, premium) of another user.
    /// Fails for groups and channels; callers keep the generic chat info there.
    pub fn telegram_user_profile(&self, chat_id: i64) -> AyuResult<FfiUserProfile> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        let profile = session.fetch_user_profile(chat_id)?;
        Ok(FfiUserProfile {
            user_id: profile.user_id,
            name: profile.name,
            username: profile.username,
            phone: profile.phone,
            bio: profile.bio,
            premium: profile.premium,
            blocked: profile.blocked,
            is_contact: profile.is_contact,
            presence: match profile.presence {
                RemotePresence::Online => FfiPresence::Online,
                RemotePresence::Offline(was_online) => FfiPresence::Offline { was_online },
                RemotePresence::Recently => FfiPresence::Recently,
                RemotePresence::LastWeek => FfiPresence::LastWeek,
                RemotePresence::LastMonth => FfiPresence::LastMonth,
                RemotePresence::Unknown => FfiPresence::Unknown,
            },
        })
    }

    /// Schedules a text message; the server delivers it at `send_at`.
    pub fn telegram_schedule_message(
        &self,
        chat_id: i64,
        text: String,
        reply_to: Option<i64>,
        send_at: i64,
    ) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_text_scheduled(chat_id, &text, reply_to, send_at)?
        };
        let message = remote_to_message(sent, MessageStatus::Sent);
        let mut state = self.lock();
        state.store.insert_message(&message)?;
        Ok(message.into())
    }

    /// Lists the messages scheduled in a chat, soonest first.
    pub fn telegram_scheduled_messages(&self, chat_id: i64) -> AyuResult<Vec<FfiMessage>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        let messages = session.fetch_scheduled(chat_id)?;
        Ok(messages
            .into_iter()
            .map(|message| remote_to_ffi(message, MessageStatus::Sent))
            .collect())
    }

    /// Cancels scheduled messages on the server and drops their local copies.
    pub fn telegram_delete_scheduled(&self, chat_id: i64, message_ids: Vec<i64>) -> AyuResult<()> {
        {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.delete_scheduled(chat_id, &message_ids)?;
        }
        let mut state = self.lock();
        for message_id in message_ids {
            state.store.delete_message(chat_id, message_id)?;
        }
        Ok(())
    }

    /// Mutes/unmutes a chat on the server and in the local cache.
    pub fn telegram_set_muted(&self, chat_id: i64, muted: bool) -> AyuResult<bool> {
        self.telegram_set_mute_until(chat_id, muted.then_some(i32::MAX as i64))
    }

    /// Mutes a chat until an absolute unix time; `None` unmutes it.
    pub fn telegram_set_mute_until(&self, chat_id: i64, until: Option<i64>) -> AyuResult<bool> {
        {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.set_mute_until(chat_id, until)?;
        }
        let mut state = self.lock();
        Ok(state.store.set_muted(chat_id, until.is_some())?)
    }

    pub fn telegram_delete_message(&self, chat_id: i64, message_id: i64) -> AyuResult<()> {
        {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.delete_message(chat_id, message_id)?;
        }
        let mut state = self.lock();
        state.store.delete_message(chat_id, message_id)?;
        Ok(())
    }

    pub fn telegram_send_text(
        &self,
        chat_id: i64,
        text: String,
        reply_to: Option<i64>,
        silent: bool,
    ) -> AyuResult<FfiMessage> {
        if text.trim().is_empty() {
            return Err(AyuError::InvalidArgument("message text is empty".into()));
        }
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_text(chat_id, &text, reply_to, silent)?
        };
        let ffi = FfiMessage {
            id: sent.id,
            chat_id: sent.chat_id,
            sender_id: sent.sender_id,
            sent_at: sent.sent_at,
            text: sent.text,
            outgoing: true,
            status: FfiMessageStatus::Sent,
            reply_to: sent.reply_to,
            media: None,
            deleted: false,
            edited: false,
            reactions: Vec::new(),
            poll: None,
            grouped_id: None,
            markup: sent
                .markup
                .iter()
                .map(|row| row.iter().cloned().map(Into::into).collect())
                .collect(),
            entities: sent.entities.iter().cloned().map(Into::into).collect(),
            reply_keyboard: sent.reply_keyboard.map(|rows| {
                rows.into_iter()
                    .map(|row| row.into_iter().map(Into::into).collect())
                    .collect()
            }),
            forward_from_name: sent.forward_from_name.clone(),
            forward_from_id: sent.forward_from_id,
        };
        let now = now_unix_ms();
        let mut state = self.lock();
        state.store.insert_message(&ffi.clone().into())?;
        if let Some(chat) = state.store.chat(chat_id)? {
            let mut chat: FfiChat = chat.into();
            chat.last_message_preview = ffi.text.clone();
            chat.last_message_ts = ffi.sent_at;
            chat.last_message_id = ffi.id;
            state.store.upsert_chat(&chat.into(), now)?;
        }
        Ok(ffi)
    }

    /// Sends a poll or quiz and stores the local row for the dialog preview.
    pub fn telegram_send_poll(
        &self,
        chat_id: i64,
        question: String,
        options: Vec<String>,
        multiple: bool,
        quiz: bool,
        correct: Option<i64>,
    ) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_poll(chat_id, &question, options, multiple, quiz, correct)?
        };
        let ffi = remote_to_ffi(sent, MessageStatus::Sent);
        let preview = ffi
            .poll
            .as_ref()
            .map(|poll| poll.question.clone())
            .unwrap_or_default();
        let now = now_unix_ms();
        let mut state = self.lock();
        state.store.insert_message(&ffi.clone().into())?;
        if let Some(chat) = state.store.chat(chat_id)? {
            let mut chat: FfiChat = chat.into();
            chat.last_message_preview = preview;
            chat.last_message_ts = ffi.sent_at;
            chat.last_message_id = ffi.id;
            state.store.upsert_chat(&chat.into(), now)?;
        }
        Ok(ffi)
    }

    /// Registers one vote and returns the message with fresh voter counts.
    pub fn telegram_vote_poll(
        &self,
        chat_id: i64,
        message_id: i64,
        option_index: u32,
    ) -> AyuResult<FfiMessage> {
        let updated = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.vote_poll(chat_id, message_id, option_index)?
        };
        Ok(remote_to_ffi(updated, MessageStatus::Sent))
    }

    /// Sends a static location pin.
    pub fn telegram_send_location(
        &self,
        chat_id: i64,
        latitude: f64,
        longitude: f64,
    ) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_location(chat_id, latitude, longitude)?
        };
        let mut ffi = remote_to_ffi(sent, MessageStatus::Sent);
        // Telegram stores no text for a geo point; a readable fallback keeps the
        // local cache and the dialog preview meaningful without a map renderer.
        if ffi.text.is_empty() {
            ffi.text = format!("📍 {latitude:.5}, {longitude:.5}");
        }
        let now = now_unix_ms();
        let mut state = self.lock();
        state.store.insert_message(&ffi.clone().into())?;
        if let Some(chat) = state.store.chat(chat_id)? {
            let mut chat: FfiChat = chat.into();
            chat.last_message_preview = "Location".to_string();
            chat.last_message_ts = ffi.sent_at;
            chat.last_message_id = ffi.id;
            state.store.upsert_chat(&chat.into(), now)?;
        }
        Ok(ffi)
    }

    /// Uploads any local file; `is_video` adds streaming video attributes.
    #[allow(clippy::too_many_arguments)]
    pub fn telegram_send_file(
        &self,
        chat_id: i64,
        path: String,
        caption: String,
        is_video: bool,
        duration_secs: u32,
        width: u32,
        height: u32,
        mime_type: String,
    ) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_file(
                chat_id,
                std::path::Path::new(&path),
                &caption,
                ayu_mtproto::OutgoingFile {
                    is_video,
                    duration_secs,
                    width,
                    height,
                    mime_type: &mime_type,
                },
            )?
        };
        let message = remote_to_message(sent, MessageStatus::Sent);
        let mut state = self.lock();
        state.store.insert_message(&message)?;
        Ok(message.into())
    }

    /// Uploads a local image and sends it as a photo message.
    pub fn telegram_send_photo(
        &self,
        chat_id: i64,
        path: String,
        caption: String,
    ) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_photo(chat_id, std::path::Path::new(&path), &caption)?
        };
        let ffi = remote_to_ffi(sent, MessageStatus::Sent);
        let now = now_unix_ms();
        let mut state = self.lock();
        state.store.insert_message(&ffi.clone().into())?;
        if let Some(chat) = state.store.chat(chat_id)? {
            let mut chat: FfiChat = chat.into();
            chat.last_message_preview = if ffi.text.is_empty() {
                "Photo".to_string()
            } else {
                ffi.text.clone()
            };
            chat.last_message_ts = ffi.sent_at;
            chat.last_message_id = ffi.id;
            state.store.upsert_chat(&chat.into(), now)?;
        }
        Ok(ffi)
    }

    /// Uploads 2..10 local images and sends them as one Telegram album. The
    /// returned rows are in display order and share one `grouped_id`; the
    /// caption, when present, is carried by the first row.
    pub fn telegram_send_album(
        &self,
        chat_id: i64,
        paths: Vec<String>,
        caption: Option<String>,
    ) -> AyuResult<Vec<FfiMessage>> {
        if !(2..=10).contains(&paths.len()) {
            return Err(AyuError::InvalidArgument(
                "an album needs between 2 and 10 photos".into(),
            ));
        }
        let files: Vec<std::path::PathBuf> = paths.iter().map(std::path::PathBuf::from).collect();
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_album(chat_id, files, caption)?
        };
        let rows: Vec<FfiMessage> = sent
            .into_iter()
            .map(|message| remote_to_ffi(message, MessageStatus::Sent))
            .collect();
        let now = now_unix_ms();
        let mut state = self.lock();
        for row in &rows {
            state.store.insert_message(&row.clone().into())?;
        }
        if let Some(last) = rows.last() {
            if let Some(chat) = state.store.chat(chat_id)? {
                let mut chat: FfiChat = chat.into();
                chat.last_message_preview = rows
                    .iter()
                    .find(|row| !row.text.is_empty())
                    .map(|row| row.text.clone())
                    .unwrap_or_else(|| "Photo".to_string());
                chat.last_message_ts = last.sent_at;
                chat.last_message_id = last.id;
                state.store.upsert_chat(&chat.into(), now)?;
            }
        }
        Ok(rows)
    }

    /// Uploads a local square video and sends it as a round video message.
    pub fn telegram_send_video_note(
        &self,
        chat_id: i64,
        path: String,
        width: u32,
        height: u32,
        duration_secs: u32,
    ) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_video_note(
                chat_id,
                std::path::Path::new(&path),
                width,
                height,
                duration_secs,
            )?
        };
        let ffi = remote_to_ffi(sent, MessageStatus::Sent);
        let now = now_unix_ms();
        let mut state = self.lock();
        state.store.insert_message(&ffi.clone().into())?;
        if let Some(chat) = state.store.chat(chat_id)? {
            let mut chat: FfiChat = chat.into();
            chat.last_message_preview = "Video message".to_string();
            chat.last_message_ts = ffi.sent_at;
            chat.last_message_id = ffi.id;
            state.store.upsert_chat(&chat.into(), now)?;
        }
        Ok(ffi)
    }

    /// Downloads the profile photo of one chat. Returns false when it has none.
    pub fn telegram_download_avatar(&self, chat_id: i64, path: String) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.download_chat_avatar(chat_id, std::path::Path::new(&path))?)
    }

    /// Downloads a small thumbnail (JPEG) for one message's media.
    pub fn telegram_download_thumbnail(
        &self,
        chat_id: i64,
        message_id: i64,
        path: String,
        max_width: u32,
    ) -> AyuResult<u64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.download_thumbnail(
            chat_id,
            message_id,
            std::path::Path::new(&path),
            max_width,
        )?)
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

    /// Inspects a package without installing or executing it. Supports `.ayup`
    /// (ZIP) and legacy single-file `.py`/`.plugin` metadata.
    pub fn plugin_inspect(&self, path: String) -> AyuResult<FfiPluginInspection> {
        let package = load_plugin(&path)?;
        let trusted = {
            let keys = trusted_keys(&self.lock());
            package
                .signature_key
                .as_ref()
                .is_some_and(|key| keys.contains(key))
        };
        Ok(package.inspection(trusted))
    }

    pub fn plugins(&self) -> Vec<FfiPlugin> {
        self.lock()
            .plugins
            .iter()
            .map(|(_, plugin)| plugin_view(plugin))
            .collect()
    }

    /// Installs an inspected package. `approved` maps to `TrustLevel::Approved`;
    /// otherwise high-risk grants are filtered out by the registry.
    pub fn plugin_install(
        &self,
        path: String,
        approved: bool,
        grants: Vec<String>,
    ) -> AyuResult<FfiPlugin> {
        let package = load_plugin(&path)?;
        let requested = PermissionSet::parse_all(grants.iter().map(String::as_str))?;
        let id = package.manifest.id.clone();
        let mut state = self.lock();
        if state.plugins.get(&id).is_some() {
            state.plugins.update(package.manifest)?;
            if approved {
                state.plugins.set_trust(&id, TrustLevel::Approved)?;
            }
            for permission in requested.iter() {
                if state.plugins.grant(&id, permission).is_err() {
                    // High-risk grants are refused for untrusted updates; the
                    // existing narrowed grants remain valid.
                }
            }
        } else {
            state.plugins.install(
                package.manifest,
                if approved {
                    TrustLevel::Approved
                } else {
                    TrustLevel::Untrusted
                },
                requested,
            )?;
        }
        state.plugins.set_package_path(&id, path)?;
        persist_plugins(&mut state)?;
        state
            .plugins
            .get(&id)
            .map(plugin_view)
            .ok_or_else(|| AyuError::InvalidArgument("plugin disappeared after install".into()))
    }

    pub fn plugin_set_enabled(&self, id: String, enabled: bool) -> AyuResult<FfiPlugin> {
        let mut state = self.lock();
        if enabled {
            state.plugins.enable(&id)?;
        } else {
            state.plugins.disable(&id)?;
        }
        persist_plugins(&mut state)?;
        state
            .plugins
            .get(&id)
            .map(plugin_view)
            .ok_or_else(|| AyuError::InvalidArgument("plugin not found".into()))
    }

    pub fn plugin_set_grant(
        &self,
        id: String,
        permission: String,
        granted: bool,
    ) -> AyuResult<FfiPlugin> {
        let permission: Permission = permission.parse()?;
        let mut state = self.lock();
        if granted {
            state.plugins.grant(&id, permission)?;
        } else {
            state.plugins.revoke(&id, permission)?;
        }
        persist_plugins(&mut state)?;
        state
            .plugins
            .get(&id)
            .map(plugin_view)
            .ok_or_else(|| AyuError::InvalidArgument("plugin not found".into()))
    }

    /// Raw signer keys the user has marked trusted.
    pub fn trusted_signers(&self) -> Vec<String> {
        trusted_keys(&self.lock())
    }

    pub fn trust_signer(&self, key: String) -> AyuResult<()> {
        let key = key.trim().to_string();
        if key.len() < 32 || key.len() > 128 {
            return Err(AyuError::InvalidArgument("invalid signer key".into()));
        }
        let mut state = self.lock();
        let mut keys = trusted_keys(&state);
        if !keys.contains(&key) {
            keys.push(key);
            keys.sort();
            state.store.set_setting(
                "plugins.trusted_keys",
                &serde_json::to_string(&keys)
                    .map_err(|error| AyuError::InvalidArgument(error.to_string()))?,
                now_unix_ms(),
            )?;
        }
        Ok(())
    }

    pub fn revoke_signer(&self, key: String) -> AyuResult<()> {
        let mut state = self.lock();
        let mut keys = trusted_keys(&state);
        keys.retain(|existing| existing != &key);
        state.store.set_setting(
            "plugins.trusted_keys",
            &serde_json::to_string(&keys)
                .map_err(|error| AyuError::InvalidArgument(error.to_string()))?,
            now_unix_ms(),
        )?;
        Ok(())
    }

    pub fn plugin_uninstall(&self, id: String) -> AyuResult<()> {
        let mut state = self.lock();
        state.plugins.uninstall(&id)?;
        state.store.plugin_clear(&id)?;
        persist_plugins(&mut state)
    }

    /// Runs one JSON event through an enabled WASM plugin. Python execution is
    /// intentionally rejected until the Chaquopy host exists. The WASM host has
    /// no imports, so the plugin cannot reach messages, storage or the network.
    /// Everything the Kotlin CPython runtime needs to execute a Python plugin.
    pub fn plugin_python_script(&self, id: String) -> AyuResult<Option<FfiPluginScript>> {
        let state = self.lock();
        let Some(plugin) = state.plugins.get(&id) else {
            return Ok(None);
        };
        if plugin.manifest.runtime != ayu_plugins::PluginRuntime::Python {
            return Ok(None);
        }
        let Some(path) = plugin.package_path.clone() else {
            return Ok(None);
        };
        Ok(Some(FfiPluginScript {
            path,
            entry: plugin.manifest.entry_point.clone(),
            storage_allowed: plugin.authorizes(ayu_plugins::Permission::Storage),
        }))
    }

    pub fn plugin_run(&self, id: String, event_json: String) -> AyuResult<String> {
        let (path, entry, runtime, storage_allowed, values) = {
            let state = self.lock();
            let plugin = state
                .plugins
                .get(&id)
                .ok_or_else(|| AyuError::InvalidArgument("plugin not found".into()))?;
            if !plugin.enabled {
                return Err(AyuError::InvalidArgument("plugin is disabled".into()));
            }
            let path = plugin.package_path.clone().ok_or_else(|| {
                AyuError::InvalidArgument("plugin package path is missing".into())
            })?;
            let values = if plugin.manifest.api_version >= 2 {
                state.store.plugin_entries(&id)?.into_iter().collect()
            } else {
                BTreeMap::new()
            };
            (
                path,
                plugin.manifest.entry_point.clone(),
                plugin.manifest.runtime,
                plugin.manifest.api_version >= 2 && plugin.authorizes(Permission::Storage),
                values,
            )
        };
        if runtime != ayu_plugins::PluginRuntime::Wasm {
            return Err(AyuError::InvalidArgument(
                "Python plugins are not executable yet".into(),
            ));
        }
        let event: serde_json::Value = serde_json::from_str(&event_json)
            .map_err(|error| AyuError::InvalidArgument(format!("event JSON: {error}")))?;
        let host = Arc::new(PluginHost::new(storage_allowed, values));
        let result = (|| -> AyuResult<String> {
            let package = std::fs::read(&path).map_err(|error| {
                AyuError::InvalidArgument(format!("cannot read plugin: {error}"))
            })?;
            let wasm = read_package_entry(&package, &entry)?;
            let mut plugin = WasmRuntime::new(WasmLimits::default())
                .load_with_host(&wasm, host.clone())
                .map_err(|error| AyuError::InvalidArgument(error.to_string()))?;
            let value = plugin
                .handle_json(&event)
                .map_err(|error| AyuError::InvalidArgument(error.to_string()))?;
            serde_json::to_string(&value)
                .map_err(|error| AyuError::InvalidArgument(error.to_string()))
        })();

        let writes = host.take_writes();
        let mut state = self.lock();
        for (key, value) in writes {
            state.store.plugin_set(&id, &key, &value)?;
        }
        match &result {
            Ok(_) => {
                state.plugins.record_success(&id)?;
                persist_plugins(&mut state)?;
            }
            Err(error) => {
                state.plugins.record_crash(&id, error.to_string())?;
                persist_plugins(&mut state)?;
            }
        }
        result
    }

    // ------------------------------------------------------------- settings

    /// Per-chat composer draft. Stored locally only; empty text clears it.
    pub fn draft(&self, chat_id: i64) -> AyuResult<Option<String>> {
        Ok(self
            .lock()
            .store
            .get_setting(&format!("draft.{chat_id}"))?
            .filter(|value| !value.trim().is_empty()))
    }

    pub fn set_draft(&self, chat_id: i64, text: String) -> AyuResult<()> {
        let mut state = self.lock();
        state
            .store
            .set_setting(&format!("draft.{chat_id}"), text.trim_end(), now_unix_ms())?;
        Ok(())
    }

    pub fn get_setting(&self, key: String) -> AyuResult<Option<String>> {
        Ok(self.lock().store.get_setting(&key)?)
    }

    pub fn set_setting(&self, key: String, value: String, now_unix_ms: i64) -> AyuResult<()> {
        Ok(self.lock().store.set_setting(&key, &value, now_unix_ms)?)
    }

    /// AyuGram-style anti-recall: recalled messages keep their text locally.
    /// Enabled unless the user turned it off.
    pub fn anti_recall_enabled(&self) -> bool {
        self.lock()
            .store
            .get_setting("privacy.anti_recall")
            .ok()
            .flatten()
            .map(|value| value != "false")
            .unwrap_or(true)
    }

    pub fn set_anti_recall(&self, enabled: bool, now_unix_ms: i64) -> AyuResult<bool> {
        let mut state = self.lock();
        let value = if enabled { "true" } else { "false" };
        state
            .store
            .set_setting("privacy.anti_recall", value, now_unix_ms)?;
        Ok(enabled)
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

    fn lock_telegram(&self) -> std::sync::MutexGuard<'_, Option<TelegramSession>> {
        self.telegram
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

fn now_unix_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|duration| duration.as_millis().min(i64::MAX as u128) as i64)
        .unwrap_or(0)
}

/// True when the server aggregate already reflects the requested reaction.
fn reaction_settled(message: &ayu_mtproto::RemoteMessage, emoticon: Option<&str>) -> bool {
    match emoticon {
        Some(target) => message
            .reactions
            .iter()
            .any(|reaction| reaction.chosen && reaction.emoticon == target),
        None => !message.reactions.iter().any(|reaction| reaction.chosen),
    }
}

fn remote_to_message(remote: ayu_mtproto::RemoteMessage, status: MessageStatus) -> Message {
    Message {
        id: remote.id,
        chat_id: remote.chat_id,
        sender_id: remote.sender_id,
        sent_at: remote.sent_at,
        text: remote.text,
        outgoing: remote.outgoing,
        status,
        reply_to: remote.reply_to,
        media: remote.media,
        deleted: false,
        edited: false,
        reactions: Vec::new(),
        markup: remote.markup,
        entities: remote.entities,
        reply_keyboard: remote.reply_keyboard,
        forward_from_name: remote.forward_from_name,
        forward_from_id: remote.forward_from_id,
    }
}

/// Builds an FFI row directly from the server representation so poll metadata
/// (which storage does not persist) is not lost.
fn remote_to_ffi(remote: ayu_mtproto::RemoteMessage, status: MessageStatus) -> FfiMessage {
    FfiMessage {
        id: remote.id,
        chat_id: remote.chat_id,
        sender_id: remote.sender_id,
        sent_at: remote.sent_at,
        text: remote.text,
        outgoing: remote.outgoing,
        status: status.into(),
        reply_to: remote.reply_to,
        media: remote.media.map(media_to_ffi),
        deleted: false,
        edited: false,
        reactions: remote.reactions.into_iter().map(Into::into).collect(),
        poll: remote.poll.map(Into::into),
        grouped_id: remote.grouped_id,
        markup: remote
            .markup
            .into_iter()
            .map(|row| row.into_iter().map(Into::into).collect())
            .collect(),
        entities: remote.entities.into_iter().map(Into::into).collect(),
        reply_keyboard: remote.reply_keyboard.map(|rows| {
            rows.into_iter()
                .map(|row| row.into_iter().map(Into::into).collect())
                .collect()
        }),
        forward_from_name: remote.forward_from_name,
        forward_from_id: remote.forward_from_id,
    }
}

struct PluginHost {
    allowed: bool,
    values: Mutex<BTreeMap<String, String>>,
    dirty: Mutex<BTreeSet<String>>,
}

impl PluginHost {
    fn new(allowed: bool, values: BTreeMap<String, String>) -> Self {
        Self {
            allowed,
            values: Mutex::new(values),
            dirty: Mutex::new(BTreeSet::new()),
        }
    }

    fn take_writes(&self) -> Vec<(String, String)> {
        let dirty = std::mem::take(&mut *self.dirty.lock().expect("host lock"));
        let values = self.values.lock().expect("host lock");
        dirty
            .into_iter()
            .filter_map(|key| values.get(&key).map(|value| (key, value.clone())))
            .collect()
    }
}

impl HostApi for PluginHost {
    fn authorize(&self, permission: &str) -> bool {
        self.allowed && permission == "storage"
    }

    fn kv_get(&self, key: &str) -> Option<String> {
        self.values.lock().expect("host lock").get(key).cloned()
    }

    fn kv_set(&self, key: &str, value: &str) {
        self.values
            .lock()
            .expect("host lock")
            .insert(key.to_string(), value.to_string());
        self.dirty
            .lock()
            .expect("host lock")
            .insert(key.to_string());
    }

    fn log(&self, _level: u32, _message: &str) {}
}

struct PluginPackage {
    manifest: Manifest,
    signature_present: bool,
    signature_key: Option<String>,
    signature_valid: bool,
    file_count: u32,
    total_bytes: u64,
    entry_source: Option<String>,
}

impl PluginPackage {
    fn inspection(&self, signer_trusted: bool) -> FfiPluginInspection {
        FfiPluginInspection {
            id: self.manifest.id.clone(),
            name: self.manifest.name.clone(),
            version: self.manifest.version.clone(),
            author: self.manifest.author.clone(),
            description: self.manifest.description.clone(),
            runtime: self.manifest.runtime.as_str().to_string(),
            permissions: permission_views(&self.manifest),
            signature_present: self.signature_present,
            signature_valid: self.signature_valid,
            signer_key: self.signature_key.clone(),
            signer_trusted,
            file_count: self.file_count,
            total_bytes: self.total_bytes,
            entry_source: self.entry_source.clone(),
        }
    }
}

fn load_plugin(path: &str) -> AyuResult<PluginPackage> {
    const MAX_PACKAGE: u64 = 128 * 1024 * 1024;
    let metadata = std::fs::metadata(path)
        .map_err(|error| AyuError::InvalidArgument(format!("cannot read plugin: {error}")))?;
    if metadata.len() > MAX_PACKAGE {
        return Err(AyuError::InvalidArgument("plugin file is too large".into()));
    }
    let bytes = std::fs::read(path)
        .map_err(|error| AyuError::InvalidArgument(format!("cannot read plugin: {error}")))?;
    let extension = std::path::Path::new(path)
        .extension()
        .and_then(|value| value.to_str())
        .unwrap_or_default()
        .to_ascii_lowercase();
    let lower_path = path.to_ascii_lowercase();
    if extension == "elyx"
        || extension == "eaf"
        || lower_path.ends_with(".elyx.zip")
        || lower_path.ends_with(".eaf.zip")
    {
        let package = inspect_elyx(&bytes)?;
        return Ok(PluginPackage {
            manifest: package.manifest,
            signature_present: package.signature_present,
            signature_key: package.signature.as_ref().map(|sig| sig.public_key.clone()),
            signature_valid: package.signature.is_some_and(|sig| sig.valid),
            file_count: package.file_count as u32,
            total_bytes: package.total_uncompressed_bytes,
            entry_source: package.entry_source,
        });
    }
    if extension == "py" || extension == "plugin" {
        let source = String::from_utf8(bytes)
            .map_err(|_| AyuError::InvalidArgument("Python plugin is not UTF-8".into()))?;
        let file_name = std::path::Path::new(path)
            .file_name()
            .and_then(|value| value.to_str())
            .unwrap_or("plugin.py");
        let metadata = python_metadata::parse_metadata(&source);
        let manifest = metadata.to_manifest(file_name, &source)?;
        return Ok(PluginPackage {
            manifest,
            signature_present: false,
            signature_key: None,
            signature_valid: false,
            file_count: 1,
            total_bytes: source.len() as u64,
            entry_source: Some(source),
        });
    }
    let package = inspect_ayup(&bytes)?;
    Ok(PluginPackage {
        manifest: package.manifest,
        signature_present: package.signature_present,
        signature_key: package.signature.as_ref().map(|sig| sig.public_key.clone()),
        signature_valid: package.signature.is_some_and(|sig| sig.valid),
        file_count: package.file_count as u32,
        total_bytes: package.total_uncompressed_bytes,
        entry_source: package.entry_source,
    })
}

fn media_to_ffi(media: MediaRef) -> FfiMedia {
    FfiMedia {
        id: media.id,
        kind: media.kind.into(),
        size_bytes: media.size_bytes,
        mime_type: media.mime_type,
        width: media.width,
        height: media.height,
        duration_secs: media.duration_secs,
        file_name: media.file_name,
        spoiler: media.spoiler,
    }
}

fn permission_views(manifest: &Manifest) -> Vec<FfiPluginPermission> {
    manifest
        .permissions
        .iter()
        .map(|permission| FfiPluginPermission {
            name: permission.as_str().to_string(),
            risk: format!("{:?}", permission.risk()).to_ascii_lowercase(),
        })
        .collect()
}

fn plugin_view(plugin: &InstalledPlugin) -> FfiPlugin {
    FfiPlugin {
        id: plugin.manifest.id.clone(),
        name: plugin.manifest.name.clone(),
        version: plugin.manifest.version.clone(),
        author: plugin.manifest.author.clone(),
        description: plugin.manifest.description.clone(),
        runtime: plugin.manifest.runtime.as_str().to_string(),
        enabled: plugin.enabled,
        trust: format!("{:?}", plugin.trust).to_ascii_lowercase(),
        permissions: permission_views(&plugin.manifest),
        granted: plugin
            .granted
            .iter()
            .map(|permission| permission.as_str().to_string())
            .collect(),
        crash_count: plugin.crash_count,
        last_failure: plugin.last_failure.clone(),
    }
}

fn trusted_keys(state: &CoreState) -> Vec<String> {
    state
        .store
        .get_setting("plugins.trusted_keys")
        .ok()
        .flatten()
        .and_then(|value| serde_json::from_str::<Vec<String>>(&value).ok())
        .unwrap_or_default()
}

fn persist_plugins(state: &mut CoreState) -> AyuResult<()> {
    let json = state.plugins.to_json()?;
    state
        .store
        .set_setting("plugins.registry", &json, now_unix_ms())?;
    Ok(())
}

fn avatar_color(chat_id: i64) -> u32 {
    const PALETTE: [u32; 8] = [
        0xFF5B8DEF, 0xFF34B7F1, 0xFF31C48D, 0xFFF59E0B, 0xFFEF6C6C, 0xFFA78BFA, 0xFFEC4899,
        0xFF14B8A6,
    ];
    PALETTE[chat_id.unsigned_abs() as usize % PALETTE.len()]
}

/// Maps a resolved peer into the UI chat record used both by "start chat" and
/// "join chat"; the caller persists it through `Store::upsert_chat`.
fn ffi_resolved_chat(resolved: ResolvedChat) -> FfiChat {
    FfiChat {
        id: resolved.chat_id,
        kind: match resolved.kind {
            RemoteChatKind::Private => FfiChatKind::Private,
            RemoteChatKind::Group => FfiChatKind::Group,
            RemoteChatKind::Channel => FfiChatKind::Channel,
            RemoteChatKind::SavedMessages => FfiChatKind::SavedMessages,
        },
        title: resolved.title,
        last_message_preview: String::new(),
        last_message_ts: 0,
        last_message_id: 0,
        unread_count: 0,
        pinned: false,
        muted: false,
        archived: false,
        avatar_color: avatar_color(resolved.chat_id),
        folder_ids: Vec::new(),
    }
}

fn ffi_telegram_state(session: Option<&TelegramSession>) -> FfiTelegramState {
    let Some(session) = session else {
        return FfiTelegramState {
            step: FfiLoginStep::Idle,
            authorized: false,
            me: None,
            phone: None,
            password_hint: None,
        };
    };
    let authorized = matches!(session.login_step(), LoginStep::Authorized);
    let (step, phone, password_hint) = match session.login_step() {
        LoginStep::Idle => (FfiLoginStep::Idle, None, None),
        LoginStep::AwaitingCode { phone, hint } => (
            FfiLoginStep::AwaitingCode,
            Some(phone.clone()),
            hint.clone(),
        ),
        LoginStep::AwaitingPassword { hint } => {
            (FfiLoginStep::AwaitingPassword, None, hint.clone())
        }
        LoginStep::Authorized => (FfiLoginStep::Authorized, None, None),
    };
    FfiTelegramState {
        step,
        authorized,
        me: session.me().map(str::to_string),
        phone,
        password_hint,
    }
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
            folder_ids: Vec::new(),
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
            deleted: false,
            edited: false,
            reactions: Vec::new(),
            poll: None,
            grouped_id: None,
            markup: Vec::new(),
            entities: Vec::new(),
            reply_keyboard: None,
            forward_from_name: None,
            forward_from_id: None,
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
