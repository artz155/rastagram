package com.ayurust.feature.chats

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cooldown rules for chat-list avatar downloads. */
class AvatarRetryPolicyTest {

    @Test
    fun concurrentRequestsAreIgnored() {
        assertFalse(AvatarRetryPolicy.shouldAttempt(true, null, 1_000))
        assertTrue(AvatarRetryPolicy.shouldAttempt(false, null, 1_000))
    }

    @Test
    fun failedChatWaitsForTheCooldown() {
        val failedAt = 10_000L
        val until = AvatarRetryPolicy.nextAttemptAt(failedAt)
        assertFalse(AvatarRetryPolicy.shouldAttempt(false, until, failedAt + 1))
        assertFalse(
            AvatarRetryPolicy.shouldAttempt(false, until, until - 1),
        )
        assertTrue(AvatarRetryPolicy.shouldAttempt(false, until, until))
        assertTrue(AvatarRetryPolicy.shouldAttempt(false, until, until + 5_000))
    }

    @Test
    fun concurrencyLimitStaysSmall() {
        assertTrue(AvatarRetryPolicy.MAX_CONCURRENT in 1..4)
    }
}
