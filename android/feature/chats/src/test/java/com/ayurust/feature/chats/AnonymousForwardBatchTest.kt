package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Selection -> batch plan of the multi-select anonymous forward: ordering,
 * unsupported routes, the per-operation limit and duplicate ids.
 */
class AnonymousForwardBatchTest {

    private fun media(kind: MediaKind) = MediaRef(
        id = "m1",
        kind = kind,
        sizeBytes = 512,
        mimeType = when (kind) {
            MediaKind.PHOTO -> "image/jpeg"
            MediaKind.STICKER -> "image/webp"
            else -> "application/octet-stream"
        },
    )

    private fun message(
        id: Long,
        sentAt: Long = id,
        text: String = "text $id",
        media: MediaRef? = null,
        deleted: Boolean = false,
        groupedId: Long? = null,
    ) = Message(
        id = id,
        chatId = 10,
        senderId = 2,
        sentAt = sentAt,
        text = text,
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = media,
        deleted = deleted,
        groupedId = groupedId,
    )

    private fun ids(vararg values: Long): Set<Long> = values.toSet()

    @Test
    fun emptySelectionProducesAnEmptyBatch() {
        val batch = anonymousForwardBatch(listOf(message(1), message(2)), emptySet())

        assertTrue(batch.isEmpty)
        assertTrue(batch.supported.isEmpty())
        assertEquals(0, batch.skipped)
        assertEquals(0, batch.truncated)
    }

    @Test
    fun selectionWithoutLoadedMessagesIsEmpty() {
        val batch = anonymousForwardBatch(listOf(message(1)), ids(99))

        assertTrue(batch.isEmpty)
    }

    @Test
    fun supportedMessagesAreOrderedOldestFirstRegardlessOfListOrder() {
        // The chat window is newest-first; the batch must not follow it.
        val messages = listOf(message(30), message(10), message(20))

        val batch = anonymousForwardBatch(messages, ids(30, 10, 20))

        assertEquals(listOf(10L, 20L, 30L), batch.supported.map { it.id })
        assertEquals(0, batch.skipped)
        assertEquals(0, batch.truncated)
    }

    @Test
    fun equalSendTimesAreBrokenByIdToKeepTheOrderStable() {
        val messages = listOf(message(7, sentAt = 100), message(3, sentAt = 100), message(5, sentAt = 50))

        val batch = anonymousForwardBatch(messages, ids(7, 3, 5))

        assertEquals(listOf(5L, 3L, 7L), batch.supported.map { it.id })
    }

    @Test
    fun albumStickerDeletedAndEmptyMessagesAreSkipped() {
        val messages = listOf(
            message(1),
            message(2, groupedId = 77L),
            message(3, media = media(MediaKind.STICKER)),
            message(4, deleted = true),
            message(5, text = "   "),
            message(6, media = media(MediaKind.PHOTO)),
        )

        val batch = anonymousForwardBatch(messages, ids(1, 2, 3, 4, 5, 6))

        assertEquals(listOf(1L, 6L), batch.supported.map { it.id })
        assertEquals(4, batch.skipped)
        assertEquals(0, batch.truncated)
    }

    @Test
    fun duplicateRowsOfTheSameIdAreSentOnce() {
        // Optimistic sends can briefly appear twice: the same id must not be
        // uploaded twice.
        val messages = listOf(message(5, sentAt = 10), message(5, sentAt = 10, text = "newer text"))

        val batch = anonymousForwardBatch(messages, ids(5, 5))

        assertEquals(listOf(5L), batch.supported.map { it.id })
        assertEquals(0, batch.skipped)
        assertEquals(0, batch.truncated)
    }

    @Test
    fun batchIsCappedAtTheLimitAndReportsTheRestAsTruncated() {
        val messages = (1L..60L).map { message(it) }

        val batch = anonymousForwardBatch(messages, messages.map { it.id }.toSet())

        assertEquals(ANONYMOUS_FORWARD_LIMIT, batch.supported.size)
        assertEquals((1L..50L).toList(), batch.supported.map { it.id })
        assertEquals(0, batch.skipped)
        assertEquals(10, batch.truncated)
    }

    @Test
    fun theLimitAppliesToSendableMessagesNotToTheWholeSelection() {
        // 5 albums first in send order must not eat into the 50-message budget.
        val albums = (1L..5L).map { message(it, groupedId = 90L) }
        val photos = (6L..70L).map { message(it, media = media(MediaKind.PHOTO)) }

        val batch = anonymousForwardBatch(albums + photos, (1L..70L).toSet())

        assertEquals(ANONYMOUS_FORWARD_LIMIT, batch.supported.size)
        assertEquals(6L, batch.supported.first().id)
        assertEquals(55L, batch.supported.last().id)
        assertEquals(5, batch.skipped)
        assertEquals(15, batch.truncated)
    }

    @Test
    fun anExplicitLimitOfZeroOnlyCountsTheSelection() {
        val batch = anonymousForwardBatch(
            listOf(message(1), message(2, groupedId = 3L)),
            ids(1, 2),
            limit = 0,
        )

        assertTrue(batch.supported.isEmpty())
        assertEquals(1, batch.skipped)
        assertEquals(1, batch.truncated)
    }

    @Test
    fun deliveryIsSequentialInBatchOrder() = runTest {
        val messages = listOf(message(3), message(1), message(2))
        val batch = anonymousForwardBatch(messages, ids(1, 2, 3))
        val calls = mutableListOf<Pair<Long, Long>>()

        val outcome = deliverAnonymousBatch(batch, toChatId = 20) { message, target ->
            calls += message.id to target
        }

        assertEquals(listOf(1L to 20L, 2L to 20L, 3L to 20L), calls)
        assertEquals(AnonymousForwardOutcome(sent = 3, failed = 0), outcome)
    }

    @Test
    fun oneFailedMessageDoesNotStopTheRestOfTheBatch() = runTest {
        val messages = listOf(message(1), message(2), message(3))
        val batch = anonymousForwardBatch(messages, ids(1, 2, 3))
        val delivered = mutableListOf<Long>()

        val outcome = deliverAnonymousBatch(batch, toChatId = 20) { message, _ ->
            if (message.id == 2L) error("upload failed")
            delivered += message.id
        }

        assertEquals(listOf(1L, 3L), delivered)
        assertEquals(AnonymousForwardOutcome(sent = 2, failed = 1), outcome)
    }

    @Test
    fun cancellationStopsTheBatchInsteadOfCountingAFailure() = runTest {
        val messages = listOf(message(1), message(2), message(3))
        val batch = anonymousForwardBatch(messages, ids(1, 2, 3))
        var calls = 0

        try {
            deliverAnonymousBatch(batch, toChatId = 20) { _, _ ->
                calls += 1
                throw CancellationException("left the screen")
            }
            assertTrue("cancellation must propagate", false)
        } catch (_: CancellationException) {
            assertEquals(1, calls)
        }
    }

    @Test
    fun anEmptyBatchDeliversNothing() = runTest {
        val batch = AnonymousForwardBatch()

        var attempted = false
        val outcome = deliverAnonymousBatch(batch, toChatId = 20) { _, _ -> attempted = true }

        assertFalse(attempted)
        assertEquals(AnonymousForwardOutcome(), outcome)
    }
}
