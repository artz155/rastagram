package com.ayurust.feature.chats

import com.ayurust.data.model.StickerItem
import com.ayurust.data.model.StickerSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerPreviewLogicTest {

    private fun item(
        id: Long,
        emoji: String = "🙂",
        width: Int = 512,
        height: Int = 512,
    ) = StickerItem(
        id = id,
        accessHash = id * 10,
        emoji = emoji,
        mimeType = "image/webp",
        width = width,
        height = height,
    )

    private fun set(
        id: ULong,
        title: String = "Cats",
        count: Int = 1,
    ) = StickerSet(
        id = id,
        accessHash = 42,
        title = title,
        count = count,
        hasThumb = false,
        archived = false,
    )

    @Test
    fun gridIsChunkedIntoRowsOfFour() {
        val rows = StickerPreviewLogic.rows((1L..5L).map { item(it) })
        assertEquals(2, rows.size)
        assertEquals(listOf(1L, 2L, 3L, 4L), rows[0].map { it.id })
        assertEquals(listOf(5L), rows[1].map { it.id })
    }

    @Test
    fun exactMultipleKeepsFullRows() {
        val rows = StickerPreviewLogic.rows((1L..8L).map { item(it) })
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.size == StickerPreviewLogic.COLUMNS })
    }

    @Test
    fun emptySetHasNoRows() {
        assertTrue(StickerPreviewLogic.rows(emptyList()).isEmpty())
    }

    @Test
    fun nonPositiveColumnsYieldNoRows() {
        val items = (1L..5L).map { item(it) }
        assertTrue(StickerPreviewLogic.rows(items, columns = 0).isEmpty())
        assertTrue(StickerPreviewLogic.rows(items, columns = -4).isEmpty())
    }

    @Test
    fun customColumnCountIsHonoured() {
        val rows = StickerPreviewLogic.rows((1L..5L).map { item(it) }, columns = 3)
        assertEquals(listOf(3, 2), rows.map { it.size })
    }

    @Test
    fun captionTrimsTheEmojiBinding() {
        assertEquals("🎉", StickerPreviewLogic.caption(item(1, emoji = "  🎉  ")))
    }

    @Test
    fun captionFallsBackWithoutAlt() {
        assertEquals(StickerPreviewLogic.FALLBACK_EMOJI, StickerPreviewLogic.caption(item(1, emoji = "")))
        assertEquals(StickerPreviewLogic.FALLBACK_EMOJI, StickerPreviewLogic.caption(item(1, emoji = "   ")))
    }

    @Test
    fun aspectRatioFollowsTheStickerSize() {
        assertEquals(2f, StickerPreviewLogic.aspectRatio(item(1, width = 640, height = 320)), 0.001f)
    }

    @Test
    fun aspectRatioFallsBackToSquare() {
        assertEquals(1f, StickerPreviewLogic.aspectRatio(item(1, width = 0, height = 0)), 0.001f)
        assertEquals(1f, StickerPreviewLogic.aspectRatio(item(1, width = 100, height = 0)), 0.001f)
    }

    @Test
    fun installedIsDecidedById() {
        val target = set(7uL, title = "Old title")
        val installed = listOf(set(7uL, title = "New title").copy(accessHash = 999))
        assertTrue(StickerPreviewLogic.isInstalled(target, installed))
        assertFalse(StickerPreviewLogic.isInstalled(set(8uL), installed))
        assertFalse(StickerPreviewLogic.isInstalled(target, emptyList()))
    }

    @Test
    fun installedStateDisablesTheButton() {
        val state = StickerPreviewLogic.installState(installed = true, installing = false, loaded = true)
        assertEquals(StickerInstallState.INSTALLED, state)
        assertFalse(StickerPreviewLogic.canInstall(state))
    }

    @Test
    fun inFlightInstallShowsProgress() {
        val state = StickerPreviewLogic.installState(installed = false, installing = true, loaded = true)
        assertEquals(StickerInstallState.INSTALLING, state)
        assertFalse(StickerPreviewLogic.canInstall(state))
    }

    @Test
    fun unloadedPreviewIsNotInstallable() {
        val state = StickerPreviewLogic.installState(installed = false, installing = false, loaded = false)
        assertEquals(StickerInstallState.UNAVAILABLE, state)
        assertFalse(StickerPreviewLogic.canInstall(state))
    }

    @Test
    fun loadedSetIsReadyToInstall() {
        val state = StickerPreviewLogic.installState(installed = false, installing = false, loaded = true)
        assertEquals(StickerInstallState.READY, state)
        assertTrue(StickerPreviewLogic.canInstall(state))
    }

    @Test
    fun installedWinsOverInFlightInstall() {
        assertEquals(
            StickerInstallState.INSTALLED,
            StickerPreviewLogic.installState(installed = true, installing = true, loaded = true),
        )
    }
}
