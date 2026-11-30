package com.ayurust.feature.chats

import com.ayurust.data.model.Sticker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerListCacheTest {

    @Test
    fun roundTripsStickerMetadata() {
        val stickers = listOf(
            Sticker(1, "🙂", "image/webp", false),
            Sticker(2, "🐈", "application/x-tgsticker", true),
        )

        assertEquals(stickers, StickerListCache.decode(StickerListCache.encode(stickers)))
    }

    @Test
    fun escapesTabsAndNewlinesInEmoji() {
        val sticker = Sticker(3, "a\tb\nc\\d", "image/webp", false)
        val decoded = StickerListCache.decode(StickerListCache.encode(listOf(sticker)))
        assertEquals(sticker, decoded.single())
    }

    @Test
    fun ignoresBrokenRowsAndDuplicateIds() {
        val raw = """
            1	🙂	image/webp	0
            not-a-sticker
            1	duplicate	image/webp	0
            2		image/webp	1
        """.trimIndent()

        val decoded = StickerListCache.decode(raw)

        assertEquals(listOf(1L, 2L), decoded.map { it.id })
        assertEquals(1, decoded.count { it.id == 1L })
        assertTrue(decoded[1].animated)
    }

    @Test
    fun emptyCacheDecodesToEmptyList() {
        assertTrue(StickerListCache.decode(null).isEmpty())
        assertTrue(StickerListCache.decode("").isEmpty())
    }
}
