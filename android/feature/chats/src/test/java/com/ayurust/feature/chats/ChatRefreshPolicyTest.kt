package com.ayurust.feature.chats

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRefreshPolicyTest {

    @Test
    fun firstCheckIsDue() {
        assertTrue(ChatRefreshPolicy.isDue(elapsedSinceLastRefreshMs = 0L))
    }

    @Test
    fun pollWaitsForTheFallbackInterval() {
        assertFalse(ChatRefreshPolicy.isDue(elapsedSinceLastRefreshMs = 1_000L))
        assertFalse(
            ChatRefreshPolicy.isDue(
                elapsedSinceLastRefreshMs = ChatRefreshPolicy.FALLBACK_POLL_MS - 1L,
            ),
        )
        assertTrue(
            ChatRefreshPolicy.isDue(
                elapsedSinceLastRefreshMs = ChatRefreshPolicy.FALLBACK_POLL_MS,
            ),
        )
    }

    @Test
    fun returningFromBackgroundReloadsAtOnce() {
        // The screen tracks elapsed time only while resumed; a fresh resume
        // resets the stamp and must not wait for a full interval.
        assertTrue(ChatRefreshPolicy.isDue(elapsedSinceLastRefreshMs = 0L))
    }

    @Test
    fun customIntervalIsHonoured() {
        assertFalse(ChatRefreshPolicy.isDue(elapsedSinceLastRefreshMs = 1_999L, pollMs = 2_000L))
        assertTrue(ChatRefreshPolicy.isDue(elapsedSinceLastRefreshMs = 2_000L, pollMs = 2_000L))
    }
}
