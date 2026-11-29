package com.ayurust.app.music

/** One local audio file imported by the user; [uri] is the persisted content URI. */
data class MusicTrack(
    val id: String,
    val uri: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
)

data class MusicPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<String>,
)

data class MusicLibrary(
    val tracks: List<MusicTrack> = emptyList(),
    val playlists: List<MusicPlaylist> = emptyList(),
)

/**
 * Pure playlist/queue rules shared by the profile card and the music screen.
 * Storage and MediaPlayer are deliberately outside this object so the rules can
 * be tested on the JVM.
 */
object MusicLibraryLogic {

    const val MAX_PLAYLIST_NAME = 40

    fun addTrack(library: MusicLibrary, track: MusicTrack): MusicLibrary {
        if (library.tracks.any { it.id == track.id || it.uri == track.uri }) return library
        return library.copy(tracks = library.tracks + track)
    }

    fun removeTrack(library: MusicLibrary, trackId: String): MusicLibrary {
        val tracks = library.tracks.filterNot { it.id == trackId }
        if (tracks.size == library.tracks.size &&
            library.playlists.none { trackId in it.trackIds }
        ) {
            return library
        }
        return library.copy(
            tracks = tracks,
            playlists = library.playlists.map { playlist ->
                if (trackId in playlist.trackIds) {
                    playlist.copy(trackIds = playlist.trackIds.filterNot { it == trackId })
                } else {
                    playlist
                }
            },
        )
    }

    fun playlistName(value: String): String? =
        value.trim().takeIf { it.isNotEmpty() && it.length <= MAX_PLAYLIST_NAME }

    fun createPlaylist(library: MusicLibrary, name: String): Pair<MusicLibrary, MusicPlaylist?> {
        val clean = playlistName(name) ?: return library to null
        if (library.playlists.any { it.name.equals(clean, ignoreCase = true) }) {
            return library to null
        }
        val playlist = MusicPlaylist(
            id = "pl-${library.playlists.size + 1}-${clean.hashCode()}",
            name = clean,
            trackIds = emptyList(),
        )
        return library.copy(playlists = library.playlists + playlist) to playlist
    }

    fun addToPlaylist(
        library: MusicLibrary,
        playlistId: String,
        trackId: String,
    ): MusicLibrary {
        if (library.tracks.none { it.id == trackId }) return library
        return library.copy(
            playlists = library.playlists.map { playlist ->
                if (playlist.id == playlistId && trackId !in playlist.trackIds) {
                    playlist.copy(trackIds = playlist.trackIds + trackId)
                } else {
                    playlist
                }
            },
        )
    }

    fun removeFromPlaylist(
        library: MusicLibrary,
        playlistId: String,
        trackId: String,
    ): MusicLibrary = library.copy(
        playlists = library.playlists.map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(trackIds = playlist.trackIds.filterNot { it == trackId })
            } else {
                playlist
            }
        },
    )

    fun playlistTracks(library: MusicLibrary, playlistId: String?): List<MusicTrack> {
        if (playlistId == null) return library.tracks
        val ids = library.playlists.firstOrNull { it.id == playlistId }?.trackIds.orEmpty()
        return ids.mapNotNull { id -> library.tracks.firstOrNull { it.id == id } }
    }

    /** Next queue position; [step] is +1/-1 and wraps at the ends. */
    fun nextIndex(current: Int, size: Int, step: Int = 1): Int {
        if (size <= 0) return -1
        if (current !in 0 until size) return 0
        return Math.floorMod(current + step, size)
    }
}
