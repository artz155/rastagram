package com.ayurust.feature.chats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.Chat
import com.ayurust.data.repository.ChatListState
import com.ayurust.data.repository.ChatRepository
import com.ayurust.data.repository.TelegramRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class ChatListScrollPosition(val index: Int, val offset: Int)

/**
 * Remembers the chat-list scroll position while the screen is not composed.
 * The list is disposed when a conversation opens; without this map the user
 * would return to the top of a long list. Keyed by archive/main and folder id.
 */
class ChatListScrollMemory {
    private val positions = mutableMapOf<String, ChatListScrollPosition>()

    fun get(key: String): ChatListScrollPosition? = positions[key]

    fun put(key: String, index: Int, offset: Int) {
        positions[key] = ChatListScrollPosition(index.coerceAtLeast(0), offset.coerceAtLeast(0))
    }
}

/**
 * State of the "New group" flow while the server request is in flight.
 */
data class GroupCreationState(
    val creating: Boolean = false,
    val error: String? = null,
)

/**
 * State of the "New channel" flow while the server request is in flight.
 *
 * A non-null [error] means the last attempt failed; it may be an empty string
 * when the bridge reported a failure without a message, so the screen can fall
 * back to its localized caption.
 */
data class ChannelCreationState(
    val creating: Boolean = false,
    val error: String? = null,
)

class ChatListViewModel(
    private val repository: ChatRepository,
    private val telegram: TelegramRepository,
    cacheDir: File,
    /** Live value of the "archive on mute" setting. */
    private val archiveOnMute: () -> Boolean = { false },
    /** Live value of the "unarchive on unmute" setting. */
    private val unarchiveOnUnmute: () -> Boolean = { false },
    /** Live value of the "keep archive when opening" setting. */
    private val keepArchivedOnOpen: () -> Boolean = { true },
) : ViewModel() {

    /**
     * Chats moved to the archive locally. The bridge has no per-chat archive
     * call, so the mark lives only in memory; the snapshots keep the row visible
     * in the archive folder while the server still lists it in the main one.
     */
    private val locallyArchived = MutableStateFlow<Map<Long, Chat>>(emptyMap())

    /** Server-archived chats that were unarchived locally. */
    private val locallyUnarchived = MutableStateFlow<Map<Long, Chat>>(emptyMap())

    /**
     * Cloud drafts (`messages.getAllDrafts`) by chat id. Local drafts stay
     * authoritative, so these only fill chats whose draft exists on another
     * device or was left there by an older install.
     */
    private val serverDrafts = MutableStateFlow<Map<Long, String>>(emptyMap())

    init {
        // Real-time events update only the affected row and folder totals; the
        // periodic full sync still discovers newly created dialogs.
        viewModelScope.launch {
            telegram.readUpdates.collect { chatId -> repository.refreshChat(chatId) }
        }
        viewModelScope.launch {
            telegram.messageUpdates.collect { chatId -> repository.refreshChat(chatId) }
        }
    }

    val state: StateFlow<ChatListState> = combine(
        repository.state,
        locallyArchived,
        locallyUnarchived,
        serverDrafts,
    ) { base, archived, unarchived, drafts ->
        DraftSyncPolicy.mergeDrafts(
            ArchivePolicy.applyLocalOverrides(base, archived, unarchived),
            drafts,
        )
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, repository.state.value)

    private val _avatars = MutableStateFlow<Map<Long, String>>(emptyMap())
    val avatars: StateFlow<Map<Long, String>> = _avatars.asStateFlow()

    /** Scroll offsets survive leaving the chat list for a conversation. */
    val scrollMemory = ChatListScrollMemory()

    /** Chat ids whose cache directory was already checked once in this session. */
    private val probedCachedAvatars = mutableSetOf<Long>()

    private val _startedChat = MutableStateFlow<Chat?>(null)
    /** Set after "@username" resolves; the app opens the conversation. */
    val startedChat: StateFlow<Chat?> = _startedChat.asStateFlow()

    private val _groupCreation = MutableStateFlow(GroupCreationState())
    /** Progress and failure of the "New group" screen. */
    val groupCreation: StateFlow<GroupCreationState> = _groupCreation.asStateFlow()

    private val _channelCreation = MutableStateFlow(ChannelCreationState())
    /** Progress and failure of the "New channel" screen. */
    val channelCreation: StateFlow<ChannelCreationState> = _channelCreation.asStateFlow()

    fun startChat(username: String) {
        val input = username.trim()
        if (input.isEmpty()) return
        viewModelScope.launch {
            val result = if (input.contains("t.me/") || input.contains("telegram.me/")) {
                telegram.joinChat(input)
            } else {
                telegram.startChat(input)
            }
            result
                .onSuccess { chat ->
                    _startedChat.value = chat
                    repository.refresh()
                }
                .onFailure { error ->
                    _joinError.value = error.message ?: "Could not open the chat"
                }
        }
    }

    private val _joinError = MutableStateFlow<String?>(null)
    /** Failure of the last "open by username / invite link" attempt. */
    val joinError: StateFlow<String?> = _joinError.asStateFlow()

    fun clearJoinError() {
        _joinError.value = null
    }

    private val _notice = MutableStateFlow<String?>(null)
    /** Short confirmation or failure of the last one-tap list action. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    fun clearNotice() {
        _notice.value = null
    }

    /**
     * Creates a basic group with [memberIds] and opens it through
     * [startedChat] once Telegram confirms the new chat.
     */
    fun createGroup(title: String, memberIds: List<Long>) {
        val trimmed = title.trim()
        if (trimmed.isEmpty() || memberIds.isEmpty() || _groupCreation.value.creating) return
        _groupCreation.value = GroupCreationState(creating = true)
        viewModelScope.launch {
            telegram.createGroup(trimmed, memberIds)
                .onSuccess { chat ->
                    _groupCreation.value = GroupCreationState()
                    _startedChat.value = chat
                    repository.refresh()
                }
                .onFailure { error ->
                    _groupCreation.value = GroupCreationState(
                        error = error.message ?: "Could not create the group",
                    )
                }
        }
    }

    /** Clears a failed group creation so the form can be retried cleanly. */
    fun clearGroupCreationError() {
        _groupCreation.update { it.copy(error = null) }
    }

    /**
     * Creates a broadcast channel with [title] and an optional [about] text, then
     * opens it through [startedChat] once Telegram confirms the new chat.
     */
    fun createChannel(title: String, about: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty() || _channelCreation.value.creating) return
        _channelCreation.value = ChannelCreationState(creating = true)
        viewModelScope.launch {
            telegram.createChannel(trimmed, about.trim())
                .onSuccess { chat ->
                    _channelCreation.value = ChannelCreationState()
                    _startedChat.value = chat
                    repository.refresh()
                }
                .onFailure { error ->
                    _channelCreation.value = ChannelCreationState(
                        error = error.message.orEmpty(),
                    )
                }
        }
    }

    /** Clears a failed channel creation so the form can be retried cleanly. */
    fun clearChannelCreationError() {
        _channelCreation.update { it.copy(error = null) }
    }

    fun consumeStartedChat() {
        _startedChat.value = null
    }

    private val avatarStore = AvatarStore(
        directory = File(cacheDir, "avatars"),
        scope = viewModelScope,
        fetch = { chatId, path -> telegram.downloadAvatar(chatId, path).getOrNull() },
    )

    init {
        // Cloud drafts are cheap to fetch once and make drafts typed on another
        // device visible after a restart; a failure just keeps the local rows.
        viewModelScope.launch { loadDrafts() }
        // Cached avatars are surfaced before any network request so reopening the
        // app shows photos immediately. The repository emits on every message,
        // so only chats that were not probed yet touch the filesystem; the old
        // version ran two stat calls per chat for every emission.
        viewModelScope.launch {
            repository.state.collect { state ->
                val known = _avatars.value
                val missing = buildMap {
                    for (chat in state.chats) {
                        if (chat.id in known || !probedCachedAvatars.add(chat.id)) continue
                        val path = avatarStore.cached(chat.id) ?: continue
                        put(chat.id, path)
                    }
                }
                if (missing.isNotEmpty()) {
                    _avatars.update { it + missing }
                }
            }
        }
        // A locally archived chat stays in the server's main folder, so its
        // preview and unread badge keep changing there; refresh the snapshot so
        // the archive folder does not show stale text.
        viewModelScope.launch {
            repository.state.collect { server ->
                if (server.chats.isEmpty()) return@collect
                val fresh = server.chats.associateBy { it.id }
                locallyArchived.update { refreshSnapshots(it, fresh) }
                locallyUnarchived.update { refreshSnapshots(it, fresh) }
            }
        }
    }

    fun loadMore() {
        viewModelScope.launch { repository.loadMore() }
    }

    private val _searchResults = MutableStateFlow<List<Chat>?>(null)
    /** SQLite-wide dialog search results; `null` falls back to the loaded rows. */
    val searchResults: StateFlow<List<Chat>?> = _searchResults.asStateFlow()

    private var searchJob: Job? = null

    /**
     * Debounced full-cache search. The chat list already filters loaded rows
     * instantly; this fills in matches beyond the first SQLite page, which is
     * the difference between finding a 700th dialog and not finding it at all.
     */
    fun searchChats(query: String) {
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _searchResults.value = null
            return
        }
        searchJob = viewModelScope.launch {
            delay(180)
            _searchResults.value = repository.searchDialogs(trimmed)
        }
    }

    /** Refreshes chat-list draft previews after leaving a conversation. */
    fun refreshDrafts() {
        viewModelScope.launch {
            repository.refreshDrafts()
            loadDrafts()
        }
    }

    /**
     * Pulls the account's cloud drafts for the row previews. Offline or
     * unconfigured Telegram keeps the previous values instead of hiding
     * previews the user already saw.
     */
    private suspend fun loadDrafts() {
        val drafts = telegram.drafts().getOrNull() ?: return
        serverDrafts.value = drafts.filterValues { it.isNotBlank() }
    }

    fun requestAvatar(chatId: Long) {
        avatarStore.request(chatId) { id, path ->
            _avatars.update { it + (id to path) }
        }
    }

    fun onChatOpened(chat: Chat) {
        // "Keep archive when opening" is on by default; turning it off returns
        // the chat to the main list as it is opened.
        if (ArchivePolicy.shouldUnarchiveOnOpen(keepArchivedOnOpen(), chat.archived)) {
            unarchiveLocally(chat)
            viewModelScope.launch {
                if (telegram.setArchived(chat.id, false).isFailure) {
                    // Server refused: restore the archive view.
                    locallyUnarchived.update { it - chat.id }
                    repository.refresh()
                }
            }
        }
        // Telegram keeps the "mark as unread" flag until it is cleared
        // explicitly: `readHistory` alone does not touch it. Opening a marked
        // dialog therefore clears the flag too, otherwise the next dialog sync
        // would bring the badge back. This is not a read receipt, so it is
        // independent of Ghost Mode.
        if (chat.unreadCount > 0) {
            viewModelScope.launch { telegram.setDialogUnread(chat.id, false) }
        }
        viewModelScope.launch { repository.markRead(chat.id) }
    }

    fun showArchived(archived: Boolean) {
        viewModelScope.launch { repository.showArchived(archived) }
    }

    fun selectFolder(folderId: Long?) {
        viewModelScope.launch { repository.selectFolder(folderId) }
    }

    fun toggleMute(chat: Chat) {
        val target = !chat.muted
        repository.setMutedLocally(chat.id, target)
        val archive = ArchivePolicy.shouldArchiveOnMute(
            muted = target,
            archiveOnMute = archiveOnMute(),
            archived = chat.archived,
        )
        val unarchive = ArchivePolicy.shouldUnarchiveOnUnmute(
            muted = target,
            unarchiveOnUnmute = unarchiveOnUnmute(),
            archived = chat.archived,
        )
        viewModelScope.launch {
            val result = telegram.setMuted(chat.id, target)
            if (result.isFailure) {
                // The server rejected the change, so the local mute is rolled
                // back and no archive move happens.
                repository.setMutedLocally(chat.id, chat.muted)
                repository.refresh()
                return@launch
            }
            if (archive) {
                archiveLocally(chat.copy(muted = target))
                if (telegram.setArchived(chat.id, true).isFailure) {
                    locallyArchived.update { it - chat.id }
                }
            }
            if (unarchive) {
                unarchiveLocally(chat.copy(muted = target))
                if (telegram.setArchived(chat.id, false).isFailure) {
                    locallyUnarchived.update { it - chat.id }
                }
            }
            repository.refresh()
        }
    }

    /** Mutes for `seconds` from now; `null` mutes forever. */
    fun muteFor(chat: Chat, seconds: Long?) {
        viewModelScope.launch {
            val until = seconds?.let { System.currentTimeMillis() / 1_000L + it }
            val result = telegram.setMuteUntil(chat.id, until ?: Long.MAX_VALUE)
            if (result.isSuccess && ArchivePolicy.shouldArchiveOnMute(
                    muted = true,
                    archiveOnMute = archiveOnMute(),
                    archived = chat.archived,
                )
            ) {
                archiveLocally(chat.copy(muted = true))
                if (telegram.setArchived(chat.id, true).isFailure) {
                    locallyArchived.update { it - chat.id }
                }
            }
            repository.refresh()
        }
    }

    fun togglePin(chat: Chat) {
        viewModelScope.launch { repository.setPinned(chat.id, !chat.pinned) }
    }

    /**
     * Archive toggle used by the configurable chat-row swipe. The bridge has no
     * per-chat archive call, so this reuses the same local overrides as the
     * "archive on mute" setting: the chat leaves the main list and appears in
     * the archive folder until the app restarts.
     */
    fun toggleArchive(chat: Chat) {
        if (chat.archived) unarchiveLocally(chat) else archiveLocally(chat)
    }

    fun markRead(chat: Chat) {
        viewModelScope.launch { repository.markRead(chat.id) }
    }

    /**
     * Sets the server-side "mark as unread" flag and shows the badge at once.
     *
     * The row is updated optimistically; a rejected request restores the old
     * counter. A success needs no reload: the Rust facade writes the same value
     * to SQLite, and later dialog syncs keep it by folding `unread_mark` into
     * the unread counter.
     */
    fun markUnread(chat: Chat) {
        val current = repository.state.value.chats.firstOrNull { it.id == chat.id } ?: chat
        if (!MarkUnreadPolicy.canMarkUnread(current.kind, current.unreadCount)) return
        val previous = current.unreadCount
        repository.setUnreadLocally(chat.id, 1)
        viewModelScope.launch {
            val accepted = telegram.setDialogUnread(chat.id, true).getOrNull() == true
            if (!accepted) {
                repository.setUnreadLocally(chat.id, previous)
                _notice.value = "Could not mark the chat as unread"
                return@launch
            }
            _notice.value = "Chat marked as unread"
        }
    }

    /** Marks every unread chat read locally and on the server. */
    fun markAllRead() {
        val unread = state.value.chats.filter { it.unreadCount > 0 }
        viewModelScope.launch {
            for (chat in unread) {
                telegram.markRead(chat.id)
                repository.markRead(chat.id)
            }
        }
    }

    fun deleteChat(chat: Chat) {
        locallyArchived.update { it - chat.id }
        locallyUnarchived.update { it - chat.id }
        viewModelScope.launch { repository.delete(chat.id) }
    }

    private val _bulkInProgress = MutableStateFlow(false)
    /** True while a multi-select delete/archive batch is running. */
    val bulkInProgress: StateFlow<Boolean> = _bulkInProgress.asStateFlow()

    /**
     * Deletes [chats] one by one. Rows disappear only after the repository
     * reports success, so a failed row stays visible for a retry; the failures
     * are summarised in one notice instead of interrupting the batch.
     *
     * The method is a no-op while another batch runs, which also protects the
     * confirmation button from a double tap.
     */
    fun deleteChats(chats: List<Chat>) {
        val targets = ChatBulkPolicy.eligibleForDelete(chats)
        if (targets.isEmpty() || !_bulkInProgress.compareAndSet(false, true)) return
        viewModelScope.launch {
            var failed = 0
            try {
                for (chat in targets) {
                    if (repository.delete(chat.id)) {
                        // A deleted row must not be resurrected by an archive
                        // override from an earlier single-row action.
                        locallyArchived.update { it - chat.id }
                        locallyUnarchived.update { it - chat.id }
                    } else {
                        failed++
                    }
                }
            } finally {
                _notice.value = ChatBulkPolicy.failureNotice(failed, ChatBulkAction.DELETE)
                _bulkInProgress.value = false
            }
        }
    }

    /**
     * Moves [chats] into or out of the server-side archive, one request at a
     * time. The local archive view changes immediately; a failed request puts
     * the previous override back, so only chats the server accepted stay moved.
     */
    fun archiveChats(chats: List<Chat>, archived: Boolean) {
        val targets = ChatBulkPolicy.eligibleForArchive(chats)
        if (targets.isEmpty() || !_bulkInProgress.compareAndSet(false, true)) return
        viewModelScope.launch {
            val action = if (archived) ChatBulkAction.ARCHIVE else ChatBulkAction.UNARCHIVE
            val previous = targets.associate { chat ->
                chat.id to (locallyArchived.value[chat.id] to locallyUnarchived.value[chat.id])
            }
            for (chat in targets) {
                if (archived) {
                    archiveLocally(chat.copy(archived = true))
                } else {
                    unarchiveLocally(chat.copy(archived = false))
                }
            }
            var failed = 0
            try {
                for (chat in targets) {
                    val accepted = telegram.setArchived(chat.id, archived).getOrNull() == true
                    if (!accepted) {
                        failed++
                        val (wasArchived, wasUnarchived) = previous.getValue(chat.id)
                        restoreOverrides(chat.id, wasArchived, wasUnarchived)
                    }
                }
            } finally {
                repository.refresh()
                _notice.value = ChatBulkPolicy.failureNotice(failed, action)
                _bulkInProgress.value = false
            }
        }
    }

    /**
     * Moves [chat] to the archive locally. The two override maps are mutually
     * exclusive, so a pending unarchive mark is dropped.
     */
    private fun archiveLocally(chat: Chat) {
        locallyUnarchived.update { it - chat.id }
        locallyArchived.update { it + (chat.id to chat) }
    }

    /**
     * Returns [chat] to the main list. A chat that was archived locally just
     * loses its mark; a server-archived chat needs the local "unarchived"
     * override to be hidden from the archive folder.
     */
    private fun unarchiveLocally(chat: Chat) {
        val wasLocal = locallyArchived.value.containsKey(chat.id)
        locallyArchived.update { it - chat.id }
        if (!wasLocal) {
            locallyUnarchived.update { it + (chat.id to chat) }
        }
    }

    /** Puts both overrides of one chat back after a failed bulk request. */
    private fun restoreOverrides(chatId: Long, archived: Chat?, unarchived: Chat?) {
        locallyArchived.update { map ->
            if (archived == null) map - chatId else map + (chatId to archived)
        }
        locallyUnarchived.update { map ->
            if (unarchived == null) map - chatId else map + (chatId to unarchived)
        }
    }

    private fun refreshSnapshots(
        snapshot: Map<Long, Chat>,
        fresh: Map<Long, Chat>,
    ): Map<Long, Chat> {
        if (snapshot.isEmpty()) return snapshot
        var changed = false
        val next = snapshot.mapValues { (id, chat) ->
            val live = fresh[id]
            if (live != null && live != chat) {
                changed = true
                live
            } else {
                chat
            }
        }
        return if (changed) next else snapshot
    }

    class Factory(
        private val repository: ChatRepository,
        private val telegram: TelegramRepository,
        private val cacheDir: File,
        private val archiveOnMute: () -> Boolean = { false },
        private val unarchiveOnUnmute: () -> Boolean = { false },
        private val keepArchivedOnOpen: () -> Boolean = { true },
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatListViewModel(
                repository,
                telegram,
                cacheDir,
                archiveOnMute,
                unarchiveOnUnmute,
                keepArchivedOnOpen,
            ) as T
    }
}
