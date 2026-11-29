package com.ayurust.feature.chats

import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ChatEditFailureTest {

    private val original = Message(
        id = 42,
        chatId = 1,
        senderId = 2,
        sentAt = 10,
        text = "original\ntext",
        outgoing = true,
        status = MessageStatus.SENT,
        replyTo = null,
        media = null,
    )

    @Test
    fun failedEditRestoresEditingModeAndOriginalText() {
        val failed = ChatUiState(
            editing = null,
            draft = "",
            sending = true,
        ).afterFailedEdit(original, IllegalStateException("network down"))

        assertSame(original, failed.editing)
        assertEquals("original\ntext", failed.draft)
        assertEquals(false, failed.sending)
        assertEquals("network down", failed.sendError)
    }

    @Test
    fun failedEditWithoutMessageStillReportsFailure() {
        val failed = ChatUiState(sending = true).afterFailedEdit(
            original,
            IllegalStateException(),
        )

        assertEquals("message was not edited", failed.sendError)
        assertSame(original, failed.editing)
    }
}
