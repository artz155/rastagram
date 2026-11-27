package com.ayurust.feature.chats.media

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Offline CPU baseline, not neural super-resolution. Only accepts an existing
 * local photo from the full-size viewer. No network, persistence or services.
 */
internal object MediaEnhancer {
    private const val MAX_PIXELS = 4_000_000L
    private const val MAX_EDGE = 4096

    suspend fun enhance(file: File, factor: Int): Bitmap = withContext(Dispatchers.Default) {
        require(factor == 2 || factor == 4)
        require(file.isFile) { "Photo is unavailable" }
        val source = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val w = info.size.width.toLong() * factor
            val h = info.size.height.toLong() * factor
            require(w in 1..MAX_EDGE.toLong() && h in 1..MAX_EDGE.toLong() &&
                w * h <= MAX_PIXELS) { "Image exceeds the enhancement size limit; try a smaller photo" }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
        }
        var scaled: Bitmap? = null
        var output: Bitmap? = null
        try {
            ensureActive()
            val image = Bitmap.createScaledBitmap(source, source.width * factor, source.height * factor, true)
            scaled = image
            val w = image.width
            val h = image.height
            val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            output = result
            var previous = IntArray(w)
            var current = IntArray(w)
            var next = IntArray(w)
            val row = IntArray(w)
            image.getPixels(current, 0, w, 0, 0, w, 1)
            current.copyInto(previous)
            for (y in 0 until h) {
                ensureActive()
                image.getPixels(next, 0, w, 0, (y + 1).coerceAtMost(h - 1), w, 1)
                for (x in 0 until w) {
                    val c = current[x]
                    val l = current[(x - 1).coerceAtLeast(0)]
                    val r = current[(x + 1).coerceAtMost(w - 1)]
                    val u = previous[x]
                    val d = next[x]
                    // Do not sharpen across transparency boundaries.
                    row[x] = if (listOfOpaque(c, l, r, u, d)) {
                        (c and -0x1000000) or
                            (sharpen(c, l, r, u, d, 16) shl 16) or
                            (sharpen(c, l, r, u, d, 8) shl 8) or
                            sharpen(c, l, r, u, d, 0)
                    } else c
                }
                result.setPixels(row, 0, w, 0, y, w, 1)
                val old = previous
                previous = current
                current = next
                next = old
            }
            ensureActive()
            output = null
            result
        } finally {
            output?.recycle()
            scaled?.takeIf { it !== source }?.recycle()
            source.recycle()
        }
    }

    private fun listOfOpaque(c: Int, l: Int, r: Int, u: Int, d: Int): Boolean =
        (c and l and r and u and d) ushr 24 == 255

    private fun sharpen(c: Int, l: Int, r: Int, u: Int, d: Int, shift: Int): Int {
        val center = (c ushr shift) and 255
        val sum = ((l ushr shift) and 255) + ((r ushr shift) and 255) +
            ((u ushr shift) and 255) + ((d ushr shift) and 255)
        return (center + (4 * center - sum) / 8).coerceIn(0, 255)
    }
}
