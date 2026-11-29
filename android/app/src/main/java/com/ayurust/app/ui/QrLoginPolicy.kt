package com.ayurust.app.ui

import com.ayurust.data.model.QrLoginCode
import com.ayurust.data.model.QrLoginStatus

/**
 * Pure rules of the QR login panel: how often to poll, when to re-export the
 * code and which statuses end or restart the flow.
 *
 * Kept out of [LoginViewModel] and the composable so the timing and the status
 * mapping are unit-testable on the JVM. Telegram rotates the token every ~30
 * seconds; the code is refreshed [`REFRESH_MARGIN_SECONDS`] before that so a
 * scan started at the last moment still reaches a valid code.
 */
object QrLoginPolicy {
    /** How often the code is polled while it is on screen. */
    const val POLL_INTERVAL_MS = 2_000L

    /** Seconds before `expires` at which a fresh code is exported. */
    const val REFRESH_MARGIN_SECONDS = 5L

    /** Pause before starting the code again after a DC migration. */
    const val MIGRATE_RESTART_DELAY_MS = 1_500L

    /**
     * Unix second at which the code must be re-exported: `expires - 5s`.
     * Non-positive for a code without an expiry (still migrating).
     */
    fun refreshAtSeconds(expiresAt: Long): Long =
        if (expiresAt <= 0) 0 else expiresAt - REFRESH_MARGIN_SECONDS

    /**
     * `true` when the code is inside the refresh margin. A code without an
     * expiry is never refreshed on a timer: there is nothing to draw yet and
     * polls finish the pending migration.
     */
    fun shouldRefresh(expiresAt: Long, nowMillis: Long): Boolean {
        if (expiresAt <= 0) return false
        return nowMillis >= refreshAtSeconds(expiresAt) * 1_000
    }

    /** Milliseconds until the code must be re-exported; 0 when it is due. */
    fun refreshDelayMillis(expiresAt: Long, nowMillis: Long): Long {
        if (expiresAt <= 0) return 0
        return (refreshAtSeconds(expiresAt) * 1_000 - nowMillis).coerceAtLeast(0)
    }

    /** Only a confirmed login moves the screen to the signed-in state. */
    fun isTerminal(status: QrLoginStatus): Boolean = status is QrLoginStatus.SUCCESS

    /** Statuses that need a new code or a retry of the DC import. */
    fun needsRestart(status: QrLoginStatus): Boolean =
        status is QrLoginStatus.MIGRATE || status is QrLoginStatus.EXPIRED

    /** Statuses that keep the current code on screen. */
    fun isTransient(status: QrLoginStatus): Boolean =
        status is QrLoginStatus.WAITING || status is QrLoginStatus.UNKNOWN

    /** Whether the panel has something scannable to draw right now. */
    fun canDraw(code: QrLoginCode?, status: QrLoginStatus): Boolean =
        code != null && code.hasCode && status !is QrLoginStatus.MIGRATE
}
