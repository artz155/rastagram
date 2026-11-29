package com.ayurust.feature.chats

/**
 * Recently used emoji, most recent first. Stored as a newline-separated value in
 * the core settings KV, so the list survives restarts and is cleared with the
 * rest of the local settings.
 */
object EmojiRecents {

    const val KEY = "emoji.recent"
    const val MAX = 24

    fun parse(raw: String?): List<String> =
        raw.orEmpty()
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX)

    fun encode(emojis: List<String>): String =
        emojis.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX).joinToString("\n")

    /** Moves [emoji] to the front and drops the oldest entry beyond [MAX]. */
    fun add(current: List<String>, emoji: String): List<String> {
        val clean = emoji.trim()
        if (clean.isEmpty()) return current.distinct().take(MAX)
        return (listOf(clean) + current.filter { it != clean }).take(MAX)
    }
}
