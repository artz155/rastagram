package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.MessagePage
import com.ayurust.data.model.MessageSearchHit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Stateless message access. The screen ViewModel owns the bounded window; this
 * class only performs one keyset page request at a time.
 */
class MessageRepository(
    private val provider: AyuBridgeProvider,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun loadPage(chatId: Long, beforeId: Long?, limit: Int = 50): MessagePage {
        val bridge = provider.bridge ?: return MessagePage(emptyList(), null, true)
        return withContext(dispatcher) {
            bridge.loadMessages(chatId, beforeId, limit)
        }
    }

    suspend fun messageCount(chatId: Long): Long {
        val bridge = provider.bridge ?: return 0
        return withContext(dispatcher) { bridge.messageCount(chatId) }
    }

    /** Id of the newest cached message at or before [unixSeconds]. */
    suspend fun messageIdAt(chatId: Long, unixSeconds: Long): Long? {
        val bridge = provider.bridge ?: return null
        return withContext(dispatcher) { bridge.telegramMessageIdAt(chatId, unixSeconds) }
    }

    suspend fun draft(chatId: Long): String? {
        val bridge = provider.bridge ?: return null
        return withContext(dispatcher) { bridge.draft(chatId) }
    }

    suspend fun setDraft(chatId: Long, text: String) {
        val bridge = provider.bridge ?: return
        withContext(dispatcher) { bridge.setDraft(chatId, text) }
    }

    suspend fun search(query: String, limit: Int = 50): List<MessageSearchHit> {
        val bridge = provider.bridge ?: return emptyList()
        return withContext(dispatcher) { bridge.searchMessages(query, limit) }
    }

    /** Removes one row from the local cache without touching the server. */
    suspend fun deleteLocally(chatId: Long, messageId: Long): Boolean {
        val bridge = provider.bridge ?: return false
        return withContext(dispatcher) { bridge.deleteMessage(chatId, messageId) }
    }

    suspend fun edits(chatId: Long, messageId: Long): List<com.ayurust.data.model.MessageEdit> {
        val bridge = provider.bridge ?: return emptyList()
        return withContext(dispatcher) { bridge.messageEdits(chatId, messageId) }
    }

    suspend fun deleted(limit: Int = 200): List<com.ayurust.data.model.DeletedMessage> {
        val bridge = provider.bridge ?: return emptyList()
        return withContext(dispatcher) { bridge.deletedMessages(limit) }
    }

    /** Newline-separated regex filters (AyuGram-style message filters). */
    suspend fun filters(): String? {
        val bridge = provider.bridge ?: return null
        return withContext(dispatcher) { bridge.getSetting("filters.regex") }
    }

    suspend fun saveFilters(text: String) {
        val bridge = provider.bridge ?: return
        withContext(dispatcher) {
            bridge.setSetting("filters.regex", text, System.currentTimeMillis())
        }
    }

    /** Generic local setting, used for per-chat composer options. */
    suspend fun setting(key: String): String? {
        val bridge = provider.bridge ?: return null
        return withContext(dispatcher) { bridge.getSetting(key) }
    }

    suspend fun saveSetting(key: String, value: String) {
        val bridge = provider.bridge ?: return
        withContext(dispatcher) { bridge.setSetting(key, value, System.currentTimeMillis()) }
    }
}
