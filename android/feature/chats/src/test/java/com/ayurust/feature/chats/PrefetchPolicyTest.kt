package com.ayurust.feature.chats

import com.ayurust.data.model.Sticker
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coverage for the pure parts of the chat-open and sticker-prefetch work:
 * which requests start immediately, how the rest is spaced, when typing is
 * polled, and how preview batches are ordered and limited.
 */
class PrefetchPolicyTest {

    private fun sticker(id: Long, animated: Boolean = false) = Sticker(
        id = id,
        emoji = "🙂",
        mimeType = "image/webp",
        animated = animated,
    )

    @Test
    fun `history and posting permission are the only immediate loads`() {
        assertEquals(
            listOf(ChatStartupLoad.HISTORY, ChatStartupLoad.CAN_POST),
            ChatStartupPolicy.immediate,
        )
        assertEquals(
            listOf(
                ChatStartupLoad.PARTICIPANTS,
                ChatStartupLoad.BOT_COMMANDS,
                ChatStartupLoad.PINNED_MESSAGE,
            ),
            ChatStartupPolicy.deferred,
        )
        assertTrue(
            ChatStartupPolicy.immediate
                .intersect(ChatStartupPolicy.deferred.toSet())
                .isEmpty(),
        )
        assertEquals(
            ChatStartupLoad.entries.toSet(),
            (ChatStartupPolicy.immediate + ChatStartupPolicy.deferred).toSet(),
        )
    }

    @Test
    fun `deferred loads start after the first page and are spaced`() {
        val delays = ChatStartupPolicy.deferred.indices.map(ChatStartupPolicy::secondaryDelay)

        assertEquals(delays.sorted(), delays)
        assertTrue(delays.first() >= ChatStartupPolicy.SECONDARY_INITIAL_DELAY_MS)
        delays.zipWithNext().forEach { (previous, next) ->
            assertTrue(
                "gap between deferred loads must not be a burst",
                next - previous >= ChatStartupPolicy.SECONDARY_GAP_MS,
            )
        }
    }

    @Test
    fun `typing is polled only while the chat is visible`() {
        assertFalse(ChatStartupPolicy.pollTyping(firstPageLoaded = false, appInForeground = true))
        assertFalse(ChatStartupPolicy.pollTyping(firstPageLoaded = true, appInForeground = false))
        assertFalse(ChatStartupPolicy.pollTyping(firstPageLoaded = false, appInForeground = false))
        assertTrue(ChatStartupPolicy.pollTyping(firstPageLoaded = true, appInForeground = true))
    }

    @Test
    fun `sticker plan skips cached static files and repeated ids`() {
        val plan = stickerPrefetchPlan(
            stickers = listOf(
                sticker(1),
                sticker(2, animated = true),
                sticker(3),
                sticker(1),
                sticker(4),
            ),
            cachedIds = setOf(3),
            visibleSlots = 10,
        )

        assertEquals(listOf(1L, 2L, 4L), plan.visible.map { it.id })
        assertTrue(plan.deferred.isEmpty())
    }

    @Test
    fun `a WebP thumb does not hide a missing animated full file`() {
        val plan = stickerPrefetchPlan(
            stickers = listOf(sticker(2, animated = true)),
            cachedIds = setOf(2),
            fullMediaIds = emptySet(),
        )

        assertEquals(listOf(2L), plan.visible.map { it.id })
    }

    @Test
    fun `a cached animated full file is skipped`() {
        val plan = stickerPrefetchPlan(
            stickers = listOf(sticker(2, animated = true)),
            cachedIds = setOf(2),
            fullMediaIds = setOf(2),
        )

        assertTrue(plan.isEmpty)
    }

    @Test
    fun `sticker plan fills the first screen before the rest`() {
        val plan = stickerPrefetchPlan(
            stickers = (1L..30L).map { sticker(it) },
            cachedIds = emptySet(),
            visibleSlots = 25,
        )

        assertEquals((1L..25L).toList(), plan.visible.map { it.id })
        assertEquals((26L..30L).toList(), plan.deferred.map { it.id })
    }

    @Test
    fun `a fully cached list needs no prefetch`() {
        val stickers = (1L..5L).map { sticker(it) }
        val plan = stickerPrefetchPlan(stickers, cachedIds = stickers.map { it.id }.toSet())

        assertTrue(plan.isEmpty)
    }

    @Test
    fun `prefetch never runs more than the limit at once`() = runTest {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val results = Collections.synchronizedList(mutableListOf<Long>())

        prefetchWithLimit(
            items = (1L..12L).toList(),
            maxParallel = 4,
            worker = { id ->
                peak.accumulateAndGet(active.incrementAndGet()) { left, right ->
                    maxOf(left, right)
                }
                delay(10)
                active.decrementAndGet()
                id * 2
            },
            onResult = { _, value -> results += value },
        )

        assertEquals(4, peak.get())
        assertEquals(12, results.size)
        assertEquals((1L..12L).map { it * 2 }.toSet(), results.toSet())
    }

    @Test
    fun `a failing item does not cancel the batch`() = runTest {
        val results = mutableListOf<Long>()

        prefetchWithLimit(
            items = (1L..4L).toList(),
            maxParallel = 2,
            worker = { id -> if (id == 2L) error("boom") else id },
            onResult = { _, value -> results += value },
        )

        assertEquals(setOf(1L, 3L, 4L), results.toSet())
    }

    @Test
    fun `cancelling the caller stops pending downloads`() = runTest {
        val completed = AtomicInteger()

        val job = launch {
            prefetchWithLimit(
                items = (1L..20L).toList(),
                maxParallel = 2,
                worker = { id -> delay(1_000); id },
                onResult = { _, _ -> completed.incrementAndGet() },
            )
        }
        advanceTimeBy(500)
        job.cancelAndJoin()

        assertEquals(0, completed.get())
    }
}
