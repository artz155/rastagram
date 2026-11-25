package com.ayurust.data.bridge

import com.ayurust.data.model.Chat
import com.ayurust.data.model.CoreLifecycleState
import com.ayurust.data.model.CoreStats
import com.ayurust.data.model.GhostAction
import com.ayurust.data.model.GhostAuditEntry
import com.ayurust.data.model.GhostDecision
import com.ayurust.data.model.GhostSettings
import com.ayurust.data.model.GhostSettingsPatch
import com.ayurust.data.model.LifecycleEffect
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessagePage
import com.ayurust.data.model.MessageSearchHit
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
import com.ayurust.data.model.QrLoginState
import com.ayurust.data.model.TelegramAuthState

/**
 * Boundary between Kotlin and the Rust core.
 *
 * Implementations must never block the main thread: the production
 * implementation dispatches every native call to `Dispatchers.IO`. Keeping this
 * an interface allows repository logic and UI state to be tested on the JVM
 * without loading a `.so`.
 */
interface AyuBridge {
    val version: String

    suspend fun listDialogs(archived: Boolean = false, offset: Int = 0, limit: Int = 50): List<Chat>
    suspend fun listDialogsInFolder(
        folderId: Long,
        archived: Boolean = false,
        offset: Int = 0,
        limit: Int = 50,
    ): List<Chat>
    suspend fun folders(): List<com.ayurust.data.model.Folder>
    suspend fun chat(id: Long): Chat?
    suspend fun upsertChat(chat: Chat, updatedAt: Long)
    suspend fun setUnread(chatId: Long, unread: Int): Boolean
    suspend fun markLocallyRead(chatId: Long): Boolean
    suspend fun setPinned(chatId: Long, pinned: Boolean): Boolean
    suspend fun deleteChat(chatId: Long): Boolean

    suspend fun loadMessages(chatId: Long, beforeId: Long?, limit: Int = 50): MessagePage
    suspend fun insertMessage(message: Message): Boolean
    suspend fun recordIncoming(message: Message, incrementUnread: Boolean): Boolean
    suspend fun deleteMessage(chatId: Long, messageId: Long): Boolean
    suspend fun messageCount(chatId: Long): Long
    suspend fun deletedMessages(limit: Int = 200): List<com.ayurust.data.model.DeletedMessage>
    suspend fun messageEdits(chatId: Long, messageId: Long): List<com.ayurust.data.model.MessageEdit>

    suspend fun getSetting(key: String): String?
    suspend fun setSetting(key: String, value: String, nowUnixMs: Long)

    suspend fun stats(): CoreStats
    suspend fun quickCheck(): Boolean
    suspend fun maintenance()

    suspend fun ghostSettings(): GhostSettings
    suspend fun updateGhostSettings(patch: GhostSettingsPatch, nowUnixMs: Long): GhostSettings
    suspend fun ghostDecide(action: GhostAction, nowUnixMs: Long): GhostDecision
    suspend fun ghostAudit(limit: Int = 64): List<GhostAuditEntry>
    suspend fun clearGhostAudit()
    suspend fun antiRecallEnabled(): Boolean
    suspend fun setAntiRecall(enabled: Boolean, nowUnixMs: Long): Boolean

    suspend fun lifecycleState(): CoreLifecycleState
    suspend fun onVisible(nowMs: Long): List<LifecycleEffect>
    suspend fun onHidden(nowMs: Long): List<LifecycleEffect>
    suspend fun tick(nowMs: Long): List<LifecycleEffect>
    suspend fun onNetworkLost(nowMs: Long): List<LifecycleEffect>
    suspend fun onNetworkRestored(): List<LifecycleEffect>
    suspend fun onTerminate(): List<LifecycleEffect>

    suspend fun telegramOpen(
        sessionPath: String,
        apiId: Int,
        apiHash: String,
        sessionKey: ByteArray,
    ): TelegramAuthState
    suspend fun telegramState(): TelegramAuthState
    suspend fun telegramIsAuthorized(): TelegramAuthState
    suspend fun telegramRequestCode(phone: String): TelegramAuthState
    suspend fun telegramSubmitCode(code: String): TelegramAuthState
    suspend fun telegramSubmitPassword(password: String): TelegramAuthState
    suspend fun telegramQrLogin(exceptIds: List<Long>): QrLoginState
    suspend fun telegramLogout(): TelegramAuthState
    suspend fun telegramSyncDialogs(limit: Int = 200): Int
    suspend fun telegramSyncWarnings(): List<String>
    suspend fun telegramPollUpdates(): Int
    suspend fun telegramMarkRead(chatId: Long): Boolean
    suspend fun telegramSendTyping(chatId: Long): Boolean
    suspend fun telegramSetOnline(online: Boolean): Boolean
    suspend fun telegramFetchHistory(chatId: Long, beforeId: Long? = null, limit: Int = 50): List<Message>
    suspend fun telegramSendText(
        chatId: Long,
        text: String,
        replyTo: Long? = null,
        silent: Boolean = false,
    ): Message
    suspend fun telegramDeleteMessage(chatId: Long, messageId: Long)
    suspend fun telegramDownloadMedia(chatId: Long, messageId: Long, path: String): Long
    suspend fun telegramDownloadAvatar(chatId: Long, path: String): Boolean
    suspend fun telegramSendVoice(chatId: Long, path: String, durationSecs: Int): Message
    suspend fun telegramEditMessage(chatId: Long, messageId: Long, text: String): Message
    suspend fun telegramScheduleMessage(
        chatId: Long,
        text: String,
        replyTo: Long?,
        sendAtUnixSeconds: Long,
    ): Message
    /** Lists the messages scheduled in [chatId], soonest first. */
    suspend fun telegramScheduledMessages(chatId: Long): List<Message>
    /** Cancels scheduled messages by id and drops their local copies. */
    suspend fun telegramDeleteScheduled(chatId: Long, messageIds: List<Long>)
    suspend fun telegramSetMuted(chatId: Long, muted: Boolean): Boolean
    suspend fun telegramSetMuteUntil(chatId: Long, untilUnixSeconds: Long?): Boolean
    suspend fun telegramSelfProfile(): com.ayurust.data.model.SelfProfile
    suspend fun telegramUserProfile(chatId: Long): com.ayurust.data.model.UserProfile
    suspend fun telegramUpdateProfile(firstName: String, lastName: String, about: String)
    suspend fun telegramSearchMessages(chatId: Long, query: String, limit: Int = 50): List<Message>
    suspend fun telegramSearchMedia(
        chatId: Long,
        kind: String,
        query: String,
        limit: Int = 50,
    ): List<Message>
    suspend fun telegramSearchGlobal(query: String, limit: Int = 50): List<Message>
    suspend fun telegramPinnedMessage(chatId: Long): Message?
    suspend fun telegramFetchMessage(chatId: Long, messageId: Long): Message
    suspend fun telegramClearHistory(chatId: Long)
    suspend fun telegramReportSpam(chatId: Long)
    suspend fun telegramSendTextWhenOnline(chatId: Long, text: String, replyTo: Long? = null): Message
    suspend fun telegramAddContact(chatId: Long, firstName: String, lastName: String, phone: String)
    suspend fun telegramDeleteContact(chatId: Long)
    suspend fun telegramPinMessage(chatId: Long, messageId: Long, pinned: Boolean): Message?
    suspend fun telegramTranslateMessage(chatId: Long, messageId: Long, toLang: String): String
    suspend fun telegramTranscribeAudio(chatId: Long, messageId: Long): String
    suspend fun telegramStartChat(username: String): Chat
    suspend fun telegramJoinChat(link: String): Chat
    suspend fun telegramBotCallback(chatId: Long, messageId: Long, data: ByteArray): com.ayurust.data.model.CallbackAnswer
    suspend fun telegramSetBlocked(chatId: Long, blocked: Boolean)
    suspend fun telegramChatTtl(chatId: Long): Long
    suspend fun telegramSetChatTtl(chatId: Long, periodSecs: Long)
    suspend fun telegramSessions(): List<com.ayurust.data.model.Session>
    suspend fun telegramTerminateSession(hash: Long)
    suspend fun telegramPrivacy(key: String): uniffi.ayu_ffi.FfiPrivacy
    suspend fun telegramSetPrivacy(key: String, value: uniffi.ayu_ffi.FfiPrivacy)
    suspend fun telegramBotCommands(chatId: Long): List<com.ayurust.data.model.BotCommand>
    suspend fun telegramBlockedUsers(limit: Int = 100): List<com.ayurust.data.model.BlockedUser>
    suspend fun telegramTyping(chatId: Long): uniffi.ayu_ffi.FfiTypingKind?
    suspend fun telegramCommonChats(chatId: Long, limit: Int = 50): List<com.ayurust.data.model.CommonChat>
    suspend fun telegramCreateGroup(title: String, memberIds: List<Long>): Chat
    suspend fun telegramCreateChannel(title: String, about: String): Chat
    suspend fun telegramContacts(): List<com.ayurust.data.model.Contact>
    /** Recent members of a group, megagroup or channel. */
    suspend fun telegramParticipants(chatId: Long, limit: Int = 200): List<com.ayurust.data.model.Participant>
    /** Invites a public username and returns the new member. */
    suspend fun telegramInviteToGroup(chatId: Long, username: String): com.ayurust.data.model.Participant
    /** Leaves a group or channel and drops its local chat row. */
    suspend fun telegramLeaveChat(chatId: Long)
    suspend fun telegramKickParticipant(chatId: Long, userId: Long)
    suspend fun telegramSetAdmin(chatId: Long, userId: Long, admin: Boolean)
    suspend fun telegramExportInviteLink(chatId: Long): String
    suspend fun telegramEditChatTitle(chatId: Long, title: String)
    suspend fun telegramSetSlowMode(chatId: Long, seconds: Long)
    suspend fun telegramStories(): List<com.ayurust.data.model.StoryPeer>
    suspend fun telegramDownloadStoryMedia(peerId: Long, storyId: Long, path: String): Long
    suspend fun telegramReadStories(peerId: Long, maxId: Long): Boolean
    suspend fun telegramStoryViewers(
        peerId: Long,
        storyId: Long,
        limit: Int = 100,
    ): List<com.ayurust.data.model.StoryViewer>
    suspend fun telegramReactStory(peerId: Long, storyId: Long, emoticon: String?)
    suspend fun telegramRecentStickers(): List<com.ayurust.data.model.Sticker>
    suspend fun telegramDownloadStickerThumb(stickerId: Long, path: String): Long
    suspend fun telegramSendSticker(chatId: Long, stickerId: Long): Message
    suspend fun telegramSendStory(
        path: String,
        isVideo: Boolean,
        caption: String,
        durationSecs: Int,
        width: Int,
        height: Int,
    )
    suspend fun telegramSendReaction(
        chatId: Long,
        messageId: Long,
        emoticon: String?,
    ): Message
    suspend fun telegramMessageReactions(
        chatId: Long,
        messageId: Long,
        limit: Int = 100,
    ): List<com.ayurust.data.model.ReactionActor>
    suspend fun telegramMessageIdAt(chatId: Long, unixSeconds: Long): Long?
    suspend fun telegramForwardMessages(        fromChatId: Long,
        toChatId: Long,
        messageIds: List<Long>,
    ): Int
    suspend fun telegramDownloadThumbnail(
        chatId: Long,
        messageId: Long,
        path: String,
        maxWidth: Int = 800,
    ): Long
    suspend fun telegramSendPhoto(chatId: Long, path: String, caption: String = ""): Message
    /** Uploads 2..10 images and sends them as one album; returns the stored rows. */
    suspend fun telegramSendAlbum(
        chatId: Long,
        paths: List<String>,
        caption: String = "",
    ): List<Message>
    suspend fun telegramSendFile(
        chatId: Long,
        path: String,
        caption: String,
        isVideo: Boolean,
        durationSecs: Int,
        width: Int,
        height: Int,
        mimeType: String,
    ): Message
    suspend fun telegramSendVideoNote(
        chatId: Long,
        path: String,
        width: Int,
        height: Int,
        durationSecs: Int,
    ): Message
    suspend fun telegramSendPoll(
        chatId: Long,
        question: String,
        options: List<String>,
        multiple: Boolean,
        quiz: Boolean,
        correct: Int?,
    ): Message
    suspend fun telegramVotePoll(chatId: Long, messageId: Long, optionIndex: Int): Message
    suspend fun telegramSendLocation(chatId: Long, latitude: Double, longitude: Double): Message

    suspend fun plugins(): List<PluginInfo>
    suspend fun inspectPlugin(path: String): PluginInspection
    suspend fun installPlugin(path: String, approved: Boolean, grants: List<String>): PluginInfo
    suspend fun setPluginEnabled(id: String, enabled: Boolean): PluginInfo
    suspend fun setPluginGrant(id: String, permission: String, granted: Boolean): PluginInfo
    suspend fun uninstallPlugin(id: String)
    suspend fun pluginRun(id: String, eventJson: String): String
    suspend fun pluginPythonScript(id: String): com.ayurust.data.model.PluginScript?
    suspend fun trustedSigners(): List<String>
    suspend fun trustSigner(key: String)
    suspend fun revokeSigner(key: String)

    suspend fun draft(chatId: Long): String?
    suspend fun setDraft(chatId: Long, text: String)
    suspend fun searchMessages(query: String, limit: Int = 50): List<MessageSearchHit>
}
