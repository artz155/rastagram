package com.ayurust.feature.chats.media

import com.ayurust.data.model.EntityKind
import com.ayurust.data.model.TextEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomEmojiTextTest {

    private fun emoji(
        offset: Int,
        length: Int = 2,
        documentId: Long? = 10L,
    ) = TextEntity(
        kind = EntityKind.CUSTOM_EMOJI,
        offset = offset,
        length = length,
        documentId = documentId,
    )

    private fun text(kind: EntityKind, offset: Int, length: Int = 2) =
        TextEntity(kind = kind, offset = offset, length = length)

    @Test
    fun mapsCustomEmojiWithCachedPath() {
        val placements = CustomEmojiText.placements(
            textLength = 10,
            entities = listOf(emoji(offset = 2)),
            paths = mapOf(10L to "/cache/10.webp"),
        )
        assertEquals(
            listOf(CustomEmojiPlacement(2, 4, 10L, "/cache/10.webp")),
            placements,
        )
    }

    @Test
    fun keepsTheOrderOfSeveralEmoji() {
        val placements = CustomEmojiText.placements(
            textLength = 20,
            entities = listOf(emoji(8, documentId = 2L), emoji(2, documentId = 1L)),
            paths = mapOf(1L to "/1.webp", 2L to "/2.webp"),
        )
        assertEquals(listOf(2, 8), placements.map { it.start })
        assertEquals(listOf(1L, 2L), placements.map { it.documentId })
    }

    @Test
    fun skipsEmojiWithoutDocumentId() {
        assertTrue(
            CustomEmojiText.placements(
                textLength = 10,
                entities = listOf(emoji(2, documentId = null)),
                paths = mapOf(10L to "/10.webp"),
            ).isEmpty(),
        )
    }

    @Test
    fun skipsEmojiWithoutCachedFile() {
        assertTrue(
            CustomEmojiText.placements(
                textLength = 10,
                entities = listOf(emoji(2)),
                paths = emptyMap(),
            ).isEmpty(),
        )
    }

    @Test
    fun skipsBlankPaths() {
        assertTrue(
            CustomEmojiText.placements(
                textLength = 10,
                entities = listOf(emoji(2)),
                paths = mapOf(10L to "   "),
            ).isEmpty(),
        )
    }

    @Test
    fun ignoresOtherEntityKinds() {
        assertTrue(
            CustomEmojiText.placements(
                textLength = 10,
                entities = listOf(text(EntityKind.BOLD, 0, 4), text(EntityKind.TEXT_URL, 0, 4)),
                paths = mapOf(10L to "/10.webp"),
            ).isEmpty(),
        )
    }

    @Test
    fun clampsRangesToTheText() {
        val placements = CustomEmojiText.placements(
            textLength = 5,
            entities = listOf(emoji(offset = 4, length = 10)),
            paths = mapOf(10L to "/10.webp"),
        )
        assertEquals(listOf(CustomEmojiPlacement(4, 5, 10L, "/10.webp")), placements)
    }

    @Test
    fun dropsRangesThatStartPastTheEnd() {
        val placements = CustomEmojiText.placements(
            textLength = 5,
            entities = listOf(emoji(offset = 9, length = 2)),
            paths = mapOf(10L to "/10.webp"),
        )
        assertTrue(placements.isEmpty())
    }

    @Test
    fun dropsZeroLengthRanges() {
        assertTrue(
            CustomEmojiText.placements(
                textLength = 5,
                entities = listOf(emoji(offset = 2, length = 0)),
                paths = mapOf(10L to "/10.webp"),
            ).isEmpty(),
        )
    }

    @Test
    fun overlappingRangesKeepTheFirstOne() {
        val placements = CustomEmojiText.placements(
            textLength = 10,
            entities = listOf(emoji(2, length = 4, documentId = 1L), emoji(4, 2, 2L)),
            paths = mapOf(1L to "/1.webp", 2L to "/2.webp"),
        )
        assertEquals(listOf(1L), placements.map { it.documentId })
    }

    @Test
    fun adjacentRangesAreBothKept() {
        val placements = CustomEmojiText.placements(
            textLength = 10,
            entities = listOf(emoji(2), emoji(4)),
            paths = mapOf(10L to "/10.webp"),
        )
        assertEquals(2, placements.size)
    }

    @Test
    fun placeholderIdsAreUniqueForRepeatedEmoji() {
        val placements = CustomEmojiText.placements(
            textLength = 10,
            entities = listOf(emoji(2), emoji(6)),
            paths = mapOf(10L to "/10.webp"),
        )
        assertEquals(2, placements.map { it.placeholderId }.toSet().size)
    }

    @Test
    fun emptyEntitiesOrTextReturnNothing() {
        assertTrue(CustomEmojiText.placements(0, listOf(emoji(0)), mapOf(10L to "x")).isEmpty())
        assertTrue(CustomEmojiText.placements(5, emptyList(), mapOf(10L to "x")).isEmpty())
    }
}
