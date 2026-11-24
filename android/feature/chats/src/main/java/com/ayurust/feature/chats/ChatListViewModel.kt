package com.ayurust.feature.chats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.Chat
import com.ayurust.data.repository.ChatRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class ChatListViewModel(
    private val repository: ChatRepository,
) : ViewModel() {

    val state: StateFlow<com.ayurust.data.repository.ChatListState> = repository.state

    fun loadMore() {
        viewModelScope.launch { repository.loadMore() }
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

    class Factory(private val repository: ChatRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatListViewModel(repository) as T
    }
}
