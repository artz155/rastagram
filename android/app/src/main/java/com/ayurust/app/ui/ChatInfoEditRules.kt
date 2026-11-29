package com.ayurust.app.ui

/**
 * Pure rules for the "edit chat info" dialog. Kept out of the composable so the
 * Telegram limits are unit-testable on the JVM without Compose or a native core.
 *
 * Telegram counts characters, so the limits use code points rather than UTF-16
 * units: an astral emoji is one character, not two.
 */
object ChatInfoEditRules {
    /** Longest title Telegram accepts, in code points. */
    const val MAX_TITLE = 128

    /** Longest description Telegram accepts, in code points. */
    const val MAX_ABOUT = 255

    /** Titles and descriptions are stored without leading/trailing whitespace. */
    fun normalizeTitle(raw: String): String = raw.trim()

    fun normalizeAbout(raw: String): String = raw.trim()

    /** Length shown next to the field's limit, measured after trimming. */
    fun titleLength(raw: String): Int = codePoints(normalizeTitle(raw))

    fun aboutLength(raw: String): Int = codePoints(normalizeAbout(raw))

    /** The title is required and must fit the Telegram limit. */
    fun titleError(raw: String): ChatInfoEditError? {
        val title = normalizeTitle(raw)
        return when {
            title.isEmpty() -> ChatInfoEditError.TITLE_REQUIRED
            codePoints(title) > MAX_TITLE -> ChatInfoEditError.TITLE_TOO_LONG
            else -> null
        }
    }

    /** The description is optional and must fit the Telegram limit. */
    fun aboutError(raw: String): ChatInfoEditError? =
        if (codePoints(normalizeAbout(raw)) > MAX_ABOUT) {
            ChatInfoEditError.ABOUT_TOO_LONG
        } else {
            null
        }

    fun isValid(title: String, about: String): Boolean =
        titleError(title) == null && aboutError(about) == null

    /**
     * The value to send as the description. Empty means "keep the current one":
     * the dialog cannot prefill server text it never read, so a blank field
     * must not wipe the group's existing description.
     */
    fun aboutForSend(raw: String): String? = normalizeAbout(raw).takeIf { it.isNotEmpty() }

    private fun codePoints(value: String): Int = value.codePointCount(0, value.length)
}

enum class ChatInfoEditError {
    TITLE_REQUIRED,
    TITLE_TOO_LONG,
    ABOUT_TOO_LONG,
}
