package com.ayurust.feature.chats.media

import com.ayurust.data.model.InlineButton
import com.ayurust.data.model.InlineButtonKind
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.model.Poll
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM checks for the final text-bubble corner table and its message insulation. */
class TextBubbleCornersTest {

    @Test
    fun defaultOutgoingKeepsThePreviousFreeBottom() {
        val corners = textBubbleCorners(
            lessRoundedTextBubbles = false,
            outgoing = true,
            joinsPrevious = false,
            joinsNext = false,
        )

        assertDp(18f, corners.topStart)
        assertDp(18f, corners.topEnd)
        assertDp(18f, corners.bottomStart)
        assertDp(5f, corners.bottomEnd)
    }

    @Test
    fun defaultIncomingMirrorsThePreviousShape() {
        val corners = textBubbleCorners(
            lessRoundedTextBubbles = false,
            outgoing = false,
            joinsPrevious = false,
            joinsNext = false,
        )

        assertDp(18f, corners.topStart)
        assertDp(18f, corners.topEnd)
        assertDp(5f, corners.bottomStart)
        assertDp(18f, corners.bottomEnd)
    }

    @Test
    fun defaultJoinedBottomStaysEightForBothOrientations() {
        val outgoing = textBubbleCorners(
            lessRoundedTextBubbles = false,
            outgoing = true,
            joinsPrevious = false,
            joinsNext = true,
        )
        assertDp(8f, outgoing.bottomEnd)
        assertDp(18f, outgoing.bottomStart)

        val incoming = textBubbleCorners(
            lessRoundedTextBubbles = false,
            outgoing = false,
            joinsPrevious = true,
            joinsNext = true,
        )
        assertDp(8f, incoming.topStart)
        assertDp(8f, incoming.bottomStart)
        assertDp(18f, incoming.topEnd)
        assertDp(18f, incoming.bottomEnd)
    }

    @Test
    fun reducedCornersUseFinalRadiiInBothOrientations() {
        val outgoing = textBubbleCorners(
            lessRoundedTextBubbles = true,
            outgoing = true,
            joinsPrevious = true,
            joinsNext = true,
        )
        assertDp(10f, outgoing.topStart)
        assertDp(6f, outgoing.topEnd)
        assertDp(10f, outgoing.bottomStart)
        assertDp(6f, outgoing.bottomEnd)

        val incoming = textBubbleCorners(
            lessRoundedTextBubbles = true,
            outgoing = false,
            joinsPrevious = false,
            joinsNext = false,
        )
        assertDp(10f, incoming.topStart)
        assertDp(10f, incoming.topEnd)
        assertDp(3f, incoming.bottomStart)
        assertDp(10f, incoming.bottomEnd)
    }

    @Test
    fun plainTextIsTheOnlyEligibleBubble() {
        assertTrue(isPlainTextBubble(message(text = "Hello")))
        assertFalse(isPlainTextBubble(message(text = "  ")))
        assertFalse(isPlainTextBubble(message(text = "Deleted", deleted = true)))
        assertFalse(
            isPlainTextBubble(
                message(
                    text = "Photo",
                    media = MediaRef("1", MediaKind.PHOTO, 10, "image/jpeg"),
                ),
            ),
        )
        assertFalse(
            isPlainTextBubble(
                message(
                    text = "Poll",
                    poll = Poll(
                        id = 1,
                        question = "Question?",
                        options = emptyList(),
                        totalVoters = 0,
                    ),
                ),
            ),
        )
        assertFalse(isPlainTextBubble(message(text = "Album", groupedId = 7L)))
        assertFalse(
            isPlainTextBubble(
                message(
                    text = "Bot",
                    markup = listOf(
                        listOf(InlineButton("OK", InlineButtonKind.Copy("ok"))),
                    ),
                ),
            ),
        )
    }

    private fun assertDp(expected: Float, actual: androidx.compose.ui.unit.Dp) {
        assertEquals(expected, actual.value, 0f)
    }

    private fun message(
        text: String,
        media: MediaRef? = null,
        poll: Poll? = null,
        groupedId: Long? = null,
        markup: List<List<InlineButton>> = emptyList(),
        deleted: Boolean = false,
    ) = Message(
        id = 1L,
        chatId = 1L,
        senderId = 1L,
        sentAt = 1L,
        text = text,
        outgoing = true,
        status = MessageStatus.SENT,
        replyTo = null,
        media = media,
        deleted = deleted,
        poll = poll,
        groupedId = groupedId,
        markup = markup,
    )
}
