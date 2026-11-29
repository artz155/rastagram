package com.ayurust.feature.chats.stories

import com.ayurust.data.model.Story
import com.ayurust.data.model.StoryPeer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Targeted tests for the story read-receipt state machine. The "repository" is
 * the injected [ControlledReads.send] lambda, so every response (true, false,
 * failure, or answers arriving out of order) is deterministic.
 */
class StoryReadTrackerTest {

    private val viewA = StoryReadView(peerId = 1L, storyId = 10L, maxReadId = 10L)
    private val viewB = StoryReadView(peerId = 2L, storyId = 20L, maxReadId = 20L)

    /** A repository stand-in whose answers are completed by the test. */
    private class ControlledReads {
        val pending = mutableListOf<CompletableDeferred<Result<Boolean>>>()

        val send: suspend (StoryReadView) -> Result<Boolean> = {
            val deferred = CompletableDeferred<Result<Boolean>>()
            pending += deferred
            deferred.await()
        }
    }

    @Test
    fun `a sent receipt is reported as sent`() = runTest {
        val tracker = StoryReadTracker { Result.success(true) }
        tracker.enter(viewA)
        assertEquals(StoryReadStatus.SENT, tracker.mark(viewA))
        assertEquals(StoryReadStatus.SENT, tracker.status)
        assertFalse(tracker.ghostWouldBeClaimed())
    }

    @Test
    fun `false is a policy suppression, not a transport error`() = runTest {
        val tracker = StoryReadTracker { Result.success(false) }
        tracker.enter(viewA)
        assertEquals(StoryReadStatus.SUPPRESSED, tracker.mark(viewA))
        assertNull(tracker.failure)
        assertTrue(tracker.ghostWouldBeClaimed())
    }

    @Test
    fun `an exception is a failure and never claims Ghost Mode`() = runTest {
        val tracker = StoryReadTracker {
            Result.failure(IllegalStateException("Telegram is not configured"))
        }
        tracker.enter(viewA)
        assertEquals(StoryReadStatus.FAILED, tracker.mark(viewA))
        assertEquals("Telegram is not configured", tracker.failure)
        assertFalse(tracker.ghostWouldBeClaimed())
        // The viewer can continue: the tracker is re-armed for the next story.
        tracker.enter(viewB)
        assertEquals(StoryReadStatus.IDLE, tracker.status)
        assertNull(tracker.failure)
    }

    @Test
    fun `answers arriving in reverse order after a switch keep the current status`() = runTest {
        val reads = ControlledReads()
        val tracker = StoryReadTracker(reads.send)
        tracker.enter(viewA)
        val first = launch { tracker.mark(viewA) }
        runCurrent()

        // The user swipes to another author before the first answer arrives.
        tracker.enter(viewB)
        val second = launch { tracker.mark(viewB) }
        runCurrent()
        assertEquals(2, reads.pending.size)

        // The answer for the story on screen arrives first...
        reads.pending[1].complete(Result.success(true))
        runCurrent()
        assertEquals(StoryReadStatus.SENT, tracker.status)

        // ...then the stale answer for the previous author.
        reads.pending[0].complete(Result.success(false))
        first.join()
        second.join()
        assertEquals(StoryReadStatus.SENT, tracker.status)
        assertFalse(tracker.ghostWouldBeClaimed())
    }

    @Test
    fun `a late answer after closing does not change the next viewing`() = runTest {
        val reads = ControlledReads()
        val tracker = StoryReadTracker(reads.send)
        tracker.enter(viewA)
        val first = launch { tracker.mark(viewA) }
        runCurrent()

        tracker.leave()
        assertEquals(StoryReadStatus.IDLE, tracker.status)

        // The abandoned answer lands while nothing is open.
        reads.pending[0].complete(Result.failure(IllegalStateException("timeout")))
        first.join()
        assertEquals(StoryReadStatus.IDLE, tracker.status)
        assertNull(tracker.failure)

        // The next viewing starts clean and keeps its own answer.
        tracker.enter(viewB)
        val second = launch { tracker.mark(viewB) }
        runCurrent()
        reads.pending[1].complete(Result.success(true))
        second.join()
        assertEquals(StoryReadStatus.SENT, tracker.status)
    }

    @Test
    fun `reopening the same story invalidates the previous request`() = runTest {
        val reads = ControlledReads()
        val tracker = StoryReadTracker(reads.send)
        tracker.enter(viewA)
        val first = launch { tracker.mark(viewA) }
        runCurrent()

        tracker.leave()
        tracker.enter(viewA)
        reads.pending[0].complete(Result.success(false))
        first.join()

        assertEquals(StoryReadStatus.IDLE, tracker.status)
        assertFalse(tracker.ghostWouldBeClaimed())
    }

    @Test
    fun `refresh merge never lowers maxReadId and keeps local views marked`() {
        val local = listOf(
            peer(
                peerId = 1L,
                maxReadId = 30L,
                stories = listOf(story(30L, viewed = true), story(40L, viewed = false)),
            ),
        )
        val remote = listOf(
            peer(
                peerId = 1L,
                maxReadId = 10L,
                stories = listOf(
                    story(10L, viewed = false),
                    story(20L, viewed = false),
                    story(30L, viewed = false),
                    story(40L, viewed = false),
                ),
            ),
            peer(peerId = 2L, maxReadId = 0L, stories = listOf(story(1L, viewed = false))),
        )

        val merged = mergeStoryPeers(local, remote)
        val first = merged.first { it.peerId == 1L }
        assertEquals(30L, first.maxReadId)
        assertEquals(listOf(true, true, true, false), first.stories.map { it.viewed })
    }

    @Test
    fun `refresh merge keeps remote stories that local state has not seen`() {
        val local = listOf(peer(1L, maxReadId = 0L, stories = emptyList()))
        val remote = listOf(
            peer(1L, maxReadId = 0L, stories = listOf(story(5L, viewed = true))),
        )

        val merged = mergeStoryPeers(local, remote).single()
        assertEquals(1, merged.stories.size)
        assertTrue(merged.stories.single().viewed)
    }

    @Test
    fun `refresh keeps the read status while the same story stays on screen`() {
        val state = StoriesUiState(
            peers = listOf(
                peer(1L, 10L, listOf(story(10L, viewed = true), story(20L, viewed = false))),
            ),
            activePeerId = 1L,
            index = 1,
            readStatus = StoryReadStatus.SENT,
        )
        val remote = listOf(
            peer(1L, 10L, listOf(story(10L, viewed = true), story(20L, viewed = true))),
        )

        val refresh = applyStoryRefresh(state, remote)

        assertEquals(false, refresh.viewChanged)
        assertEquals(true, refresh.keepReadStatus)
        assertEquals(1, refresh.index)
        assertEquals(1L, refresh.activePeerId)
    }

    @Test
    fun `refresh resets the status when another story moves into the same index`() {
        val state = StoriesUiState(
            peers = listOf(
                peer(
                    1L,
                    20L,
                    listOf(story(10L, viewed = true), story(20L, viewed = true)),
                ),
            ),
            activePeerId = 1L,
            index = 1,
            readStatus = StoryReadStatus.SUPPRESSED,
        )
        val remote = listOf(
            peer(
                1L,
                maxReadId = 20L,
                stories = listOf(story(20L, viewed = false), story(30L, viewed = false)),
            ),
        )

        val refresh = applyStoryRefresh(state, remote)

        assertEquals(true, refresh.viewChanged)
        assertEquals(false, refresh.keepReadStatus)
        assertEquals(1, refresh.index)
        // The server answered with an older mark but local progress is kept.
        assertEquals(20L, refresh.peers.single().maxReadId)
        assertTrue(refresh.peers.single().stories[0].viewed)
    }

    @Test
    fun `refresh closes the viewer when the author has no stories left`() {
        val state = StoriesUiState(
            peers = listOf(peer(1L, 20L, listOf(story(20L, viewed = true)))),
            activePeerId = 1L,
            index = 0,
            readStatus = StoryReadStatus.SENT,
        )

        val refresh = applyStoryRefresh(state, emptyList())

        assertEquals(null, refresh.activePeerId)
        assertEquals(true, refresh.viewChanged)
        assertEquals(false, refresh.keepReadStatus)
    }

    @Test
    fun `refresh clamps the index and rebinds when the list shrinks`() {
        val state = StoriesUiState(
            peers = listOf(
                peer(
                    1L,
                    30L,
                    listOf(story(10L, true), story(20L, true), story(30L, true)),
                ),
            ),
            activePeerId = 1L,
            index = 2,
            readStatus = StoryReadStatus.SENT,
        )
        val remote = listOf(
            peer(
                1L,
                maxReadId = 30L,
                stories = listOf(story(10L, viewed = true), story(25L, viewed = false)),
            ),
        )

        val refresh = applyStoryRefresh(state, remote)

        assertEquals(1, refresh.index)
        assertEquals(true, refresh.viewChanged)
        assertEquals(false, refresh.keepReadStatus)
        assertEquals(30L, refresh.peers.single().maxReadId)
    }

    @Test
    fun `refresh closes the viewer when the author list becomes empty`() {
        val state = StoriesUiState(
            peers = listOf(peer(1L, 20L, listOf(story(20L, viewed = true)))),
            activePeerId = 1L,
            index = 0,
            readStatus = StoryReadStatus.SENT,
        )
        val remote = listOf(peer(1L, 20L, emptyList()))

        val refresh = applyStoryRefresh(state, remote)

        assertEquals(null, refresh.activePeerId)
        assertEquals(true, refresh.viewChanged)
        assertEquals(false, refresh.keepReadStatus)
    }

    private fun StoryReadTracker.ghostWouldBeClaimed(): Boolean =
        status == StoryReadStatus.SUPPRESSED

    private fun peer(peerId: Long, maxReadId: Long, stories: List<Story>) = StoryPeer(
        peerId = peerId,
        title = "Peer $peerId",
        maxReadId = maxReadId,
        stories = stories,
    )

    private fun story(id: Long, viewed: Boolean) = Story(
        id = id,
        peerId = 1L,
        date = 0L,
        expires = 0L,
        viewed = viewed,
        caption = "",
        media = null,
    )
}
