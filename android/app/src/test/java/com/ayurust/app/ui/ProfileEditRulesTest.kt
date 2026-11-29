package com.ayurust.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileEditRulesTest {

    @Test
    fun firstNameIsRequiredAndTrimmed() {
        assertEquals(
            ProfileEditError.FIRST_NAME_REQUIRED,
            ProfileEditRules.firstNameError("   "),
        )
        assertNull(ProfileEditRules.firstNameError("  Ivan  "))
        assertEquals("Ivan Petrov", ProfileEditRules.normalizeName("  Ivan   Petrov "))
    }

    @Test
    fun namesAreBoundedToSixtyFourCodePoints() {
        assertNull(ProfileEditRules.firstNameError("a".repeat(64)))
        assertEquals(
            ProfileEditError.NAME_TOO_LONG,
            ProfileEditRules.firstNameError("a".repeat(65)),
        )
        assertNull(ProfileEditRules.lastNameError(""))
        assertNull(ProfileEditRules.lastNameError("b".repeat(64)))
        assertEquals(
            ProfileEditError.NAME_TOO_LONG,
            ProfileEditRules.lastNameError("b".repeat(65)),
        )
        // Astral characters must count once, not twice like UTF-16 units.
        assertNull(ProfileEditRules.firstNameError("\uD83D\uDE00".repeat(64)))
    }

    @Test
    fun bioIsOptionalTrimmedAndBoundedToSeventyCodePoints() {
        assertNull(ProfileEditRules.bioError(""))
        assertEquals("hello", ProfileEditRules.normalizeBio("  hello\n"))
        assertNull(ProfileEditRules.bioError("\uD83D\uDE00".repeat(70)))
        assertEquals(
            ProfileEditError.BIO_TOO_LONG,
            ProfileEditRules.bioError("\uD83D\uDE00".repeat(71)),
        )
    }

    @Test
    fun usernameIsNormalizedAndCanBeCleared() {
        assertNull(ProfileEditRules.normalizeUsername(""))
        assertNull(ProfileEditRules.normalizeUsername("   "))
        assertNull(ProfileEditRules.normalizeUsername("@"))
        assertEquals("valid_name", ProfileEditRules.normalizeUsername(" @valid_name "))
        assertNull(ProfileEditRules.usernameError(""))
        assertNull(ProfileEditRules.usernameError("@"))
        assertNull(ProfileEditRules.usernameError("@valid_name"))
    }

    @Test
    fun usernameLengthIsFiveToThirtyTwo() {
        assertEquals(
            ProfileEditError.USERNAME_TOO_SHORT,
            ProfileEditRules.usernameError("abcd"),
        )
        assertNull(ProfileEditRules.usernameError("abcde"))
        assertNull(ProfileEditRules.usernameError("a".repeat(32)))
        assertEquals(
            ProfileEditError.USERNAME_TOO_LONG,
            ProfileEditRules.usernameError("a".repeat(33)),
        )
    }

    @Test
    fun usernameAllowsOnlyAsciiLettersDigitsAndUnderscore() {
        assertNull(ProfileEditRules.usernameError("User_123"))
        assertEquals(
            ProfileEditError.USERNAME_INVALID,
            ProfileEditRules.usernameError("bad-name"),
        )
        assertEquals(
            ProfileEditError.USERNAME_INVALID,
            ProfileEditRules.usernameError("плохое_имя"),
        )
        assertEquals(
            ProfileEditError.USERNAME_INVALID,
            ProfileEditRules.usernameError("space name"),
        )
    }

    @Test
    fun fullNameSplitsAtTheFirstSpace() {
        assertEquals("Ivan" to "Petrov", ProfileEditRules.splitFullName("  Ivan   Petrov "))
        assertEquals("Ivan" to "van der Berg", ProfileEditRules.splitFullName("Ivan van der Berg"))
        assertEquals("Ivan" to "", ProfileEditRules.splitFullName("Ivan"))
        assertEquals("" to "", ProfileEditRules.splitFullName("   "))
    }
}
