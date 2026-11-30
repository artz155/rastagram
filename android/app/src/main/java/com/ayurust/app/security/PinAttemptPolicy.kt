package com.ayurust.app.security

/**
 * Pure schedule and clock arithmetic for the PIN attempt throttle. Kept free of
 * Android classes so the boundaries, the reset and the clock-rollback handling
 * are unit-testable on the JVM.
 *
 * Two clocks are involved on purpose:
 *
 * - `elapsedRealtime` (monotonic, keeps counting while the process sleeps and
 *   is immune to a user changing the date) governs the lockout during one boot;
 * - the wall clock is persisted as a second deadline so a process restart or a
 *   reboot cannot clear an active lockout. It is only used after a reboot,
 *   detected by the monotonic clock going backwards.
 *
 * A persisted high-water mark for the wall clock stops "set the date back"
 * from shortening a lockout: if the clock reads earlier than the highest value
 * already observed, the high-water value is used instead. A forward jump is
 * indistinguishable from real time passing without a trusted time source; that
 * limitation is documented in `docs/SECURITY.md`.
 */
object PinAttemptPolicy {

    /** Failures tolerated before the first lockout. */
    const val FREE_ATTEMPTS = 5

    /** Failures from which the long lockout applies. */
    const val LONG_ATTEMPTS = 10

    /** Lockout after [FREE_ATTEMPTS]..[LONG_ATTEMPTS] - 1 failures. */
    const val SHORT_LOCKOUT_MILLIS = 30_000L

    /** Lockout from [LONG_ATTEMPTS] failures onwards. */
    const val LONG_LOCKOUT_MILLIS = 5 * 60_000L

    /** Lockout for the failure count [failures] (1-based). */
    fun lockoutMillis(failures: Int): Long = when {
        failures < FREE_ATTEMPTS -> 0L
        failures < LONG_ATTEMPTS -> SHORT_LOCKOUT_MILLIS
        else -> LONG_LOCKOUT_MILLIS
    }

    /** Remaining lockout in milliseconds; `0` means a verification may run. */
    fun remainingMillis(state: PinAttemptState, nowElapsed: Long, nowWall: Long): Long {
        if (state.lockoutMillis <= 0L || state.failures < FREE_ATTEMPTS) return 0L
        val wall = maxOf(nowWall, state.wallHighWater)
        if (nowElapsed >= state.recordedElapsed) {
            // Same boot: the monotonic clock cannot be moved by the user.
            return (state.untilElapsed - nowElapsed).coerceIn(0L, state.lockoutMillis)
        }
        // The monotonic clock restarted: fall back to the wall deadline, capped
        // at the scheduled duration so a rolled-back date cannot lock forever.
        return (state.untilWall - wall).coerceIn(0L, state.lockoutMillis)
    }

    /** Records one failed verification and starts the next lockout, if any. */
    fun recordFailure(state: PinAttemptState, nowElapsed: Long, nowWall: Long): PinAttemptState {
        val failures = state.failures + 1
        val lockout = lockoutMillis(failures)
        val wall = maxOf(nowWall, state.wallHighWater)
        return PinAttemptState(
            failures = failures,
            untilElapsed = if (lockout > 0L) nowElapsed + lockout else 0L,
            untilWall = if (lockout > 0L) wall + lockout else 0L,
            lockoutMillis = lockout,
            recordedElapsed = nowElapsed,
            wallHighWater = wall,
        )
    }

    /** Clears the counter after a successful verification. */
    fun recordSuccess(state: PinAttemptState): PinAttemptState =
        PinAttemptState(wallHighWater = state.wallHighWater)
}

/**
 * Persisted throttle state. Deadlines are absolute clock values; [failures] is
 * the number of consecutive failed verifications.
 */
data class PinAttemptState(
    val failures: Int = 0,
    val untilElapsed: Long = 0L,
    val untilWall: Long = 0L,
    val lockoutMillis: Long = 0L,
    val recordedElapsed: Long = 0L,
    val wallHighWater: Long = 0L,
)
