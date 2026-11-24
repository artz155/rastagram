package com.ayurust.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/** A stationary, theme-toned backdrop for scrolling conversation content. */
@Composable
fun Modifier.conversationWallpaper(): Modifier {
    val colors = MaterialTheme.colorScheme
    val top = lerp(colors.surfaceDim, colors.primaryContainer, 0.62f)
    val bottom = lerp(colors.surfaceDim, colors.secondaryContainer, 0.52f)
    val ink = colors.onSurface.copy(alpha = 0.042f)
    return drawWithCache {
        val gradient = Brush.linearGradient(
            colors = listOf(top, colors.surfaceDim, bottom),
            end = Offset(size.width, size.height),
        )
        val spacing = 58.dp.toPx()
        val radius = 4.dp.toPx()
        val stroke = Stroke(width = 1.dp.toPx())
        val pattern = Path()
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
        onDrawBehind {
            drawRect(gradient)
            drawPath(pattern, ink, style = stroke)
        }
    }
}
