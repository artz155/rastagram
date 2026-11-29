package com.ayurust.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatInfoEditRulesTest {

    @Test
    fun titleIsTrimmedAndRequired() {
        assertEquals("Group", ChatInfoEditRules.normalizeTitle("  Group  "))
        assertEquals("Group", ChatInfoEditRules.normalizeTitle("Group\n"))
        assertEquals(
            ChatInfoEditError.TITLE_REQUIRED,
            ChatInfoEditRules.titleError("   "),
        )
        assertNull(ChatInfoEditRules.titleError("  Group  "))
    }

    @Test
    fun titleIsBoundedTo128CodePoints() {
        assertNull(ChatInfoEditRules.titleError("a".repeat(128)))
        assertEquals(
            ChatInfoEditError.TITLE_TOO_LONG,
            ChatInfoEditRules.titleError("a".repeat(129)),
        )
        // Astral characters count once, not twice like UTF-16 units.
        assertNull(ChatInfoEditRules.titleError("\uD83D\uDE00".repeat(128)))
        assertEquals(
            ChatInfoEditError.TITLE_TOO_LONG,
            ChatInfoEditRules.titleError("\uD83D\uDE00".repeat(129)),
        )
        // Surrounding whitespace does not count against the limit.
        assertNull(ChatInfoEditRules.titleError("  " + "a".repeat(128) + "  "))
    }

    @Test
    fun descriptionIsOptionalTrimmedAndBoundedTo255CodePoints() {
        assertNull(ChatInfoEditRules.aboutError(""))
        assertNull(ChatInfoEditRules.aboutError("   "))
        assertEquals("About", ChatInfoEditRules.normalizeAbout("  About\n"))
        assertNull(ChatInfoEditRules.aboutError("\uD83D\uDE00".repeat(255)))
        assertEquals(
            ChatInfoEditError.ABOUT_TOO_LONG,
            ChatInfoEditRules.aboutError("\uD83D\uDE00".repeat(256)),
        )
    }

    @Test
    fun countersUseTrimmedCodePointLengths() {
        assertEquals(5, ChatInfoEditRules.titleLength("  Group  "))
        assertEquals(3, ChatInfoEditRules.aboutLength("  😀😀😀  "))
    }

    @Test
    fun saveIsAllowedOnlyWhenBothFieldsAreValid() {
        assertTrue(ChatInfoEditRules.isValid("Group", ""))
        assertTrue(ChatInfoEditRules.isValid("Group", "About"))
        assertFalse(ChatInfoEditRules.isValid("   ", "About"))
        assertFalse(ChatInfoEditRules.isValid("Group", "a".repeat(256)))
    }

    @Test
    fun blankDescriptionMeansKeepTheCurrentOne() {
        assertNull(ChatInfoEditRules.aboutForSend(""))
        assertNull(ChatInfoEditRules.aboutForSend("   "))
        assertEquals("About", ChatInfoEditRules.aboutForSend("  About  "))
    }
}
