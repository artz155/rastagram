//! Plain data structures shared by storage, sync and the UI layer.
//!
//! The types deliberately avoid Telegram-specific wire formats: the MTProto
//! adapter translates wire entities into these structures. That keeps the
//! storage schema and the UI stable while the network layer evolves.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ChatKind {
    Private,
    Group,
    Channel,
    SavedMessages,
    Secret,
}

impl ChatKind {
    pub fn as_str(self) -> &'static str {
        match self {
            ChatKind::Private => "private",
            ChatKind::Group => "group",
            ChatKind::Channel => "channel",
            ChatKind::SavedMessages => "saved",
            ChatKind::Secret => "secret",
        }
    }

    pub fn from_code(value: &str) -> Option<Self> {
        match value {
            "private" => Some(ChatKind::Private),
            "group" => Some(ChatKind::Group),
            "channel" => Some(ChatKind::Channel),
            "saved" => Some(ChatKind::SavedMessages),
            "secret" => Some(ChatKind::Secret),
            _ => None,
        }
    }
}

/// A dialog row as rendered by the chat list. `last_message_preview` and
/// `last_message_ts` are denormalised by storage so the list can be built with a
/// single indexed query and never touches the message table.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ChatSummary {
    pub id: i64,
    pub kind: ChatKind,
    pub title: String,
    pub last_message_preview: String,
    /// Unix seconds of the last activity; `0` when the chat has no messages.
    pub last_message_ts: i64,
    /// Server id of the message that produced the preview. Together with
    /// `last_message_ts` it defines "newer" without depending on wall-clock
    /// granularity (two messages can share a second).
    pub last_message_id: i64,
    pub unread_count: u32,
    pub pinned: bool,
    pub muted: bool,
    pub archived: bool,
    /// Dialog folder ids that contain this chat (server membership, already
    /// resolved through folder rules at sync time).
    pub folder_ids: Vec<i64>,
    /// Media kind of the message behind the preview, resolved from the cached
    /// message row. A photo/video/sticker without a caption has no text, so the
    /// chat list localises this kind instead of showing "No messages yet".
    /// `None` for text messages and service rows.
    pub last_message_media_kind: Option<crate::model::MediaKind>,
    /// ARGB colour derived from the chat id; computed once by the UI layer and
    /// persisted so list scrolling allocates nothing extra.
    pub avatar_color: u32,
}

/// A user-defined dialog folder ("папка") plus the unread total of its chats.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FolderSummary {
    pub id: i64,
    pub title: String,
    pub emoticon: Option<String>,
    /// Sort position as returned by Telegram; smaller renders first.
    pub sort_order: i64,
    pub unread_count: u32,
}

impl ChatSummary {
    pub fn display_title(&self) -> &str {
        if self.title.is_empty() {
            "(untitled)"
        } else {
            &self.title
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MessageStatus {
    Sending,
    Sent,
    Read,
    Failed,
}

impl MessageStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            MessageStatus::Sending => "sending",
            MessageStatus::Sent => "sent",
            MessageStatus::Read => "read",
            MessageStatus::Failed => "failed",
        }
    }

    pub fn from_code(value: &str) -> Option<Self> {
        match value {
            "sending" => Some(MessageStatus::Sending),
            "sent" => Some(MessageStatus::Sent),
            "read" => Some(MessageStatus::Read),
            "failed" => Some(MessageStatus::Failed),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MediaKind {
    Photo,
    Video,
    /// Round video message ("video note").
    VideoNote,
    Animation,
    Voice,
    Audio,
    Document,
    Sticker,
}

impl MediaKind {
    pub fn as_str(self) -> &'static str {
        match self {
            MediaKind::Photo => "photo",
            MediaKind::Video => "video",
            MediaKind::VideoNote => "video_note",
            MediaKind::Animation => "animation",
            MediaKind::Voice => "voice",
            MediaKind::Audio => "audio",
            MediaKind::Document => "document",
            MediaKind::Sticker => "sticker",
        }
    }

    pub fn from_code(value: &str) -> Option<Self> {
        match value {
            "photo" => Some(MediaKind::Photo),
            "video" => Some(MediaKind::Video),
            "video_note" => Some(MediaKind::VideoNote),
            "animation" => Some(MediaKind::Animation),
            "voice" => Some(MediaKind::Voice),
            "audio" => Some(MediaKind::Audio),
            "document" => Some(MediaKind::Document),
            "sticker" => Some(MediaKind::Sticker),
            _ => None,
        }
    }

    /// True for kinds displayed without a chat bubble background.
    pub fn is_sticker(self) -> bool {
        matches!(self, MediaKind::Sticker)
    }

    /// True when the media has a static thumbnail worth preloading.
    pub fn has_thumbnail(self) -> bool {
        matches!(
            self,
            MediaKind::Photo
                | MediaKind::Video
                | MediaKind::VideoNote
                | MediaKind::Animation
                | MediaKind::Sticker
        )
    }
}

/// Metadata of a downloadable media object. Bytes live in the media cache and
/// are never loaded with the message row.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MediaRef {
    pub id: String,
    pub kind: MediaKind,
    pub size_bytes: u64,
    pub mime_type: String,
    /// Pixel width of the original file, when Telegram reports it.
    pub width: Option<u32>,
    /// Pixel height of the original file, when Telegram reports it.
    pub height: Option<u32>,
    /// Playback duration in seconds for video/audio kinds.
    pub duration_secs: Option<u32>,
    /// Original file name for documents.
    pub file_name: Option<String>,
    /// Photo/video is a spoiler: the UI blurs it until the user taps.
    pub spoiler: bool,
    /// Voice/audio waveform: 5-bit amplitudes (`0..=31`), one per sample, as
    /// Telegram ships them in `documentAttributeAudio.waveform`. `None` for
    /// every kind without one and for files whose server payload omitted it.
    ///
    /// `#[serde(default)]` keeps JSON that predates schema v18 — cached
    /// fixtures, exports and old edit payloads — deserialisable; those decode
    /// to `None`.
    #[serde(default)]
    pub waveform: Option<Vec<u8>>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
/// One aggregated reaction on a message.
pub struct Reaction {
    pub emoticon: String,
    pub count: u32,
    /// The signed-in account reacted with this emoticon.
    pub chosen: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
/// Action of a persistent reply-keyboard button.
pub enum ReplyButtonKind {
    /// Sends the button text as a normal message.
    Text,
    RequestPhone,
    RequestLocation,
    RequestPoll,
    Other,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
/// One button of a bot's persistent reply keyboard.
pub struct ReplyButton {
    pub text: String,
    pub kind: ReplyButtonKind,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
/// Formatting carried by a message, independent of its text.
pub enum EntityKind {
    Bold,
    Italic,
    Underline,
    Strike,
    Code,
    Pre,
    Blockquote,
    Spoiler,
    /// Inline link whose visible text differs from the target (`url`).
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

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
/// One style span in a message, in UTF-16 code units like Telegram sends them.
pub struct MessageEntity {
    pub kind: EntityKind,
    pub offset: u32,
    pub length: u32,
    /// Target of a [EntityKind::TextUrl].
    pub url: Option<String>,
    /// Telegram document id of a [EntityKind::CustomEmoji]; the UI downloads
    /// the animated image with `telegram_load_custom_emoji`.
    ///
    /// Older rows were stored before the id was kept, so the field is optional
    /// and serde defaults it to `None` when the JSON column omits it.
    #[serde(default)]
    pub document_id: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
/// What pressing an inline keyboard button does.
pub enum InlineButtonKind {
    /// Bot callback data sent back with `messages.getBotCallbackAnswer`.
    Callback { data: Vec<u8> },
    /// Open a normal browser tab.
    Url(String),
    /// Open a Telegram web app inside the app's browser.
    WebView(String),
    /// Copy the attached text to the clipboard.
    Copy(String),
    /// Pre-fill the composer with `@bot query`.
    SwitchInline(String),
    /// Games, payments, disabled buttons and anything the UI cannot handle.
    Other,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
/// One button of an inline keyboard under a bot message.
pub struct InlineButton {
    pub text: String,
    pub kind: InlineButtonKind,
}

/// Link preview ("web page") attached to a text message by the server.
///
/// Only the fields the bubble renders are kept: the title, a short
/// description, the target URL and the site name. Every field is optional
/// because Telegram omits what the page did not publish.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WebPagePreview {
    pub title: Option<String>,
    pub description: Option<String>,
    pub url: Option<String>,
    pub site_name: Option<String>,
}

/// Phone card shared as `messageMediaContact`.
///
/// Telegram also ships a vCard body, but the bubble only renders the name and
/// the phone number, so the field is not persisted.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ContactCard {
    pub phone: String,
    pub first_name: String,
    pub last_name: String,
    /// Telegram account id of the contact; `0` when the sender is not a user.
    pub user_id: i64,
}

/// Result of a dice/roulette/slot throw (`messageMediaDice`).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DiceRoll {
    /// Emoticon of the die (`🎲`, `🎯`, `🏀`, `⚽`, …).
    pub emoticon: String,
    /// Face value the server rolled.
    pub value: i32,
}

/// Point or named place shared in a chat.
///
/// `title`/`address` are only filled for venues; a plain geo pin has neither.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct GeoPlace {
    pub lat: f64,
    pub long: f64,
    pub title: Option<String>,
    pub address: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Message {
    pub id: i64,
    pub chat_id: i64,
    pub sender_id: Option<i64>,
    /// Unix seconds, server time.
    pub sent_at: i64,
    pub text: String,
    pub outgoing: bool,
    pub status: MessageStatus,
    pub reply_to: Option<i64>,
    pub media: Option<MediaRef>,
    /// Deleted on the server but kept locally (anti-recall): the UI renders a
    /// placeholder instead of dropping the row.
    pub deleted: bool,
    /// Text was edited after sending; the previous versions are in
    /// `message_edits`.
    pub edited: bool,
    /// Aggregated reactions, in server order.
    pub reactions: Vec<Reaction>,
    /// Inline keyboard rows attached by a bot; empty for ordinary messages.
    pub markup: Vec<Vec<InlineButton>>,
    /// Bold/italic/code/link spans sent by the server.
    pub entities: Vec<MessageEntity>,
    /// Persistent reply keyboard carried by the message. `Some(empty)` hides a
    /// previously shown keyboard; `None` means the message does not touch it.
    pub reply_keyboard: Option<Vec<Vec<ReplyButton>>>,
    /// Name shown in the "Forwarded from …" header, when the message is forwarded.
    pub forward_from_name: Option<String>,
    /// Source user/chat id of a forwarded message, used when no name is given.
    pub forward_from_id: Option<i64>,
    /// Sender name reported with the message; survives in the local cache so
    /// group authors stay visible offline.
    pub sender_name: Option<String>,
    /// Link preview for a text message; `None` for plain text and for bubbles
    /// that already own the space with media or a poll.
    pub web_page: Option<WebPagePreview>,
    /// Shared phone card (`messageMediaContact`).
    pub contact: Option<ContactCard>,
    /// Dice throw (`messageMediaDice`).
    pub dice: Option<DiceRoll>,
    /// Pin or named place (`messageMediaGeo`/`messageMediaVenue`).
    pub location: Option<GeoPlace>,
}

/// One page of history, ordered newest first (`messages[0]` is the newest).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MessagePage {
    pub messages: Vec<Message>,
    /// Id to pass as `before_id` for the next older page; `None` at the end of
    /// locally cached history.
    pub next_before_id: Option<i64>,
    pub reached_start: bool,
}

impl MessagePage {
    pub fn empty() -> Self {
        Self {
            messages: Vec::new(),
            next_before_id: None,
            reached_start: true,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn kind_roundtrip_is_total() {
        for kind in [
            ChatKind::Private,
            ChatKind::Group,
            ChatKind::Channel,
            ChatKind::SavedMessages,
            ChatKind::Secret,
        ] {
            assert_eq!(ChatKind::from_code(kind.as_str()), Some(kind));
        }
        assert_eq!(ChatKind::from_code("nope"), None);
    }

    #[test]
    fn message_status_roundtrip() {
        for status in [
            MessageStatus::Sending,
            MessageStatus::Sent,
            MessageStatus::Read,
            MessageStatus::Failed,
        ] {
            assert_eq!(MessageStatus::from_code(status.as_str()), Some(status));
        }
    }

    #[test]
    fn empty_title_is_readable() {
        let chat = ChatSummary {
            id: 1,
            kind: ChatKind::Private,
            title: String::new(),
            last_message_preview: String::new(),
            last_message_ts: 0,
            last_message_id: 0,
            unread_count: 0,
            folder_ids: Vec::new(),
            last_message_media_kind: None,
            pinned: false,
            muted: false,
            archived: false,
            avatar_color: 0xFF54_9BE8,
        };
        assert_eq!(chat.display_title(), "(untitled)");
    }

    #[test]
    fn custom_emoji_document_id_roundtrips_and_old_json_still_decodes() {
        let entity = MessageEntity {
            kind: EntityKind::CustomEmoji,
            offset: 1,
            length: 2,
            url: None,
            document_id: Some(536_000_000_000_000_001),
        };
        let json = serde_json::to_string(&entity).unwrap();
        assert_eq!(
            entity,
            serde_json::from_str::<MessageEntity>(&json).unwrap()
        );

        // Rows written before the field existed omit it entirely.
        let old = r#"{"kind":"CustomEmoji","offset":1,"length":2,"url":null}"#;
        let decoded: MessageEntity = serde_json::from_str(old).unwrap();
        assert_eq!(EntityKind::CustomEmoji, decoded.kind);
        assert_eq!(None, decoded.document_id);

        // A plain span keeps `None` on the way out too.
        let plain = MessageEntity {
            kind: EntityKind::Bold,
            offset: 0,
            length: 4,
            url: None,
            document_id: None,
        };
        let json = serde_json::to_string(&plain).unwrap();
        assert_eq!(plain, serde_json::from_str::<MessageEntity>(&json).unwrap());
    }

    fn voice_media() -> MediaRef {
        MediaRef {
            id: "55".into(),
            kind: MediaKind::Voice,
            size_bytes: 2048,
            mime_type: "audio/ogg".into(),
            width: None,
            height: None,
            duration_secs: Some(4),
            file_name: None,
            spoiler: false,
            waveform: Some(vec![0, 5, 31]),
        }
    }

    #[test]
    fn media_ref_waveform_roundtrips_and_old_json_decodes_to_none() {
        let media = voice_media();
        let json = serde_json::to_string(&media).unwrap();
        assert!(json.contains("\"waveform\":[0,5,31]"));
        assert_eq!(media, serde_json::from_str::<MediaRef>(&json).unwrap());

        // Rows/payloads written before the field existed omit it entirely.
        let old = r#"{"id":"55","kind":"voice","size_bytes":2048,"mime_type":"audio/ogg","width":null,"height":null,"duration_secs":4,"file_name":null,"spoiler":false}"#;
        let decoded: MediaRef = serde_json::from_str(old).unwrap();
        assert_eq!(MediaKind::Voice, decoded.kind);
        assert_eq!(None, decoded.waveform);

        // A kind without a waveform keeps `None` on the way out too.
        let mut photo = voice_media();
        photo.kind = MediaKind::Photo;
        photo.mime_type = "image/jpeg".into();
        photo.waveform = None;
        let json = serde_json::to_string(&photo).unwrap();
        assert!(json.contains("\"waveform\":null"));
        assert_eq!(photo, serde_json::from_str::<MediaRef>(&json).unwrap());
    }
}
