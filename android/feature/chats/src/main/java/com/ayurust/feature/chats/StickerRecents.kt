package com.ayurust.feature.chats

import com.ayurust.data.model.Sticker

/**
 * One sticker the user sent from the panel recently.
 *
 * [filePath] points into the sticker preview cache while that file still exists;
 * a blank path means the preview was never downloaded and the row falls back to
 * [emoji]. [usedAt] is epoch millis, kept so a stored list can be inspected and
 * sorted without relying on line order alone.
 */
data class RecentSticker(
    val id: Long,
    val emoji: String,
    val filePath: String,
    val usedAt: Long,
) {
    /** The send path only needs the id, so the preview metadata can stay empty. */
    fun toSticker(): Sticker = Sticker(id = id, emoji = emoji, mimeType = "", animated = false)
}

/**
 * Recently sent stickers, newest first, persisted in the core settings KV.
 *
 * The format is one tab-separated record per line (`id`, `usedAt`, `emoji`,
 * `filePath`) with backslash escaping inside the free-form fields, so a line
 * break in an emoji or a tab in a path cannot split a record. [parse] ignores
 * unusable lines instead of failing the whole row, drops duplicate ids keeping
 * the first (newest) record, and caps the list at [MAX].
 */
object StickerRecents {

    const val KEY = "stickers.recent"
    const val MAX = 20

    /** Moves [sticker] to the front; an existing entry with the same id is replaced. */
    fun add(current: List<RecentSticker>, sticker: RecentSticker): List<RecentSticker> {
        val clean = normalize(current)
        if (sticker.id <= 0L) return clean
        val entry = normalize(sticker)
        return (listOf(entry) + clean.filterNot { it.id == entry.id }).take(MAX)
    }

    /** Drops the entry with [id]; a missing id leaves the list unchanged. */
    fun remove(current: List<RecentSticker>, id: Long): List<RecentSticker> =
        normalize(current).filterNot { it.id == id }

    /**
     * Drops entries whose cached preview is gone. [fileExists] is queried only
     * for non-blank paths, so an emoji-only entry survives.
     */
    fun prune(
        current: List<RecentSticker>,
        fileExists: (String) -> Boolean,
    ): List<RecentSticker> =
        normalize(current).filter { it.filePath.isBlank() || fileExists(it.filePath) }

    fun parse(raw: String?): List<RecentSticker> {
        if (raw.isNullOrBlank()) return emptyList()
        val entries = ArrayList<RecentSticker>()
        val seen = HashSet<Long>()
        for (line in raw.split('\n')) {
            val record = line.trimEnd('\r')
            if (record.isBlank()) continue
            val fields = record.split('\t', limit = 4)
            if (fields.size < 2) continue
            val id = fields[0].trim().toLongOrNull() ?: continue
            if (id <= 0L) continue
            if (!seen.add(id)) continue
            entries += RecentSticker(
                id = id,
                emoji = unescape(fields.getOrElse(2) { "" }),
                filePath = unescape(fields.getOrElse(3) { "" }),
                usedAt = fields[1].trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            )
            // Everything past the cap is unreachable anyway.
            if (entries.size >= MAX) break
        }
        return normalize(entries)
    }

    fun encode(entries: List<RecentSticker>): String =
        normalize(entries).joinToString("\n") { entry ->
            buildString {
                append(entry.id)
                append('\t')
                append(entry.usedAt)
                append('\t')
                append(escape(entry.emoji))
                append('\t')
                append(escape(entry.filePath))
            }
        }

    /** Trims free-form fields, drops invalid ids and duplicate rows, applies the cap. */
    private fun normalize(entries: List<RecentSticker>): List<RecentSticker> {
        val seen = HashSet<Long>(entries.size)
        val result = ArrayList<RecentSticker>(minOf(entries.size, MAX))
        for (entry in entries) {
            if (result.size >= MAX) break
            if (entry.id <= 0L) continue
            if (!seen.add(entry.id)) continue
            result += RecentSticker(
                id = entry.id,
                emoji = entry.emoji.trim(),
                filePath = entry.filePath.trim(),
                usedAt = entry.usedAt.coerceAtLeast(0L),
            )
        }
        return result
    }

    private fun normalize(entry: RecentSticker): RecentSticker = RecentSticker(
        id = entry.id,
        emoji = entry.emoji.trim(),
        filePath = entry.filePath.trim(),
        usedAt = entry.usedAt.coerceAtLeast(0L),
    )

    private fun escape(value: String): String {
        if (value.none { it == '\\' || it == '\t' || it == '\n' || it == '\r' }) return value
        return buildString(value.length + 8) {
            value.forEach { char ->
                when (char) {
                    '\\' -> append("\\\\")
                    '\t' -> append("\\t")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    else -> append(char)
                }
            }
        }
    }

    private fun unescape(value: String): String {
        if ('\\' !in value) return value
        return buildString(value.length) {
            var index = 0
            while (index < value.length) {
                val char = value[index]
                if (char != '\\' || index == value.length - 1) {
                    append(char)
                    index++
                    continue
                }
                when (val next = value[index + 1]) {
                    '\\' -> append('\\')
                    't' -> append('\t')
                    'n' -> append('\n')
                    'r' -> append('\r')
                    // Unknown escape: keep the payload instead of dropping it.
                    else -> append(next)
                }
                index += 2
            }
        }
    }
}
