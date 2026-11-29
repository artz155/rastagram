package com.ayurust.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactValidationTest {

    @Test
    fun phoneTrimsAndRemovesSpaces() {
        val result = ContactRules.validatePhone("  +7 999 123 45 67 ")
        assertEquals(PhoneValidation.Valid("+79991234567"), result)
    }

    @Test
    fun phoneRequiresLeadingPlus() {
        val result = ContactRules.validatePhone("89991234567")
        assertEquals(PhoneValidation.Invalid(PhoneError.MISSING_PLUS), result)
        assertNull(ContactRules.normalizePhone("89991234567"))
    }

    @Test
    fun phoneRejectsNonDigitCharacters() {
        val result = ContactRules.validatePhone("+7 (999) 123-45-67")
        assertEquals(PhoneValidation.Invalid(PhoneError.INVALID_CHARACTER), result)
    }

    @Test
    fun phoneAcceptsOnlyAsciiDigits() {
        val result = ContactRules.validatePhone("+٧٩٩٩١٢٣٤٥٦٧")
        assertEquals(PhoneValidation.Invalid(PhoneError.INVALID_CHARACTER), result)
    }

    @Test
    fun phoneLengthIsBoundedToFiveAndTwentyDigits() {
        assertEquals(
            PhoneValidation.Valid("+12345"),
            ContactRules.validatePhone("+12345"),
        )
        assertEquals(
            PhoneValidation.Valid("+" + "9".repeat(20)),
            ContactRules.validatePhone("+" + "9".repeat(20)),
        )
        assertEquals(
            PhoneValidation.Invalid(PhoneError.TOO_SHORT),
            ContactRules.validatePhone("+1234"),
        )
        assertEquals(
            PhoneValidation.Invalid(PhoneError.TOO_SHORT),
            ContactRules.validatePhone("+"),
        )
        assertEquals(
            PhoneValidation.Invalid(PhoneError.TOO_LONG),
            ContactRules.validatePhone("+" + "9".repeat(21)),
        )
    }

    @Test
    fun firstNameIsTrimmedAndCollapsed() {
        val result = ContactRules.validateFirstName("  Ivan   Petrovich ")
        assertEquals(NameValidation.Valid("Ivan Petrovich"), result)
    }

    @Test
    fun firstNameIsRequired() {
        assertEquals(
            NameValidation.Invalid(NameError.EMPTY),
            ContactRules.validateFirstName("   "),
        )
    }

    @Test
    fun lastNameMayBeBlank() {
        assertEquals(NameValidation.Valid(""), ContactRules.validateLastName(""))
        assertEquals(NameValidation.Valid("Petrov"), ContactRules.validateLastName(" Petrov "))
    }

    @Test
    fun namesAreCappedAtSixtyFourCodePoints() {
        val max = "😀".repeat(ContactRules.MAX_NAME_LENGTH)
        assertEquals(NameValidation.Valid(max), ContactRules.validateFirstName(max))

        val tooLong = "😀".repeat(ContactRules.MAX_NAME_LENGTH + 1)
        assertEquals(
            NameValidation.Invalid(NameError.TOO_LONG),
            ContactRules.validateFirstName(tooLong),
        )
    }

    @Test
    fun nameLimitCountsCodePointsNotUtf16Units() {
        // 40 astral code points are 80 UTF-16 units but must still fit.
        val astral = "😀".repeat(40)
        assertTrue(ContactRules.validateFirstName(astral) is NameValidation.Valid)
    }
}
