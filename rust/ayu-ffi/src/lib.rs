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
    ChatKind, ChatSummary, ContactCard, DiceRoll, EntityKind, FolderSummary, GeoPlace,
    InlineButton, InlineButtonKind, MediaKind, MediaRef, Message, MessageEntity, MessagePage,
    MessageStatus, ReplyButton, ReplyButtonKind, WebPagePreview,
};
use ayu_mtproto::{
    folder_ids_for, LoginStep, MtError, RemoteChatKind, RemotePresence, RemotePrivacy,
    RemoteStickerSet, ResolvedChat, TelegramConfig, TelegramSession, TypingKind,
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

/// Settings written by the dialog sync. `true` only after the cursor reached
/// both the end of the main list and the end of the archive.
const DIALOG_SYNC_COMPLETE_SETTING: &str = "telegram.dialogs.synced";
const DIALOG_SYNC_COMPLETE_AT_SETTING: &str = "telegram.dialogs.synced_at";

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
            MtError::Config(message)
            | MtError::Login(message)
            | MtError::InvalidArgument(message) => AyuError::InvalidArgument(message),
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
    /// Media kind of the last message when it has no text of its own (photo,
    /// video, sticker, voice…). The chat list localises it instead of showing
    /// "No messages yet"; `None` for text and service messages.
    pub last_message_media_kind: Option<FfiMediaKind>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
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
    /// Raw access hash, required to delete the contact without a cached peer.
    pub access_hash: i64,
    /// `false` only for a number that Telegram could not resolve during import:
    /// `user_id` is then zero.
    pub imported: bool,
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

/// Default rights of an ordinary group member plus the signed-in account's
/// role. `false` means the server would reject that action for a plain
/// participant (megagroups restrict members through default banned rights).
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiGroupPermissions {
    pub can_post: bool,
    pub can_send_media: bool,
    pub can_create_polls: bool,
    /// The account is the owner or an administrator of the chat.
    pub is_admin: bool,
}

/// One pending request to join a channel or megagroup.
///
/// Only administrators receive rows: `telegram_join_requests` fails for
/// everybody else instead of returning an empty list, so the UI can hide the
/// section without claiming there is nothing to approve.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiJoinRequest {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    /// Unix seconds of the request.
    pub date: i64,
    /// Message the requester attached, when the invite link asks for one.
    pub bio: Option<String>,
}

/// One entry of the administrator journal of a channel or megagroup.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiAdminLogEntry {
    pub id: i64,
    /// Empty for system events that have no actor.
    pub user_name: String,
    /// Stable snake_case event type; Kotlin humanizes it.
    pub action: String,
    /// Unix seconds of the event.
    pub date: i64,
}

/// One statistic and the same value for the previous period.
#[derive(Debug, Clone, Copy, PartialEq, uniffi::Record)]
pub struct FfiStatValue {
    pub current: f64,
    pub previous: f64,
    /// Change relative to the previous period, in percent; `0` when there is
    /// nothing to compare against.
    pub growth_percent: f64,
}

/// One member of the "top posters" report of a megagroup.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiTopPoster {
    pub user_id: i64,
    /// Empty when the report did not include the user; the UI shows the id.
    pub name: String,
    pub messages: i32,
    pub avg_chars: i32,
}

/// One administrator of the "top admins" report of a megagroup.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiTopAdmin {
    pub user_id: i64,
    /// Empty when the report did not include the user; the UI shows the id.
    pub name: String,
    pub deleted: i32,
    pub kicked: i32,
    pub banned: i32,
}

/// One account of the "top inviters" report of a megagroup.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiTopInviter {
    pub user_id: i64,
    /// Empty when the report did not include the user; the UI shows the id.
    pub name: String,
    pub invited: i32,
}

/// One recent channel post with its interaction counters.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct FfiPostInteractions {
    pub message_id: i64,
    pub views: i32,
    pub shares: i32,
    pub reactions: i32,
}

/// Statistics of a broadcast channel or a megagroup.
///
/// Both reports share the period and the trend shape; fields the chosen report
/// does not carry are `None`/empty.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct FfiChatStats {
    /// `true` for a broadcast channel, `false` for a megagroup.
    pub broadcast: bool,
    /// First day of the reporting period, unix seconds.
    pub period_min_date: i32,
    /// Last day of the reporting period, unix seconds.
    pub period_max_date: i32,
    pub followers: Option<FfiStatValue>,
    pub views_per_post: Option<FfiStatValue>,
    pub shares_per_post: Option<FfiStatValue>,
    pub reactions_per_post: Option<FfiStatValue>,
    /// Subscribers who did not mute the channel, in percent.
    pub enabled_notifications_percent: Option<f64>,
    pub members: Option<FfiStatValue>,
    pub messages: Option<FfiStatValue>,
    pub viewers: Option<FfiStatValue>,
    pub posters: Option<FfiStatValue>,
    pub top_posters: Vec<FfiTopPoster>,
    pub top_admins: Vec<FfiTopAdmin>,
    pub top_inviters: Vec<FfiTopInviter>,
    /// Recent channel posts, newest first.
    pub recent_posts: Vec<FfiPostInteractions>,
}

/// One invite link of a group or channel, as an administrator sees it.
///
/// Only administrators receive rows: list calls fail for everybody else
/// instead of returning an empty list, so the UI can hide the section.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiInviteLink {
    /// Full `https://t.me/...` link.
    pub link: String,
    /// Optional administrator-provided name.
    pub title: Option<String>,
    pub revoked: bool,
    /// The chat's primary link; it can be revoked and replaced, not deleted.
    pub permanent: bool,
    /// Accounts that joined through this link.
    pub usage: i64,
    /// Join cap; `None` means unlimited.
    pub limit: Option<i64>,
    /// Unix seconds after which the link stops working; `None` is forever.
    pub expire_date: Option<i64>,
    /// Display name of the administrator who created the link.
    pub created_by: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiSticker {
    pub id: i64,
    pub emoji: String,
    pub mime_type: String,
    pub animated: bool,
}

/// One cached Telegram custom emoji (premium emoji embedded in text).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiCustomEmojiFile {
    /// Document id from `FfiMessageEntity.document_id`.
    pub document_id: i64,
    /// Path of the cached file on disk.
    pub path: String,
    /// MIME type reported by Telegram; the UI picks the renderer from it.
    pub mime_type: String,
}

impl From<ayu_mtproto::CustomEmojiFile> for FfiCustomEmojiFile {
    fn from(value: ayu_mtproto::CustomEmojiFile) -> Self {
        Self {
            document_id: value.document_id,
            path: value.path,
            mime_type: value.mime_type,
        }
    }
}

/// One track of a Telegram profile's saved music.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMusicTrack {
    pub document_id: i64,
    /// Needed to build the `InputDocument` for save/remove/reorder calls.
    pub access_hash: i64,
    /// Opaque media reference; refreshed by Rust when it expires.
    pub file_reference: Vec<u8>,
    /// Empty when the uploader did not tag the file.
    pub title: String,
    /// Empty when the uploader did not tag the file.
    pub performer: String,
    pub duration_secs: u32,
    pub mime_type: String,
    /// Size in bytes reported by Telegram.
    pub size: i64,
}

impl From<ayu_mtproto::RemoteMusicTrack> for FfiMusicTrack {
    fn from(value: ayu_mtproto::RemoteMusicTrack) -> Self {
        Self {
            document_id: value.document_id,
            access_hash: value.access_hash,
            file_reference: value.file_reference,
            title: value.title,
            performer: value.performer,
            duration_secs: value.duration_secs.max(0) as u32,
            mime_type: value.mime_type,
            size: value.size,
        }
    }
}

/// Portable reference to one saved-music document.
///
/// [after_id] is the document the entry should follow when reordering; `None`
/// moves it to the top of the profile list. It is ignored when removing.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiSavedMusicRef {
    pub document_id: i64,
    pub access_hash: i64,
    pub file_reference: Vec<u8>,
    pub after_id: Option<i64>,
}

/// One page of a profile's saved music.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiSavedMusic {
    /// Total number of tracks on the profile, not just this page.
    pub count: u32,
    pub tracks: Vec<FfiMusicTrack>,
}

/// One sticker set installed on the account.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiStickerSet {
    /// Unsigned on the wire; the full `u64` range is valid.
    pub id: u64,
    /// Opaque hash required to uninstall the set.
    pub access_hash: i64,
    pub title: String,
    pub short_name: String,
    /// Number of stickers in the set.
    pub count: u32,
    /// Position in the installed list; smaller renders first.
    pub sort_order: i64,
    /// A cover thumbnail exists; its bytes are fetched separately.
    pub has_thumb: bool,
    /// The set is archived: installed, but hidden from the main list.
    pub archived: bool,
}

/// One sticker of a previewed set: metadata only, no bytes.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiStickerItem {
    pub id: i64,
    /// Opaque hash needed to download or send this sticker later.
    pub access_hash: i64,
    /// Emoji the sticker is bound to; may be empty.
    pub emoji: String,
    pub mime_type: String,
    pub width: u32,
    pub height: u32,
}

/// A sticker set opened in the preview screen.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiStickerPreview {
    /// Unsigned on the wire; the full `u64` range is valid.
    pub id: u64,
    pub access_hash: i64,
    pub title: String,
    pub short_name: String,
    /// `"regular"`, `"mask"` or `"emoji"`.
    pub set_type: String,
    /// Server-reported size of the whole set.
    pub count: u32,
    pub archived: bool,
    /// At most 120 items, in the server order.
    pub stickers: Vec<FfiStickerItem>,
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
    /// Empty when the account has no bio.
    pub about: String,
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
pub struct FfiProfilePhoto {
    pub id: i64,
    /// Server date in unix seconds.
    pub date: i64,
    /// Absolute path of the cached JPEG thumbnail.
    pub path: String,
    /// Absolute path of the animated avatar video, when Telegram exposes one.
    pub video_path: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiMessageEdit {
    pub text: String,
    pub edited_at: i64,
    /// Attachment that was current before the edit, if any.
    pub media_id: Option<String>,
    /// `MediaKind` code of that attachment, such as `photo`.
    pub media_kind: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiFolder {
    pub id: i64,
    pub title: String,
    pub emoticon: Option<String>,
    pub unread_count: u32,
}

/// Folder definition as stored on the server, with explicit peer membership.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiDialogFolder {
    pub id: i64,
    pub title: String,
    pub emoticon: Option<String>,
    /// Dialog ids this folder always includes.
    pub include_peer_ids: Vec<i64>,
    /// Dialog ids this folder always excludes.
    pub exclude_peer_ids: Vec<i64>,
}

/// Result of one cursor-based dialog sync page.
///
/// `page` is the 1-based page counter since the last cursor reset. `total` is
/// the best-known server count (main list plus archive) when Telegram reported
/// it. `error` is a non-fatal failure that cut the page short; the cursor stays
/// at its last successful position and rows in `applied` were committed.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiDialogSyncPage {
    pub applied: u32,
    pub total: Option<u32>,
    pub exhausted: bool,
    pub page: u32,
    /// The page contained archived dialogs (folder 1).
    pub archived: bool,
    pub error: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiDraft {
    /// Dialog id the draft belongs to (same encoding as every other Ffi chat id).
    pub chat_id: i64,
    /// Composer text exactly as stored on the server.
    pub text: String,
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
    /// Voice/audio waveform as 5-bit amplitudes (`0..=31`), one byte per
    /// sample; empty/absent for kinds and files without one.
    pub waveform: Option<Vec<u8>>,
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
    /// Telegram document id of a custom emoji; `None` for every other kind.
    /// Added last so generated record constructors keep their field order.
    pub document_id: Option<i64>,
}

impl From<MessageEntity> for FfiMessageEntity {
    fn from(value: MessageEntity) -> Self {
        Self {
            kind: value.kind.into(),
            offset: value.offset,
            length: value.length,
            url: value.url,
            document_id: value.document_id,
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
            document_id: value.document_id,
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

/// Phone card shared in a chat (`messageMediaContact`).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiContactCard {
    pub phone: String,
    pub first_name: String,
    pub last_name: String,
    pub user_id: i64,
}

/// Dice throw (`messageMediaDice`): the die emoticon and the rolled value.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiDiceRoll {
    pub emoticon: String,
    pub value: i32,
}

/// Static pin or named place (`messageMediaGeo`/`messageMediaVenue`).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct FfiGeoPlace {
    pub lat: f64,
    pub long: f64,
    pub title: Option<String>,
    pub address: Option<String>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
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
    /// Sender name reported by the server; cached with the message.
    pub sender_name: Option<String>,
    /// Posted on behalf of the group itself by an anonymous administrator.
    pub anonymous_admin: bool,
    /// Link preview of a text message: page title, description, target URL and
    /// site name. All four are `None` when the message carries no preview.
    pub web_title: Option<String>,
    pub web_description: Option<String>,
    pub web_url: Option<String>,
    pub web_site: Option<String>,
    /// Shared phone card, dice throw or static location; at most one is set.
    pub contact: Option<FfiContactCard>,
    pub dice: Option<FfiDiceRoll>,
    pub location: Option<FfiGeoPlace>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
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
    /// Raw `auth.loginToken.token`; pass it back to `telegram_login_qr_poll`
    /// on every poll.
    pub token: Vec<u8>,
    /// `tg://login?token=...` to encode into a QR image. Empty while the
    /// account is moving to another data centre and there is nothing to draw.
    pub url: String,
    /// Unix expiry of `token`; 0 when no code is available.
    pub expires: i64,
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
    /// Send a read receipt after a successful outgoing message; works even
    /// while `hide_read_receipts` is on.
    pub mark_read_after_send: bool,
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
    pub mark_read_after_send: Option<bool>,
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
            last_message_media_kind: value.last_message_media_kind.map(Into::into),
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
            last_message_media_kind: value.last_message_media_kind.map(Into::into),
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

impl From<ContactCard> for FfiContactCard {
    fn from(value: ContactCard) -> Self {
        Self {
            phone: value.phone,
            first_name: value.first_name,
            last_name: value.last_name,
            user_id: value.user_id,
        }
    }
}

impl From<FfiContactCard> for ContactCard {
    fn from(value: FfiContactCard) -> Self {
        Self {
            phone: value.phone,
            first_name: value.first_name,
            last_name: value.last_name,
            user_id: value.user_id,
        }
    }
}

impl From<DiceRoll> for FfiDiceRoll {
    fn from(value: DiceRoll) -> Self {
        Self {
            emoticon: value.emoticon,
            value: value.value,
        }
    }
}

impl From<FfiDiceRoll> for DiceRoll {
    fn from(value: FfiDiceRoll) -> Self {
        Self {
            emoticon: value.emoticon,
            value: value.value,
        }
    }
}

impl From<GeoPlace> for FfiGeoPlace {
    fn from(value: GeoPlace) -> Self {
        Self {
            lat: value.lat,
            long: value.long,
            title: value.title,
            address: value.address,
        }
    }
}

impl From<FfiGeoPlace> for GeoPlace {
    fn from(value: FfiGeoPlace) -> Self {
        Self {
            lat: value.lat,
            long: value.long,
            title: value.title,
            address: value.address,
        }
    }
}

impl From<Message> for FfiMessage {
    fn from(value: Message) -> Self {
        let (web_title, web_description, web_url, web_site) = web_page_fields(value.web_page);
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
                waveform: media.waveform,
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
            sender_name: value.sender_name,
            // Storage does not persist the anonymous-author flag: the cached
            // row cannot distinguish a group author from a member.
            anonymous_admin: false,
            web_title,
            web_description,
            web_url,
            web_site,
            contact: value.contact.map(Into::into),
            dice: value.dice.map(Into::into),
            location: value.location.map(Into::into),
        }
    }
}

impl From<FfiMessage> for Message {
    fn from(value: FfiMessage) -> Self {
        let web_page = web_page_from_fields(
            value.web_title,
            value.web_description,
            value.web_url,
            value.web_site,
        );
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
                waveform: media.waveform,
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
            sender_name: value.sender_name,
            web_page,
            contact: value.contact.map(Into::into),
            dice: value.dice.map(Into::into),
            location: value.location.map(Into::into),
        }
    }
}

/// Maps the session's permission snapshot into the FFI record.
impl From<ayu_mtproto::RemoteGroupPermissions> for FfiGroupPermissions {
    fn from(value: ayu_mtproto::RemoteGroupPermissions) -> Self {
        Self {
            can_post: value.can_post,
            can_send_media: value.can_send_media,
            can_create_polls: value.can_create_polls,
            is_admin: value.is_admin,
        }
    }
}

impl From<ayu_mtproto::RemoteJoinRequest> for FfiJoinRequest {
    fn from(value: ayu_mtproto::RemoteJoinRequest) -> Self {
        Self {
            user_id: value.user_id,
            name: value.name,
            username: value.username,
            date: value.date,
            bio: value.bio,
        }
    }
}

impl From<ayu_mtproto::RemoteAdminLogEntry> for FfiAdminLogEntry {
    fn from(value: ayu_mtproto::RemoteAdminLogEntry) -> Self {
        Self {
            id: value.id,
            user_name: value.user_name,
            action: value.action,
            date: value.date,
        }
    }
}

impl From<ayu_mtproto::RemoteInviteLink> for FfiInviteLink {
    fn from(value: ayu_mtproto::RemoteInviteLink) -> Self {
        Self {
            link: value.link,
            title: value.title,
            revoked: value.revoked,
            permanent: value.permanent,
            usage: value.usage,
            limit: value.limit,
            expire_date: value.expire_date,
            created_by: value.created_by,
        }
    }
}

impl From<ayu_mtproto::RemoteStatValue> for FfiStatValue {
    fn from(value: ayu_mtproto::RemoteStatValue) -> Self {
        Self {
            current: value.current,
            previous: value.previous,
            growth_percent: value.growth_percent(),
        }
    }
}

impl From<ayu_mtproto::RemoteTopPoster> for FfiTopPoster {
    fn from(value: ayu_mtproto::RemoteTopPoster) -> Self {
        Self {
            user_id: value.user_id,
            name: value.name,
            messages: value.messages,
            avg_chars: value.avg_chars,
        }
    }
}

impl From<ayu_mtproto::RemoteTopAdmin> for FfiTopAdmin {
    fn from(value: ayu_mtproto::RemoteTopAdmin) -> Self {
        Self {
            user_id: value.user_id,
            name: value.name,
            deleted: value.deleted,
            kicked: value.kicked,
            banned: value.banned,
        }
    }
}

impl From<ayu_mtproto::RemoteTopInviter> for FfiTopInviter {
    fn from(value: ayu_mtproto::RemoteTopInviter) -> Self {
        Self {
            user_id: value.user_id,
            name: value.name,
            invited: value.invited,
        }
    }
}

impl From<ayu_mtproto::RemotePostInteractions> for FfiPostInteractions {
    fn from(value: ayu_mtproto::RemotePostInteractions) -> Self {
        Self {
            message_id: value.message_id,
            views: value.views,
            shares: value.shares,
            reactions: value.reactions,
        }
    }
}

impl From<ayu_mtproto::RemoteChatStats> for FfiChatStats {
    fn from(value: ayu_mtproto::RemoteChatStats) -> Self {
        Self {
            broadcast: value.broadcast,
            period_min_date: value.period_min_date,
            period_max_date: value.period_max_date,
            followers: value.followers.map(Into::into),
            views_per_post: value.views_per_post.map(Into::into),
            shares_per_post: value.shares_per_post.map(Into::into),
            reactions_per_post: value.reactions_per_post.map(Into::into),
            enabled_notifications_percent: value.enabled_notifications_percent,
            members: value.members.map(Into::into),
            messages: value.messages.map(Into::into),
            viewers: value.viewers.map(Into::into),
            posters: value.posters.map(Into::into),
            top_posters: value.top_posters.into_iter().map(Into::into).collect(),
            top_admins: value.top_admins.into_iter().map(Into::into).collect(),
            top_inviters: value.top_inviters.into_iter().map(Into::into).collect(),
            recent_posts: value.recent_posts.into_iter().map(Into::into).collect(),
        }
    }
}

/// Splits a preview into the four flat FFI fields; `None` yields all-`None`.
fn web_page_fields(
    web: Option<WebPagePreview>,
) -> (
    Option<String>,
    Option<String>,
    Option<String>,
    Option<String>,
) {
    match web {
        Some(web) => (web.title, web.description, web.url, web.site_name),
        None => (None, None, None, None),
    }
}

/// Rebuilds a preview from the flat FFI fields. An all-`None` row means the
/// message never had a preview rather than an empty one.
fn web_page_from_fields(
    title: Option<String>,
    description: Option<String>,
    url: Option<String>,
    site_name: Option<String>,
) -> Option<WebPagePreview> {
    if title.is_none() && description.is_none() && url.is_none() && site_name.is_none() {
        return None;
    }
    Some(WebPagePreview {
        title,
        description,
        url,
        site_name,
    })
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
            mark_read_after_send: value.mark_read_after_send,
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
    /// Read-event counters, bumped only after the update is applied to SQLite.
    read_sequences: std::collections::BTreeMap<i64, u64>,
}

/// The single Rust object held by Android. All methods lock one mutex; calls
/// are short. The lock is never held across network I/O (there is no network
/// I/O in this crate).
#[derive(uniffi::Object)]
pub struct AyuCore {
    state: Mutex<CoreState>,
    telegram: Mutex<Option<TelegramSession>>,
    /// Serializes the whole open/connect path; `telegram` alone is taken only
    /// after the session exists, so two callers could otherwise open the same
    /// file concurrently.
    telegram_open: Mutex<()>,
    /// Non-fatal problems from the last sync (folder/pin fetch failures), drained
    /// by the UI so a partially degraded sync is visible in diagnostics.
    sync_warnings: Mutex<Vec<String>>,
    /// Optional Kotlin listener called after read updates are committed.
    update_listener: Mutex<Option<Box<dyn UpdateListener>>>,
}

/// Event sink for read-history updates. Called on the Rust update thread after
/// SQLite has been updated; the Kotlin implementation only publishes the chat
/// id into a `SharedFlow`.
#[uniffi::export(callback_interface)]
pub trait UpdateListener: Send + Sync {
    fn on_read_update(&self, chat_id: i64);
    fn on_message_update(&self, chat_id: i64);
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
                read_sequences: std::collections::BTreeMap::new(),
            }),
            telegram: Mutex::new(None),
            telegram_open: Mutex::new(()),
            sync_warnings: Mutex::new(Vec::new()),
            update_listener: Mutex::new(None),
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

    /// Keyset page of non-pinned dialogs below the supplied stable position.
    pub fn list_dialogs_after(
        &self,
        archived: bool,
        last_message_ts: i64,
        last_message_id: i64,
        id: i64,
        limit: u32,
    ) -> AyuResult<Vec<FfiChat>> {
        let state = self.lock();
        let cursor = ayu_storage::store::DialogCursor {
            last_message_ts,
            last_message_id,
            id,
        };
        Ok(state
            .store
            .list_dialogs_after(archived, cursor, limit)?
            .into_iter()
            .map(FfiChat::from)
            .collect())
    }

    /// Local dialog search over the whole SQLite cache, not just the loaded
    /// chat-list page. Used by the chat list while the server sync is running.
    pub fn search_dialogs(
        &self,
        query: String,
        archived: bool,
        limit: u32,
    ) -> AyuResult<Vec<FfiChat>> {
        let state = self.lock();
        Ok(state
            .store
            .search_dialogs(&query, archived, limit.clamp(1, 200) as u16)?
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

    /// Previous revisions of one edited message, oldest first.
    pub fn message_edits(&self, chat_id: i64, message_id: i64) -> AyuResult<Vec<FfiMessageEdit>> {
        let state = self.lock();
        Ok(state
            .store
            .message_revisions(chat_id, message_id)?
            .into_iter()
            .map(|revision| FfiMessageEdit {
                text: revision.text,
                edited_at: revision.edited_at,
                media_id: revision.media_id,
                media_kind: revision.media_kind,
            })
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
        let _open_guard = self
            .telegram_open
            .lock()
            .map_err(|_| AyuError::InvalidArgument("telegram open lock poisoned".into()))?;
        let proxy_url = self
            .lock()
            .store
            .get_setting("network.proxy_url")?
            .filter(|value| !value.is_empty());
        let session = TelegramSession::connect(
            TelegramConfig::new(api_id, api_hash, session_path).with_proxy(proxy_url),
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

    /// Starts (or refreshes) the QR ("link desktop device") login and returns
    /// the code to draw. The UI calls it once and again shortly before
    /// `expires`; repeated calls inside the token's lifetime return the same
    /// payload without a network round.
    pub fn telegram_login_qr_start(&self) -> AyuResult<FfiQrLogin> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        if session.is_authorized()? {
            return Ok(FfiQrLogin {
                token: Vec::new(),
                url: String::new(),
                expires: 0,
            });
        }
        match session.export_login_token(Vec::new()) {
            Ok(token) => Ok(FfiQrLogin {
                token: token.token,
                url: token.url,
                expires: token.expires_at,
            }),
            // A DC migration owns the login; the next poll finishes the import,
            // so there is no code to show yet.
            Err(MtError::QrMigrate { .. }) => Ok(FfiQrLogin {
                token: Vec::new(),
                url: String::new(),
                expires: 0,
            }),
            Err(error) => Err(error.into()),
        }
    }

    /// One poll of the QR login: `"waiting"`, `"success"`, `"migrate:<dc>"`,
    /// `"password"` or `"expired"`. The UI polls every ~2 seconds while the
    /// code is on screen.
    pub fn telegram_login_qr_poll(&self, token: Vec<u8>) -> AyuResult<String> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        match session.poll_login_token(&token) {
            Ok(status) => Ok(status.code()),
            Err(MtError::QrMigrate { dc_id }) => Ok(format!("migrate:{dc_id}")),
            Err(error) => Err(error.into()),
        }
    }

    /// Accepts a login code on the signed-in device (`auth.acceptLoginToken`).
    /// The app shows codes instead of reading them, so this is currently only
    /// used by tooling and a future manual-token entry.
    pub fn telegram_login_qr_accept(&self, token: Vec<u8>) -> AyuResult<FfiTelegramState> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.accept_login_token(&token)?;
        Ok(ffi_telegram_state(Some(session)))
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

    /// Pulls dialogs and their last messages into SQLite in cursor-based pages.
    ///
    /// Legacy compatibility entry point: it restarts the cursor and walks every
    /// page, so a 1000-dialog account is no longer silently cut at `limit` or
    /// 500. New UI code calls [`AyuCore::telegram_sync_dialog_page`] instead.
    pub fn telegram_sync_dialogs(&self, limit: u32) -> AyuResult<u32> {
        self.telegram_reset_dialog_sync()?;
        let mut applied = 0u32;
        loop {
            let page = self.telegram_sync_dialog_page(limit)?;
            applied = applied.saturating_add(page.applied);
            if let Some(error) = page.error {
                return Err(AyuError::Network(error));
            }
            if page.exhausted {
                break;
            }
            // A page with no rows and no end marker would loop forever; stop
            // and let the next attempt continue from the preserved cursor.
            if page.applied == 0 {
                break;
            }
        }
        Ok(applied)
    }

    /// One cursor-based dialog page applied to SQLite in a single transaction.
    ///
    /// The main list is paged through grammers' `DialogIter`; the archive is
    /// paged with raw `messages.getDialogs` offsets. Consecutive calls never
    /// re-request a page. Folder definitions and the pinned order are fetched
    /// once per cycle (first page) and reused by every later page, so folder
    /// membership is resolved for all dialogs, not just the first 100.
    pub fn telegram_sync_dialog_page(&self, limit: u32) -> AyuResult<FfiDialogSyncPage> {
        let (page, folders, pinned) = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            let page = session.fetch_dialog_page(limit.clamp(1, 500) as usize)?;
            let mut folders = session
                .cached_dialog_folders()
                .map(|folders| folders.to_vec());
            let mut pinned = Vec::new();
            if page.page <= 1 {
                folders = match session.fetch_folders() {
                    Ok(folders) => Some(folders),
                    Err(error) => {
                        self.warn(format!("dialog folders: {error}"));
                        None
                    }
                };
                pinned = match session.fetch_pinned_order() {
                    Ok(order) => order,
                    Err(error) => {
                        self.warn(format!("pinned order: {error}"));
                        Vec::new()
                    }
                };
                session.cache_dialog_folders(folders.clone());
            }
            (page, folders, pinned)
        };
        let mut state = self.lock();
        let now = now_unix_ms();
        if page.page <= 1 {
            state
                .store
                .set_setting(DIALOG_SYNC_COMPLETE_SETTING, "false", now)?;
        }
        let applied =
            apply_dialog_page_rows(&mut state, &page.dialogs, folders.as_deref(), &pinned)?;
        if page.exhausted {
            state
                .store
                .set_setting(DIALOG_SYNC_COMPLETE_SETTING, "true", now)?;
            state
                .store
                .set_setting(DIALOG_SYNC_COMPLETE_AT_SETTING, &now.to_string(), now)?;
        }
        Ok(FfiDialogSyncPage {
            applied,
            total: page.total,
            exhausted: page.exhausted,
            page: page.page,
            archived: page.archived,
            error: page.error,
        })
    }

    /// One-off newest page for the periodic reconcile pass. It uses a temporary
    /// iterator and leaves the full-sync cursor untouched, so a completed
    /// 1000-dialog account is not traversed again every 60 seconds.
    pub fn telegram_reconcile_dialog_page(&self, limit: u32) -> AyuResult<FfiDialogSyncPage> {
        let (page, folders, pinned) = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            let page = session.fetch_dialog_reconcile_page(limit.clamp(1, 500) as usize)?;
            let folders = match session.fetch_folders() {
                Ok(folders) => Some(folders),
                Err(error) => {
                    self.warn(format!("dialog folders: {error}"));
                    None
                }
            };
            let pinned = match session.fetch_pinned_order() {
                Ok(order) => order,
                Err(error) => {
                    self.warn(format!("pinned order: {error}"));
                    Vec::new()
                }
            };
            session.cache_dialog_folders(folders.clone());
            (page, folders, pinned)
        };
        let mut state = self.lock();
        let applied =
            apply_dialog_page_rows(&mut state, &page.dialogs, folders.as_deref(), &pinned)?;
        Ok(FfiDialogSyncPage {
            applied,
            total: page.total,
            exhausted: page.exhausted,
            page: page.page,
            archived: page.archived,
            error: page.error,
        })
    }

    /// Drops the cursor and marks the synchronized flag false. The next page
    /// call starts a fresh full traversal.
    pub fn telegram_reset_dialog_sync(&self) -> AyuResult<()> {
        {
            let mut guard = self.lock_telegram();
            if let Some(session) = guard.as_mut() {
                session.reset_dialog_sync();
            }
        }
        let mut state = self.lock();
        state
            .store
            .set_setting(DIALOG_SYNC_COMPLETE_SETTING, "false", now_unix_ms())?;
        Ok(())
    }

    /// Progress of the running full sync without a network call. `applied` is
    /// always 0; `page`/`total`/`exhausted` come from the session cursor.
    pub fn telegram_dialog_sync_state(&self) -> AyuResult<FfiDialogSyncPage> {
        let (total, exhausted, page) = {
            let guard = self.lock_telegram();
            match guard.as_ref() {
                Some(session) => session.dialog_sync_progress(),
                None => (None, false, 0),
            }
        };
        Ok(FfiDialogSyncPage {
            applied: 0,
            total,
            exhausted,
            page,
            archived: false,
            error: None,
        })
    }

    /// Folder definitions straight from the server, including which chats each
    /// folder includes and excludes. Unlike [`AyuCore::folders`], this reads
    /// `messages.getDialogFilters` instead of the local cache, so the editor
    /// always starts from the account's current rule set.
    pub fn telegram_dialog_folders(&self) -> AyuResult<Vec<FfiDialogFolder>> {
        let folders = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.fetch_folders()?
        };
        Ok(folders
            .into_iter()
            .map(|folder| FfiDialogFolder {
                id: folder.id,
                title: folder.title,
                emoticon: folder.emoticon,
                include_peer_ids: folder.include_peers,
                exclude_peer_ids: folder.exclude_peers,
            })
            .collect())
    }

    /// Creates a folder (`id == 0`) or updates an existing one and returns the
    /// saved id. Folder 0 (All chats) and the archive are rejected.
    pub fn telegram_save_folder(
        &self,
        id: i64,
        title: String,
        emoticon: Option<String>,
        include_ids: Vec<i64>,
        exclude_ids: Vec<i64>,
    ) -> AyuResult<i64> {
        let (saved, folders) = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            let saved = session.save_folder(ayu_mtproto::FolderDraft {
                id,
                title,
                emoticon,
                include_peers: include_ids,
                exclude_peers: exclude_ids,
            })?;
            // A fresh definition list keeps the tab strip correct without
            // waiting for the next full dialog sync.
            (saved, session.fetch_folders())
        };
        match folders {
            Ok(folders) => {
                let mut state = self.lock();
                replace_folder_rows(&mut state, &folders)?;
            }
            Err(error) => self.warn(format!("dialog folders: {error}")),
        }
        Ok(saved)
    }

    /// Deletes a dialog folder and refreshes the cached definitions.
    pub fn telegram_delete_folder(&self, id: i64) -> AyuResult<()> {
        let folders = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.delete_folder(id)?;
            session.fetch_folders()
        };
        match folders {
            Ok(folders) => {
                let mut state = self.lock();
                replace_folder_rows(&mut state, &folders)?;
            }
            Err(error) => self.warn(format!("dialog folders: {error}")),
        }
        Ok(())
    }

    /// Saves the composer draft of [chat_id] on Telegram. An empty [text]
    /// removes it. Returns the server verdict.
    ///
    /// On success the local draft setting is updated too, so the chat list and
    /// the next open of the conversation see the text without waiting for
    /// `messages.getAllDrafts`. The local copy keeps the text as given; Telegram
    /// itself stores at most 4096 code points.
    pub fn telegram_save_draft(&self, chat_id: i64, text: String) -> AyuResult<bool> {
        let saved = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.save_draft(chat_id, &text)?
        };
        if saved {
            let key = format!("draft.{chat_id}");
            let mut state = self.lock();
            let current = state.store.get_setting(&key)?;
            // A newer keystroke may have replaced the local draft while the
            // request was in flight; the mirror must never move it backwards.
            // The composer stores a trimmed copy, so compare both forms.
            let superseded = current.as_deref().is_some_and(|local| {
                !local.is_empty() && local != text && local != text.trim_end()
            });
            if !superseded {
                state.store.set_setting(&key, &text, now_unix_ms())?;
            }
        }
        Ok(saved)
    }

    /// Cloud drafts of the account (`messages.getAllDrafts`), without empty
    /// entries and capped at the core limit. Reads the server only: the local
    /// draft settings are not overwritten, so an unsent local edit stays
    /// authoritative on this device.
    pub fn telegram_drafts(&self) -> AyuResult<Vec<FfiDraft>> {
        let drafts = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.fetch_drafts()?
        };
        Ok(drafts
            .into_iter()
            .map(|(chat_id, text)| FfiDraft { chat_id, text })
            .collect())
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
        self.apply_remote_updates(updates)
    }

    /// Number of read updates applied for a chat since this process started.
    /// Cheap enough to poll with the typing indicator.
    pub fn telegram_read_sequence(&self, chat_id: i64) -> AyuResult<u64> {
        Ok(self
            .lock()
            .read_sequences
            .get(&chat_id)
            .copied()
            .unwrap_or(0))
    }

    /// Registers the UI event sink. The callback fires after the read update is
    /// persisted, so a collector that reads SQLite immediately sees new state.
    pub fn set_update_listener(&self, listener: Option<Box<dyn UpdateListener>>) {
        *self
            .update_listener
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner()) = listener;
    }

    /// Marks the chat read up to `message_id` unconditionally.
    ///
    /// This is the explicit "Read until" action: it sends the receipt even when
    /// Ghost Mode hides ordinary reads, and records that decision in the audit
    /// log so the trail stays complete.
    pub fn telegram_read_until(&self, chat_id: i64, message_id: i64) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.read_until(chat_id, message_id)?;
        drop(guard);
        // Recorded only after the server accepted the receipt, so the audit log
        // never claims an action that did not happen.
        {
            let mut state = self.lock();
            let now = now_unix_ms();
            state
                .audit
                .record(now, OutboundAction::ReadHistory, Decision::Allow);
        }
        Ok(true)
    }

    /// Moves a chat into the archive or back to the main list on the server.
    pub fn telegram_set_archived(&self, chat_id: i64, archived: bool) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.set_archived(chat_id, archived)?;
        Ok(true)
    }

    /// Sets or clears Telegram's server-side "mark as unread" dialog flag.
    ///
    /// The cache has no separate unread-mark column, so the local counter
    /// mirrors the flag as one unread message (`0` when it is cleared). A later
    /// dialog sync reads `unread_mark` back into the same counter, so the badge
    /// survives while the flag is set and disappears once the chat is opened.
    pub fn telegram_set_dialog_unread(&self, peer_id: i64, unread: bool) -> AyuResult<bool> {
        {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.set_dialog_unread(peer_id, unread)?;
        }
        let mut state = self.lock();
        state
            .store
            .set_unread(peer_id, if unread { 1 } else { 0 })?;
        Ok(true)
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

    /// Read-only page of a profile's saved music. `user_id = 0` asks about the
    /// signed-in account. Mutations go through [`Self::telegram_save_music`].
    pub fn telegram_saved_music(
        &self,
        user_id: i64,
        offset: i32,
        limit: i32,
    ) -> AyuResult<FfiSavedMusic> {
        let page = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.saved_music(user_id, offset, limit)?
        };
        Ok(FfiSavedMusic {
            count: page.count.max(0) as u32,
            tracks: page.tracks.into_iter().map(FfiMusicTrack::from).collect(),
        })
    }

    /// Adds, removes or reorders a song on the signed-in account's profile
    /// (`account.saveMusic`). A stale file reference is refreshed inside Rust
    /// and retried once.
    pub fn telegram_save_music(&self, reference: FfiSavedMusicRef, unsave: bool) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.save_music(
            reference.document_id,
            reference.access_hash,
            &reference.file_reference,
            unsave,
            reference.after_id,
        )?)
    }

    /// Downloads one track returned by [`Self::telegram_saved_music`].
    pub fn telegram_download_saved_music(&self, document_id: i64, path: String) -> AyuResult<u64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.download_saved_music(document_id, std::path::Path::new(&path))?)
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

    /// Replies to a story with a plain text message. Telegram delivers it as a
    /// normal `messages.sendMessage` carrying `InputReplyToStory`, so the reply
    /// appears in the author's chat. Returns `true` once the server accepted it.
    pub fn telegram_reply_to_story(
        &self,
        peer_id: i64,
        story_id: i64,
        text: String,
    ) -> AyuResult<bool> {
        if text.trim().is_empty() {
            return Err(AyuError::InvalidArgument("message text is empty".into()));
        }
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.reply_to_story(peer_id, story_id, &text)?;
        Ok(true)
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

    /// Publishes a story on the signed-in account and returns its server id.
    /// `kind` is `photo` or `video`, `privacy` is `everyone` or `contacts`.
    pub fn telegram_post_story(
        &self,
        kind: String,
        path: String,
        caption: String,
        privacy: String,
    ) -> AyuResult<i64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.post_story(&kind, std::path::Path::new(&path), &caption, &privacy)?)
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

    /// Downloads Telegram custom emoji documents into `directory`.
    ///
    /// The session deduplicates ids, drops non-positive values and clamps the
    /// batch to 200. Cached files are reused; a missing document or a failed
    /// download is skipped instead of failing the whole call.
    pub fn telegram_load_custom_emoji(
        &self,
        document_ids: Vec<i64>,
        directory: String,
    ) -> AyuResult<Vec<FfiCustomEmojiFile>> {
        let files = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.load_custom_emoji(&document_ids, std::path::Path::new(&directory))?
        };
        Ok(files.into_iter().map(FfiCustomEmojiFile::from).collect())
    }

    /// Installed regular sticker sets in display order, from
    /// `messages.getAllStickers`.
    pub fn telegram_sticker_sets(&self) -> AyuResult<Vec<FfiStickerSet>> {
        let sets = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.installed_sticker_sets()?
        };
        Ok(sets.into_iter().map(ffi_sticker_set).collect())
    }

    /// Uninstalls one sticker set. Repeating the call is harmless.
    pub fn telegram_uninstall_sticker_set(&self, id: u64, access_hash: i64) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.uninstall_sticker_set(id, access_hash)?)
    }

    /// Stores the display order of the installed regular sticker sets.
    /// `ids` must be non-empty and contain every id at most once.
    pub fn telegram_reorder_sticker_sets(&self, ids: Vec<u64>) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.reorder_sticker_sets(&ids)?)
    }

    /// Loads one sticker set for the preview grid. Only metadata is returned;
    /// preview bytes are fetched separately through the sticker download call.
    pub fn telegram_sticker_set_preview(
        &self,
        id: u64,
        access_hash: i64,
    ) -> AyuResult<FfiStickerPreview> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(ffi_sticker_preview(
            session.sticker_set_preview(id, access_hash)?,
        ))
    }

    /// Loads one public sticker set for the preview grid by its short name.
    ///
    /// `short_name` may be a bare name (`fluffy_cats`) or a link
    /// (`t.me/addstickers/fluffy_cats`, `https://t.me/addstickers/fluffy_cats`,
    /// `tg://addstickers?set=fluffy_cats`). Only metadata is returned; preview
    /// bytes are fetched separately through the sticker download call.
    pub fn telegram_sticker_set_preview_by_name(
        &self,
        short_name: String,
    ) -> AyuResult<FfiStickerPreview> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(ffi_sticker_preview(
            session.sticker_set_preview_by_name(&short_name)?,
        ))
    }

    /// Installs one sticker set, optionally into the archived list.
    pub fn telegram_install_sticker_set(
        &self,
        id: u64,
        access_hash: i64,
        archived: bool,
    ) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.install_sticker_set(id, access_hash, archived)?)
    }

    pub fn telegram_download_sticker_thumb(&self, sticker_id: i64, path: String) -> AyuResult<u64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.download_sticker_thumb(sticker_id, std::path::Path::new(&path))?)
    }

    /// Downloads the full sticker document (animated TGS/WebM or static image).
    pub fn telegram_download_sticker_file(&self, sticker_id: i64, path: String) -> AyuResult<u64> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.download_sticker_file(sticker_id, std::path::Path::new(&path))?)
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
        Ok(contacts.into_iter().map(ffi_saved_contact).collect())
    }

    /// Contacts matching `query` by name or username. An empty query returns
    /// the whole saved list, so the screen can reuse one call.
    pub fn telegram_search_contacts(&self, query: String) -> AyuResult<Vec<FfiContact>> {
        let contacts = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.search_contacts(&query)?
        };
        Ok(contacts.into_iter().map(ffi_saved_contact).collect())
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

    /// Whether the signed-in account may post a new message to this chat.
    pub fn telegram_can_post(&self, chat_id: i64) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.can_post(chat_id)?)
    }

    /// Default member rights of a group plus the account's own admin flag.
    pub fn telegram_group_permissions(&self, chat_id: i64) -> AyuResult<FfiGroupPermissions> {
        let permissions = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.group_permissions(chat_id)?
        };
        Ok(permissions.into())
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

    /// Removes a chat from the list (users keep a revoked-history delete, groups
    /// and channels are left) and drops the local row.
    pub fn telegram_delete_dialog(&self, chat_id: i64) -> AyuResult<bool> {
        {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.delete_dialog(chat_id)?;
        }
        let mut state = self.lock();
        state.store.delete_chat(chat_id)?;
        Ok(true)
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

    /// All invite links of a group or channel: active rows first, revoked rows
    /// after them. Fails for accounts without invite-management rights.
    pub fn telegram_exported_invites(&self, chat_id: i64) -> AyuResult<Vec<FfiInviteLink>> {
        let links = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.exported_invites(chat_id)?
        };
        Ok(links.into_iter().map(Into::into).collect())
    }

    /// Creates an invite link with an optional name, lifetime and usage cap.
    ///
    /// Zero or negative `expire_seconds`/`usage_limit` mean "no limit", matching
    /// the create dialog; a blank title is omitted by the core.
    pub fn telegram_create_invite_link(
        &self,
        chat_id: i64,
        title: String,
        expire_seconds: Option<i64>,
        usage_limit: Option<i64>,
    ) -> AyuResult<FfiInviteLink> {
        let link = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.create_invite_link(chat_id, &title, expire_seconds, usage_limit)?
        };
        Ok(link.into())
    }

    /// Revokes one invite link and returns its new revoked state.
    pub fn telegram_revoke_invite_link(
        &self,
        chat_id: i64,
        link: String,
    ) -> AyuResult<FfiInviteLink> {
        let link = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.revoke_invite_link(chat_id, &link)?
        };
        Ok(link.into())
    }

    /// Removes a revoked invite link from the chat's list.
    pub fn telegram_delete_revoked_invite(&self, chat_id: i64, link: String) -> AyuResult<()> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.delete_revoked_invite(chat_id, &link)?;
        Ok(())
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

    /// Renames a group or channel and, when [about] is not blank, replaces its
    /// description. Returns `true` on success; a server-side permission error
    /// (for example `CHAT_ADMIN_REQUIRED`) reaches the caller unchanged.
    pub fn telegram_update_chat_info(
        &self,
        chat_id: i64,
        title: String,
        about: String,
    ) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        session.update_chat_info(chat_id, &title, &about)?;
        drop(guard);
        let mut state = self.lock();
        if let Some(chat) = state.store.chat(chat_id)? {
            let mut updated = chat.clone();
            updated.title = title.trim().to_string();
            state.store.upsert_chat(&updated, now_unix_ms())?;
        }
        Ok(true)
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

    /// Pending join requests of a channel or megagroup.
    ///
    /// Fails for accounts without the `invite_users` admin right: the caller
    /// must treat the error as "section unavailable", not "no requests".
    pub fn telegram_join_requests(&self, chat_id: i64) -> AyuResult<Vec<FfiJoinRequest>> {
        let requests = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.join_requests(chat_id)?
        };
        Ok(requests.into_iter().map(Into::into).collect())
    }

    /// Approves (`true`) or declines (`false`) one pending join request.
    ///
    /// Returns `false` when the request is no longer pending, which happens
    /// when another administrator handled it first.
    pub fn telegram_resolve_join_request(
        &self,
        chat_id: i64,
        user_id: i64,
        approve: bool,
    ) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.resolve_join_request(chat_id, user_id, approve)?)
    }

    /// The last 50 administrator actions of a channel or megagroup, newest
    /// first. Fails for non-admins so the UI hides the journal.
    pub fn telegram_admin_log(&self, chat_id: i64) -> AyuResult<Vec<FfiAdminLogEntry>> {
        let entries = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.admin_log(chat_id)?
        };
        Ok(entries.into_iter().map(Into::into).collect())
    }

    /// Statistics of a channel or megagroup.
    ///
    /// Telegram only serves these reports to administrators; everybody else
    /// gets `CHAT_ADMIN_REQUIRED`, surfaced as a network error so the UI hides
    /// the section instead of showing zeros. Private chats and basic groups are
    /// rejected as an invalid argument.
    pub fn telegram_chat_stats(&self, chat_id: i64) -> AyuResult<FfiChatStats> {
        let stats = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.chat_stats(chat_id)?
        };
        Ok(stats.into())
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
            last_message_media_kind: None,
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

    /// Deletes every message up to and including `max_id` on the server and in
    /// the local cache. The server call revokes the messages for everyone where
    /// Telegram allows it.
    pub fn telegram_delete_history(&self, chat_id: i64, max_id: i64) -> AyuResult<()> {
        if max_id <= 0 {
            return Err(AyuError::InvalidArgument(
                "max_id must be a positive message id".into(),
            ));
        }
        {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.delete_history_until(chat_id, max_id)?;
        }
        let mut state = self.lock();
        state.store.delete_messages_until(chat_id, max_id)?;
        Ok(())
    }

    /// Imports a phone number into the contact list through
    /// `contacts.importContacts` and returns the matched Telegram user.
    ///
    /// The result has `imported = false` and `user_id = 0` when the number has
    /// no Telegram account; the caller should show that instead of adding a row.
    pub fn telegram_add_contact(
        &self,
        phone: String,
        first_name: String,
        last_name: String,
    ) -> AyuResult<FfiContact> {
        let contact = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.add_contact(&phone, &first_name, &last_name)?
        };
        Ok(FfiContact {
            user_id: contact.user_id,
            name: contact.name,
            username: contact.username,
            phone: contact.phone,
            access_hash: contact.access_hash,
            imported: contact.imported,
        })
    }

    /// Adds an already resolved peer to the contact list (profile screen).
    pub fn telegram_add_contact_for_user(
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
        session.add_contact_for_user(chat_id, &first_name, &last_name, &phone)?;
        Ok(())
    }

    /// Removes a user from the contact list. `access_hash` comes from
    /// [`FfiContact`]; zero falls back to the peer cache. Returns `true` after
    /// the server confirms the call.
    pub fn telegram_delete_contact(&self, user_id: i64, access_hash: i64) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.delete_contact(user_id, access_hash)?)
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
            last_message_media_kind: None,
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
            last_message_media_kind: None,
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

    /// Uploads a JPEG/PNG/WebP file as the account's profile photo. The file is
    /// validated (existence, size, extension) before anything is sent.
    pub fn telegram_set_own_photo(&self, path: String) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.set_own_photo(std::path::Path::new(&path))?)
    }

    /// Uploads a JPEG/PNG/WebP file as a group's or channel's photo. The server
    /// checks the admin right and returns its error unchanged.
    pub fn telegram_set_chat_photo(&self, chat_id: i64, path: String) -> AyuResult<bool> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.set_chat_photo(chat_id, std::path::Path::new(&path))?)
    }

    /// Changes the signed-in account's username; `None` clears it. Returns the
    /// username that is now set (also `None` when cleared).
    pub fn telegram_update_username(&self, username: Option<String>) -> AyuResult<Option<String>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session.update_username(username)?)
    }

    /// Name, username, phone and bio of the signed-in account.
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
            about: profile.about,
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

    /// Historical profile pictures of a user, newest first, downloaded into
    /// `destination_dir`. Fails for groups and channels.
    pub fn telegram_user_photos(
        &self,
        user_id: i64,
        offset: u32,
        limit: u32,
        destination_dir: String,
    ) -> AyuResult<Vec<FfiProfilePhoto>> {
        let mut guard = self.lock_telegram();
        let session = guard
            .as_mut()
            .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
        Ok(session
            .user_photos(
                user_id,
                offset,
                limit,
                std::path::Path::new(&destination_dir),
            )?
            .into_iter()
            .map(|photo| FfiProfilePhoto {
                id: photo.id,
                date: photo.date,
                path: photo.path,
                video_path: photo.video_path,
            })
            .collect())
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
        self.send_text_message(chat_id, text, reply_to, silent, false)
    }

    /// Sends Markdown text and lets the core turn the markers into Telegram
    /// formatting entities. Old callers keep using [`Self::telegram_send_text`].
    pub fn telegram_send_text_formatted(
        &self,
        chat_id: i64,
        text: String,
        reply_to: Option<i64>,
        silent: bool,
    ) -> AyuResult<FfiMessage> {
        self.send_text_message(chat_id, text, reply_to, silent, true)
    }

    fn send_text_message(
        &self,
        chat_id: i64,
        text: String,
        reply_to: Option<i64>,
        silent: bool,
        formatted: bool,
    ) -> AyuResult<FfiMessage> {
        if text.trim().is_empty() {
            return Err(AyuError::InvalidArgument("message text is empty".into()));
        }
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            if formatted {
                session.send_text_formatted(chat_id, &text, reply_to, silent)?
            } else {
                session.send_text(chat_id, &text, reply_to, silent)?
            }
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
            sender_name: sent.sender_name,
            anonymous_admin: sent.anonymous_admin,
            web_title: sent.web_page.as_ref().and_then(|web| web.title.clone()),
            web_description: sent
                .web_page
                .as_ref()
                .and_then(|web| web.description.clone()),
            web_url: sent.web_page.as_ref().and_then(|web| web.url.clone()),
            web_site: sent.web_page.as_ref().and_then(|web| web.site_name.clone()),
            contact: sent
                .contact
                .clone()
                .map(contact_from_remote)
                .map(Into::into),
            dice: sent.dice.clone().map(dice_from_remote).map(Into::into),
            location: sent.location.clone().map(geo_from_remote).map(Into::into),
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

    /// Shares a phone contact card and stores the local row for the dialog
    /// preview. Telegram ignores the vCard body, so only the name and the
    /// number are sent.
    pub fn telegram_send_contact(
        &self,
        chat_id: i64,
        phone: String,
        first_name: String,
        last_name: String,
    ) -> AyuResult<FfiMessage> {
        let sent = {
            let mut guard = self.lock_telegram();
            let session = guard
                .as_mut()
                .ok_or_else(|| AyuError::InvalidArgument("Telegram is not configured".into()))?;
            session.send_contact(chat_id, &phone, &first_name, &last_name)?
        };
        let mut ffi = remote_to_ffi(sent, MessageStatus::Sent);
        // Telegram stores no text for a phone card; a readable name keeps the
        // local cache and the dialog preview meaningful, like the geo fallback
        // above.
        if ffi.text.is_empty() {
            ffi.text = [first_name.trim(), last_name.trim()]
                .into_iter()
                .filter(|part| !part.is_empty())
                .collect::<Vec<_>>()
                .join(" ");
        }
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
        if let Some(value) = patch.mark_read_after_send {
            settings.mark_read_after_send = value;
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

    /// Whether the plugin registry is in Safe Mode. Safe Mode disables every
    /// plugin, and the registry refuses to enable any plugin until it is off.
    pub fn plugin_safe_mode(&self) -> bool {
        self.lock().plugins.safe_mode()
    }

    /// Enters or leaves Safe Mode and persists the registry. Leaving Safe Mode
    /// only removes the block; it never re-enables a plugin by itself.
    pub fn plugin_set_safe_mode(&self, enabled: bool) -> AyuResult<bool> {
        let mut state = self.lock();
        if enabled {
            state.plugins.enter_safe_mode();
        } else {
            state.plugins.exit_safe_mode();
        }
        persist_plugins(&mut state)?;
        Ok(state.plugins.safe_mode())
    }

    /// Reports a Python-host failure for a plugin. Uses the same registry
    /// counter as WASM runs, so Safe Mode auto-disable applies equally.
    pub fn plugin_report_failure(&self, id: String, error: String) -> AyuResult<FfiPlugin> {
        let mut state = self.lock();
        state.plugins.record_crash(&id, error)?;
        persist_plugins(&mut state)?;
        state
            .plugins
            .get(&id)
            .map(plugin_view)
            .ok_or_else(|| AyuError::InvalidArgument("plugin not found".into()))
    }

    /// Clears the crash budget after a healthy Python run.
    pub fn plugin_report_success(&self, id: String) -> AyuResult<FfiPlugin> {
        let mut state = self.lock();
        state.plugins.record_success(&id)?;
        persist_plugins(&mut state)?;
        state
            .plugins
            .get(&id)
            .map(plugin_view)
            .ok_or_else(|| AyuError::InvalidArgument("plugin not found".into()))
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

    /// How long recalled messages are kept, in days. `0` means unlimited.
    pub fn anti_recall_retention_days(&self) -> u32 {
        self.lock()
            .store
            .get_setting("privacy.anti_recall_days")
            .ok()
            .flatten()
            .and_then(|value| value.parse::<u32>().ok())
            .unwrap_or(0)
    }

    /// Stores the retention window; capped so a typo cannot become "forever".
    pub fn set_anti_recall_retention(&self, days: u32, now_unix_ms: i64) -> AyuResult<u32> {
        let days = days.min(3650);
        let mut state = self.lock();
        state
            .store
            .set_setting("privacy.anti_recall_days", &days.to_string(), now_unix_ms)?;
        Ok(days)
    }

    /// Deletes recalled rows older than the configured window and returns how
    /// many were removed. Live messages are never touched.
    pub fn prune_anti_recall(&self, now_unix_ms: i64) -> AyuResult<u32> {
        let days = self.anti_recall_retention_days();
        if days == 0 {
            return Ok(0);
        }
        let cutoff = now_unix_ms / 1000 - i64::from(days) * 86_400;
        let removed = self.lock().store.prune_deleted_messages(cutoff)?;
        Ok(removed.min(u32::MAX as usize) as u32)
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
    /// Applies already-drained MTProto updates to the local cache. This is the
    /// single handler used by `telegram_poll_updates`; tests drive it with
    /// synthetic updates instead of copying the deletion policy.
    fn apply_remote_updates(&self, updates: Vec<ayu_mtproto::RemoteUpdate>) -> AyuResult<u32> {
        let mut state = self.lock();
        let mut applied = 0u32;
        let mut read_chats = Vec::new();
        let mut message_chats = Vec::new();
        for update in updates {
            match update {
                ayu_mtproto::RemoteUpdate::NewMessage(remote) => {
                    let message = remote_to_message(remote, MessageStatus::Sent);
                    let increment = !message.outgoing;
                    state.store.record_incoming(&message, increment)?;
                    applied += 1;
                    message_chats.push(message.chat_id);
                }
                ayu_mtproto::RemoteUpdate::MessageEdited(remote) => {
                    let message = remote_to_message(remote, MessageStatus::Sent);
                    state.store.apply_edit(&message)?;
                    applied += 1;
                    message_chats.push(message.chat_id);
                }
                ayu_mtproto::RemoteUpdate::MessageDeleted { chat_id, ids } => {
                    if let Some(chat_id) = chat_id {
                        message_chats.push(chat_id);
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
                ayu_mtproto::RemoteUpdate::ReadHistory {
                    chat_id,
                    max_id,
                    outgoing,
                    unread_count,
                    unread_mark,
                } => {
                    if outgoing {
                        applied += state.store.mark_outgoing_read_through(chat_id, max_id)?;
                    }
                    if let Some(unread_mark) = unread_mark {
                        // The dialog flag is separate from the read markers on
                        // the server; the list stores it as a one-message badge.
                        let changed = if unread_mark {
                            state.store.set_unread(chat_id, 1)?
                        } else {
                            state.store.clear_dialog_unread_mark(chat_id)?
                        };
                        if changed {
                            applied += 1;
                        }
                    }
                    if let Some(unread) = unread_count {
                        if state.store.set_unread(chat_id, unread)? {
                            applied += 1;
                        }
                    }
                    // Bump only after the cache write: a chat screen that sees
                    // the new sequence must find the updated statuses in SQLite.
                    let counter = state.read_sequences.entry(chat_id).or_insert(0u64);
                    *counter += 1;
                    read_chats.push(chat_id);
                }
            }
        }
        drop(state);
        if !read_chats.is_empty() || !message_chats.is_empty() {
            let listener = self
                .update_listener
                .lock()
                .unwrap_or_else(|poisoned| poisoned.into_inner());
            if let Some(listener) = listener.as_ref() {
                for chat_id in read_chats {
                    listener.on_read_update(chat_id);
                }
                for chat_id in message_chats {
                    listener.on_message_update(chat_id);
                }
            }
        }
        Ok(applied)
    }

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

/// Rewrites the cached folder rows after a create/update/delete. Memberships of
/// cached chats are recomputed by the next dialog sync; this only keeps the tab
/// definitions (title, emoticon, order) in step with the server.
fn replace_folder_rows(
    state: &mut CoreState,
    folders: &[ayu_mtproto::RemoteFolder],
) -> AyuResult<()> {
    let rows: Vec<FolderSummary> = folders
        .iter()
        .map(|folder| FolderSummary {
            id: folder.id,
            title: folder.title.clone(),
            emoticon: folder.emoticon.clone(),
            sort_order: folder.sort_order,
            unread_count: 0,
        })
        .collect();
    state.store.replace_folders(&rows)?;
    Ok(())
}

/// Local half of the dialog sync: applies already fetched rows to SQLite.
/// `folders = None` means the folder fetch failed, so cached definitions and
/// memberships must survive.
fn apply_dialog_page_rows(
    state: &mut CoreState,
    dialogs: &[ayu_mtproto::RemoteDialog],
    folders: Option<&[ayu_mtproto::RemoteFolder]>,
    pinned: &[i64],
) -> AyuResult<u32> {
    if dialogs.is_empty() && pinned.is_empty() && folders.is_none() {
        return Ok(0);
    }
    let mut rows = Vec::with_capacity(dialogs.len());
    for dialog in dialogs {
        let existing = state.store.chat(dialog.chat_id)?;
        let folder_ids = folders.map(|folders| folder_ids_for(folders, dialog));
        // Partial user maps (archived responses) can omit names; never
        // replace a known title with an empty string.
        let title = if dialog.title.trim().is_empty() {
            existing
                .as_ref()
                .map(|chat| chat.title.clone())
                .unwrap_or_default()
        } else {
            dialog.title.clone()
        };
        let cached_folders = existing
            .as_ref()
            .map(|chat| chat.folder_ids.clone())
            .unwrap_or_default();
        let chat = FfiChat {
            id: dialog.chat_id,
            kind: match dialog.kind {
                RemoteChatKind::Private => FfiChatKind::Private,
                RemoteChatKind::Group => FfiChatKind::Group,
                RemoteChatKind::Channel => FfiChatKind::Channel,
                RemoteChatKind::SavedMessages => FfiChatKind::SavedMessages,
            },
            title,
            // A page can describe a dialog without shipping its top message
            // (large `messages.getDialogs` responses omit some), and a null
            // here must not wipe the cached preview/timestamp and reset the row
            // to "No messages yet".
            last_message_preview: dialog
                .last_message
                .as_ref()
                .map(|message| message.text.clone())
                .or_else(|| existing.as_ref().map(|chat| chat.last_message_preview.clone()))
                .unwrap_or_default(),
            last_message_ts: dialog
                .last_message
                .as_ref()
                .map(|message| message.sent_at)
                .or_else(|| existing.as_ref().map(|chat| chat.last_message_ts))
                .unwrap_or(0),
            last_message_id: dialog
                .last_message
                .as_ref()
                .map(|message| message.id)
                .or_else(|| existing.as_ref().map(|chat| chat.last_message_id))
                .unwrap_or(0),
            unread_count: dialog.unread_count,
            pinned: dialog.pinned,
            muted: dialog.muted,
            archived: dialog.archived,
            avatar_color: avatar_color(dialog.chat_id),
            folder_ids: folder_ids.clone().unwrap_or(cached_folders),
            last_message_media_kind: dialog
                .last_message
                .as_ref()
                .and_then(|message| message.media.as_ref())
                .map(|media| media.kind)
                .or_else(|| {
                    existing
                        .as_ref()
                        .and_then(|chat| chat.last_message_media_kind)
                })
                .map(Into::into),
        };
        rows.push(ayu_storage::DialogSyncRow {
            chat: chat.into(),
            folder_ids,
            message: dialog.last_message.as_ref().map(dialog_message),
        });
    }
    let folder_summaries: Option<Vec<FolderSummary>> = folders.map(|folders| {
        folders
            .iter()
            .map(|folder| FolderSummary {
                id: folder.id,
                title: folder.title.clone(),
                emoticon: folder.emoticon.clone(),
                sort_order: folder.sort_order,
                unread_count: 0,
            })
            .collect()
    });
    let applied =
        state
            .store
            .apply_dialog_page(&rows, pinned, folder_summaries.as_deref(), now_unix_ms())?;
    Ok(applied as u32)
}

/// Compatibility name used by older tests and the legacy full-snapshot path.
#[cfg(test)]
fn apply_dialog_snapshot(
    state: &mut CoreState,
    dialogs: &[ayu_mtproto::RemoteDialog],
    folders: Option<&[ayu_mtproto::RemoteFolder]>,
    pinned: &[i64],
) -> AyuResult<u32> {
    apply_dialog_page_rows(state, dialogs, folders, pinned)
}

/// Converts a remote last message into the local row inserted with a dialog.
fn dialog_message(message: &ayu_mtproto::RemoteMessage) -> Message {
    let web_page = message.web_page.as_ref().map(|web| WebPagePreview {
        title: web.title.clone(),
        description: web.description.clone(),
        url: web.url.clone(),
        site_name: web.site_name.clone(),
    });
    Message {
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
        sender_name: message.sender_name.clone(),
        web_page,
        contact: message.contact.clone().map(contact_from_remote),
        dice: message.dice.clone().map(dice_from_remote),
        location: message.location.clone().map(geo_from_remote),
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

fn contact_from_remote(value: ayu_mtproto::RemoteContactCard) -> ContactCard {
    ContactCard {
        phone: value.phone,
        first_name: value.first_name,
        last_name: value.last_name,
        user_id: value.user_id,
    }
}

/// Saved contacts are imported by definition; the flag only distinguishes a
/// failed `importContacts` match, so list rows always report `true`.
fn ffi_saved_contact(value: ayu_mtproto::RemoteContact) -> FfiContact {
    FfiContact {
        user_id: value.user_id,
        name: value.name,
        username: value.username,
        phone: value.phone,
        access_hash: value.access_hash,
        imported: true,
    }
}

fn ffi_sticker_set(value: RemoteStickerSet) -> FfiStickerSet {
    FfiStickerSet {
        id: value.id,
        access_hash: value.access_hash,
        title: value.title,
        short_name: value.short_name,
        count: value.count,
        sort_order: value.sort_order,
        has_thumb: value.has_thumb,
        archived: value.archived,
    }
}

fn ffi_sticker_preview(value: ayu_mtproto::RemoteStickerPreview) -> FfiStickerPreview {
    FfiStickerPreview {
        id: value.id,
        access_hash: value.access_hash,
        title: value.title,
        short_name: value.short_name,
        set_type: value.set_type,
        count: value.count,
        archived: value.archived,
        stickers: value
            .stickers
            .into_iter()
            .map(|item| FfiStickerItem {
                id: item.id,
                access_hash: item.access_hash,
                emoji: item.emoji,
                mime_type: item.mime_type,
                width: item.width,
                height: item.height,
            })
            .collect(),
    }
}

fn dice_from_remote(value: ayu_mtproto::RemoteDiceRoll) -> DiceRoll {
    DiceRoll {
        emoticon: value.emoticon,
        value: value.value,
    }
}

fn geo_from_remote(value: ayu_mtproto::RemoteGeoPlace) -> GeoPlace {
    GeoPlace {
        lat: value.lat,
        long: value.long,
        title: value.title,
        address: value.address,
    }
}

fn remote_to_message(remote: ayu_mtproto::RemoteMessage, status: MessageStatus) -> Message {
    let web_page = remote.web_page.map(|web| WebPagePreview {
        title: web.title,
        description: web.description,
        url: web.url,
        site_name: web.site_name,
    });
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
        sender_name: remote.sender_name,
        web_page,
        contact: remote.contact.map(contact_from_remote),
        dice: remote.dice.map(dice_from_remote),
        location: remote.location.map(geo_from_remote),
    }
}

/// Builds an FFI row directly from the server representation so poll metadata
/// (which storage does not persist) is not lost.
fn remote_to_ffi(remote: ayu_mtproto::RemoteMessage, status: MessageStatus) -> FfiMessage {
    let web_page = remote.web_page.map(|web| WebPagePreview {
        title: web.title,
        description: web.description,
        url: web.url,
        site_name: web.site_name,
    });
    let (web_title, web_description, web_url, web_site) = web_page_fields(web_page);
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
        sender_name: remote.sender_name,
        anonymous_admin: remote.anonymous_admin,
        web_title,
        web_description,
        web_url,
        web_site,
        contact: remote.contact.map(contact_from_remote).map(Into::into),
        dice: remote.dice.map(dice_from_remote).map(Into::into),
        location: remote.location.map(geo_from_remote).map(Into::into),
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
        waveform: media.waveform,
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
        last_message_media_kind: None,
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
            last_message_media_kind: None,
        }
    }

    #[test]
    fn saved_contact_mapping_keeps_the_access_hash_and_imported_flag() {
        let contact = ffi_saved_contact(ayu_mtproto::RemoteContact {
            user_id: 77,
            name: "Ivan Petrov".into(),
            username: Some("ivan".into()),
            phone: Some("+79991234567".into()),
            access_hash: 424_242,
        });
        assert_eq!(77, contact.user_id);
        assert_eq!("Ivan Petrov", contact.name);
        assert_eq!(Some("ivan".to_string()), contact.username);
        assert_eq!(Some("+79991234567".to_string()), contact.phone);
        assert_eq!(424_242, contact.access_hash);
        assert!(contact.imported);
    }

    #[test]
    fn sticker_set_mapping_preserves_unsigned_ids_and_order() {
        let remote = RemoteStickerSet {
            id: 0xFFFF_FFFF_FFFF_FF01,
            access_hash: 424_242,
            title: "Пушистые коты".into(),
            short_name: "fluffy_cats".into(),
            count: 42,
            sort_order: 3,
            has_thumb: true,
            archived: true,
        };
        let set = ffi_sticker_set(remote);
        assert_eq!(set.id, 0xFFFF_FFFF_FFFF_FF01);
        assert_eq!(set.access_hash, 424_242);
        assert_eq!(set.title, "Пушистые коты");
        assert_eq!(set.short_name, "fluffy_cats");
        assert_eq!(set.count, 42);
        assert_eq!(set.sort_order, 3);
        assert!(set.has_thumb && set.archived);
    }

    #[test]
    fn sticker_preview_mapping_keeps_every_sticker_field() {
        let remote = ayu_mtproto::RemoteStickerPreview {
            id: 0xFFFF_FFFF_FFFF_FF01,
            access_hash: 424_242,
            title: "Stickers".into(),
            short_name: "sticks".into(),
            set_type: "regular".into(),
            count: 130,
            archived: false,
            stickers: vec![ayu_mtproto::RemoteStickerItem {
                id: 7,
                access_hash: 70,
                emoji: "🙂".into(),
                mime_type: "image/webp".into(),
                width: 512,
                height: 256,
            }],
        };
        let preview = ffi_sticker_preview(remote);
        assert_eq!(preview.id, 0xFFFF_FFFF_FFFF_FF01);
        assert_eq!(preview.access_hash, 424_242);
        assert_eq!(preview.set_type, "regular");
        assert_eq!(preview.count, 130);
        assert!(!preview.archived);
        assert_eq!(preview.stickers.len(), 1);
        let item = &preview.stickers[0];
        assert_eq!((item.id, item.access_hash), (7, 70));
        assert_eq!(item.emoji, "🙂");
        assert_eq!(item.mime_type, "image/webp");
        assert_eq!((item.width, item.height), (512, 256));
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
            sender_name: None,
            anonymous_admin: false,
            web_title: None,
            web_description: None,
            web_url: None,
            web_site: None,
            contact: None,
            dice: None,
            location: None,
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
    fn web_page_preview_roundtrips_through_the_facade() {
        let core = memory_core();
        core.upsert_chat(chat(), 1).unwrap();
        let mut message = fixture_message(9, 1, "https://example.com/story");
        message.web_title = Some("Preview title".into());
        message.web_description = Some("Short description".into());
        message.web_url = Some("https://example.com/story".into());
        message.web_site = Some("Example".into());
        core.record_incoming(message.clone(), false).unwrap();

        let page = core.load_messages(1, None, 10).unwrap();
        assert_eq!(page.messages, vec![message.clone()]);

        // The flat fields are rebuilt into one preview and back without loss.
        let domain = Message::from(message.clone());
        assert_eq!(
            Some("Preview title"),
            domain
                .web_page
                .as_ref()
                .and_then(|web| web.title.as_deref())
        );
        assert_eq!(FfiMessage::from(domain), message);

        // A plain message stays plain: no empty preview object is invented.
        let plain = fixture_message(10, 1, "no preview");
        assert_eq!(None, Message::from(plain.clone()).web_page);
        assert_eq!(
            FfiMessage::from(Message::from(plain)),
            fixture_message(10, 1, "no preview")
        );
    }

    /// The edit-history record must tell the UI which attachment a revision
    /// had, not just its previous text.
    #[test]
    fn message_edits_expose_revision_media() {
        let core = memory_core();
        core.upsert_chat(chat(), 1).unwrap();
        let mut original = fixture_message(9, 1, "caption");
        original.media = Some(FfiMedia {
            id: "A".into(),
            kind: FfiMediaKind::Photo,
            size_bytes: 1024,
            mime_type: "image/jpeg".into(),
            width: Some(800),
            height: Some(600),
            duration_secs: None,
            file_name: None,
            spoiler: false,
            waveform: None,
        });
        core.record_incoming(original.clone(), false).unwrap();

        let mut edited = original;
        edited.text = "new caption".into();
        edited.edited = true;
        core.lock()
            .store
            .apply_edit(&Message::from(edited))
            .unwrap();

        let edits = core.message_edits(1, 9).unwrap();
        assert_eq!(1, edits.len());
        assert_eq!("caption", edits[0].text);
        assert_eq!(Some("A"), edits[0].media_id.as_deref());
        assert_eq!(Some("photo"), edits[0].media_kind.as_deref());
    }

    /// Voice waveform bytes cross every layer unchanged: FFI record -> domain
    /// -> SQLite BLOB -> FFI record.
    #[test]
    fn voice_waveform_survives_the_facade_and_storage() {
        let core = memory_core();
        core.upsert_chat(chat(), 1).unwrap();
        let mut note = fixture_message(12, 1, "");
        note.media = Some(FfiMedia {
            id: "77".into(),
            kind: FfiMediaKind::Voice,
            size_bytes: 2048,
            mime_type: "audio/ogg".into(),
            width: None,
            height: None,
            duration_secs: Some(4),
            file_name: None,
            spoiler: false,
            waveform: Some(vec![0, 5, 31]),
        });
        core.record_incoming(note.clone(), false).unwrap();

        let page = core.load_messages(1, None, 10).unwrap();
        let stored = page
            .messages
            .iter()
            .find(|row| row.id == 12)
            .expect("stored voice note");
        assert_eq!(
            Some(&vec![0, 5, 31]),
            stored
                .media
                .as_ref()
                .and_then(|media| media.waveform.as_ref())
        );
        assert_eq!(note, *stored);
        assert_eq!(note, FfiMessage::from(Message::from(note.clone())));
    }

    #[test]
    fn cards_roundtrip_through_the_facade() {
        let core = memory_core();
        core.upsert_chat(chat(), 1).unwrap();
        let mut contact = fixture_message(10, 1, "Alice Smith");
        contact.contact = Some(FfiContactCard {
            phone: "+15551234567".into(),
            first_name: "Alice".into(),
            last_name: "Smith".into(),
            user_id: 42,
        });
        let mut dice = fixture_message(11, 1, "🎲 4");
        dice.dice = Some(FfiDiceRoll {
            emoticon: "🎲".into(),
            value: 4,
        });
        let mut venue = fixture_message(12, 1, "Cafe");
        venue.location = Some(FfiGeoPlace {
            lat: 55.75,
            long: 37.62,
            title: Some("Cafe".into()),
            address: Some("Main street 1".into()),
        });
        for message in [&contact, &dice, &venue] {
            core.record_incoming(message.clone(), false).unwrap();
        }

        let page = core.load_messages(1, None, 10).unwrap();
        assert_eq!(3, page.messages.len());
        for message in [contact.clone(), dice.clone(), venue.clone()] {
            assert_eq!(
                Some(&message),
                page.messages.iter().find(|row| row.id == message.id)
            );
            // FFI -> domain -> FFI keeps every nested record.
            assert_eq!(message, FfiMessage::from(Message::from(message.clone())));
        }

        let domain = Message::from(venue);
        assert_eq!(
            Some("Main street 1"),
            domain
                .location
                .as_ref()
                .and_then(|geo| geo.address.as_deref())
        );
        assert!((domain.location.as_ref().expect("venue").lat - 55.75).abs() < f64::EPSILON);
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
    fn mark_read_after_send_patch_persists() {
        let core = memory_core();
        let updated = core
            .update_ghost_settings(
                FfiGhostSettingsPatch {
                    mark_read_after_send: Some(true),
                    ..Default::default()
                },
                10,
            )
            .unwrap();
        assert!(updated.mark_read_after_send);
        // The receipt switch is not a suppression flag: hiding reads stays off.
        assert!(!updated.hide_read_receipts);
        assert_eq!(
            Some("true".to_string()),
            core.get_setting("ghost.mark_read_after_send".into())
                .unwrap()
        );

        let updated = core
            .update_ghost_settings(
                FfiGhostSettingsPatch {
                    mark_read_after_send: Some(false),
                    ..Default::default()
                },
                11,
            )
            .unwrap();
        assert!(!updated.mark_read_after_send);
        assert_eq!(
            Some("false".to_string()),
            core.get_setting("ghost.mark_read_after_send".into())
                .unwrap()
        );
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

    #[test]
    fn unconfigured_logout_is_rejected_and_signed_out_state_has_no_profile() {
        let core = memory_core();
        let error = core.telegram_logout().unwrap_err();
        assert!(
            matches!(&error, AyuError::InvalidArgument(message) if message.contains("Telegram is not configured")),
            "unexpected logout boundary error: {error:?}"
        );

        let state = ffi_telegram_state(None);
        assert_eq!(FfiLoginStep::Idle, state.step);
        assert!(!state.authorized);
        assert!(state.me.is_none());
        assert!(state.phone.is_none());
        assert!(state.password_hint.is_none());
    }

    fn python_plugin_manifest(id: &str) -> ayu_plugins::Manifest {
        ayu_plugins::Manifest {
            id: id.to_string(),
            name: "Crash test".into(),
            version: "1.0.0".into(),
            author: "tests".into(),
            description: String::new(),
            runtime: ayu_plugins::PluginRuntime::Python,
            entry_point: "main.py".into(),
            api_version: 1,
            permissions: Vec::new(),
            dependencies: Vec::new(),
            compatibility: Default::default(),
            icon: None,
            categories: Vec::new(),
            python_requirements: Vec::new(),
        }
    }

    #[test]
    fn python_failure_reports_auto_disable_and_persist() {
        let path = reopen_path("plugin-safe-mode");
        let core = open_at(&path);
        let id = "com_ayurust_test_crashes";
        {
            let mut state = core.lock();
            state
                .plugins
                .install(
                    python_plugin_manifest(id),
                    ayu_plugins::TrustLevel::Approved,
                    ayu_plugins::PermissionSet::empty(),
                )
                .unwrap();
            state.plugins.enable(id).unwrap();
            persist_plugins(&mut state).unwrap();
        }

        for expected in 1..=2u32 {
            let plugin = core
                .plugin_report_failure(id.to_string(), format!("boom {expected}"))
                .unwrap();
            assert!(plugin.enabled, "plugin disabled too early");
            assert_eq!(expected, plugin.crash_count);
            assert_eq!(Some(format!("boom {expected}")), plugin.last_failure);
        }
        let disabled = core
            .plugin_report_failure(id.to_string(), "boom 3".into())
            .unwrap();
        assert!(!disabled.enabled, "third crash must auto-disable");
        assert_eq!(3, disabled.crash_count);
        assert_eq!(Some("boom 3".to_string()), disabled.last_failure);

        drop(core);
        let reopened = open_at(&path);
        let persisted = reopened
            .plugins()
            .into_iter()
            .find(|plugin| plugin.id == id)
            .expect("plugin persisted");
        assert!(!persisted.enabled);
        assert_eq!(3, persisted.crash_count);
        assert_eq!(Some("boom 3".to_string()), persisted.last_failure);

        let reset = reopened.plugin_report_success(id.to_string()).unwrap();
        assert_eq!(0, reset.crash_count);
        assert!(reset.last_failure.is_none());
        // A success clears the budget but does not silently re-enable a plugin
        // that Safe Mode already disabled.
        assert!(!reset.enabled);
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn safe_mode_disables_persists_and_blocks_enable() {
        let path = reopen_path("plugin-safe-mode-toggle");
        let core = open_at(&path);
        let ids = ["com_ayurust_safe_a", "com_ayurust_safe_b"];
        {
            let mut state = core.lock();
            for id in ids {
                state
                    .plugins
                    .install(
                        python_plugin_manifest(id),
                        ayu_plugins::TrustLevel::Approved,
                        ayu_plugins::PermissionSet::empty(),
                    )
                    .unwrap();
                state.plugins.enable(id).unwrap();
            }
            persist_plugins(&mut state).unwrap();
        }

        assert!(!core.plugin_safe_mode());
        assert!(core.plugin_set_safe_mode(true).unwrap());
        assert!(core.plugin_safe_mode());
        for plugin in core.plugins() {
            assert!(!plugin.enabled, "Safe Mode left {} enabled", plugin.id);
        }
        assert!(
            core.plugin_set_enabled(ids[0].to_string(), true).is_err(),
            "enabling a plugin must fail while Safe Mode is on"
        );

        drop(core);
        let reopened = open_at(&path);
        assert!(reopened.plugin_safe_mode());
        assert_eq!(2, reopened.plugins().len(), "Safe Mode dropped plugins");
        assert!(reopened.plugins().iter().all(|plugin| !plugin.enabled));

        assert!(!reopened.plugin_set_safe_mode(false).unwrap());
        assert!(!reopened.plugin_safe_mode());
        assert_eq!(2, reopened.plugins().len());
        assert!(
            reopened.plugins().iter().all(|plugin| !plugin.enabled),
            "leaving Safe Mode must not enable plugins"
        );
        let enabled = reopened
            .plugin_set_enabled(ids[0].to_string(), true)
            .unwrap();
        assert!(enabled.enabled);
        let _ = std::fs::remove_file(&path);
    }

    fn reopen_path(label: &str) -> std::path::PathBuf {
        use std::sync::atomic::{AtomicU64, Ordering};
        static COUNTER: AtomicU64 = AtomicU64::new(0);
        std::env::temp_dir().join(format!(
            "ayurust-ffi-{label}-{}-{}.sqlite",
            std::process::id(),
            COUNTER.fetch_add(1, Ordering::Relaxed)
        ))
    }

    fn open_at(path: &std::path::Path) -> Arc<AyuCore> {
        AyuCore::open(path.to_string_lossy().into_owned()).unwrap()
    }

    fn chat_with_id(id: i64) -> FfiChat {
        let mut value = chat();
        value.id = id;
        value.title = format!("Chat {id}");
        value
    }

    fn fixture_message(id: i64, chat_id: i64, text: &str) -> FfiMessage {
        FfiMessage {
            id,
            chat_id,
            sender_id: Some(2),
            sent_at: 100,
            text: text.into(),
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
            sender_name: None,
            anonymous_admin: false,
            web_title: None,
            web_description: None,
            web_url: None,
            web_site: None,
            contact: None,
            dice: None,
            location: None,
        }
    }

    /// A deletion event for a chat we know but a message we never stored must
    /// not invent a row (and therefore must not appear in history or in the
    /// deleted-messages viewer) or touch another chat with the same message id.
    #[test]
    fn deletion_for_absent_message_creates_no_phantom() {
        let path = reopen_path("absent-delete");
        let core = open_at(&path);
        core.upsert_chat(chat_with_id(1), 1).unwrap();
        core.upsert_chat(chat_with_id(2), 1).unwrap();
        core.record_incoming(fixture_message(5, 2, "other chat"), false)
            .unwrap();

        let applied = core
            .apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::MessageDeleted {
                chat_id: Some(1),
                ids: vec![5],
            }])
            .unwrap();
        assert_eq!(1, applied, "the update itself is consumed");
        assert!(core.load_messages(1, None, 10).unwrap().messages.is_empty());
        assert!(core.deleted_messages(100).unwrap().is_empty());
        let other = core.load_messages(2, None, 10).unwrap();
        assert_eq!(1, other.messages.len());
        assert_eq!("other chat", other.messages[0].text);
        assert!(!other.messages[0].deleted);
        drop(core);

        let reopened = open_at(&path);
        assert!(reopened
            .load_messages(1, None, 10)
            .unwrap()
            .messages
            .is_empty());
        assert!(reopened.deleted_messages(100).unwrap().is_empty());
        assert_eq!(
            1,
            reopened.load_messages(2, None, 10).unwrap().messages.len()
        );
    }

    /// Anti-recall disabled through the real setting: the cached row is
    /// physically removed, the viewer stays empty and the other chat survives.
    #[test]
    fn disabled_anti_recall_removes_message_and_keeps_other_chat() {
        let path = reopen_path("no-anti-recall");
        let core = open_at(&path);
        assert!(core.anti_recall_enabled(), "enabled by default");
        core.set_anti_recall(false, 10).unwrap();
        assert!(!core.anti_recall_enabled());

        core.upsert_chat(chat_with_id(1), 1).unwrap();
        core.upsert_chat(chat_with_id(2), 1).unwrap();
        core.record_incoming(fixture_message(5, 1, "to remove"), false)
            .unwrap();
        core.record_incoming(fixture_message(5, 2, "keep me"), false)
            .unwrap();

        core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::MessageDeleted {
            chat_id: Some(1),
            ids: vec![5],
        }])
        .unwrap();
        assert!(core.load_messages(1, None, 10).unwrap().messages.is_empty());
        assert!(core.deleted_messages(100).unwrap().is_empty());
        let other = core.load_messages(2, None, 10).unwrap();
        assert_eq!(1, other.messages.len());
        assert_eq!("keep me", other.messages[0].text);
        drop(core);

        let reopened = open_at(&path);
        assert!(!reopened.anti_recall_enabled());
        assert!(reopened
            .load_messages(1, None, 10)
            .unwrap()
            .messages
            .is_empty());
        assert!(reopened.deleted_messages(100).unwrap().is_empty());
        assert_eq!(
            1,
            reopened.load_messages(2, None, 10).unwrap().messages.len()
        );
    }

    /// Default/ON branch control: the row is kept with its text and listed in
    /// the deleted-messages viewer.
    #[test]
    fn default_anti_recall_keeps_deleted_row() {
        let core = memory_core();
        assert!(core.anti_recall_enabled());
        core.upsert_chat(chat_with_id(1), 1).unwrap();
        core.record_incoming(fixture_message(5, 1, "original"), false)
            .unwrap();

        core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::MessageDeleted {
            chat_id: Some(1),
            ids: vec![5],
        }])
        .unwrap();

        let kept = core.load_messages(1, None, 10).unwrap();
        assert_eq!(1, kept.messages.len());
        assert!(kept.messages[0].deleted);
        assert_eq!("original", kept.messages[0].text);
        let deleted = core.deleted_messages(100).unwrap();
        assert_eq!(1, deleted.len());
        assert_eq!(1, deleted[0].chat_id);
        assert_eq!(5, deleted[0].message.id);
    }

    /// Retention keeps recent recalls and removes only rows older than the
    /// configured window; unlimited (0) removes nothing.
    #[test]
    fn anti_recall_retention_prunes_only_old_rows() {
        let core = memory_core();
        core.upsert_chat(chat_with_id(1), 1).unwrap();
        let mut old = fixture_message(1, 1, "old");
        old.sent_at = 1_000;
        core.record_incoming(old, false).unwrap();
        let mut recent = fixture_message(2, 1, "recent");
        recent.sent_at = 2_000_000;
        core.record_incoming(recent, false).unwrap();
        core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::MessageDeleted {
            chat_id: Some(1),
            ids: vec![1, 2],
        }])
        .unwrap();
        // Backdate the recall timestamps so the test does not depend on the
        // wall clock: one recall is old, the other sits inside the window.
        core.lock()
            .store
            .mark_message_deleted_at(1, 1, 1_000)
            .unwrap();
        core.lock()
            .store
            .mark_message_deleted_at(1, 2, 2_500_000)
            .unwrap();
        assert_eq!(2, core.deleted_messages(100).unwrap().len());

        assert_eq!(0, core.anti_recall_retention_days());
        assert_eq!(0, core.prune_anti_recall(2_500_000_000).unwrap());
        assert_eq!(7, core.set_anti_recall_retention(7, 10).unwrap());
        // 2_500_000 s minus 7 days keeps the 2_000_000 row and drops the 1_000.
        assert_eq!(1, core.prune_anti_recall(2_500_000_000).unwrap());
        let left = core.deleted_messages(100).unwrap();
        assert_eq!(1, left.len());
        assert_eq!(2, left[0].message.id);
        // The cap bounds a typo instead of accepting "forever".
        assert_eq!(3650, core.set_anti_recall_retention(99_999, 10).unwrap());
    }

    /// `chat_id = None` (private chats and basic groups have no channel id in
    /// the update) must be ignored: message ids alone are ambiguous, so no
    /// chat may be touched.
    #[test]
    fn deletion_without_chat_id_is_ignored() {
        let core = memory_core();
        core.upsert_chat(chat_with_id(1), 1).unwrap();
        core.upsert_chat(chat_with_id(2), 1).unwrap();
        core.record_incoming(fixture_message(5, 1, "first"), false)
            .unwrap();
        core.record_incoming(fixture_message(5, 2, "second"), false)
            .unwrap();

        let applied = core
            .apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::MessageDeleted {
                chat_id: None,
                ids: vec![5],
            }])
            .unwrap();
        assert_eq!(0, applied);
        for chat_id in [1, 2] {
            let page = core.load_messages(chat_id, None, 10).unwrap();
            assert_eq!(1, page.messages.len());
            assert!(!page.messages[0].deleted);
        }
        assert!(core.deleted_messages(100).unwrap().is_empty());
    }

    fn assert_chat_read_gate(core: &AyuCore, suppressed: bool) {
        match core.telegram_mark_read(1) {
            Ok(value) if suppressed => {
                assert!(!value, "suppressed mark_read must report false");
            }
            Ok(value) => {
                panic!("allowed mark_read must not send without a session, got {value}")
            }
            Err(AyuError::InvalidArgument(message)) if !suppressed => {
                assert!(
                    message.contains("Telegram is not configured"),
                    "unexpected boundary error: {message}"
                );
            }
            Err(error) => {
                panic!("unexpected mark_read result (suppressed={suppressed}): {error:?}")
            }
        }
    }

    fn assert_story_read_gate(core: &AyuCore, suppressed: bool) {
        match core.telegram_read_stories(1, 10) {
            Ok(value) if suppressed => {
                assert!(!value, "suppressed read_stories must report false");
            }
            Ok(value) => {
                panic!("allowed read_stories must not send without a session, got {value}")
            }
            Err(AyuError::InvalidArgument(message)) if !suppressed => {
                assert!(
                    message.contains("Telegram is not configured"),
                    "unexpected boundary error: {message}"
                );
            }
            Err(error) => {
                panic!("unexpected read_stories result (suppressed={suppressed}): {error:?}")
            }
        }
    }

    /// Offline matrix of the two Ghost switches through the production FFI.
    /// Suppression returns `Ok(false)`; allowed calls stop at the missing
    /// session with `InvalidArgument("Telegram is not configured")`. Local chat
    /// reads never depend on either switch and survive a reopen.
    #[test]
    fn ghost_matrix_gates_network_but_not_local_reads() {
        for (index, (hide_reads, hide_stories)) in
            [(false, false), (true, false), (false, true), (true, true)]
                .into_iter()
                .enumerate()
        {
            let path = reopen_path(&format!("ghost-matrix-{index}"));
            let core = open_at(&path);
            let updated = core
                .update_ghost_settings(
                    FfiGhostSettingsPatch {
                        hide_read_receipts: Some(hide_reads),
                        hide_story_views: Some(hide_stories),
                        ..Default::default()
                    },
                    1,
                )
                .unwrap();
            assert_eq!(updated.hide_read_receipts, hide_reads);
            assert_eq!(updated.hide_story_views, hide_stories);

            core.upsert_chat(chat_with_id(1), 1).unwrap();
            core.upsert_chat(chat_with_id(2), 1).unwrap();
            core.record_incoming(fixture_message(5, 1, "one"), true)
                .unwrap();
            core.record_incoming(fixture_message(6, 2, "two"), true)
                .unwrap();
            assert_eq!(1, core.chat(1).unwrap().unwrap().unread_count);
            assert_eq!(1, core.chat(2).unwrap().unwrap().unread_count);

            // Local read is a separate call and is not gated by either flag.
            assert!(core.mark_locally_read(1).unwrap());
            assert_eq!(0, core.chat(1).unwrap().unwrap().unread_count);
            assert_eq!(1, core.chat(2).unwrap().unwrap().unread_count);

            assert_chat_read_gate(&core, hide_reads);
            assert_story_read_gate(&core, hide_stories);
            drop(core);

            let reopened = open_at(&path);
            let settings = reopened.ghost_settings();
            assert_eq!(settings.hide_read_receipts, hide_reads);
            assert_eq!(settings.hide_story_views, hide_stories);
            assert_eq!(0, reopened.chat(1).unwrap().unwrap().unread_count);
            assert_eq!(1, reopened.chat(2).unwrap().unwrap().unread_count);
            assert_chat_read_gate(&reopened, hide_reads);
            assert_story_read_gate(&reopened, hide_stories);
        }
    }

    fn assert_typing_gate(core: &AyuCore, suppressed: bool) {
        match core.telegram_send_typing(1) {
            Ok(value) if suppressed => assert!(!value, "suppressed typing must report false"),
            Ok(value) => panic!("allowed typing must not send without a session, got {value}"),
            Err(AyuError::InvalidArgument(message)) if !suppressed => {
                assert!(
                    message.contains("Telegram is not configured"),
                    "unexpected typing boundary error: {message}"
                );
            }
            Err(error) => panic!("unexpected typing result (suppressed={suppressed}): {error:?}"),
        }
        let entry = core.ghost_audit(1).pop().expect("typing audit entry");
        assert_eq!("messages.setTyping", entry.method);
        assert_eq!(suppressed, entry.suppressed);
        assert_eq!(suppressed, entry.reason.is_some());
    }

    fn assert_online_gate(core: &AyuCore, online: bool, suppressed: bool) {
        match core.telegram_set_online(online) {
            Ok(value) if suppressed => assert!(!value, "suppressed presence must report false"),
            Ok(value) => panic!("allowed presence must not send without a session, got {value}"),
            Err(AyuError::InvalidArgument(message)) if !suppressed => {
                assert!(
                    message.contains("Telegram is not configured"),
                    "unexpected presence boundary error: {message}"
                );
            }
            Err(error) => panic!("unexpected presence result (suppressed={suppressed}): {error:?}"),
        }
        let entry = core.ghost_audit(1).pop().expect("presence audit entry");
        assert_eq!(
            if online {
                "account.updateStatus(online)"
            } else {
                "account.updateStatus(offline)"
            },
            entry.method
        );
        assert_eq!(suppressed, entry.suppressed);
        assert_eq!(suppressed, entry.reason.is_some());
    }

    fn has_effect(effects: &[FfiLifecycleEffect], expected: FfiLifecycleEffect) -> bool {
        effects.contains(&expected)
    }

    /// Typing suppression never touches the local draft; the draft is a store
    /// setting and survives both decisions and a reopen.
    #[test]
    fn typing_gate_never_touches_local_draft() {
        let path = reopen_path("typing-draft");
        let core = open_at(&path);
        core.set_draft(1, "local draft".into()).unwrap();
        core.set_draft(2, "other draft".into()).unwrap();

        for hide in [false, true] {
            core.update_ghost_settings(
                FfiGhostSettingsPatch {
                    hide_typing: Some(hide),
                    ..Default::default()
                },
                1,
            )
            .unwrap();
            assert_typing_gate(&core, hide);
            assert_eq!(Some("local draft".to_string()), core.draft(1).unwrap());
            assert_eq!(Some("other draft".to_string()), core.draft(2).unwrap());
        }
        drop(core);

        let reopened = open_at(&path);
        assert!(reopened.ghost_settings().hide_typing);
        assert_typing_gate(&reopened, true);
        assert_eq!(Some("local draft".to_string()), reopened.draft(1).unwrap());
        assert_eq!(Some("other draft".to_string()), reopened.draft(2).unwrap());
    }

    /// Presence decisions for every reachable lifecycle state, driven only by
    /// the real FFI transition methods.
    #[test]
    fn presence_matrix_across_lifecycle_states() {
        for hide in [false, true] {
            let core = open_at(&reopen_path(&format!("presence-{hide}")));
            core.update_ghost_settings(
                FfiGhostSettingsPatch {
                    hide_online_status: Some(hide),
                    ..Default::default()
                },
                1,
            )
            .unwrap();

            // Startup state is Idle.
            assert_eq!(FfiLifecycleState::Idle, core.lifecycle_state());
            assert_online_gate(&core, true, hide);
            assert_online_gate(&core, false, false);

            let effects = core.on_visible(1_000);
            assert!(has_effect(&effects, FfiLifecycleEffect::ResumeSync));
            assert_eq!(FfiLifecycleState::Foreground, core.lifecycle_state());
            // Foreground is online regardless of the hide switch.
            assert_online_gate(&core, true, false);
            assert_online_gate(&core, false, false);

            let effects = core.on_hidden(2_000);
            assert!(has_effect(&effects, FfiLifecycleEffect::PauseSync));
            assert!(has_effect(
                &effects,
                FfiLifecycleEffect::CancelBackgroundWork
            ));
            assert_eq!(FfiLifecycleState::Background, core.lifecycle_state());
            assert_online_gate(&core, true, hide);
            assert_online_gate(&core, false, false);

            let effects = core.tick(2_000 + 10 * 60 * 1_000);
            assert!(has_effect(&effects, FfiLifecycleEffect::FlushPendingWrites));
            assert!(has_effect(&effects, FfiLifecycleEffect::ReleaseCaches));
            assert_eq!(FfiLifecycleState::Idle, core.lifecycle_state());
            assert_online_gate(&core, true, hide);
            assert_online_gate(&core, false, false);

            let effects = core.on_network_lost(2_000 + 10 * 60 * 1_000 + 1_000);
            assert!(has_effect(&effects, FfiLifecycleEffect::PauseSync));
            assert!(effects
                .iter()
                .any(|effect| matches!(effect, FfiLifecycleEffect::ScheduleReconnect { .. })));
            assert_eq!(FfiLifecycleState::Reconnecting, core.lifecycle_state());
            assert_online_gate(&core, true, hide);
            assert_online_gate(&core, false, false);

            let effects = core.on_network_restored();
            assert!(has_effect(&effects, FfiLifecycleEffect::CancelReconnect));
            assert_eq!(FfiLifecycleState::Idle, core.lifecycle_state());
            assert_online_gate(&core, true, hide);
            assert_online_gate(&core, false, false);

            let effects = core.on_terminate();
            assert!(has_effect(&effects, FfiLifecycleEffect::CloseNetwork));
            assert_eq!(FfiLifecycleState::Terminated, core.lifecycle_state());
            assert_online_gate(&core, true, hide);
            assert_online_gate(&core, false, false);
            // A terminated app is not resurrected by a visibility event.
            assert!(core.on_visible(2_000 + 10 * 60 * 1_000 + 2_000).is_empty());
            assert_eq!(FfiLifecycleState::Terminated, core.lifecycle_state());
        }
    }

    /// Restore paths: foreground, hidden while offline, idle, plus a re-decision
    /// with the current hide switch after coming back.
    #[test]
    fn presence_restore_paths_redecide_with_current_flag() {
        let core = open_at(&reopen_path("presence-restore"));
        core.update_ghost_settings(
            FfiGhostSettingsPatch {
                hide_online_status: Some(true),
                ..Default::default()
            },
            1,
        )
        .unwrap();

        // Phase 1: Foreground -> loss -> restore. The restore below is a
        // synthetic state-machine input, not network traffic.
        core.on_visible(1_000);
        core.on_network_lost(2_000);
        assert_eq!(FfiLifecycleState::Reconnecting, core.lifecycle_state());
        assert_online_gate(&core, true, true);
        assert_online_gate(&core, false, false);
        let effects = core.on_network_restored();
        assert!(has_effect(&effects, FfiLifecycleEffect::CancelReconnect));
        assert!(has_effect(&effects, FfiLifecycleEffect::ResumeSync));
        assert_eq!(FfiLifecycleState::Foreground, core.lifecycle_state());
        assert_online_gate(&core, true, false);
        assert_online_gate(&core, false, false);

        // Phase 2: the user leaves while already offline: Foreground ->
        // on_network_lost -> on_hidden. The flag changes during Reconnecting.
        core.on_network_lost(3_000);
        assert_eq!(FfiLifecycleState::Reconnecting, core.lifecycle_state());
        core.update_ghost_settings(
            FfiGhostSettingsPatch {
                hide_online_status: Some(false),
                ..Default::default()
            },
            4,
        )
        .unwrap();
        assert_online_gate(&core, true, false);
        let effects = core.on_hidden(4_000);
        assert!(has_effect(
            &effects,
            FfiLifecycleEffect::CancelBackgroundWork
        ));
        assert_eq!(FfiLifecycleState::Reconnecting, core.lifecycle_state());
        let effects = core.on_network_restored();
        assert!(has_effect(&effects, FfiLifecycleEffect::CancelReconnect));
        assert!(!has_effect(&effects, FfiLifecycleEffect::ResumeSync));
        assert_eq!(FfiLifecycleState::Background, core.lifecycle_state());
        // Explicit repeat after the restore with the flag that is current now.
        assert_online_gate(&core, true, false);
        core.update_ghost_settings(
            FfiGhostSettingsPatch {
                hide_online_status: Some(true),
                ..Default::default()
            },
            5,
        )
        .unwrap();
        // Another explicit repeat, now with the switched flag.
        assert_online_gate(&core, true, true);
        assert_online_gate(&core, false, false);

        // Phase 3: Idle restores to Idle.
        core.on_visible(6_000);
        core.on_hidden(7_000);
        core.tick(7_000 + 10 * 60 * 1_000);
        assert_eq!(FfiLifecycleState::Idle, core.lifecycle_state());
        core.on_network_lost(7_000 + 10 * 60 * 1_000 + 1_000);
        let effects = core.on_network_restored();
        assert!(has_effect(&effects, FfiLifecycleEffect::CancelReconnect));
        assert_eq!(FfiLifecycleState::Idle, core.lifecycle_state());
        assert_online_gate(&core, true, true);
        assert_online_gate(&core, false, false);
    }

    fn synthetic_message(
        chat_id: i64,
        id: i64,
        text: &str,
        sent_at: i64,
    ) -> ayu_mtproto::RemoteMessage {
        ayu_mtproto::RemoteMessage {
            id,
            chat_id,
            sender_id: Some(chat_id),
            sent_at,
            text: text.to_string(),
            outgoing: false,
            reply_to: None,
            media: None,
            reactions: Vec::new(),
            poll: None,
            grouped_id: None,
            markup: Vec::new(),
            entities: Vec::new(),
            reply_keyboard: None,
            forward_from_name: None,
            forward_from_id: None,
            sender_name: None,
            anonymous_admin: false,
            web_page: None,
            contact: None,
            dice: None,
            location: None,
        }
    }

    fn synthetic_dialog(chat_id: i64, unread: u32, preview: &str) -> ayu_mtproto::RemoteDialog {
        ayu_mtproto::RemoteDialog {
            chat_id,
            kind: RemoteChatKind::Private,
            title: format!("Chat {chat_id}"),
            unread_count: unread,
            pinned: false,
            archived: false,
            muted: false,
            is_bot: false,
            is_contact: false,
            is_group: false,
            is_broadcast: false,
            // Same message id in every dialog is intentional: the cache key is
            // (chat_id, message_id), not message_id alone.
            last_message: Some(synthetic_message(chat_id, 10, preview, 100 + chat_id)),
        }
    }

    fn synthetic_folder(id: i64, included_chat: i64) -> ayu_mtproto::RemoteFolder {
        ayu_mtproto::RemoteFolder {
            id,
            title: format!("Folder {id}"),
            emoticon: None,
            sort_order: id,
            pinned_peers: Vec::new(),
            include_peers: vec![included_chat],
            exclude_peers: Vec::new(),
            contacts: false,
            non_contacts: false,
            groups: false,
            broadcasts: false,
            bots: false,
            exclude_muted: false,
            exclude_read: false,
            exclude_archived: false,
        }
    }

    #[test]
    fn repeated_snapshots_and_updates_do_not_duplicate_or_grow_unread() {
        let path = reopen_path("sync-idempotent");
        let core = open_at(&path);
        let mut dialogs = vec![
            synthetic_dialog(1, 3, "first"),
            synthetic_dialog(2, 1, "second"),
        ];
        dialogs[0].pinned = true;
        dialogs[1].pinned = true;
        let folders = vec![synthetic_folder(7, 1)];

        {
            let mut state = core.lock();
            assert_eq!(
                2,
                apply_dialog_snapshot(&mut state, &dialogs, Some(&folders), &[2, 1]).unwrap()
            );
            // The same snapshot again (reconnect retry) must not grow anything.
            assert_eq!(
                2,
                apply_dialog_snapshot(&mut state, &dialogs, Some(&folders), &[2, 1]).unwrap()
            );
            assert_eq!(1, state.store.folders().unwrap().len());
            assert_eq!(1, state.store.message_count(1).unwrap());
            assert_eq!(1, state.store.message_count(2).unwrap());
            let chat = state.store.chat(1).unwrap().unwrap();
            assert_eq!(3, chat.unread_count);
            assert_eq!(vec![7], chat.folder_ids);
            assert!(chat.pinned);
            // Pinned order from the synthetic snapshot, not the pinned flag alone.
            let listed = state.store.list_dialogs(false, 0, 10).unwrap();
            assert_eq!(
                vec![2, 1],
                listed.iter().map(|chat| chat.id).collect::<Vec<_>>()
            );
        }

        // The update path deduplicates by (chat_id, id) and increments unread
        // at most once, even when the identical event is delivered twice.
        for _ in 0..2 {
            core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::NewMessage(
                synthetic_message(1, 10, "first", 101),
            )])
            .unwrap();
        }
        {
            let state = core.lock();
            assert_eq!(1, state.store.message_count(1).unwrap());
            assert_eq!(3, state.store.chat(1).unwrap().unwrap().unread_count);
        }

        drop(core);
        let reopened = open_at(&path);
        let mut updated = vec![
            synthetic_dialog(1, 5, "updated"),
            synthetic_dialog(2, 1, "second"),
        ];
        updated[0].pinned = true;
        updated[1].pinned = true;
        {
            let mut state = reopened.lock();
            assert_eq!(
                2,
                apply_dialog_snapshot(&mut state, &updated, Some(&folders), &[2, 1]).unwrap()
            );
            assert_eq!(1, state.store.message_count(1).unwrap());
            let chat = state.store.chat(1).unwrap().unwrap();
            assert_eq!("Chat 1", chat.title);
            assert_eq!(5, chat.unread_count);
            assert_eq!("updated", chat.last_message_preview);
            assert_eq!(vec![7], chat.folder_ids);
            let listed = state.store.list_dialogs(false, 0, 10).unwrap();
            assert_eq!(
                vec![2, 1],
                listed.iter().map(|chat| chat.id).collect::<Vec<_>>()
            );
            // History row is kept as-is; the snapshot only refreshes chat state.
            let page = state.store.load_messages(1, None, 10).unwrap();
            assert_eq!(1, page.messages.len());
            assert_eq!("first", page.messages[0].text);
        }
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn folder_fetch_failure_keeps_definitions_and_membership_but_empty_success_clears() {
        let path = reopen_path("sync-folder-failure");
        let core = open_at(&path);
        let dialogs = vec![synthetic_dialog(1, 2, "hello")];
        let folders = vec![synthetic_folder(7, 1)];
        {
            let mut state = core.lock();
            apply_dialog_snapshot(&mut state, &dialogs, Some(&folders), &[]).unwrap();
            assert_eq!(1, state.store.folders().unwrap().len());
            assert_eq!(vec![7], state.store.chat(1).unwrap().unwrap().folder_ids);
        }

        // No fresh folder snapshot (fetch failed): cached definitions and
        // per-chat membership must survive, including the chat row update.
        {
            let mut state = core.lock();
            apply_dialog_snapshot(&mut state, &dialogs, None, &[]).unwrap();
            assert_eq!(1, state.store.folders().unwrap().len());
            assert_eq!(vec![7], state.store.chat(1).unwrap().unwrap().folder_ids);
        }

        // A successful empty folder list is different: the user really has no
        // folders, so definitions and memberships are replaced.
        {
            let mut state = core.lock();
            apply_dialog_snapshot(&mut state, &dialogs, Some(&[]), &[]).unwrap();
            assert!(state.store.folders().unwrap().is_empty());
            assert!(state.store.chat(1).unwrap().unwrap().folder_ids.is_empty());
        }
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn group_permissions_record_keeps_every_flag() {
        let mapped: FfiGroupPermissions = ayu_mtproto::RemoteGroupPermissions {
            can_post: true,
            can_send_media: false,
            can_create_polls: true,
            is_admin: true,
        }
        .into();
        assert_eq!(
            FfiGroupPermissions {
                can_post: true,
                can_send_media: false,
                can_create_polls: true,
                is_admin: true,
            },
            mapped
        );

        let none = FfiGroupPermissions::from(ayu_mtproto::RemoteGroupPermissions {
            can_post: false,
            can_send_media: false,
            can_create_polls: false,
            is_admin: false,
        });
        assert!(!none.can_post && !none.can_send_media && !none.can_create_polls && !none.is_admin);
    }

    #[test]
    fn join_request_record_keeps_every_field() {
        let mapped: FfiJoinRequest = ayu_mtproto::RemoteJoinRequest {
            user_id: 42,
            name: "Ann Lee".to_string(),
            username: Some("ann".to_string()),
            date: 1_700_000_000,
            bio: Some("Let me in".to_string()),
        }
        .into();
        assert_eq!(
            FfiJoinRequest {
                user_id: 42,
                name: "Ann Lee".to_string(),
                username: Some("ann".to_string()),
                date: 1_700_000_000,
                bio: Some("Let me in".to_string()),
            },
            mapped
        );

        // Optional fields survive as `None`, never as an empty string.
        let minimal = FfiJoinRequest::from(ayu_mtproto::RemoteJoinRequest {
            user_id: 7,
            name: "User 7".to_string(),
            username: None,
            date: 0,
            bio: None,
        });
        assert!(minimal.username.is_none());
        assert!(minimal.bio.is_none());
        assert_eq!("User 7", minimal.name);
    }

    #[test]
    fn admin_log_record_keeps_system_entries() {
        let mapped: FfiAdminLogEntry = ayu_mtproto::RemoteAdminLogEntry {
            id: 900,
            user_name: String::new(),
            action: "participant_join".to_string(),
            date: 1_700_000_100,
        }
        .into();
        assert_eq!(
            FfiAdminLogEntry {
                id: 900,
                user_name: String::new(),
                action: "participant_join".to_string(),
                date: 1_700_000_100,
            },
            mapped
        );
        // The action type is passed through verbatim: Rust never localizes it.
        assert_eq!("participant_join", mapped.action);
    }

    #[test]
    fn invite_link_record_keeps_every_field() {
        let mapped: FfiInviteLink = ayu_mtproto::RemoteInviteLink {
            link: "https://t.me/+abc".to_string(),
            title: Some("Launch".to_string()),
            revoked: true,
            permanent: false,
            usage: 3,
            limit: Some(10),
            expire_date: Some(1_800_000_000),
            created_by: Some("Ann Lee".to_string()),
        }
        .into();
        assert_eq!(
            FfiInviteLink {
                link: "https://t.me/+abc".to_string(),
                title: Some("Launch".to_string()),
                revoked: true,
                permanent: false,
                usage: 3,
                limit: Some(10),
                expire_date: Some(1_800_000_000),
                created_by: Some("Ann Lee".to_string()),
            },
            mapped
        );

        // Optional fields survive as `None`, never as zero or an empty string.
        let minimal = FfiInviteLink::from(ayu_mtproto::RemoteInviteLink {
            link: "https://t.me/+old".to_string(),
            title: None,
            revoked: false,
            permanent: true,
            usage: 0,
            limit: None,
            expire_date: None,
            created_by: None,
        });
        assert!(minimal.title.is_none());
        assert!(minimal.limit.is_none());
        assert!(minimal.expire_date.is_none());
        assert!(minimal.created_by.is_none());
    }

    #[test]
    fn story_reply_rejects_blank_text_before_the_session_is_needed() {
        let core = memory_core();
        let blank = core
            .telegram_reply_to_story(1, 1, "  \n ".into())
            .expect_err("blank body must be rejected");
        assert!(matches!(blank, AyuError::InvalidArgument(_)));

        // A non-blank body reaches the session lookup, which is the next guard
        // when Telegram is not configured.
        let unconfigured = core
            .telegram_reply_to_story(1, 1, "hello".into())
            .expect_err("no session");
        assert!(matches!(unconfigured, AyuError::InvalidArgument(_)));
    }

    #[test]
    fn custom_emoji_file_record_keeps_every_field() {
        let file = FfiCustomEmojiFile::from(ayu_mtproto::CustomEmojiFile {
            document_id: 536_000_000_000_000_001,
            path: "/cache/emoji/536000000000000001.webp".into(),
            mime_type: "image/webp".into(),
        });
        assert_eq!(536_000_000_000_000_001, file.document_id);
        assert_eq!("/cache/emoji/536000000000000001.webp", file.path);
        assert_eq!("image/webp", file.mime_type);
    }

    #[test]
    fn message_entity_mapping_preserves_the_custom_emoji_document_id() {
        let entity = MessageEntity {
            kind: EntityKind::CustomEmoji,
            offset: 1,
            length: 2,
            url: None,
            document_id: Some(536_000_000_000_000_001),
        };
        let ffi = FfiMessageEntity::from(entity.clone());
        assert_eq!(FfiEntityKind::CustomEmoji, ffi.kind);
        assert_eq!(Some(536_000_000_000_000_001), ffi.document_id);
        assert_eq!(entity, MessageEntity::from(ffi));
    }

    #[test]
    fn chat_stats_record_keeps_every_field_and_the_growth() {
        let stats = FfiChatStats::from(ayu_mtproto::RemoteChatStats {
            broadcast: false,
            period_min_date: 1_700_000_000,
            period_max_date: 1_700_086_400,
            followers: None,
            views_per_post: None,
            shares_per_post: None,
            reactions_per_post: None,
            enabled_notifications_percent: None,
            members: Some(ayu_mtproto::RemoteStatValue {
                current: 150.0,
                previous: 100.0,
            }),
            messages: None,
            viewers: None,
            posters: None,
            top_posters: vec![ayu_mtproto::RemoteTopPoster {
                user_id: 1,
                name: "Ann Lee".into(),
                messages: 120,
                avg_chars: 34,
            }],
            top_admins: vec![ayu_mtproto::RemoteTopAdmin {
                user_id: 2,
                name: "@bob".into(),
                deleted: 3,
                kicked: 1,
                banned: 2,
            }],
            top_inviters: vec![ayu_mtproto::RemoteTopInviter {
                user_id: 3,
                name: String::new(),
                invited: 18,
            }],
            recent_posts: vec![ayu_mtproto::RemotePostInteractions {
                message_id: 12,
                views: 300,
                shares: 8,
                reactions: 21,
            }],
        });

        assert!(!stats.broadcast);
        assert_eq!(1_700_000_000, stats.period_min_date);
        assert_eq!(1_700_086_400, stats.period_max_date);
        assert!(stats.followers.is_none());
        assert!(stats.enabled_notifications_percent.is_none());
        assert_eq!(
            Some(FfiStatValue {
                current: 150.0,
                previous: 100.0,
                growth_percent: 50.0,
            }),
            stats.members
        );
        assert_eq!(
            vec![FfiTopPoster {
                user_id: 1,
                name: "Ann Lee".into(),
                messages: 120,
                avg_chars: 34,
            }],
            stats.top_posters
        );
        assert_eq!("@bob", stats.top_admins[0].name);
        assert_eq!(3, stats.top_admins[0].deleted);
        // Unknown users keep an empty name for the UI's numeric fallback.
        assert_eq!(String::new(), stats.top_inviters[0].name);
        assert_eq!(18, stats.top_inviters[0].invited);
        assert_eq!(
            vec![FfiPostInteractions {
                message_id: 12,
                views: 300,
                shares: 8,
                reactions: 21,
            }],
            stats.recent_posts
        );
    }

    #[test]
    fn chat_stats_requires_an_open_session() {
        let core = memory_core();
        let error = core
            .telegram_chat_stats(-1_000_000_000_001)
            .expect_err("no session");
        assert!(matches!(error, AyuError::InvalidArgument(_)));
    }

    #[test]
    fn read_receipts_update_message_status_and_unread() {
        struct RecordingListener(std::sync::Arc<std::sync::Mutex<Vec<i64>>>);
        impl UpdateListener for RecordingListener {
            fn on_read_update(&self, chat_id: i64) {
                self.0.lock().unwrap().push(chat_id);
            }

            fn on_message_update(&self, _chat_id: i64) {}
        }

        let core = memory_core();
        let received = std::sync::Arc::new(std::sync::Mutex::new(Vec::new()));
        core.set_update_listener(Some(Box::new(RecordingListener(received.clone()))));
        let dialogs = vec![synthetic_dialog(1, 4, "hello")];
        {
            let mut state = core.lock();
            apply_dialog_snapshot(&mut state, &dialogs, None, &[1]).unwrap();
        }

        let mut outgoing = synthetic_message(1, 11, "sent", 120);
        outgoing.outgoing = true;
        core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::NewMessage(outgoing)])
            .unwrap();

        let applied = core
            .apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::ReadHistory {
                chat_id: 1,
                max_id: 11,
                outgoing: true,
                unread_count: None,
                unread_mark: None,
            }])
            .unwrap();
        assert_eq!(1, applied);
        {
            let state = core.lock();
            let page = state.store.load_messages(1, None, 10).unwrap();
            let sent = page
                .messages
                .iter()
                .find(|message| message.id == 11)
                .expect("sent message");
            assert_eq!(MessageStatus::Read, sent.status);
            // A peer's read receipt does not change our unread counter.
            assert_eq!(4, state.store.chat(1).unwrap().unwrap().unread_count);
        }

        core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::ReadHistory {
            chat_id: 1,
            max_id: 10,
            outgoing: false,
            unread_count: Some(2),
            unread_mark: None,
        }])
        .unwrap();
        assert_eq!(2, core.lock().store.chat(1).unwrap().unwrap().unread_count);

        core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::ReadHistory {
            chat_id: 1,
            max_id: 0,
            outgoing: false,
            unread_count: None,
            unread_mark: Some(true),
        }])
        .unwrap();
        assert_eq!(1, core.lock().store.chat(1).unwrap().unwrap().unread_count);

        core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::ReadHistory {
            chat_id: 1,
            max_id: 0,
            outgoing: false,
            unread_count: None,
            unread_mark: Some(false),
        }])
        .unwrap();
        assert_eq!(0, core.lock().store.chat(1).unwrap().unwrap().unread_count);

        // Clearing a stale mark must not erase a real backlog that arrived
        // after it.
        core.lock().store.set_unread(1, 4).unwrap();
        core.apply_remote_updates(vec![ayu_mtproto::RemoteUpdate::ReadHistory {
            chat_id: 1,
            max_id: 0,
            outgoing: false,
            unread_count: None,
            unread_mark: Some(false),
        }])
        .unwrap();
        assert_eq!(4, core.lock().store.chat(1).unwrap().unwrap().unread_count);
        assert_eq!(5, core.telegram_read_sequence(1).unwrap());
        assert_eq!(vec![1, 1, 1, 1, 1], *received.lock().unwrap());
    }

    #[test]
    fn invalid_proxy_setting_fails_before_creating_a_session() {
        use std::sync::atomic::{AtomicU64, Ordering};
        static COUNTER: AtomicU64 = AtomicU64::new(0);
        let core = memory_core();
        core.set_setting(
            "network.proxy_url".into(),
            "http://proxy.example:80".into(),
            0,
        )
        .unwrap();
        let session = std::env::temp_dir().join(format!(
            "ayurust-ffi-proxy-{}-{}.session",
            std::process::id(),
            COUNTER.fetch_add(1, Ordering::Relaxed)
        ));
        let error = core
            .telegram_open(
                session.to_string_lossy().into_owned(),
                1,
                "0123456789abcdef".into(),
                vec![0_u8; 32],
            )
            .expect_err("invalid proxy must be rejected");
        assert!(matches!(error, AyuError::InvalidArgument(_)));
        assert!(!session.exists());
    }

    #[test]
    fn saved_music_track_mapping_keeps_the_document_reference() {
        let track = FfiMusicTrack::from(ayu_mtproto::RemoteMusicTrack {
            document_id: 77,
            access_hash: 424_242,
            file_reference: vec![1, 2, 3],
            title: "Night Drive".into(),
            performer: "Ayu".into(),
            duration_secs: 215,
            mime_type: "audio/mpeg".into(),
            size: 4_096,
        });
        assert_eq!(77, track.document_id);
        assert_eq!(424_242, track.access_hash);
        assert_eq!(vec![1, 2, 3], track.file_reference);
        assert_eq!(215, track.duration_secs);
    }

    #[test]
    fn saved_music_ref_carries_the_after_slot() {
        let reference = FfiSavedMusicRef {
            document_id: 5,
            access_hash: -6,
            file_reference: vec![7],
            after_id: Some(4),
        };
        assert_eq!(Some(4), reference.after_id);
        assert_eq!(-6, reference.access_hash);
        assert_eq!(vec![7], reference.file_reference);
    }

    #[test]
    fn thousand_dialogs_apply_in_pages_and_replay_without_duplicates() {
        let path = reopen_path("sync-pages-1000");
        let core = open_at(&path);
        let folders = vec![ayu_mtproto::RemoteFolder {
            id: 7,
            title: "Work".into(),
            emoticon: None,
            sort_order: 7,
            pinned_peers: Vec::new(),
            include_peers: (1..=1_000).collect(),
            exclude_peers: Vec::new(),
            contacts: false,
            non_contacts: false,
            groups: false,
            broadcasts: false,
            bots: false,
            exclude_muted: false,
            exclude_read: false,
            exclude_archived: false,
        }];
        let pages: Vec<Vec<ayu_mtproto::RemoteDialog>> = (1..=1_000)
            .collect::<Vec<i64>>()
            .chunks(100)
            .map(|chunk| {
                chunk
                    .iter()
                    .map(|id| synthetic_dialog(*id, 0, "page row"))
                    .collect()
            })
            .collect();
        let mut applied = 0;
        for (index, page) in pages.iter().enumerate() {
            let mut state = core.lock();
            applied += apply_dialog_page_rows(
                &mut state,
                page,
                Some(&folders),
                if index == 0 { &[1] } else { &[] },
            )
            .unwrap();
        }
        assert_eq!(1_000, applied);
        {
            let state = core.lock();
            let stats = state.store.stats().unwrap();
            assert_eq!(1_000, stats.chats);
            assert_eq!(1_000, stats.messages);
            let stored = state.store.chat(1_000).unwrap().unwrap();
            assert_eq!(vec![7], stored.folder_ids);
        }
        // Reconnect/restart replays the same pages; SQLite upserts keep one row
        // per chat and one last message per chat.
        for page in &pages {
            let mut state = core.lock();
            apply_dialog_page_rows(&mut state, page, Some(&folders), &[]).unwrap();
        }
        let state = core.lock();
        let stats = state.store.stats().unwrap();
        assert_eq!(1_000, stats.chats);
        assert_eq!(1_000, stats.messages);
    }

    #[test]
    fn a_page_without_a_top_message_keeps_the_cached_preview_and_media_kind() {
        let path = reopen_path("dialog-missing-top-message");
        let core = open_at(&path);
        let mut first = synthetic_dialog(1, 2, "");
        first
            .last_message
            .as_mut()
            .expect("synthetic dialog has a message")
            .media = Some(MediaRef {
            id: "photo-1".into(),
            kind: MediaKind::Photo,
            size_bytes: 128,
            mime_type: "image/jpeg".into(),
            width: Some(800),
            height: Some(600),
            duration_secs: None,
            file_name: None,
            spoiler: false,
            waveform: None,
        });
        {
            let mut state = core.lock();
            apply_dialog_page_rows(&mut state, &[first], None, &[]).unwrap();
            let chat = state.store.chat(1).unwrap().unwrap();
            assert_eq!(chat.last_message_id, 10);
            assert_eq!(chat.last_message_media_kind, Some(MediaKind::Photo));
        }
        // Large responses can omit the top message. That must not reset the
        // row to "No messages yet" and lose its position in the list.
        let mut second = synthetic_dialog(1, 2, "ignored");
        second.last_message = None;
        let mut state = core.lock();
        apply_dialog_page_rows(&mut state, &[second], None, &[]).unwrap();
        let chat = state.store.chat(1).unwrap().unwrap();
        assert_eq!(chat.last_message_id, 10);
        assert_eq!(chat.last_message_ts, 101);
        assert_eq!(chat.last_message_media_kind, Some(MediaKind::Photo));
    }
}
