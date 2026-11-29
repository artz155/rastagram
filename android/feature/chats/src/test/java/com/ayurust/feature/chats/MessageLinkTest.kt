package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageLinkTest {

    private fun chat(id: Long, kind: ChatKind) = Chat(
        id = id,
        kind = kind,
        title = "test",
        lastMessagePreview = "",
        lastMessageTs = 0,
        unreadCount = 0,
        pinned = false,
        muted = false,
        archived = false,
        avatarColor = 0,
    )

    private fun message(id: Long, chatId: Long = 0) = Message(
        id = id,
        chatId = chatId,
        senderId = 1,
        sentAt = 0,
        text = "",
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = null,
    )

    private val supergroupId = -1_000_000_000_000L - 1_234_567_890L

    @Test
    fun privateSupergroupWithoutUsernameUsesInternalLink() {
        val link = MessageLink.forMessage(chat(supergroupId, ChatKind.GROUP), message(42))

        assertEquals("https://t.me/c/1234567890/42", link)
    }

    @Test
    fun channelWithoutUsernameUsesInternalLink() {
        val link = MessageLink.forMessage(chat(supergroupId, ChatKind.CHANNEL), message(7))

        assertEquals("https://t.me/c/1234567890/7", link)
    }

    @Test
    fun channelWithUsernameUsesPublicLink() {
        val link = MessageLink.forMessage(
            chat(supergroupId, ChatKind.CHANNEL),
            message(7),
            username = "ayurust",
        )

        assertEquals("https://t.me/ayurust/7", link)
    }

    @Test
    fun usernameWithAtPrefixIsNormalised() {
        val link = MessageLink.forMessage(
            chat(supergroupId, ChatKind.GROUP),
            message(5),
            username = "  @ayurust  ",
        )

        assertEquals("https://t.me/ayurust/5", link)
    }

    @Test
    fun privateChatWithUsernameUsesPublicLink() {
        val link = MessageLink.forMessage(
            chat(555, ChatKind.PRIVATE),
            message(3),
            username = "friend",
        )

        assertEquals("https://t.me/friend/3", link)
    }

    @Test
    fun privateChatWithoutUsernameHasNoLink() {
        val link = MessageLink.forMessage(chat(555, ChatKind.PRIVATE), message(3))

        assertNull(link)
    }

    @Test
    fun secretChatWithoutUsernameHasNoLink() {
        val link = MessageLink.forMessage(chat(556, ChatKind.SECRET), message(3))

        assertNull(link)
    }

    @Test
    fun savedMessagesHaveNoLink() {
        val link = MessageLink.forMessage(chat(555, ChatKind.SAVED_MESSAGES), message(3))

        assertNull(link)
    }

    @Test
    fun savedMessagesIgnoreUsername() {
        val link = MessageLink.forMessage(
            chat(555, ChatKind.SAVED_MESSAGES),
            message(3),
            username = "self",
        )

        assertNull(link)
    }

    @Test
    fun nonPositiveMessageIdHasNoLink() {
        assertNull(MessageLink.forMessage(chat(supergroupId, ChatKind.CHANNEL), message(0)))
        assertNull(MessageLink.forMessage(chat(supergroupId, ChatKind.CHANNEL), message(-5)))
    }

    @Test
    fun basicGroupHasNoAddressableLink() {
        val link = MessageLink.forMessage(chat(-123456, ChatKind.GROUP), message(9))

        assertNull(link)
    }

    @Test
    fun blankUsernameFallsBackToInternalLink() {
        val link = MessageLink.forMessage(
            chat(supergroupId, ChatKind.GROUP),
            message(9),
            username = "   @   ",
        )

        assertEquals("https://t.me/c/1234567890/9", link)
    }

    @Test
    fun idBasedOverloadInfersSupergroupFromDialogId() {
        val link = MessageLink.forMessage(chatId = supergroupId, messageId = 11)

        assertEquals("https://t.me/c/1234567890/11", link)
    }

    @Test
    fun idBasedOverloadRejectsPrivateDialogIds() {
        assertNull(MessageLink.forMessage(chatId = 555, messageId = 11))
    }
}
