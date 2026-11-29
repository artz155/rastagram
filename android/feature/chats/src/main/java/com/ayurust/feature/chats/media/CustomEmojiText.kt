package com.ayurust.feature.chats.media

import com.ayurust.data.model.EntityKind
import com.ayurust.data.model.TextEntity

/**
 * One custom-emoji range whose image is already on disk.
 *
 * Telegram sends custom emoji as a normal character range plus the id of a
 * document; the text itself is still a fallback emoji, so when no image is
 * available the bubble simply keeps that character.
 */
internal data class CustomEmojiPlacement(
    val start: Int,
    val end: Int,
    val documentId: Long,
    val path: String,
) {
    /** Stable key for `AnnotatedString.appendInlineContent`. */
    val placeholderId: String get() = "ce:$documentId:$start"
}

/**
 * Pure selection of custom-emoji ranges that can be replaced by an image.
 *
 * Overlapping ranges, out-of-bounds offsets and emoji without a cached file are
 * dropped, so callers never build an invalid annotated string. Offsets are
 * UTF-16 code units, matching [TextEntity].
 */
internal object CustomEmojiText {

    fun placements(
        textLength: Int,
        entities: List<TextEntity>,
        paths: Map<Long, String>,
    ): List<CustomEmojiPlacement> {
        if (textLength <= 0 || entities.isEmpty() || paths.isEmpty()) return emptyList()
        val result = ArrayList<CustomEmojiPlacement>()
        val sorted = entities
            .filter { it.kind == EntityKind.CUSTOM_EMOJI }
            .mapNotNull { entity ->
                val documentId = entity.documentId ?: return@mapNotNull null
                val path = paths[documentId]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val start = entity.offset.coerceIn(0, textLength)
                val end = (start + entity.length).coerceIn(start, textLength)
                if (start == end) return@mapNotNull null
                CustomEmojiPlacement(start, end, documentId, path)
            }
            .sortedBy { it.start }
        var consumedUpTo = 0
        for (placement in sorted) {
            if (placement.start < consumedUpTo) continue
            result += placement
            consumedUpTo = placement.end
        }
        return result
    }
}
