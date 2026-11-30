package com.ayurust.app.music

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.ayurust.app.AyuApplication

/**
 * Foreground media session for the app-wide music player.
 *
 * `MediaSessionService` owns the notification, media buttons, lockscreen
 * controls and the foreground lifecycle. The actual decoding stays in the
 * shared [MusicPlayerController]: the service only adapts it through
 * [MusicSessionPlayer], so local files and profile music never spawn a second
 * player.
 */
@SuppressLint("UnsafeOptInUsageError")
class MusicPlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private var adapter: MusicSessionPlayer? = null

    override fun onCreate() {
        super.onCreate()
        val container = (application as AyuApplication).container
        val player = MusicSessionPlayer(container.musicPlayer)
        adapter = player
        session = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the task away must not keep a paused session in the shade.
        if (session?.player?.isPlaying != true) stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        session?.release()
        session = null
        adapter?.close()
        adapter = null
        super.onDestroy()
    }

    companion object {
        /** Starts the session when playback begins; safe to call repeatedly. */
        fun start(context: Context) {
            runCatching {
                context.startService(Intent(context, MusicPlaybackService::class.java))
            }
        }

        /** Stops the session when the owning container is released. */
        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, MusicPlaybackService::class.java))
            }
        }
    }
}
