package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.Message
import com.ayurust.data.model.PrivacyValue
import com.ayurust.data.model.QrLoginState
import com.ayurust.data.model.TelegramAuthState
import com.ayurust.data.model.TelegramLoginStep
import kotlinx.coroutines.CancellationException
import uniffi.ayu_ffi.FfiPrivacy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owns the Telegram login flow and the sync entry points. All native calls run
 * on [dispatcher]; the UI only sees plain state.
 *
 * The session file contains MTProto authorization keys. It is placed in
 * app-private storage by the caller; credential encryption is handled by the
 * app's SecretStore, not by this class.
 */
class TelegramRepository(
    private val provider: AyuBridgeProvider,
    private val sessionFile: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(TelegramAuthState())
    val state: StateFlow<TelegramAuthState> = _state.asStateFlow()

    suspend fun open(
        apiId: Int,
        apiHash: String,
        sessionKey: ByteArray,
    ): Result<TelegramAuthState> = call {
        sessionFile.parentFile?.mkdirs()
        it.telegramOpen(sessionFile.absolutePath, apiId, apiHash, sessionKey)
    }

    suspend fun restore(
        apiId: Int,
        apiHash: String,
        sessionKey: ByteArray,
    ): Result<TelegramAuthState> {
        var opened = open(apiId, apiHash, sessionKey)
        // A regenerated Keystore key cannot decrypt the old session. The auth
        // key is unrecoverable in that case, so drop the file and re-login
        // instead of leaving the app permanently stuck.
        val failure = opened.exceptionOrNull()?.message.orEmpty()
        if (opened.isFailure && failure.contains("decrypt", ignoreCase = true)) {
            sessionFile.delete()
            opened = open(apiId, apiHash, sessionKey)
        }
        opened.getOrElse { return opened }
        return call { it.telegramIsAuthorized() }
    }

    suspend fun requestCode(phone: String): Result<TelegramAuthState> = call {
        it.telegramRequestCode(phone)
    }

    suspend fun submitCode(code: String): Result<TelegramAuthState> = call {
        it.telegramSubmitCode(code)
    }

    suspend fun submitPassword(password: String): Result<TelegramAuthState> = call {
        it.telegramSubmitPassword(password)
    }

    /**
     * One poll of the QR login. The screen calls it every ~2 seconds while the
     * code is visible; the result becomes authorized after the phone confirms.
     */
    suspend fun qrLogin(exceptIds: List<Long> = emptyList()): Result<QrLoginState> = callResult {
        it.telegramQrLogin(exceptIds)
    }
    suspend fun logout(): Result<TelegramAuthState> = call { it.telegramLogout() }

    /** Pulls dialogs into SQLite. Returns how many were applied. */
    suspend fun syncDialogs(limit: Int = 200): Result<Int> = callResult {
        it.telegramSyncDialogs(limit)
    }

    /** Non-fatal problems from the last sync, drained so they are reported once. */
    suspend fun syncWarnings(): List<String> = callResult {
        it.telegramSyncWarnings()
    }.getOrDefault(emptyList())

    /** Applies queued real-time updates. Returns how many rows changed. */
    suspend fun pollUpdates(): Result<Int> = callResult {
        it.telegramPollUpdates()
    }

    /** Typing action, suppressed by Ghost Mode when configured. */
    suspend fun sendTyping(chatId: Long): Result<Boolean> = callResult {
        it.telegramSendTyping(chatId)
    }

    /** Online/offline pulse, suppressed by Ghost Mode when configured. */
    suspend fun setOnline(online: Boolean): Result<Boolean> = callResult {
        it.telegramSetOnline(online)
    }

    /** Server-side read receipt, suppressed by Ghost Mode when configured. */
    suspend fun markRead(chatId: Long): Result<Boolean> = callResult {
        it.telegramMarkRead(chatId)
    }

    suspend fun fetchHistory(
        chatId: Long,
        limit: Int = 50,
        beforeId: Long? = null,
    ): Result<List<Message>> = callResult {
        it.telegramFetchHistory(chatId, beforeId, limit)
    }

    suspend fun sendText(
        chatId: Long,
        text: String,
        replyTo: Long? = null,
        silent: Boolean = false,
    ): Result<Message> = callResult {
        it.telegramSendText(chatId, text, replyTo, silent)
    }

    suspend fun deleteMessage(chatId: Long, messageId: Long): Result<Unit> = callResult {
        it.telegramDeleteMessage(chatId, messageId)
    }

    suspend fun downloadMedia(chatId: Long, messageId: Long, path: String): Result<Long> =
        callResult {
            it.telegramDownloadMedia(chatId, messageId, path)
        }

    suspend fun downloadThumbnail(
        chatId: Long,
        messageId: Long,
        path: String,
        maxWidth: Int = 800,
    ): Result<Long> = callResult {
        it.telegramDownloadThumbnail(chatId, messageId, path, maxWidth)
    }

    suspend fun downloadAvatar(chatId: Long, path: String): Result<Boolean> = callResult {
        it.telegramDownloadAvatar(chatId, path)
    }

    /** Uploads a recorded voice note and returns the stored server message. */
    suspend fun sendVoice(chatId: Long, path: String, durationSecs: Int): Result<Message> =
        callResult {
            it.telegramSendVoice(chatId, path, durationSecs)
        }

    suspend fun editMessage(chatId: Long, messageId: Long, text: String): Result<Message> =
        callResult {
            it.telegramEditMessage(chatId, messageId, text)
        }

    /** Toggles a reaction: pass the emoticon to add it, `null` to remove it. */
    suspend fun sendReaction(
        chatId: Long,
        messageId: Long,
        emoticon: String?,
    ): Result<Message> = callResult {
        it.telegramSendReaction(chatId, messageId, emoticon)
    }

    /** Sends a message that Telegram delivers at [sendAtUnixSeconds]. */
    suspend fun scheduleMessage(
        chatId: Long,
        text: String,
        replyTo: Long?,
        sendAtUnixSeconds: Long,
    ): Result<Message> = callResult {
        it.telegramScheduleMessage(chatId, text, replyTo, sendAtUnixSeconds)
    }

    /** Messages scheduled in [chatId], soonest first. */
    suspend fun scheduledMessages(chatId: Long): Result<List<Message>> = callResult {
        it.telegramScheduledMessages(chatId)
    }

    /** Cancels scheduled messages by their server-side ids. */
    suspend fun deleteScheduled(chatId: Long, ids: List<Long>): Result<Unit> = callResult {
        it.telegramDeleteScheduled(chatId, ids)
    }

    /** Mutes/unmutes a chat on the server; local cache follows. */
    suspend fun setMuted(chatId: Long, muted: Boolean): Result<Boolean> = callResult {
        it.telegramSetMuted(chatId, muted)
    }

    suspend fun setMuteUntil(chatId: Long, untilUnixSeconds: Long?): Result<Boolean> = callResult {
        it.telegramSetMuteUntil(chatId, untilUnixSeconds)
    }

    suspend fun selfProfile(): Result<com.ayurust.data.model.SelfProfile> = callResult {
        it.telegramSelfProfile()
    }

    /** Name, username, phone, bio and premium flag of another user. */
    suspend fun userProfile(chatId: Long): Result<com.ayurust.data.model.UserProfile> = callResult {
        it.telegramUserProfile(chatId)
    }

    suspend fun searchMedia(
        chatId: Long,
        kind: String,
        query: String,
        limit: Int = 50,
    ): Result<List<Message>> = callResult { it.telegramSearchMedia(chatId, kind, query, limit) }

    suspend fun searchInChat(chatId: Long, query: String, limit: Int = 50): Result<List<Message>> =
        callResult {
            it.telegramSearchMessages(chatId, query, limit)
        }

    suspend fun searchGlobal(query: String, limit: Int = 50): Result<List<Message>> = callResult {
        it.telegramSearchGlobal(query, limit)
    }

    suspend fun fetchMessage(chatId: Long, messageId: Long): Result<Message> = callResult {
        it.telegramFetchMessage(chatId, messageId)
    }

    /** Reports a peer for spam. */
    suspend fun reportSpam(chatId: Long): Result<Unit> = callResult {
        it.telegramReportSpam(chatId)
    }

    /** Queues a message until the peer is online. */
    suspend fun sendWhenOnline(chatId: Long, text: String, replyTo: Long? = null): Result<Message> =
        callResult { it.telegramSendTextWhenOnline(chatId, text, replyTo) }

    /** Deletes a chat's history on the server and locally. */
    suspend fun clearHistory(chatId: Long): Result<Unit> = callResult {
        it.telegramClearHistory(chatId)
    }

    /** Adds a user to the contact list. */
    suspend fun addContact(
        chatId: Long,
        firstName: String,
        lastName: String,
        phone: String,
    ): Result<Unit> = callResult { it.telegramAddContact(chatId, firstName, lastName, phone) }

    /** Removes a user from the contact list. */
    suspend fun deleteContact(chatId: Long): Result<Unit> = callResult {
        it.telegramDeleteContact(chatId)
    }

    suspend fun pinnedMessage(chatId: Long): Result<Message?> = callResult {
        it.telegramPinnedMessage(chatId)
    }

    suspend fun pinMessage(chatId: Long, messageId: Long, pinned: Boolean): Result<Message?> =
        callResult {
            it.telegramPinMessage(chatId, messageId, pinned)
        }

    suspend fun transcribeAudio(chatId: Long, messageId: Long): Result<String> = callResult {
        it.telegramTranscribeAudio(chatId, messageId)
    }

    suspend fun translateMessage(chatId: Long, messageId: Long, toLang: String): Result<String> =
        callResult {
            it.telegramTranslateMessage(chatId, messageId, toLang)
        }

    suspend fun updateProfile(firstName: String, lastName: String, about: String): Result<Unit> =
        callResult {
            it.telegramUpdateProfile(firstName, lastName, about)
        }

    suspend fun contacts(): Result<List<com.ayurust.data.model.Contact>> = callResult {
        it.telegramContacts()
    }

    /** Recent members of a group, megagroup or channel. */
    suspend fun participants(
        chatId: Long,
        limit: Int = 200,
    ): Result<List<com.ayurust.data.model.Participant>> = callResult {
        it.telegramParticipants(chatId, limit)
    }

    /** Invites a public username and returns the new member. */
    suspend fun inviteToGroup(
        chatId: Long,
        username: String,
    ): Result<com.ayurust.data.model.Participant> = callResult {
        it.telegramInviteToGroup(chatId, username.trim())
    }

    /** Leaves a group or channel; the local chat row is removed on success. */
    suspend fun leaveChat(chatId: Long): Result<Unit> = callResult {
        it.telegramLeaveChat(chatId)
    }

    /** Who reacted to a message, with the emoji each account left. */
    suspend fun messageReactions(
        chatId: Long,
        messageId: Long,
    ): Result<List<com.ayurust.data.model.ReactionActor>> = callResult {
        it.telegramMessageReactions(chatId, messageId)
    }

    /** Removes a member from a group or channel (needs the ban-users right). */
    suspend fun kickParticipant(chatId: Long, userId: Long): Result<Unit> = callResult {
        it.telegramKickParticipant(chatId, userId)
    }

    /** Grants a moderator role or removes every admin right. */
    suspend fun setAdmin(chatId: Long, userId: Long, admin: Boolean): Result<Unit> = callResult {
        it.telegramSetAdmin(chatId, userId, admin)
    }

    /** Primary invite link of a group or channel, created on demand. */
    suspend fun exportInviteLink(chatId: Long): Result<String> = callResult {
        it.telegramExportInviteLink(chatId)
    }

    /** Renames a group or channel; the local cache is updated by the core. */
    suspend fun editChatTitle(chatId: Long, title: String): Result<Unit> = callResult {
        it.telegramEditChatTitle(chatId, title.trim())
    }

    /** Sets the slow-mode interval (seconds; 0 disables it). */
    suspend fun setSlowMode(chatId: Long, seconds: Long): Result<Unit> = callResult {
        it.telegramSetSlowMode(chatId, seconds)
    }

    suspend fun startChat(username: String): Result<com.ayurust.data.model.Chat> = callResult {
        it.telegramStartChat(username)
    }

    /** Joins a `t.me/...` invite/public link and returns the opened dialog. */
    suspend fun joinChat(link: String): Result<com.ayurust.data.model.Chat> = callResult {
        it.telegramJoinChat(link.trim())
    }

    /** Presses an inline keyboard button on a bot message. */
    suspend fun pressCallback(
        chatId: Long,
        messageId: Long,
        data: ByteArray,
    ): Result<com.ayurust.data.model.CallbackAnswer> = callResult {
        it.telegramBotCallback(chatId, messageId, data)
    }

    /** Blocks or unblocks another account. */
    suspend fun setBlocked(chatId: Long, blocked: Boolean): Result<Unit> = callResult {
        it.telegramSetBlocked(chatId, blocked)
    }

    /** Groups and channels shared with another account. */
    suspend fun commonChats(chatId: Long): Result<List<com.ayurust.data.model.CommonChat>> =
        callResult { it.telegramCommonChats(chatId) }

    /** Auto-delete period of a chat in seconds; `0` means off. */
    suspend fun chatTtl(chatId: Long): Result<Long> = callResult { it.telegramChatTtl(chatId) }

    /** Turns the auto-delete timer of a chat on or off. */
    suspend fun setChatTtl(chatId: Long, periodSecs: Long): Result<Unit> = callResult {
        it.telegramSetChatTtl(chatId, periodSecs)
    }

    /** Devices currently signed into the account. */
    suspend fun sessions(): Result<List<com.ayurust.data.model.Session>> = callResult {
        it.telegramSessions()
    }

    /** Signs another device out. */
    suspend fun terminateSession(hash: Long): Result<Unit> = callResult {
        it.telegramTerminateSession(hash)
    }

    /** Reads one account privacy rule: status, photo, calls, forwards. */
    suspend fun privacy(key: String): Result<PrivacyValue> = callResult {
        when (it.telegramPrivacy(key)) {
            FfiPrivacy.EVERYBODY -> PrivacyValue.EVERYBODY
            FfiPrivacy.CONTACTS -> PrivacyValue.CONTACTS
            FfiPrivacy.NOBODY -> PrivacyValue.NOBODY
            FfiPrivacy.CUSTOM -> PrivacyValue.CUSTOM
        }
    }

    /** Rewrites one account privacy rule. */
    suspend fun setPrivacy(key: String, value: PrivacyValue): Result<Unit> = callResult {
        it.telegramSetPrivacy(
            key,
            when (value) {
                PrivacyValue.EVERYBODY -> FfiPrivacy.EVERYBODY
                PrivacyValue.CONTACTS -> FfiPrivacy.CONTACTS
                PrivacyValue.NOBODY -> FfiPrivacy.NOBODY
                PrivacyValue.CUSTOM -> FfiPrivacy.CUSTOM
            },
        )
    }

    /** Ephemeral typing state of a chat. */
    suspend fun typing(chatId: Long): com.ayurust.data.model.TypingKind? = callResult {
        when (it.telegramTyping(chatId)) {
            uniffi.ayu_ffi.FfiTypingKind.TYPING -> com.ayurust.data.model.TypingKind.TYPING
            uniffi.ayu_ffi.FfiTypingKind.RECORDING -> com.ayurust.data.model.TypingKind.RECORDING
            uniffi.ayu_ffi.FfiTypingKind.UPLOADING -> com.ayurust.data.model.TypingKind.UPLOADING
            uniffi.ayu_ffi.FfiTypingKind.CHOOSING -> com.ayurust.data.model.TypingKind.CHOOSING
            null -> null
        }
    }.getOrNull()

    /** Users blocked by this account. */
    suspend fun blockedUsers(): Result<List<com.ayurust.data.model.BlockedUser>> = callResult {
        it.telegramBlockedUsers()
    }

    /** Slash commands advertised by a bot in this chat. */
    suspend fun botCommands(chatId: Long): Result<List<com.ayurust.data.model.BotCommand>> =
        callResult { it.telegramBotCommands(chatId) }

    /** Creates a basic Telegram group and returns the local chat row. */
    suspend fun createGroup(
        title: String,
        memberIds: List<Long>,
    ): Result<com.ayurust.data.model.Chat> = callResult {
        it.telegramCreateGroup(title.trim(), memberIds)
    }

    /** Creates a broadcast channel and returns the local chat row. */
    suspend fun createChannel(
        title: String,
        about: String,
    ): Result<com.ayurust.data.model.Chat> = callResult {
        it.telegramCreateChannel(title.trim(), about.trim())
    }

    suspend fun stories(): Result<List<com.ayurust.data.model.StoryPeer>> = callResult {
        it.telegramStories()
    }

    suspend fun downloadStoryMedia(peerId: Long, storyId: Long, path: String): Result<Long> =
        callResult {
            it.telegramDownloadStoryMedia(peerId, storyId, path)
        }

    /** Returns false when Ghost Mode suppressed the read receipt. */
    suspend fun readStories(peerId: Long, maxId: Long): Result<Boolean> = callResult {
        it.telegramReadStories(peerId, maxId)
    }

    suspend fun storyViewers(peerId: Long, storyId: Long): Result<List<com.ayurust.data.model.StoryViewer>> =
        callResult {
            it.telegramStoryViewers(peerId, storyId)
        }

    suspend fun recentStickers(): Result<List<com.ayurust.data.model.Sticker>> = callResult {
        it.telegramRecentStickers()
    }

    suspend fun downloadStickerThumb(stickerId: Long, path: String): Result<Long> = callResult {
        it.telegramDownloadStickerThumb(stickerId, path)
    }

    suspend fun sendSticker(chatId: Long, stickerId: Long): Result<Message> = callResult {
        it.telegramSendSticker(chatId, stickerId)
    }

    suspend fun reactToStory(peerId: Long, storyId: Long, emoticon: String?): Result<Unit> =
        callResult {
            it.telegramReactStory(peerId, storyId, emoticon)
        }

    /** Publishes a photo or video story on the signed-in account. */
    suspend fun sendStory(
        path: String,
        isVideo: Boolean,
        caption: String,
        durationSecs: Int,
        width: Int,
        height: Int,
    ): Result<Unit> = callResult {
        it.telegramSendStory(path, isVideo, caption, durationSecs, width, height)
    }

    suspend fun forwardMessages(
        fromChatId: Long,
        toChatId: Long,
        messageIds: List<Long>,
    ): Result<Int> = callResult {
        it.telegramForwardMessages(fromChatId, toChatId, messageIds)
    }

    suspend fun sendPhoto(chatId: Long, path: String, caption: String = ""): Result<Message> =
        callResult {
            it.telegramSendPhoto(chatId, path, caption)
        }

    /**
     * Uploads 2..10 photos and sends them as one Telegram album. The rows are
     * returned in display order and share one grouped id.
     */
    suspend fun sendAlbum(
        chatId: Long,
        paths: List<String>,
        caption: String = "",
    ): Result<List<Message>> = callResult {
        it.telegramSendAlbum(chatId, paths, caption)
    }

    suspend fun sendFile(
        chatId: Long,
        path: String,
        caption: String,
        isVideo: Boolean,
        durationSecs: Int,
        width: Int,
        height: Int,
        mimeType: String,
    ): Result<Message> = callResult {
        it.telegramSendFile(chatId, path, caption, isVideo, durationSecs, width, height, mimeType)
    }

    suspend fun sendVideoNote(
        chatId: Long,
        path: String,
        width: Int,
        height: Int,
        durationSecs: Int,
    ): Result<Message> = callResult {
        it.telegramSendVideoNote(chatId, path, width, height, durationSecs)
    }

    /**
     * Sends a poll or quiz. [correct] is the zero-based index of the right
     * answer and is only used when [quiz] is true.
     */
    suspend fun sendPoll(
        chatId: Long,
        question: String,
        options: List<String>,
        multiple: Boolean = false,
        quiz: Boolean = false,
        correct: Int? = null,
    ): Result<Message> = callResult {
        it.telegramSendPoll(chatId, question, options, multiple, quiz, correct)
    }

    /** Votes for one answer and returns the message with fresh voter counts. */
    suspend fun votePoll(chatId: Long, messageId: Long, optionIndex: Int): Result<Message> =
        callResult {
            it.telegramVotePoll(chatId, messageId, optionIndex)
        }

    /** Shares a static location pin. */
    suspend fun sendLocation(
        chatId: Long,
        latitude: Double,
        longitude: Double,
    ): Result<Message> = callResult {
        it.telegramSendLocation(chatId, latitude, longitude)
    }

    private suspend fun call(
        block: suspend (com.ayurust.data.bridge.AyuBridge) -> TelegramAuthState,
    ): Result<TelegramAuthState> {
        val bridge = provider.bridge
            ?: return Result.failure(IllegalStateException("Rust core is not available"))
        return try {
            val result = withContext(dispatcher) { block(bridge) }
            _state.value = result
            Result.success(result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    private suspend fun <T> callResult(
        block: suspend (com.ayurust.data.bridge.AyuBridge) -> T,
    ): Result<T> {
        val bridge = provider.bridge
            ?: return Result.failure(IllegalStateException("Rust core is not available"))
        return try {
            Result.success(withContext(dispatcher) { block(bridge) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }

    val isSignedIn: Boolean
        get() = _state.value.step == TelegramLoginStep.AUTHORIZED
}
