package com.ayurust.data.model

/** UI-facing domain models. The FFI layer is mapped into these types so the UI
 *  never depends on generated UniFFI code and can be unit-tested on the JVM. */

enum class ChatKind { PRIVATE, GROUP, CHANNEL, SAVED_MESSAGES, SECRET }

data class Chat(
    val id: Long,
    val kind: ChatKind,
    val title: String,
    val lastMessagePreview: String,
    val lastMessageTs: Long,
    val lastMessageId: Long = 0,
    val unreadCount: Int,
    val pinned: Boolean,
    val muted: Boolean,
    val archived: Boolean,
    val avatarColor: Int,
    /** Dialog folders containing this chat (server membership). */
    val folderIds: List<Long> = emptyList(),
) {
    val displayTitle: String get() = title.ifBlank { "(untitled)" }
}

enum class MessageStatus { SENDING, SENT, READ, FAILED }

enum class MediaKind { PHOTO, VIDEO, VIDEO_NOTE, ANIMATION, VOICE, AUDIO, DOCUMENT, STICKER }

/** A server-side dialog folder ("папка") shown as a tab above the chat list. */
data class Folder(
    val id: Long,
    val title: String,
    val emoticon: String?,
    val unreadCount: Int,
)

data class MediaRef(
    val id: String,
    val kind: MediaKind,
    val sizeBytes: Long,
    val mimeType: String,
    val width: Int? = null,
    val height: Int? = null,
    val durationSecs: Int? = null,
    val fileName: String? = null,
    /** Spoiler media is blurred until tapped. */
    val spoiler: Boolean = false,
)

data class Reaction(
    val emoticon: String,
    val count: Int,
    val chosen: Boolean,
)

/** One answer of a Telegram poll with its current voter count. */
data class PollOption(
    val text: String,
    val voters: Int,
)

/**
 * Poll or quiz attached to a message. [chosen] is the zero-based index of the
 * answer the signed-in account voted for, when it voted.
 */
data class Poll(
    val id: Long,
    val question: String,
    val options: List<PollOption>,
    val totalVoters: Int,
    val chosen: Int? = null,
    val closed: Boolean = false,
    val quiz: Boolean = false,
)

data class Message(
    val id: Long,
    val chatId: Long,
    val senderId: Long?,
    val sentAt: Long,
    val text: String,
    val outgoing: Boolean,
    val status: MessageStatus,
    val replyTo: Long?,
    val media: MediaRef?,
    /** Deleted on the server, kept locally by anti-recall. */
    val deleted: Boolean = false,
    /** Edited after sending; the bubble shows an "edited" marker. */
    val edited: Boolean = false,
    val reactions: List<Reaction> = emptyList(),
    /** Poll or quiz carried by the message, when it has one. */
    val poll: Poll? = null,
    /**
     * Telegram album id. Consecutive photo messages sharing it are rendered as
     * one grid; `null` means the photo is standalone.
     */
    val groupedId: Long? = null,
    /** Inline keyboard rows attached by a bot; empty for ordinary messages. */
    val markup: List<List<InlineButton>> = emptyList(),
    /** Bold/italic/code/link spans sent by the server. */
    val entities: List<TextEntity> = emptyList(),
    /** Bot reply keyboard carried by the message; empty list hides it, null means no change. */
    val replyKeyboard: List<List<ReplyButton>>? = null,
    /** Display name in the "Forwarded from …" header. */
    val forwardFromName: String? = null,
    /** Source chat id of a forwarded message. */
    val forwardFromId: Long? = null,
)

/** Formatting kind of a [TextEntity]. */
enum class EntityKind {
    BOLD, ITALIC, UNDERLINE, STRIKE, CODE, PRE, BLOCKQUOTE, SPOILER,
    TEXT_URL, URL, EMAIL, PHONE, MENTION, HASHTAG, BOT_COMMAND, CUSTOM_EMOJI, OTHER,
}

/** Action of a persistent reply-keyboard button. */
enum class ReplyButtonKind { TEXT, REQUEST_PHONE, REQUEST_LOCATION, REQUEST_POLL, OTHER }

/** One button of a bot's persistent reply keyboard. */
data class ReplyButton(val text: String, val kind: ReplyButtonKind)

/**
 * One style span. [offset] and [length] are UTF-16 code units, exactly as
 * Telegram sends them, so they index Kotlin strings directly.
 */
data class TextEntity(
    val kind: EntityKind,
    val offset: Int,
    val length: Int,
    val url: String? = null,
)

/** What pressing an inline keyboard button does. */
sealed interface InlineButtonKind {
    /** Send the bytes back to the bot with `messages.getBotCallbackAnswer`. */
    data class Callback(val data: ByteArray) : InlineButtonKind

    /** Open the URL in the system browser. */
    data class Url(val url: String) : InlineButtonKind

    /** Open the URL as a Telegram web app. */
    data class WebView(val url: String) : InlineButtonKind

    /** Copy the text to the clipboard. */
    data class Copy(val text: String) : InlineButtonKind

    /** Switch to the bot's inline mode with a pre-filled query. */
    data class SwitchInline(val query: String) : InlineButtonKind

    /** Games, payments and disabled buttons: shown but not actionable. */
    data object Other : InlineButtonKind
}

data class InlineButton(val text: String, val kind: InlineButtonKind)

/** A bot's answer to a pressed callback button. */
data class CallbackAnswer(
    val message: String? = null,
    val url: String? = null,
    val alert: Boolean = false,
)

/** A message kept locally after being deleted on the server (anti-recall). */
data class DeletedMessage(
    val chatId: Long,
    val chatTitle: String,
    val message: Message,
)

/** One previous revision of an edited message. */
data class MessageEdit(val text: String, val editedAt: Long)

data class MessagePage(
    val messages: List<Message>,
    val nextBeforeId: Long?,
    val reachedStart: Boolean,
)

data class CoreStats(
    val schemaVersion: Long,
    val chats: Long,
    val messages: Long,
    val databaseBytes: Long,
    val settings: Long,
)

data class GhostSettings(
    val hideOnlineStatus: Boolean = false,
    val hideTyping: Boolean = false,
    val hideReadReceipts: Boolean = false,
    val hideStoryViews: Boolean = false,
) {
    val anyEnabled: Boolean
        get() = hideOnlineStatus || hideTyping || hideReadReceipts || hideStoryViews
}

/** Only the fields that are present are written; `null` means "leave as is". */
data class GhostSettingsPatch(
    val hideOnlineStatus: Boolean? = null,
    val hideTyping: Boolean? = null,
    val hideReadReceipts: Boolean? = null,
    val hideStoryViews: Boolean? = null,
)

enum class GhostAction { READ_HISTORY, READ_MENTIONS, SET_TYPING, UPDATE_ONLINE, READ_STORIES }

data class GhostDecision(val allowed: Boolean, val reason: String?) {
    companion object {
        val ALLOW = GhostDecision(true, null)
    }
}

data class GhostAuditEntry(
    val atUnixMs: Long,
    val method: String,
    val suppressed: Boolean,
    val reason: String?,
)

enum class CoreLifecycleState { FOREGROUND, BACKGROUND, IDLE, RECONNECTING, TERMINATED }

sealed interface LifecycleEffect {
    data object ResumeSync : LifecycleEffect
    data object PauseSync : LifecycleEffect
    data object CancelBackgroundWork : LifecycleEffect
    data object ReleaseCaches : LifecycleEffect
    data object FlushPendingWrites : LifecycleEffect
    data class ScheduleReconnect(val delayMs: Long) : LifecycleEffect
    data object CancelReconnect : LifecycleEffect
    data object CloseNetwork : LifecycleEffect
}

sealed interface BridgeStatus {
    data object Idle : BridgeStatus
    data object Loading : BridgeStatus
    data class Ready(val coreVersion: String) : BridgeStatus
    /** Native library or database unavailable; UI must stay usable. */
    data class Unavailable(val reason: String) : BridgeStatus
}

enum class StartupPhase {
    /** UI is already on screen with whatever is cached. */
    UiVisible,

    /** Rust core is opening SQLite and migrating the schema. */
    CoreLoading,

    /** First page of local dialogs is available. */
    LocalDataReady,

    /** Network sync is not part of this milestone. */
    SyncDeferred,

    Failed,
}

data class StartupState(
    val phase: StartupPhase = StartupPhase.UiVisible,
    val bridgeStatus: BridgeStatus = BridgeStatus.Idle,
    val detail: String? = null,
)

enum class TelegramLoginStep { IDLE, AWAITING_CODE, AWAITING_PASSWORD, AUTHORIZED }

/**
 * One poll of the QR login: [url] is the `tg://login?token=...` payload to draw
 * as a QR image, [expiresAt] its Unix expiry, and [auth] the resulting login
 * state (it becomes authorized once the phone confirms).
 */
data class QrLoginState(
    val url: String? = null,
    val expiresAt: Long = 0,
    val auth: TelegramAuthState = TelegramAuthState(),
)

/** One story item shown in the viewer. */
data class Story(
    val id: Long,
    val peerId: Long,
    val date: Long,
    val expires: Long,
    val viewed: Boolean,
    val caption: String,
    val sentReaction: String? = null,
    val media: MediaRef?,
)

/** All active stories of one peer. */
data class StoryPeer(
    val peerId: Long,
    val title: String,
    val maxReadId: Long,
    val stories: List<Story>,
) {
    val hasUnread: Boolean get() = stories.any { !it.viewed }
}

/** An account that reacted to a message, with the emoji it left. */
data class ReactionActor(
    val userId: Long,
    val name: String,
    val username: String?,
    val emoticon: String,
    val date: Long,
)

/** One viewer of a story, with the reaction they left (if any). */data class StoryViewer(
    val userId: Long,
    val name: String,
    val username: String?,
    val date: Long,
    val reaction: String?,
)

/** Name, username and phone of the signed-in account. */
data class SelfProfile(
    val id: Long,
    val name: String,
    val username: String?,
    val phone: String?,
    val premium: Boolean = false,
)

/** Public profile of another account, opened from a private chat title. */
data class UserProfile(
    val userId: Long,
    val name: String,
    val username: String?,
    val phone: String?,
    /** Empty when the account has no bio. */
    val bio: String,
    val premium: Boolean = false,
    /** The signed-in account has blocked this user. */
    val blocked: Boolean = false,
    val presence: Presence = Presence.Unknown,
    /** The user is in the account's contact list. */
    val isContact: Boolean = false,
)

/** Online / last seen state of another account. */
sealed interface Presence {
    data object Online : Presence
    data class Offline(val wasOnline: Long) : Presence
    data object Recently : Presence
    data object LastWeek : Presence
    data object LastMonth : Presence
    data object Unknown : Presence
}

/** A group or channel shared with another account. */
data class CommonChat(
    val id: Long,
    val title: String,
    val kind: ChatKind,
)

/** One device signed into the account. */
data class Session(
    val hash: Long,
    val device: String,
    val platform: String,
    val appName: String,
    val ip: String,
    val country: String,
    val createdAt: Long,
    val activeAt: Long,
    /** This device is the one the app is running on. */
    val current: Boolean,
)

/** Value of an account privacy rule. */
enum class PrivacyValue { EVERYBODY, CONTACTS, NOBODY, CUSTOM }

/** What a peer is doing in a chat right now. */
enum class TypingKind { TYPING, RECORDING, UPLOADING, CHOOSING }

/** One account in the block list. */
data class BlockedUser(val userId: Long, val name: String)

/** A slash command advertised by a bot. */
data class BotCommand(val command: String, val description: String)

data class Contact(
    val userId: Long,
    val name: String,
    val username: String?,
    val phone: String?,
)

/** One member of a group, megagroup or channel. */
data class Participant(
    val userId: Long,
    val name: String,
    val username: String?,
    val bot: Boolean,
    /** Creator or administrator of the chat. */
    val admin: Boolean = false,
)

data class Sticker(
    val id: Long,
    val emoji: String,
    val mimeType: String,
    val animated: Boolean,
)

data class TelegramAuthState(    val step: TelegramLoginStep = TelegramLoginStep.IDLE,
    val authorized: Boolean = false,
    val me: String? = null,
    val phone: String? = null,
    val passwordHint: String? = null,
)

data class PluginScript(
    val path: String,
    val entry: String,
    val storageAllowed: Boolean,
)

data class PluginPermission(val name: String, val risk: String)

data class PluginInfo(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val runtime: String,
    val enabled: Boolean,
    val trust: String,
    val permissions: List<PluginPermission>,
    val granted: List<String>,
    val crashCount: Int,
    val lastFailure: String?,
)

data class PluginInspection(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val runtime: String,
    val permissions: List<PluginPermission>,
    val signaturePresent: Boolean,
    val signatureValid: Boolean,
    val signerKey: String?,
    val signerTrusted: Boolean,
    val fileCount: Int,
    val totalBytes: Long,
)

data class MessageSearchHit(
    val chatId: Long,
    val chatTitle: String,
    val messageId: Long,
    val sentAt: Long,
    val outgoing: Boolean,
    val preview: String,
)
