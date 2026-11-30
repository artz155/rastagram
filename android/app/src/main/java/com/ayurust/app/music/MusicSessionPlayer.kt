package com.ayurust.app.music

import android.annotation.SuppressLint
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.SimpleBasePlayer.MediaItemData
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Adapts the app-wide [MusicPlayerController] (a `MediaPlayer` with its own
 * queue state) to Media3's [Player] contract so one player serves both the
 * in-app controls and the system media session.
 *
 * The adapter owns no playback resources: every command is forwarded to the
 * controller, and [getState] is rebuilt from its [MusicPlayerController.state].
 * That keeps the lockscreen, notification and profile music rows in sync
 * without a second queue.
 */
@SuppressLint("UnsafeOptInUsageError")
class MusicSessionPlayer(
    private val controller: MusicPlayerController,
) : SimpleBasePlayer(Looper.getMainLooper()) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            controller.state.collect { invalidateState() }
        }
    }

    override fun getState(): State {
        val snapshot = controller.state.value
        val builder = State.Builder()
            .setAvailableCommands(COMMANDS)
            .setPlayWhenReady(
                snapshot.playing,
                Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            )
            .setPlaybackState(
                if (snapshot.track == null) Player.STATE_IDLE else Player.STATE_READY,
            )
            .setContentPositionMs(snapshot.positionMs.coerceAtLeast(0L))
            .setIsLoading(false)
        if (snapshot.track != null) {
            builder.setPlaylist(
                snapshot.queue.mapIndexed { index, track -> mediaItemData(track, index) },
            )
            if (snapshot.index in snapshot.queue.indices) {
                builder.setCurrentMediaItemIndex(snapshot.index)
            }
        }
        return builder.build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady != controller.state.value.playing) controller.toggle()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> {
        if (controller.state.value.playing) controller.toggle()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        val snapshot = controller.state.value
        if (mediaItemIndex != C.INDEX_UNSET && mediaItemIndex != snapshot.index) {
            controller.play(snapshot.queue, mediaItemIndex)
        }
        if (positionMs != C.TIME_UNSET) controller.seekTo(positionMs)
        return Futures.immediateVoidFuture()
    }

    // The controller owns the queue; external playlist edits are acknowledged
    // without changing it so a system controller cannot desync the two.
    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleAddMediaItems(
        index: Int,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleMoveMediaItems(
        fromIndex: Int,
        toIndex: Int,
        newIndex: Int,
    ): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleRemoveMediaItems(
        fromIndex: Int,
        toIndex: Int,
    ): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> =
        Futures.immediateVoidFuture()

    override fun handleSetShuffleModeEnabled(enabled: Boolean): ListenableFuture<*> =
        Futures.immediateVoidFuture()

    override fun handleSetPlaybackParameters(
        playbackParameters: androidx.media3.common.PlaybackParameters,
    ): ListenableFuture<*> = Futures.immediateVoidFuture()

    /** Releases only the state observer; playback still belongs to the controller. */
    fun close() {
        scope.cancel()
    }

    private fun mediaItemData(track: MusicTrack, index: Int): MediaItemData {
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title.ifBlank { track.uri.substringAfterLast('/') })
            .setArtist(track.artist)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .build()
        val item = MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(track.uri)
            .setMediaMetadata(metadata)
            .build()
        return MediaItemData.Builder("${track.id}#$index")
            .setMediaItem(item)
            .setDurationUs(
                if (track.durationMs > 0) track.durationMs * 1_000L else C.TIME_UNSET,
            )
            .build()
    }

    private companion object {
        val COMMANDS: Player.Commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_PREPARE,
                Player.COMMAND_STOP,
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_METADATA,
            )
            .build()
    }
}
