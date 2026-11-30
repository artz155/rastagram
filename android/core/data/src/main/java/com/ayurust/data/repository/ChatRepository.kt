package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.Chat
import com.ayurust.data.model.DialogSyncDiagnostics
import com.ayurust.data.model.DialogSyncState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

data class ChatListState(
    val chats: List<Chat> = emptyList(),
    val archived: Boolean = false,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    /**
     * True while the cursor-based server sync is running. The list stays
     * interactive; the screen shows a compact footer instead of blocking.
     */
    val syncing: Boolean = false,
    /**
     * Set only when the local page is short *and* the server sync has finished
     * (or the server itself is exhausted), so a partially synced cache never
     * pretends the list ended.
     */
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
 *
 * `refresh()` is cache-first and never touches the network. The server sync
 * runs separately through [syncAllDialogs] (one request per page, applied to
 * SQLite by Rust in a transaction) and publishes progress through
 * [diagnostics].
 */
class ChatRepository(
    private val provider: AyuBridgeProvider,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pageSize: Int = 60,
    scope: CoroutineScope? = null,
) {
    private val _state = MutableStateFlow(ChatListState())
    val state: StateFlow<ChatListState> = _state.asStateFlow()

    private val _diagnostics = MutableStateFlow(DialogSyncDiagnostics())
    val diagnostics: StateFlow<DialogSyncDiagnostics> = _diagnostics.asStateFlow()

    private val mutex = Mutex()
    private val syncGuard = Mutex()
    private val scope: CoroutineScope =
        scope ?: CoroutineScope(SupervisorJob() + dispatcher)
    private var offset = 0
    private var loadedArchived = false
    /** Last non-pinned row in the loaded window, used by keyset `loadMore`. */
    private var dialogCursor: Chat? = null
    /** Last local (SQLite) page came back short; server sync may still add rows. */
    private var localEndReached = false
    private var syncCompleted = false
    private var syncResumePossible = false
    private var syncStateLoaded = false
    private var syncPages = 0
    private var serverTotal: Int? = null

    /**
     * Cache-first load. Reads only SQLite; the caller starts [startSync] in the
     * background so the UI never waits for a full server traversal.
     */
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
            loadPersistedSyncState(bridge)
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
            dialogCursor = page.lastOrNull { chat -> !chat.pinned }
            localEndReached = page.size < pageSize
            _state.update {
                it.copy(
                    chats = page,
                    folders = folders,
                    folderId = folderId,
                    drafts = drafts,
                    loading = false,
                    endReached = localEndReached && syncCompleted,
                    error = null,
                )
            }
            publishDiagnostics(bridge, currentState(), null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _state.update { it.copy(loading = false, error = error.message ?: "failed to load chats") }
        }
    }

    /** Starts one background sync cycle; a second call is a no-op. */
    fun startSync() {
        scope.launch {
            ensureSyncState()
            if (syncCompleted) reconcile() else syncAllDialogs()
        }
    }

    /** Forces a fresh full traversal (e.g. after folder definitions changed). */
    fun startFullSync() {
        scope.launch {
            syncResumePossible = false
            syncAllDialogs()
        }
    }

    /** Starts one background reconcile pass after a completed sync. */
    fun startReconcile() {
        scope.launch { reconcile() }
    }

    /**
     * Walks the server cursor until Telegram reports the end. Each page is
     * already committed to SQLite by Rust; the visible window is re-read after
     * every page so rows appear without waiting for the whole account.
     *
     * A network error leaves the cursor at its last successful position, keeps
     * already applied rows, and the next call resumes from there. A second
     * concurrent loop is rejected by [syncGuard].
     */
    suspend fun syncAllDialogs() {
        val bridge = provider.bridge ?: return
        if (!syncGuard.tryLock()) return
        var failure: String? = null
        _state.update { it.copy(syncing = true) }
        _diagnostics.update { it.copy(state = DialogSyncState.SYNCING, lastError = null) }
        try {
            if (!syncResumePossible) {
                withContext(dispatcher) { bridge.telegramResetDialogSync() }
                syncPages = 0
                syncCompleted = false
                serverTotal = null
            }
            while (true) {
                val page = withContext(dispatcher) {
                    bridge.telegramSyncDialogPage(SYNC_PAGE_ROWS)
                }
                syncPages = maxOf(syncPages, page.page)
                page.total?.let { serverTotal = it }
                mutex.withLock { reloadLoadedWindowLocked(bridge, refreshTarget()) }
                publishDiagnostics(bridge, DialogSyncState.SYNCING, null)

                if (page.error != null) {
                    failure = page.error
                    syncResumePossible = true
                    break
                }
                if (page.exhausted) {
                    syncCompleted = true
                    syncResumePossible = false
                    break
                }
                if (page.applied == 0 && page.total == null) {
                    // No rows, no progress, no end marker: stop instead of
                    // spinning. The cursor is preserved for the next attempt.
                    failure = "dialog sync made no progress"
                    syncResumePossible = true
                    break
                }
                yield()
            }
            if (failure == null) {
                mutex.withLock { reloadLoadedWindowLocked(bridge, refreshTarget()) }
                withContext(dispatcher) {
                    bridge.setSetting(
                        SYNC_COMPLETE_SETTING,
                        "true",
                        System.currentTimeMillis(),
                    )
                }
                publishDiagnostics(bridge, DialogSyncState.COMPLETE, null, success = true)
            } else {
                publishDiagnostics(bridge, DialogSyncState.ERROR, failure)
            }
        } catch (cancelled: CancellationException) {
            syncResumePossible = true
            _diagnostics.update {
                it.copy(state = DialogSyncState.ERROR, lastError = "dialog sync cancelled")
            }
            throw cancelled
        } catch (error: Throwable) {
            val message = error.message ?: "dialog sync failed"
            syncResumePossible = true
            publishDiagnostics(bridge, DialogSyncState.ERROR, message)
        } finally {
            _state.update { it.copy(syncing = false) }
            syncGuard.unlock()
        }
    }

    /**
     * Periodic pass. After a completed full sync it fetches only the newest
     * page and refreshes the visible window; it does not refetch 1000 dialogs.
     * If the full sync never finished it resumes/continues that full sync.
     */
    suspend fun reconcile() {
        ensureSyncState()
        if (!syncCompleted) {
            syncAllDialogs()
            return
        }
        val bridge = provider.bridge ?: return
        if (!syncGuard.tryLock()) return
        _state.update { it.copy(syncing = true) }
        _diagnostics.update { it.copy(state = DialogSyncState.SYNCING) }
        try {
            val page = withContext(dispatcher) {
                bridge.telegramReconcileDialogPage(RECONCILE_PAGE_ROWS)
            }
            page.total?.let { serverTotal = it }
            syncPages = maxOf(syncPages, page.page)
            mutex.withLock { reloadLoadedWindowLocked(bridge, refreshTarget()) }
            if (page.error != null) {
                publishDiagnostics(bridge, DialogSyncState.ERROR, page.error)
            } else {
                publishDiagnostics(bridge, DialogSyncState.COMPLETE, null, success = true)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            publishDiagnostics(
                bridge,
                DialogSyncState.ERROR,
                error.message ?: "dialog reconcile failed",
            )
        } finally {
            _state.update { it.copy(syncing = false) }
            syncGuard.unlock()
        }
    }

    suspend fun loadMore() = mutex.withLock {
        val bridge = provider.bridge ?: return@withLock
        val current = _state.value
        if (current.loading || current.loadingMore || current.endReached) return@withLock
        if (loadedArchived != current.archived) return@withLock
        _state.update { it.copy(loadingMore = true) }
        try {
            val cursor = dialogCursor
            val page = if (cursor != null) {
                val keyset = withContext(dispatcher) {
                    bridge.listDialogsAfter(
                        archived = current.archived,
                        lastMessageTs = cursor.lastMessageTs,
                        lastMessageId = cursor.lastMessageId,
                        id = cursor.id,
                        limit = pageSize,
                    )
                }
                // Fakes and older bridges do not implement the keyset method;
                // fall back once to the legacy OFFSET path.
                keyset.ifEmpty {
                    withContext(dispatcher) {
                        bridge.listDialogs(current.archived, offset, pageSize)
                    }
                }
            } else {
                withContext(dispatcher) {
                    bridge.listDialogs(current.archived, offset, pageSize)
                }
            }
            offset += page.size
            page.lastOrNull { chat -> !chat.pinned }?.let { dialogCursor = it }
            val drafts = draftsFor(bridge, page)
            val shortPage = page.size < pageSize
            localEndReached = shortPage
            val finished = shortPage && syncCompleted
            _state.update {
                val merged = (it.chats + page).distinctBy { chat -> chat.id }
                it.copy(
                    chats = merged,
                    drafts = it.drafts + drafts,
                    loadingMore = false,
                    error = null,
                    endReached = finished,
                )
            }
            if (shortPage && !syncCompleted) {
                // The server still has rows this local page cannot see yet;
                // keep paging and show the sync footer instead of ending.
                startSync()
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

    /** Full-cache dialog search; used by the chat-list search field. */
    suspend fun searchDialogs(query: String, limit: Int = 100): List<Chat> {
        if (query.trim().isEmpty()) return emptyList()
        val bridge = provider.bridge ?: return emptyList()
        return try {
            withContext(dispatcher) {
                bridge.searchDialogs(query.trim(), _state.value.archived, limit)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Refreshes one loaded row and the folder totals after a real-time update,
     * without reloading the whole dialog page. Unknown rows are ignored; a new
     * dialog is discovered by the periodic sync.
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
        bridge: AyuBridge,
        chats: List<Chat>,
    ): Map<Long, String> = withContext(dispatcher) {
        buildMap {
            for (chat in chats) {
                val text = bridge.draft(chat.id)?.takeIf { it.isNotBlank() }
                if (text != null) put(chat.id, text)
            }
        }
    }

    suspend fun showArchived(archived: Boolean) {
        val changed = mutex.withLock {
            if (_state.value.archived == archived) return@withLock false
            offset = 0
            loadedArchived = archived
            dialogCursor = null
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
            state.copy(chats = state.chats.map { chat ->
                if (chat.id == chatId) chat.copy(unreadCount = clamped) else chat
            })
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

    /** Stops the background sync (used when the owning container goes away). */
    fun close() {
        runCatching { scope.cancel() }
    }

    private suspend fun ensureSyncState() {
        if (syncStateLoaded) return
        val bridge = provider.bridge ?: return
        loadPersistedSyncState(bridge)
    }

    private suspend fun loadPersistedSyncState(bridge: AyuBridge) {
        if (syncStateLoaded) return
        val complete = runCatching {
            withContext(dispatcher) { bridge.getSetting(SYNC_COMPLETE_SETTING) }
        }.getOrNull() == "true"
        val completedAt = runCatching {
            withContext(dispatcher) { bridge.getSetting(SYNC_COMPLETE_AT_SETTING) }
        }.getOrNull()?.toLongOrNull()?.let { millis ->
            // Rust stores Unix milliseconds for diagnostics.
            if (millis > 0) millis else null
        }
        syncCompleted = complete
        _diagnostics.update {
            it.copy(
                state = if (complete) DialogSyncState.COMPLETE else it.state,
                lastSuccessAt = completedAt ?: it.lastSuccessAt,
            )
        }
        syncStateLoaded = true
    }

    /**
     * Re-reads the rows currently shown (capped) plus folder counters after a
     * page commit. Capping keeps a 10 000-dialog account from re-reading every
     * loaded row on every page; rows below the cap arrive through [loadMore].
     */
    private suspend fun reloadLoadedWindowLocked(bridge: AyuBridge, target: Int) {
        val archived = _state.value.archived
        val loadedBefore = offset
        val target = target.coerceAtLeast(pageSize).coerceAtMost(MAX_REFRESH_ROWS)
        val rows = ArrayList<Chat>(target)
        var cursor = 0
        while (rows.size < target) {
            val limit = minOf(SQLITE_PAGE_MAX, target - rows.size)
            val page = withContext(dispatcher) { bridge.listDialogs(archived, cursor, limit) }
            if (page.isEmpty()) break
            rows.addAll(page)
            cursor += page.size
            if (page.size < limit) break
        }
        val folders = runCatching {
            withContext(dispatcher) { bridge.folders() }
        }.getOrDefault(_state.value.folders)
        val drafts = draftsFor(bridge, rows)
        // The refresh window is capped; rows the user already scrolled past
        // stay visible instead of disappearing when the window rolls.
        val freshIds = rows.mapTo(HashSet(rows.size)) { it.id }
        val tail = _state.value.chats.filter { it.id !in freshIds }
        val merged = if (tail.isEmpty()) rows else rows + tail
        offset = merged.size
        dialogCursor = merged.lastOrNull { chat -> !chat.pinned }
        loadedArchived = archived
        // One extra query distinguishes "the local cache has exactly `target`
        // rows" from "there are more rows below"; only the latter can keep the
        // list open once the server sync has finished. The probe uses the
        // previously loaded offset so a capped refresh window does not reset a
        // list the user already scrolled to the end.
        val probeOffset = maxOf(merged.size, loadedBefore)
        val hasMore = rows.size >= target && withContext(dispatcher) {
            bridge.listDialogs(archived, probeOffset, 1)
        }.isNotEmpty()
        localEndReached = rows.size < target || !hasMore
        _state.update {
            it.copy(
                chats = merged,
                folders = folders,
                drafts = drafts,
                loading = false,
                loadingMore = false,
                endReached = localEndReached && syncCompleted,
                error = null,
            )
        }
    }

    private fun refreshTarget(): Int = maxOf(offset, pageSize)

    private suspend fun publishDiagnostics(
        bridge: AyuBridge,
        state: DialogSyncState,
        error: String?,
        success: Boolean = false,
    ) {
        val stats = runCatching {
            withContext(dispatcher) { bridge.stats() }
        }.getOrNull()
        val folders = runCatching {
            withContext(dispatcher) { bridge.folders() }
        }.getOrNull()
        val now = System.currentTimeMillis()
        _diagnostics.update { current ->
            current.copy(
                serverCount = serverTotal ?: current.serverCount,
                sqliteCount = stats?.chats?.toInt() ?: current.sqliteCount,
                folderCount = folders?.size ?: current.folderCount,
                state = state,
                pages = syncPages,
                lastSuccessAt = if (success) {
                    now
                } else {
                    current.lastSuccessAt
                },
                lastError = when {
                    error != null -> error
                    state == DialogSyncState.COMPLETE || state == DialogSyncState.SYNCING -> null
                    else -> current.lastError
                },
            )
        }
    }

    private fun currentState(): DialogSyncState = _diagnostics.value.state

    private companion object {
        const val FOLDER_SETTING = "chats.folder"
        const val SYNC_COMPLETE_SETTING = "telegram.dialogs.synced"
        const val SYNC_COMPLETE_AT_SETTING = "telegram.dialogs.synced_at"
        /** Rows requested from Rust per page; the server caps a request at 100. */
        const val SYNC_PAGE_ROWS = 200
        /** Newest rows re-checked by the periodic reconcile pass. */
        const val RECONCILE_PAGE_ROWS = 100
        const val SQLITE_PAGE_MAX = 200
        /** Upper bound for re-reading rows after a page commit. */
        const val MAX_REFRESH_ROWS = 600
        val CHAT_ORDER: Comparator<Chat> = compareByDescending<Chat> { it.pinned }
            .thenByDescending { it.lastMessageTs }
            .thenByDescending { it.lastMessageId }
            .thenByDescending { it.id }
    }
}
