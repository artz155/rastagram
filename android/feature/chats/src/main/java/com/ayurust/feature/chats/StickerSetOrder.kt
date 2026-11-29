package com.ayurust.feature.chats

import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeoutException

/**
 * Pure ordering helper for the sticker-set manager.
 *
 * Telegram stores the full display order of installed sets, so a single arrow
 * tap becomes one `telegramReorderStickerSets` call carrying every id. Moving
 * past either edge is a no-op and returns the same list instance, which lets
 * the caller skip the server round-trip by identity.
 */
object StickerSetOrder {

    /**
     * Returns [items] with the element at [index] moved by [delta] positions.
     * A missing index or a target outside the list leaves [items] untouched.
     */
    fun <T> move(items: List<T>, index: Int, delta: Int): List<T> {
        if (index !in items.indices || delta == 0) return items
        val target = index + delta
        if (target !in items.indices) return items
        val reordered = items.toMutableList()
        val moved = reordered.removeAt(index)
        reordered.add(target, moved)
        return reordered
    }
}

/** Why a sticker-set operation failed; the screen picks the localized text. */
enum class StickerSetsFailure { UNSUPPORTED, NETWORK, UNKNOWN }

/**
 * Maps bridge and transport failures onto the three cases the UI can explain:
 * a build without sticker-set support, a connectivity problem, or anything
 * else. Bridges that do not implement the feature throw
 * [UnsupportedOperationException]; the FFI wraps network failures in an
 * exception whose message still names the transport problem.
 */
object StickerSetErrors {

    private val UNSUPPORTED_MARKERS = listOf(
        "not supported",
        "unsupported",
        "not implemented",
        "unimplemented",
    )

    private val NETWORK_MARKERS = listOf(
        "timeout",
        "timed out",
        "network",
        "connect",
        "offline",
        "socket",
        "closed",
        "unreachable",
        "reset by peer",
        "broken pipe",
    )

    fun classify(error: Throwable?): StickerSetsFailure {
        var current = error
        var depth = 0
        while (current != null && depth < 4) {
            val message = current.message?.lowercase(Locale.ROOT).orEmpty()
            if (current is UnsupportedOperationException ||
                UNSUPPORTED_MARKERS.any { it in message }
            ) {
                return StickerSetsFailure.UNSUPPORTED
            }
            if (current is IOException ||
                current is TimeoutException ||
                NETWORK_MARKERS.any { it in message }
            ) {
                return StickerSetsFailure.NETWORK
            }
            current = current.cause
            depth++
        }
        return StickerSetsFailure.UNKNOWN
    }
}
