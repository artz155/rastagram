package com.ayurust.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The small blocky glyph set used by the AyuGram-style chrome.
 *
 * Each glyph is a 7×7 bitmap; cells are drawn with a small gap so the icon reads
 * as pixels rather than a smooth Material symbol. Patterns are intentionally
 * local to the UI and carry no network or platform meaning.
 */
enum class PixelGlyph {
    MENU,
    SEARCH,
    MORE,
    CHATS,
    SETTINGS,
    PROFILE,
    CAMERA,
    EDIT,
    SHIELD,
    SUN,
    ARCHIVE,
    GROUP,
    SAVED,
    PLUGINS,
    QR,
    GLOBE,
    FEED,
    PHONE,
    AT,
    CALENDAR,
    MUSIC,
    STAR,
}

@Composable
fun PixelIcon(
    glyph: PixelGlyph,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    color: Color = Color.Unspecified,
) {
    val tint = if (color == Color.Unspecified) {
        androidx.compose.material3.MaterialTheme.colorScheme.onSurface
    } else {
        color
    }
    val pattern = patternFor(glyph)
    Canvas(modifier = modifier.size(size)) {
        val rows = pattern.size
        val columns = pattern.first().length
        val cell = this.size.minDimension / columns
        val gap = cell * 0.16f
        val radius = CornerRadius(cell * 0.18f, cell * 0.18f)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                if (pattern[row][column] != '1') continue
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(column * cell + gap / 2f, row * cell + gap / 2f),
                    size = Size(cell - gap, cell - gap),
                    cornerRadius = radius,
                )
            }
        }
    }
}

private fun patternFor(glyph: PixelGlyph): List<String> = when (glyph) {
    PixelGlyph.MENU -> listOf(
        "1111111",
        ".......",
        "1111111",
        ".......",
        "1111111",
        ".......",
        ".......",
    )
    PixelGlyph.SEARCH -> listOf(
        ".1111..",
        "1....1.",
        "1....1.",
        ".1111..",
        "....11.",
        ".....11",
        "......1",
    )
    PixelGlyph.MORE -> listOf(
        "..111..",
        "..111..",
        ".......",
        "..111..",
        "..111..",
        ".......",
        "..111..",
    )
    PixelGlyph.CHATS -> listOf(
        ".11111.",
        "1.....1",
        "1.....1",
        "1.....1",
        "1.....1",
        ".11111.",
        "..1....",
    )
    PixelGlyph.SETTINGS -> listOf(
        "..111..",
        ".11111.",
        "111.111",
        "11...11",
        "111.111",
        ".11111.",
        "..111..",
    )
    PixelGlyph.PROFILE -> listOf(
        "..111..",
        ".11111.",
        "..111..",
        ".......",
        ".11111.",
        "1111111",
        "1111111",
    )
    PixelGlyph.CAMERA -> listOf(
        "..111..",
        ".11111.",
        "1111111",
        "1.111.1",
        "1.111.1",
        "1111111",
        ".11111.",
    )
    PixelGlyph.EDIT -> listOf(
        "....111",
        "...1111",
        "..1111.",
        ".1111..",
        "1111...",
        "111....",
        "11.....",
    )
    PixelGlyph.SHIELD -> listOf(
        "1111111",
        "1.....1",
        "1.....1",
        "1111111",
        ".11111.",
        "..111..",
        "...1...",
    )
    PixelGlyph.SUN -> listOf(
        "...1...",
        ".1...1.",
        "..111..",
        "1111111",
        "..111..",
        ".1...1.",
        "...1...",
    )
    PixelGlyph.ARCHIVE -> listOf(
        "1111111",
        "1.....1",
        "1111111",
        ".1...1.",
        ".1...1.",
        "..111..",
        ".......",
    )
    PixelGlyph.GROUP -> listOf(
        ".111111",
        "1......",
        "1.111..",
        "1.1....",
        "1.111..",
        "1......",
        ".111111",
    )
    PixelGlyph.SAVED -> listOf(
        "1111111",
        "1.....1",
        "1.....1",
        "1.....1",
        "1.....1",
        "1.....1",
        "1111111",
    )
    PixelGlyph.PLUGINS -> listOf(
        "111.111",
        "111.111",
        ".......",
        "1111111",
        "1111111",
        ".......",
        "111.111",
    )
    PixelGlyph.QR -> listOf(
        "111...1",
        "1.1...1",
        "111.111",
        "..1....",
        "1.1.111",
        "1...1.1",
        "111.111",
    )
    PixelGlyph.GLOBE -> listOf(
        "..111..",
        ".1...1.",
        "1..1..1",
        "1.111.1",
        "1..1..1",
        ".1...1.",
        "..111..",
    )
    PixelGlyph.FEED -> listOf(
        "1111111",
        "1.....1",
        "1.111.1",
        "1.....1",
        "1.111.1",
        "1.....1",
        "1111111",
    )
    PixelGlyph.PHONE -> listOf(
        ".1111..",
        "111111.",
        "11.1111",
        "..1111.",
        "..111..",
        ".111...",
        "111....",
    )
    PixelGlyph.AT -> listOf(
        "..111..",
        ".1...1.",
        "1..1..1",
        "1.1..11",
        "1..1...",
        ".1...1.",
        "..111..",
    )
    PixelGlyph.CALENDAR -> listOf(
        ".1...1.",
        "1111111",
        "1.....1",
        "1.111.1",
        "1.....1",
        "1.1.1.1",
        "1111111",
    )
    PixelGlyph.MUSIC -> listOf(
        "...1111",
        "...1..1",
        "...1..1",
        "...1..1",
        ".111..1",
        "1111.11",
        ".11..11",
    )
    PixelGlyph.STAR -> listOf(
        "...1...",
        "..111..",
        "1111111",
        ".11111.",
        "..111..",
        ".11.11.",
        "11...11",
    )
}
