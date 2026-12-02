package com.ayurust.data.bridge

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.ChatStats
import com.ayurust.data.model.ContactCard
import com.ayurust.data.model.CoreLifecycleState
import com.ayurust.data.model.CoreStats
import com.ayurust.data.model.CustomEmojiFile
import com.ayurust.data.model.DiceRoll
import com.ayurust.data.model.DialogFolder
import com.ayurust.data.model.DialogSyncPage
import com.ayurust.data.model.Folder
import com.ayurust.data.model.GeoPlace
import com.ayurust.data.model.GhostAction
import com.ayurust.data.model.GhostAuditEntry
import com.ayurust.data.model.GhostDecision
import com.ayurust.data.model.GhostSettings
import com.ayurust.data.model.GhostSettingsPatch
import com.ayurust.data.model.LifecycleEffect
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessagePage
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.model.MessageSearchHit
import com.ayurust.data.model.MusicTrack
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
import com.ayurust.data.model.PluginPermission
import com.ayurust.data.model.Poll
import com.ayurust.data.model.PollOption
import com.ayurust.data.model.PostInteractions
import com.ayurust.data.model.QrLoginCode
import com.ayurust.data.model.SavedMusic
import com.ayurust.data.model.StatValue
import com.ayurust.data.model.TelegramAuthState
import com.ayurust.data.model.TelegramLoginStep
import com.ayurust.data.model.TopAdmin
import com.ayurust.data.model.TopInviter
import com.ayurust.data.model.TopPoster
import com.ayurust.data.model.WebPagePreview
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import uniffi.ayu_ffi.AyuCore
import uniffi.ayu_ffi.FfiChat
import uniffi.ayu_ffi.FfiChatKind
import uniffi.ayu_ffi.FfiChatStats
import uniffi.ayu_ffi.FfiContact
import uniffi.ayu_ffi.FfiContactCard
import uniffi.ayu_ffi.FfiDiceRoll
import uniffi.ayu_ffi.FfiDialogSyncPage
import uniffi.ayu_ffi.FfiDraft
import uniffi.ayu_ffi.FfiGeoPlace
import uniffi.ayu_ffi.FfiGhostAction
import uniffi.ayu_ffi.FfiGhostDecision
import uniffi.ayu_ffi.FfiGhostSettings
import uniffi.ayu_ffi.FfiGhostSettingsPatch
import uniffi.ayu_ffi.FfiInlineButton
import uniffi.ayu_ffi.FfiInlineButtonKind
import uniffi.ayu_ffi.FfiInviteLink
import uniffi.ayu_ffi.FfiLifecycleEffect
import uniffi.ayu_ffi.FfiQrLogin
import uniffi.ayu_ffi.FfiLoginStep
import uniffi.ayu_ffi.FfiMessageSearchHit
import uniffi.ayu_ffi.FfiPlugin
import uniffi.ayu_ffi.FfiPluginInspection
import uniffi.ayu_ffi.FfiPluginPermission
import uniffi.ayu_ffi.FfiTelegramState
import uniffi.ayu_ffi.FfiLifecycleState
import uniffi.ayu_ffi.FfiMedia
import uniffi.ayu_ffi.FfiMediaKind
import uniffi.ayu_ffi.FfiMessage
import uniffi.ayu_ffi.FfiMessageEntity
import uniffi.ayu_ffi.FfiEntityKind
import uniffi.ayu_ffi.FfiMessageStatus
import uniffi.ayu_ffi.FfiPresence
import uniffi.ayu_ffi.FfiReplyButton
import uniffi.ayu_ffi.FfiReplyButtonKind
import uniffi.ayu_ffi.FfiPoll
import uniffi.ayu_ffi.FfiPollOption
import uniffi.ayu_ffi.FfiReaction
import uniffi.ayu_ffi.FfiStatValue
import uniffi.ayu_ffi.UpdateListener

/**
 * Production bridge over UniFFI-generated bindings.
 *
 * Every method hops to [dispatcher]; no native call can run on the main thread.
 * Mapping allocates only small Kotlin objects РІР‚вЂќ no message bodies are copied
 * twice because the generated layer already hands us Kotlin strings.
 *
 * `System.loadLibrary` is invoked once before the generated library object is
 * touched. JNA (used by UniFFI's Kotlin backend) then resolves the same
 * already-loaded `libayu_ffi.so` from the APK's native library directory.
 */
class NativeAyuBridge private constructor(
    private val core: AyuCore,
    private val coreVersion: String,
    private val dispatcher: CoroutineDispatcher,
) : AyuBridge {

    private val updateSignals = UpdateSignals()
    override val readUpdates: SharedFlow<Long> = updateSignals.readUpdates
    override val messageUpdates: SharedFlow<Long> = updateSignals.messageUpdates

    private val readListener = object : UpdateListener {
        override fun onReadUpdate(chatId: Long) {
            // Called from the Rust update thread; tryEmit never blocks it.
            updateSignals.onReadUpdate(chatId)
        }

        override fun onMessageUpdate(chatId: Long) {
            updateSignals.onMessageUpdate(chatId)
        }
    }

    init {
        runCatching { core.setUpdateListener(readListener) }
    }

    override val version: String get() = coreVersion

    override suspend fun listDialogs(
        archived: Boolean,
        offset: Int,
        limit: Int,
    ): List<Chat> = call {
        core.listDialogs(archived, offset.toUInt(), limit.toUInt()).map(FfiChat::toDomain)
    }

    override suspend fun listDialogsAfter(
        archived: Boolean,
        lastMessageTs: Long,
        lastMessageId: Long,
        id: Long,
        limit: Int,
    ): List<Chat> = call {
        core.listDialogsAfter(archived, lastMessageTs, lastMessageId, id, limit.toUInt())
            .map(FfiChat::toDomain)
    }

    override suspend fun listDialogsInFolder(
        folderId: Long,
        archived: Boolean,
        offset: Int,
        limit: Int,
    ): List<Chat> = call {
        core.listDialogsInFolder(folderId, archived, offset.toUInt(), limit.toUInt())
            .map(FfiChat::toDomain)
    }

    override suspend fun searchDialogs(
        query: String,
        archived: Boolean,
        limit: Int,
    ): List<Chat> = call {
        core.searchDialogs(query, archived, limit.toUInt()).map(FfiChat::toDomain)
    }

    override suspend fun folders(): List<Folder> = call {
        core.folders().map { folder ->
            Folder(
                id = folder.id,
                title = folder.title,
                emoticon = folder.emoticon,
                unreadCount = folder.unreadCount.toInt(),
            )
        }
    }

    override suspend fun telegramDialogFolders(): List<DialogFolder> = call {
        core.telegramDialogFolders().map { folder ->
            DialogFolder(
                id = folder.id,
                title = folder.title,
                emoticon = folder.emoticon,
                includeIds = folder.includePeerIds,
                excludeIds = folder.excludePeerIds,
            )
        }
    }

    override suspend fun telegramSaveFolder(
        id: Long,
        title: String,
        emoticon: String?,
        includeIds: List<Long>,
        excludeIds: List<Long>,
    ): Long = call {
        core.telegramSaveFolder(id, title, emoticon, includeIds, excludeIds)
    }

    override suspend fun telegramDeleteFolder(id: Long): Unit = call {
        core.telegramDeleteFolder(id)
    }

    override suspend fun chat(id: Long): Chat? = call { core.chat(id)?.toDomain() }

    override suspend fun upsertChat(chat: Chat, updatedAt: Long): Unit = call {
        core.upsertChat(chat.toFfi(), updatedAt)
    }

    override suspend fun setUnread(chatId: Long, unread: Int): Boolean = call {
        core.setUnread(chatId, unread.coerceAtLeast(0).toUInt())
    }

    override suspend fun markLocallyRead(chatId: Long): Boolean = call {
        core.markLocallyRead(chatId)
    }

    override suspend fun setPinned(chatId: Long, pinned: Boolean): Boolean = call {
        core.setPinned(chatId, pinned)
    }

    override suspend fun deleteChat(chatId: Long): Boolean = call {
        core.telegramDeleteDialog(chatId)
    }

    override suspend fun loadMessages(
        chatId: Long,
        beforeId: Long?,
        limit: Int,
    ): MessagePage = call {
        val page = core.loadMessages(chatId, beforeId, limit.coerceIn(1, 100).toUShort())
        MessagePage(
            messages = page.messages.map(FfiMessage::toDomain),
            nextBeforeId = page.nextBeforeId,
            reachedStart = page.reachedStart,
        )
    }

    override suspend fun insertMessage(message: Message): Boolean = call {
        core.insertMessage(message.toFfi())
    }

    override suspend fun recordIncoming(message: Message, incrementUnread: Boolean): Boolean = call {
        core.recordIncoming(message.toFfi(), incrementUnread)
    }

    override suspend fun deleteMessage(chatId: Long, messageId: Long): Boolean = call {
        core.deleteMessage(chatId, messageId)
    }

    override suspend fun messageCount(chatId: Long): Long = call {
        core.messageCount(chatId)
    }

    override suspend fun deletedMessages(limit: Int): List<com.ayurust.data.model.DeletedMessage> = call {
        core.deletedMessages(limit.toUInt()).map { item ->
            com.ayurust.data.model.DeletedMessage(
                chatId = item.chatId,
                chatTitle = item.chatTitle,
                message = item.message.toDomain(),
            )
        }
    }

    override suspend fun messageEdits(chatId: Long, messageId: Long): List<com.ayurust.data.model.MessageEdit> = call {
        core.messageEdits(chatId, messageId).map { edit ->
            com.ayurust.data.model.MessageEdit(
                text = edit.text,
                editedAt = edit.editedAt,
                mediaKind = edit.mediaKind,
                mediaId = edit.mediaId,
            )
        }
    }

    override suspend fun getSetting(key: String): String? = call { core.getSetting(key) }

    override suspend fun setSetting(key: String, value: String, nowUnixMs: Long): Unit = call {
        core.setSetting(key, value, nowUnixMs)
    }

    override suspend fun stats(): CoreStats = call {
        val stats = core.stats()
        CoreStats(
            schemaVersion = stats.schemaVersion,
            chats = stats.chats,
            messages = stats.messages,
            databaseBytes = stats.databaseBytes,
            settings = stats.settings,
        )
    }

    override suspend fun quickCheck(): Boolean = call { core.quickCheck() }

    override suspend fun maintenance(): Unit = call { core.maintenance() }

    override suspend fun ghostSettings(): GhostSettings = call {
        core.ghostSettings().toDomain()
    }

    override suspend fun updateGhostSettings(
        patch: GhostSettingsPatch,
        nowUnixMs: Long,
    ): GhostSettings = call {
        core.updateGhostSettings(
            FfiGhostSettingsPatch(
                hideOnlineStatus = patch.hideOnlineStatus,
                hideTyping = patch.hideTyping,
                hideReadReceipts = patch.hideReadReceipts,
                hideStoryViews = patch.hideStoryViews,
                markReadAfterSend = patch.markReadAfterSend,
            ),
            nowUnixMs,
        ).toDomain()
    }

    override suspend fun ghostDecide(action: GhostAction, nowUnixMs: Long): GhostDecision = call {
        when (val decision = core.ghostDecide(action.toFfi(), nowUnixMs)) {
            is FfiGhostDecision.Allow -> GhostDecision.ALLOW
            is FfiGhostDecision.Suppress -> GhostDecision(false, decision.reason)
        }
    }

    override suspend fun ghostAudit(limit: Int): List<GhostAuditEntry> = call {
        core.ghostAudit(limit.coerceIn(0, 256).toUInt()).map { entry ->
            GhostAuditEntry(
                atUnixMs = entry.atUnixMs,
                method = entry.method,
                suppressed = entry.suppressed,
                reason = entry.reason,
            )
        }
    }

    override suspend fun clearGhostAudit(): Unit = call { core.clearGhostAudit() }

    override suspend fun antiRecallEnabled(): Boolean = call { core.antiRecallEnabled() }

    override suspend fun setAntiRecall(enabled: Boolean, nowUnixMs: Long): Boolean = call {
        core.setAntiRecall(enabled, nowUnixMs)
    }

    override suspend fun antiRecallRetentionDays(): Int = call {
        core.antiRecallRetentionDays().toInt()
    }

    override suspend fun setAntiRecallRetention(days: Int, nowUnixMs: Long): Int = call {
        core.setAntiRecallRetention(days.toUInt(), nowUnixMs).toInt()
    }

    override suspend fun pruneAntiRecall(nowUnixMs: Long): Int = call {
        core.pruneAntiRecall(nowUnixMs).toInt()
    }

    override suspend fun lifecycleState(): CoreLifecycleState = call {
        when (core.lifecycleState()) {
            FfiLifecycleState.FOREGROUND -> CoreLifecycleState.FOREGROUND
            FfiLifecycleState.BACKGROUND -> CoreLifecycleState.BACKGROUND
            FfiLifecycleState.IDLE -> CoreLifecycleState.IDLE
            FfiLifecycleState.RECONNECTING -> CoreLifecycleState.RECONNECTING
            FfiLifecycleState.TERMINATED -> CoreLifecycleState.TERMINATED
        }
    }

    override suspend fun onVisible(nowMs: Long): List<LifecycleEffect> = call {
        core.onVisible(nowMs.toULong()).map(FfiLifecycleEffect::toDomain)
    }

    override suspend fun onHidden(nowMs: Long): List<LifecycleEffect> = call {
        core.onHidden(nowMs.toULong()).map(FfiLifecycleEffect::toDomain)
    }

    override suspend fun tick(nowMs: Long): List<LifecycleEffect> = call {
        core.tick(nowMs.toULong()).map(FfiLifecycleEffect::toDomain)
    }

    override suspend fun onNetworkLost(nowMs: Long): List<LifecycleEffect> = call {
        core.onNetworkLost(nowMs.toULong()).map(FfiLifecycleEffect::toDomain)
    }

    override suspend fun onNetworkRestored(): List<LifecycleEffect> = call {
        core.onNetworkRestored().map(FfiLifecycleEffect::toDomain)
    }

    override suspend fun onTerminate(): List<LifecycleEffect> = call {
        core.onTerminate().map(FfiLifecycleEffect::toDomain)
    }

    override suspend fun telegramOpen(
        sessionPath: String,
        apiId: Int,
        apiHash: String,
        sessionKey: ByteArray,
    ): TelegramAuthState = call {
        core.telegramOpen(sessionPath, apiId.toUInt(), apiHash, sessionKey).toDomain()
    }

    override suspend fun telegramState(): TelegramAuthState = call {
        core.telegramState().toDomain()
    }

    override suspend fun telegramIsAuthorized(): TelegramAuthState = call {
        core.telegramIsAuthorized().toDomain()
    }

    override suspend fun telegramRequestCode(phone: String): TelegramAuthState = call {
        core.telegramRequestCode(phone).toDomain()
    }

    override suspend fun telegramSubmitCode(code: String): TelegramAuthState = call {
        core.telegramSubmitCode(code).toDomain()
    }

    override suspend fun telegramSubmitPassword(password: String): TelegramAuthState = call {
        core.telegramSubmitPassword(password).toDomain()
    }

    override suspend fun telegramQrStart(): QrLoginCode = call {
        core.telegramLoginQrStart().toDomain()
    }

    override suspend fun telegramQrPoll(token: ByteArray): String = call {
        core.telegramLoginQrPoll(token)
    }

    override suspend fun telegramQrAccept(token: ByteArray): Boolean = call {
        core.telegramLoginQrAccept(token)
        true
    }

    override suspend fun telegramLogout(): TelegramAuthState = call {
        core.telegramLogout().toDomain()
    }

    override suspend fun telegramSyncDialogs(limit: Int): Int = call {
        core.telegramSyncDialogs(limit.toUInt()).toInt()
    }

    override suspend fun telegramSyncDialogPage(limit: Int): DialogSyncPage = call {
        core.telegramSyncDialogPage(limit.toUInt()).toDomain()
    }

    override suspend fun telegramReconcileDialogPage(limit: Int): DialogSyncPage = call {
        core.telegramReconcileDialogPage(limit.toUInt()).toDomain()
    }

    override suspend fun telegramResetDialogSync() = call {
        core.telegramResetDialogSync()
    }

    override suspend fun telegramDialogSyncState(): DialogSyncPage = call {
        core.telegramDialogSyncState().toDomain()
    }

    override suspend fun telegramSyncWarnings(): List<String> = call {
        core.telegramTakeSyncWarnings()
    }

    override suspend fun telegramPollUpdates(): Int = call {
        core.telegramPollUpdates().toInt()
    }

    override suspend fun telegramReadSequence(chatId: Long): Long = call {
        core.telegramReadSequence(chatId).toLong()
    }

    override suspend fun telegramMarkRead(chatId: Long): Boolean = call {
        core.telegramMarkRead(chatId)
    }

    override suspend fun telegramReadUntil(chatId: Long, messageId: Long): Boolean = call {
        core.telegramReadUntil(chatId, messageId)
    }

    override suspend fun telegramSetArchived(chatId: Long, archived: Boolean): Boolean = call {
        core.telegramSetArchived(chatId, archived)
    }

    override suspend fun telegramSetDialogUnread(peerId: Long, unread: Boolean): Boolean = call {
        core.telegramSetDialogUnread(peerId, unread)
    }

    override suspend fun telegramSendTyping(chatId: Long): Boolean = call {
        core.telegramSendTyping(chatId)
    }

    override suspend fun telegramSaveDraft(chatId: Long, text: String): Boolean = call {
        core.telegramSaveDraft(chatId, text)
    }

    override suspend fun telegramDrafts(): List<FfiDraft> = call {
        core.telegramDrafts()
    }

    override suspend fun telegramSetOnline(online: Boolean): Boolean = call {
        core.telegramSetOnline(online)
    }

    override suspend fun telegramFetchHistory(
        chatId: Long,
        beforeId: Long?,
        limit: Int,
    ): List<Message> = call {
        core.telegramFetchHistory(chatId, limit.toUInt(), beforeId).map(FfiMessage::toDomain)
    }

    override suspend fun telegramSearchMessages(
        chatId: Long,
        query: String,
        limit: Int,
    ): List<com.ayurust.data.model.Message> = call {
        core.telegramSearchMessages(chatId, query, limit.toUInt()).map(FfiMessage::toDomain)
    }

    override suspend fun telegramSearchMedia(
        chatId: Long,
        kind: String,
        query: String,
        limit: Int,
    ): List<com.ayurust.data.model.Message> = call {
        core.telegramSearchMedia(chatId, kind, query, limit.toUInt())
            .map(FfiMessage::toDomain)
    }

    override suspend fun telegramSearchGlobal(
        query: String,
        limit: Int,
    ): List<com.ayurust.data.model.Message> = call {
        core.telegramSearchGlobal(query, limit.toUInt()).map(FfiMessage::toDomain)
    }

    override suspend fun telegramFetchMessage(chatId: Long, messageId: Long): Message = call {
        core.telegramFetchMessage(chatId, messageId).toDomain()
    }

    override suspend fun telegramClearHistory(chatId: Long) = call {
        core.telegramClearHistory(chatId)
    }

    override suspend fun telegramDeleteHistory(chatId: Long, maxId: Long) = call {
        core.telegramDeleteHistory(chatId, maxId)
    }

    override suspend fun telegramReportSpam(chatId: Long) = call {
        core.telegramReportSpam(chatId)
    }

    override suspend fun telegramSendTextWhenOnline(
        chatId: Long,
        text: String,
        replyTo: Long?,
    ): Message = call {
        core.telegramSendTextWhenOnline(chatId, text, replyTo).toDomain()
    }

    override suspend fun telegramAddContact(
        chatId: Long,
        firstName: String,
        lastName: String,
        phone: String,
    ) = call { core.telegramAddContactForUser(chatId, firstName, lastName, phone) }

    override suspend fun telegramImportContact(
        phone: String,
        firstName: String,
        lastName: String,
    ): com.ayurust.data.model.Contact = call {
        core.telegramAddContact(phone, firstName, lastName).toDomain()
    }

    override suspend fun telegramDeleteContact(userId: Long, accessHash: Long): Boolean = call {
        core.telegramDeleteContact(userId, accessHash)
    }

    override suspend fun telegramSearchContacts(
        query: String,
    ): List<com.ayurust.data.model.Contact> = call {
        core.telegramSearchContacts(query).map { it.toDomain() }
    }

    override suspend fun telegramPinnedMessage(chatId: Long): com.ayurust.data.model.Message? = call {
        core.telegramPinnedMessage(chatId)?.toDomain()
    }

    override suspend fun telegramPinMessage(
        chatId: Long,
        messageId: Long,
        pinned: Boolean,
    ): com.ayurust.data.model.Message? = call {
        core.telegramPinMessage(chatId, messageId, pinned)?.toDomain()
    }

    override suspend fun telegramTranscribeAudio(chatId: Long, messageId: Long): String = call {
        core.telegramTranscribeAudio(chatId, messageId)
    }

    override suspend fun telegramTranslateMessage(
        chatId: Long,
        messageId: Long,
        toLang: String,
    ): String = call {
        core.telegramTranslateMessage(chatId, messageId, toLang)
    }

    override suspend fun telegramStartChat(username: String): Chat = call {
        core.telegramStartChat(username).toDomain()
    }

    override suspend fun telegramJoinChat(link: String): Chat = call {
        core.telegramJoinChat(link).toDomain()
    }

    override suspend fun telegramBotCallback(
        chatId: Long,
        messageId: Long,
        data: ByteArray,
    ): com.ayurust.data.model.CallbackAnswer = call {
        val answer = core.telegramBotCallback(chatId, messageId, data)
        com.ayurust.data.model.CallbackAnswer(
            message = answer.message,
            url = answer.url,
            alert = answer.alert,
        )
    }

    override suspend fun telegramSetBlocked(chatId: Long, blocked: Boolean) = call {
        core.telegramSetBlocked(chatId, blocked)
    }

    override suspend fun telegramChatTtl(chatId: Long): Long = call {
        core.telegramChatTtl(chatId)
    }

    override suspend fun telegramChatStats(chatId: Long): ChatStats = call {
        core.telegramChatStats(chatId).toDomain()
    }

    override suspend fun telegramSetChatTtl(chatId: Long, periodSecs: Long) = call {
        core.telegramSetChatTtl(chatId, periodSecs)
    }

    override suspend fun telegramSessions(): List<com.ayurust.data.model.Session> = call {
        core.telegramSessions().map { session ->
            com.ayurust.data.model.Session(
                hash = session.hash,
                device = session.device,
                platform = session.platform,
                appName = session.appName,
                ip = session.ip,
                country = session.country,
                createdAt = session.createdAt,
                activeAt = session.activeAt,
                current = session.current,
            )
        }
    }

    override suspend fun telegramTerminateSession(hash: Long) = call {
        core.telegramTerminateSession(hash)
    }

    override suspend fun telegramPrivacy(key: String): uniffi.ayu_ffi.FfiPrivacy = call {
        core.telegramPrivacy(key)
    }

    override suspend fun telegramSetPrivacy(key: String, value: uniffi.ayu_ffi.FfiPrivacy) =
        call { core.telegramSetPrivacy(key, value) }

    override suspend fun telegramTyping(chatId: Long): uniffi.ayu_ffi.FfiTypingKind? =
        call { core.telegramTyping(chatId) }

    override suspend fun telegramBlockedUsers(
        limit: Int,
    ): List<com.ayurust.data.model.BlockedUser> = call {
        core.telegramBlockedUsers(limit.toUInt()).map { user ->
            com.ayurust.data.model.BlockedUser(user.userId, user.name)
        }
    }

    override suspend fun telegramBotCommands(
        chatId: Long,
    ): List<com.ayurust.data.model.BotCommand> = call {
        core.telegramBotCommands(chatId).map { command ->
            com.ayurust.data.model.BotCommand(
                command = command.command,
                description = command.description,
            )
        }
    }

    override suspend fun telegramCommonChats(
        chatId: Long,
        limit: Int,
    ): List<com.ayurust.data.model.CommonChat> = call {
        core.telegramCommonChats(chatId, limit.toUInt()).map { chat ->
            com.ayurust.data.model.CommonChat(
                id = chat.id,
                title = chat.title,
                kind = when (chat.kind) {
                    FfiChatKind.PRIVATE -> ChatKind.PRIVATE
                    FfiChatKind.GROUP -> ChatKind.GROUP
                    FfiChatKind.CHANNEL -> ChatKind.CHANNEL
                    FfiChatKind.SAVED_MESSAGES -> ChatKind.SAVED_MESSAGES
                    FfiChatKind.SECRET -> ChatKind.SECRET
                },
            )
        }
    }

    override suspend fun telegramCreateGroup(title: String, memberIds: List<Long>): Chat = call {
        core.telegramCreateGroup(title, memberIds).toDomain()
    }

    override suspend fun telegramCreateChannel(title: String, about: String): Chat = call {
        core.telegramCreateChannel(title, about).toDomain()
    }

    override suspend fun telegramContacts(): List<com.ayurust.data.model.Contact> = call {
        core.telegramContacts().map { it.toDomain() }
    }

    override suspend fun telegramParticipants(
        chatId: Long,
        limit: Int,
    ): List<com.ayurust.data.model.Participant> = call {
        core.telegramParticipants(chatId, limit.toUInt()).map { participant ->
            com.ayurust.data.model.Participant(
                userId = participant.userId,
                name = participant.name,
                username = participant.username,
                bot = participant.bot,
            )
        }
    }

    override suspend fun telegramCanPost(chatId: Long): Boolean = call {
        core.telegramCanPost(chatId)
    }

    override suspend fun telegramGroupPermissions(
        chatId: Long,
    ): com.ayurust.data.model.GroupPermissions = call {
        val permissions = core.telegramGroupPermissions(chatId)
        com.ayurust.data.model.GroupPermissions(
            canPost = permissions.canPost,
            canSendMedia = permissions.canSendMedia,
            canCreatePolls = permissions.canCreatePolls,
            isAdmin = permissions.isAdmin,
        )
    }

    override suspend fun telegramInviteToGroup(
        chatId: Long,
        username: String,
    ): com.ayurust.data.model.Participant = call {
        val participant = core.telegramInviteToGroup(chatId, username)
        com.ayurust.data.model.Participant(
            userId = participant.userId,
            name = participant.name,
            username = participant.username,
            bot = participant.bot,
        )
    }

    override suspend fun telegramLeaveChat(chatId: Long): Unit = call {
        core.telegramLeaveChat(chatId)
    }

    override suspend fun telegramKickParticipant(chatId: Long, userId: Long): Unit = call {
        core.telegramKickParticipant(chatId, userId)
    }

    override suspend fun telegramSetAdmin(
        chatId: Long,
        userId: Long,
        admin: Boolean,
    ): Unit = call {
        core.telegramSetAdmin(chatId, userId, admin)
    }

    override suspend fun telegramExportInviteLink(chatId: Long): String = call {
        core.telegramExportInviteLink(chatId)
    }

    override suspend fun telegramEditChatTitle(chatId: Long, title: String): Unit = call {
        core.telegramEditChatTitle(chatId, title)
    }

    override suspend fun telegramUpdateChatInfo(
        chatId: Long,
        title: String,
        about: String,
    ): Boolean = call {
        core.telegramUpdateChatInfo(chatId, title, about)
    }

    override suspend fun telegramSetSlowMode(chatId: Long, seconds: Long): Unit = call {
        core.telegramSetSlowMode(chatId, seconds)
    }

    override suspend fun telegramJoinRequests(
        chatId: Long,
    ): List<com.ayurust.data.model.JoinRequest> = call {
        core.telegramJoinRequests(chatId).map { request ->
            com.ayurust.data.model.JoinRequest(
                userId = request.userId,
                name = request.name,
                username = request.username,
                date = request.date,
                bio = request.bio,
            )
        }
    }

    override suspend fun telegramResolveJoinRequest(
        chatId: Long,
        userId: Long,
        approve: Boolean,
    ): Boolean = call {
        core.telegramResolveJoinRequest(chatId, userId, approve)
    }

    override suspend fun telegramAdminLog(
        chatId: Long,
    ): List<com.ayurust.data.model.AdminLogEntry> = call {
        core.telegramAdminLog(chatId).map { entry ->
            com.ayurust.data.model.AdminLogEntry(
                id = entry.id,
                userName = entry.userName,
                action = entry.action,
                date = entry.date,
            )
        }
    }

    override suspend fun telegramExportedInvites(
        chatId: Long,
    ): List<com.ayurust.data.model.InviteLink> = call {
        core.telegramExportedInvites(chatId).map { it.toDomain() }
    }

    override suspend fun telegramCreateInviteLink(
        chatId: Long,
        title: String,
        expireSeconds: Long?,
        usageLimit: Long?,
    ): com.ayurust.data.model.InviteLink = call {
        core.telegramCreateInviteLink(chatId, title, expireSeconds, usageLimit).toDomain()
    }

    override suspend fun telegramRevokeInviteLink(
        chatId: Long,
        link: String,
    ): com.ayurust.data.model.InviteLink = call {
        core.telegramRevokeInviteLink(chatId, link).toDomain()
    }

    override suspend fun telegramDeleteRevokedInvite(chatId: Long, link: String): Unit = call {
        core.telegramDeleteRevokedInvite(chatId, link)
    }

    override suspend fun telegramStories(): List<com.ayurust.data.model.StoryPeer> = call {
        core.telegramStories().map { peer ->
            com.ayurust.data.model.StoryPeer(
                peerId = peer.peerId,
                title = peer.title,
                maxReadId = peer.maxReadId,
                stories = peer.stories.map { story ->
                    com.ayurust.data.model.Story(
                        id = story.id,
                        peerId = peer.peerId,
                        date = story.date,
                        expires = story.expires,
                        viewed = story.viewed,
                        caption = story.caption,
                        sentReaction = story.sentReaction,
                        media = story.media?.toDomain(),
                    )
                },
            )
        }
    }

    override suspend fun telegramDownloadStoryMedia(
        peerId: Long,
        storyId: Long,
        path: String,
    ): Long = call {
        core.telegramDownloadStoryMedia(peerId, storyId, path).toLong()
    }

    override suspend fun telegramReadStories(peerId: Long, maxId: Long): Boolean = call {
        core.telegramReadStories(peerId, maxId)
    }

    override suspend fun telegramStoryViewers(
        peerId: Long,
        storyId: Long,
        limit: Int,
    ): List<com.ayurust.data.model.StoryViewer> = call {
        core.telegramStoryViewers(peerId, storyId, limit.toUInt()).map { viewer ->
            com.ayurust.data.model.StoryViewer(
                userId = viewer.userId,
                name = viewer.name,
                username = viewer.username,
                date = viewer.date,
                reaction = viewer.reaction,
            )
        }
    }

    override suspend fun telegramReactStory(
        peerId: Long,
        storyId: Long,
        emoticon: String?,
    ): Unit = call {
        core.telegramReactStory(peerId, storyId, emoticon)
    }

    override suspend fun telegramReplyToStory(
        peerId: Long,
        storyId: Long,
        text: String,
    ): Boolean = call {
        core.telegramReplyToStory(peerId, storyId, text)
    }

    override suspend fun telegramRecentStickers(): List<com.ayurust.data.model.Sticker> = call {
        core.telegramRecentStickers().map { sticker ->
            com.ayurust.data.model.Sticker(
                id = sticker.id,
                emoji = sticker.emoji,
                mimeType = sticker.mimeType,
                animated = sticker.animated,
            )
        }
    }

    override suspend fun telegramDownloadStickerThumb(
        stickerId: Long,
        path: String,
    ): Long = call {
        core.telegramDownloadStickerThumb(stickerId, path).toLong()
    }

    override suspend fun telegramDownloadStickerFile(
        stickerId: Long,
        path: String,
    ): Long = call {
        core.telegramDownloadStickerFile(stickerId, path).toLong()
    }

    override suspend fun telegramSendSticker(chatId: Long, stickerId: Long): Message = call {
        core.telegramSendSticker(chatId, stickerId).toDomain()
    }

    override suspend fun stickerSets(): List<com.ayurust.data.model.StickerSet> = call {
        core.telegramStickerSets().map { set ->
            com.ayurust.data.model.StickerSet(
                id = set.id,
                accessHash = set.accessHash,
                title = set.title,
                count = set.count.toInt(),
                hasThumb = set.hasThumb,
                archived = set.archived,
            )
        }
    }

    override suspend fun uninstallStickerSet(id: ULong, accessHash: Long): Boolean = call {
        core.telegramUninstallStickerSet(id, accessHash)
    }

    override suspend fun reorderStickerSets(ids: List<ULong>): Boolean = call {
        core.telegramReorderStickerSets(ids)
    }

    override suspend fun stickerSetPreview(
        id: ULong,
        accessHash: Long,
    ): com.ayurust.data.model.StickerPreview = call {
        core.telegramStickerSetPreview(id, accessHash).let { preview ->
            com.ayurust.data.model.StickerPreview(
                id = preview.id,
                accessHash = preview.accessHash,
                title = preview.title,
                shortName = preview.shortName,
                setType = preview.setType,
                count = preview.count.toInt(),
                archived = preview.archived,
                stickers = preview.stickers.map { item ->
                    com.ayurust.data.model.StickerItem(
                        id = item.id,
                        accessHash = item.accessHash,
                        emoji = item.emoji,
                        mimeType = item.mimeType,
                        width = item.width.toInt(),
                        height = item.height.toInt(),
                    )
                },
            )
        }
    }

    override suspend fun stickerSetPreviewByName(
        shortName: String,
    ): com.ayurust.data.model.StickerPreview = call {
        core.telegramStickerSetPreviewByName(shortName).let { preview ->
            com.ayurust.data.model.StickerPreview(
                id = preview.id,
                accessHash = preview.accessHash,
                title = preview.title,
                shortName = preview.shortName,
                setType = preview.setType,
                count = preview.count.toInt(),
                archived = preview.archived,
                stickers = preview.stickers.map { item ->
                    com.ayurust.data.model.StickerItem(
                        id = item.id,
                        accessHash = item.accessHash,
                        emoji = item.emoji,
                        mimeType = item.mimeType,
                        width = item.width.toInt(),
                        height = item.height.toInt(),
                    )
                },
            )
        }
    }

    override suspend fun installStickerSet(
        id: ULong,
        accessHash: Long,
        archived: Boolean,
    ): Boolean = call {
        core.telegramInstallStickerSet(id, accessHash, archived)
    }

    override suspend fun telegramSendStory(
        path: String,
        isVideo: Boolean,
        caption: String,
        durationSecs: Int,
        width: Int,
        height: Int,
    ): Unit = call {
        core.telegramSendStory(
            path,
            isVideo,
            caption,
            durationSecs.toUInt(),
            width.toUInt(),
            height.toUInt(),
        )
    }

    override suspend fun telegramPostStory(
        kind: String,
        path: String,
        caption: String,
        privacy: String,
    ): Long = call {
        core.telegramPostStory(kind, path, caption, privacy)
    }

    override suspend fun telegramDeleteMessage(chatId: Long, messageId: Long): Unit = call {
        core.telegramDeleteMessage(chatId, messageId)
    }

    override suspend fun telegramDownloadMedia(
        chatId: Long,
        messageId: Long,
        path: String,
    ): Long = call {
        core.telegramDownloadMedia(chatId, messageId, path).toLong()
    }

    override suspend fun telegramSavedMusic(
        userId: Long,
        offset: Int,
        limit: Int,
    ): SavedMusic = call {
        core.telegramSavedMusic(userId, offset, limit).let { page ->
            SavedMusic(
                count = page.count.toInt(),
                tracks = page.tracks.map { track ->
                    MusicTrack(
                        documentId = track.documentId,
                        title = track.title,
                        performer = track.performer,
                        durationSecs = track.durationSecs.toInt(),
                        mimeType = track.mimeType,
                        size = track.size,
                        accessHash = track.accessHash,
                        fileReference = track.fileReference,
                    )
                },
            )
        }
    }

    override suspend fun telegramSaveMusic(
        reference: com.ayurust.data.model.SavedMusicRef,
        unsave: Boolean,
    ) = call {
        core.telegramSaveMusic(
            uniffi.ayu_ffi.FfiSavedMusicRef(
                documentId = reference.documentId,
                accessHash = reference.accessHash,
                fileReference = reference.fileReference,
                afterId = reference.afterId,
            ),
            unsave,
        )
    }

    override suspend fun telegramDownloadSavedMusic(documentId: Long, path: String): Long = call {
        core.telegramDownloadSavedMusic(documentId, path).toLong()
    }

    override suspend fun telegramSendText(
        chatId: Long,
        text: String,
        replyTo: Long?,
        silent: Boolean,
    ): Message = call {
        core.telegramSendText(chatId, text, replyTo, silent).toDomain()
    }

    override suspend fun telegramSendTextFormatted(
        chatId: Long,
        text: String,
        replyTo: Long?,
        silent: Boolean,
    ): Message = call {
        core.telegramSendTextFormatted(chatId, text, replyTo, silent).toDomain()
    }

    override suspend fun telegramDownloadThumbnail(
        chatId: Long,
        messageId: Long,
        path: String,
        maxWidth: Int,
    ): Long = call {
        core.telegramDownloadThumbnail(chatId, messageId, path, maxWidth.toUInt()).toLong()
    }

    override suspend fun telegramDownloadAvatar(chatId: Long, path: String): Boolean = call {
        core.telegramDownloadAvatar(chatId, path)
    }

    override suspend fun loadCustomEmoji(
        documentIds: List<Long>,
        directory: String,
    ): List<CustomEmojiFile> = call {
        core.telegramLoadCustomEmoji(documentIds, directory).map { file ->
            CustomEmojiFile(
                documentId = file.documentId,
                path = file.path,
                mimeType = file.mimeType,
            )
        }
    }

    override suspend fun telegramSendVoice(
        chatId: Long,
        path: String,
        durationSecs: Int,
    ): com.ayurust.data.model.Message = call {
        core.telegramSendVoice(chatId, path, durationSecs.toUInt()).toDomain()
    }

    override suspend fun telegramEditMessage(
        chatId: Long,
        messageId: Long,
        text: String,
    ): com.ayurust.data.model.Message = call {
        core.telegramEditMessage(chatId, messageId, text).toDomain()
    }

    override suspend fun telegramScheduleMessage(
        chatId: Long,
        text: String,
        replyTo: Long?,
        sendAtUnixSeconds: Long,
    ): com.ayurust.data.model.Message = call {
        core.telegramScheduleMessage(chatId, text, replyTo, sendAtUnixSeconds).toDomain()
    }

    override suspend fun telegramScheduledMessages(chatId: Long): List<Message> = call {
        core.telegramScheduledMessages(chatId).map { it.toDomain() }
    }

    override suspend fun telegramDeleteScheduled(chatId: Long, messageIds: List<Long>): Unit =
        call {
            core.telegramDeleteScheduled(chatId, messageIds)
        }

    override suspend fun telegramSetMuted(chatId: Long, muted: Boolean): Boolean = call {
        core.telegramSetMuted(chatId, muted)
    }

    override suspend fun telegramSetMuteUntil(
        chatId: Long,
        untilUnixSeconds: Long?,
    ): Boolean = call {
        core.telegramSetMuteUntil(chatId, untilUnixSeconds)
    }

    override suspend fun telegramUpdateProfile(
        firstName: String,
        lastName: String,
        about: String,
    ): Unit = call {
        core.telegramUpdateProfile(firstName, lastName, about)
    }

    override suspend fun telegramUpdateUsername(username: String?): String? = call {
        core.telegramUpdateUsername(username)
    }

    override suspend fun telegramSetOwnPhoto(path: String): Boolean = call {
        core.telegramSetOwnPhoto(path)
    }

    override suspend fun telegramSetChatPhoto(chatId: Long, path: String): Boolean = call {
        core.telegramSetChatPhoto(chatId, path)
    }

    override suspend fun telegramSelfProfile(): com.ayurust.data.model.SelfProfile = call {
        core.telegramSelfProfile().let { profile ->
            com.ayurust.data.model.SelfProfile(
                id = profile.id,
                name = profile.name,
                username = profile.username,
                phone = profile.phone,
                bio = profile.about,
                premium = profile.premium,
            )
        }
    }

    override suspend fun telegramUserProfile(chatId: Long): com.ayurust.data.model.UserProfile =
        call {
            core.telegramUserProfile(chatId).let { profile ->
                com.ayurust.data.model.UserProfile(
                    userId = profile.userId,
                    name = profile.name,
                    username = profile.username,
                    phone = profile.phone,
                    bio = profile.bio,
                    premium = profile.premium,
                    blocked = profile.blocked,
                    presence = when (val presence = profile.presence) {
                        is FfiPresence.Online -> com.ayurust.data.model.Presence.Online
                        is FfiPresence.Offline ->
                            com.ayurust.data.model.Presence.Offline(presence.wasOnline)
                        is FfiPresence.Recently -> com.ayurust.data.model.Presence.Recently
                        is FfiPresence.LastWeek -> com.ayurust.data.model.Presence.LastWeek
                        is FfiPresence.LastMonth -> com.ayurust.data.model.Presence.LastMonth
                        is FfiPresence.Unknown -> com.ayurust.data.model.Presence.Unknown
                    },
                )
            }
        }

    override suspend fun telegramUserPhotos(
        userId: Long,
        offset: Int,
        limit: Int,
        destinationDir: String,
    ): List<com.ayurust.data.model.ProfilePhoto> = call {
        core.telegramUserPhotos(userId, offset.toUInt(), limit.toUInt(), destinationDir).map { photo ->
            com.ayurust.data.model.ProfilePhoto(
                id = photo.id,
                date = photo.date,
                path = photo.path,
                videoPath = photo.videoPath,
            )
        }
    }

    override suspend fun telegramSendReaction(        chatId: Long,
        messageId: Long,
        emoticon: String?,
    ): com.ayurust.data.model.Message = call {
        core.telegramSendReaction(chatId, messageId, emoticon).toDomain()
    }

    override suspend fun telegramForwardMessages(
        fromChatId: Long,
        toChatId: Long,
        messageIds: List<Long>,
    ): Int = call {
        core.telegramForwardMessages(fromChatId, toChatId, messageIds).toInt()
    }

    override suspend fun telegramSendPhoto(
        chatId: Long,
        path: String,
        caption: String,
    ): Message = call {
        core.telegramSendPhoto(chatId, path, caption).toDomain()
    }

    override suspend fun telegramMessageReactions(
        chatId: Long,
        messageId: Long,
        limit: Int,
    ): List<com.ayurust.data.model.ReactionActor> = call {
        core.telegramMessageReactions(chatId, messageId, limit.toUInt()).map { actor ->
            com.ayurust.data.model.ReactionActor(
                userId = actor.userId,
                name = actor.name,
                username = actor.username,
                emoticon = actor.emoticon,
                date = actor.date,
            )
        }
    }

    override suspend fun telegramMessageIdAt(chatId: Long, unixSeconds: Long): Long? = call {
        core.telegramMessageIdAt(chatId, unixSeconds)
    }

    override suspend fun telegramSendAlbum(
        chatId: Long,
        paths: List<String>,
        caption: String,
    ): List<Message> = call {
        core.telegramSendAlbum(chatId, paths, caption.ifBlank { null })
            .map(FfiMessage::toDomain)
    }

    override suspend fun telegramSendFile(
        chatId: Long,
        path: String,
        caption: String,
        isVideo: Boolean,
        durationSecs: Int,
        width: Int,
        height: Int,
        mimeType: String,
    ): com.ayurust.data.model.Message = call {
        core.telegramSendFile(
            chatId,
            path,
            caption,
            isVideo,
            durationSecs.toUInt(),
            width.toUInt(),
            height.toUInt(),
            mimeType,
        ).toDomain()
    }

    override suspend fun telegramSendVideoNote(
        chatId: Long,
        path: String,
        width: Int,
        height: Int,
        durationSecs: Int,
    ): Message = call {
        core.telegramSendVideoNote(
            chatId,
            path,
            width.toUInt(),
            height.toUInt(),
            durationSecs.toUInt(),
        ).toDomain()
    }

    override suspend fun telegramSendPoll(
        chatId: Long,
        question: String,
        options: List<String>,
        multiple: Boolean,
        quiz: Boolean,
        correct: Int?,
    ): Message = call {
        core.telegramSendPoll(
            chatId,
            question,
            options,
            multiple,
            quiz,
            correct?.toLong(),
        ).toDomain()
    }

    override suspend fun telegramVotePoll(
        chatId: Long,
        messageId: Long,
        optionIndex: Int,
    ): Message = call {
        core.telegramVotePoll(chatId, messageId, optionIndex.toUInt()).toDomain()
    }

    override suspend fun telegramSendLocation(
        chatId: Long,
        latitude: Double,
        longitude: Double,
    ): Message = call {
        core.telegramSendLocation(chatId, latitude, longitude).toDomain()
    }

    override suspend fun telegramSendContact(
        chatId: Long,
        phone: String,
        firstName: String,
        lastName: String,
    ): Message = call {
        core.telegramSendContact(chatId, phone, firstName, lastName).toDomain()
    }

    override suspend fun plugins(): List<PluginInfo> = call {
        core.plugins().map(FfiPlugin::toDomain)
    }

    override suspend fun inspectPlugin(path: String): PluginInspection = call {
        core.pluginInspect(path).toDomain()
    }

    override suspend fun installPlugin(
        path: String,
        approved: Boolean,
        grants: List<String>,
    ): PluginInfo = call {
        core.pluginInstall(path, approved, grants).toDomain()
    }

    override suspend fun setPluginEnabled(id: String, enabled: Boolean): PluginInfo = call {
        core.pluginSetEnabled(id, enabled).toDomain()
    }

    override suspend fun setPluginGrant(
        id: String,
        permission: String,
        granted: Boolean,
    ): PluginInfo = call {
        core.pluginSetGrant(id, permission, granted).toDomain()
    }

    override suspend fun uninstallPlugin(id: String): Unit = call {
        core.pluginUninstall(id)
    }

    override suspend fun pluginPythonScript(id: String): com.ayurust.data.model.PluginScript? = call {
        core.pluginPythonScript(id)?.let { script ->
            com.ayurust.data.model.PluginScript(
                path = script.path,
                entry = script.entry,
                storageAllowed = script.storageAllowed,
            )
        }
    }

    override suspend fun pluginRun(id: String, eventJson: String): String = call {
        core.pluginRun(id, eventJson)
    }

    override suspend fun pluginSafeMode(): Boolean = call {
        core.pluginSafeMode()
    }

    override suspend fun pluginSetSafeMode(enabled: Boolean): Boolean = call {
        core.pluginSetSafeMode(enabled)
    }

    override suspend fun pluginReportFailure(id: String, error: String): PluginInfo = call {
        core.pluginReportFailure(id, error).toDomain()
    }

    override suspend fun pluginReportSuccess(id: String): PluginInfo = call {
        core.pluginReportSuccess(id).toDomain()
    }

    override suspend fun trustedSigners(): List<String> = call {
        core.trustedSigners()
    }

    override suspend fun trustSigner(key: String): Unit = call {
        core.trustSigner(key)
    }

    override suspend fun revokeSigner(key: String): Unit = call {
        core.revokeSigner(key)
    }

    override suspend fun draft(chatId: Long): String? = call {
        core.draft(chatId)
    }

    override suspend fun setDraft(chatId: Long, text: String): Unit = call {
        core.setDraft(chatId, text)
    }

    override suspend fun searchMessages(query: String, limit: Int): List<MessageSearchHit> = call {
        core.searchMessages(query, limit.toUInt()).map(FfiMessageSearchHit::toDomain)
    }

    private suspend fun <T> call(block: () -> T): T = withContext(dispatcher) { block() }

    companion object {
        /**
         * Loads the native library and opens the database. Blocking; call from
         * an I/O dispatcher (the bootstrap does).
         */
        fun open(
            dbPath: String,
            dispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): NativeAyuBridge {
            System.loadLibrary("ayu_ffi")
            val core = AyuCore.open(dbPath)
            return NativeAyuBridge(core, core.coreVersion(), dispatcher)
        }
    }
}

private fun FfiContact.toDomain(): com.ayurust.data.model.Contact =
    com.ayurust.data.model.Contact(
        userId = userId,
        name = name,
        username = username,
        phone = phone,
        accessHash = accessHash,
        imported = imported,
    )

private fun FfiDialogSyncPage.toDomain(): DialogSyncPage = DialogSyncPage(
    applied = applied.toInt(),
    total = total?.toInt(),
    exhausted = exhausted,
    page = page.toInt(),
    archived = archived,
    error = error,
)

private fun FfiChat.toDomain(): Chat = Chat(
    id = id,
    kind = when (kind) {
        FfiChatKind.PRIVATE -> ChatKind.PRIVATE
        FfiChatKind.GROUP -> ChatKind.GROUP
        FfiChatKind.CHANNEL -> ChatKind.CHANNEL
        FfiChatKind.SAVED_MESSAGES -> ChatKind.SAVED_MESSAGES
        FfiChatKind.SECRET -> ChatKind.SECRET
    },
    title = title,
    lastMessagePreview = lastMessagePreview,
    lastMessageTs = lastMessageTs,
    lastMessageId = lastMessageId,
    unreadCount = unreadCount.toInt(),
    pinned = pinned,
    muted = muted,
    archived = archived,
    avatarColor = avatarColor.toInt(),
    folderIds = folderIds,
    lastMessageMediaKind = lastMessageMediaKind?.toDomain(),
)

private fun Chat.toFfi(): FfiChat = FfiChat(
    id = id,
    kind = when (kind) {
        ChatKind.PRIVATE -> FfiChatKind.PRIVATE
        ChatKind.GROUP -> FfiChatKind.GROUP
        ChatKind.CHANNEL -> FfiChatKind.CHANNEL
        ChatKind.SAVED_MESSAGES -> FfiChatKind.SAVED_MESSAGES
        ChatKind.SECRET -> FfiChatKind.SECRET
    },
    title = title,
    lastMessagePreview = lastMessagePreview,
    lastMessageTs = lastMessageTs,
    lastMessageId = lastMessageId,
    unreadCount = unreadCount.coerceAtLeast(0).toUInt(),
    pinned = pinned,
    muted = muted,
    archived = archived,
    avatarColor = avatarColor.toUInt(),
    folderIds = folderIds,
    lastMessageMediaKind = lastMessageMediaKind?.toFfi(),
)

private fun FfiMessage.toDomain(): Message = Message(
    id = id,
    chatId = chatId,
    senderId = senderId,
    sentAt = sentAt,
    text = text,
    outgoing = outgoing,
    status = when (status) {
        FfiMessageStatus.SENDING -> MessageStatus.SENDING
        FfiMessageStatus.SENT -> MessageStatus.SENT
        FfiMessageStatus.READ -> MessageStatus.READ
        FfiMessageStatus.FAILED -> MessageStatus.FAILED
    },
    replyTo = replyTo,
    media = media?.toDomain(),
    deleted = deleted,
    edited = edited,
    reactions = reactions.map { reaction ->
        com.ayurust.data.model.Reaction(
            emoticon = reaction.emoticon,
            count = reaction.count.toInt(),
            chosen = reaction.chosen,
        )
    },
    poll = poll?.toDomain(),
    groupedId = groupedId,
    markup = markup.map { row -> row.map { it.toDomain() } },
    forwardFromName = forwardFromName,
    forwardFromId = forwardFromId,
    senderName = senderName,
    anonymousAdmin = anonymousAdmin,
    webPage = WebPagePreview.from(
        title = webTitle,
        description = webDescription,
        url = webUrl,
        siteName = webSite,
    ),
    contact = contact?.let {
        ContactCard(
            phone = it.phone,
            firstName = it.firstName,
            lastName = it.lastName,
            userId = it.userId,
        )
    },
    dice = dice?.let { DiceRoll(emoticon = it.emoticon, value = it.value) },
    location = location?.let {
        GeoPlace(lat = it.lat, long = it.long, title = it.title, address = it.address)
    },
    replyKeyboard = replyKeyboard?.map { row ->
        row.map { button ->
            com.ayurust.data.model.ReplyButton(
                text = button.text,
                kind = when (button.kind) {
                    FfiReplyButtonKind.TEXT -> com.ayurust.data.model.ReplyButtonKind.TEXT
                    FfiReplyButtonKind.REQUEST_PHONE -> com.ayurust.data.model.ReplyButtonKind.REQUEST_PHONE
                    FfiReplyButtonKind.REQUEST_LOCATION -> com.ayurust.data.model.ReplyButtonKind.REQUEST_LOCATION
                    FfiReplyButtonKind.REQUEST_POLL -> com.ayurust.data.model.ReplyButtonKind.REQUEST_POLL
                    FfiReplyButtonKind.OTHER -> com.ayurust.data.model.ReplyButtonKind.OTHER
                },
            )
        }
    },
    entities = entities.map { entity ->
        com.ayurust.data.model.TextEntity(
            kind = when (entity.kind) {
                FfiEntityKind.BOLD -> com.ayurust.data.model.EntityKind.BOLD
                FfiEntityKind.ITALIC -> com.ayurust.data.model.EntityKind.ITALIC
                FfiEntityKind.UNDERLINE -> com.ayurust.data.model.EntityKind.UNDERLINE
                FfiEntityKind.STRIKE -> com.ayurust.data.model.EntityKind.STRIKE
                FfiEntityKind.CODE -> com.ayurust.data.model.EntityKind.CODE
                FfiEntityKind.PRE -> com.ayurust.data.model.EntityKind.PRE
                FfiEntityKind.BLOCKQUOTE -> com.ayurust.data.model.EntityKind.BLOCKQUOTE
                FfiEntityKind.SPOILER -> com.ayurust.data.model.EntityKind.SPOILER
                FfiEntityKind.TEXT_URL -> com.ayurust.data.model.EntityKind.TEXT_URL
                FfiEntityKind.URL -> com.ayurust.data.model.EntityKind.URL
                FfiEntityKind.EMAIL -> com.ayurust.data.model.EntityKind.EMAIL
                FfiEntityKind.PHONE -> com.ayurust.data.model.EntityKind.PHONE
                FfiEntityKind.MENTION -> com.ayurust.data.model.EntityKind.MENTION
                FfiEntityKind.HASHTAG -> com.ayurust.data.model.EntityKind.HASHTAG
                FfiEntityKind.BOT_COMMAND -> com.ayurust.data.model.EntityKind.BOT_COMMAND
                FfiEntityKind.CUSTOM_EMOJI -> com.ayurust.data.model.EntityKind.CUSTOM_EMOJI
                FfiEntityKind.OTHER -> com.ayurust.data.model.EntityKind.OTHER
            },
            offset = entity.offset.toInt(),
            length = entity.length.toInt(),
            url = entity.url,
            documentId = entity.documentId,
        )
    },
)

private fun FfiInlineButton.toDomain(): com.ayurust.data.model.InlineButton =
    com.ayurust.data.model.InlineButton(
        text = text,
        kind = when (val kind = kind) {
            is FfiInlineButtonKind.Callback ->
                com.ayurust.data.model.InlineButtonKind.Callback(kind.data)
            is FfiInlineButtonKind.Url ->
                com.ayurust.data.model.InlineButtonKind.Url(kind.url)
            is FfiInlineButtonKind.WebView ->
                com.ayurust.data.model.InlineButtonKind.WebView(kind.url)
            is FfiInlineButtonKind.Copy ->
                com.ayurust.data.model.InlineButtonKind.Copy(kind.text)
            is FfiInlineButtonKind.SwitchInline ->
                com.ayurust.data.model.InlineButtonKind.SwitchInline(kind.query)
            is FfiInlineButtonKind.Other ->
                com.ayurust.data.model.InlineButtonKind.Other
        },
    )

private fun Message.toFfi(): FfiMessage = FfiMessage(
    id = id,
    chatId = chatId,
    senderId = senderId,
    sentAt = sentAt,
    text = text,
    outgoing = outgoing,
    status = when (status) {
        MessageStatus.SENDING -> FfiMessageStatus.SENDING
        MessageStatus.SENT -> FfiMessageStatus.SENT
        MessageStatus.READ -> FfiMessageStatus.READ
        MessageStatus.FAILED -> FfiMessageStatus.FAILED
    },
    replyTo = replyTo,
    media = media?.let { media ->
        FfiMedia(
            id = media.id,
            kind = media.kind.toFfi(),
            sizeBytes = media.sizeBytes.toULong(),
            mimeType = media.mimeType,
            width = media.width?.toUInt(),
            height = media.height?.toUInt(),
            durationSecs = media.durationSecs?.toUInt(),
            fileName = media.fileName,
            spoiler = media.spoiler,
            waveform = media.waveform
                .takeIf { it.isNotEmpty() }
                ?.map { it.toByte() }
                ?.toByteArray(),
        )
    },
    deleted = deleted,
    edited = edited,
    reactions = reactions.map { reaction ->
        FfiReaction(
            emoticon = reaction.emoticon,
            count = reaction.count.toUInt(),
            chosen = reaction.chosen,
        )
    },
    poll = poll?.toFfi(),
    groupedId = groupedId,
    markup = markup.map { row -> row.map { it.toFfi() } },
    forwardFromName = forwardFromName,
    forwardFromId = forwardFromId,
    senderName = senderName,
    anonymousAdmin = anonymousAdmin,
    webTitle = webPage?.title,
    webDescription = webPage?.description,
    webUrl = webPage?.url,
    webSite = webPage?.siteName,
    contact = contact?.let {
        FfiContactCard(
            phone = it.phone,
            firstName = it.firstName,
            lastName = it.lastName,
            userId = it.userId,
        )
    },
    dice = dice?.let { FfiDiceRoll(emoticon = it.emoticon, value = it.value) },
    location = location?.let {
        FfiGeoPlace(lat = it.lat, long = it.long, title = it.title, address = it.address)
    },
    replyKeyboard = replyKeyboard?.map { row ->
        row.map { button ->
            FfiReplyButton(
                text = button.text,
                kind = when (button.kind) {
                    com.ayurust.data.model.ReplyButtonKind.TEXT -> FfiReplyButtonKind.TEXT
                    com.ayurust.data.model.ReplyButtonKind.REQUEST_PHONE -> FfiReplyButtonKind.REQUEST_PHONE
                    com.ayurust.data.model.ReplyButtonKind.REQUEST_LOCATION -> FfiReplyButtonKind.REQUEST_LOCATION
                    com.ayurust.data.model.ReplyButtonKind.REQUEST_POLL -> FfiReplyButtonKind.REQUEST_POLL
                    com.ayurust.data.model.ReplyButtonKind.OTHER -> FfiReplyButtonKind.OTHER
                },
            )
        }
    },
    entities = entities.map { entity ->
        FfiMessageEntity(
            kind = when (entity.kind) {
                com.ayurust.data.model.EntityKind.BOLD -> FfiEntityKind.BOLD
                com.ayurust.data.model.EntityKind.ITALIC -> FfiEntityKind.ITALIC
                com.ayurust.data.model.EntityKind.UNDERLINE -> FfiEntityKind.UNDERLINE
                com.ayurust.data.model.EntityKind.STRIKE -> FfiEntityKind.STRIKE
                com.ayurust.data.model.EntityKind.CODE -> FfiEntityKind.CODE
                com.ayurust.data.model.EntityKind.PRE -> FfiEntityKind.PRE
                com.ayurust.data.model.EntityKind.BLOCKQUOTE -> FfiEntityKind.BLOCKQUOTE
                com.ayurust.data.model.EntityKind.SPOILER -> FfiEntityKind.SPOILER
                com.ayurust.data.model.EntityKind.TEXT_URL -> FfiEntityKind.TEXT_URL
                com.ayurust.data.model.EntityKind.URL -> FfiEntityKind.URL
                com.ayurust.data.model.EntityKind.EMAIL -> FfiEntityKind.EMAIL
                com.ayurust.data.model.EntityKind.PHONE -> FfiEntityKind.PHONE
                com.ayurust.data.model.EntityKind.MENTION -> FfiEntityKind.MENTION
                com.ayurust.data.model.EntityKind.HASHTAG -> FfiEntityKind.HASHTAG
                com.ayurust.data.model.EntityKind.BOT_COMMAND -> FfiEntityKind.BOT_COMMAND
                com.ayurust.data.model.EntityKind.CUSTOM_EMOJI -> FfiEntityKind.CUSTOM_EMOJI
                com.ayurust.data.model.EntityKind.OTHER -> FfiEntityKind.OTHER
            },
            offset = entity.offset.toUInt(),
            length = entity.length.toUInt(),
            url = entity.url,
            documentId = entity.documentId,
        )
    },
)

private fun com.ayurust.data.model.InlineButton.toFfi(): FfiInlineButton = FfiInlineButton(
    text = text,
    kind = when (val kind = kind) {
        is com.ayurust.data.model.InlineButtonKind.Callback ->
            FfiInlineButtonKind.Callback(kind.data)
        is com.ayurust.data.model.InlineButtonKind.Url ->
            FfiInlineButtonKind.Url(kind.url)
        is com.ayurust.data.model.InlineButtonKind.WebView ->
            FfiInlineButtonKind.WebView(kind.url)
        is com.ayurust.data.model.InlineButtonKind.Copy ->
            FfiInlineButtonKind.Copy(kind.text)
        is com.ayurust.data.model.InlineButtonKind.SwitchInline ->
            FfiInlineButtonKind.SwitchInline(kind.query)
        is com.ayurust.data.model.InlineButtonKind.Other ->
            FfiInlineButtonKind.Other
    },
)

private fun FfiPoll.toDomain(): Poll = Poll(
    id = id,
    question = question,
    options = options.map { option ->
        PollOption(text = option.text, voters = option.voters.toInt())
    },
    totalVoters = totalVoters.toInt(),
    chosen = chosen?.toInt(),
    closed = closed,
    quiz = quiz,
)

private fun Poll.toFfi(): FfiPoll = FfiPoll(
    id = id,
    question = question,
    options = options.map { option ->
        FfiPollOption(text = option.text, voters = option.voters.toLong())
    },
    totalVoters = totalVoters.toLong(),
    chosen = chosen?.toLong(),
    closed = closed,
    quiz = quiz,
)

private fun FfiMediaKind.toDomain(): MediaKind = when (this) {
    FfiMediaKind.PHOTO -> MediaKind.PHOTO
    FfiMediaKind.VIDEO -> MediaKind.VIDEO
    FfiMediaKind.VIDEO_NOTE -> MediaKind.VIDEO_NOTE
    FfiMediaKind.ANIMATION -> MediaKind.ANIMATION
    FfiMediaKind.VOICE -> MediaKind.VOICE
    FfiMediaKind.AUDIO -> MediaKind.AUDIO
    FfiMediaKind.DOCUMENT -> MediaKind.DOCUMENT
    FfiMediaKind.STICKER -> MediaKind.STICKER
}

private fun MediaKind.toFfi(): FfiMediaKind = when (this) {
    MediaKind.PHOTO -> FfiMediaKind.PHOTO
    MediaKind.VIDEO -> FfiMediaKind.VIDEO
    MediaKind.VIDEO_NOTE -> FfiMediaKind.VIDEO_NOTE
    MediaKind.ANIMATION -> FfiMediaKind.ANIMATION
    MediaKind.VOICE -> FfiMediaKind.VOICE
    MediaKind.AUDIO -> FfiMediaKind.AUDIO
    MediaKind.DOCUMENT -> FfiMediaKind.DOCUMENT
    MediaKind.STICKER -> FfiMediaKind.STICKER
}

private fun FfiMedia.toDomain(): MediaRef = MediaRef(
    id = id,
    kind = kind.toDomain(),
    sizeBytes = sizeBytes.toLong(),
    mimeType = mimeType,
    width = width?.toInt(),
    height = height?.toInt(),
    durationSecs = durationSecs?.toInt(),
    fileName = fileName,
    spoiler = spoiler,
    waveform = waveform?.map { it.toInt() and 0xFF } ?: emptyList(),
)

private fun FfiInviteLink.toDomain(): com.ayurust.data.model.InviteLink =
    com.ayurust.data.model.InviteLink(
        link = link,
        title = title,
        revoked = revoked,
        permanent = permanent,
        usage = usage,
        limit = limit,
        expireDate = expireDate,
        createdBy = createdBy,
    )

private fun FfiGhostSettings.toDomain(): GhostSettings = GhostSettings(
    hideOnlineStatus = hideOnlineStatus,
    hideTyping = hideTyping,
    hideReadReceipts = hideReadReceipts,
    hideStoryViews = hideStoryViews,
    markReadAfterSend = markReadAfterSend,
)

private fun GhostAction.toFfi(): FfiGhostAction = when (this) {
    GhostAction.READ_HISTORY -> FfiGhostAction.ReadHistory
    GhostAction.READ_MENTIONS -> FfiGhostAction.ReadMentions
    GhostAction.SET_TYPING -> FfiGhostAction.SetTyping
    GhostAction.UPDATE_ONLINE -> FfiGhostAction.UpdateOnline(true)
    GhostAction.READ_STORIES -> FfiGhostAction.ReadStories
}

private fun FfiLifecycleEffect.toDomain(): LifecycleEffect = when (this) {
    FfiLifecycleEffect.ResumeSync -> LifecycleEffect.ResumeSync
    FfiLifecycleEffect.PauseSync -> LifecycleEffect.PauseSync
    FfiLifecycleEffect.CancelBackgroundWork -> LifecycleEffect.CancelBackgroundWork
    FfiLifecycleEffect.ReleaseCaches -> LifecycleEffect.ReleaseCaches
    FfiLifecycleEffect.FlushPendingWrites -> LifecycleEffect.FlushPendingWrites
    is FfiLifecycleEffect.ScheduleReconnect -> LifecycleEffect.ScheduleReconnect(delayMs.toLong())
    FfiLifecycleEffect.CancelReconnect -> LifecycleEffect.CancelReconnect
    FfiLifecycleEffect.CloseNetwork -> LifecycleEffect.CloseNetwork
}

private fun FfiTelegramState.toDomain(): TelegramAuthState = TelegramAuthState(
    step = when (step) {
        FfiLoginStep.IDLE -> TelegramLoginStep.IDLE
        FfiLoginStep.AWAITING_CODE -> TelegramLoginStep.AWAITING_CODE
        FfiLoginStep.AWAITING_PASSWORD -> TelegramLoginStep.AWAITING_PASSWORD
        FfiLoginStep.AUTHORIZED -> TelegramLoginStep.AUTHORIZED
    },
    authorized = authorized,
    me = me,
    phone = phone,
    passwordHint = passwordHint,
)

private fun FfiQrLogin.toDomain(): QrLoginCode = QrLoginCode(
    token = token,
    url = url,
    expiresAt = expires,
)

private fun FfiPluginPermission.toDomain(): PluginPermission =
    PluginPermission(name = name, risk = risk)
private fun FfiPlugin.toDomain(): PluginInfo = PluginInfo(
    id = id,
    name = name,
    version = version,
    author = author,
    description = description,
    runtime = runtime,
    enabled = enabled,
    trust = trust,
    permissions = permissions.map(FfiPluginPermission::toDomain),
    granted = granted,
    crashCount = crashCount.toInt(),
    lastFailure = lastFailure,
)

private fun FfiPluginInspection.toDomain(): PluginInspection = PluginInspection(
    id = id,
    name = name,
    version = version,
    author = author,
    description = description,
    runtime = runtime,
    permissions = permissions.map(FfiPluginPermission::toDomain),
    signaturePresent = signaturePresent,
    signatureValid = signatureValid,
    signerKey = signerKey,
    signerTrusted = signerTrusted,
    fileCount = fileCount.toInt(),
    totalBytes = totalBytes.toLong(),
)

private fun FfiMessageSearchHit.toDomain(): MessageSearchHit = MessageSearchHit(
    chatId = chatId,
    chatTitle = chatTitle,
    messageId = messageId,
    sentAt = sentAt,
    outgoing = outgoing,
    preview = preview,
)

private fun FfiStatValue.toDomain(): StatValue = StatValue(
    current = current,
    previous = previous,
    growthPercent = growthPercent,
)

private fun FfiChatStats.toDomain(): ChatStats = ChatStats(
    broadcast = broadcast,
    // The FFI layer carries unix seconds in an Int; the domain keeps Long so
    // every other timestamp in the app has the same type.
    periodMinDate = periodMinDate.toLong(),
    periodMaxDate = periodMaxDate.toLong(),
    followers = followers?.toDomain(),
    viewsPerPost = viewsPerPost?.toDomain(),
    sharesPerPost = sharesPerPost?.toDomain(),
    reactionsPerPost = reactionsPerPost?.toDomain(),
    enabledNotificationsPercent = enabledNotificationsPercent,
    members = members?.toDomain(),
    messages = messages?.toDomain(),
    viewers = viewers?.toDomain(),
    posters = posters?.toDomain(),
    topPosters = topPosters.map { poster ->
        TopPoster(
            userId = poster.userId,
            name = poster.name,
            messages = poster.messages,
            avgChars = poster.avgChars,
        )
    },
    topAdmins = topAdmins.map { admin ->
        TopAdmin(
            userId = admin.userId,
            name = admin.name,
            deleted = admin.deleted,
            kicked = admin.kicked,
            banned = admin.banned,
        )
    },
    topInviters = topInviters.map { inviter ->
        TopInviter(
            userId = inviter.userId,
            name = inviter.name,
            invited = inviter.invited,
        )
    },
    recentPosts = recentPosts.map { post ->
        PostInteractions(
            messageId = post.messageId,
            views = post.views,
            shares = post.shares,
            reactions = post.reactions,
        )
    },
)
