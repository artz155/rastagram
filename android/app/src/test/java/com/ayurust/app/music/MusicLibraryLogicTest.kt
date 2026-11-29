package com.ayurust.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicLibraryLogicTest {

    private fun track(id: String, uri: String = "content://$id") = MusicTrack(
        id = id,
        uri = uri,
        title = "Track $id",
        artist = "Artist",
        durationMs = 60_000,
    )

    @Test
    fun addTrackDeduplicatesByIdAndUri() {
        val library = MusicLibraryLogic.addTrack(
            MusicLibraryLogic.addTrack(MusicLibrary(), track("1")),
            track("1"),
        )
        val sameUri = MusicLibraryLogic.addTrack(library, track("2", "content://1"))
        assertEquals(1, sameUri.tracks.size)
        assertEquals("1", sameUri.tracks.single().id)
    }

    @Test
    fun removingTrackAlsoRemovesItFromPlaylists() {
        var library = MusicLibraryLogic.addTrack(MusicLibrary(), track("1"))
        library = MusicLibraryLogic.addTrack(library, track("2"))
        val (withPlaylist, playlist) = MusicLibraryLogic.createPlaylist(library, "Road")
        assertNotNull(playlist)
        library = MusicLibraryLogic.addToPlaylist(withPlaylist, playlist!!.id, "1")
        library = MusicLibraryLogic.addToPlaylist(library, playlist.id, "2")

        val cleaned = MusicLibraryLogic.removeTrack(library, "1")

        assertEquals(listOf("2"), cleaned.tracks.map { it.id })
        assertEquals(listOf("2"), cleaned.playlists.single().trackIds)
    }

    @Test
    fun playlistNamesAreTrimmedAndValidated() {
        assertEquals("Road", MusicLibraryLogic.playlistName("  Road  "))
        assertNull(MusicLibraryLogic.playlistName("   "))
        assertNull(MusicLibraryLogic.playlistName("x".repeat(41)))
        assertNotNull(MusicLibraryLogic.playlistName("x".repeat(40)))
    }

    @Test
    fun duplicatePlaylistNameIsRejected() {
        val (library, first) = MusicLibraryLogic.createPlaylist(MusicLibrary(), "Road")
        assertNotNull(first)
        val (unchanged, second) = MusicLibraryLogic.createPlaylist(library, "road")
        assertNull(second)
        assertEquals(1, unchanged.playlists.size)
    }

    @Test
    fun queueIndexWrapsInBothDirections() {
        assertEquals(1, MusicLibraryLogic.nextIndex(0, 3, 1))
        assertEquals(0, MusicLibraryLogic.nextIndex(2, 3, 1))
        assertEquals(2, MusicLibraryLogic.nextIndex(0, 3, -1))
        assertEquals(-1, MusicLibraryLogic.nextIndex(0, 0))
        assertEquals(0, MusicLibraryLogic.nextIndex(99, 3))
    }

    @Test
    fun playlistFilterPreservesOrderAndSkipsUnknownIds() {
        var library = MusicLibraryLogic.addTrack(MusicLibrary(), track("1"))
        library = MusicLibraryLogic.addTrack(library, track("2"))
        val (withPlaylist, playlist) = MusicLibraryLogic.createPlaylist(library, "Road")
        library = MusicLibraryLogic.addToPlaylist(withPlaylist, playlist!!.id, "2")
        library = MusicLibraryLogic.addToPlaylist(library, playlist.id, "1")
        library = library.copy(
            playlists = library.playlists.map { it.copy(trackIds = it.trackIds + "missing") },
        )

        assertEquals(
            listOf("2", "1"),
            MusicLibraryLogic.playlistTracks(library, playlist.id).map { it.id },
        )
        assertEquals(2, MusicLibraryLogic.playlistTracks(library, null).size)
    }

    @Test
    fun removeFromPlaylistLeavesOtherPlaylistsAndTracks() {
        var library = MusicLibraryLogic.addTrack(MusicLibrary(), track("1"))
        val (first, one) = MusicLibraryLogic.createPlaylist(library, "One")
        val (second, two) = MusicLibraryLogic.createPlaylist(first, "Two")
        library = MusicLibraryLogic.addToPlaylist(second, one!!.id, "1")
        library = MusicLibraryLogic.addToPlaylist(library, two!!.id, "1")

        library = MusicLibraryLogic.removeFromPlaylist(library, one.id, "1")

        assertEquals(emptyList<String>(), library.playlists.first { it.id == one.id }.trackIds)
        assertEquals(listOf("1"), library.playlists.first { it.id == two.id }.trackIds)
        assertTrue(library.tracks.any { it.id == "1" })
    }
}
