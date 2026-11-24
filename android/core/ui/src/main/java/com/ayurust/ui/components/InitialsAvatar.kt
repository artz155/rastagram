package com.ayurust.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Avatar without image loading: solid colour plus initials. No network request,
 * no bitmap allocation — the chat list stays allocation-free while scrolling.
 */
@Composable
fun InitialsAvatar(
    title: String,
    color: Int,
    size: Dp = 54.dp,
    modifier: Modifier = Modifier,
) {
    val base = Color(color)
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(base.copy(alpha = 0.95f), base.copy(alpha = 0.75f)),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials(title),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = (size.value * 0.36f).sp,
            style = MaterialTheme.typography.titleMedium,
        )
    }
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
