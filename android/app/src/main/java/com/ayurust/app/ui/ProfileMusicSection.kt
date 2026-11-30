package com.ayurust.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramSectionGap
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.data.model.MusicTrack
import com.ayurust.data.model.SavedMusic
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** First page of saved music; the section does not paginate yet. */
private const val PROFILE_MUSIC_PAGE_LIMIT = 100

/** Cache subdirectory of downloaded profile tracks. */
private const val PROFILE_MUSIC_DIR = "profile_music"

/**
 * Read-only "Profile music" section backed by `users.getSavedMusic`.
 *
 * It is deliberately separate from [ProfileMusicCard]: that card shows the
 * local player, while these rows are server-side tracks that must be
 * downloaded into the app cache before playback. [userId] is 0 for the
 * signed-in account and the chat id of another user otherwise.
 */
@Composable
internal fun ProfileSavedMusicSection(
    container: AppContainer,
    userId: Long,
) {
    val strings = LocalUiStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playerState by container.musicPlayer.state.collectAsState()

    var page by remember(userId) { mutableStateOf<SavedMusic?>(null) }
    var loading by remember(userId) { mutableStateOf(true) }
    var loadFailed by remember(userId) { mutableStateOf(false) }
    var playFailed by remember(userId) { mutableStateOf(false) }
    var downloadingId by remember(userId) { mutableStateOf<Long?>(null) }

    LaunchedEffect(userId) {
        loading = true
        loadFailed = false
        container.telegramRepository.savedMusic(userId, limit = PROFILE_MUSIC_PAGE_LIMIT)
            .onSuccess { loaded ->
                page = loaded
                loading = false
            }
            .onFailure {
                loadFailed = true
                loading = false
            }
    }

    val play: (MusicTrack) -> Unit = { track ->
        if (downloadingId == null) {
            scope.launch {
                playFailed = false
                val file = profileMusicFile(context, track)
                if (!file.isFile || file.length() == 0L) {
                    downloadingId = track.documentId
                    val result = container.telegramRepository
                        .downloadSavedMusic(track.documentId, file.absolutePath)
                    downloadingId = null
                    if (result.isFailure || !file.isFile || file.length() == 0L) {
                        playFailed = true
                        return@launch
                    }
                }
                // One shared player: profile tracks and local files never play
                // over each other.
                container.musicPlayer.playFile(
                    path = file.absolutePath,
                    title = track.title,
                    artist = track.performer,
                    durationMs = track.durationSecs.coerceAtLeast(0) * 1_000L,
                )
            }
        }
    }

    TelegramSectionGap()
    TelegramSectionHeader(strings.profileMusic) {
        val loaded = page
        if (loaded != null && loaded.count > 0) {
            Text(
                text = String.format(Locale.getDefault(), strings.profileMusicCount, loaded.count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    when {
        loading -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp))
        }
        loadFailed -> TelegramSettingsRow(
            title = strings.profileMusicUnavailable,
            divider = false,
        )
        else -> {
            val tracks = page?.tracks.orEmpty()
            if (tracks.isEmpty()) {
                TelegramSettingsRow(title = strings.profileMusicEmpty, divider = false)
            } else {
                tracks.forEachIndexed { index, track ->
                    val current = playerState.track?.id == profileMusicTrackId(context, track)
                    TelegramSettingsRow(
                        title = track.title.trim().ifEmpty { strings.music },
                        subtitle = profileMusicSubtitle(track),
                        divider = index != tracks.lastIndex,
                        onClick = {
                            if (current) container.musicPlayer.toggle() else play(track)
                        },
                        trailing = {
                            if (downloadingId == track.documentId) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp))
                            } else {
                                IconButton(
                                    onClick = {
                                        if (current) container.musicPlayer.toggle() else play(track)
                                    },
                                ) {
                                    Icon(
                                        imageVector = if (current && playerState.playing) {
                                            Icons.Filled.Pause
                                        } else {
                                            Icons.Filled.PlayArrow
                                        },
                                        contentDescription = if (current && playerState.playing) {
                                            strings.pause
                                        } else {
                                            strings.play
                                        },
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        },
                    )
                }
            }
            if (playFailed) {
                TelegramSettingsRow(
                    title = strings.profileMusicUnavailable,
                    divider = false,
                )
            }
        }
    }
}

/** Deterministic cache path: one file per document, extension from its MIME. */
private fun profileMusicFile(context: Context, track: MusicTrack): File {
    val directory = File(context.cacheDir, PROFILE_MUSIC_DIR)
    return File(directory, "${track.documentId}.${profileMusicExtension(track.mimeType)}")
}

/** Player identity for a cached profile track. */
private fun profileMusicTrackId(context: Context, track: MusicTrack): String =
    Uri.fromFile(profileMusicFile(context, track)).toString()

/** "performer · m: ss", omitting a missing performer or an unknown duration. */
internal fun profileMusicSubtitle(track: MusicTrack): String? {
    val duration = profileMusicDuration(track.durationSecs)
    return listOf(track.performer.trim(), duration)
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
        .ifEmpty { null }
}

/** `m:ss` for a positive duration; empty when Telegram did not report one. */
internal fun profileMusicDuration(durationSecs: Int): String {
    if (durationSecs <= 0) return ""
    val minutes = durationSecs / 60
    val seconds = durationSecs % 60
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

/** Container extension for a downloaded track; unknown types stay playable. */
internal fun profileMusicExtension(mimeType: String): String = when (
    mimeType.substringBefore(';').trim().lowercase(Locale.US)
) {
    "audio/mpeg", "audio/mp3" -> "mp3"
    "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
    "audio/ogg", "audio/opus" -> "ogg"
    "audio/flac", "audio/x-flac" -> "flac"
    "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
    else -> "audio"
}
