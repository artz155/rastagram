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

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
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
}

/// One page of history, ordered newest first (`messages[0]` is the newest).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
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
            pinned: false,
            muted: false,
            archived: false,
            avatar_color: 0xFF54_9BE8,
        };
        assert_eq!(chat.display_title(), "(untitled)");
    }
}
