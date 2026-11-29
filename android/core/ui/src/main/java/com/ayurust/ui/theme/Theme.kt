package com.ayurust.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Telegram-style light palette: blue accent, white surfaces, cool grey
 * separators and a neutral grey for secondary text. Surface container tones are
 * deliberately narrow so the chat list reads as one flat sheet instead of a
 * stack of elevated cards.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF3390EC),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDDEBFA),
    onPrimaryContainer = Color(0xFF082A4A),
    inversePrimary = Color(0xFF9CCBF8),
    secondary = Color(0xFF3E8E5A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDF2E5),
    onSecondaryContainer = Color(0xFF0C2E1B),
    tertiary = Color(0xFFD9564F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFBE2E0),
    onTertiaryContainer = Color(0xFF4A1210),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0F1419),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F1419),
    surfaceVariant = Color(0xFFF2F5F8),
    onSurfaceVariant = Color(0xFF5A6875),
    surfaceTint = Color(0xFF3390EC),
    inverseSurface = Color(0xFF22303C),
    inverseOnSurface = Color(0xFFF0F4F7),
    error = Color(0xFFCC3A34),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFCE8E7),
    onErrorContainer = Color(0xFF55120F),
    outline = Color(0xFFC3CED8),
    outlineVariant = Color(0xFFE6EBEF),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE8EDF1),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFB),
    surfaceContainer = Color(0xFFF3F6F8),
    surfaceContainerHigh = Color(0xFFEDF1F4),
    surfaceContainerHighest = Color(0xFFE7ECF0),
)

/**
 * Telegram night palette: deep blue-black canvas, slightly lifted list surface
 * and desaturated blue accent that keeps 4.5:1 contrast on both tones.
 */
private val DarkColors = darkColorScheme(
    primary = Color(0xFF66B8F5),
    onPrimary = Color(0xFF06243F),
    primaryContainer = Color(0xFF163C5C),
    onPrimaryContainer = Color(0xFFD6E9FB),
    inversePrimary = Color(0xFF2B6C9E),
    secondary = Color(0xFF7DD3A3),
    onSecondary = Color(0xFF072A16),
    secondaryContainer = Color(0xFF1B3A2A),
    onSecondaryContainer = Color(0xFFD8F3E3),
    tertiary = Color(0xFFFF8E86),
    onTertiary = Color(0xFF3C0D0A),
    tertiaryContainer = Color(0xFF4E1A17),
    onTertiaryContainer = Color(0xFFFFDAD6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F7),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF2F2F7),
    surfaceVariant = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFF8E8E93),
    surfaceTint = Color(0xFF66B8F5),
    inverseSurface = Color(0xFFF2F2F7),
    inverseOnSurface = Color(0xFF1C1C1E),
    error = Color(0xFFFF453A),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5C1A17),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF3A3A3C),
    outlineVariant = Color(0xFF2C2C2E),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF1C1C1E),
    surfaceDim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF050505),
    surfaceContainerLow = Color(0xFF0C0C0D),
    surfaceContainer = Color(0xFF141416),
    surfaceContainerHigh = Color(0xFF1C1C1E),
    surfaceContainerHighest = Color(0xFF242426),
)

/**
 * Palette for an imported `.attheme`, built on top of the built-in schemes so
 * slots the file does not define keep sensible values.
 */
fun telegramThemePalette(theme: TelegramThemeFile): TelegramThemePalette =
    theme.toPalette(LightColors, DarkColors)

/**
 * Compact scale tuned for a messenger: dense metadata at 11-13sp, 16sp chat
 * titles and a 22sp screen title. Only the styles the app actually uses are
 * overridden; the rest keep the Material 3 defaults.
 */
private val AyuTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.15.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.15.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.1.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp,
    ),
)

/**
 * Base typography with every style switched to the user's font. Sizes, weights,
 * line heights and letter spacing stay exactly as the built-in scale defines
 * them, so a custom font only changes the typeface.
 */
private fun Typography.withFontFamily(fontFamily: FontFamily): Typography = Typography(
    displayLarge = displayLarge.copy(fontFamily = fontFamily),
    displayMedium = displayMedium.copy(fontFamily = fontFamily),
    displaySmall = displaySmall.copy(fontFamily = fontFamily),
    headlineLarge = headlineLarge.copy(fontFamily = fontFamily),
    headlineMedium = headlineMedium.copy(fontFamily = fontFamily),
    headlineSmall = headlineSmall.copy(fontFamily = fontFamily),
    titleLarge = titleLarge.copy(fontFamily = fontFamily),
    titleMedium = titleMedium.copy(fontFamily = fontFamily),
    titleSmall = titleSmall.copy(fontFamily = fontFamily),
    bodyLarge = bodyLarge.copy(fontFamily = fontFamily),
    bodyMedium = bodyMedium.copy(fontFamily = fontFamily),
    bodySmall = bodySmall.copy(fontFamily = fontFamily),
    labelLarge = labelLarge.copy(fontFamily = fontFamily),
    labelMedium = labelMedium.copy(fontFamily = fontFamily),
    labelSmall = labelSmall.copy(fontFamily = fontFamily),
)

/**
 * Accent palettes for chat bubbles, links and selected controls. Containers and
 * "on" colours are derived from the primary so a new swatch needs one value per
 * theme only.
 */
enum class AyuAccent(val light: Color, val dark: Color) {
    BLUE(Color(0xFF3390EC), Color(0xFF66B8F5)),
    GREEN(Color(0xFF3E9E63), Color(0xFF7DD3A3)),
    PURPLE(Color(0xFF8A63D2), Color(0xFFB79CE8)),
    ORANGE(Color(0xFFE07B39), Color(0xFFF2A96B)),
    PINK(Color(0xFFD24B8A), Color(0xFFF08CBB)),
    RED(Color(0xFFE53935), Color(0xFFFF5A52)),
    TEAL(Color(0xFF2E9E9E), Color(0xFF6FD0CF)),
}

/**
 * Deliberately no dynamic colour by default: wallpaper-derived palettes make
 * screenshots and benchmark comparisons unstable, and cost a wallpaper query.
 *
 * [textScale] is a user multiplier on top of the system font scale, so chat and
 * interface text can be resized without editing every screen's typography.
 *
 * [importedTheme] replaces the built-in palette with the colours of a Telegram
 * `.attheme` file; its own light/dark detection wins over [darkTheme] so the
 * canvas the author picked stays intact.
 *
 * [fontFamily] replaces the typeface of every typography style when the user
 * picked a custom font; null keeps the platform font.
 */
@Composable
fun AyuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    textScale: Float = 1f,
    accent: AyuAccent = AyuAccent.RED,
    importedTheme: TelegramThemePalette? = null,
    fontFamily: FontFamily? = null,
    content: @Composable () -> Unit,
) {
    val base = importedTheme?.scheme ?: if (darkTheme) DarkColors else LightColors
    val colors = if (importedTheme != null || accent == AyuAccent.BLUE) {
        base
    } else {
        val primary = if (darkTheme) accent.dark else accent.light
        base.copy(
            primary = primary,
            primaryContainer = if (darkTheme) {
                lerp(primary, base.background, 0.72f)
            } else {
                lerp(primary, Color.White, 0.86f)
            },
            onPrimaryContainer = if (darkTheme) {
                lerp(primary, Color.White, 0.62f)
            } else {
                lerp(primary, Color.Black, 0.55f)
            },
            inversePrimary = if (darkTheme) {
                lerp(primary, Color.Black, 0.35f)
            } else {
                lerp(primary, Color.White, 0.4f)
            },
            surfaceTint = primary,
        )
    }
    val view = LocalView.current
    val typography = remember(fontFamily) {
        fontFamily?.let { family -> AyuTypography.withFontFamily(family) } ?: AyuTypography
    }
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars =
                !(importedTheme?.dark ?: darkTheme)
        }
    }
    MaterialTheme(
        colorScheme = colors,
        typography = typography,
    ) {
        if (textScale == 1f) {
            content()
        } else {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = density.density,
                    fontScale = density.fontScale * textScale,
                ),
            ) {
                content()
            }
        }
    }
}
