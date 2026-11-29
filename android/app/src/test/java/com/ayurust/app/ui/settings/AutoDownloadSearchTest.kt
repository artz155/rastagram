package com.ayurust.app.ui.settings

import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDownloadSearchTest {

    private val keys = setOf(
        "auto_download_photos",
        "auto_download_videos",
        "auto_download_files",
    )

    @Test
    fun theThreeAutoDownloadRowsAreIndexedInBothLanguages() {
        val english = SettingsSearch.index(EnglishStrings)
        val russian = SettingsSearch.index(RussianStrings)
        keys.forEach { key ->
            assertTrue("missing $key in English", english.any { it.key == key })
            assertTrue("missing $key in Russian", russian.any { it.key == key })
        }
        assertEquals(
            keys,
            english.filter { it.key in keys }.map { it.key }.toSet(),
        )
        assertEquals(
            keys,
            russian.filter { it.key in keys }.map { it.key }.toSet(),
        )
    }

    @Test
    fun autoDownloadQueryFindsEveryRowInBothLanguages() {
        val english = SettingsSearch.filter(SettingsSearch.index(EnglishStrings), "auto-download")
        keys.forEach { key ->
            assertTrue("English query missed $key", english.any { it.key == key })
        }

        val russian = SettingsSearch.filter(SettingsSearch.index(RussianStrings), "автозагрузка")
        keys.forEach { key ->
            assertTrue("Russian query missed $key", russian.any { it.key == key })
        }
    }

    @Test
    fun eachRowIsAlsoFoundByItsOwnTitle() {
        val english = SettingsSearch.index(EnglishStrings)
        keys.forEach { key ->
            val entry = english.first { it.key == key }
            assertTrue(
                "$key is not found by its title",
                SettingsSearch.filter(english, entry.title).contains(entry),
            )
        }
    }
}
