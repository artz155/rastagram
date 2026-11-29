package com.ayurust.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * One Android Telegram `.attheme` file, parsed without losing the original
 * values.
 *
 * The format is a UTF-8 text block of `key=value` lines; colour values are
 * either decimal ARGB integers or `#RRGGBB` / `#AARRGGBB` strings. A line that
 * starts with `WPS` ends the text block and every following byte is the
 * wallpaper image. `WLS=` carries a cloud wallpaper link, which is preserved but
 * never fetched: importing a theme must not touch the network.
 *
 * [entries] keeps every original pair in file order, including keys AyuRust has
 * no target for, so the export of the stored file stays byte-comparable with
 * the text block that was imported.
 */
class TelegramThemeFile(
    val name: String,
    val entries: List<Pair<String, String>>,
    /** Parsed ARGB values for the entries that were valid colours. */
    val colors: Map<String, Int>,
    /** Original `WLS` value, kept for the record; never downloaded. */
    val wallpaperLink: String?,
    /** Embedded wallpaper bytes (JPEG or PNG), when the file carries one. */
    val wallpaper: ByteArray?,
) {
    val appliedColorCount: Int get() = colors.keys.count { it in SUPPORTED_COLORS }
    val unsupportedColorCount: Int get() = colors.size - appliedColorCount

    companion object {
        /**
         * Telegram colour keys that map onto an AyuRust Material slot. Other
         * keys stay in [entries] and are reported as unsupported instead of
         * being silently dropped.
         */
        val SUPPORTED_COLORS: Set<String> = setOf(
            "windowBackgroundWhite",
            "windowBackgroundGray",
            "windowBackgroundWhiteBlackText",
            "windowBackgroundWhiteGrayText",
            "windowBackgroundWhiteGrayText2",
            "windowBackgroundWhiteBlueText",
            "windowBackgroundWhiteBlueText2",
            "windowBackgroundWhiteBlueText4",
            "windowBackgroundWhiteLinkText",
            "windowBackgroundWhiteHintText",
            "actionBarDefault",
            "actionBarDefaultTitle",
            "divider",
            "dialogBackground",
            "dialogTextBlack",
            "dialogTextGray2",
            "dialogTextBlue2",
            "chat_wallpaper",
            "chat_inBubble",
            "chat_outBubble",
            "chat_messageTextIn",
            "chat_messageTextOut",
            "chat_inTimeText",
            "chat_outTimeText",
            "chat_messageLinkIn",
            "chat_messageLinkOut",
            "chat_inReplyLine",
            "chat_outReplyLine",
            "chat_inReplyNameText",
            "chat_outReplyNameText",
            "chat_serviceBackground",
            "chat_serviceText",
            "text_RedRegular",
            "text_RedBold",
            "chat_selectedBackground",
        )
    }
}

/** A parsed theme is unusable: empty, oversized, not UTF-8 or not a map. */
class TelegramThemeException(message: String) : IllegalArgumentException(message)

/** Strict `.attheme` reader; no Android or network dependencies. */
object TelegramThemeParser {

    /** Hard input cap. Real themes are well below 100 KiB plus the wallpaper. */
    const val MAX_BYTES = 16 * 1024 * 1024

    /** Longest single key=value line accepted; longer lines are skipped. */
    const val MAX_LINE_CHARS = 4096

    /** Wallpaper images larger than this are ignored, the colours still apply. */
    const val MAX_WALLPAPER_BYTES = 8 * 1024 * 1024

    private val KEY = Regex("[A-Za-z0-9_]{1,64}")

    fun parse(bytes: ByteArray, name: String): TelegramThemeFile {
        if (bytes.isEmpty()) throw TelegramThemeException("theme file is empty")
        if (bytes.size > MAX_BYTES) throw TelegramThemeException("theme file is too large")

        val wpsStart = findWallpaperMarker(bytes)
        val textEnd = wpsStart ?: bytes.size
        val text = decodeUtf8(bytes, 0, textEnd)
        val wallpaper = wpsStart?.let { marker ->
            val imageStart = imageEnd(bytes, marker)
            val size = bytes.size - imageStart
            if (size in 1..MAX_WALLPAPER_BYTES) {
                bytes.copyOfRange(imageStart, bytes.size)
                    .takeIf(::isSupportedImage)
            } else {
                null
            }
        }

        val entries = ArrayList<Pair<String, String>>()
        val colors = LinkedHashMap<String, Int>()
        var wallpaperLink: String? = null
        for (rawLine in text.split('\n')) {
            val line = rawLine.removeSuffix("\r")
            if (line.isBlank()) continue
            if (line.startsWith("WLS=")) {
                wallpaperLink = line.substring(4).trim().takeIf { it.isNotEmpty() }
                    ?.take(2048)
                continue
            }
            if (line.startsWith("WPS")) continue
            if (line.length > MAX_LINE_CHARS) continue
            val separator = line.indexOf('=')
            if (separator <= 0) continue
            val key = line.substring(0, separator)
            if (!KEY.matches(key)) continue
            val value = line.substring(separator + 1)
            entries += key to value
            parseColor(value)?.let { colors[key] = it }
        }
        if (entries.isEmpty()) throw TelegramThemeException("theme has no key=value lines")
        return TelegramThemeFile(
            name = name,
            entries = entries,
            colors = colors,
            wallpaperLink = wallpaperLink,
            wallpaper = wallpaper,
        )
    }

    /** Byte index of the line that starts with `WPS`, or null if absent. */
    private fun findWallpaperMarker(bytes: ByteArray): Int? {
        var lineStart = 0
        while (lineStart < bytes.size) {
            if (bytes[lineStart] == 'W'.code.toByte() &&
                lineStart + 2 < bytes.size &&
                bytes[lineStart + 1] == 'P'.code.toByte() &&
                bytes[lineStart + 2] == 'S'.code.toByte()
            ) {
                return lineStart
            }
            var next = lineStart
            while (next < bytes.size && bytes[next] != '\n'.code.toByte()) next++
            if (next >= bytes.size) break
            lineStart = next + 1
        }
        return null
    }

    /** First byte after the `WPS` line; that is where the image begins. */
    private fun imageEnd(bytes: ByteArray, marker: Int): Int {
        var index = marker
        while (index < bytes.size && bytes[index] != '\n'.code.toByte()) index++
        return if (index < bytes.size) index + 1 else bytes.size
    }

    private fun decodeUtf8(bytes: ByteArray, start: Int, end: Int): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return try {
            decoder.decode(java.nio.ByteBuffer.wrap(bytes, start, end - start)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw TelegramThemeException("theme file is not valid UTF-8")
        }
    }

    private fun isSupportedImage(bytes: ByteArray): Boolean =
        (bytes.size > 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()) ||
            (bytes.size > 8 &&
                bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte())

    /** `#RRGGBB`, `#AARRGGBB` or a signed decimal ARGB integer. */
    fun parseColor(value: String): Int? {
        val text = value.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("#")) {
            val hex = text.substring(1)
            if (hex.length != 6 && hex.length != 8) return null
            if (!hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
            val parsed = hex.toLongOrNull(16) ?: return null
            return if (hex.length == 6) {
                (0xFF000000L or parsed).toInt()
            } else {
                parsed.toInt()
            }
        }
        return text.toLongOrNull()?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
    }
}

/**
 * Material colours derived from one imported file, plus the honesty counters
 * shown in Settings: how many keys were applied and how many had no target.
 */
class TelegramThemePalette(
    val dark: Boolean,
    val scheme: ColorScheme,
    val appliedKeys: Int,
    val unsupportedKeys: Int,
)

/**
 * Builds a palette from the imported values only: recognised keys win over the
 * built-in ones, and every other slot keeps its previous value. The base scheme
 * supplies the untouched slots, so the result never turns into a half-empty
 * theme.
 */
fun TelegramThemeFile.toPalette(light: ColorScheme, darkBase: ColorScheme): TelegramThemePalette {
    val isDark = detectDark() ?: false
    val base = if (isDark) darkBase else light
    val values = colors
    val applied = HashSet<String>()
    fun pick(vararg keys: String): Color? {
        for (key in keys) {
            val argb = values[key] ?: continue
            applied += key
            return Color(argb)
        }
        return null
    }
    val background = pick("windowBackgroundWhite", "windowBackgroundGray", "dialogBackground")
    val onBackground = pick(
        "windowBackgroundWhiteBlackText",
        "dialogTextBlack",
        "chat_messageTextIn",
    )
    val hint = pick("windowBackgroundWhiteGrayText", "windowBackgroundWhiteGrayText2", "dialogTextGray2")
    val accent = pick(
        "windowBackgroundWhiteBlueText4",
        "dialogTextBlue2",
        "windowBackgroundWhiteBlueText",
        "windowBackgroundWhiteBlueText2",
        "windowBackgroundWhiteLinkText",
    )
    val divider = pick("divider")
    val header = pick("actionBarDefault")
    val inBubble = pick("chat_inBubble", "dialogBackground")
    val outBubble = pick("chat_outBubble")
    val inText = pick("chat_messageTextIn", "windowBackgroundWhiteBlackText")
    val outText = pick("chat_messageTextOut")
    val inMeta = pick("chat_inTimeText", "windowBackgroundWhiteGrayText")
    val link = pick("chat_messageLinkIn", "chat_messageLinkOut", "windowBackgroundWhiteLinkText")
    val replyLine = pick("chat_inReplyLine", "chat_outReplyLine")
    val service = pick("chat_serviceBackground")
    val error = pick("text_RedRegular", "text_RedBold")

    val scheme = base.copy(
        background = background ?: base.background,
        surface = background ?: base.surface,
        surfaceContainerLowest = background ?: base.surfaceContainerLowest,
        surfaceContainerLow = header ?: background ?: base.surfaceContainerLow,
        surfaceContainer = header ?: background ?: base.surfaceContainer,
        surfaceContainerHigh = header ?: base.surfaceContainerHigh,
        onBackground = onBackground ?: base.onBackground,
        onSurface = inText ?: onBackground ?: base.onSurface,
        onSurfaceVariant = hint ?: inMeta ?: base.onSurfaceVariant,
        primary = accent ?: link ?: base.primary,
        surfaceTint = accent ?: link ?: base.surfaceTint,
        outline = divider ?: base.outline,
        outlineVariant = divider ?: replyLine ?: base.outlineVariant,
        secondaryContainer = outBubble ?: base.secondaryContainer,
        onSecondaryContainer = outText ?: base.onSecondaryContainer,
        primaryContainer = outBubble ?: base.primaryContainer,
        onPrimaryContainer = outText ?: base.onPrimaryContainer,
        surfaceVariant = inBubble ?: service ?: base.surfaceVariant,
        error = error ?: base.error,
    )
    // Time stamps and reply names sit on the bubble fill, not on the surface, so
    // they keep the derived values from the bubble colours above.
    return TelegramThemePalette(
        dark = isDark,
        scheme = scheme,
        appliedKeys = applied.size,
        unsupportedKeys = colors.size - applied.size,
    )
}

/**
 * Telegram does not mark a theme as light or dark; the canvas colour decides.
 * A missing canvas falls back to the chat wallpaper, then to the sidebar tone.
 */
private fun TelegramThemeFile.detectDark(): Boolean? {
    val keys = listOf("windowBackgroundWhite", "chat_wallpaper", "actionBarDefault", "dialogBackground")
    for (key in keys) {
        val argb = colors[key] ?: continue
        return Color(argb).luminance() < 0.35f
    }
    return null
}
