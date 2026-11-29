package com.ayurust.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ayurust.data.model.MessageSearchHit
import com.ayurust.data.repository.ChatRepository
import com.ayurust.data.repository.MessageRepository
import com.ayurust.data.repository.TelegramRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val results: List<SearchResultItem> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

class SearchViewModel(
    private val repository: MessageRepository,
    private val telegram: TelegramRepository,
    private val chats: ChatRepository,
    initialQuery: String,
) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState(query = initialQuery))
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        if (initialQuery.length >= 2) search(initialQuery)
    }

    fun updateQuery(text: String) {
        _state.update { it.copy(query = text) }
        job?.cancel()
        if (text.trim().length < 2) {
            _state.update { it.copy(results = emptyList(), loading = false, error = null) }
            return
        }
        job = viewModelScope.launch {
            delay(300)
            perform(text)
        }
    }

    private fun search(text: String) {
        job?.cancel()
        job = viewModelScope.launch { perform(text) }
    }

    private suspend fun perform(text: String) {
        _state.update { it.copy(loading = true, error = null) }
        try {
            // Neither the local search nor telegram.searchGlobal accepts a
            // media, sender or date parameter, so the repositories only get the
            // query and the panel filters the combined hits locally.
            val local = repository.search(text.trim(), 50)
            val remote = telegram.searchGlobal(text.trim(), 50).getOrDefault(emptyList())
            val titles = chats.state.value.chats.associate { chat -> chat.id to chat.title }
            val remoteHits = remote.map { message ->
                SearchResultItem(
                    hit = MessageSearchHit(
                        chatId = message.chatId,
                        chatTitle = titles[message.chatId] ?: "Chat ${message.chatId}",
                        messageId = message.id,
                        sentAt = message.sentAt,
                        outgoing = message.outgoing,
                        preview = message.text.take(160).ifBlank { "Media message" },
                    ),
                    // Only server messages carry a kind and an author; cached hits
                    // keep the unknown defaults so the filters never drop them.
                    mediaKind = message.media?.kind,
                    senderId = message.senderId,
                    senderName = message.senderName,
                    text = message.text,
                )
            }
            val localHits = local.map { SearchResultItem(hit = it) }
            val results = (remoteHits + localHits).distinctBy {
                it.hit.chatId to it.hit.messageId
            }
            _state.update { current ->
                if (current.query.trim() == text.trim()) {
                    current.copy(results = results, loading = false)
                } else {
                    current
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            _state.update {
                it.copy(loading = false, error = error.message ?: "search failed")
            }
        }
    }

    class Factory(
        private val repository: MessageRepository,
        private val telegram: TelegramRepository,
        private val chats: ChatRepository,
        private val initialQuery: String,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SearchViewModel(repository, telegram, chats, initialQuery) as T
    }
}
