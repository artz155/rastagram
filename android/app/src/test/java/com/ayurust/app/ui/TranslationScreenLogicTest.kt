package com.ayurust.app.ui

import com.ayurust.feature.chats.translate.TranslateLanguage
import com.ayurust.feature.chats.translate.TranslationLanguages
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationScreenLogicTest {

    @Test
    fun blankQueryReturnsEveryLanguage() {
        assertEquals(
            TranslationLanguages.ALL,
            TranslationScreenLogic.filterLanguages(""),
        )
        assertEquals(
            TranslationLanguages.ALL,
            TranslationScreenLogic.filterLanguages("   \t\n"),
        )
    }

    @Test
    fun everyLanguageIsFoundByItsOwnTag() {
        TranslationLanguages.ALL.forEach { language ->
            assertTrue(
                "${language.tag} is not found by its tag",
                TranslationScreenLogic.filterLanguages(language.tag).contains(language),
            )
        }
    }

    @Test
    fun englishNameMatchingIgnoresCase() {
        val result = TranslationScreenLogic.filterLanguages("GERMAN")
        assertEquals(listOf("de"), result.map { it.tag })
    }

    @Test
    fun tagMatchingIgnoresCase() {
        val result = TranslationScreenLogic.filterLanguages("RU")
        assertTrue(result.any { it.tag == "ru" })
        assertTrue(result.none { it.tag == "de" })
    }

    @Test
    fun partialNameMatchesSeveralLanguages() {
        val result = TranslationScreenLogic.filterLanguages("ukrain")
        assertEquals(listOf("uk"), result.map { it.tag })
        val many = TranslationScreenLogic.filterLanguages("an")
        assertTrue(many.size > 1)
    }

    @Test
    fun unknownQueryReturnsNothing() {
        assertTrue(TranslationScreenLogic.filterLanguages("quantum").isEmpty())
    }

    @Test
    fun customLanguageListIsRespected() {
        val languages = listOf(
            TranslateLanguage("ru", "ru", "Russian"),
            TranslateLanguage("de", "de", "German"),
        )
        assertEquals(
            listOf("de"),
            TranslationScreenLogic.filterLanguages("german", languages).map { it.tag },
        )
        assertEquals(languages, TranslationScreenLogic.filterLanguages("", languages))
    }

    @Test
    fun summaryUsesTheDefaultTemplate() {
        assertEquals("3 / 59", TranslationScreenLogic.summary(3, 59))
    }

    @Test
    fun summarySubstitutesTheLocalizedTemplate() {
        assertEquals(
            "Скачано 7 из 59",
            TranslationScreenLogic.summary(
                downloaded = 7,
                total = 59,
                template = "Скачано {downloaded} из {total}",
            ),
        )
    }

    @Test
    fun summaryClampsImpossibleCounts() {
        assertEquals("0 / 0", TranslationScreenLogic.summary(0, 0))
        assertEquals("0 / 5", TranslationScreenLogic.summary(-3, 5))
        assertEquals("5 / 5", TranslationScreenLogic.summary(9, 5))
        assertEquals("0 / 0", TranslationScreenLogic.summary(2, -1))
    }

    @Test
    fun downloadedModelIsReportedAsDownloaded() {
        assertEquals(
            TranslationModelStatus.DOWNLOADED,
            TranslationScreenLogic.modelStatus("ru", setOf("ru", "en"), emptySet()),
        )
    }

    @Test
    fun busyModelWinsOverDownloaded() {
        assertEquals(
            TranslationModelStatus.DOWNLOADING,
            TranslationScreenLogic.modelStatus("ru", setOf("ru"), setOf("ru")),
        )
    }

    @Test
    fun missingModelIsAvailable() {
        assertEquals(
            TranslationModelStatus.AVAILABLE,
            TranslationScreenLogic.modelStatus("de", setOf("ru"), emptySet()),
        )
    }

    @Test
    fun modelStatusNormalizesRegionalTags() {
        assertEquals(
            TranslationModelStatus.DOWNLOADED,
            TranslationScreenLogic.modelStatus("ru-RU", setOf("ru"), emptySet()),
        )
        assertEquals(
            TranslationModelStatus.DOWNLOADING,
            TranslationScreenLogic.modelStatus("ru", emptySet(), setOf("RU-ru")),
        )
    }

    @Test
    fun emptyTargetIsTheSystemLanguage() {
        assertEquals(
            "Системный (Russian)",
            TranslationScreenLogic.targetLabel("", "ru", Locale.ENGLISH),
        )
    }

    @Test
    fun explicitTargetUsesItsDisplayName() {
        assertEquals(
            "German",
            TranslationScreenLogic.targetLabel("de", "ru", Locale.ENGLISH),
        )
    }

    @Test
    fun unsupportedTargetFallsBackToTheSystemLanguage() {
        assertEquals(
            "Системный (Russian)",
            TranslationScreenLogic.targetLabel("xx", "ru", Locale.ENGLISH),
        )
    }

    @Test
    fun systemLabelIsLocalizedByTheCaller() {
        assertEquals(
            "System (Russian)",
            TranslationScreenLogic.targetLabel(
                tag = "",
                systemTag = "ru",
                locale = Locale.ENGLISH,
                systemLabel = "System",
            ),
        )
    }

    @Test
    fun regionalSystemTagIsNormalized() {
        assertEquals(
            "Системный (Russian)",
            TranslationScreenLogic.targetLabel("", "ru-RU", Locale.ENGLISH),
        )
    }

    @Test
    fun emptySystemTagUsesTheDefaultLanguage() {
        assertEquals(
            "Системный (English)",
            TranslationScreenLogic.targetLabel("", "", Locale.ENGLISH),
        )
    }
}
