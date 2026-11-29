package com.ayurust.app

import com.ayurust.ui.animation.effectiveAyuMotionEnabled
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AyuMotionPolicyTest {

    @Test
    fun reduceMotionCanOnlyTurnAyuMotionOff() {
        assertTrue(effectiveAyuMotionEnabled(systemAnimationEnabled = true, reduceAyuMotion = false))
        assertFalse(effectiveAyuMotionEnabled(systemAnimationEnabled = true, reduceAyuMotion = true))
        assertFalse(effectiveAyuMotionEnabled(systemAnimationEnabled = false, reduceAyuMotion = false))
        assertFalse(effectiveAyuMotionEnabled(systemAnimationEnabled = false, reduceAyuMotion = true))
    }
}
