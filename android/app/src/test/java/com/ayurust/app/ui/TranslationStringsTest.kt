package com.ayurust.app.ui

import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every string of the offline-translation screen must exist in both bundled
 * languages: [com.ayurust.ui.strings.UiStrings.getValue] throws on a missing
 * key, so a forgotten `put` would crash the screen at runtime instead of
 * failing the build.
 */
class TranslationStringsTest {

    @Test
    fun translationScreenStringsExistInBothLanguages() {
        listOf(EnglishStrings, RussianStrings).forEach { strings ->
            listOf(
                strings.translationSettings,
                strings.translationSettingsDescription,
                strings.translationModeTitle,
                strings.translationModeServer,
                strings.translationModeServerDescription,
                strings.translationModeOffline,
                strings.translationModeOfflineDescription,
                strings.translationModeAuto,
                strings.translationModeAutoDescription,
                strings.translationTargetTitle,
                strings.translationTargetDescription,
                strings.translationSystemLanguage,
                strings.translationTargetDialogTitle,
                strings.translationAutoIncoming,
                strings.translationAutoIncomingDescription,
                strings.translationWifiOnly,
                strings.translationWifiOnlyDescription,
                strings.translationModelsTitle,
                strings.translationModelsSummary,
                strings.translationModelsDescription,
                strings.translationModelsSearch,
                strings.translationModelsEmpty,
                strings.translationModelsRefresh,
                strings.translationModelDownload,
                strings.translationModelDelete,
                strings.translationModelDownloaded,
                strings.translationModelNotDownloaded,
                strings.translationModelDownloading,
                strings.translationModelDownloadFailed,
                strings.translationModelDeleteFailed,
                strings.translatedOffline,
            ).forEach { value ->
                assertTrue("Missing localized translation string", value.isNotBlank())
            }
        }
    }

    @Test
    fun modelsSummaryKeepsBothPlaceholders() {
        listOf(EnglishStrings, RussianStrings).forEach { strings ->
            assertTrue(strings.translationModelsSummary.contains("{downloaded}"))
            assertTrue(strings.translationModelsSummary.contains("{total}"))
        }
    }
}
