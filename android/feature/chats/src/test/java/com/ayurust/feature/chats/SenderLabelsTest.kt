package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import com.ayurust.data.model.Message

/** Participant snapshot lookups for group message authors and their fallback. */
class SenderLabelsTest {

    @Test
    fun severalAuthorsKeepTheirOwnNames() {
        val names = mapOf(11L to "Ada", 22L to "Boris")

        assertEquals("Ada", incomingSenderLabel(names, 11L, "Unknown sender"))
        assertEquals("Boris", incomingSenderLabel(names, 22L, "Unknown sender"))
        assertNotEquals(
            incomingSenderLabel(names, 11L, "Unknown sender"),
            incomingSenderLabel(names, 22L, "Unknown sender"),
        )
    }

    @Test
    fun missingOrBlankNamesUseTheLocalizedFallback() {
        val names = mapOf(11L to "Ada", 33L to "   ")

        assertEquals("Unknown sender", incomingSenderLabel(names, 99L, "Unknown sender"))
        assertEquals("Unknown sender", incomingSenderLabel(names, 33L, "Unknown sender"))
        assertEquals("Unknown sender", incomingSenderLabel(emptyMap(), 11L, "Unknown sender"))
        assertEquals(
            "Неизвестный отправитель",
            incomingSenderLabel(emptyMap(), 11L, "Неизвестный отправитель"),
        )
    }

    @Test
    fun storedNameFromTheMessageWinsOverTheFallbackOffline() {
        // No participant snapshot (offline or a failed request): the name sent
        // with the message is still shown.
        assertEquals("Соня", incomingSenderLabel(emptyMap(), 11L, "Unknown sender", "Соня"))
        // A live snapshot is fresher than the cached name, so it always wins.
        assertEquals(
            "Ada",
            incomingSenderLabel(mapOf(11L to "Ada"), 11L, "Unknown sender", "Old name"),
        )
        // Blank cached names never replace the localized fallback.
        assertEquals(
            "Unknown sender",
            incomingSenderLabel(emptyMap(), 11L, "Unknown sender", "  "),
        )
    }

    @Test
    fun postsOnBehalfOfTheGroupShowAsAnonymousAdmin() {
        val group = Message(
            id = 1,
            chatId = -100123,
            senderId = -100123,
            sentAt = 1,
            text = "hi",
            outgoing = false,
            status = com.ayurust.data.model.MessageStatus.SENT,
            replyTo = null,
            media = null,
            anonymousAdmin = true,
        )
        assertEquals(
            "Анонимный админ",
            incomingAuthorLabel(emptyMap(), group, "Неизвестный", "Анонимный админ"),
        )
        // Cached rows written before the flag existed still carry the chat peer.
        assertEquals(
            "Анонимный админ",
            incomingAuthorLabel(emptyMap(), group.copy(anonymousAdmin = false), "?", "Анонимный админ"),
        )
        val member = group.copy(senderId = 7L, anonymousAdmin = false)
        assertEquals(
            "Ada",
            incomingAuthorLabel(mapOf(7L to "Ada"), member, "?", "Анонимный админ"),
        )
    }
}
