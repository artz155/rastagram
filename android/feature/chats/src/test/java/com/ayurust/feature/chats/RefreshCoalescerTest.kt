package com.ayurust.feature.chats

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshCoalescerTest {

    @Test
    fun firstRequestStartsARun() {
        val coalescer = RefreshCoalescer()
        assertTrue(coalescer.request())
        assertTrue(coalescer.isRunning)
    }

    @Test
    fun requestsDuringARunAreFoldedIntoOneTrailingRun() {
        val coalescer = RefreshCoalescer()
        assertTrue(coalescer.request())
        assertFalse(coalescer.request())
        assertFalse(coalescer.request())
        assertFalse(coalescer.request())

        // The first finish reports one more run; extra finishes end it.
        assertTrue(coalescer.finish())
        assertFalse(coalescer.finish())
        assertFalse(coalescer.isRunning)
    }

    @Test
    fun aRunStartsAgainAfterTheTrailingRun() {
        val coalescer = RefreshCoalescer()
        assertTrue(coalescer.request())
        assertFalse(coalescer.request())
        assertTrue(coalescer.finish())
        assertFalse(coalescer.finish())

        assertTrue(coalescer.request())
        assertFalse(coalescer.finish())
        assertFalse(coalescer.isRunning)
    }

    @Test
    fun cancelReleasesTheStateForTheNextEvent() {
        val coalescer = RefreshCoalescer()
        assertTrue(coalescer.request())
        coalescer.cancel()
        assertFalse(coalescer.isRunning)
        assertTrue(coalescer.request())
    }

    @Test
    fun repeatedIdleChecksDoNotAccumulateRuns() {
        val coalescer = RefreshCoalescer()
        assertTrue(coalescer.request())
        assertFalse(coalescer.finish())
        repeat(3) {
            assertTrue(coalescer.request())
            assertFalse(coalescer.finish())
        }
        assertFalse(coalescer.isRunning)
    }
}
