//! Telegram MTProto client owned by Rust.
//!
//! One [`TelegramSession`] owns one Tokio runtime, one `grammers` client and a
//! single file-backed session. Android never creates a runtime per request: it
//! calls the blocking methods from `Dispatchers.IO` and the actor keeps the
//! connections warm.
//!
//! The crate deliberately does not depend on Android. Login and dialog mapping
//! are testable on the host; the FFI facade decides where the session file and
//! the cache database live.

mod compose_markdown;
pub mod folders;
pub mod login;
pub mod qr;
pub mod session;

use std::collections::{BTreeMap, BTreeSet, VecDeque};
use std::path::PathBuf;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex};

use crate::session::FileSession;
use ayu_core::model::{
    EntityKind, InlineButton, InlineButtonKind, MediaKind, MediaRef, MessageEntity, Reaction,
    ReplyButton, ReplyButtonKind,
};
use grammers_client::client::PasswordToken;
use grammers_client::media::Media;
use grammers_client::message::InputMessage;
use grammers_client::peer::Peer;
use grammers_client::tl;
use grammers_client::{Client, InvocationError, SignInError};
use grammers_session::types::{PeerAuth, PeerId, PeerRef};
use grammers_session::Session as SessionStorage;
use serde::{Deserialize, Serialize};
use thiserror::Error;
use tokio::runtime::Runtime;
use tokio::sync::Notify;
use tokio::task::JoinHandle;

pub use folders::{folder_ids_for, FolderDraft, FolderError, RemoteFolder};
pub use login::{LoginFlow, LoginStep};
pub use qr::{qr_login_url, QrSession, QrStatus, QrToken, QR_REFRESH_MARGIN_SECS};
/// Developer credentials from <https://my.telegram.org>. `api_hash` is a
/// secret: it lives in the encrypted app config, never in the cache database
/// or in a plugin-visible setting.
#[derive(Clone, Debug)]
pub struct TelegramConfig {
    pub api_id: i32,
    pub api_hash: String,
    pub session_path: PathBuf,
    /// Optional SOCKS5 proxy, e.g. `socks5://user:pass@host:1080`.
    pub proxy_url: Option<String>,
}

impl TelegramConfig {
    pub fn new(api_id: i32, api_hash: impl Into<String>, session_path: impl Into<PathBuf>) -> Self {
        Self {
            api_id,
            api_hash: api_hash.into(),
            session_path: session_path.into(),
            proxy_url: None,
        }
    }

    pub fn with_proxy(mut self, proxy_url: Option<String>) -> Self {
        self.proxy_url = proxy_url;
        self
    }

    fn validate(&self) -> Result<(), MtError> {
        if self.api_id <= 0 {
            return Err(MtError::Config("api_id must be positive".into()));
        }
        if self.api_hash.trim().len() < 16 {
            return Err(MtError::Config("api_hash looks invalid".into()));
        }
        Ok(())
    }

    fn validated_proxy_url(&self) -> Result<Option<String>, MtError> {
        self.proxy_url
            .as_deref()
            .map(normalize_proxy_url)
            .transpose()
    }
}

/// Accepts only `socks5://host:port` and `socks5://user:pass@host:port`.
/// The normalized value never contains whitespace or control characters, and
/// credentials are never included in error messages.
fn normalize_proxy_url(raw: &str) -> Result<String, MtError> {
    const MAX_LEN: usize = 512;
    if raw.is_empty() {
        return Err(MtError::Config("proxy_url must not be empty".into()));
    }
    if raw.len() > MAX_LEN {
        return Err(MtError::Config("proxy_url is too long".into()));
    }
    if raw
        .chars()
        .any(|character| character.is_whitespace() || character.is_control())
    {
        return Err(MtError::Config(
            "proxy_url must not contain whitespace or control characters".into(),
        ));
    }
    let Some(rest) = raw.strip_prefix("socks5://") else {
        return Err(MtError::Config("proxy_url must use socks5://".into()));
    };
    if rest.contains(['/', '?', '#']) {
        return Err(MtError::Config(
            "proxy_url has an invalid path or query".into(),
        ));
    }
    let (userinfo, host_port) = match rest.rsplit_once('@') {
        Some((userinfo, host_port)) => {
            let valid = userinfo
                .split_once(':')
                .is_some_and(|(user, password)| !user.is_empty() && !password.is_empty());
            if !valid {
                return Err(MtError::Config(
                    "proxy_url credentials must be user:password".into(),
                ));
            }
            (Some(userinfo), host_port)
        }
        None => (None, rest),
    };
    if host_port.contains('@') {
        return Err(MtError::Config("proxy_url has an invalid host".into()));
    }
    let (host, port) = host_port
        .rsplit_once(':')
        .ok_or_else(|| MtError::Config("proxy_url must include a port".into()))?;
    if host.is_empty() || host.contains(':') {
        return Err(MtError::Config("proxy_url must include a host".into()));
    }
    let port: u16 = port
        .parse()
        .map_err(|_| MtError::Config("proxy_url port is invalid".into()))?;
    if port == 0 {
        return Err(MtError::Config("proxy_url port must be 1..65535".into()));
    }
    let normalized = match userinfo {
        Some(userinfo) => format!("socks5://{userinfo}@{host}:{port}"),
        None => format!("socks5://{host}:{port}"),
    };
    Ok(normalized)
}

#[derive(Debug, Error)]
pub enum MtError {
    #[error("config: {0}")]
    Config(String),
    #[error("session: {0}")]
    Session(String),
    #[error("network: {0}")]
    Network(String),
    #[error("login: {0}")]
    Login(String),
    /// The account lives on another data centre and the QR token must be
    /// imported there; the token is kept for the retry.
    #[error("login token belongs to dc {dc_id}")]
    QrMigrate { dc_id: i32 },
    #[error("not authorized")]
    NotAuthorized,
    #[error("unknown chat {0}")]
    UnknownChat(i64),
    #[error("invalid argument: {0}")]
    InvalidArgument(String),
}

impl From<crate::folders::FolderError> for MtError {
    fn from(value: crate::folders::FolderError) -> Self {
        MtError::InvalidArgument(value.to_string())
    }
}

impl From<crate::session::SessionError> for MtError {
    fn from(value: crate::session::SessionError) -> Self {
        MtError::Session(value.to_string())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RemoteChatKind {
    Private,
    Group,
    Channel,
    SavedMessages,
}

/// Serialisable description of the history deletion that
/// [`TelegramSession::delete_history_until`] sends.
///
/// Telegram splits the call in two: `channels.deleteHistory` for channels and
/// megagroups, `messages.deleteHistory` for private chats and basic groups.
/// Keeping the mapping separate from the RPC makes channel selection and id
/// clamping testable without a network.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct DeleteHistoryRequest {
    /// `channels.deleteHistory` instead of `messages.deleteHistory`.
    pub channel: bool,
    /// Delete every message with `id <= max_id`.
    pub max_id: i32,
    /// Delete for everyone where the server allows it.
    pub revoke: bool,
}

/// Builds the history deletion request for a peer kind and a message id.
pub fn delete_history_request(channel: bool, max_id: i64) -> DeleteHistoryRequest {
    DeleteHistoryRequest {
        channel,
        max_id: max_id.clamp(0, i32::MAX as i64) as i32,
        revoke: true,
    }
}

/// Builds the `messages.markDialogUnread` request for one peer.
///
/// Split out from the network call so the flag/peer encoding is testable on
/// the host. Chats, megagroups and channels all use the same `InputDialogPeer`
/// wrapper; only the nested `InputPeer` variant differs.
fn mark_dialog_unread_request(
    peer: grammers_client::tl::enums::InputPeer,
    unread: bool,
) -> grammers_client::tl::functions::messages::MarkDialogUnread {
    use grammers_client::tl;
    tl::functions::messages::MarkDialogUnread {
        unread,
        parent_peer: None,
        peer: tl::enums::InputDialogPeer::Peer(tl::types::InputDialogPeer { peer }),
    }
}

/// One answer of a Telegram poll with its current voter count.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemotePollOption {
    pub text: String,
    pub voters: i64,
}

/// Answer to a pressed inline keyboard button.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BotCallbackAnswer {
    /// Toast text, or the body of an alert dialog when `alert` is set.
    pub message: Option<String>,
    /// URL the bot wants the client to open.
    pub url: Option<String>,
    pub alert: bool,
}

/// Poll or quiz attached to a message. `chosen` is the index of the answer the
/// signed-in account voted for, if any.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemotePoll {
    pub id: i64,
    pub question: String,
    pub options: Vec<RemotePollOption>,
    pub total_voters: i64,
    pub chosen: Option<i64>,
    pub closed: bool,
    pub quiz: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct RemoteMessage {
    pub id: i64,
    pub chat_id: i64,
    pub sender_id: Option<i64>,
    pub sent_at: i64,
    pub text: String,
    pub outgoing: bool,
    pub reply_to: Option<i64>,
    pub media: Option<MediaRef>,
    pub reactions: Vec<Reaction>,
    pub poll: Option<RemotePoll>,
    /// Album this message belongs to. Telegram assigns one id to every photo
    /// sent in a single `messages.sendMultiMedia` request.
    pub grouped_id: Option<i64>,
    /// Inline keyboard rows attached to a bot message; empty for normal chats.
    pub markup: Vec<Vec<InlineButton>>,
    /// Server-side formatting of `text`.
    pub entities: Vec<MessageEntity>,
    /// Persistent bot keyboard carried by the message; `Some(empty)` hides it.
    pub reply_keyboard: Option<Vec<Vec<ReplyButton>>>,
    /// "Forwarded from" display name, when the server supplies one.
    pub forward_from_name: Option<String>,
    /// Source user/chat id of a forwarded message.
    pub forward_from_id: Option<i64>,
    /// Display name of the sender as the server reported it with the message.
    /// Persisted so cached history keeps showing authors while offline.
    pub sender_name: Option<String>,
    /// The message was published on behalf of the group itself: Telegram puts
    /// the group's channel peer into `from_id` for anonymous administrators
    /// ("send as channel"), so the author is the chat, not a person.
    pub anonymous_admin: bool,
    /// Link preview of a text message. Telegram sends it as `messageMediaWebPage`
    /// with a populated `webPage`; empty/pending pages carry no preview.
    pub web_page: Option<RemoteWebPage>,
    /// Phone card shared in the chat (`messageMediaContact`).
    pub contact: Option<RemoteContactCard>,
    /// Dice/roulette throw (`messageMediaDice`).
    pub dice: Option<RemoteDiceRoll>,
    /// Static pin or venue (`messageMediaGeo`/`messageMediaVenue`).
    pub location: Option<RemoteGeoPlace>,
}

/// Phone card carried by `messageMediaContact`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteContactCard {
    pub phone: String,
    pub first_name: String,
    pub last_name: String,
    pub user_id: i64,
}

/// Dice throw carried by `messageMediaDice`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteDiceRoll {
    pub emoticon: String,
    pub value: i32,
}

/// Location carried by `messageMediaGeo` or `messageMediaVenue`.
///
/// `title` and `address` stay empty for a bare pin; venues fill them.
#[derive(Debug, Clone, PartialEq)]
pub struct RemoteGeoPlace {
    pub lat: f64,
    pub long: f64,
    pub title: Option<String>,
    pub address: Option<String>,
}

/// Link preview carried by `messageMediaWebPage`.
///
/// `kind` and `has_large_media` describe how Telegram would lay the preview
/// out; the local cache only persists the four text fields the bubble shows.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteWebPage {
    pub title: Option<String>,
    pub description: Option<String>,
    pub url: Option<String>,
    pub site_name: Option<String>,
    /// Telegram page type (`article`, `video`, `photo`, …), when reported.
    pub kind: Option<String>,
    /// The page has a large cover image.
    pub has_large_media: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct RemoteDialog {
    pub chat_id: i64,
    pub kind: RemoteChatKind,
    pub title: String,
    pub unread_count: u32,
    pub pinned: bool,
    pub archived: bool,
    pub muted: bool,
    /// Account is a bot (bots are users).
    pub is_bot: bool,
    /// The account is in the user's contact list.
    pub is_contact: bool,
    /// Small group or megagroup.
    pub is_group: bool,
    /// Broadcast channel (not a megagroup).
    pub is_broadcast: bool,
    pub last_message: Option<RemoteMessage>,
}

/// Basic profile of the signed-in account.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteSelfProfile {
    pub id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
    /// Empty when the account has no bio.
    pub about: String,
    pub premium: bool,
}

/// Value of an account privacy rule as the settings screen understands it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RemotePrivacy {
    Everybody,
    Contacts,
    Nobody,
    /// Allow/deny lists that the three presets cannot express.
    Custom,
}

/// Normalises a chat title and description pair. Both are trimmed, the title
/// must be 1..=128 code points and the description at most 255 (empty means
/// "keep the current description"). Limits count code points, not UTF-8 bytes.
fn normalize_chat_info(title: &str, about: &str) -> Result<(String, String), MtError> {
    let title = title.trim();
    let title_len = title.chars().count();
    if title_len == 0 || title_len > 128 {
        return Err(MtError::InvalidArgument(
            "title must have 1 to 128 characters".into(),
        ));
    }
    let about = about.trim();
    if about.chars().count() > 255 {
        return Err(MtError::InvalidArgument(
            "description must have at most 255 characters".into(),
        ));
    }
    Ok((title.to_string(), about.to_string()))
}

/// Normalises a username the caller typed into the value `account.updateUsername`
/// expects. A leading `@` is optional, surrounding whitespace is ignored and an
/// empty value means "remove the username". Telegram accepts 5..32 characters
/// from `[A-Za-z0-9_]`; anything else fails before hitting the network.
fn normalize_username(raw: Option<&str>) -> Result<Option<String>, MtError> {
    let trimmed = raw.unwrap_or_default().trim();
    let without_at = trimmed.strip_prefix('@').unwrap_or(trimmed);
    if without_at.is_empty() {
        return Ok(None);
    }
    if without_at.len() < 5 {
        return Err(MtError::InvalidArgument(
            "username must have at least 5 characters".into(),
        ));
    }
    if without_at.len() > 32 {
        return Err(MtError::InvalidArgument(
            "username must have at most 32 characters".into(),
        ));
    }
    if !without_at
        .chars()
        .all(|ch| ch.is_ascii_alphanumeric() || ch == '_')
    {
        return Err(MtError::InvalidArgument(
            "username may only contain letters, digits and underscores".into(),
        ));
    }
    Ok(Some(without_at.to_string()))
}

fn privacy_key(name: &str) -> Result<grammers_client::tl::enums::InputPrivacyKey, MtError> {
    use grammers_client::tl;
    Ok(match name {
        "status" => tl::enums::InputPrivacyKey::StatusTimestamp,
        "photo" => tl::enums::InputPrivacyKey::ProfilePhoto,
        "calls" => tl::enums::InputPrivacyKey::PhoneCall,
        "forwards" => tl::enums::InputPrivacyKey::Forwards,
        "phone" => tl::enums::InputPrivacyKey::PhoneNumber,
        "voice" => tl::enums::InputPrivacyKey::VoiceMessages,
        "birthday" => tl::enums::InputPrivacyKey::Birthday,
        "saved_music" => tl::enums::InputPrivacyKey::SavedMusic,
        other => return Err(MtError::Config(format!("unknown privacy key {other:?}"))),
    })
}

fn privacy_from_rules(rules: &[grammers_client::tl::enums::PrivacyRule]) -> RemotePrivacy {
    use grammers_client::tl;
    if rules
        .iter()
        .any(|rule| matches!(rule, tl::enums::PrivacyRule::PrivacyValueAllowAll))
    {
        RemotePrivacy::Everybody
    } else if rules
        .iter()
        .any(|rule| matches!(rule, tl::enums::PrivacyRule::PrivacyValueAllowContacts))
    {
        RemotePrivacy::Contacts
    } else if rules
        .iter()
        .any(|rule| matches!(rule, tl::enums::PrivacyRule::PrivacyValueDisallowAll))
    {
        RemotePrivacy::Nobody
    } else {
        RemotePrivacy::Custom
    }
}

/// What a peer is currently doing in a chat.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TypingKind {
    Typing,
    Recording,
    Uploading,
    Choosing,
    Other,
}

/// Presence of another account as shown on the profile screen.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RemotePresence {
    Online,
    /// Last seen at this Unix timestamp.
    Offline(i64),
    /// Telegram hides the exact time beyond these buckets.
    Recently,
    LastWeek,
    LastMonth,
    Unknown,
}

/// One entry of the account's block list.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteBlockedUser {
    pub user_id: i64,
    pub name: String,
}

/// One `/command` a bot advertises.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteBotCommand {
    pub command: String,
    pub description: String,
}

/// One active Telegram session (device) of the signed-in account.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteSession {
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

/// Full profile of another account, shown when a private chat title is
/// tapped. `bio` is empty when the account has no `about` text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteUserProfile {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
    pub bio: String,
    pub premium: bool,
    /// The signed-in account has blocked this user.
    pub blocked: bool,
    /// The user is in the account's contact list.
    pub is_contact: bool,
    /// Online / last seen state.
    pub presence: RemotePresence,
}

/// One historical profile picture, downloaded into the app cache.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteProfilePhoto {
    /// Telegram photo id, stable across pages and usable as a cache key.
    pub id: i64,
    /// Server date in unix seconds.
    pub date: i64,
    /// Absolute path of the downloaded JPEG thumbnail.
    pub path: String,
    /// Absolute path of the animated avatar video, when the photo has one.
    pub video_path: Option<String>,
}

/// One story item, flattened for the UI.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStory {
    pub id: i64,
    pub peer_id: i64,
    pub date: i64,
    pub expires: i64,
    pub caption: String,
    pub viewed: bool,
    /// The account's own reaction, when it reacted to this story.
    pub sent_reaction: Option<String>,
    pub media: Option<MediaRef>,
}

/// All active stories of one peer, oldest first.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStoryPeer {
    pub peer_id: i64,
    /// Display name from the stories response, used when the chat cache has no
    /// row yet (e.g. a story from a user the account has not opened).
    pub name: String,
    pub max_read_id: i64,
    pub stories: Vec<RemoteStory>,
}

/// One viewer of a story, with an optional reaction.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStoryViewer {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub date: i64,
    pub reaction: Option<String>,
}

/// Options for [`TelegramSession::send_file`].
pub struct OutgoingFile<'a> {
    pub is_video: bool,
    pub duration_secs: u32,
    pub width: u32,
    pub height: u32,
    pub mime_type: &'a str,
}

/// One recent sticker, flattened for the picker.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteSticker {
    pub id: i64,
    /// Emoji the sticker is bound to (shown when a preview cannot be loaded).
    pub emoji: String,
    pub mime_type: String,
    pub animated: bool,
}

/// One installed sticker set, flattened for the "Stickers and emoji" screen.
///
/// Telegram sends sticker set ids as signed 64-bit integers, but they are
/// unsigned on the wire: the full `u64` range is valid and only the bit pattern
/// matters. Keep the public id unsigned and cast it back to `i64` when building
/// `InputStickerSet`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStickerSet {
    pub id: u64,
    /// Opaque hash required by `messages.uninstallStickerSet`.
    pub access_hash: i64,
    pub title: String,
    pub short_name: String,
    /// Number of stickers in the set.
    pub count: u32,
    /// Position in the installed list; smaller renders first.
    pub sort_order: i64,
    /// The set ships a cover thumbnail. Downloading it is a separate call.
    pub has_thumb: bool,
    /// The set is archived: still installed, but hidden from the main list.
    pub archived: bool,
}

/// One sticker of a previewed set: metadata only, never the file bytes.
///
/// The picker needs the id and hash to send or download the sticker later, the
/// emoji as a text placeholder, and the dimensions to reserve the right cell
/// shape before the preview image loads.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStickerItem {
    pub id: i64,
    pub access_hash: i64,
    /// Emoji the sticker is bound to; empty for older sets that omit `alt`.
    pub emoji: String,
    pub mime_type: String,
    pub width: u32,
    pub height: u32,
}

/// The contents of one sticker set fetched by [`TelegramSession::sticker_set_preview`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteStickerPreview {
    /// Unsigned on the wire, like [`RemoteStickerSet::id`].
    pub id: u64,
    pub access_hash: i64,
    pub title: String,
    pub short_name: String,
    /// `"regular"`, `"mask"` or `"emoji"`; UI turns it into a label.
    pub set_type: String,
    /// Server-reported size of the whole set, even when only the first
    /// [`STICKER_PREVIEW_LIMIT`] stickers are listed.
    pub count: u32,
    pub archived: bool,
    /// At most [`STICKER_PREVIEW_LIMIT`] items, in the server order.
    pub stickers: Vec<RemoteStickerItem>,
}

/// One downloaded Telegram custom emoji (premium emoji embedded in text).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CustomEmojiFile {
    /// Document id from `MessageEntity.document_id`.
    pub document_id: i64,
    /// Absolute or caller-relative path of the cached file on disk.
    pub path: String,
    /// MIME type reported by Telegram; the UI picks the renderer from it.
    pub mime_type: String,
}

/// One `load_custom_emoji` call fetches at most this many documents: an
/// incoming message cannot legitimately carry more distinct emoji, and the cap
/// keeps a malicious or corrupt entity list from flooding the network.
pub const CUSTOM_EMOJI_LIMIT: usize = 200;

/// Preview calls stop at this many stickers: a set can hold thousands and the
/// screen only renders metadata, so the rest would be wasted memory.
pub const STICKER_PREVIEW_LIMIT: usize = 120;

/// `contacts.search` returns at most this many peers; the contacts screen keeps
/// the same cap for both server and local filtering.
pub const CONTACT_SEARCH_LIMIT: usize = 50;

/// Cached sticker document: needed to send and to preview it.
#[derive(Clone)]
struct StickerEntry {
    input: grammers_client::tl::enums::InputDocument,
    thumbs: Vec<grammers_client::media::PhotoSize>,
    /// Full document, kept for the `upload.getFile` download path.
    document: grammers_client::tl::types::Document,
    /// MIME type from the document, used to pick the full-file extension.
    mime_type: String,
}

/// A document returned by `users.getSavedMusic`, kept so the profile can
/// download it later without a second listing.
type SavedMusicDocument = grammers_client::tl::types::Document;

/// One track from a Telegram profile's saved-music list.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteMusicTrack {
    pub document_id: i64,
    /// Needed to build an `InputDocument` for `account.saveMusic`.
    pub access_hash: i64,
    /// Opaque file reference from the listing; refreshed on expiry.
    pub file_reference: Vec<u8>,
    /// Empty when the uploader did not tag the file.
    pub title: String,
    /// Empty when the uploader did not tag the file.
    pub performer: String,
    pub duration_secs: i32,
    pub mime_type: String,
    /// Size in bytes reported by Telegram.
    pub size: i64,
}

/// One page of a profile's saved music.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteSavedMusic {
    /// Total number of tracks on the profile, not just this page.
    pub count: i32,
    pub tracks: Vec<RemoteMusicTrack>,
}

/// One saved contact.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteContact {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
    /// Raw access hash, needed to build an `InputUser` for contact mutations.
    /// Zero when Telegram did not return one (the peer cache is used then).
    pub access_hash: i64,
}

/// Outcome of importing one phone number into the contact list.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteImportedContact {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub phone: Option<String>,
    pub access_hash: i64,
    /// `false` when the number is not registered on Telegram: the request
    /// succeeded but the server returned it in `retry_contacts`.
    pub imported: bool,
}

/// One member of a group, megagroup or channel.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteParticipant {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub bot: bool,
    /// Creator or administrator of the group/channel.
    pub admin: bool,
}

/// Default rights of an ordinary member in a group, plus the account's own
/// role. Megagroups restrict members through `channel.default_banned_rights`,
/// so "false" here means the server would reject that action from a plain
/// participant.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RemoteGroupPermissions {
    pub can_post: bool,
    pub can_send_media: bool,
    pub can_create_polls: bool,
    /// The signed-in account is the owner or an administrator.
    pub is_admin: bool,
}

/// One pending request to join a channel or megagroup.
///
/// The request is only visible to administrators: Telegram answers everybody
/// else with `CHAT_ADMIN_REQUIRED`, which surfaces as [`MtError::Network`] so
/// the UI can hide the section instead of claiming the list is empty.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteJoinRequest {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    /// Unix seconds of the request.
    pub date: i64,
    /// Free-form message the requester attached, when the invite link asks for
    /// one.
    pub bio: Option<String>,
}

/// One invite link of a group or channel as an administrator sees it.
///
/// The list methods are administrator-only: Telegram answers everybody else
/// with `CHAT_ADMIN_REQUIRED`, surfaced as [`MtError::Network`] so the UI can
/// hide the section instead of claiming there are no links.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteInviteLink {
    /// Full `https://t.me/...` link.
    pub link: String,
    /// Administrator-provided name, when one was set.
    pub title: Option<String>,
    pub revoked: bool,
    /// The chat's primary link. It can be revoked and replaced, never deleted.
    pub permanent: bool,
    /// Number of accounts that joined through this link.
    pub usage: i64,
    /// Join cap; `None` means unlimited.
    pub limit: Option<i64>,
    /// Unix seconds after which the link stops working; `None` means forever.
    pub expire_date: Option<i64>,
    /// Display name of the administrator who created the link, when the report
    /// resolved that user.
    pub created_by: Option<String>,
}

/// One entry of `channels.getAdminLog`.
///
/// [`action`](Self::action) is a stable snake_case event type such as
/// `"participant_join"`; the UI turns it into a human sentence, so this crate
/// never ships user-visible English.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteAdminLogEntry {
    pub id: i64,
    /// Display name of the account that performed the action.
    pub user_name: String,
    pub action: String,
    /// Unix seconds of the event.
    pub date: i64,
}

/// One absolute statistic and the same value for the previous period.
///
/// Telegram reports both periods so the UI can render a trend instead of a
/// single number. [`growth_percent`](Self::growth_percent) turns the pair into
/// the percentage the statistics screen shows.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RemoteStatValue {
    pub current: f64,
    pub previous: f64,
}

impl RemoteStatValue {
    /// Change relative to the previous period, in percent.
    ///
    /// A zero previous value has no meaningful growth (the first period of a
    /// chat, or a metric that was empty), so it reports `0` instead of
    /// infinity. Negative values keep Telegram's own sign convention.
    pub fn growth_percent(&self) -> f64 {
        if self.previous == 0.0 {
            return 0.0;
        }
        (self.current - self.previous) / self.previous * 100.0
    }
}

/// One member of the "top posters" report of a megagroup.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteTopPoster {
    pub user_id: i64,
    /// Display name from the report's user table; empty when the server did not
    /// include that user.
    pub name: String,
    pub messages: i32,
    pub avg_chars: i32,
}

/// One administrator of the "top admins" report of a megagroup.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteTopAdmin {
    pub user_id: i64,
    /// Display name from the report's user table; empty when unknown.
    pub name: String,
    pub deleted: i32,
    pub kicked: i32,
    pub banned: i32,
}

/// One account from the "top inviters" report of a megagroup.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteTopInviter {
    pub user_id: i64,
    /// Display name from the report's user table; empty when unknown.
    pub name: String,
    pub invited: i32,
}

/// Views, shares and reactions of one recent channel post.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RemotePostInteractions {
    pub message_id: i64,
    pub views: i32,
    /// Telegram calls these "forwards"; the UI labels them shares.
    pub shares: i32,
    pub reactions: i32,
}

/// Statistics of a broadcast channel or a megagroup.
///
/// Both reports share the period and the trend shape but not the metrics:
/// broadcast channels have followers and per-post numbers, megagroups have
/// members, messages, viewers, posters and the top-account lists. Fields that
/// the chosen report does not carry stay `None`/empty, so the UI can render the
/// same struct for both kinds.
#[derive(Debug, Clone, PartialEq)]
pub struct RemoteChatStats {
    /// `true` for `stats.getBroadcastStats`, `false` for megagroups.
    pub broadcast: bool,
    /// First day of the reporting period, unix seconds.
    pub period_min_date: i32,
    /// Last day of the reporting period, unix seconds.
    pub period_max_date: i32,
    pub followers: Option<RemoteStatValue>,
    pub views_per_post: Option<RemoteStatValue>,
    pub shares_per_post: Option<RemoteStatValue>,
    pub reactions_per_post: Option<RemoteStatValue>,
    /// Subscribers who did not mute the channel, in percent.
    pub enabled_notifications_percent: Option<f64>,
    pub members: Option<RemoteStatValue>,
    pub messages: Option<RemoteStatValue>,
    pub viewers: Option<RemoteStatValue>,
    pub posters: Option<RemoteStatValue>,
    pub top_posters: Vec<RemoteTopPoster>,
    pub top_admins: Vec<RemoteTopAdmin>,
    pub top_inviters: Vec<RemoteTopInviter>,
    /// Recent channel posts, newest first.
    pub recent_posts: Vec<RemotePostInteractions>,
}

/// One participant who reacted to a message.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RemoteReactionActor {
    pub user_id: i64,
    pub name: String,
    pub username: Option<String>,
    pub emoticon: String,
    pub date: i64,
}

/// A peer resolved from a public username.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ResolvedChat {
    pub chat_id: i64,
    pub title: String,
    pub kind: RemoteChatKind,
}

#[derive(Debug, Clone, PartialEq)]
pub enum RemoteUpdate {
    NewMessage(RemoteMessage),
    MessageEdited(RemoteMessage),
    MessageDeleted {
        chat_id: Option<i64>,
        ids: Vec<i64>,
    },
    /// Ephemeral typing state; stored separately and never persisted.
    Typing {
        chat_id: i64,
        user_id: Option<i64>,
        kind: TypingKind,
    },
    /// A server-side read marker or dialog unread flag. `unread_count` is the
    /// authoritative remaining unread count when the update carries one;
    /// `unread_mark` is the explicit "mark as unread" dialog flag.
    ReadHistory {
        chat_id: i64,
        max_id: i64,
        outgoing: bool,
        unread_count: Option<u32>,
        unread_mark: Option<bool>,
    },
}

/// One poll of Telegram's QR login, see [`TelegramSession::qr_login`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QrLogin {
    pub url: Option<String>,
    pub expires_at: i64,
    pub step: LoginStep,
}

/// Wall clock in Unix seconds; the QR token expiry is an absolute timestamp.
fn unix_now() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|elapsed| elapsed.as_secs() as i64)
        .unwrap_or_default()
}

/// A connected Telegram session. Not `Sync` by itself because grammers owns
/// non-Sync internals, so the FFI wraps it in a mutex and calls it from one IO
/// thread at a time.
/// Latest typing hint of a chat: peer id, kind and when it arrived.
type TypingEntry = (Option<i64>, TypingKind, std::time::Instant);
type TypingMap = std::sync::Mutex<BTreeMap<i64, TypingEntry>>;

/// One server page of dialogs, from the main folder or the archive.
///
/// `exhausted` is only set when both the main dialog iterator and the archived
/// `messages.getDialogs` cursor reached their end. A transient network failure
/// keeps the cursor where it was and is reported through `error`, so the caller
/// can apply the rows that did arrive and retry from the same position.
#[derive(Debug, Clone, Default)]
pub struct RemoteDialogPage {
    pub dialogs: Vec<RemoteDialog>,
    /// Best-known server total (`main + archive`) when the server reported it.
    pub total: Option<u32>,
    pub exhausted: bool,
    /// This page contains archived dialogs (folder 1).
    pub archived: bool,
    /// 1-based page counter since the last cursor reset.
    pub page: u32,
    /// Non-fatal failure that cut this page short; the cursor is preserved.
    pub error: Option<String>,
}

/// Keyset position of the next archived-dialog request.
#[derive(Debug, Clone)]
struct ArchivedDialogCursor {
    offset_date: i32,
    offset_id: i32,
    offset_peer: tl::enums::InputPeer,
    total: Option<usize>,
    fetched: usize,
    started: bool,
    done: bool,
}

impl Default for ArchivedDialogCursor {
    fn default() -> Self {
        Self {
            offset_date: 0,
            offset_id: 0,
            offset_peer: tl::enums::InputPeer::Empty,
            total: None,
            fetched: 0,
            started: false,
            done: false,
        }
    }
}

/// Keyset position of the next archived page: date/id of the last top message
/// and the peer it belongs to.
#[derive(Debug, Clone)]
struct ArchivedOffset {
    date: i32,
    id: i32,
    peer: tl::enums::InputPeer,
}

/// One mapped raw archived page with its paging metadata.
#[derive(Debug, Default)]
struct ArchivedPage {
    dialogs: Vec<RemoteDialog>,
    total: Option<usize>,
    /// The response was a complete list (`Dialogs`) or `NotModified`.
    complete: bool,
    next: Option<ArchivedOffset>,
    /// Server-returned dialog count before pseudo entries were dropped.
    raw_len: usize,
}

/// Whether the archive cursor reached its end after one successful page.
/// `total` is only trusted when the server sent it; a short page is the
/// fallback signal, exactly like grammers' `last_chunk`.
fn archive_page_finished(
    received: usize,
    requested: usize,
    total: Option<usize>,
    fetched: usize,
    complete: bool,
) -> bool {
    complete || received < requested || total.is_some_and(|total| fetched >= total)
}

/// Combined server count. The archive is only added once the main iterator is
/// done; before that the archive count is unrelated to the visible prefix.
fn combined_dialog_total(
    main_done: bool,
    main_total: Option<usize>,
    archive_total: Option<usize>,
) -> Option<u32> {
    let total = if main_done {
        match (main_total, archive_total) {
            (Some(main), Some(archive)) => Some(main.saturating_add(archive)),
            (Some(main), None) => Some(main),
            (None, Some(archive)) => Some(archive),
            (None, None) => None,
        }
    } else {
        main_total
    };
    total.map(|total| total.min(u32::MAX as usize) as u32)
}

/// Advances the archived cursor after a successful page. A missing last peer
/// stops the cursor: another request would ask for the same page forever.
fn advance_archive_cursor(
    cursor: &mut ArchivedDialogCursor,
    received: usize,
    requested: usize,
    total: Option<usize>,
    complete: bool,
    next: Option<ArchivedOffset>,
) {
    let previous_offset = (cursor.offset_date, cursor.offset_id);
    let seen_page = cursor.started;
    cursor.started = true;
    cursor.fetched = cursor.fetched.saturating_add(received);
    if cursor.total.is_none() {
        cursor.total = total;
    }
    if let Some(next) = next {
        if seen_page && (next.date, next.id) == previous_offset {
            // The server repeated the same keyset position (for example when
            // the last message date was unavailable). Stop instead of asking
            // for the same page forever.
            cursor.done = true;
        } else {
            cursor.offset_date = next.date;
            cursor.offset_id = next.id;
            cursor.offset_peer = next.peer;
        }
    } else {
        cursor.done = true;
    }
    if archive_page_finished(received, requested, cursor.total, cursor.fetched, complete) {
        cursor.done = true;
    }
}

/// Server-side dialog pagination. `main` is the grammers iterator, which keeps
/// its own request offset, so consecutive pages never re-fetch a page. The
/// archive is paged manually because `iter_dialogs` is hard-wired to folder 0.
#[derive(Default)]
struct DialogSyncCursor {
    main: Option<grammers_client::client::DialogIter>,
    main_total: Option<usize>,
    /// `total()` is a network call; only try it once per connection.
    main_total_attempted: bool,
    main_done: bool,
    archive: ArchivedDialogCursor,
    page: u32,
}

pub struct TelegramSession {
    runtime: Runtime,
    client: Client,
    flow: LoginFlow,
    api_id: i32,
    api_hash: String,
    session: Arc<FileSession>,
    login_token: Option<grammers_client::client::LoginToken>,
    password_token: Option<grammers_client::client::PasswordToken>,
    /// State of one QR ("link a desktop device") login, kept between polls so
    /// the code on screen does not rotate and a migration keeps its token.
    qr: Option<qr::QrSession>,
    peers: BTreeMap<i64, PeerRef>,
    /// Resolved peer objects, kept only for profile-photo download.
    peer_objects: BTreeMap<i64, Peer>,
    /// Display names already seen for peers, keyed by Bot API dialog id. Shared
    /// with the update task so a later response without the peer table can
    /// still label a forwarded message.
    peer_names: Arc<Mutex<BTreeMap<i64, String>>>,
    /// Raw `InputUser` values for saved contacts, required to invite them to a
    /// new group. Filled by [`TelegramSession::fetch_contacts`].
    contact_inputs: BTreeMap<i64, grammers_client::tl::enums::InputUser>,
    /// Recent stickers with everything needed to send and preview them.
    stickers: BTreeMap<i64, StickerEntry>,
    /// Documents returned by `users.getSavedMusic`, keyed by document id, so
    /// the profile's play button can download without re-listing.
    saved_music_documents: BTreeMap<i64, SavedMusicDocument>,
    me: Option<String>,
    /// Telegram id of the signed-in user. Messages in the self chat (Saved
    /// Messages) come from the server with `out == false`, but they are written
    /// by this account and must behave as outgoing (edit, delivery status).
    me_id: Option<i64>,
    /// Same id shared with the update task, which starts before login.
    self_id: Arc<AtomicI64>,
    updates: Arc<Mutex<VecDeque<RemoteUpdate>>>,
    updates_start: Arc<Notify>,
    /// Latest typing state per chat (peer id, kind, received at).
    typing: Arc<TypingMap>,
    /// Dialog pages already delivered to the caller; see [`RemoteDialogPage`].
    dialog_sync: DialogSyncCursor,
    /// Folder definitions fetched for the current dialog sync cycle. Cached so
    /// every page can resolve memberships without another server round-trip.
    dialog_folders: Option<Vec<RemoteFolder>>,
    _pool: JoinHandle<()>,
    _updates: JoinHandle<()>,
}

impl TelegramSession {
    /// Opens the session file and starts the sender pool. Network connections
    /// are opened lazily by grammers on the first request.
    pub fn connect(
        config: TelegramConfig,
        session_key: Option<crate::session::SessionKey>,
    ) -> Result<Self, MtError> {
        config.validate()?;
        let proxy_url = config.validated_proxy_url()?;
        if let Some(parent) = config.session_path.parent() {
            std::fs::create_dir_all(parent).map_err(|error| MtError::Session(error.to_string()))?;
        }
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .thread_name("ayu-mtproto")
            .build()
            .map_err(|error| MtError::Session(error.to_string()))?;

        let session = Arc::new(FileSession::open(&config.session_path, session_key)?);
        let params = grammers_client::sender::ConnectionParams {
            proxy_url,
            ..Default::default()
        };
        let pool = grammers_client::SenderPool::with_configuration(
            Arc::clone(&session),
            config.api_id,
            params,
        );
        let client = Client::new(pool.handle.clone());
        let runner = runtime.spawn(pool.runner.run());
        // Process updates in order through grammers' stream. The FFI layer
        // drains this bounded queue when the app is in the foreground; if the
        // consumer is slow the oldest events are dropped rather than stalling
        // the network connection.
        let updates = Arc::new(Mutex::new(VecDeque::new()));
        let queue = Arc::clone(&updates);
        // The update task starts before login, so the account id arrives later
        // through this shared cell and marks Saved Messages rows as outgoing.
        let self_id = Arc::new(AtomicI64::new(0));
        let self_id_for_updates = Arc::clone(&self_id);
        let peer_names = Arc::new(Mutex::new(BTreeMap::new()));
        let peer_names_for_updates = Arc::clone(&peer_names);
        let client_for_updates = client.clone();
        let receiver = pool.updates;
        let start = Arc::new(Notify::new());
        let start_for_task = Arc::clone(&start);
        let updates_task = runtime.spawn(async move {
            // The update stream must not be created before login: grammers
            // resolves gaps against the session, which has no user until then.
            start_for_task.notified().await;
            let mut stream = match client_for_updates
                .stream_updates(
                    receiver,
                    grammers_client::sender::UpdatesConfiguration { catch_up: true },
                )
                .await
            {
                Ok(stream) => stream,
                Err(_) => return,
            };
            while let Ok((update, state, peers)) = stream.next_raw().await {
                let update = grammers_client::update::Update::from_raw(
                    &client_for_updates,
                    update,
                    state,
                    peers.handle(),
                );
                if let Some(mut item) = remote_update(&update, &peers, |id| {
                    peer_names_for_updates
                        .lock()
                        .unwrap_or_else(|poisoned| poisoned.into_inner())
                        .get(&id)
                        .cloned()
                }) {
                    let own_id = self_id_for_updates.load(Ordering::Relaxed);
                    if own_id != 0 {
                        match &mut item {
                            RemoteUpdate::NewMessage(message)
                            | RemoteUpdate::MessageEdited(message)
                                if message.chat_id == own_id =>
                            {
                                message.outgoing = true;
                            }
                            _ => {}
                        }
                    }
                    remember_remote_names(&peer_names_for_updates, &item);
                    let mut queue = queue
                        .lock()
                        .unwrap_or_else(|poisoned| poisoned.into_inner());
                    if queue.len() >= 512 {
                        queue.pop_front();
                    }
                    queue.push_back(item);
                }
            }
        });

        Ok(Self {
            runtime,
            client,
            flow: LoginFlow::new(),
            api_id: config.api_id,
            api_hash: config.api_hash,
            session,
            login_token: None,
            password_token: None,
            qr: None,
            peers: BTreeMap::new(),
            peer_objects: BTreeMap::new(),
            peer_names,
            contact_inputs: BTreeMap::new(),
            stickers: BTreeMap::new(),
            saved_music_documents: BTreeMap::new(),
            me: None,
            me_id: None,
            self_id,
            updates,
            updates_start: start,
            typing: Arc::new(Mutex::new(BTreeMap::new())),
            dialog_sync: DialogSyncCursor::default(),
            dialog_folders: None,
            _pool: runner,
            _updates: updates_task,
        })
    }

    pub fn is_authorized(&mut self) -> Result<bool, MtError> {
        let authorized = self
            .runtime
            .block_on(self.client.is_authorized())
            .map_err(|error| MtError::Network(error.to_string()))?;
        if authorized {
            self.flow.mark_authorized();
            self.updates_start.notify_one();
            if self.me.is_none() {
                if let Ok(user) = self.runtime.block_on(self.client.get_me()) {
                    self.remember_self(&user);
                }
            }
        }
        Ok(authorized)
    }

    pub fn login_step(&self) -> &LoginStep {
        self.flow.step()
    }

    pub fn me(&self) -> Option<&str> {
        self.me.as_deref()
    }

    fn remember_self(&mut self, user: &grammers_client::peer::User) {
        self.me = Some(user.full_name());
        self.me_id = user.id().bare_id();
        if let Some(id) = self.me_id {
            self.self_id.store(id, Ordering::Relaxed);
        }
    }

    /// Messages in Saved Messages come back with `out == false`; this account
    /// still wrote them, so the composer must treat them as outgoing.
    fn is_self_chat(&self, chat_id: i64) -> bool {
        self.me_id == Some(chat_id)
    }

    /// Drains updates received while the app was connected. Called from the
    /// foreground; never blocks the network task.
    pub fn take_updates(&self) -> Vec<RemoteUpdate> {
        let mut queue = self
            .updates
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        let drained: Vec<RemoteUpdate> = queue.drain(..).collect();
        drop(queue);
        let mut result = Vec::with_capacity(drained.len());
        for update in drained {
            match update {
                RemoteUpdate::Typing {
                    chat_id,
                    user_id,
                    kind,
                } => {
                    let mut typing = self
                        .typing
                        .lock()
                        .unwrap_or_else(|poisoned| poisoned.into_inner());
                    if kind == TypingKind::Other {
                        // Cancel/unsupported actions clear the hint.
                        typing.remove(&chat_id);
                    } else {
                        typing.insert(chat_id, (user_id, kind, std::time::Instant::now()));
                    }
                }
                other => result.push(other),
            }
        }
        result
    }

    /// Current typing state of a chat; hints expire after six seconds because
    /// Telegram sends no "stopped" update when the app closes.
    pub fn typing(&self, chat_id: i64) -> Option<TypingKind> {
        let mut typing = self
            .typing
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner());
        match typing.get(&chat_id) {
            Some((_, kind, at)) if at.elapsed() < std::time::Duration::from_secs(6) => Some(*kind),
            Some(_) => {
                typing.remove(&chat_id);
                None
            }
            None => None,
        }
    }

    /// Requests a login code. The returned step is always `AwaitingCode`.
    pub fn request_login_code(&mut self, phone: &str) -> Result<LoginStep, MtError> {
        if self.is_authorized()? {
            self.flow.mark_authorized();
            return Ok(self.flow.step().clone());
        }
        self.flow.begin(phone).map_err(MtError::Config)?;
        let token = self
            .runtime
            .block_on(self.client.request_login_code(phone, &self.api_hash))
            .map_err(|error| MtError::Network(error.to_string()))?;
        self.login_token = Some(token);
        self.password_token = None;
        Ok(self.flow.step().clone())
    }

    /// Submits the SMS/app code. Returns `AwaitingPassword` when the account
    /// has 2FA enabled, otherwise `Authorized`.
    pub fn submit_code(&mut self, code: &str) -> Result<LoginStep, MtError> {
        let token = self
            .login_token
            .take()
            .ok_or_else(|| MtError::Login("request a login code first".into()))?;
        match self
            .runtime
            .block_on(self.client.sign_in(&token, code.trim()))
        {
            Ok(user) => {
                self.me = Some(user.full_name());
                self.flow.mark_authorized();
                self.updates_start.notify_one();
                Ok(self.flow.step().clone())
            }
            Err(SignInError::PasswordRequired(password)) => {
                let hint = password.hint().map(str::to_string);
                self.password_token = Some(password);
                self.login_token = Some(token);
                self.flow
                    .request_password(hint.as_deref())
                    .map_err(MtError::Login)?;
                Ok(self.flow.step().clone())
            }
            Err(SignInError::InvalidCode) => {
                // Keep the token: Telegram allows retrying the same code hash.
                self.login_token = Some(token);
                Err(MtError::Login("invalid login code".into()))
            }
            Err(SignInError::SignUpRequired) => Err(MtError::Login(
                "account does not exist; sign up in an official client first".into(),
            )),
            Err(SignInError::Other(error)) => {
                self.login_token = Some(token);
                Err(MtError::Network(error.to_string()))
            }
            Err(SignInError::InvalidPassword(_)) => Err(MtError::Login("invalid password".into())),
        }
    }

    pub fn submit_password(&mut self, password: &str) -> Result<LoginStep, MtError> {
        let token = self
            .password_token
            .take()
            .ok_or_else(|| MtError::Login("no password was requested".into()))?;
        match self
            .runtime
            .block_on(self.client.check_password(token, password))
        {
            Ok(user) => {
                self.me = Some(user.full_name());
                self.flow.mark_authorized();
                self.updates_start.notify_one();
                Ok(self.flow.step().clone())
            }
            Err(SignInError::InvalidPassword(password)) => {
                self.password_token = Some(password);
                Err(MtError::Login("invalid password".into()))
            }
            Err(error) => Err(MtError::Login(error.to_string())),
        }
    }

    /// Exports a `tg://login?token=...` payload for the QR ("link a desktop
    /// device") login.
    ///
    /// While the cached token is more than [`qr::QR_REFRESH_MARGIN_SECS`] away
    /// from expiry the same payload is returned without a network round: the
    /// code on screen must stay scannable between polls. `random_id` identifies
    /// the whole attempt and survives refreshes, so a caller never mistakes a
    /// refreshed token for a different login.
    ///
    /// Returns [`QrToken::none`] when the account is still migrating to another
    /// data centre: the caller keeps polling instead of drawing a code.
    pub fn export_login_token(&mut self, except_ids: Vec<i64>) -> Result<QrToken, MtError> {
        if self.is_authorized()? {
            return Err(MtError::Login("already signed in".into()));
        }
        let random_id = self
            .qr
            .as_ref()
            .map(qr::QrSession::random_id)
            .unwrap_or_else(rand::random);
        // A pending DC migration owns the login: import its token first, there
        // is no point in exporting (or reusing) a code before the account moved.
        if let Some(migrate) = self.qr.as_ref().and_then(qr::QrSession::migrate).cloned() {
            match self.import_login_token(&migrate.token) {
                // An expired redirect token clears the migration; fall through
                // and export a new code the user can scan again.
                Ok(QrStatus::Expired) => {}
                Ok(_) => return Ok(QrToken::none(random_id)),
                Err(error) => return Err(error),
            }
        }
        let now = unix_now();
        if let Some(existing) = self.qr.as_ref() {
            if existing.is_fresh(now) {
                return Ok(existing.exported());
            }
        }
        let request = tl::functions::auth::ExportLoginToken {
            api_id: self.api_id,
            api_hash: self.api_hash.clone(),
            except_ids: except_ids.clone(),
        };
        match self.runtime.block_on(self.client.invoke(&request)) {
            Ok(tl::enums::auth::LoginToken::Token(token)) => {
                let session = qr::QrSession::new(
                    random_id,
                    token.token,
                    i64::from(token.expires),
                    except_ids,
                );
                let exported = session.exported();
                self.qr = Some(session);
                Ok(exported)
            }
            Ok(tl::enums::auth::LoginToken::Success(_)) => {
                self.qr = None;
                self.finish_qr_login()?;
                Err(MtError::Login("already signed in".into()))
            }
            Ok(tl::enums::auth::LoginToken::MigrateTo(migrate)) => {
                let session = self.qr.get_or_insert_with(|| {
                    qr::QrSession::new(random_id, Vec::new(), 0, except_ids)
                });
                session.set_migrate(migrate.dc_id, migrate.token);
                Err(MtError::QrMigrate {
                    dc_id: migrate.dc_id,
                })
            }
            Err(InvocationError::Rpc(error)) if error.name == "SESSION_PASSWORD_NEEDED" => {
                self.request_qr_password()?;
                Ok(QrToken::none(random_id))
            }
            Err(error) => Err(MtError::Network(error.to_string())),
        }
    }

    /// One poll of the QR login.
    ///
    /// Telegram has no "was the code scanned?" method: the client repeats
    /// `auth.exportLoginToken`, which answers `loginTokenSuccess` once the phone
    /// confirmed the code and `loginTokenMigrateTo` when the account lives on
    /// another data centre. The token handed to the UI is only used to detect a
    /// rotation and to key the pending migration.
    pub fn poll_login_token(&mut self, token: &[u8]) -> Result<QrStatus, MtError> {
        if self.is_authorized()? {
            self.flow.mark_authorized();
            return Ok(QrStatus::Success);
        }
        // A redirect token is imported, never exported again: only the target
        // DC can turn it into an authorisation.
        if let Some(migrate) = self.qr.as_ref().and_then(qr::QrSession::migrate).cloned() {
            return self.import_login_token(&migrate.token);
        }
        if token.is_empty() {
            if matches!(self.flow.step(), LoginStep::AwaitingPassword { .. }) {
                return Ok(self.qr_password_status());
            }
            return Err(MtError::InvalidArgument("empty login token".into()));
        }
        let except_ids = self
            .qr
            .as_ref()
            .map(|session| session.except_ids().to_vec())
            .unwrap_or_default();
        let request = tl::functions::auth::ExportLoginToken {
            api_id: self.api_id,
            api_hash: self.api_hash.clone(),
            except_ids,
        };
        match self.runtime.block_on(self.client.invoke(&request)) {
            Ok(tl::enums::auth::LoginToken::Token(fresh)) => {
                let rotated = self
                    .qr
                    .as_ref()
                    .map(|session| session.token() != fresh.token.as_slice())
                    .unwrap_or(true);
                if rotated {
                    // Keep the session copy in sync so a refresh shows the code
                    // the server still accepts.
                    if let Some(session) = self.qr.as_mut() {
                        session.replace_token(fresh.token, i64::from(fresh.expires));
                    }
                }
                Ok(QrStatus::Waiting)
            }
            Ok(tl::enums::auth::LoginToken::Success(_)) => {
                self.qr = None;
                self.finish_qr_login()?;
                Ok(QrStatus::Success)
            }
            Ok(tl::enums::auth::LoginToken::MigrateTo(migrate)) => {
                let random_id = self
                    .qr
                    .as_ref()
                    .map(qr::QrSession::random_id)
                    .unwrap_or_else(rand::random);
                let session = self.qr.get_or_insert_with(|| {
                    qr::QrSession::new(random_id, Vec::new(), 0, Vec::new())
                });
                session.set_migrate(migrate.dc_id, migrate.token);
                Err(MtError::QrMigrate {
                    dc_id: migrate.dc_id,
                })
            }
            Err(InvocationError::Rpc(error)) if error.name == "SESSION_PASSWORD_NEEDED" => {
                self.request_qr_password()?;
                Ok(self.qr_password_status())
            }
            Err(error) => Err(MtError::Network(error.to_string())),
        }
    }

    /// Submits a token through `auth.importLoginToken`.
    ///
    /// Telegram only uses this after `loginTokenMigrateTo`: the token has to be
    /// imported on the data centre that owns the account. The token is stored
    /// before the call, so a failed import is retried on the next poll without
    /// asking the user to scan again.
    pub fn import_login_token(&mut self, token: &[u8]) -> Result<QrStatus, MtError> {
        if token.is_empty() {
            return Err(MtError::InvalidArgument("empty login token".into()));
        }
        let target = self
            .qr
            .as_ref()
            .and_then(qr::QrSession::migrate)
            .filter(|migrate| migrate.token.as_slice() == token)
            .map(|migrate| migrate.dc_id);
        let request = tl::functions::auth::ImportLoginToken {
            token: token.to_vec(),
        };
        let imported = match target {
            Some(dc_id) => self
                .runtime
                .block_on(self.client.invoke_in_dc(dc_id, &request)),
            None => self.runtime.block_on(self.client.invoke(&request)),
        };
        match imported {
            Ok(tl::enums::auth::LoginToken::Success(_)) => {
                self.adopt_home_dc(target)?;
                self.qr = None;
                self.finish_qr_login()?;
                Ok(QrStatus::Success)
            }
            Ok(tl::enums::auth::LoginToken::MigrateTo(migrate)) => {
                let random_id = self
                    .qr
                    .as_ref()
                    .map(qr::QrSession::random_id)
                    .unwrap_or_else(rand::random);
                let session = self.qr.get_or_insert_with(|| {
                    qr::QrSession::new(random_id, Vec::new(), 0, Vec::new())
                });
                session.set_migrate(migrate.dc_id, migrate.token);
                Err(MtError::QrMigrate {
                    dc_id: migrate.dc_id,
                })
            }
            Ok(tl::enums::auth::LoginToken::Token(_)) => Ok(QrStatus::Waiting),
            Err(InvocationError::Rpc(error)) if error.name == "SESSION_PASSWORD_NEEDED" => {
                self.adopt_home_dc(target)?;
                self.request_qr_password()?;
                Ok(self.qr_password_status())
            }
            Err(InvocationError::Rpc(error))
                if error.name.starts_with("AUTH_TOKEN_EXPIRED")
                    || error.name.starts_with("AUTH_TOKEN_INVALID") =>
            {
                // The scanned code is gone; the UI shows a fresh one.
                self.qr = None;
                Ok(QrStatus::Expired)
            }
            Err(error) => Err(MtError::Network(error.to_string())),
        }
    }

    /// Accepts a code on the *already signed-in* device
    /// (`auth.acceptLoginToken`), i.e. the phone side of "link a desktop
    /// device". The Android UI shows codes instead, so it does not call this;
    /// the method exists for a future manual-token entry and for tooling.
    pub fn accept_login_token(&mut self, token: &[u8]) -> Result<(), MtError> {
        if token.is_empty() {
            return Err(MtError::InvalidArgument("empty login token".into()));
        }
        if !self.is_authorized()? {
            return Err(MtError::NotAuthorized);
        }
        let request = tl::functions::auth::AcceptLoginToken {
            token: token.to_vec(),
        };
        self.runtime
            .block_on(self.client.invoke(&request))
            .map(|_| ())
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Legacy one-shot used by the terminal tool: export a code, then poll once.
    pub fn qr_login(&mut self, except_ids: Vec<i64>) -> Result<QrLogin, MtError> {
        let token = self.export_login_token(except_ids)?;
        if token.is_empty() {
            return Ok(self.qr_result(None));
        }
        let status = self.poll_login_token(&token.token)?;
        Ok(QrLogin {
            url: if status == QrStatus::Waiting {
                Some(token.url)
            } else {
                None
            },
            expires_at: token.expires_at,
            step: self.flow.step().clone(),
        })
    }

    fn qr_result(&self, url: Option<String>) -> QrLogin {
        QrLogin {
            url,
            expires_at: 0,
            step: self.flow.step().clone(),
        }
    }

    fn qr_password_status(&self) -> QrStatus {
        let hint = match self.flow.step() {
            LoginStep::AwaitingPassword { hint } => hint.clone(),
            _ => None,
        };
        QrStatus::Password { hint }
    }

    /// A QR login that needed `loginTokenMigrateTo` must keep using the target
    /// DC for every later request.
    fn adopt_home_dc(&mut self, dc_id: Option<i32>) -> Result<(), MtError> {
        let Some(dc_id) = dc_id else {
            return Ok(());
        };
        self.runtime
            .block_on(self.session.set_home_dc_id(dc_id))
            .map_err(|error| MtError::Session(error.to_string()))
    }

    fn finish_qr_login(&mut self) -> Result<(), MtError> {
        if let Ok(user) = self.runtime.block_on(self.client.get_me()) {
            self.remember_self(&user);
        }
        self.flow.mark_authorized();
        self.updates_start.notify_one();
        Ok(())
    }

    fn request_qr_password(&mut self) -> Result<(), MtError> {
        let password = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::account::GetPassword {}))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::account::Password::Password(password) = password;
        let token = PasswordToken::new(password);
        let hint = token.hint().map(str::to_string);
        self.password_token = Some(token);
        self.flow.qr_password(hint.as_deref());
        Ok(())
    }

    pub fn logout(&mut self) -> Result<(), MtError> {
        self.runtime
            .block_on(self.client.sign_out())
            .map_err(|error| MtError::Network(error.to_string()))?;
        self.flow.reset();
        self.login_token = None;
        self.password_token = None;
        self.qr = None;
        self.peers.clear();
        self.peer_objects.clear();
        self.contact_inputs.clear();
        self.me = None;
        // Never carry dialog offsets across accounts: a new login may be a
        // different user with a completely different dialog list.
        self.dialog_sync = DialogSyncCursor::default();
        self.dialog_folders = None;
        Ok(())
    }

    /// Legacy archive wrapper: fetches up to `limit` archived dialogs from the
    /// beginning. New code uses [`TelegramSession::fetch_dialog_page`], which
    /// keeps a keyset cursor and never re-fetches a page.
    pub fn fetch_archived_dialogs(&mut self, limit: usize) -> Result<Vec<RemoteDialog>, MtError> {
        let mut cursor = ArchivedDialogCursor::default();
        let mut dialogs = Vec::new();
        while dialogs.len() < limit && !cursor.done {
            let page_limit = (limit - dialogs.len()).min(100);
            let (mut page, error) = self.fetch_archived_page(&mut cursor, page_limit);
            dialogs.append(&mut page);
            if let Some(error) = error {
                if dialogs.is_empty() {
                    return Err(MtError::Network(error));
                }
                break;
            }
        }
        Ok(dialogs)
    }

    /// One raw archived-dialog request. The cursor advances only after a
    /// successful response, so a network error never loses already fetched
    /// pages and a retry resumes at the same keyset position.
    fn fetch_archived_page(
        &mut self,
        cursor: &mut ArchivedDialogCursor,
        limit: usize,
    ) -> (Vec<RemoteDialog>, Option<String>) {
        use grammers_client::tl;

        let request_limit = limit.clamp(1, 100) as i32;
        let request = tl::functions::messages::GetDialogs {
            // Pinned archived dialogs come back again on later pages when this
            // flag stays false; grammers flips it for the main list too.
            exclude_pinned: cursor.started,
            folder_id: Some(1),
            offset_date: cursor.offset_date,
            offset_id: cursor.offset_id,
            offset_peer: cursor.offset_peer.clone(),
            limit: request_limit,
            hash: 0,
        };
        let response = match self.runtime.block_on(self.client.invoke(&request)) {
            Ok(response) => response,
            Err(error) => return (Vec::new(), Some(error.to_string())),
        };
        let page = self.map_archived_response(response, unix_now());
        let received = page.raw_len;
        advance_archive_cursor(
            cursor,
            received,
            request_limit as usize,
            page.total,
            page.complete,
            page.next,
        );
        (page.dialogs, None)
    }

    /// Maps one `messages.getDialogs` response for folder 1. Returns the rows
    /// plus the keyset position of the last raw dialog.
    fn map_archived_response(
        &mut self,
        response: tl::enums::messages::Dialogs,
        now_secs: i64,
    ) -> ArchivedPage {
        use std::collections::HashMap;

        let (raw_dialogs, raw_messages, raw_users, raw_chats, total, complete) = match response {
            tl::enums::messages::Dialogs::Dialogs(dialogs) => (
                dialogs.dialogs,
                dialogs.messages,
                dialogs.users,
                dialogs.chats,
                None,
                true,
            ),
            tl::enums::messages::Dialogs::Slice(dialogs) => (
                dialogs.dialogs,
                dialogs.messages,
                dialogs.users,
                dialogs.chats,
                Some(dialogs.count.max(0) as usize),
                false,
            ),
            tl::enums::messages::Dialogs::NotModified(dialogs) => {
                return ArchivedPage {
                    total: Some(dialogs.count.max(0) as usize),
                    complete: true,
                    ..ArchivedPage::default()
                };
            }
        };

        let raw_len = raw_dialogs.len();
        let mut users: HashMap<i64, tl::types::User> = HashMap::new();
        for user in raw_users {
            if let tl::enums::User::User(user) = user {
                users.insert(user.id, user);
            }
        }

        // One table serves both the archive rows and the next `offset_peer`.
        let mut inputs: HashMap<i64, tl::enums::InputPeer> = HashMap::new();
        let mut chat_titles: HashMap<i64, (String, bool, bool)> = HashMap::new();
        for chat in raw_chats {
            match chat {
                tl::enums::Chat::Chat(chat) => {
                    chat_titles.insert(chat.id, (chat.title.clone(), true, false));
                    inputs.insert(
                        chat.id,
                        tl::enums::InputPeer::Chat(tl::types::InputPeerChat { chat_id: chat.id }),
                    );
                }
                tl::enums::Chat::Channel(channel) => {
                    chat_titles.insert(
                        channel.id,
                        (channel.title.clone(), channel.megagroup, channel.broadcast),
                    );
                    if let Some(access_hash) = channel.access_hash {
                        inputs.insert(
                            channel.id,
                            tl::enums::InputPeer::Channel(tl::types::InputPeerChannel {
                                channel_id: channel.id,
                                access_hash,
                            }),
                        );
                    }
                }
                tl::enums::Chat::Forbidden(chat) => {
                    chat_titles.insert(chat.id, (chat.title.clone(), false, false));
                    inputs.insert(
                        chat.id,
                        tl::enums::InputPeer::Chat(tl::types::InputPeerChat { chat_id: chat.id }),
                    );
                }
                _ => {}
            }
        }
        for user in users.values() {
            if let Some(access_hash) = user.access_hash {
                inputs.insert(
                    user.id,
                    tl::enums::InputPeer::User(tl::types::InputPeerUser {
                        user_id: user.id,
                        access_hash,
                    }),
                );
            }
        }

        let mut messages: HashMap<i32, RemoteMessage> = HashMap::new();
        let mut message_dates: HashMap<i32, i32> = HashMap::new();
        for message in raw_messages {
            if let tl::enums::Message::Message(message) = message {
                let Some(chat_id) = raw_peer_id(&message.peer_id) else {
                    continue;
                };
                message_dates.insert(message.id, message.date);
                messages.insert(
                    message.id,
                    RemoteMessage {
                        id: i64::from(message.id),
                        chat_id,
                        sender_id: message.from_id.as_ref().and_then(raw_peer_id),
                        sent_at: i64::from(message.date),
                        text: message.message.clone(),
                        outgoing: message.out,
                        reply_to: None,
                        media: None,
                        reactions: Vec::new(),
                        poll: None,
                        grouped_id: message.grouped_id,
                        markup: Vec::new(),
                        entities: Vec::new(),
                        reply_keyboard: None,
                        forward_from_name: None,
                        forward_from_id: None,
                        sender_name: None,
                        anonymous_admin: raw_message_is_anonymous_admin(&message, chat_id),
                        web_page: None,
                        contact: None,
                        dice: None,
                        location: None,
                    },
                );
            }
        }

        let next = raw_dialogs.iter().rev().find_map(|raw| {
            let tl::enums::Dialog::Dialog(dialog) = raw else {
                // `Dialog::Folder` is the archive pseudo-entry itself.
                return None;
            };
            if dialog.top_message == 0 {
                return None;
            }
            let peer = inputs.get(&raw_peer_id(&dialog.peer)?)?.clone();
            Some(ArchivedOffset {
                date: message_dates.get(&dialog.top_message).copied().unwrap_or(0),
                id: dialog.top_message,
                peer,
            })
        });

        let mut result = Vec::with_capacity(raw_len);
        for raw in raw_dialogs {
            let tl::enums::Dialog::Dialog(dialog) = raw else {
                continue;
            };
            let Some(chat_id) = raw_peer_id(&dialog.peer) else {
                continue;
            };
            let (title, is_group, is_broadcast, is_bot, is_contact) = match &dialog.peer {
                tl::enums::Peer::User(peer) => {
                    let entry = users.get(&peer.user_id);
                    let title = entry
                        .map(|user| {
                            [
                                user.first_name.clone().unwrap_or_default(),
                                user.last_name.clone().unwrap_or_default(),
                            ]
                            .join(" ")
                            .trim()
                            .to_string()
                        })
                        .unwrap_or_default();
                    (
                        title,
                        false,
                        false,
                        entry.map(|user| user.bot).unwrap_or(false),
                        entry.map(|user| user.contact).unwrap_or(false),
                    )
                }
                tl::enums::Peer::Chat(peer) => (
                    chat_titles
                        .get(&peer.chat_id)
                        .map(|value| value.0.clone())
                        .unwrap_or_default(),
                    true,
                    false,
                    false,
                    false,
                ),
                tl::enums::Peer::Channel(peer) => {
                    let entry = chat_titles.get(&peer.channel_id);
                    (
                        entry.map(|value| value.0.clone()).unwrap_or_default(),
                        entry.map(|value| value.1).unwrap_or(false),
                        entry.map(|value| value.2).unwrap_or(false),
                        false,
                        false,
                    )
                }
            };
            if let Some(peer_ref) = inputs.get(&chat_id).and_then(peer_ref_from_input) {
                self.peers.insert(chat_id, peer_ref);
            }
            if !title.trim().is_empty() {
                self.remember_peer_name(chat_id, &title);
            }
            let muted = match &dialog.notify_settings {
                tl::enums::PeerNotifySettings::Settings(settings) => settings
                    .mute_until
                    .is_some_and(|until| i64::from(until) > now_secs),
            };
            let last_message = messages.get(&dialog.top_message).cloned();
            result.push(RemoteDialog {
                chat_id,
                kind: if is_group {
                    RemoteChatKind::Group
                } else if is_broadcast {
                    RemoteChatKind::Channel
                } else {
                    RemoteChatKind::Private
                },
                title,
                // `unread_mark` is the "mark as unread" flag: the dialog has
                // no unread messages but the user asked to keep it unread.
                // There is no separate column locally, so it surfaces as one
                // unread message and clears on the next server sync.
                unread_count: dialog
                    .unread_count
                    .max(if dialog.unread_mark { 1 } else { 0 })
                    as u32,
                pinned: dialog.pinned,
                archived: true,
                muted,
                is_bot,
                is_contact,
                is_group,
                is_broadcast,
                last_message,
            });
        }
        ArchivedPage {
            dialogs: result,
            total,
            complete,
            next,
            raw_len,
        }
    }

    /// Folder definitions in the account's tab order. `chatlist`-style folders
    /// (shared chat folders) are skipped: they need a separate peer context and
    /// do not appear in the normal tab strip.
    pub fn fetch_folders(&mut self) -> Result<Vec<RemoteFolder>, MtError> {
        let filters = self.raw_dialog_filters()?;
        let mut result = Vec::new();
        for (index, filter) in filters.iter().enumerate() {
            let tl::enums::DialogFilter::Filter(filter) = filter else {
                continue;
            };
            result.push(remote_folder_from_filter(index, filter));
        }
        Ok(result)
    }

    /// Saves a dialog folder and returns its id.
    ///
    /// `draft.id == 0` creates a folder with the next free id; any other id
    /// updates that folder in place. Type switches, pinned peers and the colour
    /// of an existing folder are preserved, because
    /// `messages.updateDialogFilter` replaces the whole definition.
    pub fn save_folder(&mut self, draft: FolderDraft) -> Result<i64, MtError> {
        use grammers_client::tl;
        let draft = draft.validate()?;
        let filters = self.raw_dialog_filters()?;
        let mut used_ids = Vec::new();
        let mut base = None;
        for filter in &filters {
            let Some(id) = dialog_filter_id(filter) else {
                continue;
            };
            used_ids.push(id);
            if draft.id != 0 && id == draft.id {
                if let tl::enums::DialogFilter::Filter(filter) = filter {
                    base = Some(filter.clone());
                }
            }
        }
        let (id, base) = if draft.id == 0 {
            let id = crate::folders::next_folder_id(&used_ids)
                .ok_or_else(|| MtError::InvalidArgument(FolderError::NoFreeId.to_string()))?;
            (id, None)
        } else {
            let base = base.ok_or_else(|| {
                MtError::InvalidArgument(format!("folder {} does not exist", draft.id))
            })?;
            (draft.id, Some(base))
        };
        let mut include_peers = Vec::with_capacity(draft.include_peers.len());
        for chat_id in &draft.include_peers {
            include_peers.push(self.input_peer_for(*chat_id)?);
        }
        let mut exclude_peers = Vec::with_capacity(draft.exclude_peers.len());
        for chat_id in &draft.exclude_peers {
            exclude_peers.push(self.input_peer_for(*chat_id)?);
        }
        let filter = tl::types::DialogFilter {
            contacts: base.as_ref().is_some_and(|item| item.contacts),
            non_contacts: base.as_ref().is_some_and(|item| item.non_contacts),
            groups: base.as_ref().is_some_and(|item| item.groups),
            broadcasts: base.as_ref().is_some_and(|item| item.broadcasts),
            bots: base.as_ref().is_some_and(|item| item.bots),
            exclude_muted: base.as_ref().is_some_and(|item| item.exclude_muted),
            exclude_read: base.as_ref().is_some_and(|item| item.exclude_read),
            exclude_archived: base.as_ref().is_some_and(|item| item.exclude_archived),
            title_noanimate: base.as_ref().is_some_and(|item| item.title_noanimate),
            id: id as i32,
            title: tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
                text: draft.title,
                entities: Vec::new(),
            }),
            emoticon: draft.emoticon,
            color: base.as_ref().and_then(|item| item.color),
            pinned_peers: base
                .as_ref()
                .map(|item| item.pinned_peers.clone())
                .unwrap_or_default(),
            include_peers,
            exclude_peers,
        };
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::UpdateDialogFilter {
                        id: id as i32,
                        filter: Some(tl::enums::DialogFilter::Filter(filter)),
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(id)
    }

    /// Deletes a dialog folder. Folder 0 (All chats) and the archive (1) are
    /// never deleted.
    pub fn delete_folder(&mut self, id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        if !(crate::folders::FIRST_FOLDER_ID..=crate::folders::LAST_FOLDER_ID).contains(&id) {
            return Err(MtError::InvalidArgument(format!("folder {id} is reserved")));
        }
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::UpdateDialogFilter {
                        id: id as i32,
                        filter: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Raw dialog filters as returned by `messages.getDialogFilters`.
    fn raw_dialog_filters(&mut self) -> Result<Vec<tl::enums::DialogFilter>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetDialogFilters {}),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::DialogFilters::Filters(filters) = response;
        Ok(filters.filters)
    }

    /// Returns peer ids in the server's pinned order (most recently pinned
    /// first) for the main folder.
    pub fn fetch_pinned_order(&mut self) -> Result<Vec<i64>, MtError> {
        use grammers_client::tl::enums::Peer as RawPeer;
        let response = self
            .runtime
            .block_on(self.client.invoke(
                &grammers_client::tl::functions::messages::GetPinnedDialogs { folder_id: 0 },
            ))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let grammers_client::tl::enums::messages::PeerDialogs::Dialogs(peers) = response;
        let mut result = Vec::with_capacity(peers.dialogs.len());
        for dialog in peers.dialogs {
            let grammers_client::tl::enums::Dialog::Dialog(dialog) = dialog else {
                continue;
            };
            let chat_id = match dialog.peer {
                RawPeer::User(peer) => peer.user_id,
                RawPeer::Chat(peer) => -peer.chat_id,
                RawPeer::Channel(peer) => -(1_000_000_000_000 + peer.channel_id),
            };
            result.push(chat_id);
        }
        Ok(result)
    }

    /// Fetches dialogs and remembers peer references so later calls can send
    /// messages without another username lookup.
    ///
    /// Compatibility wrapper: it starts at the top of the list every time.
    /// Callers that page through a large account use
    /// [`TelegramSession::fetch_dialog_page`], which keeps the server cursor.
    pub fn fetch_dialogs(&mut self, limit: usize) -> Result<Vec<RemoteDialog>, MtError> {
        let mut result = Vec::new();
        let now_secs = unix_now();
        let mut dialogs = self.client.iter_dialogs();
        while result.len() < limit {
            let Some(dialog) = self
                .runtime
                .block_on(dialogs.next())
                .map_err(|error| MtError::Network(error.to_string()))?
            else {
                break;
            };
            result.push(self.map_dialog(dialog, now_secs)?);
        }
        Ok(result)
    }

    /// Maps one grammers dialog into the remote row shared by every caller.
    fn map_dialog(
        &mut self,
        dialog: grammers_client::peer::Dialog,
        now_secs: i64,
    ) -> Result<RemoteDialog, MtError> {
        let chat_id = dialog
            .peer_id()
            .bot_api_dialog_id()
            .ok_or_else(|| MtError::Session("dialog without a stable id".into()))?;
        let peer_ref = dialog.peer_ref();
        self.peers.insert(chat_id, peer_ref);
        self.peer_objects.insert(chat_id, dialog.peer().clone());
        if let Some(name) = peer_forward_name(dialog.peer()) {
            self.remember_peer_name(chat_id, &name);
        }
        let kind = match dialog.peer() {
            Peer::User(user) if user.is_self() => RemoteChatKind::SavedMessages,
            Peer::User(_) => RemoteChatKind::Private,
            Peer::Group(_) | Peer::Community(_) => RemoteChatKind::Group,
            Peer::Channel(_) => RemoteChatKind::Channel,
        };
        let (unread_count, pinned) = raw_dialog_flags(&dialog);
        let (is_bot, is_contact, is_group, is_broadcast) = dialog_flags(&dialog);
        let last_message = dialog.last_message.as_ref().map(|message| {
            let media = message.media();
            let raw_media = raw_message_media(&message.raw);
            let (forward_from_name, forward_from_id) =
                message_forward(message, |chat_id| self.cached_forward_name(chat_id));
            RemoteMessage {
                id: i64::from(message.id()),
                chat_id,
                sender_id: message
                    .sender()
                    .and_then(|peer| peer.id().bot_api_dialog_id()),
                sent_at: message.date().as_second(),
                text: message_text(message.text(), media.as_ref(), raw_media),
                outgoing: message.outgoing(),
                reply_to: message.reply_to_message_id().map(i64::from),
                media: media.as_ref().and_then(media_metadata).map(|mut media| {
                    media.spoiler = message_spoiler(message);
                    media
                }),
                reactions: remote_reactions(message),
                poll: media.as_ref().and_then(media_poll),
                grouped_id: message.grouped_id(),
                markup: message_markup(message),
                entities: message_entities(message),
                reply_keyboard: message_reply_keyboard(message),
                forward_from_name,
                forward_from_id,
                sender_name: peer_display_name(message),
                anonymous_admin: grammers_message_is_anonymous_admin(message, chat_id),
                web_page: media.as_ref().and_then(web_page_metadata),
                contact: media.as_ref().and_then(contact_metadata),
                dice: media.as_ref().and_then(dice_metadata),
                location: media.as_ref().and_then(geo_metadata),
            }
        });
        Ok(RemoteDialog {
            chat_id,
            kind,
            title: dialog
                .peer()
                .name()
                .unwrap_or("Deleted account")
                .to_string(),
            unread_count,
            pinned,
            archived: false,
            muted: raw_dialog_muted(&dialog, now_secs),
            is_bot,
            is_contact,
            is_group,
            is_broadcast,
            last_message,
        })
    }

    /// Drops the server dialog cursor. Called after logout; a new session (and
    /// therefore an account switch) starts with a fresh cursor as well.
    pub fn reset_dialog_sync(&mut self) {
        self.dialog_sync = DialogSyncCursor::default();
        self.dialog_folders = None;
    }

    /// Remembers folder definitions for the running sync cycle.
    pub fn cache_dialog_folders(&mut self, folders: Option<Vec<RemoteFolder>>) {
        self.dialog_folders = folders;
    }

    /// Folder definitions fetched at the start of the current sync cycle.
    pub fn cached_dialog_folders(&self) -> Option<&[RemoteFolder]> {
        self.dialog_folders.as_deref()
    }

    /// Server progress without a network call: `(total, exhausted, pages)`.
    pub fn dialog_sync_progress(&self) -> (Option<u32>, bool, u32) {
        let total = combined_dialog_total(
            self.dialog_sync.main_done,
            self.dialog_sync.main_total,
            self.dialog_sync.archive.total,
        );
        (
            total,
            self.dialog_sync.main_done && self.dialog_sync.archive.done,
            self.dialog_sync.page,
        )
    }

    /// Returns the next server page of dialogs.
    ///
    /// The main folder is paged through the grammers iterator, whose internal
    /// request offset guarantees that a page is never requested twice. The
    /// archive (folder 1) is paged with `messages.getDialogs` keyset offsets
    /// because the iterator only covers folder 0. A failed request keeps the
    /// cursor at its last successful position; rows already collected for the
    /// current page are returned with `error` set so the caller can still apply
    /// them.
    pub fn fetch_dialog_page(&mut self, limit: usize) -> Result<RemoteDialogPage, MtError> {
        let limit = limit.clamp(1, 500);
        let now_secs = unix_now();
        let mut page = RemoteDialogPage::default();

        if self.dialog_sync.main_done && self.dialog_sync.archive.done {
            page.total = self.dialog_sync_progress().0;
            page.exhausted = true;
            page.page = self.dialog_sync.page;
            return Ok(page);
        }

        if !self.dialog_sync.main_done {
            if self.dialog_sync.main.is_none() {
                let mut iter = self.client.iter_dialogs();
                if !self.dialog_sync.main_total_attempted {
                    self.dialog_sync.main_total_attempted = true;
                    // `total()` is an extra request. A failure must not abort
                    // the page: the list is still usable without a count.
                    if let Ok(total) = self.runtime.block_on(iter.total()) {
                        self.dialog_sync.main_total = Some(total);
                    }
                }
                self.dialog_sync.main = Some(iter);
            }
            while page.dialogs.len() < limit {
                let next = {
                    let iter = self
                        .dialog_sync
                        .main
                        .as_mut()
                        .expect("main dialog cursor exists");
                    self.runtime.block_on(iter.next())
                };
                match next {
                    Ok(Some(dialog)) => match self.map_dialog(dialog, now_secs) {
                        Ok(dialog) => page.dialogs.push(dialog),
                        Err(error) => {
                            if page.dialogs.is_empty() {
                                return Err(error);
                            }
                            page.error = Some(error.to_string());
                            page.total = self.dialog_sync_progress().0;
                            page.page = self.dialog_sync.page;
                            return Ok(page);
                        }
                    },
                    Ok(None) => {
                        self.dialog_sync.main_done = true;
                        self.dialog_sync.main = None;
                        break;
                    }
                    Err(error) => {
                        if page.dialogs.is_empty() {
                            return Err(MtError::Network(error.to_string()));
                        }
                        page.error = Some(error.to_string());
                        page.total = self.dialog_sync_progress().0;
                        page.page = self.dialog_sync.page;
                        return Ok(page);
                    }
                }
            }
        }

        if self.dialog_sync.main_done
            && !self.dialog_sync.archive.done
            && page.dialogs.len() < limit
        {
            let remaining = limit - page.dialogs.len();
            // Move the cursor out so the parser can borrow `self`.
            let mut cursor = std::mem::take(&mut self.dialog_sync.archive);
            let (mut archived, error) = self.fetch_archived_page(&mut cursor, remaining);
            self.dialog_sync.archive = cursor;
            page.archived = !archived.is_empty();
            page.dialogs.append(&mut archived);
            if let Some(error) = error {
                page.error = Some(error);
            }
        }

        page.exhausted =
            self.dialog_sync.main_done && self.dialog_sync.archive.done && page.error.is_none();
        page.total = self.dialog_sync_progress().0;
        if !page.dialogs.is_empty() || page.exhausted {
            self.dialog_sync.page = self.dialog_sync.page.saturating_add(1);
        }
        page.page = self.dialog_sync.page;
        Ok(page)
    }

    /// One-off first page for the periodic reconcile pass.
    ///
    /// It uses a temporary iterator and does not touch the full-sync cursor:
    /// after a completed sync the app only needs the newest page plus updates,
    /// not another full traversal of a 1000+ dialog account.
    pub fn fetch_dialog_reconcile_page(
        &mut self,
        limit: usize,
    ) -> Result<RemoteDialogPage, MtError> {
        let limit = limit.clamp(1, 500);
        let mut iter = self.client.iter_dialogs();
        let total = self.runtime.block_on(iter.total()).ok();
        let mut page = RemoteDialogPage {
            total: total.map(|total| total.min(u32::MAX as usize) as u32),
            page: 1,
            ..RemoteDialogPage::default()
        };
        let now_secs = unix_now();
        while page.dialogs.len() < limit {
            match self.runtime.block_on(iter.next()) {
                Ok(Some(dialog)) => match self.map_dialog(dialog, now_secs) {
                    Ok(dialog) => page.dialogs.push(dialog),
                    Err(error) => {
                        if page.dialogs.is_empty() {
                            return Err(error);
                        }
                        page.error = Some(error.to_string());
                        break;
                    }
                },
                Ok(None) => {
                    page.exhausted = true;
                    break;
                }
                Err(error) => {
                    if page.dialogs.is_empty() {
                        return Err(MtError::Network(error.to_string()));
                    }
                    page.error = Some(error.to_string());
                    break;
                }
            }
        }
        Ok(page)
    }

    /// Loads a page of chat history.
    ///
    /// The request is issued directly instead of through `iter_messages`
    /// because Telegram sends the `users`/`chats` table next to the messages
    /// there, and that table is the only source of a forwarded sender's name
    /// when the server omitted `fwd_from.from_name`.
    pub fn fetch_history(
        &mut self,
        chat_id: i64,
        limit: usize,
        before_id: Option<i64>,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        if limit == 0 {
            return Ok(Vec::new());
        }
        let peer = self.peer_ref(chat_id)?;
        let mut result = Vec::new();
        let mut offset_id = before_id.unwrap_or(0).clamp(0, i32::MAX as i64) as i32;
        let mut remaining = limit;
        while remaining > 0 {
            let page_size = remaining.min(100);
            let request = tl::functions::messages::GetHistory {
                peer: (&peer).into(),
                offset_id,
                offset_date: 0,
                add_offset: 0,
                limit: page_size as i32,
                max_id: 0,
                min_id: 0,
                hash: 0,
            };
            let response = self
                .runtime
                .block_on(self.client.invoke(&request))
                .map_err(|error| MtError::Network(error.to_string()))?;
            let (messages, users, chats) = match response {
                tl::enums::messages::Messages::Messages(list) => {
                    (list.messages, list.users, list.chats)
                }
                tl::enums::messages::Messages::Slice(list) => {
                    (list.messages, list.users, list.chats)
                }
                tl::enums::messages::Messages::ChannelMessages(list) => {
                    (list.messages, list.users, list.chats)
                }
                tl::enums::messages::Messages::NotModified(_) => break,
            };
            if messages.is_empty() {
                break;
            }
            self.cache_history_peers(&users, &chats);
            let fetched = messages.len();
            for message in &messages {
                if let Some(mut remote) =
                    history_remote_message(message, chat_id, &users, &chats, |id| {
                        self.cached_forward_name(id)
                    })
                {
                    if self.is_self_chat(chat_id) {
                        remote.outgoing = true;
                    }
                    if let (Some(id), Some(name)) =
                        (remote.forward_from_id, remote.forward_from_name.as_deref())
                    {
                        self.remember_peer_name(id, name);
                    }
                    result.push(remote);
                }
            }
            remaining = remaining.saturating_sub(fetched);
            let next_offset = messages.last().map(|message| message.id()).unwrap_or(0);
            if fetched < page_size || next_offset <= 0 || next_offset == offset_id {
                break;
            }
            offset_id = next_offset;
        }
        Ok(result)
    }

    /// Persists the peer table of a history page in the session cache.
    ///
    /// grammers' update stream resolves gaps against cached peers and normally
    /// does this inside `iter_messages`; the direct request above must keep that
    /// side effect. A failed cache write must not fail the history page.
    fn cache_history_peers(&mut self, users: &[tl::enums::User], chats: &[tl::enums::Chat]) {
        if users.is_empty() && chats.is_empty() {
            return;
        }
        let mut infos = Vec::with_capacity(users.len() + chats.len());
        infos.extend(users.iter().map(grammers_session::types::PeerInfo::from));
        infos.extend(chats.iter().map(grammers_session::types::PeerInfo::from));
        let _ = self.runtime.block_on(self.session.cache_peers(infos));
    }

    /// "Forwarded from" name from the cache of peers resolved for dialogs and
    /// opened chats; used when a response carried no peer table.
    fn cached_forward_name(&self, chat_id: i64) -> Option<String> {
        if let Some(name) = self
            .peer_names
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .get(&chat_id)
            .cloned()
        {
            return forward_name(Some(&name));
        }
        self.peer_objects.get(&chat_id).and_then(peer_forward_name)
    }

    /// Remembers a peer display name for later messages whose response omits
    /// the peer table.
    fn remember_peer_name(&self, chat_id: i64, name: &str) {
        let Some(name) = forward_name(Some(name)) else {
            return;
        };
        self.peer_names
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .insert(chat_id, name);
    }

    /// Sends a text message as soon as the peer comes online.
    pub fn send_text_when_online(
        &mut self,
        chat_id: i64,
        text: &str,
        reply_to: Option<i64>,
    ) -> Result<RemoteMessage, MtError> {
        let text = text.trim();
        if text.is_empty() {
            return Err(MtError::Config("message text is empty".into()));
        }
        let peer = self.peer_ref(chat_id)?;
        let input = InputMessage::new()
            .text(text)
            .reply_to(reply_to.map(|id| id.min(i32::MAX as i64) as i32))
            .schedule_once_online();
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input))
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("sent message has no peer".into()))
    }

    pub fn send_text(
        &mut self,
        chat_id: i64,
        text: &str,
        reply_to: Option<i64>,
        silent: bool,
    ) -> Result<RemoteMessage, MtError> {
        let text = text.trim();
        if text.is_empty() {
            return Err(MtError::Config("message text is empty".into()));
        }
        let input = InputMessage::new()
            .text(text)
            .reply_to(reply_to.map(|id| id.min(i32::MAX as i64) as i32))
            .silent(silent);
        self.send_text_input(chat_id, reply_to, input)
    }

    /// Sends Markdown text with Telegram formatting entities.
    ///
    /// The markers are parsed before sending, so other clients show the
    /// formatting instead of the raw `**`, `_`, `~~` and backticks. The
    /// 4096-character limit is checked after parsing, on the text Telegram
    /// actually receives.
    pub fn send_text_formatted(
        &mut self,
        chat_id: i64,
        text: &str,
        reply_to: Option<i64>,
        silent: bool,
    ) -> Result<RemoteMessage, MtError> {
        let text = text.trim();
        if text.is_empty() {
            return Err(MtError::Config("message text is empty".into()));
        }
        let (clean, entities) = compose_markdown::parse(text).map_err(MtError::Config)?;
        let input = InputMessage::new()
            .text(clean)
            .fmt_entities(entities)
            .reply_to(reply_to.map(|id| id.min(i32::MAX as i64) as i32))
            .silent(silent);
        self.send_text_input(chat_id, reply_to, input)
    }

    fn send_text_input(
        &mut self,
        chat_id: i64,
        reply_to: Option<i64>,
        input: InputMessage,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(RemoteMessage {
            id: i64::from(message.id()),
            chat_id,
            sender_id: message
                .sender()
                .and_then(|peer| peer.id().bot_api_dialog_id()),
            sent_at: message.date().as_second(),
            text: message.text().to_string(),
            outgoing: message.outgoing(),
            reply_to,
            media: None,
            reactions: Vec::new(),
            poll: None,
            grouped_id: None,
            markup: Vec::new(),
            entities: message_entities(&message),
            reply_keyboard: None,
            forward_from_name: None,
            forward_from_id: None,
            sender_name: peer_display_name(&message),
            anonymous_admin: grammers_message_is_anonymous_admin(&message, chat_id),
            web_page: message.media().and_then(|media| web_page_metadata(&media)),
            contact: message.media().and_then(|media| contact_metadata(&media)),
            dice: message.media().and_then(|media| dice_metadata(&media)),
            location: message.media().and_then(|media| geo_metadata(&media)),
        })
    }

    /// Sends a poll or a quiz. `options` must contain 2..10 non-empty answers;
    /// `correct` is the zero-based index of the right answer of a quiz.
    pub fn send_poll(
        &mut self,
        chat_id: i64,
        question: &str,
        options: Vec<String>,
        multiple: bool,
        quiz: bool,
        correct: Option<i64>,
    ) -> Result<RemoteMessage, MtError> {
        let media = input_poll_media(question, &options, multiple, quiz, correct)?;
        let peer = self.peer_ref(chat_id)?;
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(media)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Votes for one answer of a poll and returns the message with the fresh
    /// voter counts. Telegram replaces the whole vote, so one option is sent.
    pub fn vote_poll(
        &mut self,
        chat_id: i64,
        message_id: i64,
        option_index: u32,
    ) -> Result<RemoteMessage, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        self.runtime
            .block_on(self.client.invoke(&tl::functions::messages::SendVote {
                peer: input,
                msg_id: id,
                options: vec![option_index.to_string().into_bytes()],
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        self.fetch_message(chat_id, message_id)
    }

    /// Shares a static location pin. Live locations are intentionally not
    /// supported; the app only needs "send my current position".
    pub fn send_location(
        &mut self,
        chat_id: i64,
        latitude: f64,
        longitude: f64,
    ) -> Result<RemoteMessage, MtError> {
        use grammers_client::tl;
        if !latitude.is_finite()
            || !longitude.is_finite()
            || !(-90.0..=90.0).contains(&latitude)
            || !(-180.0..=180.0).contains(&longitude)
        {
            return Err(MtError::Config(
                "latitude or longitude is out of range".into(),
            ));
        }
        let media = tl::enums::InputMedia::GeoPoint(tl::types::InputMediaGeoPoint {
            geo_point: tl::enums::InputGeoPoint::Point(tl::types::InputGeoPoint {
                lat: latitude,
                long: longitude,
                accuracy_radius: None,
            }),
        });
        let peer = self.peer_ref(chat_id)?;
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(media)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Shares a phone contact card built from a number and two name parts.
    ///
    /// Telegram ignores the vCard body, so it stays empty; the bubble draws the
    /// name and the number only.
    pub fn send_contact(
        &mut self,
        chat_id: i64,
        phone: &str,
        first_name: &str,
        last_name: &str,
    ) -> Result<RemoteMessage, MtError> {
        let media = input_contact_media(phone, first_name, last_name)?;
        let peer = self.peer_ref(chat_id)?;
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(media)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Sends a local file as a document; videos get the `InputVideo` attributes
    /// so Telegram streams them inline instead of showing a generic file.
    pub fn send_file(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
        caption: &str,
        file: OutgoingFile<'_>,
    ) -> Result<RemoteMessage, MtError> {
        use grammers_client::media::InputVideo;
        let peer = self.peer_ref(chat_id)?;
        let uploaded = self.upload(path)?;
        let input = if file.is_video {
            let video = InputVideo::new(uploaded)
                .size(
                    file.width.min(i32::MAX as u32) as i32,
                    file.height.min(i32::MAX as u32) as i32,
                )
                .duration(std::time::Duration::from_secs(u64::from(
                    file.duration_secs.max(1),
                )))
                .mime_type(if file.mime_type.is_empty() {
                    "video/mp4"
                } else {
                    file.mime_type
                });
            let media: grammers_client::tl::enums::InputMedia = video.into();
            InputMessage::new().media(media)
        } else {
            InputMessage::new().document(uploaded)
        };
        let input = if caption.trim().is_empty() {
            input
        } else {
            input.text(caption.trim())
        };
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input))
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Uploads a local file as a photo message.
    pub fn send_photo(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
        caption: &str,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let uploaded = self.upload(path)?;
        let mut input = InputMessage::new();
        let caption = caption.trim();
        if !caption.is_empty() {
            input = input.text(caption);
        }
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input.photo(uploaded)))
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Uploads 2..10 local images and sends them as one album.
    ///
    /// The caption, when non-empty, is attached to the first photo. The raw
    /// `messages.sendMultiMedia` call is used instead of a helper because the
    /// app needs the server rows (with their shared `grouped_id`) back.
    pub fn send_album(
        &mut self,
        chat_id: i64,
        paths: Vec<PathBuf>,
        caption: Option<String>,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        use grammers_client::tl;

        validate_album(&paths)?;
        let peer = self.peer_ref(chat_id)?;
        let caption = caption.unwrap_or_default();
        let caption = caption.trim();

        let mut uploaded = Vec::with_capacity(paths.len());
        for path in &paths {
            uploaded.push(self.upload(path)?);
        }

        let mut multi_media = Vec::with_capacity(uploaded.len());
        for (index, file) in uploaded.into_iter().enumerate() {
            let media = tl::enums::InputMedia::UploadedPhoto(tl::types::InputMediaUploadedPhoto {
                spoiler: false,
                live_photo: false,
                file: file.raw,
                stickers: None,
                ttl_seconds: None,
                video: None,
            });
            multi_media.push(tl::enums::InputSingleMedia::Media(
                tl::types::InputSingleMedia {
                    media,
                    random_id: rand::random(),
                    // Telegram shows the caption under the album; the server
                    // accepts it on any item and clients render it once.
                    message: if index == 0 {
                        caption.to_string()
                    } else {
                        String::new()
                    },
                    entities: None,
                },
            ));
        }

        let updates = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::SendMultiMedia {
                        silent: false,
                        background: false,
                        clear_draft: false,
                        peer: peer.into(),
                        reply_to: None,
                        schedule_date: None,
                        multi_media,
                        send_as: None,
                        noforwards: false,
                        update_stickersets_order: false,
                        invert_media: false,
                        quick_reply_shortcut: None,
                        effect: None,
                        allow_paid_floodskip: false,
                        allow_paid_stars: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;

        let mut result = album_messages(&updates, chat_id);
        if result.is_empty() {
            return Err(MtError::Session(
                "album messages were not returned by Telegram".into(),
            ));
        }
        result.sort_by_key(|message| message.id);
        Ok(result)
    }

    /// Uploads a local square video as a round video message ("video note").
    pub fn send_video_note(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
        width: u32,
        height: u32,
        duration_secs: u32,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let uploaded = self.upload(path)?;
        let video = grammers_client::media::InputVideo::new(uploaded)
            .round_message(true)
            .mime_type("video/mp4")
            .size(
                width.min(i32::MAX as u32) as i32,
                height.min(i32::MAX as u32) as i32,
            )
            .duration(std::time::Duration::from_secs(u64::from(
                duration_secs.max(1),
            )));
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(video)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Uploads a recorded voice message. `duration_secs` comes from the
    /// recorder and is what the bubble shows before playback metadata loads.
    pub fn send_voice(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
        duration_secs: u32,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let uploaded = self.upload(path)?;
        let audio = grammers_client::media::InputAudio::new(uploaded)
            .voice(true)
            .mime_type("audio/mp4")
            .duration(std::time::Duration::from_secs(u64::from(
                duration_secs.max(1),
            )));
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(audio)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Edits the text of an outgoing message and returns the server row.
    pub fn edit_message(
        &mut self,
        chat_id: i64,
        message_id: i64,
        text: &str,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        self.runtime
            .block_on(
                self.client
                    .edit_message(peer, id, InputMessage::new().text(text)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let messages = self
            .runtime
            .block_on(self.client.get_messages_by_id(peer, &[id]))
            .map_err(|error| MtError::Network(error.to_string()))?;
        messages
            .into_iter()
            .flatten()
            .next()
            .and_then(|message| remote_message(&message))
            .ok_or_else(|| MtError::Session("edited message was not returned".into()))
    }

    /// Forwards messages with the server's copy semantics (no "forwarded from"
    /// spoofing: the header is added by Telegram itself).
    pub fn forward_messages(
        &mut self,
        from_chat_id: i64,
        message_ids: &[i64],
        to_chat_id: i64,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        let source = self.peer_ref(from_chat_id)?;
        let destination = self.peer_ref(to_chat_id)?;
        let ids: Vec<i32> = message_ids
            .iter()
            .map(|id| (*id).clamp(1, i32::MAX as i64) as i32)
            .collect();
        if ids.is_empty() {
            return Err(MtError::Config("no messages to forward".into()));
        }
        let forwarded = self
            .runtime
            .block_on(self.client.forward_messages(destination, &ids, source))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(forwarded
            .into_iter()
            .flatten()
            .filter_map(|message| remote_message(&message))
            .collect())
    }

    /// Sets or clears the account's reaction on a message. `None` removes it.
    pub fn send_reaction(
        &mut self,
        chat_id: i64,
        message_id: i64,
        emoticon: Option<&str>,
    ) -> Result<(), MtError> {
        use grammers_client::message::InputReactions;
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        let reactions = match emoticon {
            Some(emoticon) => InputReactions::emoticon(emoticon),
            None => InputReactions::remove(),
        };
        self.runtime
            .block_on(self.client.send_reactions(peer, id, reactions))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Re-reads one message from the server (after a reaction or edit).
    /// Who reacted to a message, with the emoji each account left.
    pub fn message_reactions(
        &mut self,
        chat_id: i64,
        message_id: i64,
        limit: u32,
    ) -> Result<Vec<RemoteReactionActor>, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetMessageReactionsList {
                        peer: peer.into(),
                        id: message_id.clamp(1, i32::MAX as i64) as i32,
                        reaction: None,
                        offset: None,
                        limit: limit.clamp(1, 100) as i32,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::MessageReactionsList::List(list) = response;
        let users = participant_users(list.users);
        Ok(list
            .reactions
            .into_iter()
            .map(|entry| match entry {
                tl::enums::MessagePeerReaction::Reaction(reaction) => reaction,
            })
            .filter_map(|reaction| {
                let tl::enums::Peer::User(peer_user) = reaction.peer_id else {
                    return None;
                };
                let tl::enums::Reaction::Emoji(emoji) = reaction.reaction else {
                    return None;
                };
                let participant = remote_participant(users.get(&peer_user.user_id)?);
                Some(RemoteReactionActor {
                    user_id: peer_user.user_id,
                    name: participant.name,
                    username: participant.username,
                    emoticon: emoji.emoticon,
                    date: i64::from(reaction.date),
                })
            })
            .collect())
    }

    pub fn fetch_message(
        &mut self,
        chat_id: i64,
        message_id: i64,
    ) -> Result<RemoteMessage, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        let messages = self
            .runtime
            .block_on(self.client.get_messages_by_id(peer, &[id]))
            .map_err(|error| MtError::Network(error.to_string()))?;
        messages
            .into_iter()
            .flatten()
            .next()
            .and_then(|message| remote_message(&message))
            .ok_or_else(|| MtError::Session(format!("message {message_id} not found")))
    }

    /// Saved contacts with names, usernames and phone numbers.
    /// Slash commands advertised by a bot. Non-bot chats and bots with no
    /// command list return an empty vector; failures are not fatal for the UI.
    pub fn bot_commands(&mut self, chat_id: i64) -> Result<Vec<RemoteBotCommand>, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        if let Ok(peer) = self.peer_ref(chat_id) {
            if peer.id.kind() != PeerKind::User {
                return Ok(Vec::new());
            }
            let Some(user_id) = peer.id.bare_id() else {
                return Ok(Vec::new());
            };
            let bot = tl::enums::InputUser::User(tl::types::InputUser {
                user_id,
                access_hash: peer.auth.hash(),
            });
            let response = self.runtime.block_on(
                self.client
                    .invoke(&tl::functions::users::GetFullUser { id: bot }),
            );
            let Ok(tl::enums::users::UserFull::Full(full)) = response else {
                return Ok(Vec::new());
            };
            let tl::enums::UserFull::Full(user) = full.full_user;
            let Some(tl::enums::BotInfo::Info(info)) = user.bot_info else {
                return Ok(Vec::new());
            };
            return Ok(info
                .commands
                .unwrap_or_default()
                .into_iter()
                .map(|command| {
                    let tl::enums::BotCommand::Command(command) = command;
                    RemoteBotCommand {
                        command: command.command,
                        description: command.description,
                    }
                })
                .collect());
        }
        Ok(Vec::new())
    }

    /// Reports a peer for spam. The server may show the account a review notice.
    pub fn report_spam(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        self.runtime
            .block_on(self.client.invoke(&tl::functions::account::ReportPeer {
                peer: input,
                reason: tl::enums::ReportReason::InputReportReasonSpam,
                message: String::new(),
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Deletes the whole conversation on the server and in the local cache.
    pub fn clear_history(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() == PeerKind::Channel {
            let bare = peer
                .id
                .bare_id()
                .ok_or_else(|| MtError::Config("channel has no id".into()))?;
            let channel = input_channel(peer, bare);
            self.runtime
                .block_on(self.client.invoke(&tl::functions::channels::DeleteHistory {
                    for_everyone: true,
                    channel,
                    max_id: 0,
                }))
                .map_err(|error| MtError::Network(error.to_string()))?;
        } else {
            let input: tl::enums::InputPeer = peer.into();
            self.runtime
                .block_on(self.client.invoke(&tl::functions::messages::DeleteHistory {
                    just_clear: false,
                    revoke: true,
                    peer: input,
                    max_id: 0,
                    min_date: None,
                    max_date: None,
                }))
                .map_err(|error| MtError::Network(error.to_string()))?;
        }
        Ok(())
    }

    /// Deletes every message with `id <= max_id` in a chat.
    ///
    /// This is the "clear history up to this message" action: it revokes the
    /// messages for everyone where Telegram allows it (`revoke = true` /
    /// `for_everyone = true`). Channels and megagroups use
    /// `channels.deleteHistory`, the other peer kinds `messages.deleteHistory`.
    pub fn delete_history_until(&mut self, chat_id: i64, max_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        if max_id <= 0 {
            return Err(MtError::InvalidArgument(
                "max_id must be a positive message id".into(),
            ));
        }
        let peer = self.peer_ref(chat_id)?;
        let request = delete_history_request(peer.id.kind() == PeerKind::Channel, max_id);
        if request.channel {
            let bare = peer
                .id
                .bare_id()
                .ok_or_else(|| MtError::Config("channel has no id".into()))?;
            let channel = input_channel(peer, bare);
            self.runtime
                .block_on(self.client.invoke(&tl::functions::channels::DeleteHistory {
                    for_everyone: request.revoke,
                    channel,
                    max_id: request.max_id,
                }))
                .map_err(|error| MtError::Network(error.to_string()))?;
        } else {
            let input = input_peer(peer)?;
            self.runtime
                .block_on(self.client.invoke(&tl::functions::messages::DeleteHistory {
                    just_clear: false,
                    revoke: request.revoke,
                    peer: input,
                    max_id: request.max_id,
                    min_date: None,
                    max_date: None,
                }))
                .map_err(|error| MtError::Network(error.to_string()))?;
        }
        Ok(())
    }

    /// Adds an already known peer to the account's contacts. `phone` must be in
    /// international format; Telegram matches the contact by it.
    pub fn add_contact_for_user(
        &mut self,
        user_id: i64,
        first_name: &str,
        last_name: &str,
        phone: &str,
    ) -> Result<(), MtError> {
        use grammers_client::tl;

        let user = self.input_user(user_id)?;
        self.runtime
            .block_on(self.client.invoke(&tl::functions::contacts::AddContact {
                add_phone_privacy_exception: false,
                id: user,
                first_name: first_name.trim().to_string(),
                last_name: last_name.trim().to_string(),
                phone: phone.trim().to_string(),
                note: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Imports one phone number through `contacts.importContacts` (layer 233)
    /// and returns the matched Telegram user.
    ///
    /// This is the only way to add a contact without knowing its peer first:
    /// Telegram resolves the number server-side. A number that is not
    /// registered comes back in `retry_contacts`, which is reported as
    /// [`RemoteImportedContact::imported`] being `false` instead of an error.
    pub fn add_contact(
        &mut self,
        phone: &str,
        first_name: &str,
        last_name: &str,
    ) -> Result<RemoteImportedContact, MtError> {
        use grammers_client::tl;

        let phone = phone.trim().to_string();
        let first_name = first_name.trim().to_string();
        let last_name = last_name.trim().to_string();
        if phone.is_empty() {
            return Err(MtError::Config("phone is empty".into()));
        }
        if first_name.is_empty() {
            return Err(MtError::Config("first name is empty".into()));
        }
        let client_id = contact_client_id(&phone);
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::contacts::ImportContacts {
                        contacts: vec![input_phone_contact(
                            client_id,
                            &phone,
                            &first_name,
                            &last_name,
                        )],
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::contacts::ImportedContacts::Contacts(imported) = response;
        let Some(tl::enums::ImportedContact::Contact(entry)) = imported.imported.first() else {
            // `retry_contacts`: the phone has no Telegram account.
            return Ok(RemoteImportedContact {
                user_id: 0,
                name: format!("{first_name} {last_name}").trim().to_string(),
                username: None,
                phone: Some(phone),
                access_hash: 0,
                imported: false,
            });
        };
        let user = imported.users.iter().find_map(|user| match user {
            tl::enums::User::User(user) if user.id == entry.user_id => Some(user),
            _ => None,
        });
        let mut contact = match user {
            Some(user) => {
                let mut contact = remote_contact_from_user(user);
                if contact.phone.is_none() {
                    contact.phone = Some(phone.clone());
                }
                contact
            }
            None => RemoteContact {
                user_id: entry.user_id,
                name: format!("{first_name} {last_name}").trim().to_string(),
                username: None,
                phone: Some(phone),
                access_hash: 0,
            },
        };
        if contact.name.is_empty() {
            contact.name = format!("User {}", contact.user_id);
        }
        if contact.access_hash != 0 {
            self.contact_inputs.insert(
                contact.user_id,
                tl::enums::InputUser::User(tl::types::InputUser {
                    user_id: contact.user_id,
                    access_hash: contact.access_hash,
                }),
            );
        }
        Ok(RemoteImportedContact {
            user_id: contact.user_id,
            name: contact.name,
            username: contact.username,
            phone: contact.phone,
            access_hash: contact.access_hash,
            imported: true,
        })
    }

    /// Removes a user from the contact list (the account itself is untouched).
    ///
    /// `access_hash` comes from [`RemoteContact`]; zero falls back to the peer
    /// cache, which is enough for contacts opened from a chat.
    pub fn delete_contact(&mut self, user_id: i64, access_hash: i64) -> Result<bool, MtError> {
        use grammers_client::tl;

        if user_id == 0 {
            return Err(MtError::Config("user id is missing".into()));
        }
        let user = if access_hash != 0 {
            tl::enums::InputUser::User(tl::types::InputUser {
                user_id,
                access_hash,
            })
        } else {
            self.input_user(user_id)?
        };
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::contacts::DeleteContacts { id: vec![user] }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        self.contact_inputs.remove(&user_id);
        Ok(true)
    }

    /// Contacts matching `query` by name or username, as resolved by
    /// `contacts.search` (limited to [`CONTACT_SEARCH_LIMIT`]).
    ///
    /// An empty query falls back to the full saved list, so the screen can use
    /// one call for both the initial load and filtering.
    pub fn search_contacts(&mut self, query: &str) -> Result<Vec<RemoteContact>, MtError> {
        use grammers_client::tl;

        let query = query.trim();
        if query.is_empty() {
            return self.fetch_contacts();
        }
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::contacts::Search {
                broadcasts: false,
                bots: false,
                q: query.to_string(),
                limit: CONTACT_SEARCH_LIMIT as i32,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::contacts::Found::Found(found) = response;
        let mut result = Vec::new();
        let mut seen = std::collections::HashSet::new();
        for peer in found.my_results.iter().chain(found.results.iter()) {
            let tl::enums::Peer::User(peer) = peer else {
                continue;
            };
            if !seen.insert(peer.user_id) {
                continue;
            }
            let Some(user) = found.users.iter().find_map(|user| match user {
                tl::enums::User::User(user) if user.id == peer.user_id => Some(user),
                _ => None,
            }) else {
                continue;
            };
            result.push(remote_contact_from_user(user));
        }
        Ok(result)
    }

    /// `InputUser` with the cached access hash of `chat_id`.
    fn input_user(
        &mut self,
        chat_id: i64,
    ) -> Result<grammers_client::tl::enums::InputUser, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let user_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Config("not a user".into()))?;
        Ok(tl::enums::InputUser::User(tl::types::InputUser {
            user_id,
            access_hash: peer.auth.hash(),
        }))
    }

    /// Users blocked by the signed-in account.
    pub fn blocked_users(&mut self, limit: u32) -> Result<Vec<RemoteBlockedUser>, MtError> {
        use grammers_client::tl;

        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::contacts::GetBlocked {
                my_stories_from: false,
                offset: 0,
                limit: limit.clamp(1, 100) as i32,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let users = response.users();
        Ok(response
            .blocked()
            .into_iter()
            .filter_map(|entry| {
                let tl::enums::PeerBlocked::Blocked(entry) = entry;
                let user_id = raw_peer_id(&entry.peer_id)?;
                let name: String = users
                    .iter()
                    .find_map(|user| match user {
                        tl::enums::User::User(user) if user.id == user_id => {
                            let name = format!(
                                "{} {}",
                                user.first_name.clone().unwrap_or_default(),
                                user.last_name.clone().unwrap_or_default()
                            );
                            Some(name.trim().to_string())
                        }
                        _ => None,
                    })
                    .filter(|name| !name.is_empty())
                    .unwrap_or_else(|| format!("User {user_id}"));
                Some(RemoteBlockedUser { user_id, name })
            })
            .collect())
    }

    /// Server-side speech-to-text of a voice message. Returns an empty string
    /// while Telegram is still processing it (the caller may retry later).
    pub fn transcribe_audio(&mut self, chat_id: i64, message_id: i64) -> Result<String, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::TranscribeAudio {
                        peer: input,
                        msg_id: message_id as i32,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::TranscribedAudio::Audio(audio) = response;
        Ok(if audio.pending {
            String::new()
        } else {
            audio.text
        })
    }

    /// Current value of one account privacy rule.
    pub fn privacy(&mut self, key: &str) -> Result<RemotePrivacy, MtError> {
        use grammers_client::tl;

        let key = privacy_key(key)?;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::GetPrivacy { key }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::account::PrivacyRules::Rules(rules) = response;
        Ok(privacy_from_rules(&rules.rules))
    }

    /// Rewrites one account privacy rule. Custom user lists are replaced, which
    /// matches the three presets the settings screen offers.
    pub fn set_privacy(&mut self, key: &str, value: RemotePrivacy) -> Result<(), MtError> {
        use grammers_client::tl;

        let key = privacy_key(key)?;
        let rule = match value {
            RemotePrivacy::Everybody => tl::enums::InputPrivacyRule::InputPrivacyValueAllowAll,
            RemotePrivacy::Contacts => tl::enums::InputPrivacyRule::InputPrivacyValueAllowContacts,
            RemotePrivacy::Nobody => tl::enums::InputPrivacyRule::InputPrivacyValueDisallowAll,
            RemotePrivacy::Custom => {
                return Err(MtError::Config(
                    "custom privacy lists cannot be set from this screen".into(),
                ))
            }
        };
        self.runtime
            .block_on(self.client.invoke(&tl::functions::account::SetPrivacy {
                key,
                rules: vec![rule],
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Devices currently signed into this account.
    pub fn sessions(&mut self) -> Result<Vec<RemoteSession>, MtError> {
        use grammers_client::tl;

        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::GetAuthorizations {}),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::account::Authorizations::Authorizations(list) = response;
        Ok(list
            .authorizations
            .into_iter()
            .map(|session| {
                let tl::enums::Authorization::Authorization(raw) = session;
                RemoteSession {
                    hash: raw.hash,
                    device: raw.device_model,
                    platform: raw.platform,
                    app_name: raw.app_name,
                    ip: raw.ip,
                    country: raw.country,
                    created_at: i64::from(raw.date_created),
                    active_at: i64::from(raw.date_active),
                    current: raw.current,
                }
            })
            .collect())
    }

    /// Signs another device out by its session hash.
    pub fn terminate_session(&mut self, hash: i64) -> Result<(), MtError> {
        use grammers_client::tl;

        let confirmed = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::ResetAuthorization { hash }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        if !confirmed {
            return Err(MtError::Session("session termination was refused".into()));
        }
        Ok(())
    }

    pub fn fetch_contacts(&mut self) -> Result<Vec<RemoteContact>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::contacts::GetContacts { hash: 0 }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let contacts = match response {
            tl::enums::contacts::Contacts::Contacts(contacts) => contacts,
            _ => return Ok(Vec::new()),
        };
        let saved: std::collections::HashSet<i64> = contacts
            .contacts
            .iter()
            .map(|contact| match contact {
                tl::enums::Contact::Contact(contact) => contact.user_id,
            })
            .collect();
        let mut result = Vec::new();
        for user in contacts.users {
            let tl::enums::User::User(user) = user else {
                continue;
            };
            if !saved.contains(&user.id) {
                continue;
            }
            // A contact always carries an access hash; it is what lets
            // `messages.createChat` invite this account later.
            if let Some(access_hash) = user.access_hash {
                self.contact_inputs.insert(
                    user.id,
                    tl::enums::InputUser::User(tl::types::InputUser {
                        user_id: user.id,
                        access_hash,
                    }),
                );
            }
            result.push(remote_contact_from_user(&user));
        }
        result.sort_by_key(|contact| contact.name.to_lowercase());
        Ok(result)
    }

    /// Joins a public `t.me/name` chat or a private `t.me/+hash` invite and
    /// returns the joined peer, ready to be opened in the conversation screen.
    ///
    /// Public chats are joined with `channels.joinChannel`; "already a
    /// participant" is treated as success so pasting an old link still opens the
    /// chat. Private links go through `messages.importChatInvite`.
    pub fn join_chat(&mut self, link: &str) -> Result<ResolvedChat, MtError> {
        let text = link.trim();
        if text.is_empty() {
            return Err(MtError::Config("invite link is empty".into()));
        }
        let lower = text.to_lowercase();
        let private = lower.contains("t.me/+")
            || lower.contains("t.me/joinchat/")
            || lower.contains("telegram.me/+")
            || lower.contains("telegram.dog/+")
            || lower.contains("joinchat/");
        if private {
            let url = if lower.starts_with("http") {
                text.to_string()
            } else {
                format!("https://{text}")
            };
            let peer = self
                .runtime
                .block_on(self.client.accept_invite_link(&url))
                .map_err(|error| MtError::Network(error.to_string()))?
                .ok_or_else(|| MtError::Login("invite accepted but no chat was returned".into()))?;
            return self.resolved_chat_from_peer(peer);
        }

        let username = text
            .trim_start_matches("https://")
            .trim_start_matches("http://")
            .trim_start_matches("t.me/")
            .trim_start_matches("telegram.me/")
            .trim_start_matches('@')
            .trim_end_matches('/');
        let resolved = self.resolve_username(username)?;
        if matches!(
            resolved.kind,
            RemoteChatKind::Group | RemoteChatKind::Channel
        ) {
            if let Some(reference) = self.peers.get(&resolved.chat_id).copied() {
                match self.runtime.block_on(self.client.join_chat(reference)) {
                    Ok(_) => {}
                    // Already a member: the link still has to open the chat.
                    Err(error) if error.to_string().contains("USER_ALREADY_PARTICIPANT") => {}
                    Err(error) if error.to_string().contains("CHANNELS_TOO_MUCH") => {}
                    Err(error) => return Err(MtError::Network(error.to_string())),
                }
            }
        }
        Ok(resolved)
    }

    /// Auto-delete period of a chat in seconds; `0` means the timer is off.
    pub fn chat_ttl(&mut self, chat_id: i64) -> Result<i64, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        let period = match peer.id.kind() {
            PeerKind::User => {
                let user_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Config("not a user profile".into()))?;
                let input = tl::enums::InputUser::User(tl::types::InputUser {
                    user_id,
                    access_hash: peer.auth.hash(),
                });
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::users::GetFullUser { id: input }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::users::UserFull::Full(full) = response;
                match full.full_user {
                    tl::enums::UserFull::Full(user) => user.ttl_period,
                }
            }
            PeerKind::Chat => {
                let chat_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Config("chat has no id".into()))?;
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::messages::GetFullChat { chat_id }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                full_chat_ttl(response)
            }
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Config("channel has no id".into()))?;
                let channel = tl::enums::InputChannel::Channel(tl::types::InputChannel {
                    channel_id,
                    access_hash: peer.auth.hash(),
                });
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::channels::GetFullChannel { channel }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                full_chat_ttl(response)
            }
        };
        Ok(i64::from(period.unwrap_or(0)))
    }

    /// Turns the auto-delete timer of a chat on or off. The server answers with
    /// a service message, so the UI only needs to reload the chat.
    pub fn set_history_ttl(&mut self, chat_id: i64, period_secs: i64) -> Result<(), MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        self.runtime
            .block_on(self.client.invoke(&tl::functions::messages::SetHistoryTtl {
                peer: input,
                period: period_secs.clamp(0, i32::MAX as i64) as i32,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Blocks or unblocks another account. Both calls are idempotent on the
    /// server, so the UI can toggle without re-reading the current state.
    pub fn set_blocked(&mut self, chat_id: i64, blocked: bool) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let result = if blocked {
            self.runtime
                .block_on(self.client.invoke(&tl::functions::contacts::Block {
                    my_stories_from: false,
                    id: input,
                }))
        } else {
            self.runtime
                .block_on(self.client.invoke(&tl::functions::contacts::Unblock {
                    my_stories_from: false,
                    id: input,
                }))
        };
        result.map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Groups and channels shared with another account, newest activity first.
    pub fn common_chats(&mut self, chat_id: i64, limit: u32) -> Result<Vec<ResolvedChat>, MtError> {
        use grammers_client::tl;
        use grammers_session::types::{PeerId, PeerKind};

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() != PeerKind::User {
            return Err(MtError::Config("common chats need a user".into()));
        }
        let user_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Config("common chats need a user".into()))?;
        let input = tl::enums::InputUser::User(tl::types::InputUser {
            user_id,
            access_hash: peer.auth.hash(),
        });
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetCommonChats {
                        user_id: input,
                        max_id: 0,
                        limit: limit.clamp(1, 100) as i32,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let chats = match response {
            tl::enums::messages::Chats::Chats(list) => list.chats,
            tl::enums::messages::Chats::Slice(slice) => slice.chats,
        };
        let mut result = Vec::new();
        for chat in chats {
            let (peer_id, kind) = match &chat {
                tl::enums::Chat::Chat(raw) => (PeerId::chat(raw.id), RemoteChatKind::Group),
                tl::enums::Chat::Channel(raw) => (
                    PeerId::channel(raw.id),
                    if raw.megagroup {
                        RemoteChatKind::Group
                    } else {
                        RemoteChatKind::Channel
                    },
                ),
                _ => continue,
            };
            let Some(id) = peer_id.and_then(|id| id.bot_api_dialog_id()) else {
                continue;
            };
            let title = match &chat {
                tl::enums::Chat::Chat(raw) => raw.title.clone(),
                tl::enums::Chat::Channel(raw) => raw.title.clone(),
                _ => String::new(),
            };
            result.push(ResolvedChat {
                chat_id: id,
                title,
                kind,
            });
        }
        Ok(result)
    }

    /// Caches a freshly joined peer and maps it to the UI model.
    fn resolved_chat_from_peer(&mut self, peer: Peer) -> Result<ResolvedChat, MtError> {
        let chat_id = peer
            .id()
            .bot_api_dialog_id()
            .ok_or_else(|| MtError::Session("peer has no stable id".into()))?;
        let reference = self
            .runtime
            .block_on(peer.to_ref())
            .map_err(|error| MtError::Session(error.to_string()))?
            .ok_or_else(|| MtError::Session("peer has no cached authority".into()))?;
        self.peers.insert(chat_id, reference);
        let kind = match &peer {
            Peer::User(_) => RemoteChatKind::Private,
            Peer::Group(_) | Peer::Community(_) => RemoteChatKind::Group,
            Peer::Channel(_) => RemoteChatKind::Channel,
        };
        let title = peer
            .name()
            .map(str::to_string)
            .unwrap_or_else(|| format!("Chat {chat_id}"));
        self.peer_objects.insert(chat_id, peer);
        Ok(ResolvedChat {
            chat_id,
            title,
            kind,
        })
    }

    /// Resolves `@username` to a peer that can be opened and written to.
    pub fn resolve_username(&mut self, username: &str) -> Result<ResolvedChat, MtError> {
        let username = username.trim().trim_start_matches('@');
        if username.is_empty() {
            return Err(MtError::Config("username is empty".into()));
        }
        let peer = self
            .runtime
            .block_on(self.client.resolve_username(username))
            .map_err(|error| MtError::Network(error.to_string()))?
            .ok_or_else(|| MtError::Config("username not found".into()))?;
        let chat_id = peer
            .id()
            .bot_api_dialog_id()
            .ok_or_else(|| MtError::Session("peer has no stable id".into()))?;
        let reference = self
            .runtime
            .block_on(peer.to_ref())
            .map_err(|error| MtError::Session(error.to_string()))?
            .ok_or_else(|| MtError::Session("peer has no cached authority".into()))?;
        self.peers.insert(chat_id, reference);
        let kind = match &peer {
            Peer::User(user) if user.is_self() => RemoteChatKind::SavedMessages,
            Peer::User(_) => RemoteChatKind::Private,
            Peer::Group(_) | Peer::Community(_) => RemoteChatKind::Group,
            Peer::Channel(_) => RemoteChatKind::Channel,
        };
        let title = peer.name().unwrap_or(username).to_string();
        self.peer_objects.insert(chat_id, peer);
        Ok(ResolvedChat {
            chat_id,
            title,
            kind,
        })
    }

    /// Creates a basic group with saved contacts and caches the resulting peer
    /// so a message can be sent immediately.
    ///
    /// `member_ids` are Telegram user ids from [`TelegramSession::fetch_contacts`].
    /// Duplicates and non-positive ids are ignored; the title and at least one
    /// member are required. Contacts not cached yet are refreshed once.
    pub fn create_group(
        &mut self,
        title: &str,
        member_ids: &[i64],
    ) -> Result<ResolvedChat, MtError> {
        use grammers_client::tl;

        let title = title.trim();
        if title.is_empty() {
            return Err(MtError::Config("group title is empty".into()));
        }
        let mut members = Vec::new();
        let mut seen = std::collections::BTreeSet::new();
        for member_id in member_ids {
            if *member_id > 0 && seen.insert(*member_id) {
                members.push(*member_id);
            }
        }
        if members.is_empty() {
            return Err(MtError::Config("group needs at least one member".into()));
        }
        if members
            .iter()
            .any(|member_id| !self.contact_inputs.contains_key(member_id))
        {
            // The UI loads contacts before showing the picker; refreshing here
            // keeps the Rust API usable when called on its own.
            self.fetch_contacts()?;
        }
        let mut users = Vec::with_capacity(members.len());
        for member_id in &members {
            let input = self.contact_inputs.get(member_id).cloned().ok_or_else(|| {
                MtError::Config(format!("member {member_id} is not a saved contact"))
            })?;
            users.push(input);
        }

        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::messages::CreateChat {
                users,
                title: title.to_string(),
                ttl_period: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::InvitedUsers::Users(invited) = response;
        let Some((raw_chat_id, raw_chat)) = locate_created_group(&invited.updates, title) else {
            return Err(MtError::Session(
                "created group was not returned in updates".into(),
            ));
        };
        let chat_id = -raw_chat_id;
        let reference = PeerId::chat(raw_chat_id)
            .ok_or_else(|| MtError::Session("created group has no valid id".into()))?
            .to_ambient_ref();
        self.peers.insert(chat_id, reference);
        let created_title = raw_chat
            .as_ref()
            .map(|chat| chat.title.clone())
            .filter(|value| !value.is_empty())
            .unwrap_or_else(|| title.to_string());
        if let Some(chat) = raw_chat {
            self.peer_objects.insert(
                chat_id,
                Peer::from_raw(&self.client, tl::enums::Chat::Chat(chat)),
            );
        }
        Ok(ResolvedChat {
            chat_id,
            title: created_title,
            kind: RemoteChatKind::Group,
        })
    }

    /// Creates a broadcast channel and caches the resulting peer so the owner
    /// can post immediately.
    ///
    /// Only a title is required; `about` may be empty. The channel starts
    /// without subscribers, which is how Telegram creates broadcast channels.
    pub fn create_channel(&mut self, title: &str, about: &str) -> Result<ResolvedChat, MtError> {
        use grammers_client::tl;

        let title = title.trim();
        if title.is_empty() {
            return Err(MtError::Config("channel title is empty".into()));
        }
        let updates = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::channels::CreateChannel {
                broadcast: true,
                megagroup: false,
                for_import: false,
                forum: false,
                title: title.to_string(),
                about: about.trim().to_string(),
                geo_point: None,
                address: None,
                ttl_period: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let channel = locate_created_channel(&updates, title).ok_or_else(|| {
            MtError::Session("created channel was not returned in updates".into())
        })?;
        let chat_id = -(1_000_000_000_000 + channel.id);
        let peer_id = PeerId::channel(channel.id)
            .ok_or_else(|| MtError::Session("created channel has no valid id".into()))?;
        let peer = Peer::from_raw(&self.client, tl::enums::Chat::Channel(channel.clone()));
        let reference = match channel.access_hash {
            Some(hash) => PeerRef {
                id: peer_id,
                auth: PeerAuth::from_hash(hash),
            },
            None => self
                .runtime
                .block_on(peer.to_ref())
                .map_err(|error| MtError::Network(error.to_string()))?
                .ok_or_else(|| MtError::Session("created channel has no authority".into()))?,
        };
        self.peers.insert(chat_id, reference);
        self.peer_objects.insert(chat_id, peer);
        let created_title = if channel.title.is_empty() {
            title.to_string()
        } else {
            channel.title
        };
        Ok(ResolvedChat {
            chat_id,
            title: created_title,
            kind: RemoteChatKind::Channel,
        })
    }

    /// Recent members of a group, megagroup or channel.
    ///
    /// Megagroups and channels use `channels.getParticipants` with the
    /// `ChannelParticipantsRecent` filter; basic groups read
    /// `messages.getFullChat`, whose `ChatFull.participants` carries the member
    /// list. Deleted and empty accounts are skipped.
    pub fn fetch_participants(
        &mut self,
        chat_id: i64,
        limit: u32,
    ) -> Result<Vec<RemoteParticipant>, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        let limit = limit.clamp(1, 200) as usize;
        match peer.id.kind() {
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("channel has no id".into()))?;
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::channels::GetParticipants {
                                channel: input_channel(peer, channel_id),
                                filter:
                                    tl::enums::ChannelParticipantsFilter::ChannelParticipantsRecent,
                                offset: 0,
                                limit: limit as i32,
                                hash: 0,
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::channels::ChannelParticipants::Participants(result) = response
                else {
                    return Ok(Vec::new());
                };
                let admins: std::collections::BTreeSet<i64> = result
                    .participants
                    .iter()
                    .filter(|participant| {
                        matches!(
                            participant,
                            tl::enums::ChannelParticipant::Creator(_)
                                | tl::enums::ChannelParticipant::Admin(_)
                        )
                    })
                    .filter_map(channel_participant_user_id)
                    .collect();
                let users = participant_users(result.users);
                Ok(result
                    .participants
                    .iter()
                    .filter_map(channel_participant_user_id)
                    .filter_map(|user_id| {
                        let mut participant = remote_participant(users.get(&user_id)?);
                        participant.admin = admins.contains(&user_id);
                        Some(participant)
                    })
                    .take(limit)
                    .collect())
            }
            PeerKind::Chat => {
                let raw_chat_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("chat has no id".into()))?;
                let response = self
                    .runtime
                    .block_on(self.client.invoke(&tl::functions::messages::GetFullChat {
                        chat_id: raw_chat_id,
                    }))
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::messages::ChatFull::Full(full) = response;
                let users = participant_users(full.users);
                let participants = match full.full_chat {
                    tl::enums::ChatFull::Full(full) => match full.participants {
                        tl::enums::ChatParticipants::Participants(participants) => {
                            participants.participants
                        }
                        tl::enums::ChatParticipants::Forbidden(_) => Vec::new(),
                    },
                    // A basic-group lookup only returns `chatFull`; other
                    // variants carry counts but no member list.
                    _ => Vec::new(),
                };
                Ok(participants
                    .iter()
                    .filter_map(|participant| {
                        let user_id = participant.user_id();
                        let admin = basic_group_participant_is_admin(participant);
                        users.get(&user_id).map(|user| {
                            let mut row = remote_participant(user);
                            row.admin = admin;
                            row
                        })
                    })
                    .take(limit)
                    .collect())
            }
            PeerKind::User => Err(MtError::Config(
                "participants are only available for groups and channels".into(),
            )),
        }
    }

    /// Whether the signed-in account may send a new message to this chat.
    ///
    /// Private chats and basic groups always allow posting. Channels ask
    /// `channels.getParticipant` for the account itself: the owner and admins
    /// with `post_messages` may post, while a subscriber may not unless the
    /// channel is a megagroup that does not mute its members. Network failures
    /// surface as [`MtError::Network`] so the UI can keep the last known state
    /// instead of guessing.
    pub fn can_post(&mut self, chat_id: i64) -> Result<bool, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if !matches!(peer.id.kind(), PeerKind::Channel) {
            return Ok(true);
        }
        let channel_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("channel has no id".into()))?;
        // Cached dialog data separates broadcast channels from megagroups and
        // carries the default rights applied to ordinary members.
        let (broadcast, members_muted) = match self.peer_objects.get(&chat_id) {
            Some(Peer::Channel(channel)) => (
                channel.raw.broadcast && !channel.raw.megagroup,
                channel
                    .raw
                    .default_banned_rights
                    .as_ref()
                    .map(|rights| match rights {
                        tl::enums::ChatBannedRights::Rights(rights) => rights.send_messages,
                    })
                    .unwrap_or(false),
            ),
            _ => (false, false),
        };
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::channels::GetParticipant {
                        channel: input_channel(peer, channel_id),
                        participant: tl::enums::InputPeer::PeerSelf,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::channels::ChannelParticipant::Participant(result) = response;
        Ok(channel_can_post(
            &result.participant,
            broadcast,
            members_muted,
        ))
    }

    /// Default writing rights of an ordinary member in this chat plus the
    /// account's own admin/owner flag.
    ///
    /// Megagroups expose the member restrictions through
    /// `channel.default_banned_rights`; `channels.getParticipant(PeerSelf)`
    /// tells whether the signed-in account is an owner or administrator.
    /// Basic groups have no default member restrictions in Telegram, so they
    /// report all actions as allowed.
    pub fn group_permissions(&mut self, chat_id: i64) -> Result<RemoteGroupPermissions, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        match peer.id.kind() {
            PeerKind::User => Err(MtError::Config(
                "permissions are only available for groups and channels".into(),
            )),
            PeerKind::Chat => Ok(RemoteGroupPermissions {
                can_post: true,
                can_send_media: true,
                can_create_polls: true,
                is_admin: false,
            }),
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("channel has no id".into()))?;
                // `channels.getParticipant` reports the role; the member
                // defaults live on the cached channel object. Without it the
                // section is better hidden than filled with guessed values.
                let Some(Peer::Channel(channel)) = self.peer_objects.get(&chat_id) else {
                    return Err(MtError::Session("channel rights are not cached yet".into()));
                };
                if channel.raw.min {
                    // A min peer carries no rights; do not report defaults.
                    return Err(MtError::Session("channel rights are not loaded yet".into()));
                }
                let broadcast = channel.raw.broadcast && !channel.raw.megagroup;
                let default_rights = channel.raw.default_banned_rights.clone();
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::channels::GetParticipant {
                                channel: input_channel(peer, channel_id),
                                participant: tl::enums::InputPeer::PeerSelf,
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::channels::ChannelParticipant::Participant(result) = response;
                Ok(group_permissions_for_participant(
                    &result.participant,
                    broadcast,
                    default_rights.as_ref(),
                ))
            }
        }
    }

    /// Invites a public username to a group, megagroup or channel.
    ///
    /// The username is resolved to a user first; a channel or a group handle is
    /// rejected with [`MtError::Config`]. Inviting the signed-in account itself
    /// is rejected as well.
    pub fn invite_to_group(
        &mut self,
        chat_id: i64,
        username: &str,
    ) -> Result<RemoteParticipant, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let username = username.trim().trim_start_matches('@');
        if username.is_empty() {
            return Err(MtError::Config("username is empty".into()));
        }
        let resolved = self.resolve_username(username)?;
        let me = self
            .runtime
            .block_on(self.client.get_me())
            .map_err(|error| MtError::Network(error.to_string()))?;
        if me.id().bare_id() == Some(resolved.chat_id) {
            return Err(MtError::Config("cannot invite yourself".into()));
        }
        if resolved.kind != RemoteChatKind::Private {
            return Err(MtError::Config("username does not belong to a user".into()));
        }
        let user_peer = self
            .peers
            .get(&resolved.chat_id)
            .copied()
            .ok_or_else(|| MtError::Session("resolved user has no authority".into()))?;
        let input_user = tl::enums::InputUser::User(tl::types::InputUser {
            user_id: resolved.chat_id,
            access_hash: user_peer.auth.hash(),
        });
        let peer = self.peer_ref(chat_id)?;
        match peer.id.kind() {
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("channel has no id".into()))?;
                self.runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::channels::InviteToChannel {
                                channel: input_channel(peer, channel_id),
                                users: vec![input_user],
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            PeerKind::Chat => {
                let raw_chat_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("chat has no id".into()))?;
                self.runtime
                    .block_on(self.client.invoke(&tl::functions::messages::AddChatUser {
                        chat_id: raw_chat_id,
                        user_id: input_user,
                        fwd_limit: 0,
                    }))
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            PeerKind::User => {
                return Err(MtError::Config(
                    "can only invite to groups and channels".into(),
                ))
            }
        }
        let participant = self
            .peer_objects
            .get(&resolved.chat_id)
            .and_then(|peer| match peer {
                Peer::User(user) => remote_participant_from_peer(&user.raw),
                _ => None,
            })
            .unwrap_or_else(|| RemoteParticipant {
                user_id: resolved.chat_id,
                name: resolved.title,
                username: Some(username.to_string()),
                bot: false,
                admin: false,
            });
        Ok(participant)
    }

    /// Leaves a group or channel and drops its cached peer.
    pub fn leave_chat(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        match peer.id.kind() {
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("channel has no id".into()))?;
                self.runtime
                    .block_on(self.client.invoke(&tl::functions::channels::LeaveChannel {
                        channel: input_channel(peer, channel_id),
                    }))
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            PeerKind::Chat => {
                let raw_chat_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("chat has no id".into()))?;
                self.runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::messages::DeleteChatUser {
                                revoke_history: false,
                                chat_id: raw_chat_id,
                                // `inputUserSelf`: the server resolves the signed-in
                                // account without exposing its access hash here.
                                user_id: tl::enums::InputUser::UserSelf,
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            PeerKind::User => {
                return Err(MtError::Config("can only leave groups and channels".into()))
            }
        }
        self.peers.remove(&chat_id);
        self.peer_objects.remove(&chat_id);
        Ok(())
    }

    /// Removes a chat from the list: users lose the revoked history, groups and
    /// channels are left. The caller drops the local row.
    pub fn delete_dialog(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() == PeerKind::User {
            self.runtime
                .block_on(self.client.invoke(&tl::functions::messages::DeleteHistory {
                    just_clear: false,
                    revoke: true,
                    peer: peer.into(),
                    max_id: 0,
                    min_date: None,
                    max_date: None,
                }))
                .map_err(|error| MtError::Network(error.to_string()))?;
            self.peers.remove(&chat_id);
            self.peer_objects.remove(&chat_id);
            Ok(())
        } else {
            self.leave_chat(chat_id)
        }
    }

    /// Removes a member from a group, megagroup or channel.
    ///
    /// The account needs the "ban users" right; the server rejects the call
    /// otherwise and the error reaches the caller unchanged.
    pub fn kick_participant(&mut self, chat_id: i64, user_id: i64) -> Result<(), MtError> {
        let chat = self.peer_ref(chat_id)?;
        let user = self.peer_ref(user_id)?;
        self.runtime
            .block_on(self.client.kick_participant(chat, user))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Grants or revokes a standard moderator role.
    ///
    /// Promotion grants change-info, delete-messages, ban-users, invite-users
    /// and pin-messages; demotion clears every right, which turns the user back
    /// into a regular member.
    pub fn set_admin(&mut self, chat_id: i64, user_id: i64, admin: bool) -> Result<(), MtError> {
        let chat = self.peer_ref(chat_id)?;
        let user = self.peer_ref(user_id)?;
        let result = if admin {
            self.runtime.block_on(
                self.client
                    .set_admin_rights(chat, user)
                    .change_info(true)
                    .delete_messages(true)
                    .ban_users(true)
                    .invite_users(true)
                    .pin_messages(true),
            )
        } else {
            self.runtime
                .block_on(self.client.set_admin_rights(chat, user))
        };
        result.map_err(|error| MtError::Network(error.to_string()))
    }

    /// Renames a group or channel. Basic groups use `messages.editChatTitle`,
    /// megagroups and channels use `channels.editTitle`.
    pub fn edit_chat_title(&mut self, chat_id: i64, title: &str) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let title = title.trim();
        if title.is_empty() {
            return Err(MtError::Config("title cannot be empty".into()));
        }
        let peer = self.peer_ref(chat_id)?;
        let raw_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("chat has no id".into()))?;
        match peer.id.kind() {
            PeerKind::Channel => self
                .runtime
                .block_on(self.client.invoke(&tl::functions::channels::EditTitle {
                    channel: input_channel(peer, raw_id),
                    title: title.to_string(),
                }))
                .map(drop)
                .map_err(|error| MtError::Network(error.to_string())),
            PeerKind::Chat => self
                .runtime
                .block_on(self.client.invoke(&tl::functions::messages::EditChatTitle {
                    chat_id: raw_id,
                    title: title.to_string(),
                }))
                .map(drop)
                .map_err(|error| MtError::Network(error.to_string())),
            PeerKind::User => Err(MtError::Config(
                "only groups and channels have titles".into(),
            )),
        }
    }

    /// Renames a group or channel and, when [about] is not empty, replaces its
    /// description.
    ///
    /// Megagroups and channels use `channels.editTitle`; basic groups use
    /// `messages.editChatTitle`. A non-empty description goes through
    /// `messages.editChatAbout` for both kinds, so an empty value leaves the
    /// current description untouched instead of clearing it. Permissions are
    /// checked by the server and its error is returned unchanged.
    pub fn update_chat_info(
        &mut self,
        chat_id: i64,
        title: &str,
        about: &str,
    ) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let (title, about) = normalize_chat_info(title, about)?;
        let peer = self.peer_ref(chat_id)?;
        let raw_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("chat has no id".into()))?;
        match peer.id.kind() {
            PeerKind::Channel => self
                .runtime
                .block_on(self.client.invoke(&tl::functions::channels::EditTitle {
                    channel: input_channel(peer, raw_id),
                    title: title.clone(),
                }))
                .map(drop)
                .map_err(|error| MtError::Network(error.to_string()))?,
            PeerKind::Chat => self
                .runtime
                .block_on(self.client.invoke(&tl::functions::messages::EditChatTitle {
                    chat_id: raw_id,
                    title: title.clone(),
                }))
                .map(drop)
                .map_err(|error| MtError::Network(error.to_string()))?,
            PeerKind::User => {
                return Err(MtError::Config(
                    "only groups and channels have a title".into(),
                ))
            }
        }
        if !about.is_empty() {
            self.runtime
                .block_on(self.client.invoke(&tl::functions::messages::EditChatAbout {
                    peer: input_peer(peer)?,
                    about,
                }))
                .map(drop)
                .map_err(|error| MtError::Network(error.to_string()))?;
        }
        Ok(())
    }

    /// Sets the slow-mode interval of a megagroup or channel, in seconds
    /// (`0` turns it off). Basic groups reject the call.
    pub fn set_slow_mode(&mut self, chat_id: i64, seconds: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() != PeerKind::Channel {
            return Err(MtError::Config(
                "slow mode is only available in megagroups and channels".into(),
            ));
        }
        let channel_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("channel has no id".into()))?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::channels::ToggleSlowMode {
                        channel: input_channel(peer, channel_id),
                        seconds: seconds.clamp(0, 86_400) as i32,
                    }),
            )
            .map(drop)
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Pending join requests of a channel or megagroup.
    ///
    /// Uses `messages.getChatInviteImporters` with `requested`, which only the
    /// server keeps for chats that require an admin approval. A non-admin
    /// account gets `CHAT_ADMIN_REQUIRED` and therefore an error, never an
    /// empty list: the UI must hide the section rather than show "no requests".
    pub fn join_requests(&mut self, chat_id: i64) -> Result<Vec<RemoteJoinRequest>, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let report = self.invite_importers(peer)?;
        Ok(join_requests_from_report(
            report.importers.as_slice(),
            &participant_users(report.users),
        ))
    }

    /// Approves or declines one pending join request.
    ///
    /// `hideChatJoinRequest` needs the requester's `access_hash`, which the
    /// client only learns from the importer report, so the pending list is read
    /// first. Returns `false` when the user has no pending request (already
    /// handled by another admin, or never asked); a permission failure is an
    /// error instead of a silent `false`.
    pub fn resolve_join_request(
        &mut self,
        chat_id: i64,
        user_id: i64,
        approve: bool,
    ) -> Result<bool, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let report = self.invite_importers(peer)?;
        let users = participant_users(report.users);
        let Some(user) = users.get(&user_id) else {
            return Ok(false);
        };
        let access_hash = user
            .access_hash
            .ok_or_else(|| MtError::Network("join request user carries no access hash".into()))?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::HideChatJoinRequest {
                        approved: approve,
                        peer: input_peer(peer)?,
                        user_id: tl::enums::InputUser::User(tl::types::InputUser {
                            user_id,
                            access_hash,
                        }),
                    }),
            )
            .map(drop)
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(true)
    }

    /// The last [`ADMIN_LOG_LIMIT`] administrator actions, newest first.
    ///
    /// `events_filter` and `admins` stay empty so the list is the full journal
    /// Telegram keeps for the chat. Only administrators may read it; everybody
    /// else gets `CHAT_ADMIN_REQUIRED`, surfaced as [`MtError::Network`].
    pub fn admin_log(&mut self, chat_id: i64) -> Result<Vec<RemoteAdminLogEntry>, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() != PeerKind::Channel {
            return Err(MtError::Config(
                "the admin log is only available in channels and megagroups".into(),
            ));
        }
        let channel_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("channel has no id".into()))?;
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::channels::GetAdminLog {
                channel: input_channel(peer, channel_id),
                q: String::new(),
                events_filter: None,
                admins: None,
                max_id: 0,
                min_id: 0,
                limit: ADMIN_LOG_LIMIT,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::channels::AdminLogResults::Results(results) = response;
        Ok(admin_log_entries_from_report(
            results.events.as_slice(),
            &participant_users(results.users),
        ))
    }

    /// Statistics of a broadcast channel or a megagroup.
    ///
    /// Telegram exposes two different reports and requires the account to be an
    /// administrator: everybody else gets `CHAT_ADMIN_REQUIRED`, surfaced as
    /// [`MtError::Network`] so the UI can hide the section. Basic groups and
    /// private chats have no statistics at all and fail with
    /// [`MtError::Config`].
    pub fn chat_stats(&mut self, chat_id: i64) -> Result<RemoteChatStats, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        if peer.auth.hash() == 0 {
            return Err(MtError::Session("channel has no access hash".into()));
        }
        let (broadcast, megagroup) = channel_flags(self.peer_objects.get(&chat_id));
        let kind = stats_kind(broadcast, megagroup)?;
        let channel_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("channel has no id".into()))?;
        let channel = input_channel(peer, channel_id);
        match kind {
            ChatStatsKind::Broadcast => {
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::stats::GetBroadcastStats {
                                dark: false,
                                channel,
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::stats::BroadcastStats::Stats(stats) = response;
                Ok(broadcast_stats(stats))
            }
            ChatStatsKind::Megagroup => {
                let response = self
                    .runtime
                    .block_on(
                        self.client
                            .invoke(&tl::functions::stats::GetMegagroupStats {
                                dark: false,
                                channel,
                            }),
                    )
                    .map_err(|error| MtError::Network(error.to_string()))?;
                let tl::enums::stats::MegagroupStats::Stats(stats) = response;
                Ok(megagroup_stats(stats))
            }
        }
    }

    /// Reads the pending importer report of a channel or megagroup.
    fn invite_importers(
        &mut self,
        peer: PeerRef,
    ) -> Result<grammers_client::tl::types::messages::ChatInviteImporters, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        if peer.id.kind() != PeerKind::Channel {
            return Err(MtError::Config(
                "join requests are only available in channels and megagroups".into(),
            ));
        }
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetChatInviteImporters {
                        requested: true,
                        subscription_expired: false,
                        peer: input_peer(peer)?,
                        link: None,
                        q: None,
                        offset_date: 0,
                        offset_user: tl::enums::InputUser::Empty,
                        limit: JOIN_REQUEST_LIMIT,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::ChatInviteImporters::Importers(report) = response;
        Ok(report)
    }

    /// Returns the primary invite link for a group or channel, creating one on
    /// the server if the chat has none yet.
    pub fn export_invite_link(&mut self, chat_id: i64) -> Result<String, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::ExportChatInvite {
                        legacy_revoke_permanent: false,
                        request_needed: false,
                        peer: peer.into(),
                        expire_date: None,
                        usage_limit: None,
                        title: None,
                        subscription_pricing: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        match response {
            tl::enums::ExportedChatInvite::ChatInviteExported(invite) => Ok(invite.link),
            tl::enums::ExportedChatInvite::ChatInvitePublicJoinRequests => {
                Err(MtError::Config("chat only accepts join requests".into()))
            }
        }
    }

    /// All invite links of a group or channel: active rows first, revoked rows
    /// after them.
    ///
    /// Telegram returns the revoked list only to administrators, so a non-admin
    /// gets `CHAT_ADMIN_REQUIRED` as [`MtError::Network`] instead of an empty
    /// list. `admin_id` is the signed-in account because the account's own
    /// links are the ones being managed.
    pub fn exported_invites(&mut self, chat_id: i64) -> Result<Vec<RemoteInviteLink>, MtError> {
        use grammers_client::tl;

        let peer = self.peer_ref(chat_id)?;
        let mut links = Vec::new();
        for revoked in [false, true] {
            let response =
                self.runtime
                    .block_on(self.client.invoke(
                        &tl::functions::messages::GetExportedChatInvites {
                            revoked,
                            peer: input_peer(peer)?,
                            admin_id: tl::enums::InputUser::UserSelf,
                            offset_date: None,
                            offset_link: None,
                            limit: INVITE_LINK_LIMIT,
                        },
                    ))
                    .map_err(|error| MtError::Network(error.to_string()))?;
            let tl::enums::messages::ExportedChatInvites::Invites(report) = response;
            let users = participant_users(report.users);
            links.extend(invite_links_from_report(&report.invites, &users));
        }
        Ok(links)
    }

    /// Creates a new invite link.
    ///
    /// `expire_seconds` counts from now and `usage_limit` caps successful
    /// joins. Zero and negative values mean "no limit", matching the create
    /// dialog. A blank title is omitted instead of being sent as an empty name.
    pub fn create_invite_link(
        &mut self,
        chat_id: i64,
        title: &str,
        expire_seconds: Option<i64>,
        usage_limit: Option<i64>,
    ) -> Result<RemoteInviteLink, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let expire_date = expire_seconds
            .filter(|seconds| *seconds > 0)
            .map(|seconds| unix_now().saturating_add(seconds).min(i64::from(i32::MAX)) as i32);
        let usage_limit = usage_limit
            .filter(|limit| *limit > 0)
            .map(|limit| limit.min(i64::from(i32::MAX)) as i32);
        let title = title.trim();
        let request = export_invite_request(
            input_peer(peer)?,
            (!title.is_empty()).then(|| title.to_string()),
            expire_date,
            usage_limit,
        );
        let response = self
            .runtime
            .block_on(self.client.invoke(&request))
            .map_err(|error| MtError::Network(error.to_string()))?;
        invite_link_from_export(response)
    }

    /// Revokes one invite link and returns it in its revoked state.
    ///
    /// Revoking the primary link also makes Telegram issue a new primary link;
    /// the next list refresh shows both rows. The returned row is the link that
    /// was revoked.
    pub fn revoke_invite_link(
        &mut self,
        chat_id: i64,
        link: &str,
    ) -> Result<RemoteInviteLink, MtError> {
        use grammers_client::tl;

        let link = invite_link_argument(link)?;
        let peer = self.peer_ref(chat_id)?;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::EditExportedChatInvite {
                        revoked: true,
                        peer: input_peer(peer)?,
                        link,
                        expire_date: None,
                        usage_limit: None,
                        request_needed: None,
                        title: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        invite_link_from_response(response)
    }

    /// Removes a revoked invite link from the chat's list.
    ///
    /// Telegram refuses to delete an active link, so the UI only offers this
    /// for revoked rows. The server's error is returned unchanged.
    pub fn delete_revoked_invite(&mut self, chat_id: i64, link: &str) -> Result<(), MtError> {
        use grammers_client::tl;

        let link = invite_link_argument(link)?;
        let peer = self.peer_ref(chat_id)?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::DeleteExportedChatInvite {
                        peer: input_peer(peer)?,
                        link,
                    }),
            )
            .map(drop)
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Replaces the signed-in account's profile photo.
    ///
    /// The image is uploaded first (`upload_file`) and then attached with
    /// `photos.uploadProfilePhoto`, which is the layer 233 field layout without
    /// the optional video. Validation happens before the upload, so a rejected
    /// file costs no bandwidth.
    pub fn set_own_photo(&mut self, path: &std::path::Path) -> Result<bool, MtError> {
        use grammers_client::tl;
        validate_avatar_file(path)?;
        let uploaded = self.upload(path)?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::photos::UploadProfilePhoto {
                        fallback: false,
                        bot: None,
                        file: Some(uploaded.raw),
                        video: None,
                        video_start_ts: None,
                        video_emoji_markup: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(true)
    }

    /// Replaces a group's or channel's photo.
    ///
    /// Megagroups and channels use `channels.editPhoto`, basic groups use
    /// `messages.editChatPhoto`. The server enforces the admin right and its
    /// error is returned unchanged; user peers have no chat photo at all.
    pub fn set_chat_photo(
        &mut self,
        chat_id: i64,
        path: &std::path::Path,
    ) -> Result<bool, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        validate_avatar_file(path)?;
        let peer = self.peer_ref(chat_id)?;
        let raw_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Session("chat has no id".into()))?;
        let uploaded = self.upload(path)?;
        let photo =
            tl::enums::InputChatPhoto::InputChatUploadedPhoto(tl::types::InputChatUploadedPhoto {
                file: Some(uploaded.raw),
                video: None,
                video_start_ts: None,
                video_emoji_markup: None,
            });
        let result = match peer.id.kind() {
            PeerKind::Channel => {
                self.runtime
                    .block_on(self.client.invoke(&tl::functions::channels::EditPhoto {
                        channel: input_channel(peer, raw_id),
                        photo,
                    }))
            }
            PeerKind::Chat => {
                self.runtime
                    .block_on(self.client.invoke(&tl::functions::messages::EditChatPhoto {
                        chat_id: raw_id,
                        photo,
                    }))
            }
            PeerKind::User => {
                return Err(MtError::Config(
                    "only groups and channels have a photo".into(),
                ))
            }
        };
        result.map_err(|error| MtError::Network(error.to_string()))?;
        Ok(true)
    }

    /// Updates the signed-in account's name and bio.
    ///
    /// Blank values are omitted, so a missing bio fetch can never wipe the
    /// stored one; only the username has an explicit "clear" path.
    pub fn update_profile(
        &mut self,
        first_name: &str,
        last_name: &str,
        about: &str,
    ) -> Result<(), MtError> {
        use grammers_client::tl;
        self.runtime
            .block_on(self.client.invoke(&tl::functions::account::UpdateProfile {
                first_name: Some(first_name.trim().to_string()).filter(|value| !value.is_empty()),
                last_name: Some(last_name.trim().to_string()).filter(|value| !value.is_empty()),
                about: Some(about.trim().to_string()),
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Changes the signed-in account's public username. `None` or a blank value
    /// removes it. Returns the username that is now set (also `None` when cleared).
    pub fn update_username(&mut self, username: Option<String>) -> Result<Option<String>, MtError> {
        use grammers_client::tl;
        let normalized = normalize_username(username.as_deref())?;
        let user = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::account::UpdateUsername {
                username: normalized.clone().unwrap_or_default(),
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        // Prefer the value Telegram stored: it is the authoritative casing, and
        // `None` there means the account really has no username now.
        Ok(match user {
            tl::enums::User::User(raw) => raw.username.or(normalized),
            tl::enums::User::Empty(_) => normalized,
        })
    }

    /// Identity of the signed-in account (name, username, phone, bio).
    pub fn fetch_self_profile(&mut self) -> Result<RemoteSelfProfile, MtError> {
        use grammers_client::tl;
        let user = self
            .runtime
            .block_on(self.client.get_me())
            .map_err(|error| MtError::Network(error.to_string()))?;
        // The bio lives on `UserFull`, so one extra round-trip is needed. A
        // failure here must not hide the name/username the profile screen can
        // already show, hence the empty fallback.
        let about =
            match self
                .runtime
                .block_on(self.client.invoke(&tl::functions::users::GetFullUser {
                    id: tl::enums::InputUser::UserSelf,
                })) {
                Ok(tl::enums::users::UserFull::Full(full)) => match full.full_user {
                    tl::enums::UserFull::Full(raw) => raw.about.unwrap_or_default(),
                },
                Err(_) => String::new(),
            };
        Ok(RemoteSelfProfile {
            id: user.id().bot_api_dialog_id().unwrap_or(0),
            name: user.full_name(),
            username: user.username().map(str::to_string),
            phone: user.phone().map(str::to_string),
            about,
            premium: match &user.raw {
                grammers_client::tl::enums::User::User(raw) => raw.premium,
                grammers_client::tl::enums::User::Empty(_) => false,
            },
        })
    }

    /// Full profile of another account. Only user peers have one: asking for a
    /// group or channel returns `MtError::Config` so the caller can keep the
    /// generic chat-info screen.
    pub fn fetch_user_profile(&mut self, chat_id: i64) -> Result<RemoteUserProfile, MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;

        let peer = self.peer_ref(chat_id)?;
        if peer.id.kind() != PeerKind::User {
            return Err(MtError::Config("not a user profile".into()));
        }
        let user_id = peer
            .id
            .bare_id()
            .ok_or_else(|| MtError::Config("not a user profile".into()))?;
        // `InputUser` needs the user's own access hash; `PeerRef` carries the
        // one resolved for this chat, including contacts (ambient authority).
        let input = tl::enums::InputUser::User(tl::types::InputUser {
            user_id,
            access_hash: peer.auth.hash(),
        });
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::users::GetFullUser { id: input.clone() }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::users::UserFull::Full(full) = response;
        let tl::enums::UserFull::Full(full_user) = &full.full_user;
        let about = full_user.about.clone().unwrap_or_default();
        let mut user = full.users.iter().find_map(|user| match user {
            tl::enums::User::User(user) if user.id == user_id => Some(user.clone()),
            _ => None,
        });
        // `users.getFullUser` usually carries the user object, but min/empty
        // entries have no name or flags, and an account without a bio has no
        // `about`. A cheap `users.getUsers` fills in whichever part is missing.
        if user.is_none() || about.is_empty() {
            let users = self
                .runtime
                .block_on(
                    self.client
                        .invoke(&tl::functions::users::GetUsers { id: vec![input] }),
                )
                .map_err(|error| MtError::Network(error.to_string()))?;
            if let Some(found) = users.into_iter().find_map(|user| match user {
                tl::enums::User::User(user) if user.id == user_id => Some(user),
                _ => None,
            }) {
                user = Some(found);
            }
        }
        let user =
            user.ok_or_else(|| MtError::Session(format!("user {user_id} has no profile")))?;
        // Keep the resolved peer object so `download_chat_avatar` can fetch the
        // photo without another resolve round-trip.
        self.peer_objects.insert(
            chat_id,
            Peer::User(grammers_client::peer::User::from_raw(
                &self.client,
                tl::enums::User::User(user.clone()),
            )),
        );
        let first = user.first_name.clone().unwrap_or_default();
        let last = user.last_name.clone().unwrap_or_default();
        let name = format!("{first} {last}").trim().to_string();
        Ok(RemoteUserProfile {
            user_id,
            name: if name.is_empty() {
                format!("User {user_id}")
            } else {
                name
            },
            username: user.username.clone(),
            phone: user.phone.clone(),
            bio: about,
            premium: user.premium,
            blocked: full_user.blocked,
            is_contact: user.contact,
            presence: remote_presence(user.status.as_ref()),
        })
    }

    /// Historical profile pictures of a user, newest first.
    ///
    /// Telegram stores one row per photo. Only the largest downloadable
    /// thumbnail (an ordinary JPEG) is fetched, so the gallery never buffers a
    /// full-size original that the server no longer keeps. A failure on one
    /// picture is skipped instead of failing the whole page, and an empty file
    /// left by a failed transfer is removed.
    ///
    /// Animated avatars expose `Photo.video_sizes`; the largest `VideoSize`
    /// rendition is downloaded next to the still image and returned as
    /// `video_path`. Other video-size variants (emoji/sticker markup) are not
    /// downloadable videos and are skipped.
    ///
    /// Groups and channels have no avatar-history method in layer 233: the
    /// schema only has `photos.getUserPhotos` (an `InputUser` argument) and
    /// `channels.getFullChannel` returns just the current photo. The gallery is
    /// therefore user-only rather than pretending a channel history exists.
    pub fn user_photos(
        &mut self,
        user_id: i64,
        offset: u32,
        limit: u32,
        destination_dir: &std::path::Path,
    ) -> Result<Vec<RemoteProfilePhoto>, MtError> {
        use grammers_client::tl;

        let input = self.input_user(user_id)?;
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::photos::GetUserPhotos {
                user_id: input,
                offset: offset.min(i32::MAX as u32) as i32,
                max_id: 0,
                limit: limit.clamp(1, 100) as i32,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let photos = profile_photos_from_page(response);
        std::fs::create_dir_all(destination_dir)
            .map_err(|error| MtError::Session(error.to_string()))?;
        let mut result = Vec::new();
        for raw in photos {
            let tl::enums::Photo::Photo(photo) = raw else {
                continue;
            };
            let path = destination_dir.join(format!("{}.jpg", photo.id));
            if !profile_photo_file_ready(&path)
                && self.download_profile_photo(&photo, &path).is_err()
            {
                // The downloader can leave a truncated file behind; never hand
                // an unreadable path to the image loader.
                let _ = std::fs::remove_file(&path);
                continue;
            }
            result.push(RemoteProfilePhoto {
                id: photo.id,
                date: photo.date as i64,
                path: path.to_string_lossy().into_owned(),
                video_path: self.cached_profile_video(&photo, destination_dir),
            });
        }
        Ok(result)
    }

    /// Animated avatars are stored next to the still thumbnail as
    /// `<photo id>.mp4`. A failed transfer is best effort: the still image is
    /// still useful, so no error is raised and no partial file is kept.
    fn cached_profile_video(
        &mut self,
        photo: &grammers_client::tl::types::Photo,
        destination_dir: &std::path::Path,
    ) -> Option<String> {
        let download = profile_video_download(photo)?;
        let path = destination_dir.join(format!("{}.mp4", photo.id));
        if !profile_photo_file_ready(&path) {
            let _ = self.download_profile_video(&download, &path);
        }
        profile_photo_file_ready(&path).then(|| path.to_string_lossy().into_owned())
    }

    fn download_profile_video(
        &mut self,
        download: &ProfilePhotoDownload,
        destination: &std::path::Path,
    ) -> Result<(), MtError> {
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(download, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        if file_size(destination)? == 0 {
            let _ = std::fs::remove_file(destination);
            return Err(MtError::Network("empty profile video".into()));
        }
        Ok(())
    }

    fn download_profile_photo(
        &mut self,
        photo: &grammers_client::tl::types::Photo,
        destination: &std::path::Path,
    ) -> Result<(), MtError> {
        let download = profile_photo_download(photo)
            .ok_or_else(|| MtError::Config("profile photo has no downloadable size".into()))?;
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&download, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        if file_size(destination)? == 0 {
            return Err(MtError::Network("empty profile photo".into()));
        }
        Ok(())
    }

    /// Recent stickers of the account, with cached send information.
    pub fn fetch_recent_stickers(&mut self) -> Result<Vec<RemoteSticker>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetRecentStickers {
                        attached: false,
                        hash: 0,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::RecentStickers::Stickers(recent) = response else {
            return Ok(Vec::new());
        };
        let mut result = Vec::new();
        for document in recent.stickers {
            let tl::enums::Document::Document(document) = document else {
                continue;
            };
            let emoji = document
                .attributes
                .iter()
                .find_map(|attribute| match attribute {
                    tl::enums::DocumentAttribute::Sticker(sticker) => Some(sticker.alt.clone()),
                    _ => None,
                })
                .unwrap_or_else(|| "\u{1F642}".to_string());
            let animated = document
                .attributes
                .iter()
                .any(|attribute| matches!(attribute, tl::enums::DocumentAttribute::Animated));
            let mime_type = document.mime_type.clone();
            let input = tl::enums::InputDocument::Document(tl::types::InputDocument {
                id: document.id,
                access_hash: document.access_hash,
                file_reference: document.file_reference.clone(),
            });
            let thumbs = grammers_client::media::Document {
                raw: tl::types::MessageMediaDocument {
                    nopremium: false,
                    spoiler: false,
                    video: false,
                    round: false,
                    voice: false,
                    document: Some(tl::enums::Document::Document(document.clone())),
                    alt_documents: None,
                    video_cover: None,
                    video_timestamp: None,
                    ttl_seconds: None,
                },
            }
            .thumbs();
            self.stickers.insert(
                document.id,
                StickerEntry {
                    input,
                    thumbs,
                    document: document.clone(),
                    mime_type: document.mime_type.clone(),
                },
            );
            result.push(RemoteSticker {
                id: document.id,
                emoji,
                mime_type,
                animated,
            });
        }
        Ok(result)
    }

    /// Downloads Telegram custom emoji documents into `directory`.
    ///
    /// Ids are deduplicated, non-positive values are dropped and the batch is
    /// clamped to [`CUSTOM_EMOJI_LIMIT`]. Full files (`<id>.tgs`, `.webm`,
    /// `.webp`, `.png`, `.gif`) are preferred and reused; an old JPEG thumbnail
    /// is only a fallback when the full transfer fails. A document the server
    /// omits, or one whose transfer fails, is skipped instead of failing the
    /// whole batch.
    pub fn load_custom_emoji(
        &mut self,
        document_ids: &[i64],
        directory: &std::path::Path,
    ) -> Result<Vec<CustomEmojiFile>, MtError> {
        let ids = sanitize_custom_emoji_ids(document_ids);
        if ids.is_empty() {
            return Ok(Vec::new());
        }
        std::fs::create_dir_all(directory).map_err(|error| MtError::Session(error.to_string()))?;

        let mut files: BTreeMap<i64, CustomEmojiFile> = BTreeMap::new();
        let mut missing = Vec::new();
        for id in &ids {
            match cached_custom_emoji(*id, directory) {
                // Animated or full static files are final. A cached JPEG may
                // only be the old thumbnail, so the document is fetched once to
                // discover whether an animated full file is available.
                Some(file)
                    if cached_custom_emoji_is_final(&file)
                        && !cached_custom_emoji_needs_thumb(&file, directory) =>
                {
                    files.insert(*id, file);
                }
                _ => missing.push(*id),
            }
        }

        if !missing.is_empty() {
            let documents =
                self.runtime
                    .block_on(self.client.invoke(
                        &tl::functions::messages::GetCustomEmojiDocuments {
                            document_id: missing,
                        },
                    ))
                    .map_err(|error| MtError::Network(error.to_string()))?;
            for document in documents {
                let tl::enums::Document::Document(document) = document else {
                    continue;
                };
                let media = grammers_client::media::Document {
                    raw: tl::types::MessageMediaDocument {
                        nopremium: false,
                        spoiler: false,
                        video: false,
                        round: false,
                        voice: false,
                        document: Some(tl::enums::Document::Document(document.clone())),
                        alt_documents: None,
                        video_cover: None,
                        video_timestamp: None,
                        ttl_seconds: None,
                    },
                };
                // The full document is the only source of animation and the
                // higher-quality source for static WebP/PNG/GIF emoji. Prefer
                // it whenever it is cached or downloadable; the JPEG thumb is
                // the fallback when the full transfer fails.
                let full_mime = document.mime_type.clone();
                let full_file = custom_emoji_file(document.id, &full_mime, directory);
                if custom_emoji_file_ready(&full_file)
                    || self
                        .download_custom_emoji_media(&media, std::path::Path::new(&full_file.path))
                {
                    // Keep a JPEG thumbnail next to animated full files: it is
                    // the fallback when Lottie fails and the only renderable
                    // form of a WebM whose alpha Media3 cannot expose.
                    if matches!(full_mime.as_str(), "application/x-tgsticker" | "video/webm") {
                        if let Some(thumb) = pick_custom_emoji_thumb(&media.thumbs()) {
                            let thumb_file =
                                custom_emoji_file(document.id, CUSTOM_EMOJI_THUMB_MIME, directory);
                            if !custom_emoji_file_ready(&thumb_file) {
                                let _ = self.download_custom_emoji_media(
                                    &thumb,
                                    std::path::Path::new(&thumb_file.path),
                                );
                            }
                        }
                    }
                    files.insert(document.id, full_file);
                    continue;
                }
                // Full download failed (or produced an empty file): keep the
                // static JPEG thumbnail so the emoji still renders.
                if let Some(thumb) = pick_custom_emoji_thumb(&media.thumbs()) {
                    let file = custom_emoji_file(document.id, CUSTOM_EMOJI_THUMB_MIME, directory);
                    if custom_emoji_file_ready(&file)
                        || self
                            .download_custom_emoji_media(&thumb, std::path::Path::new(&file.path))
                    {
                        files.insert(document.id, file);
                    }
                }
            }
        }

        Ok(ids.iter().filter_map(|id| files.get(id).cloned()).collect())
    }

    /// Downloads one custom emoji asset, removing a partial file on failure.
    ///
    /// Returns `false` when the transfer failed or produced no bytes, so the
    /// caller can try the next representation.
    fn download_custom_emoji_media<D: grammers_client::media::Downloadable>(
        &mut self,
        media: &D,
        destination: &std::path::Path,
    ) -> bool {
        if self
            .runtime
            .block_on(self.client.download_media(media, destination))
            .is_err()
        {
            let _ = std::fs::remove_file(destination);
            return false;
        }
        let written = destination
            .metadata()
            .map(|metadata| metadata.len() > 0)
            .unwrap_or(false);
        if !written {
            let _ = std::fs::remove_file(destination);
        }
        written
    }

    /// Downloads a static preview of a recent sticker.
    pub fn download_sticker_thumb(
        &mut self,
        sticker_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        let thumb = {
            let entry = self
                .stickers
                .get(&sticker_id)
                .ok_or_else(|| MtError::Config("sticker is not loaded".into()))?;
            entry
                .thumbs
                .iter()
                .rev()
                .find(|thumb| thumb.size() > 0)
                .cloned()
                .ok_or_else(|| MtError::Config("sticker has no preview".into()))?
        };
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&thumb, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        file_size(destination)
    }

    /// Downloads the full sticker document (TGS, WebM or static WebP/PNG).
    ///
    /// The fast path builds `InputDocumentFileLocation` from the cached
    /// `InputDocument` and reads it in `upload.getFile` chunks. Telegram may
    /// answer `FILE_MIGRATE` or require a file-DC auth key; when the direct
    /// chunked path fails, the method removes the partial file and retries via
    /// grammers' [`Client::download_media`], which handles DC migration and CDN
    /// redirects. Any failure leaves no partial file behind.
    pub fn download_sticker_file(
        &mut self,
        sticker_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        use std::io::Write;

        let (input, dc_id, size, document, mime_type) = {
            let entry = self
                .stickers
                .get(&sticker_id)
                .ok_or_else(|| MtError::Config("sticker is not loaded".into()))?;
            (
                entry.input.clone(),
                entry.document.dc_id,
                entry.document.size,
                entry.document.clone(),
                entry.mime_type.clone(),
            )
        };
        validate_sticker_file_destination(&mime_type, destination)?;
        if matches!(&input, tl::enums::InputDocument::Empty) {
            return Err(MtError::Config("sticker document is empty".into()));
        }
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }

        let location = sticker_file_location(&input)?;
        let limit: i32 = 512 * 1024;
        let direct = (|| -> Result<u64, MtError> {
            let mut file = std::fs::File::create(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
            let mut offset: i64 = 0;
            loop {
                let request = tl::functions::upload::GetFile {
                    precise: true,
                    cdn_supported: false,
                    location: location.clone(),
                    offset,
                    limit,
                };
                let response = self
                    .runtime
                    .block_on(self.client.invoke_in_dc(dc_id, &request))
                    .map_err(|error| MtError::Network(error.to_string()))?;
                match response {
                    tl::enums::upload::File::File(chunk) => {
                        if chunk.bytes.is_empty() {
                            break;
                        }
                        file.write_all(&chunk.bytes)
                            .map_err(|error| MtError::Session(error.to_string()))?;
                        offset += chunk.bytes.len() as i64;
                        // A short chunk is the last one; `size` is authoritative
                        // when Telegram reported it.
                        if chunk.bytes.len() < limit as usize || (size > 0 && offset >= size) {
                            break;
                        }
                    }
                    tl::enums::upload::File::CdnRedirect(_) => {
                        return Err(MtError::Network(
                            "sticker download redirected to CDN".into(),
                        ));
                    }
                }
            }
            file.flush()
                .map_err(|error| MtError::Session(error.to_string()))?;
            drop(file);
            file_size(destination)
        })();

        match direct {
            Ok(bytes) => Ok(bytes),
            Err(_) => {
                let _ = std::fs::remove_file(destination);
                let media = document_media(document);
                let fallback = self
                    .runtime
                    .block_on(self.client.download_media(&media, destination));
                if let Err(error) = fallback {
                    let _ = std::fs::remove_file(destination);
                    return Err(MtError::Network(error.to_string()));
                }
                file_size(destination).inspect_err(|_| {
                    let _ = std::fs::remove_file(destination);
                })
            }
        }
    }

    /// Sends a sticker that was previously loaded by [`Self::fetch_recent_stickers`].
    pub fn send_sticker(
        &mut self,
        chat_id: i64,
        sticker_id: i64,
    ) -> Result<RemoteMessage, MtError> {
        use grammers_client::tl;
        let input = self
            .stickers
            .get(&sticker_id)
            .map(|entry| entry.input.clone())
            .ok_or_else(|| MtError::Config("sticker is not loaded".into()))?;
        let peer = self.peer_ref(chat_id)?;
        let media = tl::enums::InputMedia::Document(tl::types::InputMediaDocument {
            spoiler: false,
            id: input,
            video_cover: None,
            video_timestamp: None,
            ttl_seconds: None,
            query: None,
        });
        let message = self
            .runtime
            .block_on(
                self.client
                    .send_message(peer, InputMessage::new().media(media)),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Installed regular sticker sets, in the order the account shows them.
    ///
    /// Uses `messages.getAllStickers` (layer 233), which covers regular sets;
    /// masks and emoji sets have their own `getMaskStickers`/`getEmojiStickers`
    /// methods. A non-zero hash can only yield `allStickersNotModified`, so the
    /// request always asks for the full list and never returns a stale cache.
    pub fn installed_sticker_sets(&mut self) -> Result<Vec<RemoteStickerSet>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetAllStickers { hash: 0 }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::AllStickers::Stickers(all) = response else {
            return Ok(Vec::new());
        };
        Ok(all
            .sets
            .iter()
            .enumerate()
            .map(|(index, set)| {
                let tl::enums::StickerSet::Set(set) = set;
                remote_sticker_set(set, index as i64)
            })
            .collect())
    }

    /// Removes an installed sticker set. Repeating the call is harmless: the
    /// server treats an already removed set as success.
    pub fn uninstall_sticker_set(&mut self, id: u64, access_hash: i64) -> Result<bool, MtError> {
        use grammers_client::tl;
        let stickerset = sticker_set_input(id, access_hash)?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::UninstallStickerSet { stickerset }),
            )
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Stores a new display order for the installed regular sticker sets.
    ///
    /// `messages.reorderStickerSets` (layer 233) takes `mask` and `emoji` flags
    /// plus the id order; regular sets are reordered with both flags off.
    /// `ids` is the complete list in the desired order: an empty list, a zero id
    /// or a duplicate is rejected before any network call.
    pub fn reorder_sticker_sets(&mut self, ids: &[u64]) -> Result<bool, MtError> {
        use grammers_client::tl;
        let order = sticker_set_order(ids)?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::ReorderStickerSets {
                        masks: false,
                        emojis: false,
                        order,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Loads one sticker set for the preview grid.
    ///
    /// Uses `messages.getStickerSet` (layer 233) with `hash = 0`, so the server
    /// always answers with the full set instead of `stickerSetNotModified`.
    /// Only metadata is returned: downloading preview bytes is a separate call
    /// that uses [`RemoteStickerItem::id`] and exposed hashes.
    pub fn sticker_set_preview(
        &mut self,
        id: u64,
        access_hash: i64,
    ) -> Result<RemoteStickerPreview, MtError> {
        let stickerset = sticker_set_input(id, access_hash)?;
        self.sticker_set_preview_for(stickerset)
    }

    /// Loads one public sticker set referenced by its short name or by a
    /// `t.me/addstickers/<name>` link.
    ///
    /// The name is normalised first (trimmed, lower-cased, link prefix
    /// removed), so the caller may pass either the bare name or a full link.
    /// As in [`TelegramSession::sticker_set_preview`], `hash = 0` forces the
    /// server to answer with the full set instead of `stickerSetNotModified`.
    pub fn sticker_set_preview_by_name(
        &mut self,
        short_name: &str,
    ) -> Result<RemoteStickerPreview, MtError> {
        let stickerset = sticker_set_input_by_name(short_name)?;
        self.sticker_set_preview_for(stickerset)
    }

    /// Performs `messages.getStickerSet` for an already validated input.
    fn sticker_set_preview_for(
        &mut self,
        stickerset: tl::enums::InputStickerSet,
    ) -> Result<RemoteStickerPreview, MtError> {
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::messages::GetStickerSet {
                stickerset,
                hash: 0,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        match response {
            tl::enums::messages::StickerSet::Set(set) => {
                // Previewed documents become sendable without another round
                // trip: the panel can show a set that has no recent stickers.
                for document in &set.documents {
                    let tl::enums::Document::Document(document) = document else {
                        continue;
                    };
                    let input = tl::enums::InputDocument::Document(tl::types::InputDocument {
                        id: document.id,
                        access_hash: document.access_hash,
                        file_reference: document.file_reference.clone(),
                    });
                    let thumbs = grammers_client::media::Document {
                        raw: tl::types::MessageMediaDocument {
                            nopremium: false,
                            spoiler: false,
                            video: false,
                            round: false,
                            voice: false,
                            document: Some(tl::enums::Document::Document(document.clone())),
                            alt_documents: None,
                            video_cover: None,
                            video_timestamp: None,
                            ttl_seconds: None,
                        },
                    }
                    .thumbs();
                    self.stickers.insert(
                        document.id,
                        StickerEntry {
                            input,
                            thumbs,
                            document: document.clone(),
                            mime_type: document.mime_type.clone(),
                        },
                    );
                }
                Ok(remote_sticker_preview(&set))
            }
            tl::enums::messages::StickerSet::NotModified => Err(MtError::Network(
                "Telegram returned no sticker set for an empty hash".into(),
            )),
        }
    }

    /// Installs one sticker set, optionally into the archived list.
    ///
    /// Uses `messages.installStickerSet` (layer 233). Both success variants
    /// mean the set is now installed; `Archive` additionally reports sets the
    /// server moved out of the main list to make room.
    pub fn install_sticker_set(
        &mut self,
        id: u64,
        access_hash: i64,
        archived: bool,
    ) -> Result<bool, MtError> {
        use grammers_client::tl;
        let stickerset = sticker_set_input(id, access_hash)?;
        let result = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::InstallStickerSet {
                        stickerset,
                        archived,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(matches!(
            result,
            tl::enums::messages::StickerSetInstallResult::Success
                | tl::enums::messages::StickerSetInstallResult::Archive(_)
        ))
    }

    /// Publishes a photo or video story on the account's own profile and
    /// returns its server id. `kind` is `photo` or `video`, `privacy` is
    /// `everyone` or `contacts`. Stories expire after 24 hours.
    pub fn post_story(
        &mut self,
        kind: &str,
        path: &std::path::Path,
        caption: &str,
        privacy: &str,
    ) -> Result<i64, MtError> {
        let kind = StoryKind::parse(kind)?;
        let privacy = StoryPrivacy::parse(privacy)?;
        let caption = story_caption(caption)?;
        story_file_size(path)?;
        let uploaded = self.upload(path)?;
        let media = if kind.is_video() {
            tl::enums::InputMedia::UploadedDocument(tl::types::InputMediaUploadedDocument {
                nosound_video: false,
                force_file: false,
                spoiler: false,
                file: uploaded.raw,
                thumb: None,
                mime_type: story_mime(path, kind).to_string(),
                attributes: vec![tl::enums::DocumentAttribute::Video(
                    tl::types::DocumentAttributeVideo {
                        round_message: false,
                        supports_streaming: true,
                        nosound: false,
                        // The FFI receives only a path, so the dimensions and
                        // duration are unknown and stay zero.
                        duration: 0.0,
                        w: 0,
                        h: 0,
                        preload_prefix_size: None,
                        video_start_ts: None,
                        video_codec: None,
                    },
                )],
                stickers: None,
                video_cover: None,
                video_timestamp: None,
                ttl_seconds: None,
            })
        } else {
            tl::enums::InputMedia::UploadedPhoto(tl::types::InputMediaUploadedPhoto {
                spoiler: false,
                live_photo: false,
                file: uploaded.raw,
                stickers: None,
                ttl_seconds: None,
                video: None,
            })
        };
        let (caption, entities) = match caption {
            Some(caption) => {
                let (text, entities) = grammers_client::parsers::parse_markdown_message(&caption);
                (Some(text), (!entities.is_empty()).then_some(entities))
            }
            None => (None, None),
        };
        let updates = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::stories::SendStory {
                pinned: false,
                noforwards: false,
                fwd_modified: false,
                peer: tl::enums::InputPeer::PeerSelf,
                media,
                media_areas: None,
                caption,
                entities,
                privacy_rules: privacy.rules(),
                random_id: rand::random(),
                period: Some(86_400),
                fwd_from_id: None,
                fwd_from_story: None,
                albums: None,
                music: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        story_id_from_updates(&updates)
            .ok_or_else(|| MtError::Network("stories.sendStory returned no story id".into()))
    }

    /// Publishes a photo or video story to the account's own profile. Privacy is
    /// `allow all` and the story expires after 24 hours, matching the app's UI.
    pub fn send_story(
        &mut self,
        path: &std::path::Path,
        is_video: bool,
        caption: &str,
        duration_secs: u32,
        width: u32,
        height: u32,
    ) -> Result<(), MtError> {
        use grammers_client::media::InputVideo;
        use grammers_client::tl;
        let uploaded = self.upload(path)?;
        let media = if is_video {
            let video = InputVideo::new(uploaded)
                .size(
                    width.min(i32::MAX as u32) as i32,
                    height.min(i32::MAX as u32) as i32,
                )
                .duration(std::time::Duration::from_secs(u64::from(
                    duration_secs.max(1),
                )))
                .mime_type("video/mp4");
            let media: tl::enums::InputMedia = video.into();
            media
        } else {
            tl::enums::InputMedia::UploadedPhoto(tl::types::InputMediaUploadedPhoto {
                spoiler: false,
                live_photo: false,
                file: uploaded.raw,
                stickers: None,
                ttl_seconds: None,
                video: None,
            })
        };
        let random_id: i64 = rand::random();
        self.runtime
            .block_on(self.client.invoke(&tl::functions::stories::SendStory {
                pinned: false,
                noforwards: false,
                fwd_modified: false,
                peer: tl::enums::InputPeer::PeerSelf,
                media,
                media_areas: None,
                caption: Some(caption.trim().to_string()).filter(|text| !text.is_empty()),
                entities: None,
                privacy_rules: vec![tl::enums::InputPrivacyRule::InputPrivacyValueAllowAll],
                random_id,
                period: Some(86_400),
                fwd_from_id: None,
                fwd_from_story: None,
                albums: None,
                music: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Active stories of every peer the account follows, oldest item first.
    pub fn fetch_stories(&mut self) -> Result<Vec<RemoteStoryPeer>, MtError> {
        use grammers_client::tl;
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::stories::GetAllStories {
                next: false,
                hidden: false,
                state: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::stories::AllStories::Stories(all) = response else {
            return Ok(Vec::new());
        };
        let mut names: std::collections::HashMap<i64, String> = std::collections::HashMap::new();
        for user in &all.users {
            if let tl::enums::User::User(user) = user {
                let first = user.first_name.clone().unwrap_or_default();
                let last = user.last_name.clone().unwrap_or_default();
                let name = format!("{first} {last}");
                let name = name.trim();
                if !name.is_empty() {
                    names.insert(user.id, name.to_string());
                }
            }
        }
        for chat in &all.chats {
            match chat {
                tl::enums::Chat::Chat(chat) => {
                    names.insert(-chat.id, chat.title.clone());
                }
                tl::enums::Chat::Channel(channel) => {
                    names.insert(-(1_000_000_000_000 + channel.id), channel.title.clone());
                }
                _ => {}
            }
        }
        let mut result = Vec::new();
        for peer in all.peer_stories {
            let tl::enums::PeerStories::Stories(peer) = peer;
            let peer_id = match &peer.peer {
                tl::enums::Peer::User(user) => user.user_id,
                tl::enums::Peer::Chat(chat) => -chat.chat_id,
                tl::enums::Peer::Channel(channel) => -(1_000_000_000_000 + channel.channel_id),
            };
            let max_read_id = i64::from(peer.max_read_id.unwrap_or(0));
            let mut stories = Vec::new();
            for item in peer.stories {
                let tl::enums::StoryItem::Item(item) = item else {
                    continue;
                };
                let (media, _) = story_media(&item.media);
                stories.push(RemoteStory {
                    id: i64::from(item.id),
                    peer_id,
                    date: i64::from(item.date),
                    expires: i64::from(item.expire_date),
                    caption: item.caption.clone().unwrap_or_default(),
                    viewed: i64::from(item.id) <= max_read_id,
                    sent_reaction: item.sent_reaction.as_ref().and_then(
                        |reaction| match reaction {
                            grammers_client::tl::enums::Reaction::Emoji(emoji) => {
                                Some(emoji.emoticon.clone())
                            }
                            _ => None,
                        },
                    ),
                    media,
                });
            }
            if !stories.is_empty() {
                result.push(RemoteStoryPeer {
                    peer_id,
                    name: names.get(&peer_id).cloned().unwrap_or_default(),
                    max_read_id,
                    stories,
                });
            }
        }
        Ok(result)
    }

    /// Downloads the full media of one story into `destination`.
    pub fn download_story_media(
        &mut self,
        peer_id: i64,
        story_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(peer_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::stories::GetStoriesById {
                peer: input,
                id: vec![story_id.clamp(1, i32::MAX as i64) as i32],
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::stories::Stories::Stories(stories) = response;
        let media = stories
            .stories
            .into_iter()
            .find_map(|item| {
                let tl::enums::StoryItem::Item(item) = item else {
                    return None;
                };
                story_media(&item.media).1
            })
            .ok_or_else(|| MtError::Config("story has no downloadable media".into()))?;
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&media, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        file_size(destination)
    }

    /// Sets or clears the account's reaction to a story.
    pub fn react_to_story(
        &mut self,
        peer_id: i64,
        story_id: i64,
        emoticon: Option<&str>,
    ) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(peer_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let reaction = match emoticon {
            Some(emoticon) => tl::enums::Reaction::Emoji(tl::types::ReactionEmoji {
                emoticon: emoticon.to_string(),
            }),
            None => tl::enums::Reaction::Empty,
        };
        self.runtime
            .block_on(self.client.invoke(&tl::functions::stories::SendReaction {
                add_to_recent: true,
                peer: input,
                story_id: story_id.clamp(1, i32::MAX as i64) as i32,
                reaction,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Replies to a story with a plain text message. Telegram encodes this as
    /// `messages.sendMessage` with `InputReplyToStory`, so the reply lands in
    /// the author's chat instead of on the story itself. The body is trimmed
    /// and capped to Telegram's 4096-character message limit.
    pub fn reply_to_story(
        &mut self,
        peer_id: i64,
        story_id: i64,
        text: &str,
    ) -> Result<(), MtError> {
        use grammers_client::tl;
        let text = story_reply_text(text)?;
        let peer = self.peer_ref(peer_id)?;
        let input: tl::enums::InputPeer = peer.into();
        let story_id = story_id.clamp(1, i32::MAX as i64) as i32;
        self.runtime
            .block_on(self.client.invoke(&tl::functions::messages::SendMessage {
                no_webpage: false,
                silent: false,
                background: false,
                clear_draft: false,
                noforwards: false,
                update_stickersets_order: false,
                invert_media: false,
                allow_paid_floodskip: false,
                peer: input.clone(),
                reply_to: Some(tl::enums::InputReplyTo::Story(
                    tl::types::InputReplyToStory {
                        peer: input,
                        story_id,
                    },
                )),
                message: text,
                random_id: rand::random(),
                reply_markup: None,
                entities: None,
                schedule_date: None,
                schedule_repeat_period: None,
                send_as: None,
                quick_reply_shortcut: None,
                effect: None,
                allow_paid_stars: None,
                suggested_post: None,
                rich_message: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Marks stories up to `max_id` as read on the server. The Ghost policy is
    /// applied by the FFI facade before this is called.
    pub fn read_stories(&mut self, peer_id: i64, max_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(peer_id)?;
        let input: tl::enums::InputPeer = peer.into();
        self.runtime
            .block_on(self.client.invoke(&tl::functions::stories::ReadStories {
                peer: input,
                max_id: max_id.clamp(1, i32::MAX as i64) as i32,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Viewers of a story with the reaction each one left. Blocked accounts are
    /// filtered out client-side, matching what Telegram shows.
    pub fn story_viewers(
        &mut self,
        peer_id: i64,
        story_id: i64,
        limit: u32,
    ) -> Result<Vec<RemoteStoryViewer>, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(peer_id)?;
        let limit = limit.clamp(1, 100) as i32;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::stories::GetStoryViewsList {
                        just_contacts: false,
                        reactions_first: false,
                        forwards_first: false,
                        peer: peer.into(),
                        q: None,
                        id: story_id.clamp(1, i32::MAX as i64) as i32,
                        offset: String::new(),
                        limit,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::stories::StoryViewsList::List(list) = response;
        let users = participant_users(list.users);
        Ok(list
            .views
            .into_iter()
            .filter_map(|entry| match entry {
                tl::enums::StoryView::View(view) => {
                    if view.blocked || view.blocked_my_stories_from {
                        return None;
                    }
                    let participant = remote_participant(users.get(&view.user_id)?);
                    Some(RemoteStoryViewer {
                        user_id: view.user_id,
                        name: participant.name,
                        username: participant.username,
                        date: i64::from(view.date),
                        reaction: match view.reaction {
                            Some(tl::enums::Reaction::Emoji(reaction)) => Some(reaction.emoticon),
                            _ => None,
                        },
                    })
                }
                _ => None,
            })
            .collect())
    }

    /// Translates one message through Telegram's server-side translator.
    pub fn translate_message(
        &mut self,
        chat_id: i64,
        message_id: i64,
        to_lang: &str,
    ) -> Result<String, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input_peer: tl::enums::InputPeer = peer.into();
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::messages::TranslateText {
                peer: Some(input_peer),
                id: Some(vec![message_id.clamp(1, i32::MAX as i64) as i32]),
                text: None,
                to_lang: to_lang.to_string(),
                tone: None,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::TranslatedText::TranslateResult(result) = response;
        let mut translated = String::new();
        for part in result.result {
            let tl::enums::TextWithEntities::Entities(text) = part;
            if !translated.is_empty() {
                translated.push('\n');
            }
            translated.push_str(&text.text);
        }
        Ok(translated)
    }

    /// Server-wide message search across all chats.
    pub fn search_global(
        &mut self,
        query: &str,
        limit: usize,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        let mut iter = self
            .client
            .search_all_messages()
            .query(query)
            .limit(limit.clamp(1, 100));
        let mut result = Vec::new();
        while result.len() < limit {
            let next = self
                .runtime
                .block_on(iter.next())
                .map_err(|error| MtError::Network(error.to_string()))?;
            let Some(message) = next else { break };
            if let Some(remote) = remote_message(&message) {
                result.push(remote);
            }
        }
        Ok(result)
    }

    /// Server-side text search inside one chat, newest first.
    pub fn search_messages(
        &mut self,
        chat_id: i64,
        query: &str,
        limit: usize,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let mut iter = self
            .client
            .search_messages(peer)
            .query(query)
            .limit(limit.clamp(1, 100));
        let mut result = Vec::new();
        while result.len() < limit {
            let next = self
                .runtime
                .block_on(iter.next())
                .map_err(|error| MtError::Network(error.to_string()))?;
            let Some(message) = next else { break };
            if let Some(remote) = remote_message(&message) {
                result.push(remote);
            }
        }
        if self.me_id == Some(chat_id) {
            for message in &mut result {
                message.outgoing = true;
            }
        }
        Ok(result)
    }

    /// Search restricted to one media kind; `query` filters captions/names.
    pub fn search_media(
        &mut self,
        chat_id: i64,
        kind: &str,
        query: &str,
        limit: usize,
    ) -> Result<Vec<RemoteMessage>, MtError> {
        use grammers_client::tl;

        let filter = match kind {
            "photo" => tl::enums::MessagesFilter::InputMessagesFilterPhotos,
            "video" => tl::enums::MessagesFilter::InputMessagesFilterVideo,
            "photo_video" => tl::enums::MessagesFilter::InputMessagesFilterPhotoVideo,
            "file" => tl::enums::MessagesFilter::InputMessagesFilterDocument,
            "link" => tl::enums::MessagesFilter::InputMessagesFilterUrl,
            "voice" => tl::enums::MessagesFilter::InputMessagesFilterVoice,
            "music" => tl::enums::MessagesFilter::InputMessagesFilterMusic,
            other => return Err(MtError::Config(format!("unknown media filter {other:?}"))),
        };
        let peer = self.peer_ref(chat_id)?;
        let mut iter = self
            .client
            .search_messages(peer)
            .query(query)
            .filter(filter)
            .limit(limit.clamp(1, 100));
        let mut result = Vec::new();
        while result.len() < limit {
            let next = self
                .runtime
                .block_on(iter.next())
                .map_err(|error| MtError::Network(error.to_string()))?;
            let Some(message) = next else { break };
            if let Some(remote) = remote_message(&message) {
                result.push(remote);
            }
        }
        if self.me_id == Some(chat_id) {
            for message in &mut result {
                message.outgoing = true;
            }
        }
        Ok(result)
    }

    /// Pins or unpins one message in a chat.
    pub fn set_message_pinned(
        &mut self,
        chat_id: i64,
        message_id: i64,
        pinned: bool,
    ) -> Result<(), MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.clamp(1, i32::MAX as i64) as i32;
        let result = if pinned {
            self.runtime.block_on(self.client.pin_message(peer, id))
        } else {
            self.runtime.block_on(self.client.unpin_message(peer, id))
        };
        result.map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// The currently pinned message of a chat, if any.
    pub fn pinned_message(&mut self, chat_id: i64) -> Result<Option<RemoteMessage>, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let message = self
            .runtime
            .block_on(self.client.get_pinned_message(peer))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(message.and_then(|message| remote_message(&message)))
    }

    /// Sends a one-shot typing action. The Ghost policy is applied by the FFI
    /// facade before this method is called.
    /// Presses an inline keyboard button on a bot message. The bot responds
    /// with a toast/alert text, a URL to open, or nothing at all.
    pub fn press_callback(
        &mut self,
        chat_id: i64,
        message_id: i64,
        data: &[u8],
    ) -> Result<BotCallbackAnswer, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let answer = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetBotCallbackAnswer {
                        game: false,
                        peer: peer.into(),
                        msg_id: message_id as i32,
                        data: Some(data.to_vec()),
                        password: None,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let tl::enums::messages::BotCallbackAnswer::Answer(answer) = answer;
        Ok(BotCallbackAnswer {
            message: answer.message,
            url: answer.url,
            alert: answer.alert,
        })
    }

    pub fn set_typing(&mut self, chat_id: i64) -> Result<(), MtError> {
        use grammers_client::tl::enums::SendMessageAction;
        let peer = self.peer_ref(chat_id)?;
        self.runtime
            .block_on(
                self.client
                    .action(peer)
                    .oneshot(SendMessageAction::SendMessageTypingAction),
            )
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Publishes the account's online/offline state to Telegram.
    pub fn set_online(&mut self, online: bool) -> Result<(), MtError> {
        use grammers_client::tl;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::UpdateStatus { offline: !online }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Sends a text message scheduled for `send_at` (unix seconds). Telegram
    /// returns the stored scheduled message; it is not delivered until then.
    pub fn send_text_scheduled(
        &mut self,
        chat_id: i64,
        text: &str,
        reply_to: Option<i64>,
        send_at: i64,
    ) -> Result<RemoteMessage, MtError> {
        use std::time::{Duration, UNIX_EPOCH};
        let text = text.trim();
        if text.is_empty() {
            return Err(MtError::Config("message text is empty".into()));
        }
        let now = std::time::SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|elapsed| elapsed.as_secs() as i64)
            .unwrap_or(0);
        if send_at <= now + 5 {
            return Err(MtError::Config(
                "scheduled time must be in the future".into(),
            ));
        }
        let when = UNIX_EPOCH + Duration::from_secs(send_at.min(i32::MAX as i64) as u64);
        let peer = self.peer_ref(chat_id)?;
        let input = InputMessage::new()
            .text(text)
            .reply_to(reply_to.map(|id| id.min(i32::MAX as i64) as i32))
            .schedule_date(Some(when));
        let message = self
            .runtime
            .block_on(self.client.send_message(peer, input))
            .map_err(|error| MtError::Network(error.to_string()))?;
        remote_message(&message).ok_or_else(|| MtError::Session("unsupported peer".into()))
    }

    /// Lists the messages scheduled in a chat, soonest first. Uses the raw
    /// `messages.getScheduledHistory` call because grammers has no high-level
    /// iterator for the scheduled folder.
    pub fn fetch_scheduled(&mut self, chat_id: i64) -> Result<Vec<RemoteMessage>, MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input_peer: tl::enums::InputPeer = peer.into();
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetScheduledHistory {
                        peer: input_peer,
                        hash: 0,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let messages = match response {
            tl::enums::messages::Messages::Messages(list) => list.messages,
            tl::enums::messages::Messages::Slice(list) => list.messages,
            tl::enums::messages::Messages::ChannelMessages(list) => list.messages,
            tl::enums::messages::Messages::NotModified(_) => Vec::new(),
        };
        let mut result = messages
            .iter()
            .filter_map(|message| raw_remote_message(message, chat_id))
            .collect::<Vec<_>>();
        if self.is_self_chat(chat_id) {
            for message in &mut result {
                message.outgoing = true;
            }
        }
        result.sort_by_key(|message| message.sent_at);
        Ok(result)
    }

    /// Cancels scheduled messages in a chat by their server-side ids.
    pub fn delete_scheduled(&mut self, chat_id: i64, ids: &[i64]) -> Result<(), MtError> {
        use grammers_client::tl;
        if ids.is_empty() {
            return Ok(());
        }
        let peer = self.peer_ref(chat_id)?;
        let input_peer: tl::enums::InputPeer = peer.into();
        let ids = ids
            .iter()
            .map(|id| (*id).clamp(1, i32::MAX as i64) as i32)
            .collect();
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::DeleteScheduledMessages {
                        peer: input_peer,
                        id: ids,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Uploads the composer draft of `chat_id` to Telegram.
    ///
    /// The body is stored exactly as typed — no trimming — up to
    /// [`DRAFT_MAX_CHARS`] code points. An empty body removes the server draft,
    /// which is also how Telegram clients clear it.
    pub fn save_draft(&mut self, chat_id: i64, text: &str) -> Result<bool, MtError> {
        let peer = self.input_peer_for(chat_id)?;
        self.runtime
            .block_on(self.client.invoke(&save_draft_request(peer, text)))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Cloud drafts of the account as `(chat_id, text)`, without empty entries.
    ///
    /// Telegram has no pagination for `messages.getAllDrafts`; the result is
    /// capped at [`DRAFT_FETCH_LIMIT`] rows to keep one sync bounded.
    pub fn fetch_drafts(&mut self) -> Result<Vec<(i64, String)>, MtError> {
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::messages::GetAllDrafts {}),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(drafts_from_updates(&response, DRAFT_FETCH_LIMIT))
    }

    /// Mutes or unmutes a dialog on the server ("forever" when muting).
    pub fn set_muted(&mut self, chat_id: i64, muted: bool) -> Result<(), MtError> {
        self.set_mute_until(chat_id, if muted { Some(i32::MAX as i64) } else { None })
    }

    /// Mutes a chat until `until` (unix seconds); `None` unmutes it. Telegram
    /// stores one absolute timestamp, so "8 hours" is `now + 28800`.
    pub fn set_mute_until(&mut self, chat_id: i64, until: Option<i64>) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input_peer: tl::enums::InputPeer = peer.into();
        let mute_until = until
            .map(|value| value.clamp(0, i32::MAX as i64) as i32)
            .unwrap_or(0);
        let settings =
            tl::enums::InputPeerNotifySettings::Settings(tl::types::InputPeerNotifySettings {
                show_previews: None,
                silent: None,
                mute_until: Some(mute_until),
                sound: None,
                stories_muted: None,
                stories_hide_sender: None,
                stories_sound: None,
            });
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::account::UpdateNotifySettings {
                        peer: tl::enums::InputNotifyPeer::Peer(tl::types::InputNotifyPeer {
                            peer: input_peer,
                        }),
                        settings,
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    fn upload(
        &mut self,
        path: &std::path::Path,
    ) -> Result<grammers_client::media::Uploaded, MtError> {
        if !path.is_file() {
            return Err(MtError::Config(format!(
                "file does not exist: {}",
                path.display()
            )));
        }
        self.runtime
            .block_on(self.client.upload_file(path))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Deletes one message for the current account. Chat history is local-only
    /// for participants who did not request deletion.
    pub fn delete_message(&mut self, chat_id: i64, message_id: i64) -> Result<(), MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.min(i32::MAX as i64).max(1) as i32;
        self.runtime
            .block_on(self.client.delete_messages(peer, &[id]))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Downloads the media attached to one message into `destination`. The
    /// caller owns the path (app-private cache) and file type.
    pub fn download_media(
        &mut self,
        chat_id: i64,
        message_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        // A cached file reference can expire between the listing and the
        // download. Fetching the message again yields a fresh reference, so one
        // retry is enough; a persistent error still reaches the UI.
        retry_file_reference(|| self.fetch_and_download_media(chat_id, message_id, destination))
    }

    fn fetch_and_download_media(
        &mut self,
        chat_id: i64,
        message_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        let media = self.message_media(chat_id, message_id)?;
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&media, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        file_size(destination)
    }

    /// `users.getSavedMusic` for a profile's music playlist.
    ///
    /// `user_id == 0` asks about the signed-in account (`InputUser::UserSelf`);
    /// any other id must already be a cached user peer. Only the signed-in
    /// account can mutate its list, through [`Self::save_music`].
    ///
    /// Privacy is the server's call: a profile that hides its music or never
    /// saved any answers with an empty list, which is returned as-is. A
    /// `savedMusicNotModified` answer (which `hash = 0` should never produce)
    /// is treated as an empty page rather than an error.
    pub fn saved_music(
        &mut self,
        user_id: i64,
        offset: i32,
        limit: i32,
    ) -> Result<RemoteSavedMusic, MtError> {
        use grammers_client::tl;

        if offset < 0 {
            return Err(MtError::InvalidArgument(
                "saved music offset must not be negative".into(),
            ));
        }
        let id = if user_id == 0 {
            tl::enums::InputUser::UserSelf
        } else {
            self.input_user(user_id)?
        };
        let response = self
            .runtime
            .block_on(self.client.invoke(&tl::functions::users::GetSavedMusic {
                id,
                offset,
                limit: limit.clamp(1, 100),
                hash: 0,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let page = saved_music_page(response);
        for document in page.documents {
            self.saved_music_documents.insert(document.id, document);
        }
        Ok(RemoteSavedMusic {
            count: page.count,
            tracks: page.tracks,
        })
    }

    /// Adds, removes or reorders a song on the signed-in account's profile
    /// (`account.saveMusic`).
    ///
    /// `after_id` names another saved song that is already pinned; the moved
    /// document is placed right after it. `None` moves the song to the top of
    /// the list, which is also what adding it again does. Removing ignores
    /// `after_id`.
    ///
    /// A file reference can go stale between the listing and this call. On
    /// `FILE_REFERENCE_EXPIRED`/`FILE_REFERENCE_INVALID` the document (and
    /// `after_id`) are refreshed with `users.getSavedMusicByID` and the request
    /// is retried exactly once, so a persistent error still reaches the UI.
    pub fn save_music(
        &mut self,
        document_id: i64,
        access_hash: i64,
        file_reference: &[u8],
        unsave: bool,
        after_id: Option<i64>,
    ) -> Result<(), MtError> {
        use grammers_client::tl;

        let input = tl::enums::InputDocument::Document(tl::types::InputDocument {
            id: document_id,
            access_hash,
            file_reference: file_reference.to_vec(),
        });
        let after = self.saved_music_after(after_id)?;
        match self.invoke_save_music(input, unsave, after) {
            Ok(()) => Ok(()),
            Err(error) if is_file_reference_error(&error) => {
                self.refresh_saved_music_document(document_id)?;
                if let Some(after_id) = after_id {
                    self.refresh_saved_music_document(after_id)?;
                }
                let input = self.saved_music_input_from_cache(document_id)?;
                let after = self.saved_music_after(after_id)?;
                self.invoke_save_music(input, unsave, after)
            }
            Err(error) => Err(error),
        }
    }

    fn invoke_save_music(
        &mut self,
        id: grammers_client::tl::enums::InputDocument,
        unsave: bool,
        after_id: Option<grammers_client::tl::enums::InputDocument>,
    ) -> Result<(), MtError> {
        use grammers_client::tl;

        self.runtime
            .block_on(self.client.invoke(&tl::functions::account::SaveMusic {
                unsave,
                id,
                after_id,
            }))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// `InputDocument` for a cached saved-music entry, used after a refresh.
    fn saved_music_input_from_cache(
        &self,
        document_id: i64,
    ) -> Result<grammers_client::tl::enums::InputDocument, MtError> {
        let document = self
            .saved_music_documents
            .get(&document_id)
            .ok_or_else(|| MtError::Config("saved music track is not loaded".into()))?;
        Ok(saved_music_input_document(document))
    }

    fn saved_music_after(
        &self,
        after_id: Option<i64>,
    ) -> Result<Option<grammers_client::tl::enums::InputDocument>, MtError> {
        match after_id {
            None => Ok(None),
            Some(id) => self.saved_music_input_from_cache(id).map(Some),
        }
    }

    /// Refreshes the cached `Document` and its `file_reference` through
    /// `users.getSavedMusicByID`. Telegram accepts an empty reference here, so
    /// the stale cached copy is still a valid request key.
    fn refresh_saved_music_document(&mut self, document_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;

        let cached = self
            .saved_music_documents
            .get(&document_id)
            .cloned()
            .ok_or_else(|| MtError::Config("saved music track is not loaded".into()))?;
        let response = self
            .runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::users::GetSavedMusicById {
                        id: tl::enums::InputUser::UserSelf,
                        documents: vec![saved_music_input_document(&cached)],
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        let page = saved_music_page(response);
        let refreshed = page.documents.iter().any(|doc| doc.id == document_id);
        for document in page.documents {
            self.saved_music_documents.insert(document.id, document);
        }
        if refreshed {
            Ok(())
        } else {
            Err(MtError::Config(
                "saved music track is no longer on the profile".into(),
            ))
        }
    }

    /// Downloads one document from a page previously returned by
    /// [`Self::saved_music`] into `destination`.
    pub fn download_saved_music(
        &mut self,
        document_id: i64,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        let document = self
            .saved_music_documents
            .get(&document_id)
            .cloned()
            .ok_or_else(|| MtError::Config("saved music track is not loaded".into()))?;
        match self.download_saved_music_document(&document, destination) {
            Ok(size) => Ok(size),
            Err(error) if is_file_reference_error(&error) => {
                self.refresh_saved_music_document(document_id)?;
                let refreshed = self
                    .saved_music_documents
                    .get(&document_id)
                    .cloned()
                    .ok_or_else(|| MtError::Config("saved music track is not loaded".into()))?;
                self.download_saved_music_document(&refreshed, destination)
            }
            Err(error) => Err(error),
        }
    }

    fn download_saved_music_document(
        &mut self,
        document: &grammers_client::tl::types::Document,
        destination: &std::path::Path,
    ) -> Result<u64, MtError> {
        if let Some(parent) = destination.parent() {
            std::fs::create_dir_all(parent).map_err(|error| MtError::Session(error.to_string()))?;
        }
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        let media = saved_music_media(document.clone());
        self.runtime
            .block_on(self.client.download_media(&media, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        file_size(destination)
    }

    /// Downloads the chat's profile photo (the big variant) to `destination`.
    /// Returns `false` when the peer has no photo, so the UI keeps its initials
    /// avatar instead of creating an empty file.
    pub fn download_chat_avatar(
        &mut self,
        chat_id: i64,
        destination: &std::path::Path,
    ) -> Result<bool, MtError> {
        let peer = self
            .peer_objects
            .get(&chat_id)
            .cloned()
            .ok_or(MtError::UnknownChat(chat_id))?;
        let photo = self
            .runtime
            .block_on(peer.photo(true))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let Some(photo) = photo else {
            return Ok(false);
        };
        if let Some(parent) = destination.parent() {
            std::fs::create_dir_all(parent).map_err(|error| MtError::Session(error.to_string()))?;
        }
        if destination.exists() {
            std::fs::remove_file(destination)
                .map_err(|error| MtError::Session(error.to_string()))?;
        }
        self.runtime
            .block_on(self.client.download_media(&photo, destination))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(true)
    }

    /// Downloads the largest thumbnail no wider than `max_width` pixels. Photos
    /// and video/sticker documents both expose thumbnails, so list rendering
    /// never needs the full file.
    pub fn download_thumbnail(
        &mut self,
        chat_id: i64,
        message_id: i64,
        destination: &std::path::Path,
        max_width: u32,
    ) -> Result<u64, MtError> {
        let media = self.message_media(chat_id, message_id)?;
        let thumbs = match &media {
            Media::Photo(photo) => photo.thumbs(),
            Media::Document(document) => document.thumbs(),
            Media::Sticker(sticker) => sticker.document.thumbs(),
            _ => Vec::new(),
        };
        // Document thumbnails (videos, stickers, GIFs) often carry `size = 0`
        // even though the bytes are downloadable, so only unusable variants are
        // filtered out here. Candidates are then tried largest-first: a video
        // thumb that fails must not hide the next one.
        let mut candidates: Vec<_> = thumbs
            .into_iter()
            .filter(|thumb| {
                !matches!(
                    thumb,
                    grammers_client::media::PhotoSize::Empty(_)
                        | grammers_client::media::PhotoSize::Path(_)
                )
            })
            .collect();
        candidates.sort_by_key(|thumb| {
            let width = thumb_width(thumb).unwrap_or(0);
            (width < max_width, width.abs_diff(max_width))
        });
        if candidates.is_empty() {
            return Err(MtError::Config("media has no thumbnail".into()));
        }
        let mut last_error = None;
        for thumb in candidates {
            if destination.exists() {
                if let Err(error) = std::fs::remove_file(destination) {
                    last_error = Some(error.to_string());
                    continue;
                }
            }
            match self
                .runtime
                .block_on(self.client.download_media(&thumb, destination))
            {
                Ok(()) => match file_size(destination) {
                    Ok(size) if size > 0 => return Ok(size),
                    Ok(_) => last_error = Some("empty thumbnail".into()),
                    Err(error) => last_error = Some(error.to_string()),
                },
                Err(error) => last_error = Some(error.to_string()),
            }
        }
        Err(MtError::Network(
            last_error.unwrap_or_else(|| "thumbnail download failed".into()),
        ))
    }

    fn message_media(&mut self, chat_id: i64, message_id: i64) -> Result<Media, MtError> {
        let peer = self.peer_ref(chat_id)?;
        let id = message_id.min(i32::MAX as i64).max(1) as i32;
        let messages = self
            .runtime
            .block_on(self.client.get_messages_by_id(peer, &[id]))
            .map_err(|error| MtError::Network(error.to_string()))?;
        let message = messages
            .into_iter()
            .flatten()
            .next()
            .ok_or_else(|| MtError::Session(format!("message {message_id} not found")))?;
        message
            .media()
            .ok_or_else(|| MtError::Config("message has no media".into()))
    }

    /// Marks the dialog as read on the server. The caller must already have
    /// checked the Ghost policy; this method performs no policy decisions.
    pub fn mark_read(&mut self, chat_id: i64) -> Result<(), MtError> {
        let peer = self.peer_ref(chat_id)?;
        self.runtime
            .block_on(self.client.mark_as_read(peer))
            .map_err(|error| MtError::Network(error.to_string()))
    }

    /// Sets or clears Telegram's "mark as unread" flag on a dialog
    /// (`messages.markDialogUnread`).
    ///
    /// This is a server-side dialog flag, not a read receipt: it never sends
    /// `messages.readHistory` and is therefore independent of Ghost Mode. Saved
    /// messages have no dialog peer, so the caller must reject them before
    /// reaching this method.
    pub fn set_dialog_unread(&mut self, chat_id: i64, unread: bool) -> Result<(), MtError> {
        let peer = self.input_peer_for(chat_id)?;
        let request = mark_dialog_unread_request(peer, unread);
        self.runtime
            .block_on(self.client.invoke(&request))
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Moves a dialog into the archive (folder 1) or back to the main list.
    ///
    /// This is the server-side archive Telegram uses, so the change survives a
    /// restart and is visible on other devices after the next dialog sync.
    pub fn set_archived(&mut self, chat_id: i64, archived: bool) -> Result<(), MtError> {
        use grammers_client::tl;
        let peer = self.peer_ref(chat_id)?;
        let input = input_peer(peer)?;
        self.runtime
            .block_on(
                self.client
                    .invoke(&tl::functions::folders::EditPeerFolders {
                        folder_peers: vec![tl::enums::InputFolderPeer::Peer(
                            tl::types::InputFolderPeer {
                                peer: input,
                                folder_id: if archived { 1 } else { 0 },
                            },
                        )],
                    }),
            )
            .map_err(|error| MtError::Network(error.to_string()))?;
        Ok(())
    }

    /// Marks the chat read up to and including `max_id`.
    ///
    /// This is the explicit "Read until" action: it always sends the server
    /// call, even when Ghost Mode hides ordinary read receipts, because the
    /// user asked for exactly this receipt.
    pub fn read_until(&mut self, chat_id: i64, max_id: i64) -> Result<(), MtError> {
        use grammers_client::tl;
        use grammers_session::types::PeerKind;
        let peer = self.peer_ref(chat_id)?;
        let max_id = max_id.clamp(0, i32::MAX as i64) as i32;
        match peer.id.kind() {
            PeerKind::Channel => {
                let channel_id = peer
                    .id
                    .bare_id()
                    .ok_or_else(|| MtError::Session("channel has no id".into()))?;
                self.runtime
                    .block_on(self.client.invoke(&tl::functions::channels::ReadHistory {
                        channel: input_channel(peer, channel_id),
                        max_id,
                    }))
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
            _ => {
                self.runtime
                    .block_on(self.client.invoke(&tl::functions::messages::ReadHistory {
                        peer: input_peer(peer)?,
                        max_id,
                    }))
                    .map_err(|error| MtError::Network(error.to_string()))?;
            }
        }
        Ok(())
    }

    fn peer_ref(&mut self, chat_id: i64) -> Result<PeerRef, MtError> {
        if let Some(peer) = self.peers.get(&chat_id) {
            return Ok(*peer);
        }
        let id = PeerId::from_bot_api_dialog_id(chat_id).ok_or(MtError::UnknownChat(chat_id))?;
        let peer = self
            .runtime
            .block_on(self.client.resolve_peer(id.to_ambient_ref()))
            .map_err(|error| MtError::Network(error.to_string()))?;
        // Keep the resolved object so later permission checks can read the
        // channel's `broadcast`/`default_banned_rights` fields without another
        // request (archived chats are never filled by `fetch_dialogs`).
        self.peer_objects.insert(chat_id, peer.clone());
        let reference = self
            .runtime
            .block_on(peer.to_ref())
            .map_err(|error| MtError::Network(error.to_string()))?
            .ok_or_else(|| MtError::Session("peer has no cached authority".into()))?;
        self.peers.insert(chat_id, reference);
        Ok(reference)
    }

    /// Cached `InputPeer` for a dialog id, resolving the authority on demand.
    fn input_peer_for(&mut self, chat_id: i64) -> Result<tl::enums::InputPeer, MtError> {
        let reference = self.peer_ref(chat_id)?;
        input_peer(reference)
    }
}

impl Drop for TelegramSession {
    fn drop(&mut self) {
        self._pool.abort();
        self._updates.abort();
    }
}

/// Longest draft body Telegram stores, in code points.
pub const DRAFT_MAX_CHARS: usize = 4096;

/// Upper bound of [`TelegramSession::fetch_drafts`]; the account may hold more.
pub const DRAFT_FETCH_LIMIT: usize = 200;

/// Draft body as it is sent to Telegram: exactly what the user typed (no
/// trimming) up to [`DRAFT_MAX_CHARS`] code points. A draft that somehow grew
/// past the limit keeps its prefix instead of being dropped silently.
fn draft_body(text: &str) -> String {
    text.chars().take(DRAFT_MAX_CHARS).collect()
}

/// `messages.saveDraft` for [text] on [peer]. Kept separate from the session
/// method so serialisation is testable without a network.
fn save_draft_request(
    peer: tl::enums::InputPeer,
    text: &str,
) -> tl::functions::messages::SaveDraft {
    tl::functions::messages::SaveDraft {
        no_webpage: false,
        invert_media: false,
        reply_to: None,
        peer,
        message: draft_body(text),
        entities: None,
        media: None,
        effect: None,
        suggested_post: None,
        rich_message: None,
    }
}

/// Text stored in a raw `draftMessage`/`draftMessageEmpty` container.
fn raw_draft_text(draft: &tl::enums::DraftMessage) -> String {
    match draft {
        tl::enums::DraftMessage::Message(message) => message.message.clone(),
        tl::enums::DraftMessage::Empty(_) => String::new(),
    }
}

/// Non-empty drafts carried by the `updates` container of
/// `messages.getAllDrafts`, in server order and capped at [limit].
///
/// Deleted drafts arrive as `draftMessageEmpty` and are skipped; a chat with a
/// whitespace-only draft keeps it, because the composer text is preserved
/// verbatim.
fn drafts_from_updates(updates: &tl::enums::Updates, limit: usize) -> Vec<(i64, String)> {
    let list: &[tl::enums::Update] = match updates {
        tl::enums::Updates::Updates(value) => &value.updates,
        tl::enums::Updates::Combined(value) => &value.updates,
        tl::enums::Updates::UpdateShort(value) => std::slice::from_ref(&value.update),
        _ => return Vec::new(),
    };
    let mut drafts: Vec<(i64, String)> = Vec::new();
    for update in list {
        let tl::enums::Update::DraftMessage(update) = update else {
            continue;
        };
        let Some(chat_id) = raw_peer_id(&update.peer) else {
            continue;
        };
        let text = raw_draft_text(&update.draft);
        if text.is_empty() || drafts.iter().any(|(id, _)| *id == chat_id) {
            continue;
        }
        drafts.push((chat_id, text));
        if drafts.len() >= limit {
            break;
        }
    }
    drafts
}

/// Whether an account with [participant] rights may post in a channel.
///
/// [broadcast] is true for channels that are not megagroups; [members_muted]
/// reflects the channel's default `send_messages` ban. Extracted from
/// [`TelegramSession::can_post`] so the decision is testable without a network.
fn channel_can_post(
    participant: &grammers_client::tl::enums::ChannelParticipant,
    broadcast: bool,
    members_muted: bool,
) -> bool {
    use grammers_client::tl;
    match participant {
        tl::enums::ChannelParticipant::Creator(_) => true,
        tl::enums::ChannelParticipant::Admin(admin) => match &admin.admin_rights {
            tl::enums::ChatAdminRights::Rights(rights) => rights.post_messages,
        },
        tl::enums::ChannelParticipant::Banned(_) | tl::enums::ChannelParticipant::Left(_) => false,
        tl::enums::ChannelParticipant::ParticipantSelf(_)
        | tl::enums::ChannelParticipant::Participant(_) => !broadcast && !members_muted,
    }
}

/// Member rights encoded by `channel.default_banned_rights`:
/// `(can_post, can_send_media, can_create_polls)`.
///
/// Telegram stores bans as set flags, so an absent block means everything is
/// allowed. Sending media and polls still requires the base "send messages"
/// right: a member muted in the group cannot send any of them.
fn member_permissions(
    default_rights: Option<&grammers_client::tl::enums::ChatBannedRights>,
) -> (bool, bool, bool) {
    use grammers_client::tl;
    let Some(tl::enums::ChatBannedRights::Rights(rights)) = default_rights else {
        return (true, true, true);
    };
    let can_post = !rights.send_messages;
    (
        can_post,
        can_post && !rights.send_media,
        can_post && !rights.send_polls,
    )
}

/// Rights of an ordinary member in a channel plus the signed-in account's
/// admin/owner flag.
///
/// The three action flags always describe a plain participant: they come from
/// `channel.default_banned_rights` in a megagroup and are all `false` in a
/// broadcast channel, where subscribers never post. Being an administrator is
/// reported separately by `is_admin` so the UI can say "you can, members cannot".
fn group_permissions_for_participant(
    participant: &grammers_client::tl::enums::ChannelParticipant,
    broadcast: bool,
    default_rights: Option<&grammers_client::tl::enums::ChatBannedRights>,
) -> RemoteGroupPermissions {
    use grammers_client::tl;
    let is_admin = matches!(
        participant,
        tl::enums::ChannelParticipant::Creator(_) | tl::enums::ChannelParticipant::Admin(_)
    );
    let (can_post, can_send_media, can_create_polls) = if broadcast {
        (false, false, false)
    } else {
        member_permissions(default_rights)
    };
    RemoteGroupPermissions {
        can_post,
        can_send_media,
        can_create_polls,
        is_admin,
    }
}

/// Classifies a dialog for folder rules: `(is_bot, is_contact, is_group,
/// is_broadcast)`.
fn dialog_flags(dialog: &grammers_client::peer::Dialog) -> (bool, bool, bool, bool) {
    use grammers_client::tl;
    match dialog.peer() {
        Peer::User(user) => {
            let (bot, contact) = match &user.raw {
                tl::enums::User::User(raw) => (raw.bot, raw.contact),
                tl::enums::User::Empty(_) => (false, false),
            };
            (bot, contact, false, false)
        }
        Peer::Group(_) | Peer::Community(_) => (false, false, true, false),
        Peer::Channel(channel) => (false, false, channel.raw.megagroup, channel.raw.broadcast),
    }
}

/// A stable `client_id` for one imported phone number. Telegram echoes it back
/// in `imported`/`retry_contacts`; FNV-1a keeps it deterministic so a retry
/// refers to the same entry.
fn contact_client_id(phone: &str) -> i64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for byte in phone.as_bytes() {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    // Stay in the positive half so the value is safe for TL serialisation.
    (hash & i64::MAX as u64) as i64
}

/// Builds the single `InputPhoneContact` entry used by `contacts.importContacts`.
fn input_phone_contact(
    client_id: i64,
    phone: &str,
    first_name: &str,
    last_name: &str,
) -> grammers_client::tl::enums::InputContact {
    use grammers_client::tl;

    tl::enums::InputContact::InputPhoneContact(tl::types::InputPhoneContact {
        client_id,
        phone: phone.trim().to_string(),
        first_name: first_name.trim().to_string(),
        last_name: last_name.trim().to_string(),
        note: None,
    })
}

/// Converts a raw Telegram user into the contact shape shared with the UI.
fn remote_contact_from_user(user: &grammers_client::tl::types::User) -> RemoteContact {
    let first = user.first_name.clone().unwrap_or_default();
    let last = user.last_name.clone().unwrap_or_default();
    let name = format!("{first} {last}").trim().to_string();
    RemoteContact {
        user_id: user.id,
        name: if name.is_empty() {
            format!("User {}", user.id)
        } else {
            name
        },
        username: user.username.clone(),
        phone: user.phone.clone(),
        access_hash: user.access_hash.unwrap_or(0),
    }
}

/// Builds a cacheable peer reference from an `InputPeer` the server just sent.
/// Used by the raw archive pages, which have no grammers `Dialog` object.
fn peer_ref_from_input(peer: &grammers_client::tl::enums::InputPeer) -> Option<PeerRef> {
    use grammers_client::tl;
    match peer {
        tl::enums::InputPeer::User(user) => PeerId::user(user.user_id).map(|id| PeerRef {
            id,
            auth: PeerAuth::from_hash(user.access_hash),
        }),
        tl::enums::InputPeer::Chat(chat) => PeerId::chat(chat.chat_id).map(|id| PeerRef {
            id,
            auth: PeerAuth::default(),
        }),
        tl::enums::InputPeer::Channel(channel) => {
            PeerId::channel(channel.channel_id).map(|id| PeerRef {
                id,
                auth: PeerAuth::from_hash(channel.access_hash),
            })
        }
        _ => None,
    }
}

/// Maps an MTProto peer to the Bot API dialog id.
fn raw_peer_id(peer: &grammers_client::tl::enums::Peer) -> Option<i64> {
    use grammers_client::tl::enums::Peer as RawPeer;
    match peer {
        RawPeer::User(peer) => Some(peer.user_id),
        RawPeer::Chat(peer) => Some(-peer.chat_id),
        RawPeer::Channel(peer) => Some(-(1_000_000_000_000 + peer.channel_id)),
    }
}

/// True when the author of a raw message is the chat itself. Telegram encodes
/// anonymous administrators ("send as channel") by putting the group's channel
/// peer into `from_id`, so its id equals the chat id. Broadcast channel posts
/// also point at the channel, but carry the `post` flag and are not anonymous
/// administrators, so they are excluded.
fn raw_message_is_anonymous_admin(raw: &grammers_client::tl::types::Message, chat_id: i64) -> bool {
    !raw.post && raw.from_id.as_ref().and_then(raw_peer_id) == Some(chat_id)
}

/// Same check for a grammers message, including service/empty variants.
fn grammers_message_is_anonymous_admin(
    message: &grammers_client::message::Message,
    chat_id: i64,
) -> bool {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => {
            raw_message_is_anonymous_admin(raw, chat_id)
        }
        _ => false,
    }
}

/// Maps a folder peer reference to the Bot API dialog id used everywhere else.
fn input_peer_dialog_id(peer: &grammers_client::tl::enums::InputPeer) -> Option<i64> {
    use grammers_client::tl::enums::InputPeer;
    match peer {
        InputPeer::User(user) => Some(user.user_id),
        InputPeer::Chat(chat) => Some(-chat.chat_id),
        InputPeer::Channel(channel) => Some(-(1_000_000_000_000 + channel.channel_id)),
        _ => None,
    }
}

/// Folder id of a dialog filter, including the shared chatlist variant. `None`
/// for the default (empty) entry, which carries no id.
fn dialog_filter_id(filter: &grammers_client::tl::enums::DialogFilter) -> Option<i64> {
    use grammers_client::tl::enums::DialogFilter;
    match filter {
        DialogFilter::Filter(filter) => Some(i64::from(filter.id)),
        DialogFilter::Chatlist(filter) => Some(i64::from(filter.id)),
        DialogFilter::Default => None,
    }
}

/// Parses one `messages.getDialogFilters` entry into the folder model.
///
/// Pure by design: the network half lives in
/// [`TelegramSession::fetch_folders`], so a captured filter fixture can be
/// tested without a session.
fn remote_folder_from_filter(
    index: usize,
    filter: &grammers_client::tl::types::DialogFilter,
) -> RemoteFolder {
    let peers = |list: &[grammers_client::tl::enums::InputPeer]| -> Vec<i64> {
        list.iter().filter_map(input_peer_dialog_id).collect()
    };
    let title = match &filter.title {
        grammers_client::tl::enums::TextWithEntities::Entities(text) => text.text.clone(),
    };
    RemoteFolder {
        id: i64::from(filter.id),
        title,
        emoticon: filter.emoticon.clone(),
        sort_order: index as i64,
        pinned_peers: peers(&filter.pinned_peers),
        include_peers: peers(&filter.include_peers),
        exclude_peers: peers(&filter.exclude_peers),
        contacts: filter.contacts,
        non_contacts: filter.non_contacts,
        groups: filter.groups,
        broadcasts: filter.broadcasts,
        bots: filter.bots,
        exclude_muted: filter.exclude_muted,
        exclude_read: filter.exclude_read,
        exclude_archived: filter.exclude_archived,
    }
}

/// Parses one `stickerSet` from `messages.getAllStickers` into the list model.
///
/// Pure by design: a captured TL fixture can be round-tripped through the wire
/// format and checked without a session. `sort_order` is the position in the
/// response, because Telegram returns installed sets in display order.
fn remote_sticker_set(
    set: &grammers_client::tl::types::StickerSet,
    sort_order: i64,
) -> RemoteStickerSet {
    RemoteStickerSet {
        id: set.id as u64,
        access_hash: set.access_hash,
        title: set.title.clone(),
        short_name: set.short_name.clone(),
        count: set.count.max(0) as u32,
        sort_order,
        has_thumb: set.thumbs.as_ref().is_some_and(|thumbs| !thumbs.is_empty())
            || set.thumb_document_id.is_some(),
        archived: set.archived,
    }
}

/// Flattens one `messages.stickerSet` into the preview model.
///
/// Pure by design: a captured TL fixture can be checked without a session.
/// Empty document placeholders are skipped, and every document keeps its id,
/// hash, emoji, mime type and dimensions so the picker can send or fetch it
/// later without another `getStickerSet` call.
fn remote_sticker_preview(
    full: &grammers_client::tl::types::messages::StickerSet,
) -> RemoteStickerPreview {
    let grammers_client::tl::enums::StickerSet::Set(meta) = &full.set;
    let stickers = full
        .documents
        .iter()
        .filter_map(|document| {
            let grammers_client::tl::enums::Document::Document(document) = document else {
                return None;
            };
            Some(remote_sticker_item(document))
        })
        .take(STICKER_PREVIEW_LIMIT)
        .collect();
    RemoteStickerPreview {
        id: meta.id as u64,
        access_hash: meta.access_hash,
        title: meta.title.clone(),
        short_name: meta.short_name.clone(),
        set_type: sticker_set_type(meta).to_string(),
        count: meta.count.max(0) as u32,
        archived: meta.archived,
        stickers,
    }
}

/// Maps one sticker document onto the metadata the preview grid needs.
fn remote_sticker_item(document: &grammers_client::tl::types::Document) -> RemoteStickerItem {
    use grammers_client::tl;
    let emoji = document
        .attributes
        .iter()
        .find_map(|attribute| match attribute {
            tl::enums::DocumentAttribute::Sticker(sticker) => Some(sticker.alt.trim().to_string()),
            _ => None,
        })
        .unwrap_or_default();
    let (width, height) = sticker_dimensions(document);
    RemoteStickerItem {
        id: document.id,
        access_hash: document.access_hash,
        emoji,
        mime_type: document.mime_type.clone(),
        width,
        height,
    }
}

/// Reads the pixel size of a sticker: static and animated stickers expose
/// `imageSize`, video stickers expose `video`. Missing or negative values
/// collapse to zero so the UI can fall back to a square cell.
fn sticker_dimensions(document: &grammers_client::tl::types::Document) -> (u32, u32) {
    use grammers_client::tl;
    let image = document
        .attributes
        .iter()
        .find_map(|attribute| match attribute {
            tl::enums::DocumentAttribute::ImageSize(size) => Some((size.w, size.h)),
            _ => None,
        });
    let video = document
        .attributes
        .iter()
        .find_map(|attribute| match attribute {
            tl::enums::DocumentAttribute::Video(video) => Some((video.w, video.h)),
            _ => None,
        });
    let (width, height) = image.or(video).unwrap_or((0, 0));
    (width.max(0) as u32, height.max(0) as u32)
}

/// Stable machine value for `RemoteStickerPreview::set_type`; the UI localizes
/// it, so no user-visible English leaves this crate.
fn sticker_set_type(set: &grammers_client::tl::types::StickerSet) -> &'static str {
    if set.masks {
        "mask"
    } else if set.emojis {
        "emoji"
    } else {
        "regular"
    }
}

/// Builds the `InputStickerSet` for `messages.uninstallStickerSet`.
///
/// Only the id is validated: zero is not a sticker set, while `access_hash`
/// may legitimately be zero for public sets.
fn sticker_set_input(
    id: u64,
    access_hash: i64,
) -> Result<grammers_client::tl::enums::InputStickerSet, MtError> {
    use grammers_client::tl;
    if id == 0 {
        return Err(MtError::InvalidArgument(
            "sticker set id must not be zero".into(),
        ));
    }
    Ok(tl::enums::InputStickerSet::Id(
        tl::types::InputStickerSetId {
            id: id as i64,
            access_hash,
        },
    ))
}

/// Builds the `InputStickerSet` for a public set referenced by short name.
fn sticker_set_input_by_name(
    short_name: &str,
) -> Result<grammers_client::tl::enums::InputStickerSet, MtError> {
    use grammers_client::tl;
    let short_name = normalize_sticker_set_name(short_name)?;
    Ok(tl::enums::InputStickerSet::ShortName(
        tl::types::InputStickerSetShortName { short_name },
    ))
}

/// Normalises a sticker set reference into the bare lower-case short name.
///
/// Accepts the name itself, `t.me/addstickers/<name>`, the full
/// `https://t.me/addstickers/<name>` form and `tg://addstickers?set=<name>`.
/// Telegram short names are ASCII letters, digits and underscores, so any
/// other character (including an extra path segment or query) is rejected
/// instead of being forwarded to the server.
fn normalize_sticker_set_name(raw: &str) -> Result<String, MtError> {
    let trimmed = raw.trim();
    let mut name = trimmed;
    for prefix in [
        "https://t.me/addstickers/",
        "http://t.me/addstickers/",
        "t.me/addstickers/",
        "tg://addstickers?set=",
    ] {
        if let Some(rest) = strip_prefix_ignore_ascii_case(trimmed, prefix) {
            name = rest;
            break;
        }
    }
    let name = name.to_ascii_lowercase();
    let valid = !name.is_empty()
        && name.len() <= 64
        && name
            .chars()
            .all(|ch| ch.is_ascii_alphanumeric() || ch == '_');
    if !valid {
        return Err(MtError::Config("invalid sticker set name".into()));
    }
    Ok(name)
}

/// Case-insensitive ASCII prefix strip, used for URL schemes and hosts.
fn strip_prefix_ignore_ascii_case<'a>(value: &'a str, prefix: &str) -> Option<&'a str> {
    let head = value.get(..prefix.len())?;
    if head.eq_ignore_ascii_case(prefix) {
        value.get(prefix.len()..)
    } else {
        None
    }
}

/// Validates and converts the display order for `messages.reorderStickerSets`.
///
/// The server replaces the stored order with exactly this vector, so an empty
/// list, a zero id or a duplicate would corrupt or silently truncate the list.
/// `u64` ids are cast bit-for-bit to `i64`, the width Telegram uses on the wire.
fn sticker_set_order(ids: &[u64]) -> Result<Vec<i64>, MtError> {
    if ids.is_empty() {
        return Err(MtError::InvalidArgument(
            "sticker set order must not be empty".into(),
        ));
    }
    let mut seen = std::collections::BTreeSet::new();
    for id in ids {
        if *id == 0 {
            return Err(MtError::InvalidArgument(
                "sticker set id must not be zero".into(),
            ));
        }
        if !seen.insert(*id) {
            return Err(MtError::InvalidArgument(format!(
                "sticker set order contains duplicate id {id}"
            )));
        }
    }
    Ok(ids.iter().map(|id| *id as i64).collect())
}

/// Builds the `InputChannel` used by `channels.*` methods from a cached peer.
fn input_channel(peer: PeerRef, channel_id: i64) -> grammers_client::tl::enums::InputChannel {
    use grammers_client::tl;
    tl::enums::InputChannel::Channel(tl::types::InputChannel {
        channel_id,
        access_hash: peer.auth.hash(),
    })
}

/// Server method [`TelegramSession::chat_stats`] picks for a peer.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ChatStatsKind {
    Broadcast,
    Megagroup,
}

/// Both reports are capped server-side; the local cap guards against a future
/// server sending more rows than the screen can render.
const STATS_TOP_LIMIT: usize = 50;

/// `(broadcast, megagroup)` flags of a resolved peer.
///
/// `Peer::Channel` only represents broadcast channels; a megagroup is a
/// `Peer::Group` wrapping a `Chat::Channel`/`Chat::ChannelForbidden`, which is
/// where its flags live. Private chats and basic groups have none.
fn channel_flags(peer: Option<&Peer>) -> (bool, bool) {
    use grammers_client::tl;

    match peer {
        Some(Peer::Channel(_)) => (true, false),
        Some(Peer::Group(group)) => match &group.raw {
            tl::enums::Chat::Channel(channel) => (channel.broadcast, channel.megagroup),
            tl::enums::Chat::ChannelForbidden(channel) => (channel.broadcast, channel.megagroup),
            _ => (false, false),
        },
        _ => (false, false),
    }
}

/// Picks the statistics report for a peer, rejecting chats that have none.
///
/// Kept separate from the RPC so the error for a private chat or a basic group
/// is testable without a network.
fn stats_kind(broadcast: bool, megagroup: bool) -> Result<ChatStatsKind, MtError> {
    if broadcast && !megagroup {
        Ok(ChatStatsKind::Broadcast)
    } else if megagroup && !broadcast {
        Ok(ChatStatsKind::Megagroup)
    } else {
        Err(MtError::Config(
            "statistics are available only for channels and supergroups".into(),
        ))
    }
}

/// `StatsAbsValueAndPrev` as the UI model.
fn stats_value(value: &grammers_client::tl::enums::StatsAbsValueAndPrev) -> RemoteStatValue {
    use grammers_client::tl;
    let tl::enums::StatsAbsValueAndPrev::Prev(value) = value;
    RemoteStatValue {
        current: value.current,
        previous: value.previous,
    }
}

/// `StatsPercentValue` as a percentage, or `None` when the total is unusable.
fn stats_percent(part: f64, total: f64) -> Option<f64> {
    if total > 0.0 {
        Some(part / total * 100.0)
    } else {
        None
    }
}

/// First and last day of a report, in unix seconds.
fn stats_period(period: &grammers_client::tl::enums::StatsDateRangeDays) -> (i32, i32) {
    use grammers_client::tl;
    let tl::enums::StatsDateRangeDays::Days(period) = period;
    (period.min_date, period.max_date)
}

/// Display name for a statistics row.
///
/// First and last name are trimmed and joined with a single space; when both
/// are empty the `@username` is used. An account the server sent without any
/// name stays empty so the UI can fall back to the numeric id.
fn stats_display_name(first: Option<&str>, last: Option<&str>, username: Option<&str>) -> String {
    let first = first.unwrap_or_default().trim();
    let last = last.unwrap_or_default().trim();
    let mut name = String::with_capacity(first.len() + last.len() + 1);
    for part in [first, last] {
        if part.is_empty() {
            continue;
        }
        if !name.is_empty() {
            name.push(' ');
        }
        name.push_str(part);
    }
    if !name.is_empty() {
        return name;
    }
    let username = username
        .unwrap_or_default()
        .trim()
        .trim_start_matches('@')
        .trim();
    if username.is_empty() {
        String::new()
    } else {
        format!("@{username}")
    }
}

/// Name table of the `users` vector carried by a megagroup report.
fn stats_user_names(users: &[grammers_client::tl::enums::User]) -> BTreeMap<i64, String> {
    use grammers_client::tl;
    users
        .iter()
        .filter_map(|user| match user {
            tl::enums::User::User(user) => Some((
                user.id,
                stats_display_name(
                    user.first_name.as_deref(),
                    user.last_name.as_deref(),
                    user.username.as_deref(),
                ),
            )),
            tl::enums::User::Empty(_) => None,
        })
        .collect()
}

/// Name of a statistics row; empty when its user is missing from the report.
fn stats_user_name(user_id: i64, names: &BTreeMap<i64, String>) -> String {
    names.get(&user_id).cloned().unwrap_or_default()
}

/// Top posters of a megagroup report, in server order and capped locally.
fn top_posters(
    rows: &[grammers_client::tl::enums::StatsGroupTopPoster],
    names: &BTreeMap<i64, String>,
) -> Vec<RemoteTopPoster> {
    use grammers_client::tl;
    rows.iter()
        .take(STATS_TOP_LIMIT)
        .map(|row| {
            let tl::enums::StatsGroupTopPoster::Poster(row) = row;
            RemoteTopPoster {
                user_id: row.user_id,
                name: stats_user_name(row.user_id, names),
                messages: row.messages,
                avg_chars: row.avg_chars,
            }
        })
        .collect()
}

/// Top administrators of a megagroup report.
fn top_admins(
    rows: &[grammers_client::tl::enums::StatsGroupTopAdmin],
    names: &BTreeMap<i64, String>,
) -> Vec<RemoteTopAdmin> {
    use grammers_client::tl;
    rows.iter()
        .take(STATS_TOP_LIMIT)
        .map(|row| {
            let tl::enums::StatsGroupTopAdmin::Admin(row) = row;
            RemoteTopAdmin {
                user_id: row.user_id,
                name: stats_user_name(row.user_id, names),
                deleted: row.deleted,
                kicked: row.kicked,
                banned: row.banned,
            }
        })
        .collect()
}

/// Top inviters of a megagroup report.
fn top_inviters(
    rows: &[grammers_client::tl::enums::StatsGroupTopInviter],
    names: &BTreeMap<i64, String>,
) -> Vec<RemoteTopInviter> {
    use grammers_client::tl;
    rows.iter()
        .take(STATS_TOP_LIMIT)
        .map(|row| {
            let tl::enums::StatsGroupTopInviter::Inviter(row) = row;
            RemoteTopInviter {
                user_id: row.user_id,
                name: stats_user_name(row.user_id, names),
                invited: row.invitations,
            }
        })
        .collect()
}

/// Per-post counters of a broadcast report, newest post first.
///
/// Story counters share the enum but carry a story id instead of a message id,
/// so they are skipped.
fn recent_post_interactions(
    rows: &[grammers_client::tl::enums::PostInteractionCounters],
) -> Vec<RemotePostInteractions> {
    use grammers_client::tl;
    let mut posts: Vec<RemotePostInteractions> = rows
        .iter()
        .filter_map(|row| match row {
            tl::enums::PostInteractionCounters::Message(row) => Some(RemotePostInteractions {
                message_id: i64::from(row.msg_id),
                views: row.views,
                shares: row.forwards,
                reactions: row.reactions,
            }),
            tl::enums::PostInteractionCounters::Story(_) => None,
        })
        .collect();
    posts.sort_by_key(|post| std::cmp::Reverse(post.message_id));
    posts
}

/// Maps `stats.broadcastStats` into the shared statistics model.
fn broadcast_stats(stats: grammers_client::tl::types::stats::BroadcastStats) -> RemoteChatStats {
    let (period_min_date, period_max_date) = stats_period(&stats.period);
    RemoteChatStats {
        broadcast: true,
        period_min_date,
        period_max_date,
        followers: Some(stats_value(&stats.followers)),
        views_per_post: Some(stats_value(&stats.views_per_post)),
        shares_per_post: Some(stats_value(&stats.shares_per_post)),
        reactions_per_post: Some(stats_value(&stats.reactions_per_post)),
        enabled_notifications_percent: {
            let grammers_client::tl::enums::StatsPercentValue::Value(value) =
                &stats.enabled_notifications;
            stats_percent(value.part, value.total)
        },
        members: None,
        messages: None,
        viewers: None,
        posters: None,
        top_posters: Vec::new(),
        top_admins: Vec::new(),
        top_inviters: Vec::new(),
        recent_posts: recent_post_interactions(&stats.recent_posts_interactions),
    }
}

/// Maps `stats.megagroupStats` (and its user table) into the shared model.
fn megagroup_stats(stats: grammers_client::tl::types::stats::MegagroupStats) -> RemoteChatStats {
    let (period_min_date, period_max_date) = stats_period(&stats.period);
    let names = stats_user_names(&stats.users);
    RemoteChatStats {
        broadcast: false,
        period_min_date,
        period_max_date,
        followers: None,
        views_per_post: None,
        shares_per_post: None,
        reactions_per_post: None,
        enabled_notifications_percent: None,
        members: Some(stats_value(&stats.members)),
        messages: Some(stats_value(&stats.messages)),
        viewers: Some(stats_value(&stats.viewers)),
        posters: Some(stats_value(&stats.posters)),
        top_posters: top_posters(&stats.top_posters, &names),
        top_admins: top_admins(&stats.top_admins, &names),
        top_inviters: top_inviters(&stats.top_inviters, &names),
        recent_posts: Vec::new(),
    }
}

/// Builds the `InputPeer` used by `messages.*` methods from a cached peer.
fn input_peer(peer: PeerRef) -> Result<grammers_client::tl::enums::InputPeer, MtError> {
    use grammers_client::tl;
    use grammers_session::types::PeerKind;
    let id = peer
        .id
        .bare_id()
        .ok_or_else(|| MtError::Session("peer has no id".into()))?;
    Ok(match peer.id.kind() {
        PeerKind::User => tl::enums::InputPeer::User(tl::types::InputPeerUser {
            user_id: id,
            access_hash: peer.auth.hash(),
        }),
        PeerKind::Chat => tl::enums::InputPeer::Chat(tl::types::InputPeerChat { chat_id: id }),
        PeerKind::Channel => tl::enums::InputPeer::Channel(tl::types::InputPeerChannel {
            channel_id: id,
            access_hash: peer.auth.hash(),
        }),
    })
}

/// Indexes a participant response's users by id, dropping deleted accounts.
fn participant_users(
    users: Vec<grammers_client::tl::enums::User>,
) -> BTreeMap<i64, grammers_client::tl::types::User> {
    use grammers_client::tl;
    users
        .into_iter()
        .filter_map(|user| match user {
            tl::enums::User::User(user) if !user.deleted => Some((user.id, user)),
            _ => None,
        })
        .collect()
}

/// Telegram caps one `messages.getChatInviteImporters` page at 100 rows.
const JOIN_REQUEST_LIMIT: i32 = 100;

/// How many administrator actions the chat info screen asks for.
const ADMIN_LOG_LIMIT: i32 = 50;

/// Telegram caps one `messages.getExportedChatInvites` page at 100 rows.
const INVITE_LINK_LIMIT: i32 = 100;

/// Builds `messages.exportChatInvite` with the optional restrictions the create
/// dialog can set. Kept separate from the session method so the wire layout is
/// unit-testable without a network.
fn export_invite_request(
    peer: grammers_client::tl::enums::InputPeer,
    title: Option<String>,
    expire_date: Option<i32>,
    usage_limit: Option<i32>,
) -> grammers_client::tl::functions::messages::ExportChatInvite {
    use grammers_client::tl;
    tl::functions::messages::ExportChatInvite {
        legacy_revoke_permanent: false,
        request_needed: false,
        peer,
        expire_date,
        usage_limit,
        title,
        subscription_pricing: None,
    }
}

/// Normalizes an invite link argument before it is sent back to Telegram.
fn invite_link_argument(link: &str) -> Result<String, MtError> {
    let link = link.trim();
    if link.is_empty() {
        return Err(MtError::Config("invite link is empty".into()));
    }
    Ok(link.to_string())
}

/// One exported invite as the chat info screen shows it.
fn invite_link_from_exported(
    invite: grammers_client::tl::types::ChatInviteExported,
    users: &BTreeMap<i64, grammers_client::tl::types::User>,
) -> RemoteInviteLink {
    RemoteInviteLink {
        link: invite.link,
        title: invite
            .title
            .as_deref()
            .map(str::trim)
            .filter(|title| !title.is_empty())
            .map(str::to_string),
        revoked: invite.revoked,
        permanent: invite.permanent,
        usage: i64::from(invite.usage.unwrap_or(0)),
        limit: invite.usage_limit.map(i64::from).filter(|limit| *limit > 0),
        expire_date: invite.expire_date.map(i64::from).filter(|date| *date > 0),
        created_by: users.get(&invite.admin_id).map(user_name),
    }
}

/// Turns a `messages.exportedChatInvites` report into display rows.
///
/// A creator missing from the users list keeps `created_by = None` instead of
/// dropping the row, so a link never disappears silently.
fn invite_links_from_report(
    invites: &[grammers_client::tl::enums::ExportedChatInvite],
    users: &BTreeMap<i64, grammers_client::tl::types::User>,
) -> Vec<RemoteInviteLink> {
    use grammers_client::tl;
    invites
        .iter()
        .filter_map(|invite| match invite {
            tl::enums::ExportedChatInvite::ChatInviteExported(invite) => {
                Some(invite_link_from_exported(invite.clone(), users))
            }
            tl::enums::ExportedChatInvite::ChatInvitePublicJoinRequests => None,
        })
        .collect()
}

/// Extracts the exported invite from a create/revoke response.
fn invite_link_from_response(
    response: grammers_client::tl::enums::messages::ExportedChatInvite,
) -> Result<RemoteInviteLink, MtError> {
    let users = participant_users(response.users());
    invite_link_from_export_with_users(response.invite(), &users)
}

/// Extracts the invite from a bare `messages.exportChatInvite` response, which
/// has no user report: the creator is always the signed-in account.
fn invite_link_from_export(
    response: grammers_client::tl::enums::ExportedChatInvite,
) -> Result<RemoteInviteLink, MtError> {
    invite_link_from_export_with_users(response, &BTreeMap::new())
}

fn invite_link_from_export_with_users(
    invite: grammers_client::tl::enums::ExportedChatInvite,
    users: &BTreeMap<i64, grammers_client::tl::types::User>,
) -> Result<RemoteInviteLink, MtError> {
    use grammers_client::tl;
    match invite {
        tl::enums::ExportedChatInvite::ChatInviteExported(invite) => {
            Ok(invite_link_from_exported(invite, users))
        }
        tl::enums::ExportedChatInvite::ChatInvitePublicJoinRequests => Err(MtError::Config(
            "the chat only accepts join requests, not invite links".into(),
        )),
    }
}

/// Display name of a raw user, or `User <id>` when the server sent no name.
fn user_name(user: &grammers_client::tl::types::User) -> String {
    let first = user.first_name.clone().unwrap_or_default();
    let last = user.last_name.clone().unwrap_or_default();
    let name = format!("{first} {last}").trim().to_string();
    if name.is_empty() {
        format!("User {}", user.id)
    } else {
        name
    }
}

/// Display name of the account behind an administrator-log event.
///
/// System events (`user_id` zero or negative) have no actor, so their name is
/// empty and the UI shows the action alone.
fn admin_log_user_name(
    user_id: i64,
    users: &BTreeMap<i64, grammers_client::tl::types::User>,
) -> String {
    if user_id <= 0 {
        return String::new();
    }
    users
        .get(&user_id)
        .map(user_name)
        .unwrap_or_else(|| format!("User {user_id}"))
}

/// Turns a `messages.chatInviteImporters` report into the rows the chat info
/// screen shows. An importer without a resolved user keeps the numeric
/// fallback so a request never disappears silently.
fn join_requests_from_report(
    importers: &[grammers_client::tl::enums::ChatInviteImporter],
    users: &BTreeMap<i64, grammers_client::tl::types::User>,
) -> Vec<RemoteJoinRequest> {
    use grammers_client::tl;
    importers
        .iter()
        .map(|importer| {
            let tl::enums::ChatInviteImporter::Importer(importer) = importer;
            let user = users.get(&importer.user_id);
            RemoteJoinRequest {
                user_id: importer.user_id,
                name: user
                    .map(user_name)
                    .unwrap_or_else(|| format!("User {}", importer.user_id)),
                username: user.and_then(|user| user.username.clone()),
                date: i64::from(importer.date),
                bio: importer
                    .about
                    .as_deref()
                    .map(str::trim)
                    .filter(|bio| !bio.is_empty())
                    .map(str::to_string),
            }
        })
        .collect()
}

/// Turns a `channels.adminLogResults` payload into display rows.
fn admin_log_entries_from_report(
    events: &[grammers_client::tl::enums::ChannelAdminLogEvent],
    users: &BTreeMap<i64, grammers_client::tl::types::User>,
) -> Vec<RemoteAdminLogEntry> {
    use grammers_client::tl;
    events
        .iter()
        .map(|event| {
            let tl::enums::ChannelAdminLogEvent::Event(event) = event;
            RemoteAdminLogEntry {
                id: event.id,
                user_name: admin_log_user_name(event.user_id, users),
                action: admin_log_action_type(&event.action).to_string(),
                date: i64::from(event.date),
            }
        })
        .collect()
}

/// Stable snake_case type of one administrator action.
///
/// The strings are the Kotlin-side contract (`humanizeAdminAction`), not user
/// text: keeping them in Rust means the UI owns every translation. The match is
/// exhaustive, so a grammers upgrade that adds an event fails to compile here
/// instead of silently dropping rows.
fn admin_log_action_type(
    action: &grammers_client::tl::enums::ChannelAdminLogEventAction,
) -> &'static str {
    use grammers_client::tl::enums::ChannelAdminLogEventAction as Action;
    match action {
        Action::ChangeTitle(_) => "change_title",
        Action::ChangeAbout(_) => "change_about",
        Action::ChangeUsername(_) => "change_username",
        Action::ChangePhoto(_) => "change_photo",
        Action::ToggleInvites(_) => "toggle_invites",
        Action::ToggleSignatures(_) => "toggle_signatures",
        Action::UpdatePinned(_) => "update_pinned",
        Action::EditMessage(_) => "edit_message",
        Action::DeleteMessage(_) => "delete_message",
        Action::ParticipantJoin => "participant_join",
        Action::ParticipantLeave => "participant_leave",
        Action::ParticipantInvite(_) => "participant_invite",
        Action::ParticipantToggleBan(_) => "participant_toggle_ban",
        Action::ParticipantToggleAdmin(_) => "participant_toggle_admin",
        Action::ChangeStickerSet(_) => "change_sticker_set",
        Action::TogglePreHistoryHidden(_) => "toggle_pre_history_hidden",
        Action::DefaultBannedRights(_) => "default_banned_rights",
        Action::StopPoll(_) => "stop_poll",
        Action::ChangeLinkedChat(_) => "change_linked_chat",
        Action::ChangeLocation(_) => "change_location",
        Action::ToggleSlowMode(_) => "toggle_slow_mode",
        Action::StartGroupCall(_) => "start_group_call",
        Action::DiscardGroupCall(_) => "discard_group_call",
        Action::ParticipantMute(_) => "participant_mute",
        Action::ParticipantUnmute(_) => "participant_unmute",
        Action::ToggleGroupCallSetting(_) => "toggle_group_call_setting",
        Action::ParticipantJoinByInvite(_) => "participant_join_by_invite",
        Action::ExportedInviteDelete(_) => "exported_invite_delete",
        Action::ExportedInviteRevoke(_) => "exported_invite_revoke",
        Action::ExportedInviteEdit(_) => "exported_invite_edit",
        Action::ParticipantVolume(_) => "participant_volume",
        Action::ChangeHistoryTtl(_) => "change_history_ttl",
        Action::ParticipantJoinByRequest(_) => "participant_join_by_request",
        Action::ToggleNoForwards(_) => "toggle_no_forwards",
        Action::SendMessage(_) => "send_message",
        Action::ChangeAvailableReactions(_) => "change_available_reactions",
        Action::ChangeUsernames(_) => "change_usernames",
        Action::ToggleForum(_) => "toggle_forum",
        Action::CreateTopic(_) => "create_topic",
        Action::EditTopic(_) => "edit_topic",
        Action::DeleteTopic(_) => "delete_topic",
        Action::PinTopic(_) => "pin_topic",
        Action::ToggleAntiSpam(_) => "toggle_anti_spam",
        Action::ChangePeerColor(_) => "change_peer_color",
        Action::ChangeProfilePeerColor(_) => "change_profile_peer_color",
        Action::ChangeWallpaper(_) => "change_wallpaper",
        Action::ChangeEmojiStatus(_) => "change_emoji_status",
        Action::ChangeEmojiStickerSet(_) => "change_emoji_sticker_set",
        Action::ToggleSignatureProfiles(_) => "toggle_signature_profiles",
        Action::ParticipantSubExtend(_) => "participant_sub_extend",
        Action::ToggleAutotranslation(_) => "toggle_autotranslation",
        Action::ParticipantEditRank(_) => "participant_edit_rank",
    }
}

/// The bare user id carried by a `channels.channelParticipants` entry.
fn channel_participant_user_id(
    participant: &grammers_client::tl::enums::ChannelParticipant,
) -> Option<i64> {
    use grammers_client::tl;
    match participant {
        tl::enums::ChannelParticipant::Participant(participant) => Some(participant.user_id),
        tl::enums::ChannelParticipant::ParticipantSelf(participant) => Some(participant.user_id),
        tl::enums::ChannelParticipant::Creator(participant) => Some(participant.user_id),
        tl::enums::ChannelParticipant::Admin(participant) => Some(participant.user_id),
        tl::enums::ChannelParticipant::Banned(participant) => match &participant.peer {
            tl::enums::Peer::User(user) => Some(user.user_id),
            _ => None,
        },
        tl::enums::ChannelParticipant::Left(participant) => match &participant.peer {
            tl::enums::Peer::User(user) => Some(user.user_id),
            _ => None,
        },
    }
}

/// Maps a raw user into the membership record shown by the member list.
/// Basic groups (`ChatParticipant`) use the same admin flag as channels.
fn basic_group_participant_is_admin(
    participant: &grammers_client::tl::enums::ChatParticipant,
) -> bool {
    use grammers_client::tl;
    matches!(
        participant,
        tl::enums::ChatParticipant::Creator(_) | tl::enums::ChatParticipant::Admin(_)
    )
}

fn remote_participant(user: &grammers_client::tl::types::User) -> RemoteParticipant {
    RemoteParticipant {
        user_id: user.id,
        name: user_name(user),
        username: user.username.clone(),
        bot: user.bot,
        admin: false,
    }
}

/// Same mapping for an enum raw user, skipping empty accounts.
fn remote_participant_from_peer(
    user: &grammers_client::tl::enums::User,
) -> Option<RemoteParticipant> {
    use grammers_client::tl;
    match user {
        tl::enums::User::User(user) if !user.deleted => Some(remote_participant(user)),
        _ => None,
    }
}

fn raw_dialog_flags(dialog: &grammers_client::peer::Dialog) -> (u32, bool) {
    use grammers_client::tl;
    match &dialog.raw {
        // `unread_mark` is Telegram's "mark as unread" flag, distinct from the
        // unread message count. The local schema has only the counter, so the
        // mark is folded into it as a single unread message; opening the chat
        // clears both server-side.
        tl::enums::Dialog::Dialog(value) => (
            value
                .unread_count
                .max(if value.unread_mark { 1 } else { 0 })
                .max(0) as u32,
            value.pinned,
        ),
        tl::enums::Dialog::Folder(value) => (0, value.pinned),
        tl::enums::Dialog::Community(_) => (0, false),
    }
}

/// True when the dialog's notification settings silence it right now.
///
/// `mute_until` is unix seconds; zero means "not muted". Comparing against the
/// local clock is intentional: Telegram does not resend the dialog when a mute
/// expires.
fn raw_dialog_muted(dialog: &grammers_client::peer::Dialog, now_secs: i64) -> bool {
    use grammers_client::tl;
    let settings = match &dialog.raw {
        tl::enums::Dialog::Dialog(value) => &value.notify_settings,
        tl::enums::Dialog::Folder(_) | tl::enums::Dialog::Community(_) => return false,
    };
    match settings {
        tl::enums::PeerNotifySettings::Settings(settings) => settings
            .mute_until
            .is_some_and(|until| i64::from(until) > now_secs),
    }
}

/// Update list and sibling peer objects carried by a full `updates` container.
fn updates_payload(
    updates: &grammers_client::tl::enums::Updates,
) -> Option<(
    &[grammers_client::tl::enums::Update],
    &[grammers_client::tl::enums::User],
    &[grammers_client::tl::enums::Chat],
)> {
    use grammers_client::tl::enums::Updates;
    match updates {
        Updates::Updates(value) => Some((&value.updates, &value.users, &value.chats)),
        Updates::Combined(value) => Some((&value.updates, &value.users, &value.chats)),
        _ => None,
    }
}

/// Validates album inputs before any upload starts, so a rejected request
/// costs no bandwidth.
fn validate_album(paths: &[PathBuf]) -> Result<(), MtError> {
    if !(2..=10).contains(&paths.len()) {
        return Err(MtError::Config(
            "an album needs between 2 and 10 photos".into(),
        ));
    }
    Ok(())
}

/// Maps the message updates returned by `messages.sendMultiMedia`.
///
/// Private chats and small groups answer with `updateNewMessage`; channels and
/// megagroups use `updateNewChannelMessage`. Both carry the full message, so no
/// follow-up `getMessages` round trip is needed.
fn album_messages(
    updates: &grammers_client::tl::enums::Updates,
    chat_id: i64,
) -> Vec<RemoteMessage> {
    use grammers_client::tl;
    let Some((updates, users, chats)) = updates_payload(updates) else {
        return Vec::new();
    };
    updates
        .iter()
        .filter_map(|update| match update {
            tl::enums::Update::NewMessage(update) => Some(&update.message),
            tl::enums::Update::NewChannelMessage(update) => Some(&update.message),
            _ => None,
        })
        .filter(|message| match message {
            tl::enums::Message::Message(message) => raw_peer_id(&message.peer_id) == Some(chat_id),
            _ => false,
        })
        .filter_map(|message| {
            raw_remote_message_with_peers(message, chat_id, users, chats, |_| None)
        })
        .collect()
}

/// Telegram id of the small group referenced by a creation update.
fn created_group_id(update: &grammers_client::tl::enums::Update) -> Option<i64> {
    use grammers_client::tl::enums::{Message, Peer, Update};
    match update {
        Update::ChatParticipants(participants) => Some(participants.participants.chat_id()),
        Update::NewMessage(message) => {
            let Message::Message(message) = &message.message else {
                return None;
            };
            match &message.peer_id {
                Peer::Chat(peer) => Some(peer.chat_id),
                _ => None,
            }
        }
        _ => None,
    }
}

/// Extracts the new small group from the updates returned by
/// `messages.createChat`.
///
/// Modern layers do not send `updateNewChat`, so the chat object in
/// `updates.chats` is authoritative. Some server responses only carry the
/// service message or participant update; those still yield the id, which is
/// enough for a small group (it needs no access hash).
fn locate_created_group(
    updates: &grammers_client::tl::enums::Updates,
    expected_title: &str,
) -> Option<(i64, Option<grammers_client::tl::types::Chat>)> {
    use grammers_client::tl::enums::Updates;

    if let Some((list, _users, chats)) = updates_payload(updates) {
        let mut fallback = None;
        let mut fallback_count = 0;
        for chat in chats {
            let grammers_client::tl::enums::Chat::Chat(chat) = chat else {
                continue;
            };
            if chat.title == expected_title {
                return Some((chat.id, Some(chat.clone())));
            }
            fallback_count += 1;
            fallback.get_or_insert(chat);
        }
        if fallback_count == 1 {
            if let Some(chat) = fallback {
                return Some((chat.id, Some(chat.clone())));
            }
        }
        if let Some(chat_id) = list.iter().find_map(created_group_id) {
            return Some((chat_id, None));
        }
    }
    if let Updates::UpdateShort(short) = updates {
        if let Some(chat_id) = created_group_id(&short.update) {
            return Some((chat_id, None));
        }
    }
    None
}

/// Extracts the new broadcast channel from the updates returned by
/// `channels.createChannel`.
fn locate_created_channel(
    updates: &grammers_client::tl::enums::Updates,
    expected_title: &str,
) -> Option<grammers_client::tl::types::Channel> {
    use grammers_client::tl::enums::Chat;

    let (_updates, _users, chats) = updates_payload(updates)?;
    let mut fallback = None;
    let mut fallback_count = 0;
    for chat in chats {
        let Chat::Channel(channel) = chat else {
            continue;
        };
        if channel.title == expected_title {
            return Some(channel.clone());
        }
        fallback_count += 1;
        fallback.get_or_insert(channel);
    }
    if fallback_count == 1 {
        return fallback.cloned();
    }
    None
}

/// Stores the names a freshly mapped update already resolved, so a later
/// response that omits the peer table can reuse them.
fn remember_remote_names(names: &Mutex<BTreeMap<i64, String>>, update: &RemoteUpdate) {
    let message = match update {
        RemoteUpdate::NewMessage(message) | RemoteUpdate::MessageEdited(message) => message,
        _ => return,
    };
    let mut names = names
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    if let (Some(id), Some(name)) = (
        message.forward_from_id,
        message.forward_from_name.as_deref(),
    ) {
        if let Some(name) = forward_name(Some(name)) {
            names.insert(id, name);
        }
    }
    if let (Some(id), Some(name)) = (message.sender_id, message.sender_name.as_deref()) {
        if let Some(name) = forward_name(Some(name)) {
            names.insert(id, name);
        }
    }
}

fn remote_update(
    update: &grammers_client::update::Update,
    peers: &grammers_client::peer::PeerMap,
    cached_name: impl Fn(i64) -> Option<String>,
) -> Option<RemoteUpdate> {
    use grammers_client::update::Update;
    match update {
        Update::NewMessage(message) => {
            remote_message_from_update(message, peers, &cached_name).map(RemoteUpdate::NewMessage)
        }
        Update::MessageEdited(message) => remote_message_from_update(message, peers, &cached_name)
            .map(RemoteUpdate::MessageEdited),
        Update::MessageDeleted(deletion) => {
            let chat_id = deletion
                .channel_id()
                .and_then(PeerId::channel)
                .and_then(PeerId::bot_api_dialog_id);
            Some(RemoteUpdate::MessageDeleted {
                chat_id,
                ids: deletion
                    .messages()
                    .iter()
                    .map(|id| i64::from(*id))
                    .collect(),
            })
        }
        _ => match update {
            Update::Raw(raw) => raw_update(&raw.raw),
            _ => None,
        },
    }
}

fn raw_update(update: &grammers_client::tl::enums::Update) -> Option<RemoteUpdate> {
    use grammers_client::tl;
    match update {
        tl::enums::Update::UserTyping(typing) => Some(RemoteUpdate::Typing {
            chat_id: typing.user_id,
            user_id: Some(typing.user_id),
            kind: typing_kind(&typing.action),
        }),
        // Group updates carry the bare chat id; basic groups map to `-id`.
        tl::enums::Update::ChatUserTyping(typing) => Some(RemoteUpdate::Typing {
            chat_id: -typing.chat_id,
            user_id: raw_peer_id(&typing.from_id),
            kind: typing_kind(&typing.action),
        }),
        tl::enums::Update::ReadHistoryInbox(read) => {
            raw_peer_id(&read.peer).map(|chat_id| RemoteUpdate::ReadHistory {
                chat_id,
                max_id: i64::from(read.max_id),
                outgoing: false,
                unread_count: Some(read.still_unread_count.max(0) as u32),
                unread_mark: None,
            })
        }
        tl::enums::Update::ReadHistoryOutbox(read) => {
            raw_peer_id(&read.peer).map(|chat_id| RemoteUpdate::ReadHistory {
                chat_id,
                max_id: i64::from(read.max_id),
                outgoing: true,
                unread_count: None,
                unread_mark: None,
            })
        }
        tl::enums::Update::ReadChannelInbox(read) => Some(RemoteUpdate::ReadHistory {
            chat_id: -(1_000_000_000_000 + read.channel_id),
            max_id: i64::from(read.max_id),
            outgoing: false,
            unread_count: Some(read.still_unread_count.max(0) as u32),
            unread_mark: None,
        }),
        tl::enums::Update::ReadChannelOutbox(read) => Some(RemoteUpdate::ReadHistory {
            chat_id: -(1_000_000_000_000 + read.channel_id),
            max_id: i64::from(read.max_id),
            outgoing: true,
            unread_count: None,
            unread_mark: None,
        }),
        tl::enums::Update::DialogUnreadMark(mark) => {
            let peer = match &mark.peer {
                tl::enums::DialogPeer::Peer(dialog) => &dialog.peer,
                _ => return None,
            };
            raw_peer_id(peer).map(|chat_id| RemoteUpdate::ReadHistory {
                chat_id,
                max_id: 0,
                outgoing: false,
                unread_count: None,
                unread_mark: Some(mark.unread),
            })
        }
        _ => None,
    }
}

fn typing_kind(action: &grammers_client::tl::enums::SendMessageAction) -> TypingKind {
    use grammers_client::tl;
    match action {
        tl::enums::SendMessageAction::SendMessageTypingAction => TypingKind::Typing,
        tl::enums::SendMessageAction::SendMessageRecordAudioAction
        | tl::enums::SendMessageAction::SendMessageRecordVideoAction
        | tl::enums::SendMessageAction::SendMessageRecordRoundAction => TypingKind::Recording,
        tl::enums::SendMessageAction::SendMessageUploadAudioAction(_)
        | tl::enums::SendMessageAction::SendMessageUploadDocumentAction(_)
        | tl::enums::SendMessageAction::SendMessageUploadPhotoAction(_)
        | tl::enums::SendMessageAction::SendMessageUploadRoundAction(_)
        | tl::enums::SendMessageAction::SendMessageUploadVideoAction(_) => TypingKind::Uploading,
        tl::enums::SendMessageAction::SendMessageChooseStickerAction => TypingKind::Choosing,
        _ => TypingKind::Other,
    }
}

/// Normalises a contact phone number to `+<digits>` or `<digits>`.
///
/// Spaces, hyphens and parentheses are formatting, not data, so they are
/// dropped. An optional leading `+` is kept, every remaining character must be
/// an ASCII digit and the number must hold 3..20 digits.
fn normalize_contact_phone(phone: &str) -> Result<String, MtError> {
    let compact: String = phone
        .chars()
        .filter(|ch| !ch.is_whitespace() && !matches!(ch, '-' | '(' | ')'))
        .collect();
    if compact.is_empty() {
        return Err(MtError::Config("contact phone is empty".into()));
    }
    let plus = compact.starts_with('+');
    let digits = compact.strip_prefix('+').unwrap_or(compact.as_str());
    if digits.is_empty() || !digits.bytes().all(|byte| byte.is_ascii_digit()) {
        return Err(MtError::Config(
            "contact phone must contain only digits and an optional leading +".into(),
        ));
    }
    if !(3..=20).contains(&digits.len()) {
        return Err(MtError::Config(
            "contact phone must have 3 to 20 digits".into(),
        ));
    }
    Ok(if plus {
        format!("+{digits}")
    } else {
        digits.to_string()
    })
}

/// Trims both name parts and enforces Telegram's 64-character limit.
///
/// A card needs at least one name part; a number alone cannot label the bubble
/// the app renders.
fn contact_names(first_name: &str, last_name: &str) -> Result<(String, String), MtError> {
    let first = first_name.trim();
    let last = last_name.trim();
    if first.is_empty() && last.is_empty() {
        return Err(MtError::Config("contact needs a name".into()));
    }
    if first.chars().count() > 64 || last.chars().count() > 64 {
        return Err(MtError::Config(
            "contact name is longer than 64 characters".into(),
        ));
    }
    Ok((first.to_string(), last.to_string()))
}

/// Builds the TL media for [`TelegramSession::send_contact`]. Kept separate so
/// the validation rules and the wire payload are testable without a session.
fn input_contact_media(
    phone: &str,
    first_name: &str,
    last_name: &str,
) -> Result<grammers_client::tl::enums::InputMedia, MtError> {
    use grammers_client::tl;
    let phone_number = normalize_contact_phone(phone)?;
    let (first_name, last_name) = contact_names(first_name, last_name)?;
    Ok(tl::enums::InputMedia::Contact(
        tl::types::InputMediaContact {
            phone_number,
            first_name,
            last_name,
            vcard: String::new(),
        },
    ))
}

/// Builds the TL media for [`TelegramSession::send_poll`]. Kept separate so the
/// validation rules are testable without a network session.
fn input_poll_media(
    question: &str,
    options: &[String],
    multiple: bool,
    quiz: bool,
    correct: Option<i64>,
) -> Result<grammers_client::tl::enums::InputMedia, MtError> {
    use grammers_client::tl;
    let question = question.trim();
    if question.is_empty() {
        return Err(MtError::Config("poll question is empty".into()));
    }
    if question.chars().count() > 300 {
        return Err(MtError::Config("poll question is too long".into()));
    }
    if !(2..=10).contains(&options.len()) {
        return Err(MtError::Config(
            "a poll needs between 2 and 10 options".into(),
        ));
    }
    if quiz && multiple {
        return Err(MtError::Config(
            "a quiz cannot allow multiple answers".into(),
        ));
    }
    let answers: Vec<tl::enums::PollAnswer> = options
        .iter()
        .enumerate()
        .map(|(index, option)| {
            let option = option.trim();
            if option.is_empty() {
                return Err(MtError::Config("poll option is empty".into()));
            }
            if option.chars().count() > 300 {
                return Err(MtError::Config("poll option is too long".into()));
            }
            Ok(tl::enums::PollAnswer::Answer(tl::types::PollAnswer {
                text: tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
                    text: option.to_string(),
                    entities: Vec::new(),
                }),
                // Telegram addresses answers by their decimal index as bytes.
                option: index.to_string().into_bytes(),
                media: None,
                added_by: None,
                date: None,
            }))
        })
        .collect::<Result<_, MtError>>()?;
    let correct_answers = match correct {
        Some(index) => {
            if index < 0 || index as usize >= options.len() {
                return Err(MtError::Config(
                    "the correct answer index is out of range".into(),
                ));
            }
            quiz.then(|| vec![index as i32])
        }
        None => None,
    };
    let poll = tl::types::Poll {
        id: 0,
        closed: false,
        public_voters: false,
        multiple_choice: multiple,
        quiz,
        open_answers: false,
        revoting_disabled: false,
        shuffle_answers: false,
        hide_results_until_close: false,
        creator: false,
        subscribers_only: false,
        question: tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
            text: question.to_string(),
            entities: Vec::new(),
        }),
        answers,
        close_period: None,
        close_date: None,
        countries_iso2: None,
        hash: 0,
    };
    Ok(tl::enums::InputMedia::Poll(Box::new(
        tl::types::InputMediaPoll {
            poll: tl::enums::Poll::Poll(poll),
            correct_answers,
            attached_media: None,
            solution: None,
            solution_entities: None,
            solution_media: None,
        },
    )))
}

/// Poll metadata for any grammers media value. Polls have no downloadable
/// media, so they are mapped separately from [`media_metadata`].
fn media_poll(media: &Media) -> Option<RemotePoll> {
    match media {
        Media::Poll(poll) => Some(poll_metadata(poll)),
        _ => None,
    }
}

fn poll_metadata(poll: &grammers_client::media::Poll) -> RemotePoll {
    use grammers_client::tl;
    let mut summaries: std::collections::HashMap<&[u8], &tl::types::PollAnswerVoters> =
        std::collections::HashMap::new();
    if let Some(results) = poll.raw_results.results.as_deref() {
        for result in results {
            let tl::enums::PollAnswerVoters::Voters(voters) = result;
            summaries.insert(voters.option.as_slice(), voters);
        }
    }
    let mut chosen = None;
    let mut options = Vec::with_capacity(poll.raw.answers.len());
    for (index, answer) in poll.raw.answers.iter().enumerate() {
        let (text, option) = match answer {
            tl::enums::PollAnswer::Answer(answer) => (&answer.text, Some(answer.option.as_slice())),
            tl::enums::PollAnswer::InputPollAnswer(answer) => (&answer.text, None),
        };
        let summary = option.and_then(|option| summaries.get(option).copied());
        if summary.is_some_and(|voters| voters.chosen) {
            chosen = Some(index as i64);
        }
        options.push(RemotePollOption {
            text: poll_text(text),
            voters: i64::from(summary.and_then(|voters| voters.voters).unwrap_or(0)),
        });
    }
    RemotePoll {
        id: poll.raw.id,
        question: poll_text(&poll.raw.question),
        options,
        total_voters: i64::from(poll.raw_results.total_voters.unwrap_or(0)),
        chosen,
        closed: poll.raw.closed,
        quiz: poll.raw.quiz,
    }
}

fn poll_text(text: &grammers_client::tl::enums::TextWithEntities) -> String {
    let grammers_client::tl::enums::TextWithEntities::Entities(inner) = text;
    inner.text.clone()
}

/// Metadata for any grammers media value (messages and stories share it).
fn media_metadata(media: &Media) -> Option<MediaRef> {
    match media {
        Media::Photo(photo) => {
            let (width, height) = photo_dimensions(photo).unwrap_or((None, None));
            Some(MediaRef {
                id: photo.id().to_string(),
                kind: MediaKind::Photo,
                size_bytes: photo.size().unwrap_or(0) as u64,
                mime_type: "image/jpeg".into(),
                width,
                height,
                duration_secs: None,
                file_name: None,
                spoiler: false,
                waveform: None,
            })
        }
        Media::Document(document) => {
            let mime = document.mime_type().unwrap_or_default().to_string();
            let rounds = document_video_is_round(document);
            let kind = if rounds {
                MediaKind::VideoNote
            } else if document_is_voice(document) {
                MediaKind::Voice
            } else if document_is_animated(document) {
                MediaKind::Animation
            } else if mime.starts_with("video/") {
                MediaKind::Video
            } else if mime.starts_with("audio/") {
                MediaKind::Audio
            } else {
                MediaKind::Document
            };
            let (width, height) = document
                .resolution()
                .map(|(w, h)| (u32::try_from(w).ok(), u32::try_from(h).ok()))
                .unwrap_or((None, None));
            Some(MediaRef {
                id: document.id().to_string(),
                kind,
                size_bytes: document.size().unwrap_or(0) as u64,
                mime_type: mime,
                width,
                height,
                duration_secs: document.duration().map(|seconds| seconds.max(0.0) as u32),
                file_name: document.name().map(str::to_string),
                spoiler: false,
                waveform: document_waveform(document),
            })
        }
        Media::Sticker(sticker) => {
            let (width, height) = sticker
                .document
                .resolution()
                .map(|(w, h)| (u32::try_from(w).ok(), u32::try_from(h).ok()))
                .unwrap_or((None, None));
            Some(MediaRef {
                id: sticker.document.id().to_string(),
                kind: MediaKind::Sticker,
                size_bytes: sticker.document.size().unwrap_or(0) as u64,
                mime_type: sticker
                    .document
                    .mime_type()
                    .unwrap_or("application/x-tgsticker")
                    .to_string(),
                width,
                height,
                duration_secs: None,
                file_name: None,
                spoiler: false,
                waveform: None,
            })
        }
        _ => None,
    }
}

/// Link preview carried by `messageMediaWebPage`.
///
/// Only a populated `webPage` yields a preview: `webPageEmpty` means the server
/// stripped it, `webPagePending` will arrive later and `webPageNotModified`
/// carries no new data. Photos/videos/documents produce media instead, so a
/// message with real media never reaches this branch.
fn web_page_metadata(media: &Media) -> Option<RemoteWebPage> {
    let Media::WebPage(page) = media else {
        return None;
    };
    let tl::enums::WebPage::Page(page) = &page.raw.webpage else {
        return None;
    };
    Some(RemoteWebPage {
        title: non_empty_text(page.title.as_deref()),
        description: non_empty_text(page.description.as_deref()),
        url: non_empty_text(Some(page.url.as_str())),
        site_name: non_empty_text(page.site_name.as_deref()),
        kind: non_empty_text(page.r#type.as_deref()),
        has_large_media: page.has_large_media,
    })
}

/// Phone card carried by `messageMediaContact`.
///
/// The vCard body is ignored: the bubble only draws the name and the number.
/// A card without any of the three visible fields is dropped so the bubble
/// never renders an empty shell.
fn contact_metadata(media: &Media) -> Option<RemoteContactCard> {
    let Media::Contact(contact) = media else {
        return None;
    };
    let phone = contact.phone_number().trim();
    let first_name = contact.first_name().trim();
    let last_name = contact.last_name().trim();
    if phone.is_empty() && first_name.is_empty() && last_name.is_empty() {
        return None;
    }
    Some(RemoteContactCard {
        phone: phone.to_string(),
        first_name: first_name.to_string(),
        last_name: last_name.to_string(),
        user_id: contact.raw.user_id,
    })
}

/// Dice throw carried by `messageMediaDice`.
///
/// The emoticon is the die itself (`🎲`, `🎯`, `🏀`, …); the value is the rolled
/// face. Both are stored so the bubble can render the result without animation.
fn dice_metadata(media: &Media) -> Option<RemoteDiceRoll> {
    let Media::Dice(dice) = media else {
        return None;
    };
    let emoticon = dice.emoji().trim();
    if emoticon.is_empty() {
        return None;
    }
    Some(RemoteDiceRoll {
        emoticon: emoticon.to_string(),
        value: dice.value(),
    })
}

/// Static location carried by `messageMediaGeo` or `messageMediaVenue`.
///
/// Live locations (`messageMediaGeoLive`) keep moving, so a cached static card
/// would be wrong; they are intentionally not mapped here. A pin without
/// coordinates has nothing to show and yields `None`.
fn geo_metadata(media: &Media) -> Option<RemoteGeoPlace> {
    let (geo, title, address) = match media {
        Media::Geo(geo) => (geo, None, None),
        Media::Venue(venue) => (
            venue.geo.as_ref()?,
            non_empty_text(Some(venue.title())),
            non_empty_text(Some(venue.address())),
        ),
        _ => return None,
    };
    Some(RemoteGeoPlace {
        lat: geo.raw.lat,
        long: geo.raw.long,
        title,
        address,
    })
}

/// Telegram's maximum message length, counted in Unicode code points. Story
/// replies are ordinary messages, so the same limit applies.
pub const STORY_REPLY_MAX_CHARS: usize = 4096;

/// Normalises a story reply body: surrounding whitespace is dropped, an empty
/// result is rejected and the rest is capped at [`STORY_REPLY_MAX_CHARS`]
/// without splitting a character.
pub fn story_reply_text(text: &str) -> Result<String, MtError> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return Err(MtError::Config("message text is empty".into()));
    }
    Ok(trimmed.chars().take(STORY_REPLY_MAX_CHARS).collect())
}

/// Largest photo or video `stories.sendStory` accepts for one story.
pub const STORY_MAX_FILE_BYTES: u64 = 20 * 1024 * 1024;

/// Story captions are limited to 200 Unicode code points.
pub const STORY_CAPTION_MAX_CHARS: usize = 200;

/// Media a new story carries. The wire values are `photo` and `video`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StoryKind {
    Photo,
    Video,
}

impl StoryKind {
    /// Parses the value the FFI receives from the UI.
    pub fn parse(value: &str) -> Result<Self, MtError> {
        match value.trim().to_ascii_lowercase().as_str() {
            "photo" => Ok(Self::Photo),
            "video" => Ok(Self::Video),
            other => Err(MtError::Config(format!(
                "unsupported story media kind: {other}"
            ))),
        }
    }

    fn is_video(self) -> bool {
        self == Self::Video
    }
}

/// Audience of a new story. Telegram expresses this through
/// `InputPrivacyRule` values instead of a dedicated stories setting.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StoryPrivacy {
    Everyone,
    Contacts,
}

impl StoryPrivacy {
    /// Parses the value the FFI receives from the UI.
    pub fn parse(value: &str) -> Result<Self, MtError> {
        match value.trim().to_ascii_lowercase().as_str() {
            "everyone" => Ok(Self::Everyone),
            "contacts" => Ok(Self::Contacts),
            other => Err(MtError::Config(format!(
                "unsupported story privacy: {other}"
            ))),
        }
    }

    fn rules(self) -> Vec<tl::enums::InputPrivacyRule> {
        match self {
            Self::Everyone => vec![tl::enums::InputPrivacyRule::InputPrivacyValueAllowAll],
            Self::Contacts => vec![tl::enums::InputPrivacyRule::InputPrivacyValueAllowContacts],
        }
    }
}

/// Trims a caption and enforces [`STORY_CAPTION_MAX_CHARS`]. `None` means the
/// story is published without the optional caption field.
pub fn story_caption(caption: &str) -> Result<Option<String>, MtError> {
    let trimmed = caption.trim();
    if trimmed.is_empty() {
        return Ok(None);
    }
    if trimmed.chars().count() > STORY_CAPTION_MAX_CHARS {
        return Err(MtError::Config(format!(
            "story caption is limited to {STORY_CAPTION_MAX_CHARS} characters"
        )));
    }
    Ok(Some(trimmed.to_string()))
}

/// Validates a story file before any bytes are uploaded, so a rejected request
/// costs no bandwidth. Returns the file size on success.
pub fn story_file_size(path: &std::path::Path) -> Result<u64, MtError> {
    if !path.is_file() {
        return Err(MtError::Config(format!(
            "file does not exist: {}",
            path.display()
        )));
    }
    let size = file_size(path)?;
    if size == 0 {
        return Err(MtError::Config("story file is empty".into()));
    }
    if size > STORY_MAX_FILE_BYTES {
        return Err(MtError::Config(format!(
            "story file is larger than {} MB",
            STORY_MAX_FILE_BYTES / (1024 * 1024)
        )));
    }
    Ok(size)
}

/// Mime type sent with an uploaded story document. Telegram mainly uses it to
/// decide how to render the media; the extension is the only hint available
/// because the FFI passes a file path.
fn story_mime(path: &std::path::Path, kind: StoryKind) -> &'static str {
    let extension = path
        .extension()
        .and_then(|value| value.to_str())
        .unwrap_or_default()
        .to_ascii_lowercase();
    match (kind, extension.as_str()) {
        (StoryKind::Photo, "png") => "image/png",
        (StoryKind::Photo, "webp") => "image/webp",
        (StoryKind::Photo, "heic" | "heif") => "image/heic",
        (StoryKind::Photo, _) => "image/jpeg",
        (StoryKind::Video, "mov") => "video/quicktime",
        (StoryKind::Video, "webm") => "video/webm",
        (StoryKind::Video, "mkv") => "video/x-matroska",
        (StoryKind::Video, _) => "video/mp4",
    }
}

/// Largest image Telegram accepts for a profile or chat photo.
pub const AVATAR_MAX_FILE_BYTES: u64 = 10 * 1024 * 1024;

/// Mime type of an avatar, decided by the file extension. Telegram renders
/// JPEG, PNG and WebP profile pictures, so every other container is rejected
/// before any bytes are uploaded.
pub fn avatar_mime(path: &std::path::Path) -> Result<&'static str, MtError> {
    let extension = path
        .extension()
        .and_then(|value| value.to_str())
        .unwrap_or_default()
        .to_ascii_lowercase();
    match extension.as_str() {
        "jpg" | "jpeg" => Ok("image/jpeg"),
        "png" => Ok("image/png"),
        "webp" => Ok("image/webp"),
        other => Err(MtError::Config(format!(
            "unsupported avatar image type: {other}"
        ))),
    }
}

/// Validates an avatar file before upload: the file exists, is not empty,
/// fits [`AVATAR_MAX_FILE_BYTES`] and has a supported image extension.
pub fn validate_avatar_file(path: &std::path::Path) -> Result<(), MtError> {
    if !path.is_file() {
        return Err(MtError::Config(format!(
            "file does not exist: {}",
            path.display()
        )));
    }
    avatar_mime(path)?;
    let size = file_size(path)?;
    if size == 0 {
        return Err(MtError::Config("avatar file is empty".into()));
    }
    if size > AVATAR_MAX_FILE_BYTES {
        return Err(MtError::Config(format!(
            "avatar file is larger than {} MB",
            AVATAR_MAX_FILE_BYTES / (1024 * 1024)
        )));
    }
    Ok(())
}

/// Pulls the id of a freshly published story out of the `Updates` envelope.
/// Telegram answers `stories.sendStory` with `updateStoryID`, either embedded
/// in a full update list or in an `updateShort` wrapper.
fn story_id_from_updates(updates: &tl::enums::Updates) -> Option<i64> {
    let list: &[tl::enums::Update] = match updates {
        tl::enums::Updates::Updates(value) => &value.updates,
        tl::enums::Updates::Combined(value) => &value.updates,
        tl::enums::Updates::UpdateShort(value) => std::slice::from_ref(&value.update),
        _ => return None,
    };
    list.iter().find_map(|update| match update {
        tl::enums::Update::StoryId(update) => Some(i64::from(update.id)),
        _ => None,
    })
}

/// Trims a server string and treats an empty value as absent so storage and the
/// UI never receive whitespace-only fields.
fn non_empty_text(value: Option<&str>) -> Option<String> {
    value
        .map(str::trim)
        .filter(|value| !value.is_empty())
        .map(str::to_string)
}

/// Width of a thumbnail in pixels, when known.
fn thumb_width(thumb: &grammers_client::media::PhotoSize) -> Option<u32> {
    use grammers_client::media::PhotoSize;
    match thumb {
        PhotoSize::Size(size) => u32::try_from(size.width).ok(),
        PhotoSize::Cached(size) => u32::try_from(size.width).ok(),
        PhotoSize::Progressive(size) => u32::try_from(size.width).ok(),
        PhotoSize::Stripped(_) | PhotoSize::Path(_) | PhotoSize::Empty(_) => None,
    }
}

/// Pixel area of a thumbnail, `0` when no dimensions are known.
fn thumb_area(thumb: &grammers_client::media::PhotoSize) -> u64 {
    use grammers_client::media::PhotoSize;
    let (width, height) = match thumb {
        PhotoSize::Size(size) => (size.width, size.height),
        PhotoSize::Cached(size) => (size.width, size.height),
        PhotoSize::Progressive(size) => (size.width, size.height),
        PhotoSize::Stripped(_) | PhotoSize::Path(_) | PhotoSize::Empty(_) => return 0,
    };
    (width.max(0) as u64) * (height.max(0) as u64)
}

/// Largest downloadable thumbnail, ignoring empty and stripped variants.
///
/// Animated custom emoji (`tgs`/`webm`) are not renderable by an image loader,
/// so a static JPEG thumbnail is preferred whenever Telegram ships one.
fn pick_custom_emoji_thumb(
    thumbs: &[grammers_client::media::PhotoSize],
) -> Option<grammers_client::media::PhotoSize> {
    thumbs
        .iter()
        .filter(|thumb| thumb.size() > 0 && thumb_area(thumb) > 0)
        .max_by_key(|thumb| thumb_area(thumb))
        .cloned()
}

/// `true` when the cache file exists and has bytes.
fn custom_emoji_file_ready(file: &CustomEmojiFile) -> bool {
    std::path::Path::new(&file.path)
        .metadata()
        .map(|metadata| metadata.len() > 0)
        .unwrap_or(false)
}

/// Extensions understood by the custom emoji cache, in lookup order.
///
/// Full animated files come first: an old JPEG thumbnail must not hide a
/// downloaded `.tgs`/`.webm` that the UI can actually animate. `jpg` is the
/// fallback, and a cached JPEG is considered ambiguous until the document
/// metadata confirms that no animated full file exists.
const CUSTOM_EMOJI_EXTENSIONS: [&str; 7] = ["tgs", "webm", "webp", "png", "gif", "jpg", "bin"];

/// Custom emoji thumbnails are always saved as JPEG.
const CUSTOM_EMOJI_THUMB_MIME: &str = "image/jpeg";

/// `true` when a cached file is a full representation rather than the old JPEG
/// thumbnail. The thumbnail is still a valid fallback, it just cannot tell us
/// whether the document has a `.tgs`/`.webm` variant.
fn cached_custom_emoji_is_final(file: &CustomEmojiFile) -> bool {
    let extension = std::path::Path::new(&file.path)
        .extension()
        .and_then(|value| value.to_str())
        .unwrap_or_default();
    matches!(extension, "tgs" | "webm" | "webp" | "png" | "gif")
}

/// `true` when an animated full file still lacks the JPEG fallback thumbnail.
fn cached_custom_emoji_needs_thumb(file: &CustomEmojiFile, directory: &std::path::Path) -> bool {
    let extension = std::path::Path::new(&file.path)
        .extension()
        .and_then(|value| value.to_str())
        .unwrap_or_default();
    if !matches!(extension, "tgs" | "webm") {
        return false;
    }
    let thumb = directory.join(format!("{}.jpg", file.document_id));
    !thumb
        .metadata()
        .map(|metadata| metadata.len() > 0)
        .unwrap_or(false)
}

/// File extension for a custom emoji MIME type.
///
/// Telegram serves premium emoji as Lottie (`tgs`), WebM, WebP, PNG or GIF;
/// anything unexpected falls back to `bin` so the file is still cached.
fn custom_emoji_extension(mime_type: &str) -> &'static str {
    match mime_type {
        "image/jpeg" => "jpg",
        "application/x-tgsticker" => "tgs",
        "video/webm" => "webm",
        "image/webp" => "webp",
        "image/png" => "png",
        "image/gif" => "gif",
        _ => "bin",
    }
}

/// MIME type for a file found in the custom emoji cache.
///
/// Used only when the request is answered from disk without a network call;
/// freshly downloaded files keep the exact type Telegram returned.
fn custom_emoji_mime_type(extension: &str) -> &'static str {
    match extension {
        "jpg" => "image/jpeg",
        "tgs" => "application/x-tgsticker",
        "webm" => "video/webm",
        "webp" => "image/webp",
        "png" => "image/png",
        "gif" => "image/gif",
        _ => "application/octet-stream",
    }
}

/// Keeps the first occurrence of every positive id and clamps the batch.
fn sanitize_custom_emoji_ids(ids: &[i64]) -> Vec<i64> {
    let mut seen = BTreeSet::new();
    ids.iter()
        .copied()
        .filter(|id| *id > 0 && seen.insert(*id))
        .take(CUSTOM_EMOJI_LIMIT)
        .collect()
}

/// Describes the cache file of one custom emoji inside `directory`.
fn custom_emoji_file(
    document_id: i64,
    mime_type: &str,
    directory: &std::path::Path,
) -> CustomEmojiFile {
    let path = directory.join(format!(
        "{document_id}.{}",
        custom_emoji_extension(mime_type)
    ));
    CustomEmojiFile {
        document_id,
        path: path.to_string_lossy().into_owned(),
        mime_type: mime_type.to_string(),
    }
}

/// Wraps one raw document so grammers can download or preview it.
fn document_media(
    document: grammers_client::tl::types::Document,
) -> grammers_client::media::Document {
    use grammers_client::tl;
    grammers_client::media::Document {
        raw: tl::types::MessageMediaDocument {
            nopremium: false,
            spoiler: false,
            video: false,
            round: false,
            voice: false,
            document: Some(tl::enums::Document::Document(document)),
            alt_documents: None,
            video_cover: None,
            video_timestamp: None,
            ttl_seconds: None,
        },
    }
}

/// Extension the full sticker document should be stored under.
fn sticker_file_extension(mime_type: &str) -> &'static str {
    match mime_type {
        "application/x-tgsticker" => "tgs",
        "video/webm" => "webm",
        "image/webp" => "webp",
        "image/png" => "png",
        _ => "bin",
    }
}

/// Rejects a destination whose extension disagrees with the document MIME.
fn validate_sticker_file_destination(
    mime_type: &str,
    destination: &std::path::Path,
) -> Result<(), MtError> {
    let Some(actual) = destination
        .extension()
        .and_then(|value| value.to_str())
        .filter(|value| !value.is_empty())
    else {
        return Ok(());
    };
    let expected = sticker_file_extension(mime_type);
    if actual.eq_ignore_ascii_case(expected) {
        Ok(())
    } else {
        Err(MtError::Config(format!(
            "sticker file extension must be .{expected}"
        )))
    }
}

/// Builds the `InputDocumentFileLocation` used by `upload.getFile`.
fn sticker_file_location(
    input: &grammers_client::tl::enums::InputDocument,
) -> Result<grammers_client::tl::enums::InputFileLocation, MtError> {
    use grammers_client::tl;
    let tl::enums::InputDocument::Document(document) = input else {
        return Err(MtError::Config("sticker document is empty".into()));
    };
    Ok(tl::enums::InputFileLocation::InputDocumentFileLocation(
        tl::types::InputDocumentFileLocation {
            id: document.id,
            access_hash: document.access_hash,
            file_reference: document.file_reference.clone(),
            thumb_size: String::new(),
        },
    ))
}

/// File already downloaded for `document_id`, when it is non-empty.
fn cached_custom_emoji(document_id: i64, directory: &std::path::Path) -> Option<CustomEmojiFile> {
    CUSTOM_EMOJI_EXTENSIONS.iter().find_map(|extension| {
        let path = directory.join(format!("{document_id}.{extension}"));
        path.metadata()
            .map(|metadata| metadata.len() > 0)
            .unwrap_or(false)
            .then(|| CustomEmojiFile {
                document_id,
                path: path.to_string_lossy().into_owned(),
                mime_type: custom_emoji_mime_type(extension).to_string(),
            })
    })
}

/// One page of `users.getSavedMusic` after mapping, with the raw documents
/// kept so they can be downloaded later.
struct SavedMusicPage {
    count: i32,
    tracks: Vec<RemoteMusicTrack>,
    documents: Vec<grammers_client::tl::types::Document>,
}

/// Splits a `users.SavedMusic` answer into the display list and the raw
/// documents. `savedMusicNotModified` carries only a count, so it yields an
/// empty page: with `hash = 0` the caller never has a previous page to reuse.
fn saved_music_page(response: grammers_client::tl::enums::users::SavedMusic) -> SavedMusicPage {
    use grammers_client::tl;

    match response {
        tl::enums::users::SavedMusic::Music(music) => {
            let mut tracks = Vec::with_capacity(music.documents.len());
            let mut documents = Vec::with_capacity(music.documents.len());
            for document in music.documents {
                let tl::enums::Document::Document(document) = document else {
                    continue;
                };
                // Documents without an audio attribute are not playable music
                // (covers, PDFs); dropping them keeps the UI honest.
                let Some(track) = saved_music_track(&document) else {
                    continue;
                };
                tracks.push(track);
                documents.push(document);
            }
            SavedMusicPage {
                count: music.count,
                tracks,
                documents,
            }
        }
        tl::enums::users::SavedMusic::NotModified(not_modified) => SavedMusicPage {
            count: not_modified.count,
            tracks: Vec::new(),
            documents: Vec::new(),
        },
    }
}

/// Maps one document to a track using its `documentAttributeAudio`. Returns
/// `None` for documents without that attribute.
fn saved_music_track(document: &grammers_client::tl::types::Document) -> Option<RemoteMusicTrack> {
    use grammers_client::tl;

    let audio = document
        .attributes
        .iter()
        .find_map(|attribute| match attribute {
            tl::enums::DocumentAttribute::Audio(audio) => Some(audio),
            _ => None,
        })?;
    Some(RemoteMusicTrack {
        document_id: document.id,
        access_hash: document.access_hash,
        file_reference: document.file_reference.clone(),
        title: audio.title.clone().unwrap_or_default(),
        performer: audio.performer.clone().unwrap_or_default(),
        duration_secs: audio.duration.max(0),
        mime_type: document.mime_type.clone(),
        size: document.size,
    })
}

/// Builds the `InputDocument` needed by `account.saveMusic` and
/// `users.getSavedMusicByID` from a loaded document.
fn saved_music_input_document(
    document: &grammers_client::tl::types::Document,
) -> grammers_client::tl::enums::InputDocument {
    use grammers_client::tl;

    tl::enums::InputDocument::Document(tl::types::InputDocument {
        id: document.id,
        access_hash: document.access_hash,
        file_reference: document.file_reference.clone(),
    })
}

/// `true` when the server rejected a stale media reference and a refresh plus
/// one retry is the correct reaction.
fn is_file_reference_error(error: &MtError) -> bool {
    matches!(
        error,
        MtError::Network(message)
            if message.contains("FILE_REFERENCE_EXPIRED")
                || message.contains("FILE_REFERENCE_INVALID")
    )
}

/// Runs `action`, retrying exactly once when Telegram rejected a stale file
/// reference. Fetching the source message again is the refresh step.
fn retry_file_reference<T>(mut action: impl FnMut() -> Result<T, MtError>) -> Result<T, MtError> {
    match action() {
        Err(error) if is_file_reference_error(&error) => action(),
        result => result,
    }
}

/// Wraps a raw saved-music document in the media type `download_media` takes.
fn saved_music_media(
    document: grammers_client::tl::types::Document,
) -> grammers_client::media::Document {
    use grammers_client::tl;

    grammers_client::media::Document {
        raw: tl::types::MessageMediaDocument {
            nopremium: false,
            spoiler: false,
            video: false,
            round: false,
            voice: false,
            document: Some(tl::enums::Document::Document(document)),
            alt_documents: None,
            video_cover: None,
            video_timestamp: None,
            ttl_seconds: None,
        },
    }
}

fn file_size(path: &std::path::Path) -> Result<u64, MtError> {
    std::fs::metadata(path)
        .map(|metadata| metadata.len())
        .map_err(|error| MtError::Session(error.to_string()))
}

/// `true` when a cached profile photo exists and has bytes.
fn profile_photo_file_ready(path: &std::path::Path) -> bool {
    path.metadata()
        .map(|metadata| metadata.len() > 0)
        .unwrap_or(false)
}

/// Pixel area of a raw profile-photo size, `0` when unavailable.
fn profile_thumb_area(size: &grammers_client::tl::enums::PhotoSize) -> u64 {
    use grammers_client::tl;
    match size {
        tl::enums::PhotoSize::Size(size) => (size.w.max(0) as u64) * (size.h.max(0) as u64),
        tl::enums::PhotoSize::Progressive(size) => (size.w.max(0) as u64) * (size.h.max(0) as u64),
        _ => 0,
    }
}

/// Downloadable byte count of a raw profile-photo size, `0` when unavailable.
fn profile_thumb_bytes(size: &grammers_client::tl::enums::PhotoSize) -> usize {
    use grammers_client::tl;
    match size {
        tl::enums::PhotoSize::Size(size) => usize::try_from(size.size).unwrap_or(0),
        tl::enums::PhotoSize::Progressive(size) => size
            .sizes
            .iter()
            .filter_map(|value| usize::try_from(*value).ok())
            .sum(),
        _ => 0,
    }
}

/// Largest downloadable thumbnail of a profile photo.
///
/// Telegram orders sizes from small to large, but a fresh account may still
/// receive an empty or stripped entry; those cannot be fetched through
/// `upload.getFile` and are ignored. Area wins over byte count so a larger
/// dimension is not lost to a more aggressively compressed variant.
fn pick_profile_photo_thumb(
    photo: &grammers_client::tl::types::Photo,
) -> Option<&grammers_client::tl::enums::PhotoSize> {
    photo
        .sizes
        .iter()
        .filter(|size| profile_thumb_area(size) > 0 && profile_thumb_bytes(size) > 0)
        .max_by_key(|size| (profile_thumb_area(size), profile_thumb_bytes(size)))
}

/// Photos of one `photos.getUserPhotos` page, in server order.
///
/// `Photos::Photos` and `Photos::Slice` carry the same photo list; only the
/// latter also reports a total count, which this read-only slice does not use.
fn profile_photos_from_page(
    page: grammers_client::tl::enums::photos::Photos,
) -> Vec<grammers_client::tl::enums::Photo> {
    use grammers_client::tl;
    let photos = match page {
        tl::enums::photos::Photos::Photos(page) => page.photos,
        tl::enums::photos::Photos::Slice(page) => page.photos,
    };
    photos
        .into_iter()
        .filter(|photo| matches!(photo, tl::enums::Photo::Photo(_)))
        .collect()
}

/// Raw `upload.getFile` request for the largest thumbnail of one photo.
struct ProfilePhotoDownload {
    id: i64,
    access_hash: i64,
    file_reference: Vec<u8>,
    thumb_size: String,
    size: usize,
    dc_id: i32,
}

impl grammers_client::media::Downloadable for ProfilePhotoDownload {
    fn to_raw_input_location(&self) -> Option<grammers_client::tl::enums::InputFileLocation> {
        use grammers_client::tl;
        Some(
            tl::types::InputPhotoFileLocation {
                id: self.id,
                access_hash: self.access_hash,
                file_reference: self.file_reference.clone(),
                thumb_size: self.thumb_size.clone(),
            }
            .into(),
        )
    }

    fn size(&self) -> Option<usize> {
        Some(self.size)
    }

    fn dc_id(&self) -> Option<i32> {
        Some(self.dc_id)
    }
}

fn profile_photo_download(
    photo: &grammers_client::tl::types::Photo,
) -> Option<ProfilePhotoDownload> {
    use grammers_client::tl;
    let thumb = pick_profile_photo_thumb(photo)?;
    let thumb_size = match thumb {
        tl::enums::PhotoSize::Size(size) => size.r#type.clone(),
        tl::enums::PhotoSize::Progressive(size) => size.r#type.clone(),
        _ => return None,
    };
    Some(ProfilePhotoDownload {
        id: photo.id,
        access_hash: photo.access_hash,
        file_reference: photo.file_reference.clone(),
        thumb_size,
        size: profile_thumb_bytes(thumb),
        dc_id: photo.dc_id,
    })
}

/// Raw `upload.getFile` request for one animated-avatar rendition. Telegram
/// addresses video sizes like thumbnails, with the video size's `type` as
/// `thumb_size`.
fn profile_video_download(
    photo: &grammers_client::tl::types::Photo,
) -> Option<ProfilePhotoDownload> {
    let size = pick_profile_video_size(photo)?;
    Some(ProfilePhotoDownload {
        id: photo.id,
        access_hash: photo.access_hash,
        file_reference: photo.file_reference.clone(),
        thumb_size: size.r#type.clone(),
        size: size.size.max(0) as usize,
        dc_id: photo.dc_id,
    })
}

/// Largest video rendition by pixel area. `video_sizes` also carries emoji and
/// sticker markups; those are not downloadable videos and are skipped.
fn pick_profile_video_size(
    photo: &grammers_client::tl::types::Photo,
) -> Option<&grammers_client::tl::types::VideoSize> {
    use grammers_client::tl;

    photo
        .video_sizes
        .as_ref()?
        .iter()
        .filter_map(|size| match size {
            tl::enums::VideoSize::Size(size) => Some(size),
            _ => None,
        })
        .max_by_key(|size| (size.w.max(0) as u64) * (size.h.max(0) as u64))
}

fn story_media(
    raw: &grammers_client::tl::enums::MessageMedia,
) -> (Option<MediaRef>, Option<Media>) {
    use grammers_client::tl;
    let media = match raw {
        tl::enums::MessageMedia::Photo(photo) => {
            Media::Photo(grammers_client::media::Photo { raw: photo.clone() })
        }
        tl::enums::MessageMedia::Document(document) => {
            Media::Document(grammers_client::media::Document {
                raw: document.clone(),
            })
        }
        _ => return (None, None),
    };
    (media_metadata(&media), Some(media))
}

/// Pixel dimensions of the largest thumbnail, when Telegram reports them.
fn photo_dimensions(photo: &grammers_client::media::Photo) -> Option<(Option<u32>, Option<u32>)> {
    photo.thumbs().iter().rev().find_map(|thumb| match thumb {
        grammers_client::media::PhotoSize::Size(size) => Some((
            u32::try_from(size.width).ok(),
            u32::try_from(size.height).ok(),
        )),
        grammers_client::media::PhotoSize::Cached(size) => Some((
            u32::try_from(size.width).ok(),
            u32::try_from(size.height).ok(),
        )),
        grammers_client::media::PhotoSize::Progressive(size) => Some((
            u32::try_from(size.width).ok(),
            u32::try_from(size.height).ok(),
        )),
        _ => None,
    })
}

/// Telegram marks round video messages with `DocumentAttributeVideo.round_message`.
fn document_video_is_round(document: &grammers_client::media::Document) -> bool {
    document
        .raw
        .document
        .as_ref()
        .map(|raw| match raw {
            grammers_client::tl::enums::Document::Document(inner) => inner
                .attributes
                .iter()
                .any(|attr| matches!(attr, grammers_client::tl::enums::DocumentAttribute::Video(video) if video.round_message)),
            grammers_client::tl::enums::Document::Empty(_) => false,
        })
        .unwrap_or(false)
}

fn document_is_voice(document: &grammers_client::media::Document) -> bool {
    document
        .raw
        .document
        .as_ref()
        .map(|raw| match raw {
            grammers_client::tl::enums::Document::Document(inner) => inner
                .attributes
                .iter()
                .any(|attr| matches!(attr, grammers_client::tl::enums::DocumentAttribute::Audio(audio) if audio.voice)),
            grammers_client::tl::enums::Document::Empty(_) => false,
        })
        .unwrap_or(false)
}

/// Largest waveform the UI caches per message.
///
/// Telegram's own voice notes stay far below this (a 60-second note has a few
/// hundred samples), so the cap only guards against malformed payloads.
const MAX_WAVEFORM_BYTES: usize = 4096;

/// Voice-note waveform carried by `documentAttributeAudio.waveform`.
///
/// Telegram packs one 5-bit amplitude (`0..=31`) per sample; the bytes are
/// stored unchanged and the UI scales them. Returns `None` when the document
/// has no audio attribute or an empty waveform, and trims oversized payloads
/// to [`MAX_WAVEFORM_BYTES`] from the tail.
fn document_waveform(document: &grammers_client::media::Document) -> Option<Vec<u8>> {
    let grammers_client::tl::enums::Document::Document(inner) = document.raw.document.as_ref()?
    else {
        return None;
    };
    let waveform = inner.attributes.iter().find_map(|attr| match attr {
        grammers_client::tl::enums::DocumentAttribute::Audio(audio) => audio
            .waveform
            .as_ref()
            .filter(|waveform| !waveform.is_empty()),
        _ => None,
    })?;
    let mut bytes = waveform.clone();
    bytes.truncate(MAX_WAVEFORM_BYTES);
    Some(bytes)
}

fn document_is_animated(document: &grammers_client::media::Document) -> bool {
    document
        .raw
        .document
        .as_ref()
        .map(|raw| match raw {
            grammers_client::tl::enums::Document::Document(inner) => {
                inner.attributes.iter().any(|attr| {
                    matches!(
                        attr,
                        grammers_client::tl::enums::DocumentAttribute::Animated
                    )
                })
            }
            grammers_client::tl::enums::Document::Empty(_) => false,
        })
        .unwrap_or(false)
}

/// Auto-delete period from a `messages.getFullChat`/`getFullChannel` answer.
fn full_chat_ttl(response: grammers_client::tl::enums::messages::ChatFull) -> Option<i32> {
    use grammers_client::tl;
    let tl::enums::messages::ChatFull::Full(full) = response;
    match full.full_chat {
        tl::enums::ChatFull::Full(chat) => chat.ttl_period,
        tl::enums::ChatFull::ChannelFull(channel) => channel.ttl_period,
        // Community (topic group) full info has no TTL field in this layer.
        tl::enums::ChatFull::CommunityFull(_) => None,
    }
}

fn remote_message(message: &grammers_client::message::Message) -> Option<RemoteMessage> {
    remote_message_with_peer_name(message, |_| None)
}

/// Same mapping, but "Forwarded from" may also be resolved from the peer table
/// that arrived with the update, or from a name cached by an earlier update.
fn remote_message_from_update(
    message: &grammers_client::message::Message,
    peers: &grammers_client::peer::PeerMap,
    cached_name: impl Fn(i64) -> Option<String>,
) -> Option<RemoteMessage> {
    remote_message_with_peer_name(message, |chat_id| {
        peer_map_name(peers, chat_id).or_else(|| cached_name(chat_id))
    })
}

fn remote_message_with_peer_name(
    message: &grammers_client::message::Message,
    peers: impl Fn(i64) -> Option<String>,
) -> Option<RemoteMessage> {
    let (forward_from_name, forward_from_id) = message_forward(message, peers);
    let chat_id = message.peer_id().bot_api_dialog_id()?;
    let media = message.media();
    Some(RemoteMessage {
        id: i64::from(message.id()),
        chat_id,
        sender_id: message
            .sender()
            .and_then(|peer| peer.id().bot_api_dialog_id()),
        sent_at: message.date().as_second(),
        text: message_text(
            message.text(),
            media.as_ref(),
            raw_message_media(&message.raw),
        ),
        outgoing: message.outgoing(),
        reply_to: message.reply_to_message_id().map(i64::from),
        media: media.as_ref().and_then(media_metadata).map(|mut media| {
            media.spoiler = message_spoiler(message);
            media
        }),
        reactions: remote_reactions(message),
        poll: media.as_ref().and_then(media_poll),
        grouped_id: message.grouped_id(),
        markup: message_markup(message),
        entities: message_entities(message),
        reply_keyboard: message_reply_keyboard(message),
        forward_from_name,
        forward_from_id,
        sender_name: peer_display_name(message),
        anonymous_admin: grammers_message_is_anonymous_admin(message, chat_id),
        web_page: media.as_ref().and_then(web_page_metadata),
        contact: media.as_ref().and_then(contact_metadata),
        dice: media.as_ref().and_then(dice_metadata),
        location: media.as_ref().and_then(geo_metadata),
    })
}

/// Whether a grammers message carries a spoiler photo/video.
fn message_spoiler(message: &grammers_client::message::Message) -> bool {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => raw_media_spoiler(&raw.media),
        _ => false,
    }
}

fn raw_media_spoiler(media: &Option<grammers_client::tl::enums::MessageMedia>) -> bool {
    matches!(
        media,
        Some(grammers_client::tl::enums::MessageMedia::Photo(photo)) if photo.spoiler
    )
}

/// Display name of a message sender from the peer table delivered with the
/// message. No extra request is made; `None` means the server omitted the peer.
fn peer_display_name(message: &grammers_client::message::Message) -> Option<String> {
    message
        .sender()
        .and_then(|peer| peer.name())
        .map(str::to_string)
        .map(|name| name.trim().to_string())
        .filter(|name| !name.is_empty())
}

/// Maximum length of a "Forwarded from" label. Telegram itself keeps titles
/// short; the cap keeps a hostile header from bloating every cached row.
const FORWARD_NAME_MAX_CHARS: usize = 128;

/// Trims a display name, drops empty values and caps the result at
/// [`FORWARD_NAME_MAX_CHARS`] Unicode code points.
fn forward_name(value: Option<&str>) -> Option<String> {
    let name = value?.trim();
    if name.is_empty() {
        return None;
    }
    Some(name.chars().take(FORWARD_NAME_MAX_CHARS).collect())
}

/// "Forwarded from" display name of a raw forward header.
///
/// Priority: the server-provided `from_name` (Telegram sends it for hidden and
/// anonymous senders), the author signature of a channel post, the user/chat
/// object delivered next to the message, then the cache of peers already known
/// to the session.
fn forward_sender_name(
    fwd_from: &tl::types::MessageFwdHeader,
    users: &[tl::enums::User],
    chats: &[tl::enums::Chat],
    peers: impl Fn(i64) -> Option<String>,
) -> Option<String> {
    if let Some(name) = forward_name(fwd_from.from_name.as_deref())
        .or_else(|| forward_name(fwd_from.post_author.as_deref()))
    {
        return Some(name);
    }
    let chat_id = fwd_from.from_id.as_ref().and_then(raw_peer_id)?;
    if let Some(name) = peer_table_name(users, chats, chat_id) {
        return forward_name(Some(&name));
    }
    peers(chat_id).and_then(|name| forward_name(Some(&name)))
}

/// Name of the user or chat with this Bot API dialog id in a TL peer table.
fn peer_table_name(
    users: &[tl::enums::User],
    chats: &[tl::enums::Chat],
    chat_id: i64,
) -> Option<String> {
    users
        .iter()
        .find(|user| user.id() == chat_id)
        .and_then(raw_user_name)
        .or_else(|| {
            chats
                .iter()
                .find(|chat| raw_chat_id(chat) == Some(chat_id))
                .and_then(raw_chat_title)
        })
}

/// `First Last`, or `@username` when the account exposes no usable name.
fn raw_user_name(user: &tl::enums::User) -> Option<String> {
    let tl::enums::User::User(user) = user else {
        return None;
    };
    let first = user.first_name.as_deref().unwrap_or_default().trim();
    let last = user.last_name.as_deref().unwrap_or_default().trim();
    let mut name = String::new();
    if !first.is_empty() {
        name.push_str(first);
    }
    if !last.is_empty() {
        if !name.is_empty() {
            name.push(' ');
        }
        name.push_str(last);
    }
    if name.is_empty() {
        user.username
            .as_deref()
            .map(|username| format!("@{username}"))
    } else {
        Some(name)
    }
}

fn raw_chat_title(chat: &tl::enums::Chat) -> Option<String> {
    use tl::enums::Chat;
    match chat {
        Chat::Chat(chat) => Some(chat.title.clone()),
        Chat::Channel(channel) => Some(channel.title.clone()),
        Chat::Community(community) => Some(community.title.clone()),
        Chat::Forbidden(chat) => Some(chat.title.clone()),
        Chat::ChannelForbidden(channel) => Some(channel.title.clone()),
        Chat::CommunityForbidden(community) => Some(community.title.clone()),
        Chat::Empty(_) => None,
    }
}

/// Bot API dialog id of a chat object, matching [`raw_peer_id`].
fn raw_chat_id(chat: &tl::enums::Chat) -> Option<i64> {
    use tl::enums::Chat;
    match chat {
        Chat::Empty(chat) => Some(-chat.id),
        Chat::Chat(chat) => Some(-chat.id),
        Chat::Forbidden(chat) => Some(-chat.id),
        Chat::Channel(channel) => Some(-(1_000_000_000_000 + channel.id)),
        Chat::ChannelForbidden(channel) => Some(-(1_000_000_000_000 + channel.id)),
        Chat::Community(community) => Some(-(1_000_000_000_000 + community.id)),
        Chat::CommunityForbidden(community) => Some(-(1_000_000_000_000 + community.id)),
    }
}

/// Display name of a resolved grammers peer, used by the peer-cache fallback.
fn peer_forward_name(peer: &Peer) -> Option<String> {
    let name = match peer {
        Peer::User(user) => {
            let name = user.full_name();
            if name.trim().is_empty() {
                user.username().map(|username| format!("@{username}"))
            } else {
                Some(name)
            }
        }
        Peer::Group(group) => group.title().map(str::to_string),
        Peer::Channel(channel) => Some(channel.title().to_string()),
        Peer::Community(community) => Some(community.title().to_string()),
    };
    forward_name(name.as_deref())
}

fn peer_map_name(peers: &grammers_client::peer::PeerMap, chat_id: i64) -> Option<String> {
    let id = PeerId::from_bot_api_dialog_id(chat_id)?;
    peer_forward_name(peers.get(id)?)
}

fn message_forward(
    message: &grammers_client::message::Message,
    peers: impl Fn(i64) -> Option<String>,
) -> (Option<String>, Option<i64>) {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => forward_origin(raw, &[], &[], peers),
        _ => (None, None),
    }
}

fn forward_origin(
    raw: &grammers_client::tl::types::Message,
    users: &[tl::enums::User],
    chats: &[tl::enums::Chat],
    peers: impl Fn(i64) -> Option<String>,
) -> (Option<String>, Option<i64>) {
    match &raw.fwd_from {
        Some(tl::enums::MessageFwdHeader::Header(fwd_from)) => (
            forward_sender_name(fwd_from, users, chats, peers),
            fwd_from.from_id.as_ref().and_then(raw_peer_id),
        ),
        _ => (None, None),
    }
}

/// Persistent reply keyboard of a grammers message, if it carries one.
fn message_reply_keyboard(
    message: &grammers_client::message::Message,
) -> Option<Vec<Vec<ReplyButton>>> {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => {
            remote_reply_keyboard(raw.reply_markup.as_ref())
        }
        _ => None,
    }
}

fn remote_reply_keyboard(
    markup: Option<&grammers_client::tl::enums::ReplyMarkup>,
) -> Option<Vec<Vec<ReplyButton>>> {
    use grammers_client::tl;
    match markup {
        Some(tl::enums::ReplyMarkup::ReplyKeyboardMarkup(markup)) => Some(
            markup
                .rows
                .iter()
                .map(|row| {
                    let tl::enums::KeyboardButtonRow::Row(row) = row;
                    row.buttons
                        .iter()
                        .map(|button| {
                            let tl::enums::KeyboardButton::Button(button) = button;
                            ReplyButton {
                                text: button.text.clone(),
                                kind: match &button.r#type {
                                    tl::enums::ButtonType::Default => ReplyButtonKind::Text,
                                    tl::enums::ButtonType::RequestPhone => {
                                        ReplyButtonKind::RequestPhone
                                    }
                                    tl::enums::ButtonType::RequestGeoLocation => {
                                        ReplyButtonKind::RequestLocation
                                    }
                                    tl::enums::ButtonType::RequestPoll(_) => {
                                        ReplyButtonKind::RequestPoll
                                    }
                                    _ => ReplyButtonKind::Other,
                                },
                            }
                        })
                        .collect()
                })
                .collect(),
        ),
        Some(tl::enums::ReplyMarkup::ReplyKeyboardHide(_)) => Some(Vec::new()),
        _ => None,
    }
}

/// Formatting spans of a grammers message.
fn message_entities(message: &grammers_client::message::Message) -> Vec<MessageEntity> {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => remote_entities(raw.entities.as_ref()),
        _ => Vec::new(),
    }
}

/// Maps TL formatting entities into the storage/UI representation.
fn remote_entities(
    entities: Option<&Vec<grammers_client::tl::enums::MessageEntity>>,
) -> Vec<MessageEntity> {
    use grammers_client::tl;
    let Some(entities) = entities else {
        return Vec::new();
    };
    entities
        .iter()
        .map(|entity| {
            let (kind, url, document_id) = match entity {
                tl::enums::MessageEntity::Bold(_) => (EntityKind::Bold, None, None),
                tl::enums::MessageEntity::Italic(_) => (EntityKind::Italic, None, None),
                tl::enums::MessageEntity::Underline(_) => (EntityKind::Underline, None, None),
                tl::enums::MessageEntity::Strike(_) => (EntityKind::Strike, None, None),
                tl::enums::MessageEntity::Code(_) => (EntityKind::Code, None, None),
                tl::enums::MessageEntity::Pre(_) => (EntityKind::Pre, None, None),
                tl::enums::MessageEntity::Blockquote(_) => (EntityKind::Blockquote, None, None),
                tl::enums::MessageEntity::Spoiler(_) => (EntityKind::Spoiler, None, None),
                tl::enums::MessageEntity::TextUrl(link) => {
                    (EntityKind::TextUrl, Some(link.url.clone()), None)
                }
                tl::enums::MessageEntity::Url(_) => (EntityKind::Url, None, None),
                tl::enums::MessageEntity::Email(_) => (EntityKind::Email, None, None),
                tl::enums::MessageEntity::Phone(_) => (EntityKind::Phone, None, None),
                tl::enums::MessageEntity::Mention(_) => (EntityKind::Mention, None, None),
                tl::enums::MessageEntity::Hashtag(_) => (EntityKind::Hashtag, None, None),
                tl::enums::MessageEntity::BotCommand(_) => (EntityKind::BotCommand, None, None),
                tl::enums::MessageEntity::CustomEmoji(emoji) => {
                    (EntityKind::CustomEmoji, None, Some(emoji.document_id))
                }
                _ => (EntityKind::Other, None, None),
            };
            MessageEntity {
                kind,
                offset: entity.offset().max(0) as u32,
                length: entity.length().max(0) as u32,
                url,
                document_id,
            }
        })
        .collect()
}

/// Inline keyboard of a grammers message, if it carries one.
fn message_markup(message: &grammers_client::message::Message) -> Vec<Vec<InlineButton>> {
    match &message.raw {
        grammers_client::tl::enums::Message::Message(raw) => {
            inline_markup(raw.reply_markup.as_ref())
        }
        _ => Vec::new(),
    }
}

/// Readable stand-in for media that carries no text of its own.
///
/// Telegram stores no text for a pin, a dice throw or a phone card, so the
/// dialog preview and the row keep a short human-readable line until the bubble
/// renders the dedicated card. A caption always wins.
fn media_fallback_text(text: &str, media: Option<&Media>) -> String {
    if !text.is_empty() {
        return text.to_string();
    }
    match media {
        Some(Media::Geo(geo)) => coordinates_fallback(&geo.raw),
        Some(Media::Venue(venue)) => non_empty_text(Some(venue.title()))
            .or_else(|| non_empty_text(Some(venue.address())))
            .or_else(|| venue.geo.as_ref().map(|geo| coordinates_fallback(&geo.raw)))
            .unwrap_or_default(),
        Some(Media::Contact(contact)) => {
            let name = [contact.first_name().trim(), contact.last_name().trim()]
                .into_iter()
                .filter(|part| !part.is_empty())
                .collect::<Vec<_>>()
                .join(" ");
            if name.is_empty() {
                contact.phone_number().trim().to_string()
            } else {
                name
            }
        }
        Some(Media::Dice(dice)) => {
            let emoticon = dice.emoji().trim();
            if emoticon.is_empty() {
                dice.value().to_string()
            } else {
                format!("{emoticon} {}", dice.value())
            }
        }
        _ => String::new(),
    }
}

/// Bracketed stand-in for media this build cannot render.
///
/// Games, invoices, stories, giveaways, paid media, to-do lists, video
/// streams, widgets, unsupported attachments and live locations have no text
/// of their own, so the bubble and the dialog preview would otherwise show an
/// empty string. Recognised attachments (photo, document and its
/// video/voice/video-note/sticker flavours, poll, contact, dice, location,
/// venue) return `None`: their dedicated card already fills the bubble.
fn unsupported_media_label(media: &tl::enums::MessageMedia) -> Option<&'static str> {
    match media {
        tl::enums::MessageMedia::Game(_) => Some("[game]"),
        tl::enums::MessageMedia::Invoice(_) => Some("[invoice]"),
        tl::enums::MessageMedia::Story(_) => Some("[story]"),
        tl::enums::MessageMedia::Giveaway(_) | tl::enums::MessageMedia::GiveawayResults(_) => {
            Some("[giveaway]")
        }
        tl::enums::MessageMedia::PaidMedia(_) | tl::enums::MessageMedia::Unsupported => {
            Some("[media]")
        }
        tl::enums::MessageMedia::ToDo(_) => Some("[to-do]"),
        tl::enums::MessageMedia::VideoStream(_) => Some("[video stream]"),
        tl::enums::MessageMedia::Widget(_) => Some("[widget]"),
        tl::enums::MessageMedia::GeoLive(_) => Some("[geo live]"),
        _ => None,
    }
}

/// Media carried by a grammers message, if it is a regular (non-service) one.
fn raw_message_media(
    message: &grammers_client::tl::enums::Message,
) -> Option<&grammers_client::tl::enums::MessageMedia> {
    match message {
        grammers_client::tl::enums::Message::Message(raw) => raw.media.as_ref(),
        _ => None,
    }
}

/// Row text for a message: the text or caption always wins, then the readable
/// fallback for known media, then a bracket label for media this build cannot
/// render. Service messages carry no media, so they keep their empty text.
fn message_text(
    text: &str,
    media: Option<&Media>,
    raw_media: Option<&tl::enums::MessageMedia>,
) -> String {
    let fallback = media_fallback_text(text, media);
    if !fallback.is_empty() {
        return fallback;
    }
    raw_media
        .and_then(unsupported_media_label)
        .unwrap_or_default()
        .to_string()
}

/// `📍 55.75000, 37.62000`; five decimals keep the pin precise enough for a map.
fn coordinates_fallback(geo: &grammers_client::tl::types::GeoPoint) -> String {
    format!("📍 {:.5}, {:.5}", geo.lat, geo.long)
}

/// Aggregated reactions from the raw message. Custom and paid reactions are
/// skipped: the UI can only render an emoticon chip.
fn remote_reactions(message: &grammers_client::message::Message) -> Vec<Reaction> {
    let grammers_client::tl::enums::Message::Message(raw) = &message.raw else {
        return Vec::new();
    };
    raw_reactions(raw)
}

/// Maps a raw TL message from a non-history response (scheduled messages)
/// into the shared remote representation. Replies and media use the same
/// rules as regular chat messages.
fn raw_remote_message(
    message: &grammers_client::tl::enums::Message,
    chat_id: i64,
) -> Option<RemoteMessage> {
    raw_remote_message_with_peers(message, chat_id, &[], &[], |_| None)
}

/// Maps a raw TL message and resolves its "Forwarded from" name from the
/// `users`/`chats` table of the response; `peers` is the session-cache
/// fallback used when the response omitted the peer.
fn raw_remote_message_with_peers(
    message: &grammers_client::tl::enums::Message,
    chat_id: i64,
    users: &[tl::enums::User],
    chats: &[tl::enums::Chat],
    peers: impl Fn(i64) -> Option<String>,
) -> Option<RemoteMessage> {
    let tl::enums::Message::Message(raw) = message else {
        return None;
    };
    let (forward_from_name, forward_from_id) = forward_origin(raw, users, chats, peers);
    let media = raw.media.clone().and_then(Media::from_raw);
    Some(RemoteMessage {
        id: i64::from(raw.id),
        chat_id,
        sender_id: raw.from_id.as_ref().and_then(raw_peer_id),
        sent_at: i64::from(raw.date),
        text: message_text(&raw.message, media.as_ref(), raw.media.as_ref()),
        outgoing: raw.out,
        reply_to: match &raw.reply_to {
            Some(tl::enums::MessageReplyHeader::Header(header)) => {
                header.reply_to_msg_id.map(i64::from)
            }
            _ => None,
        },
        media: media.as_ref().and_then(media_metadata).map(|mut media| {
            media.spoiler = raw_media_spoiler(&raw.media);
            media
        }),
        reactions: raw_reactions(raw),
        poll: media.as_ref().and_then(media_poll),
        grouped_id: raw.grouped_id,
        markup: inline_markup(raw.reply_markup.as_ref()),
        entities: remote_entities(raw.entities.as_ref()),
        reply_keyboard: remote_reply_keyboard(raw.reply_markup.as_ref()),
        forward_from_name,
        forward_from_id,
        // Raw updates carry no peer table, so the name is resolved by the UI
        // from persisted rows or the participant list instead. History fills
        // it from the page's peer table in `history_remote_message`.
        sender_name: None,
        anonymous_admin: raw_message_is_anonymous_admin(raw, chat_id),
        web_page: media.as_ref().and_then(web_page_metadata),
        contact: media.as_ref().and_then(contact_metadata),
        dice: media.as_ref().and_then(dice_metadata),
        location: media.as_ref().and_then(geo_metadata),
    })
}

/// One row of a `messages.getHistory` page.
///
/// Unlike [`raw_remote_message`] this resolves the author (and the forward
/// source) from the peer table Telegram sends with the page, and it keeps the
/// service rows the old iterator returned so paging offsets stay correct.
fn history_remote_message(
    message: &tl::enums::Message,
    chat_id: i64,
    users: &[tl::enums::User],
    chats: &[tl::enums::Chat],
    peers: impl Fn(i64) -> Option<String>,
) -> Option<RemoteMessage> {
    use tl::enums::Message;
    match message {
        Message::Message(raw) => {
            let mut remote = raw_remote_message_with_peers(message, chat_id, users, chats, peers)?;
            let sender = history_sender(raw.from_id.as_ref(), raw.out, chat_id);
            remote.sender_id = sender.as_ref().and_then(raw_peer_id);
            remote.sender_name = sender
                .as_ref()
                .and_then(|peer| peer_table_name(users, chats, raw_peer_id(peer)?));
            Some(remote)
        }
        Message::Service(raw) => {
            let sender = history_sender(raw.from_id.as_ref(), raw.out, chat_id);
            Some(RemoteMessage {
                id: i64::from(raw.id),
                chat_id,
                sender_id: sender.as_ref().and_then(raw_peer_id),
                sent_at: i64::from(raw.date),
                text: String::new(),
                outgoing: raw.out,
                reply_to: match &raw.reply_to {
                    Some(tl::enums::MessageReplyHeader::Header(header)) => {
                        header.reply_to_msg_id.map(i64::from)
                    }
                    _ => None,
                },
                media: None,
                reactions: Vec::new(),
                poll: None,
                grouped_id: None,
                markup: Vec::new(),
                entities: Vec::new(),
                reply_keyboard: None,
                forward_from_name: None,
                forward_from_id: None,
                sender_name: sender
                    .as_ref()
                    .and_then(|peer| peer_table_name(users, chats, raw_peer_id(peer)?)),
                anonymous_admin: false,
                web_page: None,
                contact: None,
                dice: None,
                location: None,
            })
        }
        Message::Empty(_) => None,
    }
}

/// Author peer of a raw message. Incoming private messages omit `from_id`
/// (Telegram layer 119+), and the author is then the chat itself.
fn history_sender(
    from_id: Option<&tl::enums::Peer>,
    outgoing: bool,
    chat_id: i64,
) -> Option<tl::enums::Peer> {
    from_id.cloned().or_else(|| {
        (chat_id > 0 && !outgoing).then_some(tl::enums::Peer::User(tl::types::PeerUser {
            user_id: chat_id,
        }))
    })
}

/// Converts a TL inline keyboard into UI rows. Reply keyboards and
/// force-reply prompts are ignored: only inline buttons can be answered by a
/// user account without sending a message first.
fn inline_markup(
    markup: Option<&grammers_client::tl::enums::ReplyMarkup>,
) -> Vec<Vec<InlineButton>> {
    use grammers_client::tl;
    let Some(tl::enums::ReplyMarkup::ReplyInlineMarkup(markup)) = markup else {
        return Vec::new();
    };
    markup
        .rows
        .iter()
        .map(|row| {
            let tl::enums::KeyboardInlineButtonRow::Row(row) = row;
            row.buttons
                .iter()
                .map(|button| {
                    let tl::enums::KeyboardInlineButton::Button(button) = button;
                    InlineButton {
                        text: button.text.clone(),
                        kind: inline_button_kind(&button.r#type),
                    }
                })
                .collect()
        })
        .collect()
}

fn inline_button_kind(kind: &grammers_client::tl::enums::InlineButtonType) -> InlineButtonKind {
    use grammers_client::tl;
    match kind {
        tl::enums::InlineButtonType::Callback(callback) => InlineButtonKind::Callback {
            data: callback.data.clone(),
        },
        tl::enums::InlineButtonType::Url(url) => InlineButtonKind::Url(url.url.clone()),
        tl::enums::InlineButtonType::WebView(view) => InlineButtonKind::WebView(view.url.clone()),
        tl::enums::InlineButtonType::Copy(copy) => InlineButtonKind::Copy(copy.copy_text.clone()),
        tl::enums::InlineButtonType::SwitchInline(switch) => {
            InlineButtonKind::SwitchInline(switch.query.clone())
        }
        _ => InlineButtonKind::Other,
    }
}

/// Maps a TL user status into the profile presence line.
fn remote_presence(status: Option<&grammers_client::tl::enums::UserStatus>) -> RemotePresence {
    use grammers_client::tl;
    match status {
        Some(tl::enums::UserStatus::Online(_)) => RemotePresence::Online,
        Some(tl::enums::UserStatus::Offline(offline)) => {
            RemotePresence::Offline(i64::from(offline.was_online))
        }
        Some(tl::enums::UserStatus::Recently(_)) => RemotePresence::Recently,
        Some(tl::enums::UserStatus::LastWeek(_)) => RemotePresence::LastWeek,
        Some(tl::enums::UserStatus::LastMonth(_)) => RemotePresence::LastMonth,
        _ => RemotePresence::Unknown,
    }
}

/// Aggregated reactions from a raw message. Custom and paid reactions are
/// skipped: the UI can only render an emoticon chip.
fn raw_reactions(raw: &grammers_client::tl::types::Message) -> Vec<Reaction> {
    use grammers_client::tl;
    let Some(tl::enums::MessageReactions::Reactions(reactions)) = &raw.reactions else {
        return Vec::new();
    };
    reactions
        .results
        .iter()
        .filter_map(|count| {
            let tl::enums::ReactionCount::Count(count) = count;
            let tl::enums::Reaction::Emoji(emoji) = &count.reaction else {
                return None;
            };
            Some(Reaction {
                emoticon: emoji.emoticon.clone(),
                count: count.count.max(0) as u32,
                chosen: count.chosen_order.is_some(),
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn options(values: &[&str]) -> Vec<String> {
        values.iter().map(|value| (*value).to_string()).collect()
    }

    #[test]
    fn proxy_url_accepts_only_normalized_socks5_values() {
        assert_eq!(
            Some("socks5://host.example:1080".to_string()),
            normalize_proxy_url("socks5://host.example:1080").ok()
        );
        assert_eq!(
            Some("socks5://user:pass@host.example:1080".to_string()),
            normalize_proxy_url("socks5://user:pass@host.example:1080").ok()
        );
        for invalid in [
            "",
            "http://host:80",
            "socks5://",
            "socks5://host",
            "socks5://:80",
            "socks5://host:0",
            "socks5://host:65536",
            "socks5://host:port",
            "socks5:// user:pass@host:80",
            "socks5://user:pass@host:80 ",
            "socks5://user:pass@host:80/path",
            "socks5://user@host:80",
            "socks5://user:@host:80",
        ] {
            assert!(
                matches!(normalize_proxy_url(invalid), Err(MtError::Config(_))),
                "{invalid} should be rejected"
            );
        }
        let too_long = format!("socks5://{}.example:80", "a".repeat(500));
        assert!(matches!(
            normalize_proxy_url(&too_long),
            Err(MtError::Config(_))
        ));
    }

    #[test]
    fn config_builder_keeps_the_proxy_for_connect() {
        let config = TelegramConfig::new(42, "0123456789abcdef", "session.db")
            .with_proxy(Some("socks5://user:pass@host:1080".into()));
        assert_eq!(
            Some("socks5://user:pass@host:1080"),
            config.proxy_url.as_deref()
        );
        assert_eq!(
            Some("socks5://user:pass@host:1080".to_string()),
            config.validated_proxy_url().unwrap()
        );
        assert_eq!(
            None,
            TelegramConfig::new(42, "0123456789abcdef", "session.db").proxy_url
        );
    }

    fn tl_bytes<T: grammers_client::tl::Serializable>(value: &T) -> Vec<u8> {
        let mut bytes = Vec::new();
        value.serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        bytes
    }

    #[test]
    fn import_contact_request_serialises_the_trimmed_phone_and_names() {
        use grammers_client::tl;

        let phone = "+7 999 123 45 67";
        let request = tl::functions::contacts::ImportContacts {
            contacts: vec![input_phone_contact(
                42,
                "  +7 999 123 45 67 ",
                "  Ivan ",
                " Petrov ",
            )],
        };
        let tl::enums::InputContact::InputPhoneContact(contact) = &request.contacts[0];
        assert_eq!(42, contact.client_id);
        assert_eq!(phone, contact.phone);
        assert_eq!("Ivan", contact.first_name);
        assert_eq!("Petrov", contact.last_name);
        assert!(contact.note.is_none());

        let bytes = tl_bytes(&request);
        assert_eq!(
            746_589_157u32.to_le_bytes(),
            bytes[..4],
            "contacts.importContacts constructor id"
        );
        assert!(
            bytes
                .windows(phone.len())
                .any(|window| window == phone.as_bytes()),
            "the phone must be present in the TL payload"
        );
        assert_eq!(233, tl::LAYER, "bundled schema must stay on layer 233");
    }

    #[test]
    fn delete_contact_request_carries_the_user_and_access_hash() {
        use grammers_client::tl;

        let request = tl::functions::contacts::DeleteContacts {
            id: vec![tl::enums::InputUser::User(tl::types::InputUser {
                user_id: 7,
                access_hash: 424_242,
            })],
        };
        let bytes = tl_bytes(&request);
        assert_eq!(
            157_945_344u32.to_le_bytes(),
            bytes[..4],
            "contacts.deleteContacts constructor id"
        );
        assert!(
            bytes
                .windows(8)
                .any(|window| window == 424_242i64.to_le_bytes()),
            "the access hash must be present in the TL payload"
        );
    }

    #[test]
    fn username_validation_accepts_at_prefix_and_rejects_bad_values() {
        assert_eq!(
            Some("valid_name".to_string()),
            normalize_username(Some(" @valid_name ")).unwrap()
        );
        assert!(normalize_username(Some("   ")).unwrap().is_none());
        assert!(normalize_username(None).unwrap().is_none());
        assert!(normalize_username(Some("@")).unwrap().is_none());
        assert!(normalize_username(Some("abcd")).is_err());
        assert!(normalize_username(Some("bad-name")).is_err());
        assert!(normalize_username(Some("с_кириллицей")).is_err());
        assert_eq!(
            Some("a".repeat(32)),
            normalize_username(Some(&"a".repeat(32))).unwrap()
        );
        assert!(normalize_username(Some(&"a".repeat(33))).is_err());
    }

    #[test]
    fn update_chat_info_trims_and_enforces_the_limits() {
        assert_eq!(
            ("Group".to_string(), "About".to_string()),
            normalize_chat_info("  Group  ", "  About  ").unwrap()
        );
        assert_eq!(
            ("Group".to_string(), String::new()),
            normalize_chat_info("Group", "   ").unwrap()
        );
        assert!(normalize_chat_info("   ", "").is_err());
        assert!(normalize_chat_info(&"a".repeat(128), "").is_ok());
        assert!(normalize_chat_info(&"a".repeat(129), "").is_err());
        assert!(normalize_chat_info("Group", &"a".repeat(255)).is_ok());
        assert!(normalize_chat_info("Group", &"a".repeat(256)).is_err());
        // Limits count code points: an astral character is one, not two.
        assert!(normalize_chat_info("Group", &"😀".repeat(255)).is_ok());
        assert!(normalize_chat_info(&"😀".repeat(128), "").is_ok());
    }

    #[test]
    fn chat_info_requests_serialise_the_title_and_about() {
        use grammers_client::tl;

        let (title, about) = normalize_chat_info("  New title  ", "  New about  ").unwrap();

        let edit_title = tl::functions::channels::EditTitle {
            channel: tl::enums::InputChannel::Channel(tl::types::InputChannel {
                channel_id: 7,
                access_hash: 42,
            }),
            title: title.clone(),
        };
        let bytes = tl_bytes(&edit_title);
        assert_eq!(
            1_450_044_624u32.to_le_bytes(),
            bytes[..4],
            "channels.editTitle constructor id"
        );
        assert!(
            bytes
                .windows(title.len())
                .any(|window| window == title.as_bytes()),
            "the title must be present in the TL payload"
        );

        let edit_chat_title = tl::functions::messages::EditChatTitle {
            chat_id: 7,
            title: title.clone(),
        };
        let bytes = tl_bytes(&edit_chat_title);
        assert_eq!(
            1_937_260_541u32.to_le_bytes(),
            bytes[..4],
            "messages.editChatTitle constructor id"
        );

        let edit_about = tl::functions::messages::EditChatAbout {
            peer: tl::enums::InputPeer::Channel(tl::types::InputPeerChannel {
                channel_id: 7,
                access_hash: 42,
            }),
            about: about.clone(),
        };
        let bytes = tl_bytes(&edit_about);
        assert_eq!(
            3_740_665_751u32.to_le_bytes(),
            bytes[..4],
            "messages.editChatAbout constructor id"
        );
        assert!(
            bytes
                .windows(about.len())
                .any(|window| window == about.as_bytes()),
            "the description must be present in the TL payload"
        );
        assert_eq!(233, tl::LAYER, "bundled schema must stay on layer 233");
    }

    #[test]
    fn update_username_request_serialises_the_username_and_clears_with_empty() {
        use grammers_client::tl;

        let request = tl::functions::account::UpdateUsername {
            username: "valid_name".into(),
        };
        let bytes = tl_bytes(&request);
        assert_eq!(
            1_040_964_988u32.to_le_bytes(),
            bytes[..4],
            "account.updateUsername constructor id"
        );
        assert!(
            bytes
                .windows("valid_name".len())
                .any(|window| window == b"valid_name"),
            "the username must be present in the TL payload"
        );
        assert_eq!(233, tl::LAYER, "bundled schema must stay on layer 233");

        // An empty string is how the API removes the username, so the length
        // prefix must be present and zero.
        let cleared = tl_bytes(&tl::functions::account::UpdateUsername {
            username: String::new(),
        });
        assert_eq!(4 + 4, cleared.len());
        assert_eq!(0u32.to_le_bytes(), cleared[4..8]);
    }

    #[test]
    fn imported_contact_client_id_is_stable_and_positive() {
        let first = contact_client_id("+79991234567");
        assert_eq!(first, contact_client_id("+79991234567"));
        assert_ne!(first, contact_client_id("+79991234568"));
        assert!(first >= 0, "client ids must survive TL serialisation as is");
    }

    #[test]
    fn delete_history_request_serialises_private_and_channel_calls() {
        let private = delete_history_request(false, 4242);
        assert_eq!(
            r#"{"channel":false,"max_id":4242,"revoke":true}"#,
            serde_json::to_string(&private).expect("serialise private")
        );

        let channel = delete_history_request(true, 7);
        assert_eq!(
            r#"{"channel":true,"max_id":7,"revoke":true}"#,
            serde_json::to_string(&channel).expect("serialise channel")
        );
        assert!(private.revoke && channel.revoke);
    }

    #[test]
    fn delete_history_request_clamps_the_message_id() {
        assert_eq!(i32::MAX, delete_history_request(false, i64::MAX).max_id);
        assert_eq!(0, delete_history_request(false, -5).max_id);
        assert_eq!(0, delete_history_request(true, 0).max_id);
    }

    #[test]
    fn story_reply_text_is_trimmed_and_capped_in_code_points() {
        assert_eq!("hello", story_reply_text("  hello \n").expect("trimmed"));
        assert!(story_reply_text("   ").is_err());

        let long: String = "ж".repeat(STORY_REPLY_MAX_CHARS + 32);
        let capped = story_reply_text(&long).expect("capped");
        assert_eq!(STORY_REPLY_MAX_CHARS, capped.chars().count());

        // Astral characters count as one code point and are never split.
        let astral: String = "😀".repeat(STORY_REPLY_MAX_CHARS + 1);
        let capped = story_reply_text(&astral).expect("astral capped");
        assert_eq!(STORY_REPLY_MAX_CHARS, capped.chars().count());
        assert!(capped.chars().all(|character| character == '😀'));
    }

    #[test]
    fn story_kind_and_privacy_parse_their_wire_values() {
        assert_eq!(
            StoryKind::Photo,
            StoryKind::parse(" Photo ").expect("photo")
        );
        assert_eq!(StoryKind::Video, StoryKind::parse("video").expect("video"));
        assert!(StoryKind::parse("audio").is_err());

        assert_eq!(
            StoryPrivacy::Everyone,
            StoryPrivacy::parse("everyone").expect("everyone")
        );
        assert_eq!(
            StoryPrivacy::Contacts,
            StoryPrivacy::parse("CONTACTS").expect("contacts")
        );
        assert!(StoryPrivacy::parse("friends").is_err());
    }

    #[test]
    fn story_privacy_builds_the_matching_rule() {
        use grammers_client::tl;

        assert!(matches!(
            StoryPrivacy::Everyone.rules().as_slice(),
            [tl::enums::InputPrivacyRule::InputPrivacyValueAllowAll]
        ));
        assert!(matches!(
            StoryPrivacy::Contacts.rules().as_slice(),
            [tl::enums::InputPrivacyRule::InputPrivacyValueAllowContacts]
        ));
    }

    #[test]
    fn story_caption_is_trimmed_and_capped_in_code_points() {
        assert_eq!(None, story_caption("   ").expect("blank"));
        assert_eq!(
            Some("hello".to_string()),
            story_caption(" hello \n").expect("trimmed")
        );

        let allowed: String = "😀".repeat(STORY_CAPTION_MAX_CHARS);
        assert_eq!(
            Some(allowed.clone()),
            story_caption(&allowed).expect("200 code points")
        );

        let too_long: String = "😀".repeat(STORY_CAPTION_MAX_CHARS + 1);
        assert!(story_caption(&too_long).is_err());
    }

    #[test]
    fn story_file_size_rejects_missing_empty_and_oversized_files() {
        let directory = std::env::temp_dir().join(format!("ayu-story-{}", std::process::id()));
        std::fs::create_dir_all(&directory).expect("temp dir");
        let empty = directory.join("empty.jpg");
        std::fs::write(&empty, []).expect("empty file");
        assert!(story_file_size(&empty).is_err());

        let photo = directory.join("photo.jpg");
        std::fs::write(&photo, [0u8; 4]).expect("photo file");
        assert_eq!(4, story_file_size(&photo).expect("valid size"));

        let oversized = directory.join("oversized.mp4");
        std::fs::File::create(&oversized)
            .expect("video file")
            .set_len(STORY_MAX_FILE_BYTES + 1)
            .expect("sparse size");
        assert!(story_file_size(&oversized).is_err());
        assert!(story_file_size(&directory.join("missing.jpg")).is_err());

        std::fs::remove_dir_all(&directory).expect("cleanup");
    }

    #[test]
    fn story_mime_follows_the_file_extension() {
        use std::path::Path;

        assert_eq!(
            "image/jpeg",
            story_mime(Path::new("a.JPG"), StoryKind::Photo)
        );
        assert_eq!(
            "image/heic",
            story_mime(Path::new("a.heic"), StoryKind::Photo)
        );
        assert_eq!(
            "video/quicktime",
            story_mime(Path::new("clip.MOV"), StoryKind::Video)
        );
        assert_eq!(
            "video/mp4",
            story_mime(Path::new("clip.mp4"), StoryKind::Video)
        );
    }

    #[test]
    fn avatar_mime_follows_the_supported_extensions() {
        use std::path::Path;

        assert_eq!(
            "image/jpeg",
            avatar_mime(Path::new("photo.JPG")).expect("jpg")
        );
        assert_eq!(
            "image/jpeg",
            avatar_mime(Path::new("photo.jpeg")).expect("jpeg")
        );
        assert_eq!(
            "image/png",
            avatar_mime(Path::new("photo.png")).expect("png")
        );
        assert_eq!(
            "image/webp",
            avatar_mime(Path::new("photo.WebP")).expect("webp")
        );
        assert!(avatar_mime(Path::new("photo.gif")).is_err());
        assert!(avatar_mime(Path::new("photo.heic")).is_err());
        assert!(avatar_mime(Path::new("no-extension")).is_err());
    }

    #[test]
    fn validate_avatar_file_rejects_missing_empty_oversized_and_unknown() {
        use std::path::Path;

        let directory = std::env::temp_dir().join(format!("ayu-avatar-{}", std::process::id()));
        std::fs::create_dir_all(&directory).expect("temp dir");

        let photo = directory.join("photo.png");
        std::fs::write(&photo, [0u8; 8]).expect("photo file");
        assert!(validate_avatar_file(&photo).is_ok());

        let empty = directory.join("empty.jpg");
        std::fs::write(&empty, []).expect("empty file");
        assert!(validate_avatar_file(&empty).is_err());

        let oversized = directory.join("oversized.webp");
        std::fs::File::create(&oversized)
            .expect("oversized file")
            .set_len(AVATAR_MAX_FILE_BYTES + 1)
            .expect("sparse size");
        assert!(validate_avatar_file(&oversized).is_err());

        let unknown = directory.join("animation.gif");
        std::fs::write(&unknown, [0u8; 8]).expect("gif file");
        assert!(validate_avatar_file(&unknown).is_err());

        assert!(validate_avatar_file(Path::new("missing-avatar.jpg")).is_err());

        std::fs::remove_dir_all(&directory).expect("cleanup");
    }

    #[test]
    fn story_id_is_read_from_short_updates() {
        use grammers_client::tl;

        let updates = tl::enums::Updates::UpdateShort(tl::types::UpdateShort {
            date: 0,
            update: tl::enums::Update::StoryId(tl::types::UpdateStoryId {
                id: 77,
                random_id: 5,
            }),
        });
        assert_eq!(Some(77), story_id_from_updates(&updates));
    }

    #[test]
    fn save_draft_request_serialises_empty_and_non_empty_bodies() {
        use grammers_client::tl;

        let peer = tl::enums::InputPeer::User(tl::types::InputPeerUser {
            user_id: 42,
            access_hash: 7,
        });
        // An empty body is how a draft is removed; the message is present and
        // zero-length, not absent.
        let empty = save_draft_request(peer.clone(), "");
        assert_eq!("", empty.message);
        let bytes = tl_bytes(&empty);
        assert_eq!(
            2_903_482_716u32.to_le_bytes(),
            bytes[..4],
            "messages.saveDraft constructor id"
        );
        assert_eq!(0u32.to_le_bytes(), bytes[bytes.len() - 4..]);

        // The body keeps leading/trailing whitespace exactly as typed.
        let kept = save_draft_request(peer, "  hello \n");
        assert_eq!("  hello \n", kept.message);
        let bytes = tl_bytes(&kept);
        assert!(
            bytes
                .windows("  hello \n".len())
                .any(|window| window == b"  hello \n"),
            "the draft must not be trimmed in the TL payload"
        );

        // Astral characters count as one code point and are never split.
        let astral = save_draft_request(
            tl::enums::InputPeer::Channel(tl::types::InputPeerChannel {
                channel_id: 12,
                access_hash: 34,
            }),
            &"😀".repeat(DRAFT_MAX_CHARS + 8),
        );
        assert_eq!(DRAFT_MAX_CHARS, astral.message.chars().count());
        assert!(astral.message.chars().all(|character| character == '😀'));
        let channel_bytes = tl_bytes(&astral);
        assert!(
            channel_bytes
                .windows(8)
                .any(|window| window == 12i64.to_le_bytes()),
            "a channel peer must carry its channel id"
        );
    }

    #[test]
    fn all_drafts_updates_are_parsed_into_peer_ids_and_text() {
        use grammers_client::tl;

        let draft = |peer: tl::enums::Peer, text: &str| {
            tl::enums::Update::DraftMessage(tl::types::UpdateDraftMessage {
                peer,
                top_msg_id: None,
                saved_peer_id: None,
                draft: tl::enums::DraftMessage::Message(tl::types::DraftMessage {
                    no_webpage: false,
                    invert_media: false,
                    reply_to: None,
                    message: text.to_string(),
                    entities: None,
                    media: None,
                    date: 0,
                    effect: None,
                    suggested_post: None,
                    rich_message: None,
                }),
            })
        };
        let empty_draft = |peer: tl::enums::Peer| {
            tl::enums::Update::DraftMessage(tl::types::UpdateDraftMessage {
                peer,
                top_msg_id: None,
                saved_peer_id: None,
                draft: tl::enums::DraftMessage::Empty(tl::types::DraftMessageEmpty { date: None }),
            })
        };
        let updates = tl::enums::Updates::Updates(tl::types::Updates {
            updates: vec![
                draft(
                    tl::enums::Peer::User(tl::types::PeerUser { user_id: 7 }),
                    " hello ",
                ),
                draft(
                    tl::enums::Peer::Channel(tl::types::PeerChannel { channel_id: 12 }),
                    "channel draft",
                ),
                // A deleted draft and a whitespace-only one: only the empty
                // one is dropped.
                empty_draft(tl::enums::Peer::User(tl::types::PeerUser { user_id: 8 })),
                draft(
                    tl::enums::Peer::Chat(tl::types::PeerChat { chat_id: 5 }),
                    " ",
                ),
                // Duplicates are collapsed to the first entry.
                draft(
                    tl::enums::Peer::User(tl::types::PeerUser { user_id: 7 }),
                    "second",
                ),
            ],
            users: Vec::new(),
            chats: Vec::new(),
            date: 0,
            seq: 0,
        });
        assert_eq!(
            vec![
                (7i64, " hello ".to_string()),
                (-1_000_000_000_012i64, "channel draft".to_string()),
                (-5i64, " ".to_string()),
            ],
            drafts_from_updates(&updates, DRAFT_FETCH_LIMIT)
        );
        assert_eq!(
            vec![(7i64, " hello ".to_string())],
            drafts_from_updates(&updates, 1),
            "the fetch limit caps the result"
        );
    }

    #[test]
    fn draft_body_keeps_whitespace_and_caps_code_points() {
        assert_eq!("  x  ", draft_body("  x  "));
        assert_eq!("", draft_body(""));
        assert_eq!(
            DRAFT_MAX_CHARS,
            draft_body(&"ж".repeat(DRAFT_MAX_CHARS + 32))
                .chars()
                .count()
        );
    }

    #[test]
    fn poll_media_accepts_two_to_ten_options() {
        let media = input_poll_media(
            " Best option? ",
            &options(&[" One ", "Two"]),
            false,
            false,
            None,
        )
        .expect("valid poll");
        let grammers_client::tl::enums::InputMedia::Poll(poll) = media else {
            panic!("poll media expected");
        };
        let grammers_client::tl::enums::Poll::Poll(poll) = poll.poll;
        assert_eq!(poll.question, tl_text("Best option?"));
        assert_eq!(poll.answers.len(), 2);
        assert!(!poll.public_voters);
        assert!(!poll.multiple_choice);
        assert!(!poll.quiz);
    }

    #[test]
    fn quiz_records_the_correct_answer() {
        let media = input_poll_media("2 + 2?", &options(&["3", "4", "5"]), false, true, Some(1))
            .expect("valid quiz");
        let grammers_client::tl::enums::InputMedia::Poll(poll) = media else {
            panic!("poll media expected");
        };
        assert_eq!(poll.correct_answers, Some(vec![1]));
    }

    #[test]
    fn poll_metadata_maps_counts_and_the_chosen_answer() {
        use grammers_client::tl;
        let answer = |text: &str, option: &str| {
            tl::enums::PollAnswer::Answer(tl::types::PollAnswer {
                text: tl_text(text),
                option: option.as_bytes().to_vec(),
                media: None,
                added_by: None,
                date: None,
            })
        };
        let voters = |option: &str, count: i32, chosen: bool| {
            tl::enums::PollAnswerVoters::Voters(tl::types::PollAnswerVoters {
                chosen,
                correct: false,
                option: option.as_bytes().to_vec(),
                voters: Some(count),
                recent_voters: None,
            })
        };
        let poll = grammers_client::media::Poll {
            raw: tl::types::Poll {
                id: 9,
                closed: false,
                public_voters: false,
                multiple_choice: false,
                quiz: true,
                open_answers: false,
                revoting_disabled: false,
                shuffle_answers: false,
                hide_results_until_close: false,
                creator: false,
                subscribers_only: false,
                question: tl_text("2 + 2?"),
                answers: vec![answer("3", "0"), answer("4", "1")],
                close_period: None,
                close_date: None,
                countries_iso2: None,
                hash: 0,
            },
            raw_results: Box::new(tl::types::PollResults {
                min: false,
                has_unread_votes: false,
                can_view_stats: false,
                results: Some(vec![voters("0", 2, false), voters("1", 5, true)]),
                total_voters: Some(7),
                recent_voters: None,
                solution: None,
                solution_entities: None,
                solution_media: None,
            }),
        };
        let mapped = poll_metadata(&poll);
        assert_eq!(mapped.id, 9);
        assert_eq!(mapped.question, "2 + 2?");
        assert_eq!(mapped.options.len(), 2);
        assert_eq!(mapped.options[1].text, "4");
        assert_eq!(mapped.options[1].voters, 5);
        assert_eq!(mapped.total_voters, 7);
        assert_eq!(mapped.chosen, Some(1));
        assert!(mapped.quiz);
        assert!(!mapped.closed);
    }

    fn web_page_raw(
        webpage: grammers_client::tl::enums::WebPage,
    ) -> grammers_client::tl::enums::MessageMedia {
        use grammers_client::tl;
        tl::enums::MessageMedia::WebPage(tl::types::MessageMediaWebPage {
            force_large_media: false,
            force_small_media: false,
            manual: false,
            safe: false,
            webpage,
        })
    }

    fn web_page_media(webpage: grammers_client::tl::enums::WebPage) -> Media {
        Media::from_raw(web_page_raw(webpage)).expect("web page media")
    }

    fn populated_web_page() -> grammers_client::tl::enums::WebPage {
        use grammers_client::tl;
        tl::enums::WebPage::Page(tl::types::WebPage {
            has_large_media: true,
            video_cover_photo: false,
            id: 42,
            url: "https://example.com/story".into(),
            display_url: "example.com/story".into(),
            hash: 0,
            r#type: Some("article".into()),
            site_name: Some("Example".into()),
            title: Some("  Preview title  ".into()),
            description: Some("  Short description ".into()),
            photo: None,
            embed_url: None,
            embed_type: None,
            embed_width: None,
            embed_height: None,
            duration: None,
            author: None,
            document: None,
            cached_page: None,
            attributes: None,
        })
    }

    #[test]
    fn web_page_media_parses_the_preview_fields() {
        use grammers_client::tl;
        let media = web_page_media(populated_web_page());
        let preview = web_page_metadata(&media).expect("populated page");
        assert_eq!(Some("Preview title"), preview.title.as_deref());
        assert_eq!(Some("Short description"), preview.description.as_deref());
        assert_eq!(Some("https://example.com/story"), preview.url.as_deref());
        assert_eq!(Some("Example"), preview.site_name.as_deref());
        assert_eq!(Some("article"), preview.kind.as_deref());
        assert!(preview.has_large_media);
        // A web page is not downloadable media: the bubble stays a text bubble.
        assert!(media_metadata(&media).is_none());

        let empty = web_page_media(tl::enums::WebPage::Empty(tl::types::WebPageEmpty {
            id: 42,
            url: None,
        }));
        assert_eq!(
            None,
            web_page_metadata(&empty),
            "an empty page must not render a card"
        );
    }

    /// Raw `updateNewMessage` batches (channels, archived dialogs) build the
    /// remote row from TL directly; the preview must survive that path too.
    #[test]
    fn raw_message_carries_the_web_page_into_the_remote_row() {
        use grammers_client::tl;
        let raw = tl::enums::Message::Message(tl::types::Message {
            out: false,
            mentioned: false,
            media_unread: false,
            silent: false,
            post: false,
            from_scheduled: false,
            legacy: false,
            edit_hide: false,
            pinned: false,
            noforwards: false,
            invert_media: false,
            offline: false,
            video_processing_pending: false,
            paid_suggested_post_stars: false,
            paid_suggested_post_ton: false,
            id: 7,
            from_id: None,
            from_boosts_applied: None,
            from_rank: None,
            peer_id: tl::enums::Peer::User(tl::types::PeerUser { user_id: 7 }),
            saved_peer_id: None,
            fwd_from: None,
            via_bot_id: None,
            via_business_bot_id: None,
            guestchat_via_from: None,
            reply_to: None,
            date: 100,
            message: "https://example.com/story".into(),
            media: Some(web_page_raw(populated_web_page())),
            reply_markup: None,
            entities: None,
            views: None,
            forwards: None,
            replies: None,
            edit_date: None,
            post_author: None,
            grouped_id: None,
            reactions: None,
            restriction_reason: None,
            ttl_period: None,
            quick_reply_shortcut_id: None,
            effect: None,
            factcheck: None,
            report_delivery_until_date: None,
            paid_message_stars: None,
            suggested_post: None,
            schedule_repeat_period: None,
            summary_from_language: None,
            rich_message: None,
        });
        let remote = raw_remote_message(&raw, 10).expect("raw message maps");
        assert_eq!(None, remote.media);
        let preview = remote.web_page.expect("preview carried");
        assert_eq!(Some("Preview title"), preview.title.as_deref());
        assert_eq!(Some("https://example.com/story"), preview.url.as_deref());
        assert_eq!(Some("Example"), preview.site_name.as_deref());
        assert_eq!("https://example.com/story", remote.text);
    }

    #[test]
    fn media_fallback_text_renders_coordinates_only_without_text() {
        use grammers_client::tl;
        let geo = Media::Geo(grammers_client::media::Geo {
            raw: tl::types::GeoPoint {
                long: 37.62,
                lat: 55.75,
                access_hash: 0,
                accuracy_radius: None,
            },
        });
        assert_eq!(media_fallback_text("", Some(&geo)), "📍 55.75000, 37.62000");
        assert_eq!(media_fallback_text("caption", Some(&geo)), "caption");
        assert_eq!(media_fallback_text("", None), "");
    }

    fn game_media() -> grammers_client::tl::enums::MessageMedia {
        use grammers_client::tl;
        tl::enums::MessageMedia::Game(tl::types::MessageMediaGame {
            game: tl::enums::Game::Game(tl::types::Game {
                id: 1,
                access_hash: 2,
                short_name: "short".into(),
                title: "Game".into(),
                description: String::new(),
                photo: tl::enums::Photo::Empty(tl::types::PhotoEmpty { id: 3 }),
                document: None,
            }),
        })
    }

    fn document_media() -> grammers_client::tl::enums::MessageMedia {
        use grammers_client::tl;
        tl::enums::MessageMedia::Document(tl::types::MessageMediaDocument {
            nopremium: false,
            spoiler: false,
            video: true,
            round: false,
            voice: false,
            document: None,
            alt_documents: None,
            video_cover: None,
            video_timestamp: None,
            ttl_seconds: None,
        })
    }

    fn contact_media() -> grammers_client::tl::enums::MessageMedia {
        use grammers_client::tl;
        tl::enums::MessageMedia::Contact(tl::types::MessageMediaContact {
            phone_number: "+15551234567".into(),
            first_name: "Alice".into(),
            last_name: "Smith".into(),
            vcard: String::new(),
            user_id: 42,
        })
    }

    /// Every attachment this build cannot draw gets a short bracket label, so
    /// neither the bubble nor the dialog preview stays blank.
    #[test]
    fn unsupported_media_variants_map_to_labels() {
        use grammers_client::tl;
        let poll = tl::types::MessageMediaPoll {
            poll: tl::enums::Poll::Poll(tl::types::Poll {
                id: 1,
                closed: false,
                public_voters: false,
                multiple_choice: false,
                quiz: false,
                open_answers: false,
                revoting_disabled: false,
                shuffle_answers: false,
                hide_results_until_close: false,
                creator: false,
                subscribers_only: false,
                question: tl_text("Question"),
                answers: Vec::new(),
                close_period: None,
                close_date: None,
                countries_iso2: None,
                hash: 0,
            }),
            results: tl::enums::PollResults::Results(Box::new(tl::types::PollResults {
                min: false,
                has_unread_votes: false,
                can_view_stats: false,
                results: None,
                total_voters: None,
                recent_voters: None,
                solution: None,
                solution_entities: None,
                solution_media: None,
            })),
            attached_media: None,
        };
        let cases = vec![
            ("game", game_media(), Some("[game]")),
            (
                "invoice",
                tl::enums::MessageMedia::Invoice(Box::new(tl::types::MessageMediaInvoice {
                    shipping_address_requested: false,
                    test: false,
                    title: "Invoice".into(),
                    description: String::new(),
                    photo: None,
                    receipt_msg_id: None,
                    currency: "USD".into(),
                    total_amount: 100,
                    start_param: String::new(),
                    extended_media: None,
                })),
                Some("[invoice]"),
            ),
            (
                "story",
                tl::enums::MessageMedia::Story(Box::new(tl::types::MessageMediaStory {
                    via_mention: false,
                    peer: tl::enums::Peer::User(tl::types::PeerUser { user_id: 5 }),
                    id: 6,
                    story: None,
                })),
                Some("[story]"),
            ),
            (
                "giveaway",
                tl::enums::MessageMedia::Giveaway(tl::types::MessageMediaGiveaway {
                    only_new_subscribers: false,
                    winners_are_visible: false,
                    channels: vec![1],
                    countries_iso2: None,
                    prize_description: None,
                    quantity: 1,
                    months: None,
                    stars: None,
                    until_date: 0,
                }),
                Some("[giveaway]"),
            ),
            (
                "giveaway results",
                tl::enums::MessageMedia::GiveawayResults(tl::types::MessageMediaGiveawayResults {
                    only_new_subscribers: false,
                    refunded: false,
                    channel_id: 1,
                    additional_peers_count: None,
                    launch_msg_id: 2,
                    winners_count: 1,
                    unclaimed_count: 0,
                    winners: vec![3],
                    months: None,
                    stars: None,
                    prize_description: None,
                    until_date: 0,
                }),
                Some("[giveaway]"),
            ),
            (
                "paid media",
                tl::enums::MessageMedia::PaidMedia(tl::types::MessageMediaPaidMedia {
                    stars_amount: 10,
                    extended_media: Vec::new(),
                }),
                Some("[media]"),
            ),
            (
                "to-do",
                tl::enums::MessageMedia::ToDo(tl::types::MessageMediaToDo {
                    todo: tl::enums::TodoList::List(tl::types::TodoList {
                        others_can_append: false,
                        others_can_complete: false,
                        title: tl_text("Chores"),
                        list: Vec::new(),
                    }),
                    completions: None,
                }),
                Some("[to-do]"),
            ),
            (
                "video stream",
                tl::enums::MessageMedia::VideoStream(tl::types::MessageMediaVideoStream {
                    rtmp_stream: false,
                    call: tl::enums::InputGroupCall::Call(tl::types::InputGroupCall {
                        id: 1,
                        access_hash: 2,
                    }),
                }),
                Some("[video stream]"),
            ),
            (
                "widget",
                tl::enums::MessageMedia::Widget(tl::types::MessageMediaWidget {
                    is_copy: false,
                    can_query: true,
                    background_query: false,
                    width: 100,
                    height: 100,
                    payload: Vec::new(),
                    public_data: None,
                    public_data_hash: None,
                    chat_data: None,
                    widget_id: None,
                }),
                Some("[widget]"),
            ),
            (
                "unsupported",
                tl::enums::MessageMedia::Unsupported,
                Some("[media]"),
            ),
            (
                "geo live",
                tl::enums::MessageMedia::GeoLive(tl::types::MessageMediaGeoLive {
                    geo: geo_point(),
                    heading: None,
                    period: 900,
                    proximity_notification_radius: None,
                }),
                Some("[geo live]"),
            ),
        ];
        for (name, media, expected) in cases {
            assert_eq!(expected, unsupported_media_label(&media), "{name}");
        }

        // Attachments with a dedicated card must never receive a label:
        // photo, document (video/voice/video note/sticker share it), poll,
        // contact, dice, location and venue.
        let supported = vec![
            (
                "photo",
                tl::enums::MessageMedia::Photo(tl::types::MessageMediaPhoto {
                    spoiler: false,
                    live_photo: false,
                    photo: Some(tl::enums::Photo::Empty(tl::types::PhotoEmpty { id: 1 })),
                    ttl_seconds: None,
                    video: None,
                }),
            ),
            ("document", document_media()),
            ("poll", tl::enums::MessageMedia::Poll(Box::new(poll))),
            ("contact", contact_media()),
            (
                "dice",
                tl::enums::MessageMedia::Dice(tl::types::MessageMediaDice {
                    value: 4,
                    emoticon: "🎲".into(),
                    game_outcome: None,
                }),
            ),
            (
                "location",
                tl::enums::MessageMedia::Geo(tl::types::MessageMediaGeo { geo: geo_point() }),
            ),
            (
                "venue",
                tl::enums::MessageMedia::Venue(tl::types::MessageMediaVenue {
                    geo: geo_point(),
                    title: "Cafe".into(),
                    address: String::new(),
                    provider: String::new(),
                    venue_id: String::new(),
                    venue_type: String::new(),
                }),
            ),
            ("empty", tl::enums::MessageMedia::Empty),
        ];
        for (name, media) in supported {
            assert_eq!(None, unsupported_media_label(&media), "{name}");
        }
    }

    /// Text and caption always win; the label only fills a truly empty row.
    #[test]
    fn message_text_prefers_text_and_caption_over_the_label() {
        let game = game_media();
        assert_eq!("hello", message_text("hello", None, Some(&game)));
        assert_eq!("caption", message_text("caption", None, Some(&game)));
        assert_eq!("[game]", message_text("", None, Some(&game)));
        assert_eq!("", message_text("", None, None));
        // A readable media fallback beats the bracket label.
        let contact = Media::Contact(grammers_client::media::Contact {
            raw: grammers_client::tl::types::MessageMediaContact {
                phone_number: "+15551234567".into(),
                first_name: "Alice".into(),
                last_name: "Smith".into(),
                vcard: String::new(),
                user_id: 42,
            },
        });
        let contact_raw = contact_media();
        assert_eq!(
            "Alice Smith",
            message_text("", Some(&contact), Some(&contact_raw))
        );
        // Supported media keeps an empty text: its own card fills the bubble.
        assert_eq!("", message_text("", None, Some(&document_media())));
    }

    fn raw_message_with_media(
        text: &str,
        media: Option<grammers_client::tl::enums::MessageMedia>,
    ) -> grammers_client::tl::enums::Message {
        use grammers_client::tl;
        tl::enums::Message::Message(tl::types::Message {
            out: false,
            mentioned: false,
            media_unread: false,
            silent: false,
            post: false,
            from_scheduled: false,
            legacy: false,
            edit_hide: false,
            pinned: false,
            noforwards: false,
            invert_media: false,
            offline: false,
            video_processing_pending: false,
            paid_suggested_post_stars: false,
            paid_suggested_post_ton: false,
            id: 7,
            from_id: None,
            from_boosts_applied: None,
            from_rank: None,
            peer_id: tl::enums::Peer::User(tl::types::PeerUser { user_id: 7 }),
            saved_peer_id: None,
            fwd_from: None,
            via_bot_id: None,
            via_business_bot_id: None,
            guestchat_via_from: None,
            reply_to: None,
            date: 100,
            message: text.into(),
            media,
            reply_markup: None,
            entities: None,
            views: None,
            forwards: None,
            replies: None,
            edit_date: None,
            post_author: None,
            grouped_id: None,
            reactions: None,
            restriction_reason: None,
            ttl_period: None,
            quick_reply_shortcut_id: None,
            effect: None,
            factcheck: None,
            report_delivery_until_date: None,
            paid_message_stars: None,
            suggested_post: None,
            schedule_repeat_period: None,
            summary_from_language: None,
            rich_message: None,
        })
    }

    /// The raw update path (scheduled messages, channel batches) fills the
    /// empty row with the label and still keeps a real caption.
    #[test]
    fn raw_message_renders_a_label_for_unrenderable_media() {
        let raw = raw_message_with_media("", Some(game_media()));
        let remote = raw_remote_message(&raw, 10).expect("raw message maps");
        assert_eq!("[game]", remote.text);
        assert!(remote.media.is_none());

        let captioned = raw_message_with_media("my score", Some(game_media()));
        let remote = raw_remote_message(&captioned, 10).expect("raw message maps");
        assert_eq!("my score", remote.text);

        let service = grammers_client::tl::enums::Message::Service(
            grammers_client::tl::types::MessageService {
                out: false,
                mentioned: false,
                media_unread: false,
                reactions_are_possible: false,
                silent: false,
                post: false,
                legacy: false,
                id: 8,
                from_id: None,
                peer_id: grammers_client::tl::enums::Peer::User(
                    grammers_client::tl::types::PeerUser { user_id: 7 },
                ),
                saved_peer_id: None,
                reply_to: None,
                date: 100,
                action: grammers_client::tl::enums::MessageAction::Empty,
                reactions: None,
                ttl_period: None,
            },
        );
        assert!(raw_remote_message(&service, 10).is_none());
    }

    fn geo_point() -> grammers_client::tl::enums::GeoPoint {
        use grammers_client::tl;
        tl::enums::GeoPoint::Point(tl::types::GeoPoint {
            long: 37.62,
            lat: 55.75,
            access_hash: 0,
            accuracy_radius: None,
        })
    }

    /// Phone card: `messageMediaContact` keeps the trimmed name, number and the
    /// account id; the vCard body is not persisted.
    #[test]
    fn contact_media_parses_the_phone_card() {
        use grammers_client::tl;
        let media = Media::from_raw(tl::enums::MessageMedia::Contact(
            tl::types::MessageMediaContact {
                phone_number: " +15551234567 ".into(),
                first_name: " Alice ".into(),
                last_name: " Smith ".into(),
                vcard: String::new(),
                user_id: 42,
            },
        ))
        .expect("contact media");
        let contact = contact_metadata(&media).expect("phone card");
        assert_eq!("+15551234567", contact.phone);
        assert_eq!("Alice", contact.first_name);
        assert_eq!("Smith", contact.last_name);
        assert_eq!(42, contact.user_id);
        // A phone card is not downloadable media.
        assert!(media_metadata(&media).is_none());
        assert_eq!(media_fallback_text("", Some(&media)), "Alice Smith");
    }

    /// Dice: the emoticon and the rolled value survive the raw conversion, and
    /// the dialog preview shows `🎲 4`.
    #[test]
    fn dice_media_parses_the_throw() {
        use grammers_client::tl;
        let media = Media::from_raw(tl::enums::MessageMedia::Dice(tl::types::MessageMediaDice {
            value: 4,
            emoticon: "🎲".into(),
            game_outcome: None,
        }))
        .expect("dice media");
        let dice = dice_metadata(&media).expect("dice");
        assert_eq!("🎲", dice.emoticon);
        assert_eq!(4, dice.value);
        assert!(media_metadata(&media).is_none());
        assert_eq!(media_fallback_text("", Some(&media)), "🎲 4");
    }

    /// Both `messageMediaGeo` (bare pin) and `messageMediaVenue` (named place)
    /// map to the same static location; only the venue carries title/address.
    #[test]
    fn geo_and_venue_media_parse_the_place() {
        use grammers_client::tl;
        let pin = Media::from_raw(tl::enums::MessageMedia::Geo(tl::types::MessageMediaGeo {
            geo: geo_point(),
        }))
        .expect("geo media");
        let pin = geo_metadata(&pin).expect("pin");
        assert!((pin.lat - 55.75).abs() < f64::EPSILON);
        assert!((pin.long - 37.62).abs() < f64::EPSILON);
        assert_eq!(None, pin.title);
        assert_eq!(None, pin.address);

        let venue_media = Media::from_raw(tl::enums::MessageMedia::Venue(
            tl::types::MessageMediaVenue {
                geo: geo_point(),
                title: " Cafe ".into(),
                address: " Main street 1 ".into(),
                provider: "foursquare".into(),
                venue_id: "1".into(),
                venue_type: "cafe".into(),
            },
        ))
        .expect("venue media");
        let venue = geo_metadata(&venue_media).expect("venue");
        assert_eq!(Some("Cafe"), venue.title.as_deref());
        assert_eq!(Some("Main street 1"), venue.address.as_deref());
        assert!((venue.lat - 55.75).abs() < f64::EPSILON);
        assert_eq!("Cafe", media_fallback_text("", Some(&venue_media)));
    }

    #[test]
    fn empty_contact_and_geo_do_not_render_cards() {
        use grammers_client::tl;
        let blank = Media::from_raw(tl::enums::MessageMedia::Contact(
            tl::types::MessageMediaContact {
                phone_number: " ".into(),
                first_name: String::new(),
                last_name: String::new(),
                vcard: String::new(),
                user_id: 0,
            },
        ))
        .expect("contact media");
        assert_eq!(None, contact_metadata(&blank));

        let no_point = Media::from_raw(tl::enums::MessageMedia::Geo(tl::types::MessageMediaGeo {
            geo: tl::enums::GeoPoint::Empty,
        }));
        assert!(no_point.is_none(), "an empty geo point is not a location");
    }

    /// Raw `updateNewMessage` batches build the row from TL directly; the dice
    /// must reach the remote row from that path too.
    #[test]
    fn raw_message_carries_the_dice_into_the_remote_row() {
        use grammers_client::tl;
        let raw = tl::enums::Message::Message(tl::types::Message {
            out: false,
            mentioned: false,
            media_unread: false,
            silent: false,
            post: false,
            from_scheduled: false,
            legacy: false,
            edit_hide: false,
            pinned: false,
            noforwards: false,
            invert_media: false,
            offline: false,
            video_processing_pending: false,
            paid_suggested_post_stars: false,
            paid_suggested_post_ton: false,
            id: 8,
            from_id: None,
            from_boosts_applied: None,
            from_rank: None,
            peer_id: tl::enums::Peer::User(tl::types::PeerUser { user_id: 7 }),
            saved_peer_id: None,
            fwd_from: None,
            via_bot_id: None,
            via_business_bot_id: None,
            guestchat_via_from: None,
            reply_to: None,
            date: 100,
            message: String::new(),
            media: Some(tl::enums::MessageMedia::Dice(tl::types::MessageMediaDice {
                value: 6,
                emoticon: "🎲".into(),
                game_outcome: None,
            })),
            reply_markup: None,
            entities: None,
            views: None,
            forwards: None,
            replies: None,
            edit_date: None,
            post_author: None,
            grouped_id: None,
            reactions: None,
            restriction_reason: None,
            ttl_period: None,
            quick_reply_shortcut_id: None,
            effect: None,
            factcheck: None,
            report_delivery_until_date: None,
            paid_message_stars: None,
            suggested_post: None,
            schedule_repeat_period: None,
            summary_from_language: None,
            rich_message: None,
        });
        let remote = raw_remote_message(&raw, 10).expect("raw message maps");
        assert_eq!(Some(6), remote.dice.map(|dice| dice.value));
        assert_eq!(None, remote.contact);
        assert_eq!(None, remote.location);
        assert_eq!("🎲 6", remote.text);
    }

    #[test]
    fn poll_validation_rejects_invalid_input() {
        assert!(input_poll_media("", &options(&["a", "b"]), false, false, None).is_err());
        assert!(input_poll_media("q", &options(&["a"]), false, false, None).is_err());
        assert!(input_poll_media(
            "q",
            &options(&["a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k"]),
            false,
            false,
            None,
        )
        .is_err());
        assert!(input_poll_media("q", &options(&["a", " "]), false, false, None).is_err());
        assert!(input_poll_media("q", &options(&["a", "b"]), true, true, None).is_err());
        assert!(input_poll_media("q", &options(&["a", "b"]), false, true, Some(2)).is_err());
    }

    #[test]
    fn contact_phone_drops_formatting_and_keeps_the_leading_plus() {
        assert_eq!(
            "+79991234567",
            normalize_contact_phone(" +7 (999) 123-45-67 ").unwrap()
        );
        assert_eq!(
            "5551234567",
            normalize_contact_phone("555-123-4567").unwrap()
        );
        assert_eq!(
            "9991234567",
            normalize_contact_phone(" 999 123 45 67 ").unwrap()
        );
        assert!(normalize_contact_phone("").is_err());
        assert!(normalize_contact_phone("   ").is_err());
        assert!(normalize_contact_phone("+").is_err());
        assert!(normalize_contact_phone("12").is_err());
        assert!(normalize_contact_phone("+12").is_err());
        assert!(normalize_contact_phone("12+3456").is_err());
        assert!(normalize_contact_phone("+7 999 abc 45 67").is_err());
        assert!(normalize_contact_phone("+799912345671234567890").is_err());
    }

    #[test]
    fn contact_names_are_trimmed_and_need_one_part() {
        assert_eq!(
            ("Ivan".to_string(), "Petrov".to_string()),
            contact_names("  Ivan ", " Petrov  ").unwrap()
        );
        assert_eq!(
            ("Ivan".to_string(), String::new()),
            contact_names("Ivan", "   ").unwrap()
        );
        assert_eq!(
            (String::new(), "Petrov".to_string()),
            contact_names("   ", "Petrov").unwrap()
        );
        assert!(contact_names("  ", "  ").is_err());
        let long = "ж".repeat(65);
        assert!(contact_names(&long, "").is_err());
        assert!(contact_names("", &long).is_err());
        assert_eq!(
            ("ж".repeat(64), String::new()),
            contact_names(&"ж".repeat(64), "").unwrap()
        );
    }

    #[test]
    fn contact_media_serialises_the_card() {
        use grammers_client::tl;

        let media = input_contact_media(" +7 (999) 123-45-67 ", " Ivan ", " Petrov ")
            .expect("valid contact");
        let tl::enums::InputMedia::Contact(contact) = &media else {
            panic!("contact media expected");
        };
        assert_eq!("+79991234567", contact.phone_number);
        assert_eq!("Ivan", contact.first_name);
        assert_eq!("Petrov", contact.last_name);
        assert!(contact.vcard.is_empty());

        let bytes = tl_bytes(&media);
        assert_eq!(
            0xF8AB_7DFBu32.to_le_bytes(),
            bytes[..4],
            "inputMediaContact constructor id"
        );
        assert!(bytes.windows(4).any(|window| window == "Ivan".as_bytes()));
        assert!(bytes.windows(6).any(|window| window == "Petrov".as_bytes()));
    }

    #[test]
    fn channel_post_rights_follow_membership_and_admin_flags() {
        use grammers_client::tl;

        let admin = |post_messages: bool| {
            tl::enums::ChannelParticipant::Admin(tl::types::ChannelParticipantAdmin {
                can_edit: false,
                is_self: false,
                user_id: 1,
                inviter_id: None,
                promoted_by: 1,
                date: 0,
                admin_rights: tl::enums::ChatAdminRights::Rights(tl::types::ChatAdminRights {
                    change_info: false,
                    post_messages,
                    edit_messages: false,
                    delete_messages: false,
                    ban_users: false,
                    invite_users: false,
                    pin_messages: false,
                    add_admins: false,
                    anonymous: false,
                    manage_call: false,
                    other: false,
                    manage_topics: false,
                    post_stories: false,
                    edit_stories: false,
                    delete_stories: false,
                    manage_direct_messages: false,
                    manage_ranks: false,
                    manage_linked_peers: false,
                    manage_welcome_messages: false,
                }),
                rank: None,
            })
        };
        let self_member = || {
            tl::enums::ChannelParticipant::ParticipantSelf(tl::types::ChannelParticipantSelf {
                via_request: false,
                user_id: 1,
                inviter_id: 2,
                date: 0,
                subscription_until_date: None,
                rank: None,
            })
        };
        let creator = || {
            tl::enums::ChannelParticipant::Creator(tl::types::ChannelParticipantCreator {
                user_id: 1,
                admin_rights: tl::enums::ChatAdminRights::Rights(tl::types::ChatAdminRights {
                    change_info: true,
                    post_messages: false,
                    edit_messages: true,
                    delete_messages: true,
                    ban_users: true,
                    invite_users: true,
                    pin_messages: true,
                    add_admins: true,
                    anonymous: false,
                    manage_call: false,
                    other: false,
                    manage_topics: false,
                    post_stories: true,
                    edit_stories: true,
                    delete_stories: true,
                    manage_direct_messages: false,
                    manage_ranks: false,
                    manage_linked_peers: false,
                    manage_welcome_messages: false,
                }),
                rank: None,
            })
        };

        // Subscribers may not post in broadcast channels, even without a mute.
        assert!(!channel_can_post(&self_member(), true, false));
        // Megagroup members may post unless the group mutes them by default.
        assert!(channel_can_post(&self_member(), false, false));
        assert!(!channel_can_post(&self_member(), false, true));
        // Admins post only with the explicit right; the owner always posts.
        assert!(channel_can_post(&admin(true), true, false));
        assert!(!channel_can_post(&admin(false), true, false));
        assert!(channel_can_post(&creator(), true, true));
    }

    #[test]
    fn album_validation_accepts_two_to_ten_files() {
        let paths = |count: usize| -> Vec<PathBuf> {
            (0..count)
                .map(|index| PathBuf::from(format!("photo-{index}.jpg")))
                .collect()
        };
        assert!(validate_album(&paths(2)).is_ok());
        assert!(validate_album(&paths(10)).is_ok());
        assert!(validate_album(&paths(1)).is_err());
        assert!(validate_album(&paths(11)).is_err());
    }

    #[test]
    fn channel_participant_user_ids_cover_member_variants() {
        use grammers_client::tl;
        let member = tl::enums::ChannelParticipant::Participant(tl::types::ChannelParticipant {
            user_id: 42,
            date: 0,
            subscription_until_date: None,
            rank: None,
        });
        assert_eq!(channel_participant_user_id(&member), Some(42));
        let left = tl::enums::ChannelParticipant::Left(tl::types::ChannelParticipantLeft {
            peer: tl::enums::Peer::User(tl::types::PeerUser { user_id: 7 }),
        });
        assert_eq!(channel_participant_user_id(&left), Some(7));
    }

    #[test]
    fn empty_users_never_reach_the_member_list() {
        use grammers_client::tl;
        let users = vec![tl::enums::User::Empty(tl::types::UserEmpty { id: 9 })];
        assert!(participant_users(users).is_empty());
        assert!(
            remote_participant_from_peer(&tl::enums::User::Empty(tl::types::UserEmpty { id: 9 }))
                .is_none()
        );
    }

    fn tl_text(value: &str) -> grammers_client::tl::enums::TextWithEntities {
        use grammers_client::tl;
        tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
            text: value.to_string(),
            entities: Vec::new(),
        })
    }

    #[test]
    fn basic_group_roles_map_to_admin_flag() {
        use grammers_client::tl;
        let creator = tl::enums::ChatParticipant::Creator(tl::types::ChatParticipantCreator {
            user_id: 1,
            rank: None,
        });
        let admin = tl::enums::ChatParticipant::Admin(tl::types::ChatParticipantAdmin {
            user_id: 2,
            inviter_id: 1,
            date: 10,
            rank: None,
        });
        let member = tl::enums::ChatParticipant::Participant(tl::types::ChatParticipant {
            user_id: 3,
            inviter_id: 1,
            date: 10,
            rank: None,
        });

        assert!(basic_group_participant_is_admin(&creator));
        assert!(basic_group_participant_is_admin(&admin));
        assert!(!basic_group_participant_is_admin(&member));
    }

    #[test]
    fn qr_payload_is_url_safe_base64_without_padding() {
        assert_eq!(qr_login_url(&[0x01, 0x02, 0x03]), "tg://login?token=AQID");
        // 0xfb 0xff maps to '-' and '_' in the URL-safe alphabet, never '+' '/'.
        assert_eq!(qr_login_url(&[0xfb, 0xff]), "tg://login?token=-_8");
    }

    #[test]
    fn qr_session_refresh_uses_the_five_second_margin() {
        let session = QrSession::new(7, vec![1, 2], 1_000, Vec::new());
        assert_eq!(session.refresh_at(), 995);
        assert!(session.is_fresh(994));
        assert!(session.should_refresh(995));
        assert_eq!(session.random_id(), 7);
    }

    fn banned_rights(
        send_messages: bool,
        send_media: bool,
        send_polls: bool,
    ) -> grammers_client::tl::types::ChatBannedRights {
        use grammers_client::tl;
        tl::types::ChatBannedRights {
            view_messages: false,
            send_messages,
            send_media,
            send_stickers: false,
            send_gifs: false,
            send_games: false,
            send_inline: false,
            embed_links: false,
            send_polls,
            change_info: false,
            invite_users: false,
            pin_messages: false,
            manage_topics: false,
            send_photos: false,
            send_videos: false,
            send_roundvideos: false,
            send_audios: false,
            send_voices: false,
            send_docs: false,
            send_plain: false,
            edit_rank: false,
            send_reactions: false,
            manage_linked_peers: false,
            until_date: 0,
        }
    }

    fn raw_message_from(
        from_id: Option<grammers_client::tl::enums::Peer>,
        peer_id: grammers_client::tl::enums::Peer,
    ) -> grammers_client::tl::types::Message {
        use grammers_client::tl;
        tl::types::Message {
            out: false,
            mentioned: false,
            media_unread: false,
            silent: false,
            post: false,
            from_scheduled: false,
            legacy: false,
            edit_hide: false,
            pinned: false,
            noforwards: false,
            invert_media: false,
            offline: false,
            video_processing_pending: false,
            paid_suggested_post_stars: false,
            paid_suggested_post_ton: false,
            id: 1,
            from_id,
            from_boosts_applied: None,
            from_rank: None,
            peer_id,
            saved_peer_id: None,
            fwd_from: None,
            via_bot_id: None,
            via_business_bot_id: None,
            guestchat_via_from: None,
            reply_to: None,
            date: 100,
            message: String::new(),
            media: None,
            reply_markup: None,
            entities: None,
            views: None,
            forwards: None,
            replies: None,
            edit_date: None,
            post_author: None,
            grouped_id: None,
            reactions: None,
            restriction_reason: None,
            ttl_period: None,
            quick_reply_shortcut_id: None,
            effect: None,
            factcheck: None,
            report_delivery_until_date: None,
            paid_message_stars: None,
            suggested_post: None,
            schedule_repeat_period: None,
            summary_from_language: None,
            rich_message: None,
        }
    }

    /// Telegram publishes an anonymous admin post as `from_id = the group's
    /// channel peer`; a normal member keeps their user peer. Both cases come
    /// from raw TL fixtures, the same shape the update/history paths consume.
    #[test]
    fn anonymous_admin_is_derived_from_the_chat_peer() {
        use grammers_client::tl;
        let chat_id = -(1_000_000_000_000 + 1234);
        let channel_peer = || tl::enums::Peer::Channel(tl::types::PeerChannel { channel_id: 1234 });
        let user_peer = || tl::enums::Peer::User(tl::types::PeerUser { user_id: 77 });

        let group_post = raw_message_from(Some(channel_peer()), channel_peer());
        assert!(raw_message_is_anonymous_admin(&group_post, chat_id));

        // A broadcast channel post also carries the channel as its author, but
        // the `post` flag means it is not an anonymous group administrator.
        let mut channel_post = raw_message_from(Some(channel_peer()), channel_peer());
        channel_post.post = true;
        assert!(!raw_message_is_anonymous_admin(&channel_post, chat_id));

        let person = raw_message_from(Some(user_peer()), channel_peer());
        assert!(!raw_message_is_anonymous_admin(&person, chat_id));
        // A post from another group's channel is not this chat's author.
        let other_channel = || tl::enums::Peer::Channel(tl::types::PeerChannel { channel_id: 999 });
        let other_group_post = raw_message_from(Some(other_channel()), channel_peer());
        assert!(!raw_message_is_anonymous_admin(&other_group_post, chat_id));
    }

    #[test]
    fn member_permissions_follow_default_banned_rights() {
        use grammers_client::tl;
        let open = tl::enums::ChatBannedRights::Rights(banned_rights(false, false, false));
        assert_eq!(member_permissions(Some(&open)), (true, true, true));

        let muted = tl::enums::ChatBannedRights::Rights(banned_rights(true, true, true));
        assert_eq!(member_permissions(Some(&muted)), (false, false, false));

        // Media and polls are separate bans; text stays allowed.
        let no_media = tl::enums::ChatBannedRights::Rights(banned_rights(false, true, true));
        assert_eq!(member_permissions(Some(&no_media)), (true, false, false));

        // No default block means every ordinary action is allowed.
        assert_eq!(member_permissions(None), (true, true, true));
    }

    fn test_member() -> grammers_client::tl::enums::ChannelParticipant {
        use grammers_client::tl;
        tl::enums::ChannelParticipant::Participant(tl::types::ChannelParticipant {
            user_id: 1,
            date: 0,
            subscription_until_date: None,
            rank: None,
        })
    }

    fn test_admin(post_messages: bool) -> grammers_client::tl::enums::ChannelParticipant {
        use grammers_client::tl;
        tl::enums::ChannelParticipant::Admin(tl::types::ChannelParticipantAdmin {
            can_edit: false,
            is_self: false,
            user_id: 1,
            inviter_id: None,
            promoted_by: 1,
            date: 0,
            admin_rights: tl::enums::ChatAdminRights::Rights(tl::types::ChatAdminRights {
                change_info: true,
                post_messages,
                edit_messages: true,
                delete_messages: true,
                ban_users: true,
                invite_users: true,
                pin_messages: true,
                add_admins: false,
                anonymous: false,
                manage_call: false,
                other: false,
                manage_topics: true,
                post_stories: false,
                edit_stories: false,
                delete_stories: false,
                manage_direct_messages: false,
                manage_ranks: false,
                manage_linked_peers: false,
                manage_welcome_messages: false,
            }),
            rank: None,
        })
    }

    fn test_creator() -> grammers_client::tl::enums::ChannelParticipant {
        use grammers_client::tl;
        tl::enums::ChannelParticipant::Creator(tl::types::ChannelParticipantCreator {
            user_id: 1,
            admin_rights: tl::enums::ChatAdminRights::Rights(tl::types::ChatAdminRights {
                change_info: true,
                post_messages: false,
                edit_messages: true,
                delete_messages: true,
                ban_users: true,
                invite_users: true,
                pin_messages: true,
                add_admins: true,
                anonymous: false,
                manage_call: false,
                other: false,
                manage_topics: true,
                post_stories: false,
                edit_stories: false,
                delete_stories: false,
                manage_direct_messages: false,
                manage_ranks: false,
                manage_linked_peers: false,
                manage_welcome_messages: false,
            }),
            rank: None,
        })
    }

    #[test]
    fn group_permissions_combine_defaults_and_role() {
        use grammers_client::tl;
        let open = tl::enums::ChatBannedRights::Rights(banned_rights(false, false, false));
        let muted = tl::enums::ChatBannedRights::Rights(banned_rights(true, true, true));

        // Ordinary megagroup member: the default block decides.
        assert_eq!(
            group_permissions_for_participant(&test_member(), false, Some(&open)),
            RemoteGroupPermissions {
                can_post: true,
                can_send_media: true,
                can_create_polls: true,
                is_admin: false,
            }
        );
        assert_eq!(
            group_permissions_for_participant(&test_member(), false, Some(&muted)),
            RemoteGroupPermissions {
                can_post: false,
                can_send_media: false,
                can_create_polls: false,
                is_admin: false,
            }
        );
        // A subscriber of a broadcast channel never posts, mute or not.
        let subscriber = group_permissions_for_participant(&test_member(), true, Some(&open));
        assert!(!subscriber.can_post && !subscriber.can_send_media && !subscriber.can_create_polls);
        assert!(!subscriber.is_admin);

        // The flags describe ordinary members even when the account is an
        // admin: roles are reported separately, never mixed into the defaults.
        let megagroup_admin =
            group_permissions_for_participant(&test_admin(false), false, Some(&muted));
        assert!(!megagroup_admin.can_post);
        assert!(megagroup_admin.is_admin);
        let broadcast_admin = group_permissions_for_participant(&test_admin(true), true, None);
        assert!(!broadcast_admin.can_post);
        assert!(broadcast_admin.is_admin);

        // The owner is flagged as admin and sees the member defaults untouched.
        let owner = group_permissions_for_participant(&test_creator(), false, Some(&open));
        assert!(owner.can_post && owner.can_send_media && owner.can_create_polls);
        assert!(owner.is_admin);
        let muted_owner = group_permissions_for_participant(&test_creator(), false, Some(&muted));
        assert!(!muted_owner.can_post);
        assert!(muted_owner.is_admin);
    }

    /// Raw user fixture for the importer and admin-log report tests.
    fn report_user(
        id: i64,
        first: &str,
        last: &str,
        username: Option<&str>,
    ) -> grammers_client::tl::enums::User {
        use grammers_client::tl;
        tl::enums::User::User(tl::types::User {
            is_self: false,
            contact: false,
            mutual_contact: false,
            deleted: false,
            bot: false,
            bot_chat_history: false,
            bot_nochats: false,
            verified: false,
            restricted: false,
            min: false,
            bot_inline_geo: false,
            support: false,
            scam: false,
            apply_min_photo: false,
            fake: false,
            bot_attach_menu: false,
            premium: false,
            attach_menu_enabled: false,
            bot_can_edit: false,
            close_friend: false,
            stories_hidden: false,
            stories_unavailable: false,
            contact_require_premium: false,
            bot_business: false,
            bot_has_main_app: false,
            bot_forum_view: false,
            bot_forum_can_manage_topics: false,
            bot_can_manage_bots: false,
            bot_guestchat: false,
            bot_guard: false,
            bot_forum_sidebar: false,
            id,
            access_hash: Some(1_000 + id),
            first_name: Some(first.to_string()),
            last_name: Some(last.to_string()),
            username: username.map(str::to_string),
            phone: None,
            photo: None,
            status: None,
            bot_info_version: None,
            restriction_reason: None,
            bot_inline_placeholder: None,
            lang_code: None,
            emoji_status: None,
            usernames: None,
            stories_max_id: None,
            color: None,
            profile_color: None,
            bot_active_users: None,
            bot_verification_icon: None,
            send_paid_messages_stars: None,
            linked_community_id: None,
        })
    }

    fn importer(
        user_id: i64,
        date: i32,
        about: Option<&str>,
    ) -> grammers_client::tl::enums::ChatInviteImporter {
        use grammers_client::tl;
        tl::enums::ChatInviteImporter::Importer(tl::types::ChatInviteImporter {
            requested: true,
            via_chatlist: false,
            user_id,
            date,
            about: about.map(str::to_string),
            approved_by: None,
        })
    }

    /// Exported invite fixture for the link-list tests.
    fn exported_invite(
        link: &str,
        title: Option<&str>,
        revoked: bool,
        admin_id: i64,
        usage: Option<i32>,
        usage_limit: Option<i32>,
        expire_date: Option<i32>,
    ) -> grammers_client::tl::enums::ExportedChatInvite {
        use grammers_client::tl;
        tl::enums::ExportedChatInvite::ChatInviteExported(tl::types::ChatInviteExported {
            revoked,
            permanent: false,
            request_needed: false,
            link: link.to_string(),
            admin_id,
            date: 1_700_000_000,
            start_date: None,
            expire_date,
            usage_limit,
            usage,
            requested: None,
            subscription_expired: None,
            title: title.map(str::to_string),
            subscription_pricing: None,
        })
    }

    fn log_event(
        id: i64,
        date: i32,
        user_id: i64,
        action: grammers_client::tl::enums::ChannelAdminLogEventAction,
    ) -> grammers_client::tl::enums::ChannelAdminLogEvent {
        use grammers_client::tl;
        tl::enums::ChannelAdminLogEvent::Event(tl::types::ChannelAdminLogEvent {
            id,
            date,
            user_id,
            action,
        })
    }

    #[test]
    fn join_request_report_keeps_names_usernames_and_optional_bio() {
        let users = participant_users(vec![
            report_user(7, "Ann", "Lee", Some("ann")),
            report_user(8, "", "", None),
        ]);
        let importers = vec![
            importer(7, 1_700_000_000, Some("  Please add me  ")),
            importer(8, 1_700_000_100, None),
            // A blank bio is the same as no bio at all.
            importer(9, 1_700_000_200, Some("   ")),
        ];

        let rows = join_requests_from_report(&importers, &users);

        assert_eq!(3, rows.len());
        assert_eq!(
            RemoteJoinRequest {
                user_id: 7,
                name: "Ann Lee".to_string(),
                username: Some("ann".to_string()),
                date: 1_700_000_000,
                bio: Some("Please add me".to_string()),
            },
            rows[0]
        );
        // A user with no name still gets a stable fallback; no bio stays empty.
        assert_eq!("User 8", rows[1].name);
        assert_eq!(None, rows[1].username);
        assert_eq!(None, rows[1].bio);
        // A user missing from the report users list keeps the request visible.
        assert_eq!(9, rows[2].user_id);
        assert_eq!("User 9", rows[2].name);
        assert_eq!(None, rows[2].bio);
        assert_eq!(1_700_000_200, rows[2].date);
    }

    #[test]
    fn exported_invite_report_maps_titles_limits_and_creator() {
        let users = participant_users(vec![report_user(5, "Bob", "Stone", Some("bob"))]);
        let invites = vec![
            exported_invite(
                "https://t.me/+active",
                Some("  Launch  "),
                false,
                5,
                Some(3),
                Some(10),
                Some(1_800_000_000),
            ),
            exported_invite("https://t.me/+revoked", None, true, 5, None, Some(0), None),
            // A creator that the report did not resolve keeps the row.
            exported_invite(
                "https://t.me/+orphan",
                Some("   "),
                false,
                99,
                None,
                None,
                None,
            ),
        ];

        let rows = invite_links_from_report(&invites, &users);

        assert_eq!(3, rows.len());
        assert_eq!("https://t.me/+active", rows[0].link);
        assert_eq!(Some("Launch".to_string()), rows[0].title);
        assert!(!rows[0].revoked);
        assert_eq!(3, rows[0].usage);
        assert_eq!(Some(10), rows[0].limit);
        assert_eq!(Some(1_800_000_000), rows[0].expire_date);
        assert_eq!(Some("Bob Stone".to_string()), rows[0].created_by);

        // Revoked links are kept for administrators; zero means unlimited.
        assert!(rows[1].revoked);
        assert_eq!(None, rows[1].title);
        assert_eq!(0, rows[1].usage);
        assert_eq!(None, rows[1].limit);
        assert_eq!(None, rows[1].expire_date);

        // A blank title is no title, and a missing creator is `None`.
        assert_eq!(None, rows[2].title);
        assert_eq!(None, rows[2].created_by);
    }

    #[test]
    fn export_chat_invite_serializes_title_expiry_and_limit() {
        use grammers_client::tl;
        use grammers_client::tl::{Deserializable, Identifiable, Serializable};

        let request = export_invite_request(
            tl::enums::InputPeer::Chat(tl::types::InputPeerChat { chat_id: 42 }),
            Some("Launch".to_string()),
            Some(1_800_000_000),
            Some(25),
        );
        let mut bytes = Vec::new();
        request.serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        let word = |offset: usize| {
            u32::from_le_bytes([
                bytes[offset],
                bytes[offset + 1],
                bytes[offset + 2],
                bytes[offset + 3],
            ])
        };
        assert_eq!(
            word(0),
            tl::functions::messages::ExportChatInvite::CONSTRUCTOR_ID
        );
        // title (16) + usage limit (2) + expiry (1) are all present.
        assert_eq!(word(4), 19);
        assert_eq!(word(8), tl::types::InputPeerChat::CONSTRUCTOR_ID);
        assert_eq!(&bytes[12..20], 42i64.to_le_bytes().as_slice());
        assert_eq!(&bytes[20..24], 1_800_000_000i32.to_le_bytes().as_slice());
        assert_eq!(&bytes[24..28], 25i32.to_le_bytes().as_slice());

        // Round-trip through the generated parser: the same fields come back.
        let mut cursor = tl::deserialize::Cursor::from_slice(&bytes[4..]);
        let parsed =
            <tl::functions::messages::ExportChatInvite as Deserializable>::deserialize(&mut cursor)
                .unwrap();
        assert_eq!(Some(1_800_000_000), parsed.expire_date);
        assert_eq!(Some(25), parsed.usage_limit);
        assert_eq!(Some("Launch".to_string()), parsed.title);
        assert!(!parsed.legacy_revoke_permanent);
        assert!(!parsed.request_needed);
    }

    #[test]
    fn admin_log_report_maps_actor_action_and_date() {
        use grammers_client::tl;
        let users = participant_users(vec![report_user(5, "Bob", "Stone", Some("bob"))]);
        let events = vec![
            log_event(
                900,
                1_700_000_000,
                5,
                tl::enums::ChannelAdminLogEventAction::ParticipantJoin,
            ),
            log_event(
                901,
                1_700_000_100,
                5,
                tl::enums::ChannelAdminLogEventAction::ChangeTitle(
                    tl::types::ChannelAdminLogEventActionChangeTitle {
                        prev_value: "Old".to_string(),
                        new_value: "New".to_string(),
                    },
                ),
            ),
            // Events without an actor (user_id 0) keep an empty name.
            log_event(
                902,
                1_700_000_200,
                0,
                tl::enums::ChannelAdminLogEventAction::ParticipantLeave,
            ),
        ];

        let rows = admin_log_entries_from_report(&events, &users);

        assert_eq!(
            RemoteAdminLogEntry {
                id: 900,
                user_name: "Bob Stone".to_string(),
                action: "participant_join".to_string(),
                date: 1_700_000_000,
            },
            rows[0]
        );
        assert_eq!("change_title", rows[1].action);
        assert_eq!("Bob Stone", rows[1].user_name);
        assert_eq!(1_700_000_100, rows[1].date);
        assert_eq!("participant_leave", rows[2].action);
        assert_eq!("", rows[2].user_name);
    }

    #[test]
    fn admin_log_action_type_is_stable_snake_case() {
        use grammers_client::tl;
        use tl::enums::ChannelAdminLogEventAction as Action;

        assert_eq!(
            "participant_join",
            admin_log_action_type(&Action::ParticipantJoin)
        );
        assert_eq!(
            "participant_join_by_request",
            admin_log_action_type(&Action::ParticipantJoinByRequest(
                tl::types::ChannelAdminLogEventActionParticipantJoinByRequest {
                    invite: tl::enums::ExportedChatInvite::ChatInvitePublicJoinRequests,
                    approved_by: 5,
                },
            ))
        );
        assert_eq!(
            "toggle_slow_mode",
            admin_log_action_type(&Action::ToggleSlowMode(
                tl::types::ChannelAdminLogEventActionToggleSlowMode {
                    prev_value: 0,
                    new_value: 30,
                },
            ))
        );
        assert_eq!(
            "delete_message",
            admin_log_action_type(&Action::DeleteMessage(
                tl::types::ChannelAdminLogEventActionDeleteMessage {
                    message: tl::enums::Message::Empty(tl::types::MessageEmpty {
                        id: 1,
                        peer_id: None,
                    }),
                },
            ))
        );
    }

    /// Captured-looking `dialogFilter` fixture: a work folder with a custom
    /// photo, one included channel, one excluded user and a group switch.
    fn folder_filter_fixture() -> grammers_client::tl::types::DialogFilter {
        use grammers_client::tl;
        tl::types::DialogFilter {
            contacts: false,
            non_contacts: false,
            groups: true,
            broadcasts: true,
            bots: false,
            exclude_muted: true,
            exclude_read: false,
            exclude_archived: true,
            title_noanimate: false,
            id: 2,
            title: tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
                text: "Работа".into(),
                entities: Vec::new(),
            }),
            emoticon: Some("💼".into()),
            color: Some(0x1f_7a_5a),
            pinned_peers: vec![
                tl::enums::InputPeer::User(tl::types::InputPeerUser {
                    user_id: 11,
                    access_hash: 0,
                }),
                tl::enums::InputPeer::Channel(tl::types::InputPeerChannel {
                    channel_id: 222,
                    access_hash: 0,
                }),
            ],
            include_peers: vec![tl::enums::InputPeer::Channel(tl::types::InputPeerChannel {
                channel_id: 222,
                access_hash: 0,
            })],
            exclude_peers: vec![tl::enums::InputPeer::Chat(tl::types::InputPeerChat {
                chat_id: 333,
            })],
        }
    }

    #[test]
    fn a_wire_filter_fixture_parses_into_a_folder() {
        use grammers_client::tl::{Deserializable, Serializable};
        let fixture = tl::enums::DialogFilter::Filter(folder_filter_fixture());
        let mut bytes = Vec::new();
        fixture.serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        let mut cursor = tl::deserialize::Cursor::from_slice(&bytes);
        let parsed = <tl::enums::DialogFilter as Deserializable>::deserialize(&mut cursor).unwrap();
        let tl::enums::DialogFilter::Filter(parsed) = parsed else {
            panic!("fixture is a plain dialog filter");
        };
        let folder = remote_folder_from_filter(3, &parsed);
        assert_eq!(folder.id, 2);
        assert_eq!(folder.title, "Работа");
        assert_eq!(folder.emoticon.as_deref(), Some("💼"));
        assert_eq!(folder.sort_order, 3);
        assert_eq!(folder.include_peers, vec![-1_000_000_000_222]);
        assert_eq!(folder.exclude_peers, vec![-333]);
        assert!(folder.groups && folder.broadcasts);
        assert!(folder.exclude_muted && folder.exclude_archived);
        assert!(!folder.contacts && !folder.bots && !folder.exclude_read);
        assert_eq!(
            folder.pinned_peers,
            vec![11, -1_000_000_000_222],
            "pinned order and both peer kinds survive the round trip"
        );
    }

    /// Captured-looking `stickerSet` fixture: an installed set with a cover
    /// thumbnail and an unsigned id whose top bit is set.
    fn sticker_set_fixture() -> grammers_client::tl::types::StickerSet {
        use grammers_client::tl;
        tl::types::StickerSet {
            archived: false,
            official: false,
            masks: false,
            emojis: false,
            text_color: false,
            channel_emoji_status: false,
            creator: false,
            installed_date: Some(1_700_000_000),
            id: 0xFFFF_FFFF_FFFF_FF01u64 as i64,
            access_hash: 424_242,
            title: "Пушистые коты".into(),
            short_name: "fluffy_cats".into(),
            thumbs: Some(vec![tl::enums::PhotoSize::Size(tl::types::PhotoSize {
                r#type: "m".into(),
                w: 160,
                h: 160,
                size: 2048,
            })]),
            thumb_dc_id: Some(2),
            thumb_version: Some(7),
            thumb_document_id: Some(555),
            count: 42,
            hash: 99,
        }
    }

    #[test]
    fn a_wire_sticker_set_fixture_parses_into_the_installed_list_model() {
        use grammers_client::tl::{Deserializable, Serializable};
        let fixture = tl::enums::StickerSet::Set(sticker_set_fixture());
        let mut bytes = Vec::new();
        fixture.serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        let mut cursor = tl::deserialize::Cursor::from_slice(&bytes);
        let parsed = <tl::enums::StickerSet as Deserializable>::deserialize(&mut cursor).unwrap();
        let tl::enums::StickerSet::Set(parsed) = parsed;
        let set = remote_sticker_set(&parsed, 0);
        assert_eq!(set.id, 0xFFFF_FFFF_FFFF_FF01);
        assert_eq!(set.access_hash, 424_242);
        assert_eq!(set.title, "Пушистые коты");
        assert_eq!(set.short_name, "fluffy_cats");
        assert_eq!(set.count, 42);
        assert_eq!(set.sort_order, 0);
        assert!(set.has_thumb);
        assert!(!set.archived);
    }

    #[test]
    fn sticker_set_thumb_is_optional_and_count_is_never_negative() {
        let mut fixture = sticker_set_fixture();
        fixture.archived = true;
        fixture.thumbs = None;
        fixture.thumb_document_id = None;
        fixture.count = -3;
        let set = remote_sticker_set(&fixture, 4);
        assert_eq!(set.count, 0);
        assert_eq!(set.sort_order, 4);
        assert!(set.archived);
        assert!(!set.has_thumb);
    }

    #[test]
    fn uninstall_input_rejects_a_zero_id() {
        assert!(matches!(
            sticker_set_input(0, 0),
            Err(MtError::InvalidArgument(_))
        ));
        let input = sticker_set_input(0xFFFF_FFFF_FFFF_FF01, 0).expect("valid input");
        let grammers_client::tl::enums::InputStickerSet::Id(id) = input else {
            panic!("id input expected");
        };
        assert_eq!(id.id, 0xFFFF_FFFF_FFFF_FF01u64 as i64);
        assert_eq!(id.access_hash, 0);
    }

    #[test]
    fn sticker_set_name_accepts_bare_names_and_links() {
        for (raw, expected) in [
            ("fluffy_cats", "fluffy_cats"),
            ("  Fluffy_Cats  ", "fluffy_cats"),
            ("t.me/addstickers/Fluffy_Cats", "fluffy_cats"),
            ("https://t.me/addstickers/fluffy_cats", "fluffy_cats"),
            ("HTTPS://T.ME/AddStickers/Fluffy_Cats", "fluffy_cats"),
            ("tg://addstickers?set=Fluffy_Cats", "fluffy_cats"),
            ("123_abc", "123_abc"),
        ] {
            assert_eq!(
                normalize_sticker_set_name(raw).expect("valid sticker set name"),
                expected,
                "input {raw:?}"
            );
        }
    }

    #[test]
    fn sticker_set_name_rejects_invalid_input() {
        for raw in [
            "",
            "   ",
            "@fluffy_cats",
            "fluffy cats",
            "fluffy-cats",
            "fluffy.cats",
            "имя",
            "https://t.me/addstickers/",
            "https://t.me/addstickers/fluffy_cats/extra",
            "t.me/addstickers/fluffy_cats?x=1",
            "tg://addstickers?set=",
        ] {
            assert!(
                matches!(
                    normalize_sticker_set_name(raw),
                    Err(MtError::Config(message)) if message == "invalid sticker set name"
                ),
                "input {raw:?} must be rejected"
            );
        }
        let longest = "a".repeat(64);
        assert_eq!(
            normalize_sticker_set_name(&longest).expect("64 characters are allowed"),
            longest
        );
        let too_long = "a".repeat(65);
        assert!(matches!(
            normalize_sticker_set_name(&too_long),
            Err(MtError::Config(message)) if message == "invalid sticker set name"
        ));
    }

    #[test]
    fn sticker_short_name_input_serialises_the_tl_constructor() {
        let input = sticker_set_input_by_name(" Fluffy_Cats ").expect("valid input");
        let grammers_client::tl::enums::InputStickerSet::ShortName(name) = &input else {
            panic!("short name input expected");
        };
        assert_eq!(name.short_name, "fluffy_cats");
        let bytes = tl_bytes(&input);
        assert_eq!(
            0x861C_C8A0u32.to_le_bytes(),
            bytes[..4],
            "inputStickerSetShortName constructor id"
        );
        assert!(
            bytes
                .windows("fluffy_cats".len())
                .any(|window| window == b"fluffy_cats"),
            "the short name must be present in the TL payload"
        );
    }

    #[test]
    fn reorder_order_requires_non_empty_unique_non_zero_ids() {
        assert!(matches!(
            sticker_set_order(&[]),
            Err(MtError::InvalidArgument(_))
        ));
        assert!(matches!(
            sticker_set_order(&[7, 0]),
            Err(MtError::InvalidArgument(_))
        ));
        assert!(matches!(
            sticker_set_order(&[7, 9, 7]),
            Err(MtError::InvalidArgument(_))
        ));
        assert_eq!(
            sticker_set_order(&[9, 7, 0xFFFF_FFFF_FFFF_FF01]).expect("valid order"),
            vec![9, 7, 0xFFFF_FFFF_FFFF_FF01u64 as i64]
        );
    }

    fn sticker_document(
        id: i64,
        emoji: &str,
        mime_type: &str,
        width: i32,
        height: i32,
    ) -> grammers_client::tl::enums::Document {
        use grammers_client::tl;
        tl::enums::Document::Document(tl::types::Document {
            id,
            access_hash: id * 10,
            file_reference: vec![1, 2, 3],
            date: 1_700_000_000,
            mime_type: mime_type.into(),
            size: 4096,
            thumbs: None,
            video_thumbs: None,
            dc_id: 2,
            attributes: vec![
                tl::enums::DocumentAttribute::ImageSize(tl::types::DocumentAttributeImageSize {
                    w: width,
                    h: height,
                }),
                tl::enums::DocumentAttribute::Sticker(tl::types::DocumentAttributeSticker {
                    mask: false,
                    alt: emoji.into(),
                    stickerset: tl::enums::InputStickerSet::Empty,
                    mask_coords: None,
                }),
            ],
        })
    }

    fn preview_fixture(
        meta: grammers_client::tl::types::StickerSet,
        documents: Vec<grammers_client::tl::enums::Document>,
    ) -> grammers_client::tl::types::messages::StickerSet {
        use grammers_client::tl;
        tl::types::messages::StickerSet {
            set: tl::enums::StickerSet::Set(meta),
            packs: Vec::new(),
            keywords: Vec::new(),
            documents,
        }
    }

    #[test]
    fn sticker_preview_keeps_metadata_and_uses_the_server_count() {
        let mut meta = sticker_set_fixture();
        meta.count = 130;
        let full = preview_fixture(
            meta,
            vec![sticker_document(
                11,
                "🐱",
                "application/x-tgsticker",
                512,
                512,
            )],
        );
        let preview = remote_sticker_preview(&full);
        assert_eq!(preview.id, 0xFFFF_FFFF_FFFF_FF01);
        assert_eq!(preview.access_hash, 424_242);
        assert_eq!(preview.title, "Пушистые коты");
        assert_eq!(preview.short_name, "fluffy_cats");
        assert_eq!(preview.set_type, "regular");
        assert_eq!(preview.count, 130);
        assert!(!preview.archived);
        assert_eq!(preview.stickers.len(), 1);
        let item = &preview.stickers[0];
        assert_eq!(item.id, 11);
        assert_eq!(item.access_hash, 110);
        assert_eq!(item.emoji, "🐱");
        assert_eq!(item.mime_type, "application/x-tgsticker");
        assert_eq!((item.width, item.height), (512, 512));
    }

    #[test]
    fn sticker_preview_caps_the_grid_at_the_limit() {
        let mut meta = sticker_set_fixture();
        meta.count = 500;
        let documents = (0..(STICKER_PREVIEW_LIMIT as i64 + 30))
            .map(|index| sticker_document(index + 1, "🙂", "image/webp", 100, 100))
            .collect();
        let preview = remote_sticker_preview(&preview_fixture(meta, documents));
        assert_eq!(preview.stickers.len(), STICKER_PREVIEW_LIMIT);
        assert_eq!(preview.count, 500, "the server count is not truncated");
        assert_eq!(preview.stickers.last().map(|item| item.id), Some(120));
    }

    #[test]
    fn sticker_preview_classifies_mask_and_emoji_sets() {
        let mut mask_meta = sticker_set_fixture();
        mask_meta.masks = true;
        mask_meta.emojis = true;
        assert_eq!(
            remote_sticker_preview(&preview_fixture(mask_meta, Vec::new())).set_type,
            "mask"
        );
        let mut emoji_meta = sticker_set_fixture();
        emoji_meta.emojis = true;
        assert_eq!(
            remote_sticker_preview(&preview_fixture(emoji_meta, Vec::new())).set_type,
            "emoji"
        );
    }

    #[test]
    fn sticker_preview_trims_emoji_and_clamps_negative_dimensions() {
        let document = sticker_document(7, "  🎉  ", "image/webp", -5, -9);
        let preview =
            remote_sticker_preview(&preview_fixture(sticker_set_fixture(), vec![document]));
        let item = &preview.stickers[0];
        assert_eq!(item.emoji, "🎉", "alt is trimmed for the label");
        assert_eq!(
            (item.width, item.height),
            (0, 0),
            "negative sizes collapse to zero"
        );
        let no_alt = sticker_document(8, "   ", "image/webp", 0, 0);
        let preview = remote_sticker_preview(&preview_fixture(sticker_set_fixture(), vec![no_alt]));
        assert_eq!(preview.stickers[0].emoji, "");
    }

    #[test]
    fn sticker_preview_reads_video_sticker_dimensions_and_skips_empty_documents() {
        use grammers_client::tl;
        let video = tl::enums::Document::Document(tl::types::Document {
            id: 21,
            access_hash: 210,
            file_reference: Vec::new(),
            date: 1,
            mime_type: "video/webm".into(),
            size: 1024,
            thumbs: None,
            video_thumbs: None,
            dc_id: 2,
            attributes: vec![tl::enums::DocumentAttribute::Video(
                tl::types::DocumentAttributeVideo {
                    round_message: false,
                    supports_streaming: false,
                    nosound: false,
                    duration: 3.0,
                    w: 320,
                    h: 240,
                    preload_prefix_size: None,
                    video_start_ts: None,
                    video_codec: None,
                },
            )],
        });
        let empty = tl::enums::Document::Empty(tl::types::DocumentEmpty { id: 99 });
        let preview =
            remote_sticker_preview(&preview_fixture(sticker_set_fixture(), vec![empty, video]));
        assert_eq!(preview.stickers.len(), 1, "empty placeholders are skipped");
        assert_eq!(preview.stickers[0].id, 21);
        assert_eq!(
            (preview.stickers[0].width, preview.stickers[0].height),
            (320, 240)
        );
    }

    #[test]
    fn the_update_request_carries_the_edited_folder() {
        use grammers_client::tl;
        use grammers_client::tl::{Identifiable, Serializable};
        let filter = tl::enums::DialogFilter::Filter(tl::types::DialogFilter {
            contacts: false,
            non_contacts: true,
            groups: false,
            broadcasts: false,
            bots: false,
            exclude_muted: false,
            exclude_read: false,
            exclude_archived: false,
            title_noanimate: false,
            id: 7,
            title: tl::enums::TextWithEntities::Entities(tl::types::TextWithEntities {
                text: "Friends".into(),
                entities: Vec::new(),
            }),
            emoticon: None,
            color: None,
            pinned_peers: Vec::new(),
            include_peers: vec![tl::enums::InputPeer::User(tl::types::InputPeerUser {
                user_id: 42,
                access_hash: 7,
            })],
            exclude_peers: Vec::new(),
        });
        let request = tl::functions::messages::UpdateDialogFilter {
            id: 7,
            filter: Some(filter),
        };
        let mut bytes = Vec::new();
        request.serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        let word = |offset: usize| {
            u32::from_le_bytes([
                bytes[offset],
                bytes[offset + 1],
                bytes[offset + 2],
                bytes[offset + 3],
            ])
        };
        assert_eq!(
            word(0),
            tl::functions::messages::UpdateDialogFilter::CONSTRUCTOR_ID
        );
        // The optional-filter flag is set, and the request carries folder id 7.
        assert_eq!(word(4), 1);
        assert_eq!(word(8), 7);
        // The nested dialogFilter repeats its own constructor, flags and id.
        assert_eq!(word(12), tl::types::DialogFilter::CONSTRUCTOR_ID);
        assert_eq!(word(16), 2, "non_contacts flag on the folder");
        assert_eq!(word(20), 7);
    }

    #[test]
    fn an_empty_update_clears_the_folder() {
        use grammers_client::tl;
        use grammers_client::tl::{Identifiable, Serializable};
        let request = tl::functions::messages::UpdateDialogFilter {
            id: 2,
            filter: None,
        };
        let mut bytes = Vec::new();
        request.serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        assert_eq!(bytes.len(), 12);
        let word = |offset: usize| {
            u32::from_le_bytes([
                bytes[offset],
                bytes[offset + 1],
                bytes[offset + 2],
                bytes[offset + 3],
            ])
        };
        assert_eq!(
            word(0),
            tl::functions::messages::UpdateDialogFilter::CONSTRUCTOR_ID
        );
        assert_eq!(word(4), 0, "an absent filter is the delete form");
        assert_eq!(word(8), 2);
    }

    #[test]
    fn mark_unread_request_wraps_chat_and_channel_peers() {
        use grammers_client::tl;
        use grammers_client::tl::{Deserializable, Identifiable, Serializable};
        let word = |bytes: &[u8], offset: usize| {
            u32::from_le_bytes([
                bytes[offset],
                bytes[offset + 1],
                bytes[offset + 2],
                bytes[offset + 3],
            ])
        };

        // Basic group: inputPeerChat carries only the chat id.
        let chat = tl::enums::InputPeer::Chat(tl::types::InputPeerChat { chat_id: 42 });
        let request = mark_dialog_unread_request(chat, true);
        let mut bytes = Vec::new();
        request.serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        assert_eq!(
            word(&bytes, 0),
            tl::functions::messages::MarkDialogUnread::CONSTRUCTOR_ID
        );
        assert_eq!(word(&bytes, 4), 1, "unread flag");
        assert_eq!(
            word(&bytes, 8),
            tl::types::InputDialogPeer::CONSTRUCTOR_ID,
            "the peer is wrapped in inputDialogPeer"
        );
        assert_eq!(word(&bytes, 12), tl::types::InputPeerChat::CONSTRUCTOR_ID);
        assert_eq!(
            &bytes[16..24],
            42i64.to_le_bytes().as_slice(),
            "chat id follows the nested inputPeerChat"
        );

        // Channel (and supergroup): the same wrapper, but the nested peer keeps
        // the access hash the server needs to authorize the call.
        let channel = tl::enums::InputPeer::Channel(tl::types::InputPeerChannel {
            channel_id: 7,
            access_hash: 99,
        });
        let mut bytes = Vec::new();
        mark_dialog_unread_request(channel, false)
            .serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        assert_eq!(word(&bytes, 4), 0, "the flag is absent when clearing");
        assert_eq!(
            word(&bytes, 12),
            tl::types::InputPeerChannel::CONSTRUCTOR_ID
        );
        assert_eq!(&bytes[16..24], 7i64.to_le_bytes().as_slice());
        assert_eq!(&bytes[24..32], 99i64.to_le_bytes().as_slice());

        // Round-trip the chat request: the generated parser must see the flag
        // and the same peer kind. Function deserializers start at the flags
        // word, after the constructor id.
        let request = mark_dialog_unread_request(
            tl::enums::InputPeer::Chat(tl::types::InputPeerChat { chat_id: 42 }),
            true,
        );
        let mut bytes = Vec::new();
        request.serialize(&mut |chunk| bytes.extend_from_slice(chunk));
        let mut cursor = tl::deserialize::Cursor::from_slice(&bytes[4..]);
        let parsed =
            <tl::functions::messages::MarkDialogUnread as Deserializable>::deserialize(&mut cursor)
                .unwrap();
        assert!(parsed.unread);
        assert!(parsed.parent_peer.is_none());
        let tl::enums::InputDialogPeer::Peer(peer) = parsed.peer else {
            panic!("a conversation is a plain inputDialogPeer");
        };
        assert!(matches!(
            peer.peer,
            tl::enums::InputPeer::Chat(tl::types::InputPeerChat { chat_id: 42 })
        ));
    }

    fn forward_header(
        from_id: Option<tl::enums::Peer>,
        from_name: Option<&str>,
    ) -> tl::types::MessageFwdHeader {
        tl::types::MessageFwdHeader {
            imported: false,
            saved_out: false,
            from_id,
            from_name: from_name.map(str::to_string),
            date: 0,
            channel_post: None,
            post_author: None,
            saved_from_peer: None,
            saved_from_msg_id: None,
            saved_from_id: None,
            saved_from_name: None,
            saved_date: None,
            psa_type: None,
        }
    }

    fn forward_user(
        id: i64,
        first: Option<&str>,
        last: Option<&str>,
        username: Option<&str>,
    ) -> tl::enums::User {
        tl::enums::User::User(tl::types::User {
            is_self: false,
            contact: false,
            mutual_contact: false,
            deleted: false,
            bot: false,
            bot_chat_history: false,
            bot_nochats: false,
            verified: false,
            restricted: false,
            min: false,
            bot_inline_geo: false,
            support: false,
            scam: false,
            apply_min_photo: false,
            fake: false,
            bot_attach_menu: false,
            premium: false,
            attach_menu_enabled: false,
            bot_can_edit: false,
            close_friend: false,
            stories_hidden: false,
            stories_unavailable: false,
            contact_require_premium: false,
            bot_business: false,
            bot_has_main_app: false,
            bot_forum_view: false,
            bot_forum_can_manage_topics: false,
            bot_can_manage_bots: false,
            bot_guestchat: false,
            bot_guard: false,
            bot_forum_sidebar: false,
            id,
            access_hash: None,
            first_name: first.map(str::to_string),
            last_name: last.map(str::to_string),
            username: username.map(str::to_string),
            phone: None,
            photo: None,
            status: None,
            bot_info_version: None,
            restriction_reason: None,
            bot_inline_placeholder: None,
            lang_code: None,
            emoji_status: None,
            usernames: None,
            stories_max_id: None,
            color: None,
            profile_color: None,
            bot_active_users: None,
            bot_verification_icon: None,
            send_paid_messages_stars: None,
            linked_community_id: None,
        })
    }

    fn peer_user(id: i64) -> tl::enums::Peer {
        tl::enums::Peer::User(tl::types::PeerUser { user_id: id })
    }

    #[test]
    fn forward_name_prefers_the_server_value() {
        let header = forward_header(Some(peer_user(42)), Some("Server Name"));
        let user = forward_user(42, Some("Ivan"), Some("Petrov"), None);
        assert_eq!(
            Some("Server Name".to_string()),
            forward_sender_name(&header, &[user], &[], |_| None)
        );
    }

    #[test]
    fn forward_name_uses_a_user_without_last_name() {
        let header = forward_header(Some(peer_user(42)), None);
        let user = forward_user(42, Some("Ivan"), None, None);
        assert_eq!(
            Some("Ivan".to_string()),
            forward_sender_name(&header, &[user], &[], |_| None)
        );
    }

    #[test]
    fn forward_name_falls_back_to_the_username() {
        let header = forward_header(Some(peer_user(42)), None);
        let user = forward_user(42, Some(""), None, Some("ivan"));
        assert_eq!(
            Some("@ivan".to_string()),
            forward_sender_name(&header, &[user], &[], |_| None)
        );
    }

    #[test]
    fn forward_name_uses_a_channel_or_group_title() {
        let channel = forward_header(
            Some(tl::enums::Peer::Channel(tl::types::PeerChannel {
                channel_id: 5,
            })),
            None,
        );
        let chats = vec![tl::enums::Chat::ChannelForbidden(
            tl::types::ChannelForbidden {
                broadcast: true,
                megagroup: false,
                monoforum: false,
                id: 5,
                access_hash: 0,
                title: "News".into(),
                until_date: None,
            },
        )];
        assert_eq!(
            Some("News".to_string()),
            forward_sender_name(&channel, &[], &chats, |_| None)
        );

        let group = forward_header(
            Some(tl::enums::Peer::Chat(tl::types::PeerChat { chat_id: 7 })),
            None,
        );
        let chats = vec![tl::enums::Chat::Forbidden(tl::types::ChatForbidden {
            id: 7,
            title: "Friends".into(),
        })];
        assert_eq!(
            Some("Friends".to_string()),
            forward_sender_name(&group, &[], &chats, |_| None)
        );
    }

    #[test]
    fn forward_name_uses_the_cached_peer_as_the_last_resort() {
        let header = forward_header(Some(peer_user(42)), None);
        assert_eq!(
            Some("Cached".to_string()),
            forward_sender_name(&header, &[], &[], |id| {
                (id == 42).then(|| "Cached".to_string())
            })
        );
    }

    #[test]
    fn forward_name_is_none_without_any_source() {
        let header = forward_header(None, None);
        assert_eq!(None, forward_sender_name(&header, &[], &[], |_| None));

        let known_peer = forward_header(Some(peer_user(42)), None);
        assert_eq!(
            None,
            forward_sender_name(&known_peer, &[], &[], |_| None),
            "a peer id alone is not a name"
        );
    }

    #[test]
    fn forward_name_keeps_a_hidden_sender_label() {
        // Hidden and anonymous senders arrive only as `from_name`.
        let header = forward_header(None, Some("Hidden Person"));
        assert_eq!(
            Some("Hidden Person".to_string()),
            forward_sender_name(&header, &[], &[], |_| None)
        );
    }

    #[test]
    fn forward_name_is_trimmed_and_capped() {
        let header = forward_header(Some(peer_user(42)), Some("   "));
        let user = forward_user(42, Some("  Ivan  "), None, None);
        assert_eq!(
            Some("Ivan".to_string()),
            forward_sender_name(&header, &[user], &[], |_| None)
        );

        let long = "ж".repeat(200);
        let header = forward_header(None, Some(&long));
        let name = forward_sender_name(&header, &[], &[], |_| None).unwrap();
        assert_eq!(FORWARD_NAME_MAX_CHARS, name.chars().count());
    }

    /// The mapping must consult the peer table instead of only the header.
    #[test]
    fn raw_message_resolves_forward_name_from_the_peer_table() {
        let mut raw = raw_message_with_media("forwarded", None);
        if let tl::enums::Message::Message(message) = &mut raw {
            message.fwd_from = Some(tl::enums::MessageFwdHeader::Header(forward_header(
                Some(peer_user(42)),
                None,
            )));
        }
        let user = forward_user(42, Some("Ivan"), Some("Petrov"), None);
        let remote = raw_remote_message_with_peers(&raw, 10, &[user], &[], |_| None).unwrap();
        assert_eq!(Some("Ivan Petrov"), remote.forward_from_name.as_deref());
        assert_eq!(Some(42), remote.forward_from_id);
    }

    #[test]
    fn remote_entities_keeps_the_custom_emoji_document_id() {
        let entity = tl::enums::MessageEntity::CustomEmoji(tl::types::MessageEntityCustomEmoji {
            offset: 2,
            length: 4,
            document_id: 536_000_000_000_000_001,
        });
        let mapped = remote_entities(Some(&vec![entity]));
        assert_eq!(1, mapped.len());
        assert_eq!(EntityKind::CustomEmoji, mapped[0].kind);
        assert_eq!(2, mapped[0].offset);
        assert_eq!(4, mapped[0].length);
        assert_eq!(Some(536_000_000_000_000_001), mapped[0].document_id);
        assert_eq!(None, mapped[0].url);

        // Ordinary spans never carry a document id.
        let bold = tl::enums::MessageEntity::Bold(tl::types::MessageEntityBold {
            offset: 0,
            length: 2,
        });
        let mapped = remote_entities(Some(&vec![bold]));
        assert_eq!(None, mapped[0].document_id);
    }

    #[test]
    fn custom_emoji_ids_are_deduplicated_dropped_and_capped() {
        assert_eq!(vec![7, 5], sanitize_custom_emoji_ids(&[7, 5, 7, 0, -3, 5]));
        assert!(sanitize_custom_emoji_ids(&[]).is_empty());
        assert!(sanitize_custom_emoji_ids(&[0, -1]).is_empty());

        let many: Vec<i64> = (1..=250).collect();
        let kept = sanitize_custom_emoji_ids(&many);
        assert_eq!(CUSTOM_EMOJI_LIMIT, kept.len());
        assert_eq!(1, kept[0]);
        assert_eq!(
            CUSTOM_EMOJI_LIMIT as i64,
            kept[CUSTOM_EMOJI_LIMIT - 1],
            "the cap keeps a prefix of the requested order"
        );
    }

    #[test]
    fn custom_emoji_extension_follows_the_mime_type() {
        assert_eq!("jpg", custom_emoji_extension("image/jpeg"));
        assert_eq!("tgs", custom_emoji_extension("application/x-tgsticker"));
        assert_eq!("webm", custom_emoji_extension("video/webm"));
        assert_eq!("webp", custom_emoji_extension("image/webp"));
        assert_eq!("png", custom_emoji_extension("image/png"));
        assert_eq!("gif", custom_emoji_extension("image/gif"));
        assert_eq!("bin", custom_emoji_extension("application/octet-stream"));
        assert_eq!("bin", custom_emoji_extension(""));
        assert_eq!("image/jpeg", custom_emoji_mime_type("jpg"));
        // Full animated files win over the legacy JPEG thumbnail.
        assert_eq!("tgs", CUSTOM_EMOJI_EXTENSIONS[0]);
        assert_eq!("webm", CUSTOM_EMOJI_EXTENSIONS[1]);
        assert!(
            CUSTOM_EMOJI_EXTENSIONS
                .iter()
                .position(|extension| *extension == "jpg")
                .unwrap()
                > 1
        );
    }

    fn temp_custom_emoji_dir(tag: &str) -> std::path::PathBuf {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .expect("clock")
            .as_nanos();
        let directory =
            std::env::temp_dir().join(format!("ayu-emoji-{tag}-{}-{nanos}", std::process::id()));
        std::fs::create_dir_all(&directory).expect("temp dir");
        directory
    }

    #[test]
    fn cached_custom_emoji_prefers_a_full_animated_file() {
        let directory = temp_custom_emoji_dir("prefer-full");
        std::fs::write(directory.join("42.jpg"), [1, 2, 3]).expect("thumb");
        std::fs::write(directory.join("42.tgs"), [0x1f, 0x8b, 0x08]).expect("tgs");

        let cached = cached_custom_emoji(42, &directory).expect("cached");
        assert_eq!(
            directory.join("42.tgs").to_string_lossy().to_string(),
            cached.path,
            "the animated full file must hide the JPEG thumbnail"
        );
        assert_eq!("application/x-tgsticker", cached.mime_type);
        assert!(cached_custom_emoji_is_final(&cached));

        std::fs::remove_dir_all(directory).expect("cleanup");
    }

    #[test]
    fn cached_custom_emoji_falls_back_to_the_thumbnail() {
        let directory = temp_custom_emoji_dir("thumb-fallback");
        std::fs::write(directory.join("7.jpg"), [1, 2, 3]).expect("thumb");

        let cached = cached_custom_emoji(7, &directory).expect("cached");
        assert_eq!(
            directory.join("7.jpg").to_string_lossy().to_string(),
            cached.path
        );
        assert_eq!("image/jpeg", cached.mime_type);
        assert!(
            !cached_custom_emoji_is_final(&cached),
            "a JPEG may be only the legacy thumbnail and must be re-checked"
        );
        assert!(!cached_custom_emoji_needs_thumb(&cached, &directory));

        std::fs::remove_dir_all(directory).expect("cleanup");
    }

    #[test]
    fn an_animated_full_file_without_a_thumb_is_revisited_once() {
        let directory = temp_custom_emoji_dir("full-no-thumb");
        std::fs::write(directory.join("8.webm"), [1, 2, 3]).expect("webm");

        let cached = cached_custom_emoji(8, &directory).expect("cached");
        assert!(cached_custom_emoji_is_final(&cached));
        assert!(
            cached_custom_emoji_needs_thumb(&cached, &directory),
            "the WebM fallback thumbnail is still missing"
        );

        std::fs::write(directory.join("8.jpg"), [1, 2, 3]).expect("thumb");
        assert!(!cached_custom_emoji_needs_thumb(&cached, &directory));

        std::fs::remove_dir_all(directory).expect("cleanup");
    }

    #[test]
    fn cached_custom_emoji_accepts_full_static_files_without_network() {
        let directory = temp_custom_emoji_dir("static-full");
        std::fs::write(directory.join("9.webp"), [1, 2, 3]).expect("webp");
        std::fs::write(directory.join("9.png"), [1, 2, 3]).expect("png");
        std::fs::write(directory.join("9.gif"), [1, 2, 3]).expect("gif");

        let cached = cached_custom_emoji(9, &directory).expect("cached");
        assert!(cached_custom_emoji_is_final(&cached));
        assert!(cached.path.ends_with(".webp"));

        std::fs::remove_dir_all(directory).expect("cleanup");
    }

    #[test]
    fn only_empty_cache_files_are_misses() {
        let directory = temp_custom_emoji_dir("empty");
        std::fs::write(directory.join("5.tgs"), b"").expect("empty");
        assert!(cached_custom_emoji(5, &directory).is_none());

        std::fs::remove_dir_all(directory).expect("cleanup");
    }

    #[test]
    fn sticker_file_extension_follows_the_document_mime() {
        assert_eq!("tgs", sticker_file_extension("application/x-tgsticker"));
        assert_eq!("webm", sticker_file_extension("video/webm"));
        assert_eq!("webp", sticker_file_extension("image/webp"));
        assert_eq!("png", sticker_file_extension("image/png"));
        assert_eq!("bin", sticker_file_extension("application/octet-stream"));
    }

    #[test]
    fn sticker_file_destination_must_match_the_mime_extension() {
        let tgs = std::path::Path::new("7.TGS");
        assert!(validate_sticker_file_destination("application/x-tgsticker", tgs).is_ok());
        assert!(validate_sticker_file_destination("video/webm", tgs).is_err());
        assert!(
            validate_sticker_file_destination("application/x-tgsticker", std::path::Path::new("7"))
                .is_ok(),
            "an extensionless destination is still valid"
        );
    }

    #[test]
    fn sticker_file_location_uses_the_cached_input_document() {
        let input = tl::enums::InputDocument::Document(tl::types::InputDocument {
            id: 77,
            access_hash: 88,
            file_reference: vec![1, 2, 3],
        });
        match sticker_file_location(&input).expect("location") {
            tl::enums::InputFileLocation::InputDocumentFileLocation(location) => {
                assert_eq!(77, location.id);
                assert_eq!(88, location.access_hash);
                assert_eq!(vec![1, 2, 3], location.file_reference);
                assert!(location.thumb_size.is_empty());
            }
            other => panic!("unexpected location: {other:?}"),
        }

        assert!(matches!(
            sticker_file_location(&tl::enums::InputDocument::Empty),
            Err(MtError::Config(message)) if message.contains("empty")
        ));
    }

    /// Builds `PhotoSize` wrappers the same way grammers does for a document.
    fn custom_emoji_thumb_candidates(
        thumbs: Vec<tl::enums::PhotoSize>,
    ) -> Vec<grammers_client::media::PhotoSize> {
        grammers_client::media::Document {
            raw: tl::types::MessageMediaDocument {
                nopremium: false,
                spoiler: false,
                video: false,
                round: false,
                voice: false,
                document: Some(tl::enums::Document::Document(tl::types::Document {
                    id: 42,
                    access_hash: 1,
                    file_reference: Vec::new(),
                    date: 0,
                    mime_type: "application/x-tgsticker".to_string(),
                    size: 100,
                    thumbs: Some(thumbs),
                    video_thumbs: None,
                    dc_id: 2,
                    attributes: Vec::new(),
                })),
                alt_documents: None,
                video_cover: None,
                video_timestamp: None,
                ttl_seconds: None,
            },
        }
        .thumbs()
    }

    fn sized_thumb(width: i32, height: i32, size: i32) -> tl::enums::PhotoSize {
        tl::enums::PhotoSize::Size(tl::types::PhotoSize {
            r#type: "m".to_string(),
            w: width,
            h: height,
            size,
        })
    }

    #[test]
    fn pick_custom_emoji_thumb_takes_the_largest_area() {
        let thumbs = custom_emoji_thumb_candidates(vec![
            sized_thumb(100, 100, 900),
            sized_thumb(320, 160, 4000),
            sized_thumb(160, 160, 1500),
        ]);
        let picked = pick_custom_emoji_thumb(&thumbs).expect("downloadable thumbnail");
        assert_eq!(Some(320), thumb_width(&picked));
        assert_eq!(4000, picked.size());
    }

    #[test]
    fn pick_custom_emoji_thumb_skips_unavailable_sizes() {
        let thumbs = custom_emoji_thumb_candidates(vec![
            sized_thumb(512, 512, 0),
            sized_thumb(64, 64, 300),
            // Stripped thumbnails carry no dimensions and are not a JPEG file.
            tl::enums::PhotoSize::PhotoStrippedSize(tl::types::PhotoStrippedSize {
                r#type: "s".to_string(),
                bytes: vec![1, 2, 3],
            }),
        ]);
        let picked = pick_custom_emoji_thumb(&thumbs).expect("downloadable thumbnail");
        assert_eq!(Some(64), thumb_width(&picked));
        assert!(pick_custom_emoji_thumb(&[]).is_none());
    }

    #[test]
    fn pick_custom_emoji_thumb_accepts_inline_cached_bytes() {
        let thumbs = custom_emoji_thumb_candidates(vec![
            sized_thumb(64, 64, 300),
            tl::enums::PhotoSize::PhotoCachedSize(tl::types::PhotoCachedSize {
                r#type: "x".to_string(),
                w: 320,
                h: 320,
                bytes: vec![0; 2000],
            }),
        ]);
        let picked = pick_custom_emoji_thumb(&thumbs).expect("cached thumbnail");
        assert_eq!(Some(320), thumb_width(&picked));
        assert_eq!(2000, picked.size());
    }

    #[test]
    fn custom_emoji_file_builds_the_cache_path() {
        let directory = std::path::Path::new("emoji-cache");
        let file = custom_emoji_file(42, "image/webp", directory);
        assert_eq!(42, file.document_id);
        assert_eq!("image/webp", file.mime_type);
        assert_eq!(
            directory.join("42.webp").to_string_lossy().to_string(),
            file.path
        );

        let unknown = custom_emoji_file(7, "application/octet-stream", directory);
        assert_eq!(
            directory.join("7.bin").to_string_lossy().to_string(),
            unknown.path
        );

        let thumb = custom_emoji_file(42, CUSTOM_EMOJI_THUMB_MIME, directory);
        assert_eq!("image/jpeg", thumb.mime_type);
        assert_eq!(
            directory.join("42.jpg").to_string_lossy().to_string(),
            thumb.path
        );
    }

    #[test]
    fn stat_growth_uses_the_previous_period() {
        let growth = RemoteStatValue {
            current: 150.0,
            previous: 100.0,
        };
        assert_eq!(50.0, growth.growth_percent());

        let decline = RemoteStatValue {
            current: 40.0,
            previous: 80.0,
        };
        assert_eq!(-50.0, decline.growth_percent());

        // The first period of a chat has nothing to compare against.
        let first = RemoteStatValue {
            current: 25.0,
            previous: 0.0,
        };
        assert_eq!(0.0, first.growth_percent());

        // Telegram keeps the sign of the values, so the formula does too.
        let negative = RemoteStatValue {
            current: -50.0,
            previous: -100.0,
        };
        assert_eq!(-50.0, negative.growth_percent());
    }

    #[test]
    fn stats_percent_rejects_a_zero_total() {
        assert_eq!(Some(62.5), stats_percent(25.0, 40.0));
        assert_eq!(Some(0.0), stats_percent(0.0, 40.0));
        assert_eq!(None, stats_percent(10.0, 0.0));
        assert_eq!(None, stats_percent(10.0, -5.0));
    }

    #[test]
    fn stats_kind_accepts_only_channels_and_supergroups() {
        assert_eq!(ChatStatsKind::Broadcast, stats_kind(true, false).unwrap());
        assert_eq!(ChatStatsKind::Megagroup, stats_kind(false, true).unwrap());

        // A private chat, a basic group and a contradictory pair have no report.
        for (broadcast, megagroup) in [(false, false), (true, true)] {
            let error = stats_kind(broadcast, megagroup).expect_err("no report");
            match error {
                MtError::Config(message) => assert_eq!(
                    "statistics are available only for channels and supergroups",
                    message
                ),
                other => panic!("unexpected error: {other:?}"),
            }
        }
    }

    #[test]
    fn stats_display_name_trims_and_falls_back_to_the_username() {
        assert_eq!(
            "Ivan Petrov",
            stats_display_name(Some("  Ivan "), Some(" Petrov  "), Some("ivan"))
        );
        // A missing last name must not leave a trailing space.
        assert_eq!("Ivan", stats_display_name(Some("Ivan"), None, Some("ivan")));
        assert_eq!(
            "@ivan_p",
            stats_display_name(None, Some("   "), Some(" @ivan_p "))
        );
        assert_eq!("", stats_display_name(None, None, None));
        assert_eq!("", stats_display_name(Some(" "), Some(" "), Some("  ")));
    }

    #[test]
    fn top_lists_keep_the_numbers_and_resolve_names() {
        use grammers_client::tl;

        let names: BTreeMap<i64, String> = [
            (1, "Ann Lee".to_string()),
            (2, "@bob".to_string()),
            // User 3 is missing from the report on purpose.
        ]
        .into_iter()
        .collect();

        let posters = top_posters(
            &[
                tl::enums::StatsGroupTopPoster::Poster(tl::types::StatsGroupTopPoster {
                    user_id: 1,
                    messages: 120,
                    avg_chars: 34,
                }),
                tl::enums::StatsGroupTopPoster::Poster(tl::types::StatsGroupTopPoster {
                    user_id: 3,
                    messages: 7,
                    avg_chars: 5,
                }),
            ],
            &names,
        );
        assert_eq!(2, posters.len());
        assert_eq!("Ann Lee", posters[0].name);
        assert_eq!(120, posters[0].messages);
        assert_eq!(34, posters[0].avg_chars);
        assert_eq!(3, posters[1].user_id);
        assert_eq!("", posters[1].name, "unknown users keep an empty name");

        let admins = top_admins(
            &[tl::enums::StatsGroupTopAdmin::Admin(
                tl::types::StatsGroupTopAdmin {
                    user_id: 2,
                    deleted: 3,
                    kicked: 1,
                    banned: 2,
                },
            )],
            &names,
        );
        assert_eq!("@bob", admins[0].name);
        assert_eq!(3, admins[0].deleted);
        assert_eq!(1, admins[0].kicked);
        assert_eq!(2, admins[0].banned);

        let inviters = top_inviters(
            &[tl::enums::StatsGroupTopInviter::Inviter(
                tl::types::StatsGroupTopInviter {
                    user_id: 1,
                    invitations: 18,
                },
            )],
            &names,
        );
        assert_eq!("Ann Lee", inviters[0].name);
        assert_eq!(18, inviters[0].invited);
    }

    #[test]
    fn top_lists_are_capped_at_fifty_rows() {
        use grammers_client::tl;

        let rows: Vec<tl::enums::StatsGroupTopPoster> = (0..60)
            .map(|index| {
                tl::enums::StatsGroupTopPoster::Poster(tl::types::StatsGroupTopPoster {
                    user_id: i64::from(index),
                    messages: index,
                    avg_chars: 1,
                })
            })
            .collect();
        let names = BTreeMap::new();
        assert_eq!(50, top_posters(&rows, &names).len());
        assert_eq!(0, top_posters(&rows, &names)[0].user_id);
        assert_eq!(49, top_posters(&rows, &names)[49].user_id);
    }

    #[test]
    fn recent_posts_are_sorted_newest_first_and_skip_stories() {
        use grammers_client::tl;

        let posts = recent_post_interactions(&[
            tl::enums::PostInteractionCounters::Message(
                tl::types::PostInteractionCountersMessage {
                    msg_id: 10,
                    views: 100,
                    forwards: 4,
                    reactions: 9,
                },
            ),
            tl::enums::PostInteractionCounters::Story(tl::types::PostInteractionCountersStory {
                story_id: 99,
                views: 1_000,
                forwards: 1,
                reactions: 1,
            }),
            tl::enums::PostInteractionCounters::Message(
                tl::types::PostInteractionCountersMessage {
                    msg_id: 12,
                    views: 300,
                    forwards: 8,
                    reactions: 21,
                },
            ),
        ]);
        assert_eq!(2, posts.len());
        assert_eq!(12, posts[0].message_id);
        assert_eq!(300, posts[0].views);
        assert_eq!(8, posts[0].shares, "forwards are the shares column");
        assert_eq!(21, posts[0].reactions);
        assert_eq!(10, posts[1].message_id);
    }

    #[test]
    fn stats_period_and_value_keep_the_raw_numbers() {
        use grammers_client::tl;

        let (minimum, maximum) = stats_period(&tl::enums::StatsDateRangeDays::Days(
            tl::types::StatsDateRangeDays {
                min_date: 1_700_000_000,
                max_date: 1_700_086_400,
            },
        ));
        assert_eq!(1_700_000_000, minimum);
        assert_eq!(1_700_086_400, maximum);

        let value = stats_value(&tl::enums::StatsAbsValueAndPrev::Prev(
            tl::types::StatsAbsValueAndPrev {
                current: 1_234.0,
                previous: 1_000.0,
            },
        ));
        assert_eq!(
            RemoteStatValue {
                current: 1_234.0,
                previous: 1_000.0,
            },
            value
        );
    }

    fn document_with(
        attributes: Vec<grammers_client::tl::enums::DocumentAttribute>,
    ) -> grammers_client::media::Document {
        use grammers_client::tl;
        grammers_client::media::Document {
            raw: tl::types::MessageMediaDocument {
                nopremium: false,
                spoiler: false,
                video: false,
                round: false,
                voice: true,
                document: Some(tl::enums::Document::Document(tl::types::Document {
                    id: 7,
                    access_hash: 11,
                    file_reference: Vec::new(),
                    date: 1_700_000_000,
                    mime_type: "audio/ogg".into(),
                    size: 1024,
                    thumbs: None,
                    video_thumbs: None,
                    dc_id: 2,
                    attributes,
                })),
                alt_documents: None,
                video_cover: None,
                video_timestamp: None,
                ttl_seconds: None,
            },
        }
    }

    fn audio_attribute(
        voice: bool,
        waveform: Option<Vec<u8>>,
    ) -> grammers_client::tl::enums::DocumentAttribute {
        use grammers_client::tl;
        tl::enums::DocumentAttribute::Audio(tl::types::DocumentAttributeAudio {
            voice,
            duration: 4,
            title: None,
            performer: None,
            waveform,
        })
    }

    #[test]
    fn voice_waveform_is_taken_from_the_audio_attribute() {
        let document = document_with(vec![audio_attribute(true, Some(vec![0, 5, 31]))]);
        assert_eq!(Some(vec![0, 5, 31]), document_waveform(&document));

        // The media mapper stores it and still classifies the note as voice.
        let media = Media::Document(document);
        let metadata = media_metadata(&media).expect("document metadata");
        assert_eq!(MediaKind::Voice, metadata.kind);
        assert_eq!(Some(vec![0, 5, 31]), metadata.waveform);
        assert_eq!(Some(4), metadata.duration_secs);
    }

    #[test]
    fn empty_or_missing_waveform_yields_none() {
        let empty = document_with(vec![audio_attribute(true, Some(Vec::new()))]);
        assert_eq!(None, document_waveform(&empty));

        let absent = document_with(vec![audio_attribute(true, None)]);
        assert_eq!(None, document_waveform(&absent));

        // A regular audio file carries no waveform at all.
        let audio_file = document_with(vec![audio_attribute(false, None)]);
        assert_eq!(None, document_waveform(&audio_file));

        use grammers_client::tl;
        let not_audio = document_with(vec![tl::enums::DocumentAttribute::Filename(
            tl::types::DocumentAttributeFilename {
                file_name: "notes.txt".into(),
            },
        )]);
        assert_eq!(None, document_waveform(&not_audio));

        // An empty document (no payload) is not a crash either.
        let empty_document = grammers_client::media::Document {
            raw: grammers_client::tl::types::MessageMediaDocument {
                nopremium: false,
                spoiler: false,
                video: false,
                round: false,
                voice: false,
                document: None,
                alt_documents: None,
                video_cover: None,
                video_timestamp: None,
                ttl_seconds: None,
            },
        };
        assert_eq!(None, document_waveform(&empty_document));
    }

    #[test]
    fn oversized_waveform_is_trimmed_to_the_cap() {
        let oversized = vec![31u8; MAX_WAVEFORM_BYTES + 500];
        let document = document_with(vec![audio_attribute(true, Some(oversized))]);
        let waveform = document_waveform(&document).expect("waveform");
        assert_eq!(MAX_WAVEFORM_BYTES, waveform.len());
        assert!(waveform.iter().all(|amplitude| *amplitude <= 31));

        // The tail is dropped, the head is preserved byte for byte.
        let mut values: Vec<u8> = (0..=31).collect();
        values.resize(MAX_WAVEFORM_BYTES + 10, 31);
        let document = document_with(vec![audio_attribute(true, Some(values.clone()))]);
        let waveform = document_waveform(&document).expect("waveform");
        assert_eq!(&values[..MAX_WAVEFORM_BYTES], waveform.as_slice());
    }

    #[test]
    fn read_updates_map_to_history_events() {
        use grammers_client::tl;

        let inbox = tl::enums::Update::ReadHistoryInbox(tl::types::UpdateReadHistoryInbox {
            folder_id: None,
            peer: tl::enums::Peer::User(tl::types::PeerUser { user_id: 42 }),
            top_msg_id: None,
            max_id: 77,
            still_unread_count: 3,
            pts: 10,
            pts_count: 1,
        });
        assert_eq!(
            Some(RemoteUpdate::ReadHistory {
                chat_id: 42,
                max_id: 77,
                outgoing: false,
                unread_count: Some(3),
                unread_mark: None,
            }),
            raw_update(&inbox)
        );

        let outbox = tl::enums::Update::ReadHistoryOutbox(tl::types::UpdateReadHistoryOutbox {
            peer: tl::enums::Peer::Channel(tl::types::PeerChannel { channel_id: 9 }),
            max_id: 12,
            pts: 11,
            pts_count: 1,
        });
        assert_eq!(
            Some(RemoteUpdate::ReadHistory {
                chat_id: -1_000_000_000_009,
                max_id: 12,
                outgoing: true,
                unread_count: None,
                unread_mark: None,
            }),
            raw_update(&outbox)
        );

        let channel = tl::enums::Update::ReadChannelInbox(tl::types::UpdateReadChannelInbox {
            folder_id: None,
            channel_id: 9,
            max_id: 5,
            still_unread_count: 0,
            pts: 12,
        });
        assert_eq!(
            Some(RemoteUpdate::ReadHistory {
                chat_id: -1_000_000_000_009,
                max_id: 5,
                outgoing: false,
                unread_count: Some(0),
                unread_mark: None,
            }),
            raw_update(&channel)
        );

        let mark = tl::enums::Update::DialogUnreadMark(tl::types::UpdateDialogUnreadMark {
            unread: true,
            peer: tl::enums::DialogPeer::Peer(tl::types::DialogPeer {
                peer: tl::enums::Peer::User(tl::types::PeerUser { user_id: 7 }),
            }),
            saved_peer_id: None,
        });
        assert_eq!(
            Some(RemoteUpdate::ReadHistory {
                chat_id: 7,
                max_id: 0,
                outgoing: false,
                unread_count: None,
                unread_mark: Some(true),
            }),
            raw_update(&mark)
        );
    }

    fn profile_photo_with_sizes(sizes: Vec<tl::enums::PhotoSize>) -> tl::types::Photo {
        tl::types::Photo {
            has_stickers: false,
            id: 77,
            access_hash: 88,
            file_reference: vec![1, 2, 3],
            date: 1_700_000_000,
            sizes,
            video_sizes: None,
            dc_id: 4,
        }
    }

    fn ordinary_thumb(ty: &str, width: i32, height: i32, size: i32) -> tl::enums::PhotoSize {
        tl::enums::PhotoSize::Size(tl::types::PhotoSize {
            r#type: ty.to_string(),
            w: width,
            h: height,
            size,
        })
    }

    #[test]
    fn profile_photo_uses_the_largest_downloadable_size() {
        let photo = profile_photo_with_sizes(vec![
            tl::enums::PhotoSize::Empty(tl::types::PhotoSizeEmpty {
                r#type: "s".to_string(),
            }),
            ordinary_thumb("m", 100, 100, 900),
            ordinary_thumb("x", 320, 160, 4_000),
            // A larger canvas with no bytes cannot be downloaded.
            ordinary_thumb("y", 640, 640, 0),
            tl::enums::PhotoSize::PhotoStrippedSize(tl::types::PhotoStrippedSize {
                r#type: "i".to_string(),
                bytes: vec![1, 2, 3],
            }),
        ]);
        let picked = pick_profile_photo_thumb(&photo).expect("downloadable size");
        assert_eq!(51_200, profile_thumb_area(picked));
        assert_eq!(4_000, profile_thumb_bytes(picked));
        let download = profile_photo_download(&photo).expect("download request");
        assert_eq!(77, download.id);
        assert_eq!(88, download.access_hash);
        assert_eq!(vec![1, 2, 3], download.file_reference);
        assert_eq!("x", download.thumb_size);
        assert_eq!(4_000, download.size);
        assert_eq!(4, download.dc_id);
    }

    #[test]
    fn profile_photos_page_keeps_photo_entries_only() {
        let raw = profile_photo_with_sizes(vec![ordinary_thumb("m", 100, 100, 900)]);
        let page = tl::enums::photos::Photos::Photos(tl::types::photos::Photos {
            photos: vec![
                tl::enums::Photo::Empty(tl::types::PhotoEmpty { id: 1 }),
                tl::enums::Photo::Photo(raw),
            ],
            users: Vec::new(),
        });
        let photos = profile_photos_from_page(page);
        assert_eq!(1, photos.len());
        assert!(matches!(photos[0], tl::enums::Photo::Photo(_)));
    }

    #[test]
    fn saved_music_track_maps_audio_attributes() {
        use grammers_client::tl;

        let document = tl::types::Document {
            id: 77,
            access_hash: 11,
            file_reference: vec![1, 2],
            date: 1_700_000_000,
            mime_type: "audio/mpeg".to_string(),
            size: 4_096,
            thumbs: None,
            video_thumbs: None,
            dc_id: 2,
            attributes: vec![tl::enums::DocumentAttribute::Audio(
                tl::types::DocumentAttributeAudio {
                    voice: false,
                    duration: 215,
                    title: Some("Night Drive".to_string()),
                    performer: Some("Ayu".to_string()),
                    waveform: None,
                },
            )],
        };

        assert_eq!(
            Some(RemoteMusicTrack {
                document_id: 77,
                access_hash: 11,
                file_reference: vec![1, 2],
                title: "Night Drive".to_string(),
                performer: "Ayu".to_string(),
                duration_secs: 215,
                mime_type: "audio/mpeg".to_string(),
                size: 4_096,
            }),
            saved_music_track(&document)
        );
    }

    #[test]
    fn saved_music_track_skips_documents_without_audio() {
        use grammers_client::tl;

        let document = tl::types::Document {
            id: 78,
            access_hash: 12,
            file_reference: Vec::new(),
            date: 1_700_000_000,
            mime_type: "image/jpeg".to_string(),
            size: 64,
            thumbs: None,
            video_thumbs: None,
            dc_id: 2,
            attributes: Vec::new(),
        };

        assert_eq!(None, saved_music_track(&document));

        // An audio attribute without tags still maps: the UI falls back to a
        // generic label instead of hiding a playable file.
        let untagged = tl::types::Document {
            mime_type: "audio/ogg".to_string(),
            attributes: vec![tl::enums::DocumentAttribute::Audio(
                tl::types::DocumentAttributeAudio {
                    voice: false,
                    duration: -1,
                    title: None,
                    performer: None,
                    waveform: None,
                },
            )],
            ..document
        };
        let track = saved_music_track(&untagged).expect("untagged audio maps");
        assert_eq!("", track.title);
        assert_eq!("", track.performer);
        assert_eq!(0, track.duration_secs);
    }

    #[test]
    fn saved_music_page_drops_empty_documents_and_keeps_count() {
        use grammers_client::tl;

        let response = tl::enums::users::SavedMusic::Music(tl::types::users::SavedMusic {
            count: 5,
            documents: vec![
                tl::enums::Document::Empty(tl::types::DocumentEmpty { id: 1 }),
                tl::enums::Document::Document(tl::types::Document {
                    id: 2,
                    access_hash: 0,
                    file_reference: Vec::new(),
                    date: 0,
                    mime_type: "audio/mp4".to_string(),
                    size: 10,
                    thumbs: None,
                    video_thumbs: None,
                    dc_id: 2,
                    attributes: vec![tl::enums::DocumentAttribute::Audio(
                        tl::types::DocumentAttributeAudio {
                            voice: false,
                            duration: 60,
                            title: None,
                            performer: None,
                            waveform: None,
                        },
                    )],
                }),
            ],
        });

        let page = saved_music_page(response);
        assert_eq!(5, page.count);
        assert_eq!(1, page.tracks.len());
        assert_eq!(1, page.documents.len());
        assert_eq!(2, page.tracks[0].document_id);
    }

    #[test]
    fn saved_music_not_modified_is_an_empty_page() {
        use grammers_client::tl;

        // `hash = 0` should never produce this, but the answer must not be an
        // error: the caller shows the count and an empty list.
        let page = saved_music_page(tl::enums::users::SavedMusic::NotModified(
            tl::types::users::SavedMusicNotModified { count: 3 },
        ));

        assert_eq!(3, page.count);
        assert!(page.tracks.is_empty());
        assert!(page.documents.is_empty());
    }

    #[test]
    fn saved_music_input_document_keeps_id_hash_and_reference() {
        use grammers_client::tl;

        let document = tl::types::Document {
            id: 101,
            access_hash: 202,
            file_reference: vec![9, 8, 7],
            date: 0,
            mime_type: "audio/mpeg".to_string(),
            size: 1,
            thumbs: None,
            video_thumbs: None,
            dc_id: 2,
            attributes: Vec::new(),
        };
        let tl::enums::InputDocument::Document(input) = saved_music_input_document(&document)
        else {
            panic!("expected a concrete input document");
        };
        assert_eq!(101, input.id);
        assert_eq!(202, input.access_hash);
        assert_eq!(vec![9, 8, 7], input.file_reference);
    }

    #[test]
    fn only_file_reference_errors_trigger_the_retry() {
        assert!(is_file_reference_error(&MtError::Network(
            "request error: rpc error 400: FILE_REFERENCE_EXPIRED".into()
        )));
        assert!(is_file_reference_error(&MtError::Network(
            "request error: rpc error 400: FILE_REFERENCE_INVALID".into()
        )));
        assert!(!is_file_reference_error(&MtError::Network(
            "request error: rpc error 400: DOCUMENT_INVALID".into()
        )));
        assert!(!is_file_reference_error(&MtError::Config(
            "FILE_REFERENCE_EXPIRED".into()
        )));
    }

    #[test]
    fn stale_file_reference_is_retried_exactly_once() {
        let mut calls = 0;
        let size = retry_file_reference(|| {
            calls += 1;
            if calls == 1 {
                Err(MtError::Network(
                    "request error: rpc error 400: FILE_REFERENCE_EXPIRED".into(),
                ))
            } else {
                Ok(4096_u64)
            }
        })
        .expect("second attempt succeeds");
        assert_eq!(4096, size);
        assert_eq!(2, calls);

        let mut other_calls = 0;
        let error = retry_file_reference::<u64>(|| {
            other_calls += 1;
            Err(MtError::Network(
                "request error: rpc error 400: DOCUMENT_INVALID".into(),
            ))
        })
        .expect_err("unrelated errors are not retried");
        assert!(error.to_string().contains("DOCUMENT_INVALID"));
        assert_eq!(1, other_calls);
    }

    #[test]
    fn saved_music_privacy_key_is_supported() {
        use grammers_client::tl;

        assert!(matches!(
            privacy_key("saved_music").expect("saved music key maps"),
            tl::enums::InputPrivacyKey::SavedMusic
        ));
        assert!(privacy_key("nonexistent").is_err());
    }

    #[test]
    fn video_avatar_uses_the_largest_rendition() {
        use grammers_client::tl;

        let photo = tl::types::Photo {
            has_stickers: false,
            id: 7,
            access_hash: 8,
            file_reference: vec![1],
            date: 0,
            sizes: Vec::new(),
            video_sizes: Some(vec![
                tl::enums::VideoSize::Size(tl::types::VideoSize {
                    r#type: "v".into(),
                    w: 240,
                    h: 240,
                    size: 1_000,
                    video_start_ts: None,
                }),
                tl::enums::VideoSize::Size(tl::types::VideoSize {
                    r#type: "v".into(),
                    w: 480,
                    h: 480,
                    size: 4_000,
                    video_start_ts: None,
                }),
            ]),
            dc_id: 4,
        };
        let download = profile_video_download(&photo).expect("video is downloadable");
        assert_eq!(4_000, download.size as i32);
        assert_eq!("v", download.thumb_size);
        assert_eq!(4, download.dc_id);

        let still = tl::types::Photo {
            video_sizes: None,
            ..photo
        };
        assert!(profile_video_download(&still).is_none());
    }

    // ------------------------------------------------ dialog pagination

    fn archived_offset(id: i32) -> ArchivedOffset {
        ArchivedOffset {
            date: 1_000 - id,
            id,
            peer: tl::enums::InputPeer::Empty,
        }
    }

    /// Fake folder-1 server: newest id first, `offset_id` is exclusive.
    fn serve_archive(all: &[i32], cursor: &ArchivedDialogCursor, limit: usize) -> Vec<i32> {
        all.iter()
            .copied()
            .filter(|id| cursor.offset_id == 0 || *id < cursor.offset_id)
            .take(limit)
            .collect()
    }

    fn drain_archive(total: usize, limit: usize) -> (Vec<i32>, ArchivedDialogCursor) {
        let all: Vec<i32> = (1..=total as i32).rev().collect();
        let mut cursor = ArchivedDialogCursor::default();
        let mut seen = Vec::new();
        while !cursor.done {
            let requested = limit.min(100);
            let page = serve_archive(&all, &cursor, requested);
            if page.is_empty() {
                advance_archive_cursor(&mut cursor, 0, requested, Some(total), true, None);
                break;
            }
            let last = *page.last().expect("page is not empty");
            seen.extend(page.iter().copied());
            advance_archive_cursor(
                &mut cursor,
                page.len(),
                requested,
                Some(total),
                false,
                Some(archived_offset(last)),
            );
        }
        (seen, cursor)
    }

    #[test]
    fn archive_paging_covers_small_and_large_accounts_without_gaps() {
        for total in [0usize, 1, 99, 100, 101, 200, 1000, 5000, 10_000] {
            for limit in [1usize, 37, 100, 200] {
                let (seen, cursor) = drain_archive(total, limit);
                let expected: Vec<i32> = (1..=total as i32).rev().collect();
                assert_eq!(
                    expected, seen,
                    "total={total} limit={limit} lost or duplicated a dialog"
                );
                assert!(cursor.done, "total={total} limit={limit} not exhausted");
                assert_eq!(Some(total), cursor.total);
                assert_eq!(total, cursor.fetched);
            }
        }
    }

    #[test]
    fn archive_error_mid_page_keeps_the_cursor_and_resumes_without_duplicates() {
        let total = 1_000usize;
        let all: Vec<i32> = (1..=total as i32).rev().collect();
        let mut cursor = ArchivedDialogCursor::default();
        let mut seen = Vec::new();
        let mut failed_once = false;
        while !cursor.done {
            let requested = 100;
            if !failed_once && cursor.fetched >= 300 {
                // A failed request does not touch the cursor. The next attempt
                // asks for the same keyset position.
                failed_once = true;
                continue;
            }
            let page = serve_archive(&all, &cursor, requested);
            if page.is_empty() {
                advance_archive_cursor(&mut cursor, 0, requested, Some(total), true, None);
                break;
            }
            let last = *page.last().expect("page is not empty");
            seen.extend(page.iter().copied());
            advance_archive_cursor(
                &mut cursor,
                page.len(),
                requested,
                Some(total),
                false,
                Some(archived_offset(last)),
            );
        }
        assert!(failed_once);
        assert_eq!(all, seen);
        assert_eq!(Some(total), cursor.total);
        assert!(cursor.done);
    }

    #[test]
    fn archive_error_on_the_last_page_still_finishes_on_retry() {
        let total = 200usize;
        let all: Vec<i32> = (1..=total as i32).rev().collect();
        let mut cursor = ArchivedDialogCursor::default();
        // First page succeeds.
        let first = serve_archive(&all, &cursor, 100);
        advance_archive_cursor(
            &mut cursor,
            first.len(),
            100,
            Some(total),
            false,
            first.last().copied().map(archived_offset),
        );
        // The last page request fails: the cursor still points after page one.
        assert_eq!(101, cursor.offset_id);
        // Retry succeeds and ends the cursor.
        let last = serve_archive(&all, &cursor, 100);
        advance_archive_cursor(
            &mut cursor,
            last.len(),
            100,
            Some(total),
            false,
            last.last().copied().map(archived_offset),
        );
        assert!(cursor.done);
        assert_eq!(200, cursor.fetched);
    }

    #[test]
    fn archive_restart_replays_the_whole_folder_from_a_fresh_cursor() {
        let (first_seen, first_cursor) = drain_archive(1_000, 100);
        let (second_seen, second_cursor) = drain_archive(1_000, 100);
        assert_eq!(first_seen, second_seen);
        assert_eq!(first_cursor.fetched, second_cursor.fetched);
        // The cursor does not resume mid-list after a reconnect, so no dialog
        // is skipped.
        assert_eq!(1_000, second_seen.len());
    }

    #[test]
    fn archive_page_end_conditions_match_the_server_contract() {
        // Short page: done regardless of total.
        assert!(archive_page_finished(99, 100, Some(1_000), 99, false));
        // Full page with more to come.
        assert!(!archive_page_finished(100, 100, Some(1_000), 100, false));
        // Full page that reaches the reported total.
        assert!(archive_page_finished(100, 100, Some(100), 100, false));
        // A complete `Dialogs` response is always the end.
        assert!(archive_page_finished(100, 100, None, 100, true));
        // An empty folder.
        assert!(archive_page_finished(0, 1, Some(0), 0, false));
        // No total and an exactly full page is not the end.
        assert!(!archive_page_finished(100, 100, None, 100, false));
    }

    #[test]
    fn combined_total_waits_for_the_main_list_before_adding_archive() {
        assert_eq!(
            Some(700),
            combined_dialog_total(false, Some(700), Some(300))
        );
        assert_eq!(
            Some(1_000),
            combined_dialog_total(true, Some(700), Some(300))
        );
        assert_eq!(Some(700), combined_dialog_total(true, Some(700), None));
        assert_eq!(Some(300), combined_dialog_total(true, None, Some(300)));
        assert_eq!(None, combined_dialog_total(false, None, Some(300)));
        assert_eq!(
            Some(u32::MAX),
            combined_dialog_total(true, Some(usize::MAX), Some(1))
        );
    }

    #[test]
    fn empty_archive_page_marks_the_cursor_done() {
        let mut cursor = ArchivedDialogCursor::default();
        advance_archive_cursor(&mut cursor, 0, 100, None, false, None);
        assert!(cursor.done);
        assert!(cursor.started);
        assert_eq!(0, cursor.fetched);
    }

    #[test]
    fn repeated_keyset_offset_stops_the_cursor() {
        let mut cursor = ArchivedDialogCursor::default();
        advance_archive_cursor(
            &mut cursor,
            100,
            100,
            Some(1_000),
            false,
            Some(archived_offset(900)),
        );
        assert!(!cursor.done);
        // The same last dialog again would refetch the same page forever.
        advance_archive_cursor(
            &mut cursor,
            100,
            100,
            Some(1_000),
            false,
            Some(archived_offset(900)),
        );
        assert!(cursor.done);
    }
}
