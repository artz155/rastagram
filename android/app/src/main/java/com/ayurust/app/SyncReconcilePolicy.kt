package com.ayurust.app

/**
 * Decides when the foreground updater runs its full reconciliation pass
 * (`syncDialogs` + chat-list refresh).
 *
 * The poller itself is unchanged: it still asks Rust for updates every
 * [POLL_INTERVAL_MS], and ordinary read/message events reach the UI through
 * targeted callbacks. Reconciliation only exists to discover new dialogs and to
 * recover from a missed event, so running it every 60 s while events are
 * already flowing is wasted work.
 *
 * The schedule keeps the 60 s cadence while the account is quiet, skips a pass
 * while targeted events keep arriving, and still forces one pass after
 * [MAX_GAP_MS] so a broken event stream can never hide new chats forever.
 */
internal object SyncReconcilePolicy {

    /** Delay between two `pollUpdates()` calls. */
    const val POLL_INTERVAL_MS = 2_000L

    /** Number of poll ticks that make one 60 s reconciliation window. */
    const val RECONCILE_EVERY_TICKS = 30

    /**
     * How long the event stream must be quiet before a due reconciliation may
     * run. Events that arrive while the list already updates itself make the
     * full pass redundant.
     */
    const val QUIET_PERIOD_MS = 20_000L

    /** Safety net: reconcile even under a continuous stream of events. */
    const val MAX_GAP_MS = 180_000L

    /**
     * @param nowMs monotonic clock reading.
     * @param lastEventAtMs when a targeted read/message event last arrived, or
     *   `0` when none was seen since the poller started.
     * @param lastReconcileAtMs when the previous full pass finished, or `0`.
     * @param ticksSinceReconcile poll ticks counted since the previous pass.
     */
    fun shouldReconcile(
        nowMs: Long,
        lastEventAtMs: Long,
        lastReconcileAtMs: Long,
        ticksSinceReconcile: Int,
    ): Boolean {
        if (ticksSinceReconcile < RECONCILE_EVERY_TICKS) return false
        val quiet = nowMs - lastEventAtMs >= QUIET_PERIOD_MS
        val overdue = lastReconcileAtMs <= 0L || nowMs - lastReconcileAtMs >= MAX_GAP_MS
        return quiet || overdue
    }
}
