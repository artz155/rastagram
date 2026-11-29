package com.ayurust.feature.chats

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MultiForwardTest {

    @Test
    fun allTargetsSucceed() = runTest {
        val calls = mutableListOf<Long>()
        val outcome = MultiForward().execute(listOf(10, 20, 30)) { id ->
            calls += id
            Result.success(Unit)
        }

        assertEquals(listOf(10L, 20L, 30L), calls)
        assertEquals(ForwardOutcome(sent = 3, failed = 0, firstError = null), outcome)
    }

    @Test
    fun partialFailureKeepsCountsAndFirstError() = runTest {
        val calls = mutableListOf<Long>()
        val outcome = MultiForward().execute(listOf(10, 20, 30)) { id ->
            calls += id
            when (id) {
                20L -> Result.failure(IllegalStateException("chat 20 failed"))
                30L -> Result.failure(IllegalStateException("chat 30 failed"))
                else -> Result.success(Unit)
            }
        }

        assertEquals(listOf(10L, 20L, 30L), calls)
        assertEquals(1, outcome.sent)
        assertEquals(2, outcome.failed)
        assertEquals("chat 20 failed", outcome.firstError)
    }

    @Test
    fun thrownExceptionCountsAsFailureAndDoesNotStopOthers() = runTest {
        val calls = mutableListOf<Long>()
        val outcome = MultiForward().execute(listOf(1, 2)) { id ->
            calls += id
            if (id == 1L) error("boom") else Result.success(Unit)
        }

        assertEquals(listOf(1L, 2L), calls)
        assertEquals(1, outcome.sent)
        assertEquals(1, outcome.failed)
        assertEquals("boom", outcome.firstError)
    }

    @Test
    fun duplicatesAreRemovedAndOrderIsPreserved() = runTest {
        val calls = mutableListOf<Long>()
        MultiForward().execute(listOf(3, 1, 3, 2, 1)) { id ->
            calls += id
            Result.success(Unit)
        }

        assertEquals(listOf(3L, 1L, 2L), calls)
    }

    @Test
    fun emptyListDoesNothing() = runTest {
        var calls = 0
        val outcome = MultiForward().execute(emptyList()) {
            calls += 1
            Result.success(Unit)
        }

        assertEquals(0, calls)
        assertEquals(ForwardOutcome(sent = 0, failed = 0, firstError = null), outcome)
        assertNull(outcome.firstError)
    }
}
