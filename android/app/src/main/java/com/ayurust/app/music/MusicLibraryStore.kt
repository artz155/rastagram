package com.ayurust.app.music

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject

/** Persistent local music library; playlists are local to this installation. */
class MusicLibraryStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("ayu_music", Context.MODE_PRIVATE)

    @Synchronized
    fun load(): MusicLibrary {
        val raw = prefs.getString(KEY_LIBRARY, null) ?: return MusicLibrary()
        return runCatching { decode(raw) }.getOrDefault(MusicLibrary())
    }

    @Synchronized
    fun save(library: MusicLibrary) {
        prefs.edit().putString(KEY_LIBRARY, encode(library)).apply()
    }

    /** Reads title/artist/duration from a SAF audio document. */
    fun readTrack(context: Context, uri: Uri): MusicTrack {
        val resolver = context.contentResolver
        val displayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull().orEmpty()
        var title = displayName.substringBeforeLast('.').ifBlank { "Audio" }
        var artist = ""
        var duration = 0L
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }?.let { artist = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { duration = it }
            } finally {
                retriever.release()
            }
        }
        return MusicTrack(
            id = uri.toString(),
            uri = uri.toString(),
            title = title.take(120),
            artist = artist.take(120),
            durationMs = duration.coerceAtLeast(0L),
        )
    }

    private fun encode(library: MusicLibrary): String {
        val root = JSONObject()
        val tracks = JSONArray()
        library.tracks.forEach { track ->
            tracks.put(
                JSONObject()
                    .put("id", track.id)
                    .put("uri", track.uri)
                    .put("title", track.title)
                    .put("artist", track.artist)
                    .put("duration", track.durationMs),
            )
        }
        val playlists = JSONArray()
        library.playlists.forEach { playlist ->
            playlists.put(
                JSONObject()
                    .put("id", playlist.id)
                    .put("name", playlist.name)
                    .put("tracks", JSONArray(playlist.trackIds)),
            )
        }
        root.put("tracks", tracks)
        root.put("playlists", playlists)
        return root.toString()
    }

    private fun decode(raw: String): MusicLibrary {
        val root = JSONObject(raw)
        val tracks = mutableListOf<MusicTrack>()
        root.optJSONArray("tracks")?.let { array ->
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                tracks += MusicTrack(
                    id = item.optString("id"),
                    uri = item.optString("uri"),
                    title = item.optString("title"),
                    artist = item.optString("artist"),
                    durationMs = item.optLong("duration"),
                )
            }
        }
        val playlists = mutableListOf<MusicPlaylist>()
        root.optJSONArray("playlists")?.let { array ->
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val ids = mutableListOf<String>()
                item.optJSONArray("tracks")?.let { values ->
                    for (position in 0 until values.length()) {
                        values.optString(position).takeIf { it.isNotBlank() }?.let(ids::add)
                    }
                }
                playlists += MusicPlaylist(
                    id = item.optString("id"),
                    name = item.optString("name"),
                    trackIds = ids,
                )
            }
        }
        return MusicLibrary(tracks = tracks, playlists = playlists)
    }

    private companion object {
        const val KEY_LIBRARY = "library"
    }
}
