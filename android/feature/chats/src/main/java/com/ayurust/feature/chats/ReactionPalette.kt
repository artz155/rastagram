package com.ayurust.feature.chats

/**
 * Pure rules for the configurable quick-reaction row.
 *
 * A palette is an ordered list of 1..[MAX] single emoji. It is stored as one
 * comma-separated preference value; every read validates the whole value, so a
 * hand-edited backup or a downgrade cannot put text or two emoji into one slot.
 * An invalid stored value falls back to [DEFAULT], which is the set the picker
 * shipped with before the palette became configurable.
 */
object ReactionPalette {

    /** Longest palette the picker and the settings editor accept. */
    const val MAX = 8

    /** Shortest palette; an empty palette is never valid. */
    const val MIN = 1

    private const val SEPARATOR = ','

    /** The original hard-coded reaction set, used as the default and for resets. */
    val DEFAULT: List<String> = listOf(
        "\uD83D\uDC4D", // 👍
        "\u2764\uFE0F", // ❤️
        "\uD83D\uDD25", // 🔥
        "\uD83D\uDE02", // 😂
        "\uD83D\uDE22", // 😢
        "\uD83C\uDF89", // 🎉
    )

    /** Emoji offered by the editor grid, including every default entry. */
    val COMMON: List<String> = listOf(
        "👍", "❤️", "🔥", "😂", "😢", "🎉",
        "😍", "🥰", "😎", "🤔", "🙏", "👏",
        "💯", "✅", "❌", "🤝", "💪", "👀",
        "🥳", "😡", "😱", "💔", "🌹", "☕",
        "🍺", "⚽", "🎮", "🎵", "📷", "✈️",
        "🏠", "🐱", "🐶", "🌞", "🌙", "⭐",
    )

    /**
     * Reads a stored palette. Blank, malformed, empty-slot or out-of-range
     * values answer [DEFAULT]; duplicates are removed in first-seen order.
     */
    fun parse(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return DEFAULT
        val tokens = raw.split(SEPARATOR)
        if (tokens.size !in MIN..MAX) return DEFAULT
        val cleaned = tokens.map { it.trim() }
        if (cleaned.any { it.isEmpty() || !isSingleEmoji(it) }) return DEFAULT
        val distinct = cleaned.distinct()
        return if (distinct.isEmpty()) DEFAULT else distinct
    }

    /** Writes a palette after sanitizing it; the result is always valid. */
    fun serialize(reactions: List<String>): String =
        sanitize(reactions).joinToString(SEPARATOR.toString())

    /**
     * Trims, drops non-emoji and duplicate entries and caps the list at [MAX].
     * An empty result falls back to [DEFAULT].
     */
    fun sanitize(reactions: List<String>): List<String> {
        val cleaned = reactions.asSequence()
            .map { it.trim() }
            .filter { isSingleEmoji(it) }
            .distinct()
            .take(MAX)
            .toList()
        return cleaned.ifEmpty { DEFAULT }
    }

    /** Appends [emoji] unless it is invalid, already present or the list is full. */
    fun add(reactions: List<String>, emoji: String): List<String> {
        val base = sanitize(reactions)
        val clean = emoji.trim()
        if (!isSingleEmoji(clean) || clean in base || base.size >= MAX) return base
        return base + clean
    }

    /** Removes [emoji]; removing the last entry falls back to [DEFAULT]. */
    fun remove(reactions: List<String>, emoji: String): List<String> {
        val clean = emoji.trim()
        val remaining = sanitize(reactions).filter { it != clean }
        return if (remaining.isEmpty()) DEFAULT else remaining
    }

    /** Moves one slot to another; out-of-range indexes leave the palette alone. */
    fun move(reactions: List<String>, from: Int, to: Int): List<String> {
        val base = sanitize(reactions)
        if (from !in base.indices || to !in base.indices || from == to) return base
        val mutable = base.toMutableList()
        val item = mutable.removeAt(from)
        mutable.add(to, item)
        return mutable
    }

    /**
     * True when [value] is exactly one emoji: a single scalar such as ❤️, a
     * skin-tone or keycap sequence, a regional-indicator flag, or a ZWJ family.
     * Words, digits without a keycap and two emoji next to each other fail.
     */
    fun isSingleEmoji(value: String): Boolean {
        val text = value.trim()
        if (text.isEmpty() || text.length > MAX_EMOJI_LENGTH) return false
        val components = text.split(ZWJ)
        if (components.any { it.isEmpty() }) return false
        return components.all { isEmojiComponent(it) }
    }

    private fun isEmojiComponent(component: String): Boolean {
        var index = 0
        var bases = 0
        var regional = 0
        var hasKeycap = false
        var hasEmojiBase = false
        while (index < component.length) {
            val codePoint = component.codePointAt(index)
            when {
                codePoint == VARIATION_SELECTOR_15 || codePoint == VARIATION_SELECTOR_16 -> Unit
                codePoint in SKIN_TONES -> Unit
                codePoint == COMBINING_KEYCAP -> hasKeycap = true
                codePoint in TAG_CHARACTERS || codePoint == TAG_TERMINATOR -> Unit
                codePoint == ZWJ.code -> return false
                codePoint in REGIONAL_INDICATORS -> {
                    bases += 1
                    regional += 1
                    hasEmojiBase = true
                }
                isEmojiBase(codePoint) -> {
                    bases += 1
                    hasEmojiBase = true
                }
                isKeycapBase(codePoint) -> bases += 1
                else -> return false
            }
            index += Character.charCount(codePoint)
        }
        if (!hasEmojiBase && !hasKeycap) return false
        return when {
            regional > 0 -> regional == 2 && bases == 2
            else -> bases == 1
        }
    }

    private fun isKeycapBase(codePoint: Int): Boolean =
        codePoint in '0'.code..'9'.code || codePoint == '#'.code || codePoint == '*'.code

    private fun isEmojiBase(codePoint: Int): Boolean =
        codePoint in 0x1F000..0x1FAFF ||
            codePoint in 0x2190..0x21FF ||
            codePoint in 0x2300..0x23FF ||
            codePoint in 0x25A0..0x25FF ||
            codePoint in 0x2600..0x27BF ||
            codePoint in 0x2900..0x297F ||
            codePoint in 0x2B00..0x2BFF ||
            codePoint in EMOJI_SINGLETONS

    private val EMOJI_SINGLETONS = setOf(
        0x00A9, // ©
        0x00AE, // ®
        0x203C, // ‼
        0x2049, // ⁉
        0x2122, // ™
        0x2139, // ℹ
        0x24C2, // Ⓜ
        0x2934, // ⤴
        0x2935, // ⤵
        0x3030, // 〰
        0x303D, // 〽
        0x3297, // ㊗
        0x3299, // ㊙
    )

    private val REGIONAL_INDICATORS = 0x1F1E6..0x1F1FF
    private val SKIN_TONES = 0x1F3FB..0x1F3FF
    private val TAG_CHARACTERS = 0xE0020..0xE007E

    private const val ZWJ = '\u200D'
    private const val VARIATION_SELECTOR_15 = 0xFE0E
    private const val VARIATION_SELECTOR_16 = 0xFE0F
    private const val COMBINING_KEYCAP = 0x20E3
    private const val TAG_TERMINATOR = 0xE007F

    /** Generous upper bound: the longest common ZWJ family is far shorter. */
    private const val MAX_EMOJI_LENGTH = 32
}
