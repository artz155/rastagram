package com.ayurust.app.ui

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSharedMediaLogicTest {

    private fun media(
        kind: MediaKind = MediaKind.DOCUMENT,
        size: Long = 0L,
        name: String? = null,
    ) = MediaRef(
        id = "m",
        kind = kind,
        sizeBytes = size,
        mimeType = "application/octet-stream",
        fileName = name,
    )

    private fun message(
        id: Long,
        text: String = "",
        media: MediaRef? = null,
        sentAt: Long = 1_700_000_000L,
    ) = Message(
        id = id,
        chatId = 10L,
        senderId = 1L,
        sentAt = sentAt,
        text = text,
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = media,
    )

    @Test
    fun tabsUseTheRepositoryMediaKinds() {
        assertEquals(
            listOf("photo_video", "file", "voice", "link", "music"),
            SharedMediaTab.entries.map { it.filter },
        )
        assertEquals(SharedMediaTab.MEDIA, sharedMediaTab("photo_video"))
        assertEquals(SharedMediaTab.FILES, sharedMediaTab("file"))
        assertEquals(SharedMediaTab.VOICE, sharedMediaTab("voice"))
        assertEquals(SharedMediaTab.LINKS, sharedMediaTab("link"))
        assertEquals(SharedMediaTab.MUSIC, sharedMediaTab("music"))
        assertNull(sharedMediaTab("photo"))
        assertNull(sharedMediaTab(""))
    }

    @Test
    fun tabTitlesAreLocalized() {
        assertEquals("Media", sharedMediaTitle(SharedMediaTab.MEDIA, EnglishStrings))
        assertEquals("Files", sharedMediaTitle(SharedMediaTab.FILES, EnglishStrings))
        assertEquals("Voice", sharedMediaTitle(SharedMediaTab.VOICE, EnglishStrings))
        assertEquals("Links", sharedMediaTitle(SharedMediaTab.LINKS, EnglishStrings))
        assertEquals("Music", sharedMediaTitle(SharedMediaTab.MUSIC, EnglishStrings))

        assertEquals("Медиа", sharedMediaTitle(SharedMediaTab.MEDIA, RussianStrings))
        assertEquals("Файлы", sharedMediaTitle(SharedMediaTab.FILES, RussianStrings))
        assertEquals("Голосовые", sharedMediaTitle(SharedMediaTab.VOICE, RussianStrings))
        assertEquals("Ссылки", sharedMediaTitle(SharedMediaTab.LINKS, RussianStrings))
        assertEquals("Музыка", sharedMediaTitle(SharedMediaTab.MUSIC, RussianStrings))
    }

    @Test
    fun cleanSharedMediaDropsInvalidIdsAndKeepsTheFirstDuplicate() {
        val first = message(3, text = "first")
        val cleaned = cleanSharedMedia(
            listOf(
                message(0, text = "no id"),
                message(-1, text = "negative"),
                first,
                message(3, text = "duplicate"),
                message(7, text = "seven"),
            ),
        )

        assertEquals(listOf(3L, 7L), cleaned.map { it.id })
        assertEquals("first", cleaned.first().text)
    }

    @Test
    fun cleanSharedMediaKeepsTheServerOrder() {
        val cleaned = cleanSharedMedia(listOf(message(9), message(2), message(5)))
        assertEquals(listOf(9L, 2L, 5L), cleaned.map { it.id })
    }

    @Test
    fun rowTitlePrefersTheFileName() {
        val message = message(
            id = 1,
            text = "caption",
            media = media(name = "report.pdf"),
        )
        assertEquals("report.pdf", sharedMediaRowTitle(message, EnglishStrings))
    }

    @Test
    fun rowTitleFallsBackToTheFirstNonBlankTextLine() {
        val message = message(id = 1, text = "\n\n  https://example.com/page  \nsecond line")
        assertEquals(
            "https://example.com/page",
            sharedMediaRowTitle(message, EnglishStrings),
        )
    }

    @Test
    fun rowTitleFallsBackToTheMediaKindLabel() {
        assertEquals(
            "Voice",
            sharedMediaRowTitle(message(1, media = media(MediaKind.VOICE)), EnglishStrings),
        )
        assertEquals(
            "Музыка",
            sharedMediaRowTitle(message(2, media = media(MediaKind.AUDIO)), RussianStrings),
        )
        assertEquals(
            "Files",
            sharedMediaRowTitle(message(3, media = media(MediaKind.DOCUMENT)), EnglishStrings),
        )
        assertEquals(
            "Shared media",
            sharedMediaRowTitle(message(4), EnglishStrings),
        )
    }

    @Test
    fun rowTitleIsTruncatedToKeepOneLineRowsBounded() {
        val title = sharedMediaRowTitle(message(1, text = "a".repeat(140)), EnglishStrings)
        assertEquals(97, title.length)
        assertTrue(title.endsWith("…"))
    }

    @Test
    fun rowSubtitleJoinsSizeAndDate() {
        val message = message(
            id = 1,
            media = media(size = 2048L, name = "clip.mp4"),
        )
        assertEquals("2.0 KB · 3 Mar", sharedMediaRowSubtitle(message, "3 Mar"))
    }

    @Test
    fun rowSubtitleSkipsEmptyParts() {
        val sized = message(1, media = media(size = 512L))
        assertEquals("512 B", sharedMediaRowSubtitle(sized, " "))
        assertEquals("3 Mar", sharedMediaRowSubtitle(message(2), "3 Mar"))
        assertEquals("", sharedMediaRowSubtitle(message(3), ""))
        assertEquals("", sharedMediaRowSubtitle(message(4), "   "))
    }

    @Test
    fun newSharedMediaStringsExistInBothLanguages() {
        listOf(EnglishStrings, RussianStrings).forEach { strings ->
            listOf(
                strings.sharedMediaMedia,
                strings.sharedMediaUnavailable,
                strings.sharedMediaOpen,
            ).forEach { value ->
                assertTrue("Missing localized shared-media string", value.isNotBlank())
            }
            SharedMediaTab.entries.forEach { tab ->
                assertTrue(sharedMediaTitle(tab, strings).isNotBlank())
            }
        }
    }
}
