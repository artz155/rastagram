package com.ayurust.feature.chats.stories

import com.ayurust.data.model.Story
import com.ayurust.data.model.StoryPeer
import com.ayurust.data.model.StoryViewer
import com.ayurust.data.repository.StoriesGateway
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Drives the real [StoriesViewModel] against a gateway whose read receipt is
 * completed by the test. This covers the state that reaches `StateFlow`: the
 * local mark moves before the answer, a failure is reported as failure (not as
 * Ghost suppression), and a late answer for an earlier viewing session cannot
 * relabel the new one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StoriesViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        cacheDir = createTempDirectory("stories-vm").toFile()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        cacheDir.deleteRecursively()
    }

    private class FakeStoriesGateway : StoriesGateway {
        var peers: List<StoryPeer> = listOf(testPeer(storyId = 10L))
        val reads = mutableListOf<CompletableDeferred<Result<Boolean>>>()
        val replyCalls = mutableListOf<Triple<Long, Long, String>>()
        val replies = mutableListOf<CompletableDeferred<Result<Boolean>>>()

        override suspend fun stories(): Result<List<StoryPeer>> = Result.success(peers)

        override suspend fun readStories(peerId: Long, maxId: Long): Result<Boolean> {
            val deferred = CompletableDeferred<Result<Boolean>>()
            reads += deferred
            return deferred.await()
        }

        override suspend fun downloadStoryMedia(
            peerId: Long,
            storyId: Long,
            path: String,
        ): Result<Long> = Result.success(0L)

        override suspend fun reactToStory(
            peerId: Long,
            storyId: Long,
            emoticon: String?,
        ): Result<Unit> = Result.success(Unit)

        override suspend fun replyToStory(
            peerId: Long,
            storyId: Long,
            text: String,
        ): Result<Boolean> {
            replyCalls += Triple(peerId, storyId, text)
            val deferred = CompletableDeferred<Result<Boolean>>()
            replies += deferred
            return deferred.await()
        }

        override suspend fun sendStory(
            path: String,
            isVideo: Boolean,
            caption: String,
            durationSecs: Int,
            width: Int,
            height: Int,
        ): Result<Unit> = Result.success(Unit)

        override suspend fun postStory(
            kind: String,
            path: String,
            caption: String,
            privacy: String,
        ): Result<Long> = Result.success(1L)

        override suspend fun storyViewers(
            peerId: Long,
            storyId: Long,
        ): Result<List<StoryViewer>> = Result.success(emptyList())
    }

    @Test
    fun `a failed receipt keeps the local mark and never claims Ghost`() = runTest(dispatcher) {
        val gateway = FakeStoriesGateway()
        val viewModel = StoriesViewModel(gateway, resolver = null, cacheDir = cacheDir)
        advanceUntilIdle()

        viewModel.open(1L)
        advanceUntilIdle()

        assertEquals(1, gateway.reads.size)
        // Local progress is written before the repository answers.
        val whileWaiting = viewModel.state.value
        assertEquals(10L, whileWaiting.peers.single().maxReadId)
        assertTrue(whileWaiting.peers.single().stories.single().viewed)
        // The request is not exposed as a fake "pending" status.
        assertEquals(StoryReadStatus.IDLE, whileWaiting.readStatus)

        gateway.reads.single().complete(Result.failure(IllegalStateException("timeout")))
        advanceUntilIdle()

        val failed = viewModel.state.value
        assertEquals(StoryReadStatus.FAILED, failed.readStatus)
        assertFalse(failed.ghostSuppressed)
        assertEquals(10L, failed.peers.single().maxReadId)
    }

    @Test
    fun `a late answer for an earlier session cannot relabel the new view`() = runTest(dispatcher) {
        val gateway = FakeStoriesGateway()
        val viewModel = StoriesViewModel(gateway, resolver = null, cacheDir = cacheDir)
        advanceUntilIdle()

        viewModel.open(1L)
        advanceUntilIdle()
        val first = gateway.reads.single()

        viewModel.close()
        advanceUntilIdle()
        // Reopen the same story: a new viewing session with a new request.
        viewModel.open(1L)
        advanceUntilIdle()
        assertEquals(2, gateway.reads.size)

        gateway.reads[1].complete(Result.success(true))
        advanceUntilIdle()
        assertEquals(StoryReadStatus.SENT, viewModel.state.value.readStatus)

        first.complete(Result.failure(IllegalStateException("stale")))
        advanceUntilIdle()
        assertEquals(StoryReadStatus.SENT, viewModel.state.value.readStatus)
        assertFalse(viewModel.state.value.ghostSuppressed)
    }

    @Test
    fun `a successful reply trims the text, clears the draft and reports the send`() =
        runTest(dispatcher) {
            val gateway = FakeStoriesGateway()
            val viewModel = StoriesViewModel(gateway, resolver = null, cacheDir = cacheDir)
            advanceUntilIdle()
            viewModel.open(1L)
            advanceUntilIdle()

            viewModel.updateReplyDraft("  nice story \n")
            viewModel.sendReply()
            advanceUntilIdle()

            assertEquals(Triple(1L, 10L, "nice story"), gateway.replyCalls.single())
            assertTrue(viewModel.state.value.sendingReply)

            gateway.replies.single().complete(Result.success(true))
            advanceUntilIdle()

            val state = viewModel.state.value
            assertFalse(state.sendingReply)
            assertEquals("", state.replyDraft)
            assertNull(state.replyError)
            assertEquals(1, state.repliesSent)
        }

    @Test
    fun `a failed reply keeps the draft and shows the failure`() = runTest(dispatcher) {
        val gateway = FakeStoriesGateway()
        val viewModel = StoriesViewModel(gateway, resolver = null, cacheDir = cacheDir)
        advanceUntilIdle()
        viewModel.open(1L)
        advanceUntilIdle()

        viewModel.updateReplyDraft("hello")
        viewModel.sendReply()
        advanceUntilIdle()
        gateway.replies.single().complete(Result.failure(IllegalStateException("network down")))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.sendingReply)
        assertEquals("hello", state.replyDraft)
        assertEquals("network down", state.replyError)
        assertEquals(0, state.repliesSent)
    }

    @Test
    fun `a reply the core refuses is reported as an error`() = runTest(dispatcher) {
        val gateway = FakeStoriesGateway()
        val viewModel = StoriesViewModel(gateway, resolver = null, cacheDir = cacheDir)
        advanceUntilIdle()
        viewModel.open(1L)
        advanceUntilIdle()

        viewModel.updateReplyDraft("hello")
        viewModel.sendReply()
        advanceUntilIdle()
        gateway.replies.single().complete(Result.success(false))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.sendingReply)
        assertEquals("hello", state.replyDraft)
        assertEquals("reply was not sent", state.replyError)
        assertEquals(0, state.repliesSent)
    }

    @Test
    fun `a blank draft is never sent`() = runTest(dispatcher) {
        val gateway = FakeStoriesGateway()
        val viewModel = StoriesViewModel(gateway, resolver = null, cacheDir = cacheDir)
        advanceUntilIdle()
        viewModel.open(1L)
        advanceUntilIdle()

        viewModel.updateReplyDraft("   \n ")
        viewModel.sendReply()
        advanceUntilIdle()

        assertTrue(gateway.replyCalls.isEmpty())
        assertFalse(viewModel.state.value.sendingReply)
    }

    @Test
    fun `switching stories clears the draft`() = runTest(dispatcher) {
        val gateway = FakeStoriesGateway()
        gateway.peers = listOf(testPeer(storyIds = listOf(10L, 11L)))
        val viewModel = StoriesViewModel(gateway, resolver = null, cacheDir = cacheDir)
        advanceUntilIdle()
        viewModel.open(1L)
        advanceUntilIdle()

        viewModel.updateReplyDraft("draft")
        viewModel.next()
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.index)
        assertEquals("", viewModel.state.value.replyDraft)
    }

    @Test
    fun `a late reply for another story cannot clear a new draft`() = runTest(dispatcher) {
        val gateway = FakeStoriesGateway()
        gateway.peers = listOf(testPeer(storyIds = listOf(10L, 11L)))
        val viewModel = StoriesViewModel(gateway, resolver = null, cacheDir = cacheDir)
        advanceUntilIdle()
        viewModel.open(1L)
        advanceUntilIdle()

        viewModel.updateReplyDraft("for the first")
        viewModel.sendReply()
        advanceUntilIdle()

        viewModel.next()
        advanceUntilIdle()
        viewModel.updateReplyDraft("for the second")

        gateway.replies.single().complete(Result.success(true))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("for the second", state.replyDraft)
        assertEquals(0, state.repliesSent)
        assertNull(state.replyError)
    }
}

private fun testPeer(storyIds: List<Long>): StoryPeer = StoryPeer(
    peerId = 1L,
    title = "Peer",
    maxReadId = 0L,
    stories = storyIds.map { id ->
        Story(
            id = id,
            peerId = 1L,
            date = 0L,
            expires = 0L,
            viewed = false,
            caption = "",
            media = null,
        )
    },
)

private fun testPeer(storyId: Long): StoryPeer = testPeer(listOf(storyId))
