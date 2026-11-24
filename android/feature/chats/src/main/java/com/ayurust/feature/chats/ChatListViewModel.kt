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

    fun startChat(username: String) {
        if (username.isBlank()) return
        viewModelScope.launch {
            telegram.startChat(username.trim())
                .onSuccess { chat ->
                    _startedChat.value = chat
                    repository.refresh()
                }
        }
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
        viewModelScope.launch {
            telegram.setMuted(chat.id, !chat.muted)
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
