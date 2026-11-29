package com.ayurust.feature.chats.translate

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationLanguagesTest {

    @Test
    fun allLanguagesMatchTheMlKitCatalogueSize() {
        assertEquals(59, TranslationLanguages.ALL.size)
    }

    @Test
    fun allTagsAndCodesAreUniqueAndWellFormed() {
        val tags = TranslationLanguages.ALL.map { it.tag }
        assertEquals(59, tags.toSet().size)
        assertEquals(tags, TranslationLanguages.ALL.map { it.code })
        assertTrue(tags.all { it.length == 2 && it == it.lowercase(Locale.ROOT) })
        assertTrue(TranslationLanguages.ALL.all { it.englishName.isNotBlank() })
    }

    @Test
    fun everySupportedLanguageIsFoundAndSupported() {
        for (language in TranslationLanguages.ALL) {
            assertEquals(language, TranslationLanguages.find(language.tag))
            assertTrue(TranslationLanguages.isSupported(language.tag))
        }
    }

    @Test
    fun normalizeStripsRegion() {
        assertEquals("ru", TranslationLanguages.normalize("ru-RU"))
        assertEquals("en", TranslationLanguages.normalize("EN-us"))
        assertEquals("pt", TranslationLanguages.normalize("pt_BR"))
    }

    @Test
    fun normalizeCollapsesChineseScripts() {
        assertEquals("zh", TranslationLanguages.normalize("zh-Hans"))
        assertEquals("zh", TranslationLanguages.normalize("zh-Hant-TW"))
        assertEquals("zh", TranslationLanguages.normalize("zh-CN"))
        assertEquals("zh", TranslationLanguages.normalize("zh-TW"))
    }

    @Test
    fun normalizeRemapsLegacyAndAliasTags() {
        assertEquals("he", TranslationLanguages.normalize("iw"))
        assertEquals("he", TranslationLanguages.normalize("iw-IL"))
        assertEquals("id", TranslationLanguages.normalize("in"))
        assertEquals("no", TranslationLanguages.normalize("nb"))
        assertEquals("no", TranslationLanguages.normalize("NB-NO"))
        assertEquals("tl", TranslationLanguages.normalize("fil"))
        assertEquals("tl", TranslationLanguages.normalize("fil-PH"))
    }

    @Test
    fun normalizeIgnoresCaseAndSurroundingSpaces() {
        assertEquals("de", TranslationLanguages.normalize("  De-DE  "))
        assertEquals("ja", TranslationLanguages.normalize("JA"))
    }

    @Test
    fun normalizeRejectsUnknownAndBlankValues() {
        assertNull(TranslationLanguages.normalize(null))
        assertNull(TranslationLanguages.normalize(""))
        assertNull(TranslationLanguages.normalize("   "))
        assertNull(TranslationLanguages.normalize("xx"))
        assertNull(TranslationLanguages.normalize("klingon"))
        assertNull(TranslationLanguages.normalize("--"))
    }

    @Test
    fun findReturnsTheEntryBehindARegionalTag() {
        assertEquals("ru", TranslationLanguages.find("ru-RU")?.tag)
        assertEquals("Russian", TranslationLanguages.find("ru-RU")?.englishName)
        assertNull(TranslationLanguages.find("xx"))
        assertNull(TranslationLanguages.find(null))
    }

    @Test
    fun findMapsLegacyHebrewAndIndonesian() {
        assertNotNull(TranslationLanguages.find("iw"))
        assertEquals("he", TranslationLanguages.find("iw")?.tag)
        assertEquals("Hebrew", TranslationLanguages.find("iw")?.englishName)
        assertEquals("id", TranslationLanguages.find("in")?.tag)
    }

    @Test
    fun defaultTagIsEnglishAndSupported() {
        assertEquals("en", TranslationLanguages.DEFAULT_TAG)
        assertTrue(TranslationLanguages.isSupported(TranslationLanguages.DEFAULT_TAG))
    }

    @Test
    fun displayNameUsesTheRequestedLocale() {
        assertEquals("English", TranslationLanguages.displayName("en", Locale.ENGLISH))
        assertEquals("Russian", TranslationLanguages.displayName("ru", Locale.ENGLISH))
        assertEquals("German", TranslationLanguages.displayName("de-DE", Locale.ENGLISH))
        assertEquals("Japanese", TranslationLanguages.displayName("ja", Locale.ENGLISH))
    }

    @Test
    fun displayNameKeepsTheMlKitAliasesReadable() {
        assertEquals("Hebrew", TranslationLanguages.displayName("he", Locale.ENGLISH))
        assertEquals("Indonesian", TranslationLanguages.displayName("id", Locale.ENGLISH))
        assertEquals("Norwegian", TranslationLanguages.displayName("nb", Locale.ENGLISH))
        assertEquals("Tagalog", TranslationLanguages.displayName("fil", Locale.ENGLISH))
    }

    @Test
    fun displayNameFallsBackToTheRawTagWhenUnknown() {
        assertEquals("xx", TranslationLanguages.displayName("  xx  ", Locale.ENGLISH))
        assertEquals("", TranslationLanguages.displayName("", Locale.ENGLISH))
    }

    @Test
    fun isSupportedRejectsJunkAndNull() {
        assertFalse(TranslationLanguages.isSupported(null))
        assertFalse(TranslationLanguages.isSupported(""))
        assertFalse(TranslationLanguages.isSupported("xx"))
    }
}
