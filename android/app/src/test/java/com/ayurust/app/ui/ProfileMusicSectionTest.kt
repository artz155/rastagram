package com.ayurust.app.ui

import com.ayurust.data.model.MusicTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileMusicSectionTest {

    private fun track(
        title: String = "Track",
        performer: String = "Artist",
        durationSecs: Int = 215,
        mimeType: String = "audio/mpeg",
    ) = MusicTrack(
        documentId = 1,
        title = title,
        performer = performer,
        durationSecs = durationSecs,
        mimeType = mimeType,
        size = 1_024,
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
}
