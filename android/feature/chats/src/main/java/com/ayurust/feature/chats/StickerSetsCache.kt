package com.ayurust.feature.chats

import com.ayurust.data.model.StickerSet

/**
 * Compact mirror of installed sticker sets. The server list is still fetched
 * when the manager opens, but a cached copy paints immediately and keeps the
 * manager usable offline.
 */
object StickerSetsCache {

    const val KEY = "stickers.sets.cache"
    private const val MAX_SETS = 80
    private const val SEP = '\t'

    fun encode(sets: List<StickerSet>): String =
        sets.take(MAX_SETS).joinToString("\n") { set ->
            listOf(
                set.id.toString(),
                set.accessHash.toString(),
                escape(set.title),
                set.count.coerceAtLeast(0).toString(),
                if (set.hasThumb) "1" else "0",
                if (set.archived) "1" else "0",
            ).joinToString(SEP.toString())
        }

    fun decode(raw: String?): List<StickerSet> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val parts = line.split(SEP)
            if (parts.size != 6) return@mapNotNull null
            val id = parts[0].toULongOrNull()?.takeIf { it > 0uL } ?: return@mapNotNull null
            val accessHash = parts[1].toLongOrNull() ?: return@mapNotNull null
            StickerSet(
                id = id,
                accessHash = accessHash,
                title = unescape(parts[2]),
                count = parts[3].toIntOrNull()?.coerceAtLeast(0) ?: 0,
                hasThumb = parts[4] == "1",
                archived = parts[5] == "1",
            )
        }.distinctBy { it.id }.take(MAX_SETS).toList()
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
