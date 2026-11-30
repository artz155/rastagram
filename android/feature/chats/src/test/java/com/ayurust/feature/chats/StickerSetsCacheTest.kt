package com.ayurust.feature.chats

import com.ayurust.data.model.StickerSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerSetsCacheTest {

    @Test
    fun roundTripsInstalledSets() {
        val sets = listOf(
            StickerSet(1uL, 42L, "Cats", 12, true, false),
            StickerSet(9uL, -7L, "Dogs\tand\nfriends", 3, false, true),
        )
        assertEquals(sets, StickerSetsCache.decode(StickerSetsCache.encode(sets)))
    }

    @Test
    fun ignoresBrokenRowsAndDuplicates() {
        val raw = """
            1	42	Cats	2	1	0
            broken
            1	99	Duplicate	9	0	0
            2	-1	Dogs	0	0	1
        """.trimIndent()

        val sets = StickerSetsCache.decode(raw)

        assertEquals(listOf(1uL, 2uL), sets.map { it.id })
        assertEquals("Cats", sets[0].title)
        assertTrue(sets[1].archived)
    }

    @Test
    fun emptyCacheDecodesToEmptyList() {
        assertTrue(StickerSetsCache.decode(null).isEmpty())
        assertTrue(StickerSetsCache.decode("").isEmpty())
    }
}
