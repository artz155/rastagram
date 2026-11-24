package com.ayurust.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LightColors = lightColorScheme(
    primary = Color(0xFF3390EC),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7E9FB),
    onPrimaryContainer = Color(0xFF06243F),
    secondary = Color(0xFF3E8E5A),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0F1419),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F1419),
    surfaceVariant = Color(0xFFF1F4F7),
    onSurfaceVariant = Color(0xFF5C6B78),
    outlineVariant = Color(0xFFE3E8ED),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF5EB5F7),
    onPrimary = Color(0xFF04223B),
    primaryContainer = Color(0xFF123A5A),
    onPrimaryContainer = Color(0xFFCFE8FF),
    secondary = Color(0xFF7ED0A0),
    background = Color(0xFF0E1621),
    onBackground = Color(0xFFE7EDF3),
    surface = Color(0xFF17212B),
    onSurface = Color(0xFFE7EDF3),
    surfaceVariant = Color(0xFF1F2B38),
    onSurfaceVariant = Color(0xFF9FB0C0),
    outlineVariant = Color(0xFF263442),
    error = Color(0xFFF2B8B5),
)

/**
 * Deliberately no dynamic colour by default: wallpaper-derived palettes make
 * screenshots and benchmark comparisons unstable, and cost a wallpaper query.
 */
@Composable
fun AyuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }
    MaterialTheme(
        colorScheme = colors,
        typography = Typography(),
        content = content,
    )
}
