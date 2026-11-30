package com.ayurust.feature.chats

/**
 * Cadence of the open conversation's local-page reload.
 *
 * Live message and read events are delivered by Rust callbacks, so a full local
 * page read is only a recovery path for a dropped event. Polling it every two
 * seconds duplicated every event; the fallback now runs far less often and once
 * immediately after the conversation returns to the foreground.
 */
internal object ChatRefreshPolicy {

    /** Safety-net reload interval for an open conversation with no live events. */
    const val FALLBACK_POLL_MS = 15_000L

    /** How often the screen checks whether the fallback is due. */
    const val TICK_MS = 1_000L

    /**
     * True when a fallback reload may start.
     *
     * @param elapsedSinceLastRefreshMs time since the previous reload, `0` when
     *   the conversation was just opened or resumed.
     */
    fun isDue(
        elapsedSinceLastRefreshMs: Long,
        pollMs: Long = FALLBACK_POLL_MS,
    ): Boolean = elapsedSinceLastRefreshMs <= 0L || elapsedSinceLastRefreshMs >= pollMs
}
