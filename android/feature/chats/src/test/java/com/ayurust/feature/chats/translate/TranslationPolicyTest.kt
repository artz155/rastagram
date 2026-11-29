package com.ayurust.feature.chats.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationPolicyTest {

    @Test
    fun effectiveTargetPrefersTheConfiguredTag() {
        assertEquals("ru", TranslationPolicy.effectiveTarget("ru-RU", "en-US"))
    }

    @Test
    fun effectiveTargetFallsBackToTheSystemTag() {
        assertEquals("de", TranslationPolicy.effectiveTarget("", "de-DE"))
        assertEquals("de", TranslationPolicy.effectiveTarget("xx", "de-DE"))
    }

    @Test
    fun effectiveTargetDefaultsToEnglish() {
        assertEquals("en", TranslationPolicy.effectiveTarget("", ""))
        assertEquals("en", TranslationPolicy.effectiveTarget("xx", "yy"))
    }

    @Test
    fun parseModeAcceptsKnownValuesInAnyCase() {
        assertEquals(TranslationMode.SERVER, TranslationPolicy.parseMode("server"))
        assertEquals(TranslationMode.OFFLINE, TranslationPolicy.parseMode("OFFLINE"))
        assertEquals(TranslationMode.AUTO, TranslationPolicy.parseMode(" Auto "))
    }

    @Test
    fun parseModeFallsBackToAutoForJunk() {
        assertEquals(TranslationMode.AUTO, TranslationPolicy.parseMode(null))
        assertEquals(TranslationMode.AUTO, TranslationPolicy.parseMode(""))
        assertEquals(TranslationMode.AUTO, TranslationPolicy.parseMode("fast"))
        assertEquals(TranslationMode.AUTO, TranslationPolicy.parseMode("сервер"))
    }

    @Test
    fun sanitizeTargetNormalizesKnownTags() {
        assertEquals("ru", TranslationPolicy.sanitizeTarget("ru-RU"))
        assertEquals("zh", TranslationPolicy.sanitizeTarget("zh-Hans"))
        assertEquals("tl", TranslationPolicy.sanitizeTarget("fil"))
    }

    @Test
    fun sanitizeTargetReturnsAnEmptyStringForSystemLanguage() {
        assertEquals("", TranslationPolicy.sanitizeTarget(null))
        assertEquals("", TranslationPolicy.sanitizeTarget(""))
        assertEquals("", TranslationPolicy.sanitizeTarget("xx"))
    }

    @Test
    fun chooseSourcePicksTheDetectedLanguageWithAModel() {
        assertEquals(
            "ru",
            TranslationPolicy.chooseSource(
                candidates = listOf("ru"),
                downloaded = setOf("ru"),
                targetTag = "en",
            ),
        )
    }

    @Test
    fun chooseSourceSkipsCandidatesWithoutModels() {
        assertEquals(
            "ru",
            TranslationPolicy.chooseSource(
                candidates = listOf("fr", "ru"),
                downloaded = setOf("ru"),
                targetTag = "en",
            ),
        )
    }

    @Test
    fun chooseSourceKeepsTheTargetLanguageWhenTheMessageIsAlreadyInIt() {
        assertEquals(
            "en",
            TranslationPolicy.chooseSource(
                candidates = listOf("en"),
                downloaded = setOf("en"),
                targetTag = "en",
            ),
        )
    }

    @Test
    fun chooseSourceReturnsNullWithoutDownloadedModels() {
        assertNull(
            TranslationPolicy.chooseSource(
                candidates = listOf("ru"),
                downloaded = emptySet(),
                targetTag = "en",
            ),
        )
    }

    @Test
    fun chooseSourceReturnsNullForEmptyCandidates() {
        assertNull(
            TranslationPolicy.chooseSource(
                candidates = emptyList(),
                downloaded = setOf("ru", "en"),
                targetTag = "en",
            ),
        )
    }

    @Test
    fun chooseSourceReturnsNullForAnUnsupportedTarget() {
        assertNull(
            TranslationPolicy.chooseSource(
                candidates = listOf("ru"),
                downloaded = setOf("ru"),
                targetTag = "xx",
            ),
        )
    }

    @Test
    fun chooseSourceNormalizesBothSides() {
        assertEquals(
            "ru",
            TranslationPolicy.chooseSource(
                candidates = listOf("ru-RU", "xx"),
                downloaded = setOf("RU-ru"),
                targetTag = "en-US",
            ),
        )
    }

    @Test
    fun chooseSourceSkipsUndetectableCandidates() {
        assertEquals(
            "de",
            TranslationPolicy.chooseSource(
                candidates = listOf("und", "de"),
                downloaded = setOf("de"),
                targetTag = "en",
            ),
        )
    }

    @Test
    fun chunkTextKeepsAShortTextWhole() {
        assertEquals(listOf("Hello world"), TranslationPolicy.chunkText("Hello world"))
    }

    @Test
    fun chunkTextTreatsTextAtTheLimitAsOneChunk() {
        val text = "a".repeat(10)
        assertEquals(listOf(text), TranslationPolicy.chunkText(text, maxChars = 10))
    }

    @Test
    fun chunkTextReturnsNothingForEmptyOrBlankText() {
        assertEquals(emptyList<String>(), TranslationPolicy.chunkText(""))
        assertEquals(emptyList<String>(), TranslationPolicy.chunkText("   "))
        assertEquals(emptyList<String>(), TranslationPolicy.chunkText("\n\n"))
    }

    @Test
    fun chunkTextKeepsTextAtWhitespaceBoundaries() {
        val text = "aaaa bbbb cccc"
        val chunks = TranslationPolicy.chunkText(text, maxChars = 6)
        assertEquals(listOf("aaaa ", "bbbb ", "cccc"), chunks)
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun chunkTextEndsAChunkWithTheNewline() {
        val text = "line one\nline two"
        val chunks = TranslationPolicy.chunkText(text, maxChars = 10)
        assertEquals(2, chunks.size)
        assertTrue(chunks[0].endsWith("\n"))
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun chunkTextCutsASingleLongTokenAtTheLimit() {
        val text = "a".repeat(25)
        val chunks = TranslationPolicy.chunkText(text, maxChars = 10)
        assertEquals(listOf("a".repeat(10), "a".repeat(10), "a".repeat(5)), chunks)
        assertTrue(chunks.all { it.length <= 10 })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun chunkTextNeverSplitsASurrogatePair() {
        val text = "a".repeat(9) + "😀" + "bbb"
        val chunks = TranslationPolicy.chunkText(text, maxChars = 10)
        assertEquals(9, chunks[0].length)
        assertTrue(chunks[1].startsWith("😀"))
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun chunkTextHandlesAnEmojiAtTheVeryLimit() {
        val text = "a".repeat(8) + "😀" + "bb"
        val chunks = TranslationPolicy.chunkText(text, maxChars = 9)
        assertEquals(text, chunks.joinToString(""))
        assertTrue(chunks.none { it.last().isHighSurrogate() })
    }

    @Test
    fun chunkTextUsesAWhitespacePreferenceBeforeHardCuts() {
        val text = "word ".repeat(8)
        val chunks = TranslationPolicy.chunkText(text, maxChars = 10)
        assertTrue(chunks.all { it.length <= 10 })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun chunkTextReturnsTheWholeTextForANonPositiveLimit() {
        assertEquals(listOf("abc"), TranslationPolicy.chunkText("abc", maxChars = 0))
        assertEquals(listOf("abc"), TranslationPolicy.chunkText("abc", maxChars = -5))
    }

    @Test
    fun chunkTextSplitsTheDefaultLimit() {
        val text = "a".repeat(TranslationPolicy.MAX_CHUNK_CHARS + 1)
        val chunks = TranslationPolicy.chunkText(text)
        assertEquals(2, chunks.size)
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun translationLabelMarksOfflineTranslations() {
        assertEquals("EN → RU · offline", TranslationPolicy.translationLabel("en", "ru", true))
        assertEquals("EN → RU", TranslationPolicy.translationLabel("en", "ru", false))
    }

    @Test
    fun translationLabelNormalizesAndUppercasesTags() {
        assertEquals("EN → RU", TranslationPolicy.translationLabel("en-US", "ru-RU", false))
        assertEquals("HE → EN", TranslationPolicy.translationLabel("iw", "en", false))
    }

    @Test
    fun translationLabelKeepsUnknownTagsVisible() {
        assertEquals("XX → EN", TranslationPolicy.translationLabel("xx", "en", false))
    }
}
