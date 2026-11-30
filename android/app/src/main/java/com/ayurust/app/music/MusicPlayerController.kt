package com.ayurust.app.music

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MusicPlayerState(
    val track: MusicTrack? = null,
    val queue: List<MusicTrack> = emptyList(),
    val index: Int = -1,
    val playing: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
)

/**
 * One app-wide local audio player. The profile card and the full player screen
 * observe the same [StateFlow]; playback survives leaving the music screen.
 */
class MusicPlayerController(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(MusicPlayerState())
    val state: StateFlow<MusicPlayerState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var ticker: Job? = null

    fun play(tracks: List<MusicTrack>, index: Int) {
        if (tracks.isEmpty()) return
        val safeIndex = index.coerceIn(0, tracks.lastIndex)
        start(tracks[safeIndex], tracks, safeIndex)
    }

    /**
     * Plays one file outside the local library, such as a downloaded profile
     * track. Reuses this player so the shared controls keep working.
     */
    fun playFile(
        path: String,
        title: String,
        artist: String,
        durationMs: Long = 0L,
    ) {
        val file = java.io.File(path)
        if (!file.isFile) {
            _state.value = _state.value.copy(error = "file not found")
            return
        }
        val uri = Uri.fromFile(file).toString()
        val track = MusicTrack(
            id = uri,
            uri = uri,
            title = title.ifBlank { file.nameWithoutExtension },
            artist = artist,
            durationMs = durationMs.coerceAtLeast(0L),
        )
        start(track, listOf(track), 0)
    }

    fun toggle() {
        val current = _state.value
        val active = player ?: run {
            if (current.queue.isNotEmpty()) {
                play(current.queue, if (current.index >= 0) current.index else 0)
            }
            return
        }
        runCatching {
            if (active.isPlaying) {
                active.pause()
                stopTicker()
                _state.value = current.copy(playing = false, positionMs = active.currentPosition.toLong())
            } else {
                active.start()
                startTicker()
                _state.value = current.copy(playing = true, error = null)
            }
        }.onFailure { _state.value = current.copy(error = it.message) }
    }

    fun next() {
        val current = _state.value
        if (current.queue.isEmpty()) return
        val index = MusicLibraryLogic.nextIndex(current.index, current.queue.size, 1)
        play(current.queue, index)
    }

    fun previous() {
        val current = _state.value
        if (current.queue.isEmpty()) return
        val index = MusicLibraryLogic.nextIndex(current.index, current.queue.size, -1)
        play(current.queue, index)
    }

    fun seekTo(positionMs: Long) {
        val active = player ?: return
        val target = positionMs.coerceIn(0L, active.duration.toLong().coerceAtLeast(0L))
        runCatching { active.seekTo(target.toInt()) }
        _state.value = _state.value.copy(positionMs = target)
    }

    fun release() {
        stopTicker()
        runCatching { player?.release() }
        player = null
        MusicPlaybackService.stop(appContext)
        scope.cancel()
        _state.value = MusicPlayerState()
    }

    private fun start(track: MusicTrack, queue: List<MusicTrack>, index: Int) {
        stopTicker()
        runCatching { player?.release() }
        player = null
        // Playback is now visible to the system controls even before the file
        // is prepared; the session adapter reads the same state flow.
        MusicPlaybackService.start(appContext)
        _state.value = MusicPlayerState(
            track = track,
            queue = queue,
            index = index,
            durationMs = track.durationMs,
        )
        val created = MediaPlayer()
        player = created
        runCatching {
            created.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            created.setDataSource(appContext, Uri.parse(track.uri))
            created.setOnPreparedListener { prepared ->
                if (player !== prepared) return@setOnPreparedListener
                _state.value = _state.value.copy(
                    durationMs = prepared.duration.toLong().coerceAtLeast(track.durationMs),
                    playing = true,
                )
                prepared.start()
                startTicker()
            }
            created.setOnCompletionListener {
                if (player === created) next()
            }
            created.setOnErrorListener { _, what, extra ->
                if (player === created) {
                    runCatching { created.release() }
                    player = null
                }
                _state.value = _state.value.copy(
                    playing = false,
                    error = "audio error $what/$extra",
                )
                true
            }
            created.prepareAsync()
        }.onFailure { error ->
            if (player === created) {
                runCatching { created.release() }
                player = null
            }
            _state.value = _state.value.copy(error = error.message, playing = false)
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                val active = player ?: break
                val playing = runCatching { active.isPlaying }.getOrDefault(false)
                val position = runCatching { active.currentPosition.toLong() }.getOrDefault(0L)
                _state.value = _state.value.copy(playing = playing, positionMs = position)
                if (!playing) break
                delay(500L)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }
}
