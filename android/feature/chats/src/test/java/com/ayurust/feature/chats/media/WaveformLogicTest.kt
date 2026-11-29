package com.ayurust.feature.chats.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformLogicTest {

    @Test
    fun emptyInputProducesNoBars() {
        assertTrue(WaveformLogic.bars(emptyList()).isEmpty())
    }

    @Test
    fun zeroTargetProducesNoBars() {
        assertTrue(WaveformLogic.bars(listOf(1, 2, 3), target = 0).isEmpty())
    }

    @Test
    fun keepsValuesThatAlreadyMatchTheTarget() {
        val bars = WaveformLogic.bars(listOf(0, 16, 31), target = 3)
        assertEquals(3, bars.size)
        assertEquals(0.08f, bars[0], 0.001f)
        assertEquals(16f / 31f, bars[1], 0.001f)
        assertEquals(1f, bars[2], 0.001f)
    }

    @Test
    fun downsamplingAveragesBuckets() {
        val bars = WaveformLogic.bars(listOf(0, 10, 20, 30), target = 2)
        assertEquals(2, bars.size)
        assertEquals(5f / 31f, bars[0], 0.01f)
        assertEquals(25f / 31f, bars[1], 0.01f)
    }

    @Test
    fun upsamplingStillReturnsTheTargetCount() {
        val bars = WaveformLogic.bars(listOf(31), target = 5)
        assertEquals(5, bars.size)
        bars.forEach { assertEquals(1f, it, 0.001f) }
    }

    @Test
    fun clampsSamplesOutsideFiveBits() {
        val bars = WaveformLogic.bars(listOf(-5, 99), target = 2)
        assertEquals(0.08f, bars[0], 0.001f)
        assertEquals(1f, bars[1], 0.001f)
    }

    @Test
    fun capsTheNumberOfBars() {
        val bars = WaveformLogic.bars(List(200) { 10 }, target = 200)
        assertEquals(WaveformLogic.MAX_BARS, bars.size)
    }

    @Test
    fun silentSamplesStayVisible() {
        val bars = WaveformLogic.bars(listOf(0, 0, 0), target = 3)
        assertTrue(bars.all { it >= 0.08f })
    }

    @Test
    fun playedBarsClampsProgress() {
        assertEquals(0, WaveformLogic.playedBars(-1f, 10))
        assertEquals(5, WaveformLogic.playedBars(0.5f, 10))
        assertEquals(10, WaveformLogic.playedBars(2f, 10))
        assertEquals(0, WaveformLogic.playedBars(0.5f, 0))
    }

    @Test
    fun bucketSizesStayInsideTheInput() {
        val bars = WaveformLogic.bars(List(7) { it }, target = 4)
        assertEquals(4, bars.size)
        assertTrue(bars.all { it in 0.08f..1f })
    }
}
