package com.ayurust.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Telegram-style fallback palette used when a chat carries no colour yet.
 * Kept local to the avatar so callers do not need to know about it.
 */
private val FallbackAvatarColors = intArrayOf(
    0xFF3390EC.toInt(),
    0xFF5EA85C.toInt(),
    0xFFE0913C.toInt(),
    0xFFD95B5B.toInt(),
    0xFF8C6CC4.toInt(),
    0xFF3AA6A0.toInt(),
    0xFFC96AA8.toInt(),
    0xFF5B7FA8.toInt(),
)

/**
 * Avatar without image loading: a soft diagonal gradient plus initials. No
 * network request and no bitmap allocation — the chat list stays light while
 * scrolling. A missing colour falls back to a stable per-title colour so the
 * list never shows transparent circles.
 */
@Composable
fun InitialsAvatar(
    title: String,
    color: Int,
    size: Dp = 54.dp,
    shape: Shape = CircleShape,
    modifier: Modifier = Modifier,
) {
    val base = avatarColor(color, title)
    val top = remember(base) { lerp(base, Color.White, 0.18f) }
    val bottom = remember(base) { lerp(base, Color.Black, 0.12f) }
    val background = remember(top, base, bottom) {
        Brush.linearGradient(colors = listOf(top, base, bottom))
    }
    val label = remember(title) { initials(title) }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(background)
            .border(
                width = 0.5.dp,
                color = Color.White.copy(alpha = 0.12f),
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = (size.value * 0.36f).sp,
            lineHeight = (size.value * 0.42f).sp,
            maxLines = 1,
        )
    }
}

/**
 * Resolves the persisted ARGB colour, rejecting fully transparent values (for
 * example `0` from an unfinished row) in favour of the fallback palette.
 */
private fun avatarColor(color: Int, title: String): Color {
    val parsed = Color(color)
    if (parsed.alpha > 0f) return parsed
    val index = Math.floorMod(title.hashCode(), FallbackAvatarColors.size)
    return Color(FallbackAvatarColors[index])
}

/**
 * One or two initials that handle surrogate pairs (emoji) safely.
 */
fun initials(title: String): String {
    val trimmed = title.trim()
    if (trimmed.isEmpty()) return "#"
    val words = trimmed.split(' ', '\u00A0').filter { it.isNotEmpty() }
    return if (words.size >= 2) {
        (codePointText(words[0]) + codePointText(words[1])).uppercase()
    } else {
        codePointText(trimmed).uppercase()
    }
}

private fun codePointText(value: String): String {
    val codePoint = value.codePointAt(0)
    return String(Character.toChars(codePoint))
}
