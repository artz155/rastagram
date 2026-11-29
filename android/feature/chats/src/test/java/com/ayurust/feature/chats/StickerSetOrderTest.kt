package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeoutException

class StickerSetOrderTest {

    private val sets = listOf("a", "b", "c", "d")

    @Test
    fun moveDownSwapsWithTheNextItem() {
        assertEquals(listOf("a", "c", "b", "d"), StickerSetOrder.move(sets, 1, 1))
    }

    @Test
    fun moveUpSwapsWithThePreviousItem() {
        assertEquals(listOf("a", "c", "b", "d"), StickerSetOrder.move(sets, 2, -1))
    }

    @Test
    fun movingTheFirstItemUpIsANoOp() {
        assertSame(sets, StickerSetOrder.move(sets, 0, -1))
    }

    @Test
    fun movingTheLastItemDownIsANoOp() {
        assertSame(sets, StickerSetOrder.move(sets, sets.lastIndex, 1))
    }

    @Test
    fun aDeltaOutsideTheListIsANoOp() {
        assertSame(sets, StickerSetOrder.move(sets, 0, 5))
        assertSame(sets, StickerSetOrder.move(sets, sets.lastIndex, -9))
    }

    @Test
    fun zeroDeltaKeepsTheSameList() {
        assertSame(sets, StickerSetOrder.move(sets, 2, 0))
    }

    @Test
    fun anIndexOutsideTheListIsANoOp() {
        assertSame(sets, StickerSetOrder.move(sets, -1, 1))
        assertSame(sets, StickerSetOrder.move(sets, sets.size, -1))
        assertSame(emptyList<String>(), StickerSetOrder.move(emptyList<String>(), 0, 1))
    }

    @Test
    fun movingKeepsEveryElementExactlyOnce() {
        val reordered = StickerSetOrder.move(sets, 0, 1)
        assertEquals(sets.size, reordered.size)
        assertEquals(sets.toSet(), reordered.toSet())
        assertEquals(listOf("b", "a", "c", "d"), reordered)
    }

    @Test
    fun theSourceListIsNotMutated() {
        StickerSetOrder.move(sets, 1, 1)
        assertEquals(listOf("a", "b", "c", "d"), sets)
    }

    @Test
    fun multiStepMoveWithinBoundsWorks() {
        assertEquals(listOf("b", "c", "a", "d"), StickerSetOrder.move(sets, 0, 2))
    }

    @Test
    fun missingSupportMapsToUnsupported() {
        assertEquals(
            StickerSetsFailure.UNSUPPORTED,
            StickerSetErrors.classify(UnsupportedOperationException("sticker sets are not available")),
        )
        assertEquals(
            StickerSetsFailure.UNSUPPORTED,
            StickerSetErrors.classify(RuntimeException("method not implemented")),
        )
        assertEquals(
            StickerSetsFailure.UNSUPPORTED,
            StickerSetErrors.classify(
                RuntimeException("wrapper", UnsupportedOperationException("no sticker sets")),
            ),
        )
    }

    @Test
    fun transportFailuresMapToNetwork() {
        assertEquals(
            StickerSetsFailure.NETWORK,
            StickerSetErrors.classify(IOException("connection reset")),
        )
        assertEquals(
            StickerSetsFailure.NETWORK,
            StickerSetErrors.classify(TimeoutException("timed out")),
        )
        assertEquals(
            StickerSetsFailure.NETWORK,
            StickerSetErrors.classify(RuntimeException("Request timeout for messages.getAllStickers")),
        )
        assertEquals(
            StickerSetsFailure.NETWORK,
            StickerSetErrors.classify(RuntimeException("Network is unreachable")),
        )
    }

    @Test
    fun everythingElseMapsToUnknown() {
        assertEquals(StickerSetsFailure.UNKNOWN, StickerSetErrors.classify(null))
        assertEquals(
            StickerSetsFailure.UNKNOWN,
            StickerSetErrors.classify(IllegalStateException("Rust core is not available")),
        )
        assertEquals(
            StickerSetsFailure.UNKNOWN,
            StickerSetErrors.classify(RuntimeException("unexpected response")),
        )
    }
}
