package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.Chat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ChatListState(
    val chats: List<Chat> = emptyList(),
    val archived: Boolean = false,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val endReached: Boolean = false,
    val error: String? = null,
    /** Server-side dialog folders; empty until the first sync completes. */
    val folders: List<com.ayurust.data.model.Folder> = emptyList(),
    /** Active folder filter, `null` for "All chats". */
    val folderId: Long? = null,
    /** Non-empty composer drafts by chat id; the list shows them instead of the last message. */
    val drafts: Map<Long, String> = emptyMap(),
)

/**
 * Dialog list state holder. Reads come from the Rust/SQLite pagination; the
 * repository keeps at most [pageSize] * pages rows in memory.
 */
class ChatRepository(
    private val provider: AyuBridgeProvider,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pageSize: Int = 60,
) {
    private val _state = MutableStateFlow(ChatListState())
    val state: StateFlow<ChatListState> = _state.asStateFlow()

    private val mutex = Mutex()
    private var offset = 0
    private var loadedArchived = false

    suspend fun refresh() = mutex.withLock {
        val bridge = provider.bridge
        if (bridge == null) {
            // No native core (missing .so, unsupported ABI, failed init): stop
            // the skeleton instead of implying that data is still loading.
            _state.update { it.copy(loading = false) }
            return@withLock
        }
        _state.update { it.copy(loading = true, error = null) }
        try {
            val archived = _state.value.archived
            val savedFolder = withContext(dispatcher) { bridge.getSetting(FOLDER_SETTING) }
            // Always load the unfiltered list: folder pages are rendered from
            // one in-memory list so horizontal paging never waits for a query.
            val page = withContext(dispatcher) {
                bridge.listDialogs(archived = archived, offset = 0, limit = pageSize)
            }
            val folders = withContext(dispatcher) { bridge.folders() }
            val persistedFolder = when (savedFolder) {
                null -> _state.value.folderId
                "" -> null
                else -> savedFolder.toLongOrNull()
            }
            val folderId = if (archived) {
                null
            } else {
                persistedFolder?.takeIf { id -> folders.any { it.id == id } }
            }
            val drafts = draftsFor(bridge, page)
            offset = page.size
            loadedArchived = archived
            _state.update {
                it.copy(
                    chats = page,
                    folders = folders,
                    folderId = folderId,
                    drafts = drafts,
                    loading = false,
                    endReached = page.size < pageSize,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _state.update { it.copy(loading = false, error = error.message ?: "failed to load chats") }
        }
    }

    suspend fun loadMore() = mutex.withLock {
        val bridge = provider.bridge ?: return@withLock
        val current = _state.value
        if (current.loading || current.loadingMore || current.endReached) return@withLock
        if (loadedArchived != current.archived) return@withLock
        _state.update { it.copy(loadingMore = true) }
        try {
            val page = withContext(dispatcher) {
                bridge.listDialogs(current.archived, offset, pageSize)
            }
            offset += page.size
            val drafts = draftsFor(bridge, page)
            _state.update {
                val merged = (it.chats + page).distinctBy { chat -> chat.id }
                it.copy(
                    chats = merged,
                    drafts = it.drafts + drafts,
                    loadingMore = false,
                    error = null,
                    endReached = page.size < pageSize,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _state.update { it.copy(loadingMore = false, error = error.message ?: "failed to load more") }
        }
    }

    /** Re-reads composer drafts for the already loaded chat page. */
    suspend fun refreshDrafts() = mutex.withLock {
        val bridge = provider.bridge ?: return@withLock
        val drafts = draftsFor(bridge, _state.value.chats)
        _state.update { it.copy(drafts = drafts) }
    }

    /**
     * Refreshes one loaded row and the folder totals after a real-time update,
     * without reloading the whole dialog page. Unknown rows are ignored; a new
     * dialog is discovered by the periodic full sync.
     */
    suspend fun refreshChat(chatId: Long) = mutex.withLock {
        val bridge = provider.bridge ?: return@withLock
        val fresh = withContext(dispatcher) { bridge.chat(chatId) } ?: return@withLock
        val folders = withContext(dispatcher) { bridge.folders() }
        _state.update { state ->
            val index = state.chats.indexOfFirst { it.id == chatId }
            if (index < 0) {
                state.copy(folders = folders)
            } else {
                val updated = state.chats.toMutableList().also { it[index] = fresh }
                updated.sortWith(CHAT_ORDER)
                state.copy(chats = updated, folders = folders)
            }
        }
    }

    /** Reads composer drafts for the visible page; runs off the main thread. */
    private suspend fun draftsFor(
        bridge: com.ayurust.data.bridge.AyuBridge,
        chats: List<Chat>,
    ): Map<Long, String> = withContext(dispatcher) {
        buildMap {
            for (chat in chats) {
                val text = bridge.draft(chat.id)?.takeIf { it.isNotBlank() }
                if (text != null) put(chat.id, text)
            }
        }
    }

    suspend fun showArchived(archived: Boolean) {        val changed = mutex.withLock {
            if (_state.value.archived == archived) return@withLock false
            offset = 0
            loadedArchived = archived
            _state.update {
                it.copy(
                    archived = archived,
                    // The archive is its own folder on the server; a tab
                    // filter must not leak into it.
                    folderId = if (archived) null else it.folderId,
                    chats = emptyList(),
                    loading = true,
                    endReached = false,
                    error = null,
                )
            }
            true
        }
        if (changed) refresh()
    }

    /**
     * Selects the folder tab. The list itself is not reloaded: the chat list
     * renders one unfiltered list and filters per page, so swiping between
     * folders is instant.
     */
    suspend fun selectFolder(folderId: Long?) {
        if (_state.value.folderId == folderId) return
        _state.update { it.copy(folderId = folderId) }
        val bridge = provider.bridge ?: return
        runCatching {
            withContext(dispatcher) {
                bridge.setSetting(
                    FOLDER_SETTING,
                    folderId?.toString() ?: "",
                    System.currentTimeMillis(),
                )
            }
        }
    }

    suspend fun markRead(chatId: Long) {
        val bridge = provider.bridge ?: return
        try {
            withContext(dispatcher) { bridge.markLocallyRead(chatId) }
            _state.update { state ->
                state.copy(chats = state.chats.map { chat ->
                    if (chat.id == chatId) chat.copy(unreadCount = 0) else chat
                })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Local read state is best-effort; the row is refreshed on next sync.
        }
    }

    suspend fun setPinned(chatId: Long, pinned: Boolean): Boolean {
        val bridge = provider.bridge ?: return false
        return try {
            val changed = withContext(dispatcher) { bridge.setPinned(chatId, pinned) }
            if (changed) {
                _state.update { state ->
                    state.copy(
                        chats = state.chats
                            .map { if (it.id == chatId) it.copy(pinned = pinned) else it }
                            .sortedWith(
                                compareByDescending<Chat> { it.pinned }
                                    .thenByDescending { it.lastMessageTs }
                                    .thenByDescending { it.lastMessageId }
                                    .thenByDescending { it.id },
                            ),
                    )
                }
            }
            changed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
    }

    /** Flips the mute flag immediately so a second swipe sees the new state. */
    fun setMutedLocally(chatId: Long, muted: Boolean) {
        _state.update { state ->
            state.copy(
                chats = state.chats.map { chat ->
                    if (chat.id == chatId) chat.copy(muted = muted) else chat
                },
            )
        }
    }

    /**
     * Replaces the unread counter of one loaded row without a query. Used by
     * "mark as unread" for the optimistic badge and its rollback; the Rust
     * facade persists the same value once the server accepts the change.
     */
    fun setUnreadLocally(chatId: Long, unreadCount: Int) {
        val clamped = unreadCount.coerceAtLeast(0)
        _state.update { state ->
            state.copy(
                chats = state.chats.map { chat ->
                    if (chat.id == chatId) chat.copy(unreadCount = clamped) else chat
                },
            )
        }
    }

    suspend fun delete(chatId: Long): Boolean {
        val bridge = provider.bridge ?: return false
        return try {
            val removed = withContext(dispatcher) { bridge.deleteChat(chatId) }
            if (removed) {
                _state.update { state ->
                    state.copy(chats = state.chats.filterNot { it.id == chatId })
                }
            }
            removed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
    }

    /** Called when the process is trimmed; keeps the visible list, drops nothing
     *  else because message pages are owned by screen ViewModels. */
    fun onMemoryPressure() {
        // The dialog list is inherently small (one row per chat, no messages or
        // media); it is not truncated here because doing so would make paging
        // skip chats and leave the list in a lying state.
    }

    private companion object {
        const val FOLDER_SETTING = "chats.folder"
        val CHAT_ORDER: Comparator<Chat> = compareByDescending<Chat> { it.pinned }
            .thenByDescending { it.lastMessageTs }
            .thenByDescending { it.lastMessageId }
            .thenByDescending { it.id }
    }
}
