package com.ayurust.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline contract of the Android `.attheme` reader. Fixtures are synthetic
 * key=value documents; no Telegram account, file from another app or network
 * request is involved.
 */
class TelegramThemeParserTest {

    private fun parse(text: String, name: String = "Fixture") =
        TelegramThemeParser.parse(text.toByteArray(Charsets.UTF_8), name)

    @Test
    fun parsesSignedIntegersAndHexColors() {
        val theme = parse(
            """
            windowBackgroundWhite=#ffffffff
            chat_outBubble=-13210449
            chat_inBubble=#FFEFF3F7
            custom_key=anything
            """.trimIndent() + "\n",
        )
        assertEquals(0xFFFFFFFF.toInt(), theme.colors["windowBackgroundWhite"])
        assertEquals(-13210449, theme.colors["chat_outBubble"])
        assertEquals(0xFFEFF3F7.toInt(), theme.colors["chat_inBubble"])
        // Unknown keys are kept verbatim and never parsed as colours.
        assertEquals("anything", theme.entries.toMap()["custom_key"])
        assertFalse(theme.colors.containsKey("custom_key"))
    }

    @Test
    fun preservesEveryEntryInFileOrder() {
        val theme = parse("a=1\nb=#fff\nc=\n")
        assertEquals(listOf("a" to "1", "b" to "#fff", "c" to ""), theme.entries)
        // `#fff` is a 3-digit shorthand that Telegram's parser rejects too.
        assertNull(theme.colors["b"])
    }

    @Test
    fun countsSupportedAndUnsupportedColours() {
        val theme = parse(
            """
            windowBackgroundWhite=#ffffffff
            chat_inBubble=#fff2f5f8
            chat_outBubble=#ffe1f0d9
            kind_of_blue=-10177041
            not_a_colour=hello
            """.trimIndent() + "\n",
        )
        assertEquals(3, theme.appliedColorCount)
        // The parsed but unmapped key counts as unsupported; the non-colour does not.
        assertEquals(1, theme.unsupportedColorCount)
        assertEquals(4, theme.colors.size)
    }

    @Test
    fun readsWallpaperLinkWithoutTouchingTheNetwork() {
        val theme = parse("windowBackgroundWhite=-1\nWLS=https://example.test/paper.jpg\n")
        assertEquals("https://example.test/paper.jpg", theme.wallpaperLink)
        assertNull(theme.wallpaper)
    }

    @Test
    fun extractsTheEmbeddedWallpaperAfterTheWpsMarker() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x11, 0x22)
        val bytes = "windowBackgroundWhite=-1\nWPS\n".toByteArray(Charsets.UTF_8) + jpeg
        val theme = TelegramThemeParser.parse(bytes, "Wallpaper")
        assertEquals(0xFFFFFFFF.toInt(), theme.colors["windowBackgroundWhite"])
        assertTrue(theme.wallpaper!!.contentEquals(jpeg))
    }

    @Test
    fun rejectsNonImageBytesAfterTheMarker() {
        val bytes = "windowBackgroundWhite=-1\nWPS\n".toByteArray(Charsets.UTF_8) +
            "not an image".toByteArray(Charsets.UTF_8)
        assertNull(TelegramThemeParser.parse(bytes, "Junk").wallpaper)
    }

    @Test
    fun rejectsEmptyOversizedAndNonUtf8Input() {
        assertThrows { TelegramThemeParser.parse(ByteArray(0), "empty") }
        assertThrows {
            TelegramThemeParser.parse(
                ByteArray(TelegramThemeParser.MAX_BYTES + 1) { 'a'.code.toByte() },
                "huge",
            )
        }
        val invalid = byteArrayOf(0xC3.toByte(), 0x28, '='.code.toByte(), '1'.code.toByte())
        assertThrows { TelegramThemeParser.parse(invalid, "bad-utf8") }
        assertThrows { TelegramThemeParser.parse("no separator here\n".toByteArray(), "no-map") }
    }

    @Test
    fun skipsOverlongLinesButKeepsTheRest() {
        val long = "windowBackgroundWhite=" + "1".repeat(TelegramThemeParser.MAX_LINE_CHARS)
        val theme = parse(long + "\nchat_inBubble=-1\n")
        assertEquals(setOf("chat_inBubble"), theme.colors.keys)
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (_: TelegramThemeException) {
            return
        }
        throw AssertionError("expected TelegramThemeException")
    }
}

/** Mapping checks against representative light and dark Telegram palettes. */
class TelegramThemePaletteTest {

    private val light = lightColorScheme()
    private val dark = darkColorScheme()

    @Test
    fun lightThemeOverridesSurfaceAccentAndInBubble() {
        val theme = TelegramThemeParser.parse(
            """
            windowBackgroundWhite=#ffffffff
            windowBackgroundWhiteBlackText=#ff0f1419
            windowBackgroundWhiteBlueText4=#ff3390ec
            chat_inBubble=#fff2f5f8
            chat_outBubble=#ffe1f0d9
            chat_messageTextOut=#ff082a4a
            """.trimIndent().toByteArray(),
            "Light",
        )
        val palette = theme.toPalette(light, dark)
        assertFalse(palette.dark)
        assertEquals(Color(0xFFFFFFFF), palette.scheme.surface)
        assertEquals(Color(0xFF3390EC), palette.scheme.primary)
        assertEquals(Color(0xFFF2F5F8), palette.scheme.surfaceVariant)
        assertEquals(Color(0xFFE1F0D9), palette.scheme.secondaryContainer)
        assertEquals(Color(0xFF082A4A), palette.scheme.onSecondaryContainer)
        assertEquals(0, palette.unsupportedKeys)
    }

    @Test
    fun darkThemeIsDetectedFromTheCanvasAndFillsPrimaryContainer() {
        val theme = TelegramThemeParser.parse(
            """
            windowBackgroundWhite=#ff0e1621
            chat_outBubble=#ff1e2c3a
            chat_messageTextOut=#ffffffff
            chat_inBubble=#ff17212b
            """.trimIndent().toByteArray(),
            "Dark",
        )
        val palette = theme.toPalette(light, dark)
        assertTrue(palette.dark)
        assertEquals(Color(0xFF0E1621), palette.scheme.background)
        assertEquals(Color(0xFF1E2C3A), palette.scheme.primaryContainer)
        assertEquals(Color(0xFFFFFFFF), palette.scheme.onPrimaryContainer)
        assertEquals(Color(0xFF17212B), palette.scheme.surfaceVariant)
    }

    @Test
    fun missingKeysKeepTheBasePalette() {
        val theme = TelegramThemeParser.parse("windowBackgroundWhite=#ff101010\n".toByteArray(), "Sparse")
        val palette = theme.toPalette(light, dark)
        // The canvas is dark, so the dark base supplies every untouched slot.
        assertEquals(dark.primary, palette.scheme.primary)
        assertEquals(dark.error, palette.scheme.error)
        assertTrue(palette.dark)
    }
}
