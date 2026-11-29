package com.ayurust.feature.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerSetLinkTest {

    @Test
    fun parsesFullHttpsLink() {
        assertEquals("cool_stickers", StickerSetLink.parse("https://t.me/addstickers/Cool_Stickers"))
    }

    @Test
    fun parsesLinkWithoutScheme() {
        assertEquals("cats", StickerSetLink.parse("t.me/addstickers/cats"))
    }

    @Test
    fun parsesTelegramMeLink() {
        assertEquals("dogs", StickerSetLink.parse("telegram.me/addstickers/Dogs"))
    }

    @Test
    fun parsesTgSchemeQuery() {
        assertEquals("birds", StickerSetLink.parse("tg://addstickers?set=Birds"))
    }

    @Test
    fun decodesQueryEscapes() {
        assertEquals("my_set", StickerSetLink.parse("tg://addstickers?set=my%5Fset"))
    }

    @Test
    fun acceptsBareName() {
        assertEquals("plain", StickerSetLink.parse("  Plain  "))
    }

    @Test
    fun lowercasesNames() {
        assertEquals("mixedcase", StickerSetLink.parse("MixedCase"))
    }

    @Test
    fun stripsTrailingSlashAndQuery() {
        assertEquals("abc", StickerSetLink.parse("https://t.me/addstickers/abc/?x=1"))
    }

    @Test
    fun rejectsEmptyInput() {
        assertNull(StickerSetLink.parse("   "))
        assertNull(StickerSetLink.parse(""))
    }

    @Test
    fun rejectsInvalidCharacters() {
        assertNull(StickerSetLink.parse("bad-name"))
        assertNull(StickerSetLink.parse("bad name"))
        assertNull(StickerSetLink.parse("emoji😀"))
    }

    @Test
    fun rejectsNamesLongerThanSixtyFour() {
        assertNull(StickerSetLink.parse("a".repeat(StickerSetLink.MAX_NAME_LENGTH + 1)))
        assertTrue(StickerSetLink.isValidName("a".repeat(StickerSetLink.MAX_NAME_LENGTH)))
    }

    @Test
    fun rejectsLinkWithExtraPath() {
        assertNull(StickerSetLink.parse("https://t.me/addstickers/abc/extra"))
    }

    @Test
    fun validatesBareNames() {
        assertTrue(StickerSetLink.isValidName("a_b1"))
        assertFalse(StickerSetLink.isValidName(""))
        assertFalse(StickerSetLink.isValidName("a-b"))
    }
}
