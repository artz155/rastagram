package com.ayurust.app.ui

/**
 * Pure rules for the "new contact" dialog. Kept out of the composable so the
 * limits are unit-testable on the JVM without Compose or a native core.
 */
object ContactRules {
    /** Shortest international number Telegram accepts, in digits. */
    const val MIN_PHONE_DIGITS = 5

    /** Longest international number Telegram accepts, in digits. */
    const val MAX_PHONE_DIGITS = 20

    /** Longest first or last name Telegram accepts, in code points. */
    const val MAX_NAME_LENGTH = 64

    private val WHITESPACE = Regex("\\s+")

    /**
     * Validates an international phone number: an optional amount of spaces is
     * ignored, a leading `+` is required and the rest must be 5..20 ASCII
     * digits. Returns the canonical `+<digits>` form on success.
     */
    fun validatePhone(raw: String): PhoneValidation {
        val compact = raw.filterNot { it.isWhitespace() }
        if (!compact.startsWith("+")) {
            return PhoneValidation.Invalid(PhoneError.MISSING_PLUS)
        }
        val digits = compact.substring(1)
        if (digits.isEmpty()) {
            return PhoneValidation.Invalid(PhoneError.TOO_SHORT)
        }
        if (digits.any { it !in '0'..'9' }) {
            return PhoneValidation.Invalid(PhoneError.INVALID_CHARACTER)
        }
        if (digits.length < MIN_PHONE_DIGITS) {
            return PhoneValidation.Invalid(PhoneError.TOO_SHORT)
        }
        if (digits.length > MAX_PHONE_DIGITS) {
            return PhoneValidation.Invalid(PhoneError.TOO_LONG)
        }
        return PhoneValidation.Valid("+$digits")
    }

    /** Canonical `+<digits>` form, or `null` when the number is invalid. */
    fun normalizePhone(raw: String): String? =
        (validatePhone(raw) as? PhoneValidation.Valid)?.phone

    /** First name is required; repeated spaces are collapsed. */
    fun validateFirstName(raw: String): NameValidation = validateName(raw, required = true)

    /** Last name is optional; repeated spaces are collapsed. */
    fun validateLastName(raw: String): NameValidation = validateName(raw, required = false)

    private fun validateName(raw: String, required: Boolean): NameValidation {
        val normalized = raw.trim().split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")
        if (normalized.isEmpty()) {
            return if (required) {
                NameValidation.Invalid(NameError.EMPTY)
            } else {
                NameValidation.Valid("")
            }
        }
        if (normalized.codePointCount(0, normalized.length) > MAX_NAME_LENGTH) {
            return NameValidation.Invalid(NameError.TOO_LONG)
        }
        return NameValidation.Valid(normalized)
    }
}

sealed interface PhoneValidation {
    data class Valid(val phone: String) : PhoneValidation

    data class Invalid(val error: PhoneError) : PhoneValidation
}

enum class PhoneError { MISSING_PLUS, INVALID_CHARACTER, TOO_SHORT, TOO_LONG }

sealed interface NameValidation {
    data class Valid(val name: String) : NameValidation

    data class Invalid(val error: NameError) : NameValidation
}

enum class NameError { EMPTY, TOO_LONG }
