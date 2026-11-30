package com.ayurust.feature.chats

import com.ayurust.data.model.Sticker

/**
 * Compact on-device mirror of the recent sticker list. The server remains the
 * source of truth, but the picker can paint known stickers on the first frame
 * and while offline instead of waiting for `messages.getRecentStickers`.
 */
object StickerListCache {

    const val KEY = "stickers.recent.cache"
    private const val MAX_ENTRIES = 80
    private const val SEPARATOR = '\t'

    fun encode(stickers: List<Sticker>): String =
        stickers.take(MAX_ENTRIES).joinToString("\n") { sticker ->
            listOf(
                sticker.id.toString(),
                escape(sticker.emoji),
                escape(sticker.mimeType),
                if (sticker.animated) "1" else "0",
            ).joinToString(SEPARATOR.toString())
        }

    fun decode(raw: String?): List<Sticker> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val parts = line.split(SEPARATOR)
            if (parts.size != 4) return@mapNotNull null
            val id = parts[0].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            Sticker(
                id = id,
                emoji = unescape(parts[1]),
                mimeType = unescape(parts[2]),
                animated = parts[3] == "1",
            )
        }.distinctBy { it.id }.take(MAX_ENTRIES).toList()
    }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")

    private fun unescape(value: String): String = buildString(value.length) {
        var index = 0
        while (index < value.length) {
            val character = value[index++]
            if (character == '\\' && index < value.length) {
                when (val escaped = value[index++]) {
                    't' -> append('\t')
                    'n' -> append('\n')
                    '\\' -> append('\\')
                    else -> append(escaped)
                }
            } else {
                append(character)
            }
        }
    }
}
