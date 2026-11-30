package com.ayurust.feature.chats

/**
 * Serialises local-page refreshes requested by several event sources.
 *
 * A burst of `messageUpdates` callbacks must not start one database read per
 * callback. The first request starts a run; further requests are folded into a
 * single trailing run so the view model still reads the state after the last
 * event, without queueing every intermediate one.
 *
 * Call [request] before starting work and [finish] when a run completes:
 *
 * ```
 * if (!coalescer.request()) return
 * do { refreshOnce() } while (coalescer.finish())
 * ```
 *
 * [cancel] releases the state after an exception or cancellation so a later
 * event can start again.
 */
internal class RefreshCoalescer {

    private var running = false
    private var pending = false

    /** Returns true when the caller owns the run and must call [finish]. */
    @Synchronized
    fun request(): Boolean {
        if (running) {
            pending = true
            return false
        }
        running = true
        pending = false
        return true
    }

    /** Returns true when another run is needed to cover the pending request. */
    @Synchronized
    fun finish(): Boolean {
        if (pending) {
            pending = false
            return true
        }
        running = false
        return false
    }

    /** Drops both flags; used on cancellation so the next event starts cleanly. */
    @Synchronized
    fun cancel() {
        running = false
        pending = false
    }

    @get:Synchronized
    val isRunning: Boolean
        get() = running
}
