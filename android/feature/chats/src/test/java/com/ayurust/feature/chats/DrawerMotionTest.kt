package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM checks for the drawer progress, parallax and scrim math. */
class DrawerMotionTest {

    private val delta = 0.0001f

    @Test
    fun `progress clamps values below closed and above open`() {
        assertEquals(DrawerMotion.Closed, DrawerMotion.clampProgress(-2f), delta)
        assertEquals(DrawerMotion.Open, DrawerMotion.clampProgress(3f), delta)
        assertEquals(0.35f, DrawerMotion.clampProgress(0.35f), delta)
    }

    @Test
    fun `progress treats NaN as closed instead of leaking it`() {
        assertEquals(DrawerMotion.Closed, DrawerMotion.clampProgress(Float.NaN), delta)
        assertEquals(
            DrawerMotion.Closed,
            DrawerMotion.progress(Float.NaN, Float.NaN, DrawerMotion.SettleThreshold),
            delta,
        )
    }

    @Test
    fun `release past the threshold opens`() {
        assertEquals(
            DrawerMotion.Open,
            DrawerMotion.progress(0.61f, 0f, DrawerMotion.SettleThreshold),
            delta,
        )
    }

    @Test
    fun `release below the threshold closes`() {
        assertEquals(
            DrawerMotion.Closed,
            DrawerMotion.progress(0.39f, 0f, DrawerMotion.SettleThreshold),
            delta,
        )
    }

    @Test
    fun `release exactly on the threshold opens`() {
        assertEquals(
            DrawerMotion.Open,
            DrawerMotion.progress(DrawerMotion.SettleThreshold, 0f, DrawerMotion.SettleThreshold),
            delta,
        )
    }

    @Test
    fun `fast opening fling wins over a short drag`() {
        assertEquals(
            DrawerMotion.Open,
            DrawerMotion.progress(0.1f, DrawerMotion.FlingVelocity, DrawerMotion.SettleThreshold),
            delta,
        )
    }

    @Test
    fun `fast closing fling wins over a long drag`() {
        assertEquals(
            DrawerMotion.Closed,
            DrawerMotion.progress(0.9f, -DrawerMotion.FlingVelocity, DrawerMotion.SettleThreshold),
            delta,
        )
    }

    @Test
    fun `slow velocity leaves the decision to the threshold`() {
        assertEquals(
            DrawerMotion.Open,
            DrawerMotion.progress(0.8f, -0.2f, DrawerMotion.SettleThreshold),
            delta,
        )
        assertEquals(
            DrawerMotion.Closed,
            DrawerMotion.progress(0.2f, 0.2f, DrawerMotion.SettleThreshold),
            delta,
        )
    }

    @Test
    fun `drag delta follows the logical start edge in LTR and RTL`() {
        assertTrue(DrawerMotion.dragDelta(120f, 400f, rtl = false) > 0f)
        assertTrue(DrawerMotion.dragDelta(-120f, 400f, rtl = true) > 0f)
        assertEquals(-0.3f, DrawerMotion.dragDelta(-120f, 400f, rtl = false), delta)
        assertEquals(-0.3f, DrawerMotion.dragDelta(120f, 400f, rtl = true), delta)
    }

    @Test
    fun `drag progress clamps and survives zero width`() {
        assertEquals(DrawerMotion.Open, DrawerMotion.dragProgress(0.9f, 400f, 400f, false), delta)
        assertEquals(DrawerMotion.Closed, DrawerMotion.dragProgress(0.1f, -400f, 400f, false), delta)
        assertEquals(0.5f, DrawerMotion.dragProgress(0.5f, 100f, 0f, false), delta)
        assertEquals(0.5f, DrawerMotion.dragProgress(0.5f, Float.NaN, 400f, false), delta)
    }

    @Test
    fun `parallax grows to the cap and never exceeds it`() {
        assertEquals(0f, DrawerMotion.parallax(0f), delta)
        assertEquals(DrawerMotion.MaxParallaxDp, DrawerMotion.parallax(1f), delta)
        assertEquals(DrawerMotion.MaxParallaxDp, DrawerMotion.parallax(4f), delta)
        assertEquals(0f, DrawerMotion.parallax(-1f), delta)
        assertEquals(
            DrawerMotion.MaxParallaxDp / 2f,
            DrawerMotion.parallax(0.5f),
            delta,
        )
    }

    @Test
    fun `content scale shrinks to the documented minimum`() {
        assertEquals(1f, DrawerMotion.contentScale(0f), delta)
        assertEquals(DrawerMotion.ContentScaleAtOpen, DrawerMotion.contentScale(1f), delta)
        assertEquals(DrawerMotion.ContentScaleAtOpen, DrawerMotion.contentScale(2f), delta)
    }

    @Test
    fun `scrim alpha is proportional and capped`() {
        assertEquals(0f, DrawerMotion.scrimAlpha(0f), delta)
        assertEquals(DrawerMotion.MaxScrimAlpha, DrawerMotion.scrimAlpha(1f), delta)
        assertEquals(DrawerMotion.MaxScrimAlpha, DrawerMotion.scrimAlpha(3f), delta)
        assertEquals(
            DrawerMotion.MaxScrimAlpha / 4f,
            DrawerMotion.scrimAlpha(0.25f),
            delta,
        )
    }

    @Test
    fun `all derived values stay within their bounds for the full range`() {
        var progress = -0.5f
        while (progress <= 1.5f) {
            val parallax = DrawerMotion.parallax(progress)
            val scrim = DrawerMotion.scrimAlpha(progress)
            val scale = DrawerMotion.contentScale(progress)
            assertTrue(parallax in 0f..DrawerMotion.MaxParallaxDp)
            assertTrue(scrim in 0f..DrawerMotion.MaxScrimAlpha)
            assertTrue(scale in DrawerMotion.ContentScaleAtOpen..1f)
            progress += 0.1f
        }
    }
}
