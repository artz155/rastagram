package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** One user-requested media download shown in the Downloads screen. */
data class DownloadEntry(
    val chatId: Long,
    val messageId: Long,
    val title: String,
    val kind: MediaKind?,
    val status: DownloadStatus,
    val path: String? = null,
    val sizeBytes: Long = 0L,
    val error: String? = null,
    val startedAt: Long,
    val finishedAt: Long? = null,
) {
    val key: String get() = "$chatId:$messageId"
}

enum class DownloadStatus { RUNNING, DONE, FAILED, CANCELLED }

/**
 * Pure ordering/merge rules for [DownloadRegistry].
 *
 * A message can be downloaded again after a failure, so entries are keyed by
 * `chatId:messageId` and replaced in place. Newest requests stay on top; the
 * list is capped so a long session cannot grow without bound.
 */
object DownloadList {

    const val MAX_ENTRIES = 200

    fun upsert(entries: List<DownloadEntry>, entry: DownloadEntry): List<DownloadEntry> {
        val merged = buildList {
            add(entry)
            entries.forEach { existing -> if (existing.key != entry.key) add(existing) }
        }
        return merged.take(MAX_ENTRIES)
    }

    fun updateStatus(
        entries: List<DownloadEntry>,
        chatId: Long,
        messageId: Long,
        status: DownloadStatus,
        path: String? = null,
        sizeBytes: Long = 0L,
        error: String? = null,
        now: Long,
    ): List<DownloadEntry> = entries.map { entry ->
        if (entry.chatId != chatId || entry.messageId != messageId) {
            entry
        } else {
            entry.copy(
                status = status,
                path = path ?: entry.path,
                sizeBytes = sizeBytes.takeIf { it > 0L } ?: entry.sizeBytes,
                error = error,
                finishedAt = if (status == DownloadStatus.RUNNING) null else now,
            )
        }
    }

    fun clearFinished(entries: List<DownloadEntry>): List<DownloadEntry> =
        entries.filter { it.status == DownloadStatus.RUNNING }

    fun remove(entries: List<DownloadEntry>, chatId: Long, messageId: Long): List<DownloadEntry> =
        entries.filterNot { it.chatId == chatId && it.messageId == messageId }

    /** Active downloads first, then finished ones, newest first inside each group. */
    fun visible(entries: List<DownloadEntry>): List<DownloadEntry> =
        entries.sortedWith(
            compareBy<DownloadEntry> { it.status != DownloadStatus.RUNNING }
                .thenByDescending { it.finishedAt ?: it.startedAt },
        )

    fun activeCount(entries: List<DownloadEntry>): Int =
        entries.count { it.status == DownloadStatus.RUNNING }
}

/**
 * One-shot retry intents for the Downloads screen. The screen can only open a
 * chat; the chat ViewModel consumes the intent for its own id once history is
 * loaded, so a failed global entry restarts with one tap.
 */
object DownloadRetryQueue {
    private val pending = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun enqueue(chatId: Long, messageId: Long) {
        pending += "$chatId:$messageId"
    }

    fun take(chatId: Long): Set<Long> {
        val prefix = "$chatId:"
        val ids = pending
            .filter { it.startsWith(prefix) }
            .mapNotNull { it.removePrefix(prefix).toLongOrNull() }
            .toSet()
        ids.forEach { pending.remove("$chatId:$it") }
        return ids
    }

    fun reset() {
        pending.clear()
    }
}

/**
 * Process-wide record of media downloads started from a conversation.
 *
 * The chat ViewModel owns the actual transfer; this registry only mirrors its
 * lifecycle so the Downloads screen can show active and finished files after
 * the conversation has been closed.
 */
object DownloadRegistry {

    private val _entries = MutableStateFlow<List<DownloadEntry>>(emptyList())
    val entries: StateFlow<List<DownloadEntry>> = _entries.asStateFlow()

    fun started(
        chatId: Long,
        messageId: Long,
        title: String,
        kind: MediaKind?,
        now: Long = System.currentTimeMillis(),
    ) {
        _entries.update { current ->
            DownloadList.upsert(
                current,
                DownloadEntry(
                    chatId = chatId,
                    messageId = messageId,
                    title = title,
                    kind = kind,
                    status = DownloadStatus.RUNNING,
                    startedAt = now,
                ),
            )
        }
    }

    fun finished(
        chatId: Long,
        messageId: Long,
        path: String,
        sizeBytes: Long,
        now: Long = System.currentTimeMillis(),
    ) {
        _entries.update { current ->
            DownloadList.updateStatus(
                current,
                chatId,
                messageId,
                DownloadStatus.DONE,
                path = path,
                sizeBytes = sizeBytes,
                now = now,
            )
        }
    }

    fun failed(
        chatId: Long,
        messageId: Long,
        error: String?,
        now: Long = System.currentTimeMillis(),
    ) {
        _entries.update { current ->
            DownloadList.updateStatus(
                current,
                chatId,
                messageId,
                DownloadStatus.FAILED,
                error = error,
                now = now,
            )
        }
    }

    fun cancelled(
        chatId: Long,
        messageId: Long,
        now: Long = System.currentTimeMillis(),
    ) {
        _entries.update { current ->
            DownloadList.updateStatus(
                current,
                chatId,
                messageId,
                DownloadStatus.CANCELLED,
                now = now,
            )
        }
    }

    fun clearFinished() {
        _entries.update { DownloadList.clearFinished(it) }
    }

    fun remove(chatId: Long, messageId: Long) {
        _entries.update { DownloadList.remove(it, chatId, messageId) }
    }

    /** Test/dev hook: forget everything. */
    fun reset() {
        _entries.value = emptyList()
    }
}
