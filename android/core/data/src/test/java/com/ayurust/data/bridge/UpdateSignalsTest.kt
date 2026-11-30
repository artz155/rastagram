package com.ayurust.data.bridge

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateSignalsTest {

    @Test
    fun readAndMessageEventsStayOnSeparateFlows() = runTest {
        val signals = UpdateSignals()
        val read = mutableListOf<Long>()
        val messages = mutableListOf<Long>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            signals.readUpdates.collect { read += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            signals.messageUpdates.collect { messages += it }
        }

        signals.onReadUpdate(10)
        signals.onMessageUpdate(20)
        signals.onReadUpdate(11)
        advanceUntilIdle()

        assertEquals(listOf(10L, 11L), read)
        assertEquals(listOf(20L), messages)
    }

    @Test
    fun burstNeverBlocksTheRustThreadAndKeepsTheNewestEvents() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val signals = UpdateSignals(bufferCapacity = 16)
        val received = mutableListOf<Long>()
        val collector = launch(dispatcher) {
            signals.messageUpdates.collect { received += it }
        }
        // Let the collector subscribe, then stop it from draining immediately.
        advanceUntilIdle()

        repeat(1_000) { index -> signals.onMessageUpdate(index.toLong()) }
        advanceUntilIdle()
        collector.cancel()

        assertTrue(received.isNotEmpty())
        assertEquals(999L, received.last())
        assertTrue(received.size <= 17)
    }

    @Test
    fun aLateCollectorDoesNotReplayHistory() = runTest {
        val signals = UpdateSignals()
        signals.onMessageUpdate(1)
        val received = mutableListOf<Long>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            signals.messageUpdates.collect { received += it }
        }
        advanceUntilIdle()

        assertTrue(received.isEmpty())
        signals.onMessageUpdate(2)
        advanceUntilIdle()
        assertEquals(listOf(2L), received)
    }
}
