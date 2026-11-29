package com.ayurust.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import java.io.File

/** Built-in conversation backgrounds; Telegram-style pattern is the default. */
enum class WallpaperStyle {
    PATTERN,
    PLAIN,
    SUNSET,
    FOREST,
    OCEAN,
    MONO,
}

/**
 * Sanitised wallpaper effects: a blur radius in dp and a black scrim percentage.
 * Both zero means the wallpaper is drawn exactly as before the setting existed.
 */
data class WallpaperEffects(
    val blurRadiusDp: Float,
    val dimPercent: Int,
) {
    val blurEnabled: Boolean get() = blurRadiusDp > 0f
    val dimEnabled: Boolean get() = dimPercent > 0

    /** Opacity of the black layer above the wallpaper and below the messages. */
    val dimAlpha: Float get() = dimPercent / 100f
}

/**
 * Pure bounds contract for the two wallpaper sliders. Kept free of Android
 * types so it can be covered by plain JVM tests. Blur is 0..25 dp and dim is
 * 0..80 %; anything outside those ranges — including NaN and infinities — is
 * clamped, and zero always means "off".
 */
object WallpaperEffectsPolicy {
    const val MIN_BLUR_DP = 0f
    const val MAX_BLUR_DP = 25f
    const val MIN_DIM_PERCENT = 0
    const val MAX_DIM_PERCENT = 80

    fun effects(blurDp: Float, dimPercent: Int): WallpaperEffects = WallpaperEffects(
        blurRadiusDp = clampBlur(blurDp),
        dimPercent = clampDim(dimPercent),
    )

    fun clampBlur(value: Float): Float = when {
        value.isNaN() -> MIN_BLUR_DP
        else -> value.coerceIn(MIN_BLUR_DP, MAX_BLUR_DP)
    }

    fun clampDim(value: Int): Int = value.coerceIn(MIN_DIM_PERCENT, MAX_DIM_PERCENT)

    fun needsBlur(blurDp: Float): Boolean = clampBlur(blurDp) > 0f

    fun needsDim(dimPercent: Int): Boolean = clampDim(dimPercent) > 0

    fun dimAlpha(dimPercent: Int): Float = clampDim(dimPercent) / 100f
}

/**
 * Decoded wallpapers, keyed by path, file revision and decode size. Blur is a
 * GPU render effect applied by [Modifier.blur], so it never rebuilds a bitmap:
 * changing the slider only re-renders the cached image.
 */
private object WallpaperBitmapCache {
    /** Longest edge kept in memory; only oversized photos are sampled down. */
    private const val MAX_DIMENSION_PX = 4096

    private val cache = object : LruCache<String, Bitmap>(cacheBytes()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private fun cacheBytes(): Int = (Runtime.getRuntime().maxMemory() / 8)
        .coerceIn(8L * 1024 * 1024, 64L * 1024 * 1024)
        .toInt()

    fun load(path: String): Bitmap? {
        val file = File(path)
        if (!file.isFile) return null
        val key = "$path|${file.length()}|${file.lastModified()}|$MAX_DIMENSION_PX"
        synchronized(cache) { cache.get(key) }?.let { return it }
        val bitmap = decode(file) ?: return null
        synchronized(cache) { cache.put(key, bitmap) }
        return bitmap
    }

    private fun decode(file: File): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_DIMENSION_PX) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.path, options)
    }.getOrNull()
}

/**
 * A stationary, theme-toned backdrop for scrolling conversation content.
 *
 * Every palette is blended towards the surface colour so bubbles keep their
 * contrast in both light and dark themes; [WallpaperStyle.PATTERN] additionally
 * draws the fine diamond lattice used by the default Telegram wallpaper.
 *
 * [imagePath] is the wallpaper embedded in an imported Telegram theme. It is
 * drawn centre-cropped under a translucent scrim so bubble text stays readable;
 * a missing or undecodable file silently falls back to [style].
 *
 * [dimPercent] adds a black layer above the image/gradient but below everything
 * this modifier is attached to, so message bubbles are never dimmed.
 */
@Composable
fun Modifier.conversationWallpaper(
    style: WallpaperStyle = WallpaperStyle.PATTERN,
    imagePath: String? = null,
    dimPercent: Int = 0,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val image = remember(imagePath) {
        imagePath?.let { path ->
            WallpaperBitmapCache.load(path)?.asImageBitmap()
        }
    }
    val dimAlpha = WallpaperEffectsPolicy.dimAlpha(dimPercent)
    val tone = { color: Color ->
        lerp(color, colors.surface, if (dark) 0.8f else 0.62f)
    }
    val top: Color
    val bottom: Color
    when (style) {
        WallpaperStyle.PATTERN -> {
            top = lerp(colors.surfaceDim, colors.primaryContainer, 0.62f)
            bottom = lerp(colors.surfaceDim, colors.secondaryContainer, 0.52f)
        }
        WallpaperStyle.PLAIN -> {
            top = colors.surface
            bottom = colors.surface
        }
        WallpaperStyle.SUNSET -> {
            top = tone(Color(0xFFF6A26B))
            bottom = tone(Color(0xFFC96A9B))
        }
        WallpaperStyle.FOREST -> {
            top = tone(Color(0xFF74BE93))
            bottom = tone(Color(0xFF2F6B54))
        }
        WallpaperStyle.OCEAN -> {
            top = tone(Color(0xFF76BCE8))
            bottom = tone(Color(0xFF2D5F8C))
        }
        WallpaperStyle.MONO -> {
            top = colors.surfaceDim
            bottom = lerp(colors.surfaceDim, colors.onSurface, 0.08f)
        }
    }
    val ink = colors.onSurface.copy(alpha = 0.042f)
    val drawPattern = style == WallpaperStyle.PATTERN && image == null
    val scrim = if (dark) Color.Black.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.55f)
    return drawWithCache {
        val gradient = Brush.linearGradient(
            colors = listOf(top, colors.surfaceDim, bottom),
            end = Offset(size.width, size.height),
        )
        val spacing = 58.dp.toPx()
        val radius = 4.dp.toPx()
        val stroke = Stroke(width = 1.dp.toPx())
        val pattern = Path()
        if (drawPattern) {
            var y = spacing / 2
            var staggered = false
            while (y < size.height) {
                var x = if (staggered) spacing else spacing / 2
                while (x < size.width) {
                    pattern.moveTo(x, y - radius)
                    pattern.quadraticTo(x + radius * 0.35f, y - radius * 0.35f, x + radius, y)
                    pattern.quadraticTo(x + radius * 0.35f, y + radius * 0.35f, x, y + radius)
                    pattern.quadraticTo(x - radius * 0.35f, y + radius * 0.35f, x - radius, y)
                    pattern.quadraticTo(x - radius * 0.35f, y - radius * 0.35f, x, y - radius)
                    pattern.close()
                    x += spacing
                }
                staggered = !staggered
                y += spacing
            }
        }
        onDrawBehind {
            drawRect(gradient)
            if (image != null) {
                val scale = maxOf(
                    size.width / image.width,
                    size.height / image.height,
                )
                val width = image.width * scale
                val height = image.height * scale
                drawImage(
                    image = image,
                    srcOffset = androidx.compose.ui.unit.IntOffset.Zero,
                    srcSize = androidx.compose.ui.unit.IntSize(image.width, image.height),
                    dstOffset = androidx.compose.ui.unit.IntOffset(
                        ((size.width - width) / 2f).toInt(),
                        ((size.height - height) / 2f).toInt(),
                    ),
                    dstSize = androidx.compose.ui.unit.IntSize(
                        width.toInt(),
                        height.toInt(),
                    ),
                )
                drawRect(scrim)
            }
            if (drawPattern) drawPath(pattern, ink, style = stroke)
            // Drawn last so it covers the image, its scrim and the pattern, while
            // the message list remains a sibling above this background layer.
            if (dimAlpha > 0f) drawRect(Color.Black.copy(alpha = dimAlpha))
        }
    }
}

/**
 * Conversation background isolated in its own layer. Blur is applied only to
 * this layer, so the message list drawn by the caller stays sharp; when blur is
 * zero no graphics layer is requested and dimming still shares the normal draw
 * pass. On platforms without `RenderEffect` (Android 11 and older)
 * [Modifier.blur] is a no-op and the wallpaper is drawn unblurred.
 */
@Composable
fun ConversationWallpaper(
    modifier: Modifier = Modifier,
    style: WallpaperStyle = WallpaperStyle.PATTERN,
    imagePath: String? = null,
    blurDp: Float = 0f,
    dimPercent: Int = 0,
) {
    val effects = WallpaperEffectsPolicy.effects(blurDp, dimPercent)
    if (!effects.blurEnabled) {
        // Dim is part of the wallpaper pass, so no extra composable or layer
        // exists while both sliders are at zero.
        Box(modifier.conversationWallpaper(style, imagePath, effects.dimPercent))
        return
    }
    Box(modifier) {
        Box(
            Modifier
                .matchParentSize()
                .blur(
                    radius = effects.blurRadiusDp.dp,
                    edgeTreatment = BlurredEdgeTreatment.Rectangle,
                )
                .conversationWallpaper(style, imagePath),
        )
        if (effects.dimEnabled) {
            // Kept outside the blur layer: a uniform black scrim must not fade
            // towards the blurred layer's clipped edges.
            Box(
                Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = effects.dimAlpha)),
            )
        }
    }
}
