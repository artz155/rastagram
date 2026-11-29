package com.ayurust.feature.chats

import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryDeletionPolicyTest {

    private fun message(id: Long, deleted: Boolean = false) = Message(
        id = id,
        chatId = -1_000_000_000_123L,
        senderId = null,
        sentAt = 1_700_000_000L,
        text = "text",
        outgoing = true,
        status = MessageStatus.SENT,
        replyTo = null,
        media = null,
        deleted = deleted,
    )

    @Test
    fun realMessagesCanBeUsedAsTheCutoff() {
        assertTrue(HistoryDeletionPolicy.canDeleteUntil(message(1L)))
        assertTrue(HistoryDeletionPolicy.canDeleteUntil(message(Long.MAX_VALUE)))
    }

    @Test
    fun optimisticRowsCannotBeUsedAsTheCutoff() {
        // The optimistic bubble carries a negative temporary id until the
        // server answers, and "delete up to -1" would delete nothing.
        assertFalse(HistoryDeletionPolicy.canDeleteUntil(message(-System.currentTimeMillis())))
        assertFalse(HistoryDeletionPolicy.canDeleteUntil(message(0L)))
    }

    @Test
    fun recalledRowsCannotBeUsedAsTheCutoff() {
        // Anti-recall keeps the row locally, but the server message is gone.
        assertFalse(HistoryDeletionPolicy.canDeleteUntil(message(42L, deleted = true)))
    }
}
