package com.ayurust.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class AyuBottomBarItem(
    val glyph: PixelGlyph,
    val label: String,
    val selected: Boolean,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * Floating, pill-shaped navigation used by the AyuGram-inspired shell.
 *
 * The bar deliberately keeps the content behind it visible: it is a surface
 * with a translucent container colour, not a full-width Material navigation
 * bar. Theme colours come from [MaterialTheme], so light/dark and accent
 * switches change it without a separate style flag.
 */
@Composable
fun AyuFloatingBottomBar(
    items: List<AyuBottomBarItem>,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        shape = RoundedCornerShape(32.dp),
        color = colors.surfaceContainerHigh.copy(alpha = 0.96f),
        contentColor = colors.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val selectedColor = colors.primary
                val contentColor = when {
                    !item.enabled -> colors.onSurfaceVariant.copy(alpha = 0.4f)
                    item.selected -> selectedColor
                    else -> colors.onSurfaceVariant
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .background(
                            color = if (item.selected) {
                                colors.primary.copy(alpha = 0.16f)
                            } else {
                                Color.Transparent
                            },
                            shape = RoundedCornerShape(26.dp),
                        )
                        .clickable(
                            enabled = item.enabled,
                            onClickLabel = item.label,
                            onClick = item.onClick,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    PixelIcon(
                        glyph = item.glyph,
                        size = 23.dp,
                        color = contentColor,
                    )
                    Text(
                        text = item.label,
                        color = contentColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
