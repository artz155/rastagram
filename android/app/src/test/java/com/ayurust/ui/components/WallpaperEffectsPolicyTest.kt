package com.ayurust.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline contract of the two wallpaper sliders. The policy is pure Kotlin, so
 * these tests run without an Android device or instrumentation.
 */
class WallpaperEffectsPolicyTest {

    @Test
    fun zeroMeansBothEffectsAreOff() {
        val effects = WallpaperEffectsPolicy.effects(blurDp = 0f, dimPercent = 0)

        assertEquals(0f, effects.blurRadiusDp, 0f)
        assertEquals(0, effects.dimPercent)
        assertFalse(effects.blurEnabled)
        assertFalse(effects.dimEnabled)
        assertEquals(0f, effects.dimAlpha, 0f)
        assertFalse(WallpaperEffectsPolicy.needsBlur(0f))
        assertFalse(WallpaperEffectsPolicy.needsDim(0))
    }

    @Test
    fun blurIsClampedToZeroThroughTwentyFiveDp() {
        assertEquals(0f, WallpaperEffectsPolicy.clampBlur(-0.1f), 0f)
        assertEquals(0f, WallpaperEffectsPolicy.clampBlur(-1_000f), 0f)
        assertEquals(0f, WallpaperEffectsPolicy.clampBlur(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(WallpaperEffectsPolicy.MAX_BLUR_DP, WallpaperEffectsPolicy.clampBlur(25f), 0f)
        assertEquals(WallpaperEffectsPolicy.MAX_BLUR_DP, WallpaperEffectsPolicy.clampBlur(26f), 0f)
        assertEquals(WallpaperEffectsPolicy.MAX_BLUR_DP, WallpaperEffectsPolicy.clampBlur(1e9f), 0f)
        assertEquals(WallpaperEffectsPolicy.MAX_BLUR_DP, WallpaperEffectsPolicy.clampBlur(Float.POSITIVE_INFINITY), 0f)
        assertEquals(12.5f, WallpaperEffectsPolicy.clampBlur(12.5f), 0f)
    }

    @Test
    fun nanBlurFallsBackToOff() {
        assertEquals(0f, WallpaperEffectsPolicy.clampBlur(Float.NaN), 0f)
        assertFalse(WallpaperEffectsPolicy.needsBlur(Float.NaN))
    }

    @Test
    fun dimIsClampedToZeroThroughEightyPercent() {
        assertEquals(0, WallpaperEffectsPolicy.clampDim(-1))
        assertEquals(0, WallpaperEffectsPolicy.clampDim(-100_000))
        assertEquals(0, WallpaperEffectsPolicy.clampDim(Int.MIN_VALUE))
        assertEquals(80, WallpaperEffectsPolicy.clampDim(80))
        assertEquals(80, WallpaperEffectsPolicy.clampDim(81))
        assertEquals(80, WallpaperEffectsPolicy.clampDim(Int.MAX_VALUE))
        assertEquals(40, WallpaperEffectsPolicy.clampDim(40))
    }

    @Test
    fun dimAlphaIsThePercentOverOneHundred() {
        assertEquals(0f, WallpaperEffectsPolicy.dimAlpha(0), 0f)
        assertEquals(0.01f, WallpaperEffectsPolicy.dimAlpha(1), 0f)
        assertEquals(0.4f, WallpaperEffectsPolicy.dimAlpha(40), 0f)
        assertEquals(0.8f, WallpaperEffectsPolicy.dimAlpha(80), 0f)
        assertEquals(0.8f, WallpaperEffectsPolicy.dimAlpha(500), 0f)
    }

    @Test
    fun effectsClampsBothValuesIndependently() {
        val effects = WallpaperEffectsPolicy.effects(blurDp = -5f, dimPercent = 200)

        assertEquals(0f, effects.blurRadiusDp, 0f)
        assertEquals(80, effects.dimPercent)
        assertFalse(effects.blurEnabled)
        assertTrue(effects.dimEnabled)
        assertEquals(0.8f, effects.dimAlpha, 0f)
    }

    @Test
    fun onlyPositiveValuesRequestACostlyLayer() {
        assertFalse(WallpaperEffectsPolicy.needsBlur(0f))
        assertTrue(WallpaperEffectsPolicy.needsBlur(0.5f))
        assertFalse(WallpaperEffectsPolicy.needsDim(0))
        assertTrue(WallpaperEffectsPolicy.needsDim(5))
        assertTrue(WallpaperEffectsPolicy.needsDim(80))
        // Values above the cap are clamped, not rejected: 80 % still needs a layer.
        assertTrue(WallpaperEffectsPolicy.needsDim(999))
        // Negative values clamp to zero, so nothing is drawn.
        assertFalse(WallpaperEffectsPolicy.needsDim(-999))
    }
}
