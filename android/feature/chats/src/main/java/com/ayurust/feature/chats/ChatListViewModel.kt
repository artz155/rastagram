package com.ayurust.feature.chats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.Chat
import com.ayurust.data.repository.ChatRepository
import com.ayurust.data.repository.TelegramRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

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
) : ViewModel() {

    val state: StateFlow<com.ayurust.data.repository.ChatListState> = repository.state

    private val _avatars = MutableStateFlow<Map<Long, String>>(emptyMap())
    val avatars: StateFlow<Map<Long, String>> = _avatars.asStateFlow()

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
        // Cached avatars are surfaced before any network request so reopening the
        // app shows photos immediately.
        viewModelScope.launch {
            repository.state.collect { state ->
                val known = state.chats.mapNotNull { chat ->
                    avatarStore.cached(chat.id)?.let { path -> chat.id to path }
                }
                if (known.isNotEmpty()) {
                    _avatars.update { it + known }
                }
            }
        }
    }

    fun loadMore() {
        viewModelScope.launch { repository.loadMore() }
    }

    /** Refreshes chat-list draft previews after leaving a conversation. */
    fun refreshDrafts() {
        viewModelScope.launch { repository.refreshDrafts() }
    }

    fun requestAvatar(chatId: Long) {
        avatarStore.request(chatId) { id, path ->
            _avatars.update { it + (id to path) }
        }
    }

    fun onChatOpened(chat: Chat) {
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
        viewModelScope.launch {
            val result = telegram.setMuted(chat.id, target)
            if (result.isFailure) {
                repository.setMutedLocally(chat.id, chat.muted)
            }
            repository.refresh()
        }
    }

    /** Mutes for `seconds` from now; `null` mutes forever. */
    fun muteFor(chat: Chat, seconds: Long?) {
        viewModelScope.launch {
            val until = seconds?.let { System.currentTimeMillis() / 1_000L + it }
            telegram.setMuteUntil(chat.id, until ?: Long.MAX_VALUE)
            repository.refresh()
        }
    }

    fun togglePin(chat: Chat) {
        viewModelScope.launch { repository.setPinned(chat.id, !chat.pinned) }
    }

    fun markRead(chat: Chat) {
        viewModelScope.launch { repository.markRead(chat.id) }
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
        viewModelScope.launch { repository.delete(chat.id) }
    }

    class Factory(
        private val repository: ChatRepository,
        private val telegram: TelegramRepository,
        private val cacheDir: File,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatListViewModel(repository, telegram, cacheDir) as T
    }
}
