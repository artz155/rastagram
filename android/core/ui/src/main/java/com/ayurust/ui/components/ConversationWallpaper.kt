package com.ayurust.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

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
 * A stationary, theme-toned backdrop for scrolling conversation content.
 *
 * Every palette is blended towards the surface colour so bubbles keep their
 * contrast in both light and dark themes; [WallpaperStyle.PATTERN] additionally
 * draws the fine diamond lattice used by the default Telegram wallpaper.
 */
@Composable
fun Modifier.conversationWallpaper(
    style: WallpaperStyle = WallpaperStyle.PATTERN,
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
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
            top = colors.surfaceDim
            bottom = colors.surfaceDim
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
    val drawPattern = style == WallpaperStyle.PATTERN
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
            if (drawPattern) drawPath(pattern, ink, style = stroke)
        }
    }
}
