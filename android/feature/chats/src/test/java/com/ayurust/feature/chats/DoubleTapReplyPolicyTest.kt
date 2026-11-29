package com.ayurust.feature.chats

import com.ayurust.data.model.EntityKind
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.model.ReplyButton
import com.ayurust.data.model.ReplyButtonKind
import com.ayurust.data.model.TextEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubleTapReplyPolicyTest {

    private fun message(
        id: Long = 10L,
        text: String = "plain text",
        deleted: Boolean = false,
        entities: List<TextEntity> = emptyList(),
        replyKeyboard: List<List<ReplyButton>>? = null,
    ) = Message(
        id = id,
        chatId = 1L,
        senderId = 2L,
        sentAt = 1L,
        text = text,
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = null,
        deleted = deleted,
        entities = entities,
        replyKeyboard = replyKeyboard,
    )

    @Test
    fun ordinaryAndFormatOnlyTextCanReply() {
        assertTrue(canDoubleTapReply(message()))
        assertTrue(
            canDoubleTapReply(
                message(
                    text = "bold and italic",
                    entities = listOf(
                        TextEntity(EntityKind.BOLD, 0, 4),
                        TextEntity(EntityKind.ITALIC, 9, 6),
                    ),
                ),
            ),
        )
    }

    @Test
    fun bareMarkdownAndMentionLinksAreBlocked() {
        assertFalse(canDoubleTapReply(message(text = "open https://example.com now")))
        assertFalse(canDoubleTapReply(message(text = "[docs](https://example.com)")))
        assertFalse(canDoubleTapReply(message(text = "hello @someone")))
    }

    @Test
    fun serverLinkEntitiesAreBlocked() {
        val text = "server link"
        assertFalse(
            canDoubleTapReply(
                message(
                    text = text,
                    entities = listOf(
                        TextEntity(EntityKind.TEXT_URL, 0, text.length, "https://example.com"),
                    ),
                ),
            ),
        )
    }

    @Test
    fun deletedNegativeAndOptimisticMessagesAreBlocked() {
        assertFalse(canDoubleTapReply(message(deleted = true)))
        assertFalse(canDoubleTapReply(message(id = 0L)))
        assertFalse(canDoubleTapReply(message(id = -5L)))
    }

    @Test
    fun botReplyKeyboardIsBlocked() {
        assertFalse(
            canDoubleTapReply(
                message(
                    replyKeyboard = listOf(
                        listOf(ReplyButton("Continue", ReplyButtonKind.TEXT)),
                    ),
                ),
            ),
        )
    }
}
