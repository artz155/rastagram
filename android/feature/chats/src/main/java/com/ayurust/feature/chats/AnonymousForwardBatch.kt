package com.ayurust.feature.chats

import com.ayurust.data.model.Message
import kotlinx.coroutines.CancellationException

/** Most messages one "forward without author" operation may re-send. */
internal const val ANONYMOUS_FORWARD_LIMIT = 50

/**
 * Result of turning a multi-select selection into a re-send batch.
 *
 * [supported] is ordered oldest to newest, has unique ids and never holds more
 * than [ANONYMOUS_FORWARD_LIMIT] rows. [skipped] counts selected messages that
 * have no anonymous route (albums, stickers, deleted, empty, unfinished media);
 * [truncated] counts supported messages left out by the limit. Selected ids with
 * no loaded message are ignored, because nothing can be re-sent from them.
 */
internal data class AnonymousForwardBatch(
    val supported: List<Message> = emptyList(),
    val skipped: Int = 0,
    val truncated: Int = 0,
) {
    val isEmpty: Boolean get() = supported.isEmpty() && skipped == 0 && truncated == 0
}

/**
 * Orders the selected messages by send time (oldest first), drops duplicate
 * rows of the same id and splits them into sendable and skipped. Pure: it only
 * reads the loaded window, so the UI and tests share exactly the same plan.
 */
internal fun anonymousForwardBatch(
    messages: List<Message>,
    ids: Set<Long>,
    limit: Int = ANONYMOUS_FORWARD_LIMIT,
): AnonymousForwardBatch {
    if (ids.isEmpty()) return AnonymousForwardBatch()

    val ordered = messages
        .asSequence()
        .filter { it.id in ids }
        .distinctBy { it.id }
        .sortedWith(compareBy({ it.sentAt }, { it.id }))
        .toList()

    val supported = ArrayList<Message>(minOf(ordered.size, limit.coerceAtLeast(0)))
    var sendable = 0
    var skipped = 0
    for (message in ordered) {
        if (!canForwardAnonymously(message)) {
            skipped += 1
            continue
        }
        sendable += 1
        if (supported.size < limit) supported += message
    }

    return AnonymousForwardBatch(
        supported = supported,
        skipped = skipped,
        truncated = (sendable - supported.size).coerceAtLeast(0),
    )
}

/** Counts of one sequential re-send pass. */
internal data class AnonymousForwardOutcome(
    val sent: Int = 0,
    val failed: Int = 0,
)

/**
 * Re-sends [batch] strictly one message at a time, so a slow media upload never
 * turns into a burst of parallel requests. One failed upload does not abort the
 * rest of the batch; cancellation (leaving the screen) does.
 */
internal suspend fun deliverAnonymousBatch(
    batch: AnonymousForwardBatch,
    toChatId: Long,
    forward: suspend (Message, Long) -> Unit,
): AnonymousForwardOutcome {
    var sent = 0
    var failed = 0
    for (message in batch.supported) {
        try {
            forward(message, toChatId)
            sent += 1
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            failed += 1
        }
    }
    return AnonymousForwardOutcome(sent = sent, failed = failed)
}
