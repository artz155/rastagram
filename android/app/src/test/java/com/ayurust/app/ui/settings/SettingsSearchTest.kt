package com.ayurust.app.ui.settings

import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {

    private fun entry(
        title: String,
        description: String = "",
        page: SettingsPage = SettingsPage.GENERAL,
        key: String = title,
        section: String = "General",
    ) = SettingsSearchEntry(page, key, title, description, section)

    @Test
    fun emptyQueryReturnsEveryEntry() {
        val entries = listOf(entry("Theme"), entry("Wallpaper"))
        assertEquals(entries, SettingsSearch.filter(entries, ""))
        assertEquals(entries, SettingsSearch.filter(entries, "   "))
        assertEquals(entries, SettingsSearch.filter(entries, "\t\n"))
    }

    @Test
    fun emptyCatalogReturnsNothingForANonEmptyQuery() {
        assertTrue(SettingsSearch.filter(emptyList(), "theme").isEmpty())
    }

    @Test
    fun matchesTitleAndDescriptionCaseInsensitively() {
        val entries = listOf(
            entry("Theme", "Dark colours for the whole app"),
            entry("Wallpaper", "Background of conversations"),
        )
        assertEquals(
            listOf(entries[0]),
            SettingsSearch.filter(entries, "THEME"),
        )
        assertEquals(
            listOf(entries[0]),
            SettingsSearch.filter(entries, "dark colours"),
        )
        assertEquals(
            listOf(entries[1]),
            SettingsSearch.filter(entries, "ConVERSations"),
        )
    }

    @Test
    fun yoIsFoldedToYe() {
        val entries = listOf(entry("Тёмная тема", "Тёмное оформление"))
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, "темная"))
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, "ТЁМНОЕ"))
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, "тёмная"))
    }

    @Test
    fun normalizeTrimsAndCollapsesWhitespace() {
        assertEquals("hide typing", SettingsSearch.normalize("  Hide \t  TYPING \n"))
        assertEquals("темная тема", SettingsSearch.normalize(" Тёмная\u00A0\u00A0тема "))
        assertEquals("", SettingsSearch.normalize("   "))
    }

    @Test
    fun extraSpacesInTheQueryDoNotBreakMatching() {
        val entries = listOf(entry("Hide typing", "Ghost mode"))
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, "   hide     typing   "))
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, "ghost\tmode"))
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, " HIDE\nTYPING "))
    }

    @Test
    fun everyQueryWordMustMatch() {
        val entries = listOf(
            entry("Hide typing", "Ghost mode", page = SettingsPage.GHOST, section = "Ghost"),
            entry("Hide online status", "Ghost mode", page = SettingsPage.GHOST, section = "Ghost"),
        )
        assertEquals(
            listOf(entries[0]),
            SettingsSearch.filter(entries, "ghost typing"),
        )
    }

    @Test
    fun sectionNameParticipatesInMatching() {
        val entries = listOf(
            entry("Sessions", page = SettingsPage.GENERAL, section = "General"),
            entry("Hide typing", page = SettingsPage.GHOST, section = "Ghost"),
        )
        assertEquals(listOf(entries[1]), SettingsSearch.filter(entries, "ghost"))
    }

    @Test
    fun noResultsForAnUnknownQuery() {
        val entries = listOf(entry("Theme"), entry("Wallpaper"))
        assertTrue(SettingsSearch.filter(entries, "quantum").isEmpty())
        assertTrue(SettingsSearch.filter(entries, "theme wallpaper").isEmpty())
    }

    @Test
    fun specialCharactersAreMatchedLiterally() {
        val entries = listOf(
            entry("Theme (dark) [beta] *", "50% + 50% = 100%"),
            entry("Wallpaper", "plain"),
        )
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, "(dark)"))
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, "[beta]"))
        assertEquals(listOf(entries[0]), SettingsSearch.filter(entries, "50%"))
        assertTrue(SettingsSearch.filter(entries, "^Theme").isEmpty())
        assertTrue(SettingsSearch.filter(entries, "Theme.*beta").isEmpty())
        assertEquals(listOf(entries[1]), SettingsSearch.filter(entries, "plain"))
        assertTrue(SettingsSearch.filter(entries, ".*+?^$|\\").isEmpty())
    }

    @Test
    fun indexIsCompleteAndUniqueInBothLanguages() {
        val english = SettingsSearch.index(EnglishStrings)
        val russian = SettingsSearch.index(RussianStrings)

        assertEquals(english.map { it.key }, russian.map { it.key })
        assertEquals(english.size, english.map { it.key }.toSet().size)
        SettingsCatalog.pages.forEach { page ->
            assertTrue("No searchable row for $page", english.any { it.page == page })
        }
        english.forEach { entry ->
            assertTrue("${entry.key} has a blank title", entry.title.isNotBlank())
            assertTrue("${entry.key} has a blank section", entry.section.isNotBlank())
        }
    }

    @Test
    fun everyIndexedRowFindsItselfByTitle() {
        val english = SettingsSearch.index(EnglishStrings)
        english.forEach { entry ->
            assertTrue(
                "${entry.key} is not found by its own title",
                SettingsSearch.filter(english, entry.title).contains(entry),
            )
        }
    }

    @Test
    fun realCatalogFindsGhostRowsByPageName() {
        val english = SettingsSearch.index(EnglishStrings)
        val ghostTyping = SettingsSearch.filter(english, "ghost typing")
        assertTrue(ghostTyping.any { it.key == "ghost_typing" })
        assertTrue(ghostTyping.none { it.key == "ghost_online" })
        assertTrue(SettingsSearch.filter(english, "темная").isEmpty())
        assertTrue(
            SettingsSearch.filter(SettingsSearch.index(RussianStrings), "тема")
                .any { it.key == "theme" },
        )
    }
}
