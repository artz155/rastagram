package com.ayurust.app.security

import com.ayurust.feature.chats.ReactionPalette
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The app module stores the reaction palette through [ReactionPalette]; these
 * checks pin the default and the on-disk value shape without Android context.
 */
class QuickReactionSettingsTest {

    @Test
    fun defaultPaletteIsTheFormerHardCodedPicker() {
        assertEquals(
            listOf("👍", "❤️", "🔥", "😂", "😢", "🎉"),
            ReactionPalette.DEFAULT,
        )
    }

    @Test
    fun storedValueKeepsUserOrderAndRejectsGarbage() {
        val stored = ReactionPalette.serialize(listOf("🎉", "👍", "❤️"))
        assertEquals("🎉,👍,❤️", stored)
        assertEquals(listOf("🎉", "👍", "❤️"), ReactionPalette.parse(stored))
        assertEquals(ReactionPalette.DEFAULT, ReactionPalette.parse("not an emoji"))
    }
}
