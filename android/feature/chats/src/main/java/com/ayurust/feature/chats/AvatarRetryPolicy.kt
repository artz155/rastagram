package com.ayurust.feature.chats

/**
 * When the chat list may ask the network for an avatar again.
 *
 * A failed download used to be remembered forever, so one transient error (the
 * peer map is still syncing right after login) hid the photo until the app was
 * restarted. The policy keeps a cooldown instead.
 */
object AvatarRetryPolicy {

    /** Runs per chat; other requests for the same chat are ignored meanwhile. */
    const val MAX_CONCURRENT = 3

    /** Failed chats are retried after this pause. */
    const val FAILURE_COOLDOWN_MS = 60_000L

    fun shouldAttempt(
        inFlight: Boolean,
        failedUntil: Long?,
        nowMs: Long,
    ): Boolean = !inFlight && (failedUntil == null || nowMs >= failedUntil)

    /** Absolute time after which a failed chat may be retried. */
    fun nextAttemptAt(nowMs: Long): Long = nowMs + FAILURE_COOLDOWN_MS
}
