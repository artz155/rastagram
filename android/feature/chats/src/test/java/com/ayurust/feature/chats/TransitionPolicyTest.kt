package com.ayurust.feature.chats

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two animation switches can only skip AyuRust motion, never restore it. */
class TransitionPolicyTest {

    @Test
    fun `motion is on only when no switch and no system setting disables it`() {
        assertTrue(
            ayuMotionEnabled(
                systemAnimationEnabled = true,
                reduceAyuMotion = false,
                quickTransitions = false,
            ),
        )
    }

    @Test
    fun `each opt out disables AyuRust motion`() {
        assertFalse(
            ayuMotionEnabled(
                systemAnimationEnabled = true,
                reduceAyuMotion = true,
                quickTransitions = false,
            ),
        )
        assertFalse(
            ayuMotionEnabled(
                systemAnimationEnabled = true,
                reduceAyuMotion = false,
                quickTransitions = true,
            ),
        )
    }

    @Test
    fun `system animator setting always wins`() {
        assertFalse(
            ayuMotionEnabled(
                systemAnimationEnabled = false,
                reduceAyuMotion = false,
                quickTransitions = false,
            ),
        )
        assertFalse(
            ayuMotionEnabled(
                systemAnimationEnabled = false,
                reduceAyuMotion = true,
                quickTransitions = true,
            ),
        )
    }
}
