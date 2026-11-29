package com.ayurust.feature.chats.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Speed cycle, seek clamping and labels of the inline voice/audio player. */
class VoicePlaybackStateTest {

    // --- nextSpeed -----------------------------------------------------------

    @Test
    fun speedCycleStartsAtNormal() {
        assertEquals(1f, VoicePlaybackState.speeds.first(), 0.0001f)
        assertEquals(1f, VoicePlaybackState.DEFAULT_SPEED, 0.0001f)
        assertEquals(1.5f, VoicePlaybackState.nextSpeed(VoicePlaybackState.DEFAULT_SPEED), 0.0001f)
    }

    @Test
    fun normalSpeedAdvancesToFifteen() {
        assertEquals(1.5f, VoicePlaybackState.nextSpeed(1f), 0.0001f)
    }

    @Test
    fun fifteenAdvancesToDouble() {
        assertEquals(2f, VoicePlaybackState.nextSpeed(1.5f), 0.0001f)
    }

    @Test
    fun doubleWrapsBackToNormal() {
        assertEquals(1f, VoicePlaybackState.nextSpeed(2f), 0.0001f)
    }

    @Test
    fun threeStepsReturnToTheStart() {
        var speed = VoicePlaybackState.DEFAULT_SPEED
        speed = VoicePlaybackState.nextSpeed(speed)
        speed = VoicePlaybackState.nextSpeed(speed)
        speed = VoicePlaybackState.nextSpeed(speed)
        assertEquals(1f, speed, 0.0001f)
    }

    @Test
    fun unsupportedSpeedFallsBackToNormal() {
        assertEquals(1f, VoicePlaybackState.nextSpeed(1.25f), 0.0001f)
        assertEquals(1f, VoicePlaybackState.nextSpeed(0f), 0.0001f)
        assertEquals(1f, VoicePlaybackState.nextSpeed(Float.NaN), 0.0001f)
    }

    // --- formatSpeed ---------------------------------------------------------

    @Test
    fun formatsNormalSpeed() {
        assertEquals("1x", VoicePlaybackState.formatSpeed(1f))
    }

    @Test
    fun formatsOneAndAHalf() {
        assertEquals("1.5x", VoicePlaybackState.formatSpeed(1.5f))
    }

    @Test
    fun formatsDoubleSpeed() {
        assertEquals("2x", VoicePlaybackState.formatSpeed(2f))
    }

    @Test
    fun formatsQuarterStepWithoutTrailingZeroes() {
        assertEquals("1.25x", VoicePlaybackState.formatSpeed(1.25f))
    }

    @Test
    fun invalidSpeedIsShownAsNormal() {
        assertEquals("1x", VoicePlaybackState.formatSpeed(0f))
        assertEquals("1x", VoicePlaybackState.formatSpeed(-2f))
        assertEquals("1x", VoicePlaybackState.formatSpeed(Float.NaN))
        assertEquals("1x", VoicePlaybackState.formatSpeed(Float.POSITIVE_INFINITY))
    }

    // --- clampSeek -----------------------------------------------------------

    @Test
    fun seekInsideTheTrackIsUnchanged() {
        assertEquals(5_000L, VoicePlaybackState.clampSeek(5_000L, 30_000L))
    }

    @Test
    fun seekBeforeTheStartIsClampedToZero() {
        assertEquals(0L, VoicePlaybackState.clampSeek(-1L, 30_000L))
    }

    @Test
    fun seekPastTheEndIsClampedToDuration() {
        assertEquals(30_000L, VoicePlaybackState.clampSeek(30_001L, 30_000L))
    }

    @Test
    fun seekWithoutDurationIsIgnored() {
        assertEquals(0L, VoicePlaybackState.clampSeek(500L, 0L))
        assertEquals(0L, VoicePlaybackState.clampSeek(500L, -10L))
    }

    // --- progressOf ----------------------------------------------------------

    @Test
    fun progressIsFractionOfDuration() {
        assertEquals(0.5f, VoicePlaybackState.progressOf(5_000L, 10_000L), 0.0001f)
    }

    @Test
    fun progressWithoutDurationIsZero() {
        assertEquals(0f, VoicePlaybackState.progressOf(5_000L, 0L), 0.0001f)
    }

    @Test
    fun progressStaysInsideTheTrack() {
        assertEquals(1f, VoicePlaybackState.progressOf(20_000L, 10_000L), 0.0001f)
        assertEquals(0f, VoicePlaybackState.progressOf(-20L, 10_000L), 0.0001f)
    }

    // --- seekTarget ----------------------------------------------------------

    @Test
    fun tapInTheMiddleSeeksToTheMiddle() {
        assertEquals(15_000L, VoicePlaybackState.seekTarget(0.5f, 30_000L))
    }

    @Test
    fun tapTargetIsClampedToTheTrack() {
        assertEquals(0L, VoicePlaybackState.seekTarget(-0.4f, 30_000L))
        assertEquals(30_000L, VoicePlaybackState.seekTarget(1.4f, 30_000L))
    }

    @Test
    fun tapOnUnloadedTrackIsIgnored() {
        assertEquals(0L, VoicePlaybackState.seekTarget(0.5f, 0L))
        assertEquals(0L, VoicePlaybackState.seekTarget(0.5f, -1L))
    }

    @Test
    fun tapWithUnusableFractionIsIgnored() {
        assertEquals(0L, VoicePlaybackState.seekTarget(Float.NaN, 30_000L))
    }

    @Test
    fun tapTargetNeverExceedsDuration() {
        val duration = 1_000L
        assertTrue(VoicePlaybackState.seekTarget(0.999f, duration) <= duration)
        assertFalse(VoicePlaybackState.seekTarget(0.999f, duration) < 0L)
    }
}
