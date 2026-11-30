package com.ayurust.feature.chats

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDownloadQueueTest {

    @Test
    fun duplicateIdDoesNotStartASecondDownload() = runTest {
        val queue = MediaDownloadQueue(this)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        assertTrue(queue.start(1) {
            started.complete(Unit)
            release.await()
        })
        runCurrent()
        started.await()

        assertFalse(queue.start(1) { error("duplicate must not run") })
        assertEquals(setOf(1L), queue.activeIds.value)

        release.complete(Unit)
        runCurrent()
        assertTrue(queue.activeIds.value.isEmpty())
    }

    @Test
    fun differentIdsRunInParallel() = runTest {
        val queue = MediaDownloadQueue(this)
        queue.start(1) { awaitCancellation() }
        queue.start(2) { awaitCancellation() }
        runCurrent()

        assertEquals(setOf(1L, 2L), queue.activeIds.value)
        assertEquals(setOf(1L, 2L), queue.cancelAll())
        assertEquals(emptySet<Long>(), queue.activeIds.value)
    }

    @Test
    fun lateFinishFromThePreviousJobDoesNotReleaseTheNewOne() = runTest {
        val queue = MediaDownloadQueue(this)
        val release = CompletableDeferred<Unit>()
        queue.start(1) { release.await() }
        runCurrent()
        val previous = queue.job(1)!!

        release.complete(Unit)
        runCurrent()
        assertTrue(queue.activeIds.value.isEmpty())

        assertTrue(queue.start(1) { awaitCancellation() })
        runCurrent()
        assertEquals(setOf(1L), queue.activeIds.value)

        queue.finish(1, previous)
        assertEquals(setOf(1L), queue.activeIds.value)
        queue.cancelAll()
    }

    @Test
    fun finishReleasesTheIdForARetry() = runTest {
        val queue = MediaDownloadQueue(this)
        val release = CompletableDeferred<Unit>()
        queue.start(1) { release.await() }
        runCurrent()
        assertEquals(setOf(1L), queue.activeIds.value)

        release.complete(Unit)
        runCurrent()
        assertTrue(queue.activeIds.value.isEmpty())
        assertTrue(queue.start(1) { awaitCancellation() })
        runCurrent()
        assertEquals(setOf(1L), queue.activeIds.value)
        queue.cancelAll()
    }

    @Test
    fun cancelCancelsTheJobAndReleasesTheId() = runTest {
        val queue = MediaDownloadQueue(this)
        val started = CompletableDeferred<Unit>()
        queue.start(1) {
            started.complete(Unit)
            awaitCancellation()
        }
        runCurrent()
        started.await()

        queue.cancel(1)
        runCurrent()

        assertTrue(queue.activeIds.value.isEmpty())
        assertFalse(queue.cancel(1))
        assertTrue(queue.start(1) { awaitCancellation() })
        runCurrent()
        queue.cancelAll()
    }

    @Test
    fun cancelAllClearsEveryId() = runTest {
        val queue = MediaDownloadQueue(this)
        queue.start(1) { awaitCancellation() }
        queue.start(2) { awaitCancellation() }
        queue.start(3) { awaitCancellation() }
        runCurrent()
        assertEquals(setOf(1L, 2L, 3L), queue.activeIds.value)

        queue.cancelAll()
        runCurrent()

        assertEquals(emptySet<Long>(), queue.activeIds.value)
        assertTrue(queue.cancelAll().isEmpty())
        assertTrue(queue.start(1) { awaitCancellation() })
        runCurrent()
        queue.cancelAll()
    }
}
