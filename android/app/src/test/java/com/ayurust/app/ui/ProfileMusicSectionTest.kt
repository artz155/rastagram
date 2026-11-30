package com.ayurust.app.ui

import com.ayurust.data.model.MusicTrack
import com.ayurust.data.model.PrivacyValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileMusicSectionTest {

    private fun track(
        id: Long = 1,
        title: String = "Track",
        performer: String = "Artist",
        durationSecs: Int = 215,
        mimeType: String = "audio/mpeg",
    ) = MusicTrack(
        documentId = id,
        title = title,
        performer = performer,
        durationSecs = durationSecs,
        mimeType = mimeType,
        size = 1_024,
        accessHash = id * 10,
        fileReference = byteArrayOf(id.toByte()),
    )

    @Test
    fun durationIsMinutesAndPaddedSeconds() {
        assertEquals("3:35", profileMusicDuration(215))
        assertEquals("0:07", profileMusicDuration(7))
        assertEquals("10:00", profileMusicDuration(600))
        // Telegram did not report a duration: the UI omits it instead of
        // pretending the track is zero seconds long.
        assertEquals("", profileMusicDuration(0))
        assertEquals("", profileMusicDuration(-5))
    }

    @Test
    fun subtitleJoinsPerformerAndDuration() {
        assertEquals("Artist · 3:35", profileMusicSubtitle(track()))
        assertEquals("3:35", profileMusicSubtitle(track(performer = "  ")))
        assertEquals("Artist", profileMusicSubtitle(track(durationSecs = 0)))
        assertNull(profileMusicSubtitle(track(performer = "", durationSecs = 0)))
    }

    @Test
    fun extensionFollowsTheMimeType() {
        assertEquals("mp3", profileMusicExtension("audio/mpeg"))
        assertEquals("m4a", profileMusicExtension("audio/mp4"))
        assertEquals("m4a", profileMusicExtension("audio/x-m4a"))
        assertEquals("ogg", profileMusicExtension("audio/ogg"))
        assertEquals("flac", profileMusicExtension("audio/x-flac"))
        assertEquals("wav", profileMusicExtension("audio/wav"))
        // Parameters and case are ignored; unknown audio still gets a file.
        assertEquals("mp3", profileMusicExtension("Audio/MPEG; charset=binary"))
        assertEquals("audio", profileMusicExtension("application/octet-stream"))
    }

    @Test
    fun reorderMovesOnePositionAndKeepsTheRest() {
        val tracks = listOf(track(1), track(2), track(3), track(4))

        assertEquals(listOf(1L, 3L, 2L, 4L), ProfileMusicOrder.move(tracks, 2, -1)!!.map { it.documentId })
        assertEquals(listOf(1L, 2L, 4L, 3L), ProfileMusicOrder.move(tracks, 2, 1)!!.map { it.documentId })
        assertEquals(listOf(2L, 1L, 3L, 4L), ProfileMusicOrder.move(tracks, 0, 1)!!.map { it.documentId })
        assertEquals(listOf(1L, 2L, 4L, 3L), ProfileMusicOrder.move(tracks, 3, -1)!!.map { it.documentId })

        // The ends and out-of-range indices are no-ops, so the UI can disable
        // the matching menu items without a second bounds check.
        assertNull(ProfileMusicOrder.move(tracks, 0, -1))
        assertNull(ProfileMusicOrder.move(tracks, 3, 1))
        assertNull(ProfileMusicOrder.move(tracks, 9, -1))
    }

    @Test
    fun afterIdNamesTheNewPredecessor() {
        val tracks = listOf(track(1), track(2), track(3), track(4))

        // Moving 3 up after 1.
        assertEquals(1L, ProfileMusicOrder.afterIdForMove(tracks, 2, -1))
        // Moving 3 down after the current 4.
        assertEquals(4L, ProfileMusicOrder.afterIdForMove(tracks, 2, 1))
        // Moving 2 up to the top has no predecessor.
        assertNull(ProfileMusicOrder.afterIdForMove(tracks, 1, -1))
        // Moving 1 down after 2.
        assertEquals(2L, ProfileMusicOrder.afterIdForMove(tracks, 0, 1))
    }

    @Test
    fun optimisticRemoveDropsOnlyTheRequestedTrack() {
        val tracks = listOf(track(1), track(2), track(3))
        assertEquals(
            listOf(1L, 3L),
            ProfileMusicOrder.without(tracks, 2).map { it.documentId },
        )
        // Removing an id that is not in the list is a no-op, so a repeated tap
        // cannot shrink the count twice.
        assertEquals(
            listOf(1L, 2L, 3L),
            ProfileMusicOrder.without(tracks, 9).map { it.documentId },
        )
    }

    @Test
    fun privacyLabelCoversEveryServerValue() {
        val strings = com.ayurust.ui.strings.UiStrings(
            mapOf(
                "privacyEverybody" to "everybody",
                "privacyContacts" to "contacts",
                "privacyNobody" to "nobody",
                "privacyCustom" to "custom",
            ),
        )
        assertEquals("everybody", savedMusicPrivacyLabel(PrivacyValue.EVERYBODY, strings))
        assertEquals("contacts", savedMusicPrivacyLabel(PrivacyValue.CONTACTS, strings))
        assertEquals("nobody", savedMusicPrivacyLabel(PrivacyValue.NOBODY, strings))
        assertEquals("custom", savedMusicPrivacyLabel(PrivacyValue.CUSTOM, strings))
        assertEquals("", savedMusicPrivacyLabel(null, strings))
    }

    @Test
    fun trackReferenceCarriesTheOptionalPredecessor() {
        val reference = track(id = 7).reference(afterId = 3)
        assertEquals(7L, reference.documentId)
        assertEquals(70L, reference.accessHash)
        assertEquals(3L, reference.afterId)
        assertEquals(byteArrayOf(7).toList(), reference.fileReference.toList())
        assertNull(track().reference().afterId)
    }
}
