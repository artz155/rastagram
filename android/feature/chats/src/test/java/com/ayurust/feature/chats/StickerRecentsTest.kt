package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Persistence and ordering rules for the recently sent sticker row. */
class StickerRecentsTest {

    private fun sticker(
        id: Long,
        emoji: String = "😀",
        path: String = "/cache/stickers/$id.webp",
        usedAt: Long = id,
    ) = RecentSticker(id = id, emoji = emoji, filePath = path, usedAt = usedAt)

    @Test
    fun parseHandlesNullAndBlankInput() {
        assertEquals(emptyList<RecentSticker>(), StickerRecents.parse(null))
        assertEquals(emptyList<RecentSticker>(), StickerRecents.parse(""))
        assertEquals(emptyList<RecentSticker>(), StickerRecents.parse("  \n\r\n "))
    }

    @Test
    fun parseSkipsUnusableLines() {
        val raw = listOf(
            "not-a-sticker",
            "5", // one field only
            "0\t1\t😀\t/p", // non-positive id
            "-4\t1\t😀\t/p",
            "abc\t1\t😀\t/p",
            "7\t1\t😀\t/p",
        ).joinToString("\n")

        assertEquals(listOf(sticker(7, emoji = "😀", path = "/p", usedAt = 1)), StickerRecents.parse(raw))
    }

    @Test
    fun parseDefaultsMissingFields() {
        assertEquals(
            listOf(RecentSticker(id = 3, emoji = "", filePath = "", usedAt = 1)),
            StickerRecents.parse("3\t1"),
        )
        assertEquals(
            listOf(RecentSticker(id = 3, emoji = "🔥", filePath = "", usedAt = 0)),
            StickerRecents.parse("3\tbad\t🔥"),
        )
    }

    @Test
    fun parseDropsDuplicateIdsKeepingTheFirst() {
        val raw = "1\t10\tA\t/one\n1\t20\tB\t/two\n2\t5\tC\t/three"
        assertEquals(
            listOf(
                RecentSticker(1, "A", "/one", 10),
                RecentSticker(2, "C", "/three", 5),
            ),
            StickerRecents.parse(raw),
        )
    }

    @Test
    fun parseCapsTheListAtTheLimit() {
        val raw = (1..StickerRecents.MAX + 5).joinToString("\n") { "$it\t$it\t😀\t/p$it" }
        val parsed = StickerRecents.parse(raw)
        assertEquals(StickerRecents.MAX, parsed.size)
        assertEquals(1L, parsed.first().id)
        assertEquals(StickerRecents.MAX.toLong(), parsed.last().id)
    }

    @Test
    fun parseSurvivesEscapedSeparators() {
        val emoji = "a\tb\nc\\d"
        val path = "/tmp/x\\y\tz.webp"
        val encoded = StickerRecents.encode(listOf(RecentSticker(9, emoji, path, 42)))
        // The record itself stays on one line.
        assertEquals(1, encoded.lines().size)
        assertEquals(listOf(RecentSticker(9, emoji, path, 42)), StickerRecents.parse(encoded))
    }

    @Test
    fun encodeRoundTripsOrderAndFields() {
        val entries = listOf(
            sticker(2, emoji = "🔥", usedAt = 200),
            sticker(1, emoji = "", path = "", usedAt = 100),
        )
        assertEquals(entries, StickerRecents.parse(StickerRecents.encode(entries)))
    }

    @Test
    fun encodeSkipsInvalidIdsAndDuplicates() {
        val entries = listOf(
            sticker(0),
            sticker(1),
            sticker(1, emoji = "dup"),
            sticker(2, usedAt = 2),
        )
        val encoded = StickerRecents.encode(entries)
        assertEquals(listOf(1L, 2L), StickerRecents.parse(encoded).map { it.id })
        assertEquals(2, encoded.lines().size)
    }

    @Test
    fun addPutsTheNewestStickerFirst() {
        val current = listOf(sticker(1), sticker(2))
        val added = StickerRecents.add(current, sticker(3))
        assertEquals(listOf(3L, 1L, 2L), added.map { it.id })
    }

    @Test
    fun addMovesAnExistingStickerToTheFrontAndRefreshesIt() {
        val current = listOf(sticker(1, emoji = "old", usedAt = 10), sticker(2))
        val added = StickerRecents.add(current, sticker(1, emoji = "new", usedAt = 99))
        assertEquals(listOf(1L, 2L), added.map { it.id })
        assertEquals("new", added.first().emoji)
        assertEquals(99L, added.first().usedAt)
        assertEquals(2, added.size)
    }

    @Test
    fun addIgnoresNonPositiveIds() {
        val current = listOf(sticker(1))
        assertEquals(current, StickerRecents.add(current, sticker(0)))
        assertEquals(current, StickerRecents.add(current, sticker(-3)))
    }

    @Test
    fun addKeepsTheListBounded() {
        val current = (1..StickerRecents.MAX).map { sticker(it.toLong()) }
        val added = StickerRecents.add(current, sticker(999))
        assertEquals(StickerRecents.MAX, added.size)
        assertEquals(999L, added.first().id)
        assertEquals(1L, added[1].id)
        assertTrue(added.none { it.id == StickerRecents.MAX.toLong() })
    }

    @Test
    fun removeDropsOnlyTheMatchingSticker() {
        val current = listOf(sticker(1), sticker(2), sticker(3))
        assertEquals(listOf(1L, 3L), StickerRecents.remove(current, 2).map { it.id })
    }

    @Test
    fun removeUnknownIdLeavesTheListAlone() {
        val current = listOf(sticker(1), sticker(2))
        assertEquals(current, StickerRecents.remove(current, 77))
    }

    @Test
    fun pruneDropsEntriesWhosePreviewIsGone() {
        val current = listOf(sticker(1, path = "/gone/1.webp"), sticker(2, path = "/ok/2.webp"))
        val pruned = StickerRecents.prune(current) { it == "/ok/2.webp" }
        assertEquals(listOf(2L), pruned.map { it.id })
    }

    @Test
    fun pruneKeepsEmojiOnlyEntriesAndOrder() {
        val current = listOf(
            sticker(1, path = "/ok/1.webp"),
            sticker(2, path = ""),
            sticker(3, path = "/gone/3.webp"),
            sticker(4, path = "/ok/4.webp"),
        )
        val pruned = StickerRecents.prune(current) { it.startsWith("/ok/") }
        assertEquals(listOf(1L, 2L, 4L), pruned.map { it.id })
    }

    @Test
    fun pruneDoesNotConsultTheFileSystemForBlankPaths() {
        val checked = mutableListOf<String>()
        StickerRecents.prune(listOf(sticker(1, path = ""))) { path ->
            checked += path
            false
        }
        assertTrue(checked.isEmpty())
    }

    @Test
    fun corruptListsAreCleanedByAnyOperation() {
        val corrupt = listOf(sticker(0), sticker(1), sticker(1, emoji = "dup"))
        assertEquals(listOf(2L, 1L), StickerRecents.add(corrupt, sticker(2)).map { it.id })
        assertEquals(1, StickerRecents.remove(corrupt, 0).size)
        assertEquals(1, StickerRecents.prune(corrupt) { true }.size)
    }

    @Test
    fun recentEntryBecomesASendableSticker() {
        val sticker = RecentSticker(12, "🔥", "/cache/12.webp", 5).toSticker()
        assertEquals(12L, sticker.id)
        assertEquals("🔥", sticker.emoji)
        assertTrue(sticker.mimeType.isEmpty())
        assertTrue(!sticker.animated)
    }
}
