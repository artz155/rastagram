package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Test

/** Persistence rules for the recently used emoji row. */
class EmojiRecentsTest {

    @Test
    fun parseDropsBlanksAndDuplicates() {
        assertEquals(emptyList<String>(), EmojiRecents.parse(null))
        assertEquals(emptyList<String>(), EmojiRecents.parse(""))
        assertEquals(listOf("😀", "🔥"), EmojiRecents.parse("😀\n\n🔥\n😀\n"))
    }

    @Test
    fun newestEmojiGoesFirstAndOldestFallsOff() {
        val current = listOf("😀", "🔥")
        assertEquals(listOf("❤️", "😀", "🔥"), EmojiRecents.add(current, "❤️"))
        assertEquals(listOf("😀", "🔥"), EmojiRecents.add(current, "😀"))
        // Re-picking an existing emoji moves it to the front without duplicating.
        assertEquals(listOf("🔥", "😀"), EmojiRecents.add(current, "🔥"))
        assertEquals(current, EmojiRecents.add(current, "  "))
    }

    @Test
    fun listIsBoundedAndRoundTrips() {
        val many = (1..EmojiRecents.MAX + 5).map { "e$it" }
        val capped = EmojiRecents.add(many, "new")
        assertEquals(EmojiRecents.MAX, capped.size)
        assertEquals("new", capped.first())
        assertEquals(capped, EmojiRecents.parse(EmojiRecents.encode(capped)))
    }
}
