package com.ayurust.feature.chats.media

/**
 * Turns Telegram's 5-bit voice waveform bytes (0..31) into bar heights.
 *
 * Telegram stores one byte per sample point; the UI shows a fixed number of
 * bars, so the samples are folded into equal buckets and averaged. The result is
 * always in `0.08..1`, which keeps silent phrases visible as small dots instead
 * of empty space.
 */
object WaveformLogic {

    const val MAX_BARS = 64
    private const val MAX_SAMPLE = 31f
    private const val MIN_HEIGHT = 0.08f

    fun bars(values: List<Int>, target: Int = 48): List<Float> {
        if (target <= 0 || values.isEmpty()) return emptyList()
        val count = target.coerceAtMost(MAX_BARS)
        if (values.size == count) {
            return values.map { height(it.toFloat()) }
        }
        val result = ArrayList<Float>(count)
        for (index in 0 until count) {
            val start = index * values.size / count
            val end = ((index + 1) * values.size / count).coerceAtLeast(start + 1)
            val bucket = values.subList(start.coerceAtMost(values.lastIndex), end.coerceAtMost(values.size))
            val average = bucket.sumOf { it.coerceIn(0, 31) }.toFloat() / bucket.size
            result += height(average)
        }
        return result
    }

    /** How many bars are behind the playback cursor. */
    fun playedBars(progress: Float, total: Int): Int {
        if (total <= 0) return 0
        return (progress.coerceIn(0f, 1f) * total).toInt().coerceIn(0, total)
    }

    private fun height(sample: Float): Float =
        (sample.coerceIn(0f, MAX_SAMPLE) / MAX_SAMPLE).coerceAtLeast(MIN_HEIGHT)
}
