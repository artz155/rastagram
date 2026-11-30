package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.CoreLifecycleState
import com.ayurust.data.model.CoreStats
import com.ayurust.data.model.DialogSyncPage
import com.ayurust.data.model.DialogSyncState
import com.ayurust.data.model.Folder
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
import com.ayurust.data.model.TelegramAuthState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatRepositoryTest {

    private class FakeBridge(
        private val pages: MutableList<List<Chat>> = mutableListOf(),
    ) : AyuBridge {
        override val version: String = "test"
        val calls = mutableListOf<Triple<Boolean, Int, Int>>()
        val folderCalls = mutableListOf<Long>()
        val readChats = mutableListOf<Long>()

        // --- dialog sync fake -------------------------------------------------
        /** When true, `listDialogs` reads [storedDialogs] instead of [pages]. */
        var storeMode = false
        val storedDialogs = mutableListOf<Chat>()
        val storedSettings = mutableMapOf<String, String>()
        var storedFolders: List<Folder> = emptyList()
        /** Optional scripted local pages used before [storedDialogs]. */
        var localPages: ArrayDeque<List<Chat>>? = null
        var onSyncPage: ((Int) -> DialogSyncPage)? = null
        var onReset: (() -> Unit)? = null
        var beforePage: (suspend () -> Unit)? = null
        val syncPageCalls = mutableListOf<Int>()
        var resets = 0
        var reconciles = 0

        override suspend fun listDialogs(archived: Boolean, offset: Int, limit: Int): List<Chat> {
            calls += Triple(archived, offset, limit)
            if (storeMode) {
                localPages?.let { scripted ->
                    if (scripted.isNotEmpty()) return scripted.removeFirst()
                }
                return storedDialogs
                    .asSequence()
                    .filter { it.archived == archived }
                    .drop(offset)
                    .take(limit)
                    .toList()
            }
            return pages.removeFirstOrNull().orEmpty()
        }

        override suspend fun listDialogsAfter(
            archived: Boolean,
            lastMessageTs: Long,
            lastMessageId: Long,
            id: Long,
            limit: Int,
        ): List<Chat> {
            if (!storeMode) return emptyList()
            localPages?.let { scripted ->
                if (scripted.isNotEmpty()) return scripted.removeFirst()
            }
            return storedDialogs
                .asSequence()
                .filter { chat ->
                    chat.archived == archived && !chat.pinned &&
                        (chat.lastMessageTs < lastMessageTs ||
                            (chat.lastMessageTs == lastMessageTs &&
                                (chat.lastMessageId < lastMessageId ||
                                    (chat.lastMessageId == lastMessageId && chat.id < id))))
                }
                .sortedWith(
                    compareByDescending<Chat> { it.lastMessageTs }
                        .thenByDescending { it.lastMessageId }
                        .thenByDescending { it.id },
                )
                .take(limit)
                .toList()
        }

        override suspend fun listDialogsInFolder(
            folderId: Long,
            archived: Boolean,
            offset: Int,
            limit: Int,
        ): List<Chat> {            folderCalls += folderId
            if (storeMode) {
                return storedDialogs
                    .asSequence()
                    .filter { it.archived == archived && folderId in it.folderIds }
                    .drop(offset)
                    .take(limit)
                    .toList()
            }
            return pages.removeFirstOrNull().orEmpty()
        }

        override suspend fun folders(): List<Folder> =
            if (storeMode) storedFolders else emptyList()

        override suspend fun chat(id: Long): Chat? = storedDialogs.firstOrNull { it.id == id }
        override suspend fun upsertChat(chat: Chat, updatedAt: Long) = Unit
        override suspend fun setUnread(chatId: Long, unread: Int): Boolean = false
        override suspend fun markLocallyRead(chatId: Long): Boolean {
            readChats += chatId
            return true
        }
        override suspend fun setPinned(chatId: Long, pinned: Boolean): Boolean = true
        override suspend fun deleteChat(chatId: Long): Boolean = false
        override suspend fun loadMessages(chatId: Long, beforeId: Long?, limit: Int): MessagePage =
            MessagePage(emptyList(), null, true)
        override suspend fun insertMessage(message: Message): Boolean = false
        override suspend fun recordIncoming(message: Message, incrementUnread: Boolean): Boolean = false
        override suspend fun deleteMessage(chatId: Long, messageId: Long): Boolean = false
        override suspend fun messageCount(chatId: Long): Long = 0
        override suspend fun deletedMessages(limit: Int) = emptyList<com.ayurust.data.model.DeletedMessage>()
        override suspend fun messageEdits(chatId: Long, messageId: Long) =
            emptyList<com.ayurust.data.model.MessageEdit>()
        override suspend fun getSetting(key: String): String? = storedSettings[key]
        override suspend fun setSetting(key: String, value: String, nowUnixMs: Long) {
            storedSettings[key] = value
        }

        override suspend fun stats(): CoreStats = if (storeMode) {
            CoreStats(1, storedDialogs.size.toLong(), 0, 0, 0)
        } else {
            CoreStats(1, 0, 0, 0, 0)
        }
        override suspend fun quickCheck(): Boolean = true
        override suspend fun maintenance() = Unit
        override suspend fun ghostSettings(): GhostSettings = GhostSettings()
        override suspend fun updateGhostSettings(patch: GhostSettingsPatch, nowUnixMs: Long): GhostSettings =
            GhostSettings()
        override suspend fun ghostDecide(action: GhostAction, nowUnixMs: Long): GhostDecision =
            GhostDecision.ALLOW
        override suspend fun ghostAudit(limit: Int): List<GhostAuditEntry> = emptyList()
        override suspend fun clearGhostAudit() = Unit
        override suspend fun antiRecallEnabled(): Boolean = true
        override suspend fun setAntiRecall(enabled: Boolean, nowUnixMs: Long): Boolean = enabled
        override suspend fun lifecycleState(): CoreLifecycleState = CoreLifecycleState.IDLE
        override suspend fun onVisible(nowMs: Long): List<LifecycleEffect> = emptyList()
        override suspend fun onHidden(nowMs: Long): List<LifecycleEffect> = emptyList()
        override suspend fun tick(nowMs: Long): List<LifecycleEffect> = emptyList()
        override suspend fun onNetworkLost(nowMs: Long): List<LifecycleEffect> = emptyList()
        override suspend fun onNetworkRestored(): List<LifecycleEffect> = emptyList()
        override suspend fun onTerminate(): List<LifecycleEffect> = emptyList()
        override suspend fun telegramOpen(
            sessionPath: String,
            apiId: Int,
            apiHash: String,
            sessionKey: ByteArray,
        ): TelegramAuthState = TelegramAuthState()
        override suspend fun telegramState(): TelegramAuthState = TelegramAuthState()
        override suspend fun telegramIsAuthorized(): TelegramAuthState = TelegramAuthState()
        override suspend fun telegramRequestCode(phone: String): TelegramAuthState =
            TelegramAuthState()
        override suspend fun telegramSubmitCode(code: String): TelegramAuthState = TelegramAuthState()
        override suspend fun telegramSubmitPassword(password: String): TelegramAuthState =
            TelegramAuthState()
        override suspend fun telegramQrStart(): com.ayurust.data.model.QrLoginCode =
            com.ayurust.data.model.QrLoginCode()
        override suspend fun telegramQrPoll(token: ByteArray): String = "waiting"
        override suspend fun telegramLogout(): TelegramAuthState = TelegramAuthState()
        override suspend fun telegramSyncDialogs(limit: Int): Int = 0
        override suspend fun telegramSyncDialogPage(limit: Int): DialogSyncPage {
            syncPageCalls += limit
            beforePage?.invoke()
            return onSyncPage?.invoke(limit)
                ?: DialogSyncPage(applied = 0, total = null, exhausted = true, page = 1)
        }
        override suspend fun telegramReconcileDialogPage(limit: Int): DialogSyncPage {
            reconciles += 1
            return onSyncPage?.invoke(limit)
                ?: DialogSyncPage(applied = 0, total = null, exhausted = true, page = 1)
        }
        override suspend fun telegramResetDialogSync() {
            resets += 1
            onReset?.invoke()
        }
        override suspend fun searchDialogs(
            query: String,
            archived: Boolean,
            limit: Int,
        ): List<Chat> = storedDialogs
            .asSequence()
            .filter { it.archived == archived }
            .filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.lastMessagePreview.contains(query, ignoreCase = true)
            }
            .take(limit)
            .toList()
        override suspend fun telegramSyncWarnings(): List<String> = emptyList()
        override suspend fun telegramPollUpdates(): Int = 0
        override suspend fun telegramMarkRead(chatId: Long): Boolean = false
        override suspend fun telegramSendTyping(chatId: Long): Boolean = false
        override suspend fun telegramScheduleMessage(
            chatId: Long,
            text: String,
            replyTo: Long?,
            sendAtUnixSeconds: Long,
        ): Message = error("not used")
        override suspend fun telegramScheduledMessages(chatId: Long) = emptyList<Message>()
        override suspend fun telegramDeleteScheduled(chatId: Long, messageIds: List<Long>) = Unit
        override suspend fun telegramSetMuted(chatId: Long, muted: Boolean): Boolean = muted
        override suspend fun telegramSetMuteUntil(chatId: Long, untilUnixSeconds: Long?): Boolean =
            untilUnixSeconds != null
        override suspend fun telegramSearchMessages(chatId: Long, query: String, limit: Int) =
            emptyList<Message>()
        override suspend fun telegramFetchMessage(chatId: Long, messageId: Long): Message =
            error("not used")

        override suspend fun telegramClearHistory(chatId: Long) = error("not used")

        override suspend fun telegramReportSpam(chatId: Long) = error("not used")

        override suspend fun telegramSendTextWhenOnline(
            chatId: Long,
            text: String,
            replyTo: Long?,
        ): Message = error("not used")

        override suspend fun telegramAddContact(
            chatId: Long,
            firstName: String,
            lastName: String,
            phone: String,
        ) = error("not used")

        override suspend fun telegramImportContact(
            phone: String,
            firstName: String,
            lastName: String,
        ) = error("not used")

        override suspend fun telegramDeleteContact(userId: Long, accessHash: Long) =
            error("not used")

        override suspend fun telegramSearchContacts(query: String) =
            emptyList<com.ayurust.data.model.Contact>()

        override suspend fun telegramSearchMedia(
            chatId: Long,
            kind: String,
            query: String,
            limit: Int,
        ): List<Message> = error("not used")

        override suspend fun telegramSearchGlobal(query: String, limit: Int) =
            emptyList<Message>()
        override suspend fun telegramPinnedMessage(chatId: Long): Message? = null
        override suspend fun telegramPinMessage(chatId: Long, messageId: Long, pinned: Boolean): Message? = null
        override suspend fun telegramTranslateMessage(
            chatId: Long,
            messageId: Long,
            toLang: String,
        ): String = ""
        override suspend fun telegramStartChat(username: String): Chat = error("not used")
        override suspend fun telegramJoinChat(link: String): Chat = error("not used")
        override suspend fun telegramBotCallback(
            chatId: Long,
            messageId: Long,
            data: ByteArray,
        ): com.ayurust.data.model.CallbackAnswer = error("not used")
        override suspend fun telegramSetBlocked(chatId: Long, blocked: Boolean) = error("not used")
        override suspend fun telegramCommonChats(
            chatId: Long,
            limit: Int,
        ): List<com.ayurust.data.model.CommonChat> = error("not used")
        override suspend fun telegramChatTtl(chatId: Long): Long = error("not used")
        override suspend fun telegramSetChatTtl(chatId: Long, periodSecs: Long) = error("not used")
        override suspend fun telegramSessions(): List<com.ayurust.data.model.Session> =
            error("not used")
        override suspend fun telegramTerminateSession(hash: Long) = error("not used")
        override suspend fun telegramPrivacy(key: String): uniffi.ayu_ffi.FfiPrivacy =
            error("not used")
        override suspend fun telegramSetPrivacy(
            key: String,
            value: uniffi.ayu_ffi.FfiPrivacy,
        ) = error("not used")
        override suspend fun telegramBotCommands(
            chatId: Long,
        ): List<com.ayurust.data.model.BotCommand> = error("not used")
        override suspend fun telegramTyping(chatId: Long): uniffi.ayu_ffi.FfiTypingKind? =
            error("not used")

        override suspend fun telegramBlockedUsers(
            limit: Int,
        ): List<com.ayurust.data.model.BlockedUser> = error("not used")
        override suspend fun telegramTranscribeAudio(chatId: Long, messageId: Long): String =
            error("not used")
        override suspend fun telegramCreateGroup(title: String, memberIds: List<Long>): Chat =
            error("not used")
        override suspend fun telegramCreateChannel(title: String, about: String): Chat =
            error("not used")
        override suspend fun telegramContacts() = emptyList<com.ayurust.data.model.Contact>()
        override suspend fun telegramParticipants(
            chatId: Long,
            limit: Int,
        ) = emptyList<com.ayurust.data.model.Participant>()
        override suspend fun telegramInviteToGroup(
            chatId: Long,
            username: String,
        ): com.ayurust.data.model.Participant = error("not used")
        override suspend fun telegramLeaveChat(chatId: Long) = Unit
        override suspend fun telegramKickParticipant(chatId: Long, userId: Long) = Unit
        override suspend fun telegramSetAdmin(chatId: Long, userId: Long, admin: Boolean) = Unit
        override suspend fun telegramExportInviteLink(chatId: Long): String = ""
        override suspend fun telegramEditChatTitle(chatId: Long, title: String) = Unit
        override suspend fun telegramSetSlowMode(chatId: Long, seconds: Long) = Unit
        override suspend fun telegramMessageReactions(
            chatId: Long,
            messageId: Long,
            limit: Int,
        ): List<com.ayurust.data.model.ReactionActor> = emptyList()
        override suspend fun telegramMessageIdAt(chatId: Long, unixSeconds: Long): Long? = null
        override suspend fun telegramStories(): List<com.ayurust.data.model.StoryPeer> =
            emptyList()
        override suspend fun telegramDownloadStoryMedia(
            peerId: Long,
            storyId: Long,
            path: String,
        ): Long = 0L
        override suspend fun telegramReadStories(peerId: Long, maxId: Long): Boolean = false
        override suspend fun telegramStoryViewers(
            peerId: Long,
            storyId: Long,
            limit: Int,
        ): List<com.ayurust.data.model.StoryViewer> = emptyList()
        override suspend fun telegramReactStory(peerId: Long, storyId: Long, emoticon: String?) = Unit
        override suspend fun telegramRecentStickers() =
            emptyList<com.ayurust.data.model.Sticker>()
        override suspend fun telegramDownloadStickerThumb(stickerId: Long, path: String) = 0L
        override suspend fun telegramSendSticker(chatId: Long, stickerId: Long): Message =
            error("not used")
        override suspend fun telegramSendStory(
            path: String,
            isVideo: Boolean,
            caption: String,
            durationSecs: Int,
            width: Int,
            height: Int,
        ) = Unit
        override suspend fun telegramUpdateProfile(firstName: String, lastName: String, about: String) = Unit
        override suspend fun telegramSelfProfile(): com.ayurust.data.model.SelfProfile =
            com.ayurust.data.model.SelfProfile(0L, "", null, null)
        override suspend fun telegramUserProfile(chatId: Long): com.ayurust.data.model.UserProfile =
            com.ayurust.data.model.UserProfile(chatId, "", null, null, "")
        override suspend fun telegramSetOnline(online: Boolean): Boolean = false
        override suspend fun telegramFetchHistory(
            chatId: Long,
            beforeId: Long?,
            limit: Int,
        ): List<Message> = emptyList()
        override suspend fun telegramSendText(
            chatId: Long,
            text: String,
            replyTo: Long?,
            silent: Boolean,
        ): Message = error("not used")
        override suspend fun telegramDeleteMessage(chatId: Long, messageId: Long) = Unit
        override suspend fun telegramDownloadMedia(
            chatId: Long,
            messageId: Long,
            path: String,
        ): Long = error("not used")

        override suspend fun telegramDownloadAvatar(chatId: Long, path: String): Boolean =
            error("not used")

        override suspend fun telegramSendVoice(
            chatId: Long,
            path: String,
            durationSecs: Int,
        ): Message = error("not used")

        override suspend fun telegramEditMessage(
            chatId: Long,
            messageId: Long,
            text: String,
        ): Message = error("not used")

        override suspend fun telegramSendReaction(
            chatId: Long,
            messageId: Long,
            emoticon: String?,
        ): Message = error("not used")

        override suspend fun telegramForwardMessages(
            fromChatId: Long,
            toChatId: Long,
            messageIds: List<Long>,
        ): Int = error("not used")

        override suspend fun telegramDownloadThumbnail(
            chatId: Long,
            messageId: Long,
            path: String,
            maxWidth: Int,
        ): Long = error("not used")

        override suspend fun telegramSendPhoto(
            chatId: Long,
            path: String,
            caption: String,
        ): Message = error("not used")

        override suspend fun telegramSendAlbum(
            chatId: Long,
            paths: List<String>,
            caption: String,
        ): List<Message> = error("not used")

        override suspend fun telegramSendFile(
            chatId: Long,
            path: String,
            caption: String,
            isVideo: Boolean,
            durationSecs: Int,
            width: Int,
            height: Int,
            mimeType: String,
        ): Message = error("not used")
        override suspend fun telegramSendVideoNote(
            chatId: Long,
            path: String,
            width: Int,
            height: Int,
            durationSecs: Int,
        ): Message = error("not used")
        override suspend fun telegramSendPoll(
            chatId: Long,
            question: String,
            options: List<String>,
            multiple: Boolean,
            quiz: Boolean,
            correct: Int?,
        ): Message = error("not used")
        override suspend fun telegramVotePoll(
            chatId: Long,
            messageId: Long,
            optionIndex: Int,
        ): Message = error("not used")
        override suspend fun telegramSendLocation(
            chatId: Long,
            latitude: Double,
            longitude: Double,
        ): Message = error("not used")
        override suspend fun plugins(): List<PluginInfo> = emptyList()
        override suspend fun inspectPlugin(path: String): PluginInspection =
            error("not used")
        override suspend fun installPlugin(
            path: String,
            approved: Boolean,
            grants: List<String>,
        ): PluginInfo = error("not used")
        override suspend fun setPluginEnabled(id: String, enabled: Boolean): PluginInfo =
            error("not used")
        override suspend fun setPluginGrant(
            id: String,
            permission: String,
            granted: Boolean,
        ): PluginInfo = error("not used")
        override suspend fun uninstallPlugin(id: String) = Unit
        override suspend fun pluginRun(id: String, eventJson: String): String =
            error("not used")

        override suspend fun pluginSafeMode(): Boolean = false

        override suspend fun pluginSetSafeMode(enabled: Boolean): Boolean = enabled

        override suspend fun pluginReportFailure(id: String, error: String): PluginInfo =
            error("not used")

        override suspend fun pluginReportSuccess(id: String): PluginInfo =
            error("not used")

        override suspend fun pluginPythonScript(
            id: String,
        ): com.ayurust.data.model.PluginScript? = null
        override suspend fun trustedSigners(): List<String> = emptyList()
        override suspend fun trustSigner(key: String) = Unit
        override suspend fun revokeSigner(key: String) = Unit
        override suspend fun draft(chatId: Long): String? = null
        override suspend fun setDraft(chatId: Long, text: String) = Unit
        override suspend fun searchMessages(
            query: String,
            limit: Int,
        ): List<MessageSearchHit> = emptyList()
    }

    private fun chat(id: Long, unread: Int = 0) = Chat(
        id = id,
        kind = ChatKind.PRIVATE,
        title = "Chat $id",
        lastMessagePreview = "hello",
        lastMessageTs = id,
        unreadCount = unread,
        pinned = false,
        muted = false,
        archived = false,
        avatarColor = 0xFF3390EC.toInt(),
    )

    private suspend fun setup(
        bridge: FakeBridge,
        pageSize: Int = 2,
    ): Pair<ChatRepository, ChatListState> {
        val provider = AyuBridgeProvider { bridge }
        provider.initialize()
        val repository = ChatRepository(
            provider = provider,
            dispatcher = UnconfinedTestDispatcher(),
            pageSize = pageSize,
        )
        return repository to repository.state.value
    }

    @Test
    fun `refresh loads the first page`() = runTest {
        val bridge = FakeBridge(mutableListOf(listOf(chat(1L), chat(2L))))
        val (repository, initial) = setup(bridge)
        assertTrue(initial.loading)

        repository.refresh()

        val state = repository.state.value
        assertEquals(listOf(1L, 2L), state.chats.map { it.id })
        assertFalse(state.loading)
        assertFalse(state.endReached)
        assertEquals(Triple(false, 0, 2), bridge.calls.single())
    }

    @Test
    fun `loadMore appends and detects the end`() = runTest {
        val bridge = FakeBridge()
        bridge.storeMode = true
        bridge.storedSettings["telegram.dialogs.synced"] = "true"
        bridge.storedDialogs.addAll(listOf(chat(1L), chat(2L), chat(3L)))
        bridge.localPages = ArrayDeque(
            listOf(
                listOf(chat(1L), chat(2L)),
                listOf(chat(3L)),
            ),
        )
        val (repository, _) = setup(bridge)
        repository.refresh()
        repository.loadMore()
        val state = repository.state.value
        assertEquals(listOf(1L, 2L, 3L), state.chats.map { it.id })
        assertTrue(state.endReached)
    }

    @Test
    fun `duplicate rows across pages are merged`() = runTest {
        val bridge = FakeBridge()
        bridge.storeMode = true
        bridge.storedDialogs.addAll(listOf(chat(1L), chat(2L), chat(3L)))
        bridge.localPages = ArrayDeque(
            listOf(
                listOf(chat(1L), chat(2L)),
                listOf(chat(2L), chat(3L)),
            ),
        )
        val (repository, _) = setup(bridge)
        repository.refresh()
        repository.loadMore()
        assertEquals(listOf(1L, 2L, 3L), repository.state.value.chats.map { it.id })
    }

    @Test
    fun `new chat above a page does not duplicate or skip the keyset tail`() = runTest {
        val bridge = FakeBridge()
        bridge.storeMode = true
        bridge.storedDialogs.addAll((5L downTo 1L).map { chat(it) })
        val (repository, _) = setup(bridge)
        repository.refresh()
        assertEquals(listOf(5L, 4L), repository.state.value.chats.map { it.id })

        // A newly active dialog appears above the loaded page. OFFSET paging
        // would return row 4 again and eventually skip the oldest row.
        bridge.storedDialogs.add(chat(6L))
        repository.loadMore()

        assertEquals(listOf(5L, 4L, 3L, 2L), repository.state.value.chats.map { it.id })
        repository.loadMore()
        assertEquals(listOf(5L, 4L, 3L, 2L, 1L), repository.state.value.chats.map { it.id })
    }

    @Test
    fun `markRead zeroes the unread badge`() = runTest {
        val bridge = FakeBridge(mutableListOf(listOf(chat(1, unread = 7))))
        val (repository, _) = setup(bridge)
        repository.refresh()
        repository.markRead(1)
        assertEquals(0, repository.state.value.chats.single().unreadCount)
        assertEquals(listOf(1L), bridge.readChats)
    }

    @Test
    fun `showArchived resets the list and queries archived rows`() = runTest {
        val bridge = FakeBridge(
            mutableListOf(
                listOf(chat(1)),
                listOf(chat(9)),
            ),
        )
        val (repository, _) = setup(bridge)
        repository.refresh()
        repository.showArchived(true)
        val state = repository.state.value
        assertTrue(state.archived)
        assertEquals(listOf(9L), state.chats.map { it.id })
        assertEquals(true, bridge.calls.last().first)
    }

    @Test
    fun `selecting a folder only changes the filter`() = runTest {
        val bridge = FakeBridge(
            mutableListOf(
                listOf(chat(1), chat(7)),
            ),
        )
        val (repository, _) = setup(bridge)
        repository.refresh()
        repository.selectFolder(42)
        val state = repository.state.value
        assertEquals(42L, state.folderId)
        // The list stays unfiltered in memory; the UI filters per folder page,
        // so switching tabs must not issue another query.
        assertEquals(listOf(1L, 7L), state.chats.map { it.id })
        assertTrue(bridge.folderCalls.isEmpty())
        assertEquals(1, bridge.calls.size)
    }

    @Test
    fun `repository without a bridge stays empty and does not crash`() = runTest {
        val provider = AyuBridgeProvider { error("not available") }
        val repository = ChatRepository(provider, UnconfinedTestDispatcher(), pageSize = 2)
        repository.refresh()
        val state = repository.state.value
        assertTrue(state.chats.isEmpty())
        assertNull(state.error)
        assertFalse(state.loading)
    }

    // ---------------------------------------------------- dialog sync paging

    /**
     * Fake cursor-based server. Each page adds up to [pageRows] chats to the
     * fake SQLite list, exactly like Rust would apply a page in a transaction.
     */
    private fun pagingBridge(
        total: Int,
        pageRows: Int,
        failAtPage: Int? = null,
    ): FakeBridge {
        val bridge = FakeBridge()
        bridge.storeMode = true
        var fetched = 0
        var pages = 0
        bridge.onReset = {
            fetched = 0
            pages = 0
        }
        bridge.onSyncPage = { _ ->
            pages += 1
            if (failAtPage == pages) {
                DialogSyncPage(
                    applied = 0,
                    total = total,
                    exhausted = false,
                    page = pages,
                    error = "offline",
                )
            } else {
                val end = minOf(fetched + pageRows, total)
                for (id in (fetched + 1)..end) {
                    if (bridge.storedDialogs.none { it.id == id.toLong() }) {
                        bridge.storedDialogs += chat(id.toLong())
                    }
                }
                val applied = end - fetched
                fetched = end
                DialogSyncPage(
                    applied = applied,
                    total = total,
                    exhausted = fetched >= total,
                    page = pages,
                )
            }
        }
        return bridge
    }

    private suspend fun repositoryFor(bridge: FakeBridge, pageSize: Int = 60): ChatRepository {
        val provider = AyuBridgeProvider { bridge }
        provider.initialize()
        return ChatRepository(
            provider = provider,
            dispatcher = UnconfinedTestDispatcher(),
            pageSize = pageSize,
        )
    }

    @Test
    fun `refresh stays cache-first and never starts the server sync`() = runTest {
        val bridge = pagingBridge(total = 1_000, pageRows = 100)
        bridge.storedDialogs.addAll((1L..100L).map { chat(it) })
        val repository = repositoryFor(bridge)

        repository.refresh()

        assertEquals(60, repository.state.value.chats.size)
        assertFalse(repository.state.value.loading)
        assertFalse(repository.state.value.endReached)
        assertTrue(bridge.syncPageCalls.isEmpty())
        assertEquals(0, bridge.resets)
    }

    @Test
    fun `cursor sync covers every account size without gaps or duplicates`() = runTest {
        for (total in listOf(0, 99, 100, 101, 200, 1_000, 10_000)) {
            val bridge = pagingBridge(total = total, pageRows = 100)
            val repository = repositoryFor(bridge)
            repository.refresh()
            repository.syncAllDialogs()

            val diagnostics = repository.diagnostics.value
            assertEquals(
                "stored rows for total=$total",
                total,
                bridge.storedDialogs.size,
            )
            assertEquals("distinct rows for total=$total", total, bridge.storedDialogs.distinctBy { it.id }.size)
            assertEquals(total, diagnostics.serverCount)
            assertEquals(total, diagnostics.sqliteCount)
            assertEquals(DialogSyncState.COMPLETE, diagnostics.state)
            assertNull(diagnostics.lastError)
            assertEquals("true", bridge.storedSettings["telegram.dialogs.synced"])
            if (total > 60) {
                assertFalse(
                    "endReached must stay false while more rows exist (total=$total)",
                    repository.state.value.endReached,
                )
            }
        }
    }

    @Test
    fun `network error keeps applied rows and does not end the list`() = runTest {
        val bridge = pagingBridge(total = 1_000, pageRows = 100, failAtPage = 2)
        val repository = repositoryFor(bridge)
        repository.refresh()

        repository.syncAllDialogs()

        val state = repository.state.value
        val diagnostics = repository.diagnostics.value
        assertEquals(100, bridge.storedDialogs.size)
        assertEquals(60, state.chats.size)
        assertFalse(state.endReached)
        assertFalse(state.syncing)
        assertEquals(DialogSyncState.ERROR, diagnostics.state)
        assertEquals("offline", diagnostics.lastError)
    }

    @Test
    fun `sync resumes from the preserved cursor after an error`() = runTest {
        val bridge = pagingBridge(total = 1_000, pageRows = 100, failAtPage = 2)
        val repository = repositoryFor(bridge)
        repository.refresh()
        repository.syncAllDialogs()
        assertEquals(1, bridge.resets)

        repository.syncAllDialogs()

        assertEquals(1_000, bridge.storedDialogs.size)
        assertEquals(
            "a resumed sync must not restart the cursor",
            1,
            bridge.resets,
        )
        assertEquals(DialogSyncState.COMPLETE, repository.diagnostics.value.state)
    }

    @Test
    fun `second sync call cannot start a parallel loop`() = runTest {
        val bridge = pagingBridge(total = 200, pageRows = 100)
        val gate = CompletableDeferred<Unit>()
        var firstPage = true
        bridge.beforePage = {
            if (firstPage) {
                firstPage = false
                gate.await()
            }
        }
        val repository = repositoryFor(bridge)
        repository.refresh()

        val job = backgroundScope.launch { repository.syncAllDialogs() }
        runCurrent()
        assertEquals(1, bridge.syncPageCalls.size)
        assertTrue(repository.state.value.syncing)
        assertFalse(repository.state.value.endReached)

        repository.syncAllDialogs()
        assertEquals(1, bridge.syncPageCalls.size)

        gate.complete(Unit)
        job.join()
        assertEquals(2, bridge.syncPageCalls.size)
        assertEquals(DialogSyncState.COMPLETE, repository.diagnostics.value.state)
    }

    @Test
    fun `cancelling a sync leaves the cursor resumable and stops the footer`() = runTest {
        val bridge = pagingBridge(total = 1_000, pageRows = 100)
        val gate = CompletableDeferred<Unit>()
        bridge.beforePage = { gate.await() }
        val repository = repositoryFor(bridge)
        repository.refresh()

        val job = backgroundScope.launch { repository.syncAllDialogs() }
        runCurrent()
        job.cancel()
        job.join()

        assertFalse(repository.state.value.syncing)
        assertEquals(DialogSyncState.ERROR, repository.diagnostics.value.state)
        assertTrue(bridge.storedDialogs.isEmpty())
    }

    @Test
    fun `restart replays from a fresh cursor without duplicating rows`() = runTest {
        val bridge = pagingBridge(total = 1_000, pageRows = 100)
        val repository = repositoryFor(bridge)
        repository.refresh()
        repository.syncAllDialogs()
        assertEquals(1, bridge.resets)

        // A completed sync starts a new full traversal on the next explicit
        // request (restart / account switch); SQLite upserts deduplicate.
        repository.syncAllDialogs()

        assertEquals(2, bridge.resets)
        assertEquals(1_000, bridge.storedDialogs.size)
        assertEquals(1_000, bridge.storedDialogs.distinctBy { it.id }.size)
    }

    @Test
    fun `search reaches rows outside the loaded page`() = runTest {
        val bridge = pagingBridge(total = 500, pageRows = 100)
        bridge.storedDialogs.addAll((1L..500L).map { chat(it) })
        val repository = repositoryFor(bridge)
        repository.refresh()
        assertEquals(60, repository.state.value.chats.size)

        val hits = repository.searchDialogs("Chat 450")

        assertEquals(listOf(450L), hits.map { it.id })
    }

    @Test
    fun `reconcile after a completed sync does not refetch the whole list`() = runTest {
        val bridge = pagingBridge(total = 1_000, pageRows = 100)
        val repository = repositoryFor(bridge)
        repository.refresh()
        repository.syncAllDialogs()
        val pagesAfterFullSync = bridge.syncPageCalls.size

        repository.reconcile()

        assertEquals(1, bridge.reconciles)
        assertEquals(
            "reconcile must not walk the cursor again",
            pagesAfterFullSync,
            bridge.syncPageCalls.size,
        )
        assertEquals(DialogSyncState.COMPLETE, repository.diagnostics.value.state)
    }
}
