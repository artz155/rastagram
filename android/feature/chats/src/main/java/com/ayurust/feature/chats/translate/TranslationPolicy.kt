package com.ayurust.feature.chats.translate

/** Where translated text comes from. */
enum class TranslationMode {
    /** Translation by the Telegram-like server path. */
    SERVER,

    /** On-device ML Kit translation without a premium account. */
    OFFLINE,

    /** Prefer offline models and fall back to the server when they are absent. */
    AUTO,
}

/**
 * Translation settings of the chats feature.
 *
 * @property targetTag tag to translate into, empty means "system language".
 * @property autoTranslateIncoming whether incoming messages are translated
 *   without an explicit tap.
 * @property wifiOnlyModels whether model downloads wait for Wi-Fi.
 */
data class TranslationConfig(
    val mode: TranslationMode = TranslationMode.AUTO,
    val targetTag: String = "",
    val autoTranslateIncoming: Boolean = false,
    val wifiOnlyModels: Boolean = true,
)

/**
 * Pure decisions behind offline translation.
 *
 * Everything here is deterministic Kotlin so the UI and the view model can be
 * covered by JVM tests; ML Kit is only touched by [OfflineTranslator].
 */
object TranslationPolicy {

    /** Upper bound for a single ML Kit Translate request. */
    const val MAX_CHUNK_CHARS: Int = 3500

    /**
     * Resolves the language to translate into.
     *
     * The configured tag wins, then the system language, then [TranslationLanguages.DEFAULT_TAG].
     */
    fun effectiveTarget(configuredTag: String, systemTag: String): String =
        TranslationLanguages.normalize(configuredTag)
            ?: TranslationLanguages.normalize(systemTag)
            ?: TranslationLanguages.DEFAULT_TAG

    /** Parses a stored mode; anything unknown falls back to [TranslationMode.AUTO]. */
    fun parseMode(raw: String?): TranslationMode =
        when (raw?.trim()?.uppercase(java.util.Locale.ROOT)) {
            TranslationMode.SERVER.name -> TranslationMode.SERVER
            TranslationMode.OFFLINE.name -> TranslationMode.OFFLINE
            else -> TranslationMode.AUTO
        }

    /**
     * Normalizes a stored target tag.
     *
     * @return a supported tag, or an empty string meaning "system language".
     */
    fun sanitizeTarget(raw: String?): String = TranslationLanguages.normalize(raw) ?: ""

    /**
     * Picks the language of a message that can actually be translated on-device.
     *
     * [candidates] are the detected languages ordered from most to least
     * confident. The first candidate with a downloaded model wins, even when it
     * equals [targetTag]: such a message needs no translation and the caller
     * returns it untouched. A message in an unsupported or not-downloaded
     * language yields `null`.
     */
    fun chooseSource(
        candidates: List<String>,
        downloaded: Set<String>,
        targetTag: String,
    ): String? {
        if (TranslationLanguages.normalize(targetTag) == null) return null
        val available = downloaded.mapNotNullTo(mutableSetOf()) {
            TranslationLanguages.normalize(it)
        }
        if (available.isEmpty()) return null
        // The first candidate with a downloaded model wins, even when it equals
        // the target: such a message needs no translation and is returned as is.
        for (candidate in candidates) {
            val tag = TranslationLanguages.normalize(candidate) ?: continue
            if (tag in available) return tag
        }
        return null
    }

    /**
     * Splits [text] into pieces of at most [maxChars] characters.
     *
     * Boundaries prefer a whitespace character (a newline is kept at the end of
     * a chunk, which lets the caller restore paragraph breaks when joining),
     * surrogate pairs are never split, and a single long token is cut
     * mid-token as the last resort so no text is lost.
     *
     * @return the chunks, or an empty list for empty or blank input.
     */
    fun chunkText(text: String, maxChars: Int = MAX_CHUNK_CHARS): List<String> {
        if (text.isBlank()) return emptyList()
        if (maxChars <= 0) return listOf(text)
        val chunks = ArrayList<String>()
        var index = 0
        while (index < text.length) {
            var end = minOf(index + maxChars, text.length)
            if (end < text.length) {
                // Never cut inside a surrogate pair; widen by one when the
                // limit itself is too small to hold the pair.
                if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) {
                    end = if (end - 1 > index) end - 1 else end + 1
                }
                val boundary = lastWhitespaceIndex(text, index + 1, end)
                if (boundary > index) end = boundary + 1
            }
            chunks += text.substring(index, end)
            index = end
        }
        return chunks
    }

    /**
     * Label for a translated message, for example `EN → RU · offline`.
     *
     * Tags are normalized and upper-cased; unknown tags are shown as given.
     */
    fun translationLabel(sourceTag: String, targetTag: String, offline: Boolean): String {
        val source = label(sourceTag)
        val target = label(targetTag)
        val base = "$source → $target"
        return if (offline) "$base · offline" else base
    }

    private fun label(tag: String): String {
        val normalized = TranslationLanguages.normalize(tag) ?: tag.trim()
        return normalized.uppercase(java.util.Locale.ROOT).ifEmpty { "?" }
    }

    /** Highest index in `[from, until)` whose character is whitespace. */
    private fun lastWhitespaceIndex(text: String, from: Int, until: Int): Int {
        for (index in until - 1 downTo from) {
            if (text[index].isWhitespace()) return index
        }
        return -1
    }
}
