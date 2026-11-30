package com.ayurust.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Boundaries, reset and clock handling of the PIN throttle. No Android and no
 * KDF: [PinAttemptPolicy] is pure arithmetic.
 */
class PinAttemptPolicyTest {

    private val startElapsed = 10_000L
    private val startWall = 1_700_000_000_000L

    private fun fail(state: PinAttemptState, at: Int = 0): PinAttemptState =
        PinAttemptPolicy.recordFailure(
            state,
            startElapsed + at,
            startWall + at,
        )

    @Test
    fun firstFourFailuresAreNotDelayed() {
        var state = PinAttemptState()
        repeat(4) { index ->
            state = fail(state, index)
            assertEquals(0L, PinAttemptPolicy.remainingMillis(state, startElapsed + index, startWall + index))
        }
        assertEquals(4, state.failures)
        assertEquals(0L, state.lockoutMillis)
    }

    @Test
    fun fifthFailureLocksForThirtySeconds() {
        var state = PinAttemptState()
        repeat(4) { index -> state = fail(state, index) }
        state = fail(state, 4)

        assertEquals(5, state.failures)
        assertEquals(PinAttemptPolicy.SHORT_LOCKOUT_MILLIS, state.lockoutMillis)
        assertEquals(
            PinAttemptPolicy.SHORT_LOCKOUT_MILLIS,
            PinAttemptPolicy.remainingMillis(state, startElapsed + 4, startWall + 4),
        )
    }

    @Test
    fun lockoutExpiresExactlyAtTheDeadline() {
        var state = PinAttemptState()
        repeat(5) { index -> state = fail(state, index) }
        val deadlineElapsed = startElapsed + 4 + PinAttemptPolicy.SHORT_LOCKOUT_MILLIS

        assertEquals(
            1L,
            PinAttemptPolicy.remainingMillis(state, deadlineElapsed - 1, startWall),
        )
        assertEquals(0L, PinAttemptPolicy.remainingMillis(state, deadlineElapsed, startWall))
        assertEquals(0L, PinAttemptPolicy.remainingMillis(state, deadlineElapsed + 1, startWall))
    }

    @Test
    fun tenthFailureUsesTheLongLockout() {
        var state = PinAttemptState()
        repeat(10) { index -> state = fail(state, index) }
        assertEquals(10, state.failures)
        assertEquals(PinAttemptPolicy.LONG_LOCKOUT_MILLIS, state.lockoutMillis)
        assertEquals(
            PinAttemptPolicy.LONG_LOCKOUT_MILLIS,
            PinAttemptPolicy.remainingMillis(state, startElapsed + 9, startWall + 9),
        )
    }

    @Test
    fun lockoutIsCappedAfterManyFailures() {
        var state = PinAttemptState()
        repeat(40) { state = fail(state) }
        assertEquals(PinAttemptPolicy.LONG_LOCKOUT_MILLIS, state.lockoutMillis)
    }

    @Test
    fun successResetsTheCounterAndDeadlines() {
        var state = PinAttemptState()
        repeat(7) { index -> state = fail(state, index) }
        state = PinAttemptPolicy.recordSuccess(state)

        assertEquals(0, state.failures)
        assertEquals(0L, state.lockoutMillis)
        assertEquals(0L, PinAttemptPolicy.remainingMillis(state, startElapsed, startWall))
    }

    @Test
    fun wallClockRollbackDoesNotShortenOrFreezeTheLockout() {
        var state = PinAttemptState()
        repeat(5) { index -> state = fail(state, index) }
        // The user sets the date far back while the process keeps running.
        val rolledBack = 1L
        assertEquals(
            29_004L,
            PinAttemptPolicy.remainingMillis(state, startElapsed + 1_000, rolledBack),
        )
        // Once the monotonic lockout expires, the rollback cannot keep it alive.
        assertEquals(
            0L,
            PinAttemptPolicy.remainingMillis(
                state,
                startElapsed + PinAttemptPolicy.SHORT_LOCKOUT_MILLIS + 10_000,
                rolledBack,
            ),
        )
    }

    @Test
    fun rebootFallsBackToThePersistedWallDeadline() {
        var state = PinAttemptState()
        repeat(5) { index -> state = fail(state, index) }
        // Reboot: elapsedRealtime restarts near zero, wall clock still advances.
        assertEquals(
            20_004L,
            PinAttemptPolicy.remainingMillis(
                state,
                nowElapsed = 100L,
                nowWall = startWall + PinAttemptPolicy.SHORT_LOCKOUT_MILLIS - 20_000L,
            ),
        )
    }

    @Test
    fun rebootWithRolledBackWallClockStillWaitsTheScheduledLockout() {
        var state = PinAttemptState()
        repeat(5) { index -> state = fail(state, index) }
        // Booted again and the date was moved before the first unlock attempt.
        assertEquals(
            PinAttemptPolicy.SHORT_LOCKOUT_MILLIS,
            PinAttemptPolicy.remainingMillis(state, nowElapsed = 50L, nowWall = 1L),
        )
    }

    @Test
    fun rebootAfterTheWallDeadlinePassedIsUnlocked() {
        var state = PinAttemptState()
        repeat(5) { index -> state = fail(state, index) }
        assertEquals(
            0L,
            PinAttemptPolicy.remainingMillis(
                state,
                nowElapsed = 50L,
                nowWall = startWall + 4L + PinAttemptPolicy.SHORT_LOCKOUT_MILLIS + 1L,
            ),
        )
    }

    @Test
    fun stateWithoutLockoutNeverReportsAWait() {
        assertTrue(PinAttemptPolicy.remainingMillis(PinAttemptState(), 0L, 0L) == 0L)
    }
}
