package com.ayurust.app.ui

/**
 * Pure rules for the "edit profile" dialog. Kept out of the composable so the
 * Telegram limits are unit-testable on the JVM without Compose or a native core.
 */
object ProfileEditRules {
    /** Longest first name Telegram accepts, in code points. */
    const val MAX_FIRST_NAME = 64

    /** Longest last name Telegram accepts, in code points. */
    const val MAX_LAST_NAME = 64

    /** Longest bio Telegram accepts, in code points. */
    const val MAX_BIO_LENGTH = 70

    /** Shortest public username Telegram accepts. */
    const val MIN_USERNAME_LENGTH = 5

    /** Longest public username Telegram accepts. */
    const val MAX_USERNAME_LENGTH = 32

    private val WHITESPACE = Regex("\\s+")
    private val USERNAME = Regex("[A-Za-z0-9_]{${MIN_USERNAME_LENGTH},${MAX_USERNAME_LENGTH}}")

    /** Collapses repeated whitespace; names are stored without leading/trailing spaces. */
    fun normalizeName(raw: String): String =
        raw.trim().split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

    /** Splits the server's full name into first and last name for prefilling. */
    fun splitFullName(fullName: String): Pair<String, String> {
        val normalized = normalizeName(fullName)
        if (normalized.isEmpty()) return "" to ""
        val space = normalized.indexOf(' ')
        return if (space < 0) {
            normalized to ""
        } else {
            normalized.substring(0, space) to normalized.substring(space + 1)
        }
    }

    /** First name is required and must fit the Telegram limit. */
    fun firstNameError(raw: String): ProfileEditError? {
        val name = normalizeName(raw)
        return when {
            name.isEmpty() -> ProfileEditError.FIRST_NAME_REQUIRED
            codePoints(name) > MAX_FIRST_NAME -> ProfileEditError.NAME_TOO_LONG
            else -> null
        }
    }

    /** Last name is optional; when set it must fit the Telegram limit. */
    fun lastNameError(raw: String): ProfileEditError? {
        val name = normalizeName(raw)
        return if (codePoints(name) > MAX_LAST_NAME) ProfileEditError.NAME_TOO_LONG else null
    }

    /** Bio is optional and trimmed; the limit counts code points, not UTF-16 units. */
    fun normalizeBio(raw: String): String = raw.trim()

    fun bioError(raw: String): ProfileEditError? =
        if (codePoints(normalizeBio(raw)) > MAX_BIO_LENGTH) ProfileEditError.BIO_TOO_LONG else null

    /**
     * Strips a leading `@` and whitespace. `null` means "no username", which is
     * both the state of an account without one and the way to remove it.
     */
    fun normalizeUsername(raw: String): String? =
        raw.trim().trimStart('@').trim().takeIf { it.isNotEmpty() }

    /** `null` when the username is valid or deliberately cleared. */
    fun usernameError(raw: String): ProfileEditError? {
        val username = normalizeUsername(raw) ?: return null
        return when {
            username.length < MIN_USERNAME_LENGTH -> ProfileEditError.USERNAME_TOO_SHORT
            username.length > MAX_USERNAME_LENGTH -> ProfileEditError.USERNAME_TOO_LONG
            !USERNAME.matches(username) -> ProfileEditError.USERNAME_INVALID
            else -> null
        }
    }

    private fun codePoints(value: String): Int = value.codePointCount(0, value.length)
}

enum class ProfileEditError {
    FIRST_NAME_REQUIRED,
    NAME_TOO_LONG,
    BIO_TOO_LONG,
    USERNAME_TOO_SHORT,
    USERNAME_TOO_LONG,
    USERNAME_INVALID,
}
