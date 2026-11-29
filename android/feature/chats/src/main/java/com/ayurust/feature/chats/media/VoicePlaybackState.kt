package com.ayurust.feature.chats.media

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Pure rules behind the inline voice/audio player.
 *
 * Deliberately free of Android and Compose types: the speed cycle, the
 * seek clamping and the speed label are JVM-testable, and the bubble only
 * renders the values they return.
 */
internal object VoicePlaybackState {

    /** Playback rates offered by the speed button, in cycle order. */
    val speeds: List<Float> = listOf(1f, 1.5f, 2f)

    /** Speed used before the first toggle and after an unsupported value. */
    const val DEFAULT_SPEED: Float = 1f

    /** The next rate in `1x → 1.5x → 2x → 1x`. */
    fun nextSpeed(current: Float): Float {
        val index = speeds.indexOfFirst { it == current }
        if (index < 0) return DEFAULT_SPEED
        return speeds[(index + 1) % speeds.size]
    }

    /** `1x`, `1.5x`, `2x`; anything unusable falls back to `1x`. */
    fun formatSpeed(speed: Float): String {
        val value = if (speed.isFinite() && speed > 0f) speed else DEFAULT_SPEED
        val whole = value.toInt()
        val text = if (value == whole.toFloat()) {
            whole.toString()
        } else {
            String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
        }
        return "${text}x"
    }

    /** Seek target clamped to the playable range; a missing duration means "not loaded". */
    fun clampSeek(positionMs: Long, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return positionMs.coerceIn(0L, durationMs)
    }

    /** Fraction of the track already played, always within `0f..1f`. */
    fun progressOf(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    /** Position for a tap/drag at [fraction] of the track width. */
    fun seekTarget(fraction: Float, durationMs: Long): Long {
        if (durationMs <= 0L || !fraction.isFinite()) return 0L
        val clamped = fraction.coerceIn(0f, 1f)
        return (clamped * durationMs.toFloat()).roundToLong().coerceIn(0L, durationMs)
    }
}
