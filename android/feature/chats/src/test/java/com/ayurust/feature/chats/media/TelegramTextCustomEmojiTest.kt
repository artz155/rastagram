package com.ayurust.feature.chats.media

import com.ayurust.data.model.EntityKind
import com.ayurust.data.model.TextEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mirrors the internal tag Compose uses for inline text content. */
private const val INLINE_TAG = "androidx.compose.foundation.text.inlineContent"

class TelegramTextCustomEmojiTest {

    private val emoji = TextEntity(
        kind = EntityKind.CUSTOM_EMOJI,
        offset = 3,
        length = 2,
        documentId = 42L,
    )

    @Test
    fun cachedEmojiBecomesAnInlinePlaceholder() {
        val result = TelegramText.parseEntities(
            text = "Hi \uD83D\uDE00!",
            entities = listOf(emoji),
            emojiPaths = mapOf(42L to "/cache/42.webp"),
        )
        assertEquals("Hi \uD83D\uDE00!", result.text)
        val placeholders = result.getStringAnnotations(INLINE_TAG, 0, result.length)
        assertEquals(1, placeholders.size)
        assertEquals("ce:42:3", placeholders.first().item)
        assertEquals(3, placeholders.first().start)
        assertEquals(5, placeholders.first().end)
    }

    @Test
    fun missingFileKeepsThePlainEmoji() {
        val result = TelegramText.parseEntities(
            text = "Hi \uD83D\uDE00!",
            entities = listOf(emoji),
            emojiPaths = emptyMap(),
        )
        assertEquals("Hi \uD83D\uDE00!", result.text)
        assertTrue(result.getStringAnnotations(INLINE_TAG, 0, result.length).isEmpty())
    }

    @Test
    fun surroundingTextIsPreservedWithSeveralEmoji() {
        val text = "a\uD83D\uDE00b\uD83D\uDE01c"
        val result = TelegramText.parseEntities(
            text = text,
            entities = listOf(
                emoji.copy(offset = 1, documentId = 1L),
                emoji.copy(offset = 4, documentId = 2L),
            ),
            emojiPaths = mapOf(1L to "/1.webp", 2L to "/2.webp"),
        )
        assertEquals(text, result.text)
        val ids = result.getStringAnnotations(INLINE_TAG, 0, result.length).map { it.item }
        assertEquals(listOf("ce:1:1", "ce:2:4"), ids)
    }

    @Test
    fun otherFormattingKeepsWorkingNextToAnEmoji() {
        val text = "Hi \uD83D\uDE00!"
        val result = TelegramText.parseEntities(
            text = text,
            entities = listOf(
                emoji,
                TextEntity(kind = EntityKind.BOLD, offset = 0, length = 2),
            ),
            emojiPaths = mapOf(42L to "/42.webp"),
        )
        val bold = result.spanStyles.filter { it.start == 0 && it.end == 2 }
        assertEquals(1, bold.size)
        assertEquals(1, result.getStringAnnotations(INLINE_TAG, 0, result.length).size)
    }
}
