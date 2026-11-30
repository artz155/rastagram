package com.ayurust.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncReconcilePolicyTest {

    private val minute = 60_000L

    @Test
    fun quietAccountReconcilesOnTheSixtySecondTick() {
        assertFalse(
            SyncReconcilePolicy.shouldReconcile(
                nowMs = 58_000,
                lastEventAtMs = 0,
                lastReconcileAtMs = 0,
                ticksSinceReconcile = 29,
            ),
        )
        assertTrue(
            SyncReconcilePolicy.shouldReconcile(
                nowMs = 60_000,
                lastEventAtMs = 0,
                lastReconcileAtMs = 0,
                ticksSinceReconcile = 30,
            ),
        )
    }

    @Test
    fun recentTargetedEventsSkipTheRedundantPass() {
        assertFalse(
            SyncReconcilePolicy.shouldReconcile(
                nowMs = 60_000,
                lastEventAtMs = 55_000,
                lastReconcileAtMs = 10_000,
                ticksSinceReconcile = 30,
            ),
        )
    }

    @Test
    fun passResumesOnceTheEventStreamIsQuiet() {
        assertTrue(
            SyncReconcilePolicy.shouldReconcile(
                nowMs = 90_000,
                lastEventAtMs = 60_000,
                lastReconcileAtMs = 10_000,
                ticksSinceReconcile = 45,
            ),
        )
    }

    @Test
    fun continuousEventsStillReconcileAfterTheSafetyGap() {
        assertFalse(
            SyncReconcilePolicy.shouldReconcile(
                nowMs = 179_000,
                lastEventAtMs = 178_000,
                lastReconcileAtMs = 1_000,
                ticksSinceReconcile = 89,
            ),
        )
        assertTrue(
            SyncReconcilePolicy.shouldReconcile(
                nowMs = 181_000,
                lastEventAtMs = 180_500,
                lastReconcileAtMs = 1_000,
                ticksSinceReconcile = 90,
            ),
        )
    }

    @Test
    fun firstWindowStillReconcilesUnderEventsBecauseNoPassRanYet() {
        assertTrue(
            SyncReconcilePolicy.shouldReconcile(
                nowMs = 60_000,
                lastEventAtMs = 59_000,
                lastReconcileAtMs = 0,
                ticksSinceReconcile = 30,
            ),
        )
    }

    @Test
    fun emptyHistoryAfterAccountSwitchRunsOneFirstPass() {
        // A freshly switched account has no reconcile timestamp and no events;
        // the first 60 s window must recover its dialog list.
        assertTrue(
            SyncReconcilePolicy.shouldReconcile(
                nowMs = 2 * minute,
                lastEventAtMs = 0,
                lastReconcileAtMs = 0,
                ticksSinceReconcile = SyncReconcilePolicy.RECONCILE_EVERY_TICKS,
            ),
        )
    }
}
