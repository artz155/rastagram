package com.ayurust.feature.chats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.repository.MessageRepository
import com.ayurust.data.repository.TelegramRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DownloadedMedia(
    val path: String,
    val mimeType: String,
    val sizeBytes: Long,
)

data class ChatUiState(
    val messages: List<Message> = emptyList(),
    val loading: Boolean = true,
    val loadingOlder: Boolean = false,
    val reachedStart: Boolean = false,
    /** Set when Telegram returned no older messages; stops server paging. */
    val remoteExhausted: Boolean = false,
    /** The in-memory window cap was hit; older pages are intentionally not fetched. */
    val windowLimitReached: Boolean = false,
    val sending: Boolean = false,
    val error: String? = null,
    val sendError: String? = null,
    val draft: String = "",
    val replyingTo: Message? = null,
    val downloaded: DownloadedMedia? = null,
)

/**
 * Holds one bounded page window per open chat. Messages are stored newest-first
 * to match `LazyColumn(reverseLayout = true)`; only ids and text are retained,
 * media bytes never enter this list.
 *
 * The ViewModel is scoped to the conversation screen (see `AyuApp`), so closing
 * a chat releases its messages immediately instead of keeping every visited
 * dialog alive in the Activity store.
 */
class ChatViewModel(
    private val repository: MessageRepository,
    private val telegram: TelegramRepository,
    private val chatId: Long,
    private val cacheDir: java.io.File,
    private val pageSize: Int = 50,
    private val maxInMemory: Int = 5_000,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var nextBeforeId: Long? = null
    private var loadingOlder = false
    private var initialLoaded = false
    private var draftJob: Job? = null

    init {
        viewModelScope.launch {
            repository.draft(chatId)?.let { draft ->
                _state.update { current ->
                    if (current.draft.isEmpty()) current.copy(draft = draft) else current
                }
            }
        }
        viewModelScope.launch {
            // Pull the latest server page before the first local read, so a
            // freshly synced dialog has more than its last message. Offline
            // simply falls back to the cache. Opening the chat is also the
            // point where a read receipt is sent, subject to Ghost Mode.
            telegram.markRead(chatId)
            val fetched = telegram.fetchHistory(chatId, pageSize).getOrDefault(emptyList())
            loadInitial(remoteExhausted = fetched.size < pageSize)
        }
    }

    fun loadInitial(remoteExhausted: Boolean = _state.value.remoteExhausted) {
        initialLoaded = false
        _state.value = ChatUiState(
            loading = true,
            remoteExhausted = remoteExhausted,
            draft = _state.value.draft,
        )
        viewModelScope.launch {
            try {
                val page = repository.loadPage(chatId, null, pageSize)
                nextBeforeId = page.messages.lastOrNull()?.id
                initialLoaded = true
                _state.value = ChatUiState(
                    messages = page.messages,
                    loading = false,
                    reachedStart = page.reachedStart,
                    remoteExhausted = remoteExhausted,
                    draft = _state.value.draft,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(loading = false, error = error.message ?: "failed to load messages")
                }
            }
        }
    }

    fun retry() {
        if (_state.value.messages.isEmpty()) {
            loadInitial()
        } else {
            _state.update { it.copy(error = null) }
            loadOlder()
        }
    }

    fun updateDraft(text: String) {
        _state.update { it.copy(draft = text) }
        draftJob?.cancel()
        draftJob = viewModelScope.launch {
            delay(250)
            repository.setDraft(chatId, text)
        }
    }

    fun startReply(message: Message) {
        _state.update { it.copy(replyingTo = message) }
    }

    fun cancelReply() {
        _state.update { it.copy(replyingTo = null) }
    }

    fun delete(message: Message) {
        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                telegram.deleteMessage(chatId, message.id).getOrThrow()
                _state.update { current ->
                    current.copy(messages = current.messages.filterNot { it.id == message.id })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(error = error.message ?: "failed to delete message")
                }
            }
        }
    }

    fun download(message: Message) {
        val media = message.media ?: return
        if (message.id <= 0) return
        viewModelScope.launch {
            try {
                val directory = java.io.File(cacheDir, chatId.toString()).apply { mkdirs() }
                val target = java.io.File(directory, "${message.id}.${extensionFor(media.kind)}")
                val size = telegram.downloadMedia(chatId, message.id, target.absolutePath)
                    .getOrThrow()
                _state.update {
                    it.copy(
                        downloaded = DownloadedMedia(
                            path = target.absolutePath,
                            mimeType = media.mimeType.ifBlank { "application/octet-stream" },
                            sizeBytes = size,
                        ),
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(error = error.message ?: "failed to download media")
                }
            }
        }
    }

    fun clearDownload() {
        _state.update { it.copy(downloaded = null) }
    }

    private fun extensionFor(kind: com.ayurust.data.model.MediaKind): String = when (kind) {
        com.ayurust.data.model.MediaKind.PHOTO -> "jpg"
        com.ayurust.data.model.MediaKind.VIDEO -> "mp4"
        com.ayurust.data.model.MediaKind.ANIMATION -> "mp4"
        com.ayurust.data.model.MediaKind.VOICE -> "ogg"
        com.ayurust.data.model.MediaKind.AUDIO -> "mp3"
        com.ayurust.data.model.MediaKind.STICKER -> "webp"
        com.ayurust.data.model.MediaKind.DOCUMENT -> "bin"
    }

    fun send(text: String) {
        val body = text.trim()
        if (body.isEmpty() || _state.value.sending) return
        draftJob?.cancel()
        val replyTo = _state.value.replyingTo?.id
        val temporaryId = -System.currentTimeMillis()
        val optimistic = Message(
            id = temporaryId,
            chatId = chatId,
            senderId = null,
            sentAt = System.currentTimeMillis() / 1_000,
            text = body,
            outgoing = true,
            status = MessageStatus.SENDING,
            replyTo = replyTo,
            media = null,
        )
        _state.update {
            it.copy(
                messages = (listOf(optimistic) + it.messages).take(maxInMemory),
                sending = true,
                sendError = null,
                draft = "",
                replyingTo = null,
            )
        }
        viewModelScope.launch {
            repository.setDraft(chatId, "")
        }
        viewModelScope.launch {
            try {
                telegram.sendText(chatId, body, replyTo).getOrThrow()
                loadInitial()
                _state.update { it.copy(sending = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map {
                            if (it.id == temporaryId) it.copy(status = MessageStatus.FAILED) else it
                        },
                        sending = false,
                        sendError = error.message ?: "message was not sent",
                    )
                }
            }
        }
    }

    /** Merges the newest local page after the foreground update poller ran. */
    fun refreshLocal() {
        if (_state.value.loading) return
        viewModelScope.launch {
            try {
                val page = repository.loadPage(chatId, null, pageSize)
                _state.update { current ->
                    val merged = (page.messages + current.messages)
                        .distinctBy { it.id }
                        .sortedByDescending { it.id }
                        .take(maxInMemory)
                    current.copy(messages = merged)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Keep the visible history; a later poll will retry.
            }
        }
    }

    fun loadOlder() {
        val current = _state.value
        if (!initialLoaded || loadingOlder || current.windowLimitReached || current.remoteExhausted) return
        if (current.messages.size >= maxInMemory) {
            _state.update { it.copy(windowLimitReached = true) }
            return
        }
        val before = nextBeforeId ?: return
        loadingOlder = true
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                val fetched = telegram.fetchHistory(chatId, pageSize, before)
                    .getOrDefault(emptyList())
                val remoteEmpty = fetched.isEmpty()
                val page = repository.loadPage(chatId, before, pageSize)
                nextBeforeId = page.messages.lastOrNull()?.id ?: before
                _state.update { current ->
                    val merged = (current.messages + page.messages)
                        .distinctBy { it.id }
                        .sortedByDescending { it.id }
                    current.copy(
                        messages = merged,
                        loadingOlder = false,
                        reachedStart = page.reachedStart && remoteEmpty,
                        remoteExhausted = remoteEmpty,
                        windowLimitReached = merged.size >= maxInMemory,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(loadingOlder = false, error = error.message ?: "failed to load older messages")
                }
            } finally {
                loadingOlder = false
            }
        }
    }

    class Factory(
        private val repository: MessageRepository,
        private val telegram: TelegramRepository,
        private val chatId: Long,
        private val cacheDir: java.io.File,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatViewModel(repository, telegram, chatId, cacheDir) as T
    }
}
