package com.ayurust.data.model

import java.net.URI
import java.util.Locale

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
    /**
     * Media kind behind [lastMessagePreview] when the last message has no text
     * of its own (photo, video, sticker…). The list localises it instead of
     * showing "No messages yet"; null for text and service rows.
     */
    val lastMessageMediaKind: MediaKind? = null,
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

/** One cursor-based server dialog sync page (applied to SQLite by Rust). */
data class DialogSyncPage(
    val applied: Int,
    /** Best-known server count (main list + archive); null when unavailable. */
    val total: Int?,
    val exhausted: Boolean,
    /** 1-based page counter since the last cursor reset. */
    val page: Int,
    val archived: Boolean = false,
    /** Non-fatal failure; the cursor stays at its last successful position. */
    val error: String? = null,
)

enum class DialogSyncState { IDLE, SYNCING, COMPLETE, ERROR }

/**
 * Progress of the local dialog cache versus the server. Shown in diagnostics;
 * contains no message text or other personal content.
 */
data class DialogSyncDiagnostics(
    val serverCount: Int? = null,
    val sqliteCount: Int? = null,
    val folderCount: Int? = null,
    val state: DialogSyncState = DialogSyncState.IDLE,
    val pages: Int = 0,
    val lastSuccessAt: Long? = null,
    val lastError: String? = null,
)

/** Server-side folder rule set, including the chats it includes and excludes. */
data class DialogFolder(
    val id: Long,
    val title: String,
    val emoticon: String?,
    /** Dialog ids this folder always includes. */
    val includeIds: List<Long> = emptyList(),
    /** Dialog ids this folder always excludes. */
    val excludeIds: List<Long> = emptyList(),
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
    /** Telegram voice/audio waveform: 5-bit samples (0..31), possibly empty. */
    val waveform: List<Int> = emptyList(),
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

/**
 * Phone card shared in a chat (`messageMediaContact`). [userId] is `0` when the
 * sender did not attach an account.
 */
data class ContactCard(
    val phone: String,
    val firstName: String,
    val lastName: String,
    val userId: Long,
) {
    /** Non-blank name parts joined with a space; the phone when no name is set. */
    val displayName: String
        get() = listOf(firstName, lastName)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifEmpty { phone.trim() }
}

/** Dice/roulette throw (`messageMediaDice`); rendered without animation. */
data class DiceRoll(
    val emoticon: String,
    val value: Int,
) {
    /** `🎲 4`: the die emoticon followed by the rolled face. */
    val label: String
        get() = if (emoticon.isBlank()) value.toString() else "${emoticon.trim()} $value"
}

/** Static pin or venue shared in a chat (`messageMediaGeo`/`messageMediaVenue`). */
data class GeoPlace(
    val lat: Double,
    val long: Double,
    val title: String? = null,
    val address: String? = null,
) {
    /** `55.75, 37.62`; two decimals are enough for a bubble. */
    val coordinates: String
        get() = "${formatCoordinate(lat)}, ${formatCoordinate(long)}"

    /** `Название · адрес · 55.75, 37.62`, skipping the parts Telegram omitted. */
    val displayLine: String
        get() = listOfNotNull(
            title?.trim()?.takeIf { it.isNotEmpty() },
            address?.trim()?.takeIf { it.isNotEmpty() },
            coordinates,
        ).joinToString(" · ")
}

private fun formatCoordinate(value: Double): String {
    val rounded = String.format(Locale.US, "%.2f", value)
    return rounded.trimEnd('0').trimEnd('.')
}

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
    /** Sender name reported with the message and kept in the local cache. */
    val senderName: String? = null,
    /** Published on behalf of the group itself by an anonymous administrator. */
    val anonymousAdmin: Boolean = false,
    /** Link preview of a text message, when Telegram attached one. */
    val webPage: WebPagePreview? = null,
    /** Shared phone card, when the message is a contact. */
    val contact: ContactCard? = null,
    /** Dice throw, when the message is a die/roulette result. */
    val dice: DiceRoll? = null,
    /** Static pin or venue, when the message shares a place. */
    val location: GeoPlace? = null,
)

/**
 * Link preview ("web page") attached by Telegram to a text message. All fields
 * are optional because the server omits whatever the page does not publish.
 */
data class WebPagePreview(
    val title: String? = null,
    val description: String? = null,
    val url: String? = null,
    val siteName: String? = null,
) {
    companion object {
        /**
         * Trims the server strings and treats a blank value as absent. Returns
         * `null` when nothing is left to render.
         */
        fun from(
            title: String?,
            description: String?,
            url: String?,
            siteName: String?,
        ): WebPagePreview? {
            val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            val cleanDescription = description?.trim()?.takeIf { it.isNotEmpty() }
            val cleanUrl = url?.trim()?.takeIf { it.isNotEmpty() }
            val cleanSite = siteName?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanTitle == null && cleanDescription == null && cleanUrl == null && cleanSite == null) {
                return null
            }
            return WebPagePreview(
                title = cleanTitle,
                description = cleanDescription,
                url = cleanUrl,
                siteName = cleanSite,
            )
        }
    }
}

/**
 * Preview the bubble may draw under the text, or `null` when it must stay
 * clean. Media and polls already own the bubble; the card needs a title or an
 * openable http(s) link, and a non-http URL is dropped so a tap can never hand
 * an arbitrary scheme to the platform.
 */
fun Message.displayableWebPage(): WebPagePreview? {
    if (media != null || poll != null) return null
    val preview = webPage ?: return null
    val openableUrl = preview.url?.takeIf(::isHttpLink)
    // A card with neither a title nor an openable link has nothing to say.
    if (preview.title == null && openableUrl == null) return null
    return if (openableUrl == preview.url) preview else preview.copy(url = openableUrl)
}

private fun isHttpLink(value: String): Boolean {
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
    return (scheme == "http" || scheme == "https") && !uri.host.isNullOrEmpty()
}

/**
 * Caption the bubble draws under a location card. The MTProto layer stores a
 * readable coordinate/title line in [Message.text] so the dialog list is not
 * empty; that synthesized line is not a caption and must not be repeated.
 */
fun Message.locationCaption(): String? {
    val place = location ?: return null
    val body = text.trim()
    if (body.isEmpty()) return null
    if (body == place.title?.trim() || body == place.address?.trim()) return null
    if (body.startsWith("📍")) return null
    return body
}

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
    /** Custom-emoji document id for [EntityKind.CUSTOM_EMOJI]; null otherwise. */
    val documentId: Long? = null,
)

/** An on-disk custom-emoji image prepared by the native core. */
data class CustomEmojiFile(
    val documentId: Long,
    val path: String,
    val mimeType: String,
)

/** A metric with its value in the previous reporting period. */
data class StatValue(
    val current: Double,
    val previous: Double,
    val growthPercent: Double,
)

/** One account in a megagroup statistics report. */
data class TopPoster(
    val userId: Long,
    val name: String,
    val messages: Int,
    val avgChars: Int,
)

data class TopAdmin(
    val userId: Long,
    val name: String,
    val deleted: Int,
    val kicked: Int,
    val banned: Int,
)

data class TopInviter(
    val userId: Long,
    val name: String,
    val invited: Int,
)

/** Views, shares and reactions of one recent post. */
data class PostInteractions(
    val messageId: Long,
    val views: Int,
    val shares: Int,
    val reactions: Int,
)

/**
 * Statistics of a channel or supergroup. Broadcast channels fill the follower
 * and per-post fields; megagroups fill members/messages/viewers/posters and the
 * top-account lists.
 */
data class ChatStats(
    val broadcast: Boolean,
    val periodMinDate: Long,
    val periodMaxDate: Long,
    val followers: StatValue? = null,
    val viewsPerPost: StatValue? = null,
    val sharesPerPost: StatValue? = null,
    val reactionsPerPost: StatValue? = null,
    val enabledNotificationsPercent: Double? = null,
    val members: StatValue? = null,
    val messages: StatValue? = null,
    val viewers: StatValue? = null,
    val posters: StatValue? = null,
    val topPosters: List<TopPoster> = emptyList(),
    val topAdmins: List<TopAdmin> = emptyList(),
    val topInviters: List<TopInviter> = emptyList(),
    val recentPosts: List<PostInteractions> = emptyList(),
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
data class MessageEdit(
    val text: String,
    val editedAt: Long,
    /** `MediaKind` code of the attachment that was current before the edit. */
    val mediaKind: String? = null,
    val mediaId: String? = null,
)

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
    /** Send a read receipt after a successful outgoing message. */
    val markReadAfterSend: Boolean = false,
) {
    /** Whether any status call is suppressed; the post-send receipt is not one. */
    val anyEnabled: Boolean
        get() = hideOnlineStatus || hideTyping || hideReadReceipts || hideStoryViews
}

/** Only the fields that are present are written; `null` means "leave as is". */
data class GhostSettingsPatch(
    val hideOnlineStatus: Boolean? = null,
    val hideTyping: Boolean? = null,
    val hideReadReceipts: Boolean? = null,
    val hideStoryViews: Boolean? = null,
    val markReadAfterSend: Boolean? = null,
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
 * One exported QR login token returned by `telegramLoginQrStart`: [token] is
 * handed back to every poll, [url] is drawn as a QR image and [expiresAt] is
 * its Unix expiry (zero when there is no code, e.g. during a DC migration).
 */
data class QrLoginCode(
    val token: ByteArray = ByteArray(0),
    val url: String = "",
    val expiresAt: Long = 0,
) {
    val hasCode: Boolean get() = token.isNotEmpty() && url.isNotEmpty()
}

/**
 * UI state of the QR panel: the code on screen, the last poll status and the
 * login state Telegram reported.
 */
data class QrLoginState(
    val code: QrLoginCode = QrLoginCode(),
    val status: QrLoginStatus = QrLoginStatus.WAITING,
    val auth: TelegramAuthState = TelegramAuthState(),
)

/** Parsed `telegramLoginQrPoll` result. */
sealed interface QrLoginStatus {
    /** The phone has not confirmed the code yet. */
    data object WAITING : QrLoginStatus

    /** The phone confirmed; the session is signed in. */
    data object SUCCESS : QrLoginStatus

    /** The account lives on another DC; the token is imported there. */
    data class MIGRATE(val dcId: Int) : QrLoginStatus

    /** Two-step verification is on; the password form finishes the login. */
    data object PASSWORD : QrLoginStatus

    /** Telegram rejected the code; a fresh one must be exported. */
    data object EXPIRED : QrLoginStatus

    /** A status this client does not understand; treated as waiting. */
    data class UNKNOWN(val raw: String) : QrLoginStatus

    companion object {
        /** Maps the FFI wire format (`"migrate:2"`) to a typed status. */
        fun fromWire(raw: String): QrLoginStatus {
            val value = raw.trim()
            if (value.startsWith("migrate:")) {
                val dc = value.removePrefix("migrate:").toIntOrNull()
                return if (dc != null && dc > 0) MIGRATE(dc) else UNKNOWN(value)
            }
            return when (value) {
                "waiting" -> WAITING
                "success" -> SUCCESS
                "password" -> PASSWORD
                "expired" -> EXPIRED
                else -> UNKNOWN(value)
            }
        }
    }
}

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

/** Name, username, phone and bio of the signed-in account. */
data class SelfProfile(
    val id: Long,
    val name: String,
    val username: String?,
    val phone: String?,
    /** Empty when the account has no bio. */
    val bio: String = "",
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

/** One historical profile picture downloaded into the app cache. */
data class ProfilePhoto(
    val id: Long,
    /** Server date in unix seconds. */
    val date: Long,
    /** Absolute path of the cached JPEG thumbnail. */
    val path: String,
    /** Absolute path of the animated avatar video, when Telegram exposes one. */
    val videoPath: String? = null,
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

/**
 * One track of a Telegram profile's saved music. [title] and [performer] are
 * empty when the uploader did not tag the file. [accessHash] and
 * [fileReference] come from the listing and are required to save, remove or
 * reorder the track.
 */
data class MusicTrack(
    val documentId: Long,
    val title: String,
    val performer: String,
    val durationSecs: Int,
    val mimeType: String,
    val size: Long,
    val accessHash: Long = 0L,
    val fileReference: ByteArray = ByteArray(0),
) {
    /**
     * Portable mutation reference; [afterId] names the saved track this one
     * should follow, `null` moves it to the top of the profile list.
     */
    fun reference(afterId: Long? = null): SavedMusicRef =
        SavedMusicRef(documentId, accessHash, fileReference.copyOf(), afterId)
}

/** A saved-music document plus its optional position after another track. */
data class SavedMusicRef(
    val documentId: Long,
    val accessHash: Long,
    val fileReference: ByteArray,
    val afterId: Long? = null,
)

/** One page of a profile's saved music; [count] is the total on the profile. */
data class SavedMusic(
    val count: Int,
    val tracks: List<MusicTrack> = emptyList(),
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
    /** Raw Telegram access hash used to delete the contact. */
    val accessHash: Long = 0,
    /** `false` only when importing a phone found no Telegram account. */
    val imported: Boolean = true,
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

/**
 * Default rights of an ordinary member in a group, plus the signed-in account's
 * own role. `false` means the server would reject that action for a plain
 * participant; megagroups restrict members through default banned rights.
 */
data class GroupPermissions(
    val canPost: Boolean,
    val canSendMedia: Boolean,
    val canCreatePolls: Boolean,
    /** The account is the owner or an administrator of the chat. */
    val isAdmin: Boolean,
)

/**
 * One pending request to join a channel or megagroup. Only administrators
 * receive these rows: the fetch fails for everybody else instead of returning
 * an empty list.
 */
data class JoinRequest(
    val userId: Long,
    val name: String,
    val username: String?,
    /** Unix seconds of the request. */
    val date: Long,
    /** Message attached by the requester, when the invite link asks for one. */
    val bio: String? = null,
)

/**
 * One invite link of a group or channel, as an administrator sees it.
 *
 * [limit] and [expireDate] are null for unlimited and permanent links, matching
 * Telegram's optional wire fields. [createdBy] is the display name of the
 * administrator who created the link, when the server resolved that account.
 */
data class InviteLink(
    val link: String,
    val title: String? = null,
    val revoked: Boolean = false,
    /** The chat's primary link: it can be revoked and replaced, not deleted. */
    val permanent: Boolean = false,
    /** Accounts that joined through this link. */
    val usage: Long = 0,
    /** Join cap; null means unlimited. */
    val limit: Long? = null,
    /** Unix seconds after which the link stops working; null is forever. */
    val expireDate: Long? = null,
    val createdBy: String? = null,
)

/**
 * One entry of a channel's administrator journal. [action] is a stable event
 * type such as `participant_join`; the UI localizes it through
 * `humanizeAdminAction`.
 */
data class AdminLogEntry(
    val id: Long,
    /** Display name of the actor; empty for system events. */
    val userName: String,
    val action: String,
    /** Unix seconds of the event. */
    val date: Long,
)

data class Sticker(
    val id: Long,
    val emoji: String,
    val mimeType: String,
    val animated: Boolean,
)

/**
 * One sticker set installed on the account. [id] is unsigned on the wire, so it
 * keeps the full `ULong` range; [accessHash] is the opaque token required to
 * uninstall the set.
 */
data class StickerSet(
    val id: ULong,
    val accessHash: Long,
    val title: String,
    val count: Int,
    val hasThumb: Boolean,
    val archived: Boolean,
)

/**
 * One sticker of a previewed set. Metadata only: the preview grid never holds
 * bytes, and [accessHash] is what a later download or send call needs.
 */
data class StickerItem(
    val id: Long,
    val accessHash: Long,
    /** Emoji the sticker is bound to; blank when the set omits it. */
    val emoji: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
)

/**
 * Contents of one sticker set opened in the preview screen. [count] is the
 * server-reported size of the whole set; [stickers] stops at 120 items.
 * [setType] is a stable machine value (`regular`, `mask`, `emoji`).
 */
data class StickerPreview(
    val id: ULong,
    val accessHash: Long,
    val title: String,
    val shortName: String,
    val setType: String,
    val count: Int,
    val archived: Boolean,
    val stickers: List<StickerItem>,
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
