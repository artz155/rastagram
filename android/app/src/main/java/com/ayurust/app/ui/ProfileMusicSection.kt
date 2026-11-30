package com.ayurust.app.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.ayurust.data.model.PrivacyValue
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** First page of saved music; the section does not paginate yet. */
private const val PROFILE_MUSIC_PAGE_LIMIT = 100

/** Cache subdirectory of downloaded profile tracks. */
private const val PROFILE_MUSIC_DIR = "profile_music"

/**
 * "Profile music" section backed by `users.getSavedMusic`.
 *
 * On the signed-in account ([userId] = 0) rows can be removed and reordered
 * with `account.saveMusic`; on another profile a row can be saved to the
 * account. Both actions update the list optimistically and roll the change
 * back when Telegram rejects it, then reload the page so the server order wins.
 *
 * It is deliberately separate from [ProfileMusicCard]: that card shows the
 * local player, while these rows are server-side tracks that must be
 * downloaded into the app cache before playback.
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
    val isOwnProfile = userId == 0L

    var tracks by remember(userId) { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var count by remember(userId) { mutableIntStateOf(0) }
    var loading by remember(userId) { mutableStateOf(true) }
    var loadFailed by remember(userId) { mutableStateOf(false) }
    var playFailed by remember(userId) { mutableStateOf(false) }
    var actionFailed by remember(userId) { mutableStateOf(false) }
    var savedNotice by remember(userId) { mutableStateOf(false) }
    var downloadingId by remember(userId) { mutableStateOf<Long?>(null) }
    var busyId by remember(userId) { mutableStateOf<Long?>(null) }
    var menuFor by remember(userId) { mutableStateOf<Long?>(null) }
    var savedHere by remember(userId) { mutableStateOf<Set<Long>>(emptySet()) }
    var privacy by remember(userId) { mutableStateOf<PrivacyValue?>(null) }
    var privacyOpen by remember(userId) { mutableStateOf(false) }

    suspend fun refresh() {
        container.telegramRepository.savedMusic(userId, limit = PROFILE_MUSIC_PAGE_LIMIT)
            .onSuccess { page ->
                tracks = page.tracks
                count = page.count
                loadFailed = false
            }
    }

    LaunchedEffect(userId) {
        loading = true
        loadFailed = false
        container.telegramRepository.savedMusic(userId, limit = PROFILE_MUSIC_PAGE_LIMIT)
            .onSuccess { page ->
                tracks = page.tracks
                count = page.count
                loading = false
            }
            .onFailure {
                loadFailed = true
                loading = false
            }
        if (isOwnProfile) {
            container.telegramRepository.privacy("saved_music")
                .onSuccess { privacy = it }
        }
    }

    /**
     * Runs one `account.saveMusic` mutation with an optimistic list and puts
     * the previous snapshot back when the server says no. Only one mutation
     * runs at a time, so the rollback snapshot can never be stale.
     */
    fun mutate(
        track: MusicTrack,
        unsave: Boolean,
        afterId: Long?,
        optimistic: (List<MusicTrack>, Int) -> Pair<List<MusicTrack>, Int>,
    ) {
        if (busyId != null) return
        val previousTracks = tracks
        val previousCount = count
        val (nextTracks, nextCount) = optimistic(previousTracks, previousCount)
        tracks = nextTracks
        count = nextCount
        busyId = track.documentId
        actionFailed = false
        savedNotice = false
        scope.launch {
            val result = container.telegramRepository.saveMusic(track.reference(afterId), unsave)
            if (result.isSuccess) {
                refresh()
            } else {
                tracks = previousTracks
                count = previousCount
                actionFailed = true
            }
            busyId = null
        }
    }

    fun remove(track: MusicTrack) {
        mutate(track, unsave = true, afterId = null) { list, total ->
            ProfileMusicOrder.without(list, track.documentId) to (total - 1).coerceAtLeast(0)
        }
    }

    fun move(track: MusicTrack, index: Int, delta: Int) {
        val moved = ProfileMusicOrder.move(tracks, index, delta) ?: return
        val afterId = ProfileMusicOrder.afterIdForMove(tracks, index, delta)
        mutate(track, unsave = false, afterId = afterId) { _, total -> moved to total }
    }

    fun saveToOwnProfile(track: MusicTrack) {
        if (busyId != null || track.documentId in savedHere) return
        busyId = track.documentId
        actionFailed = false
        savedNotice = false
        savedHere = savedHere + track.documentId
        scope.launch {
            // No `after_id`: Telegram puts the song at the top of the list.
            container.telegramRepository.saveMusic(track.reference(), unsave = false)
                .onSuccess {
                    savedNotice = true
                    // Refresh the account list so the next visit to the own
                    // profile and Rust's document cache are up to date.
                    container.telegramRepository.savedMusic(0L, limit = PROFILE_MUSIC_PAGE_LIMIT)
                }
                .onFailure {
                    savedHere = savedHere - track.documentId
                    actionFailed = true
                }
            busyId = null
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
        if (count > 0) {
            Text(
                text = String.format(Locale.getDefault(), strings.profileMusicCount, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (isOwnProfile && privacy != null) {
        TelegramSettingsRow(
            title = strings.profileMusicPrivacy,
            subtitle = savedMusicPrivacyLabel(privacy, strings),
            divider = tracks.isNotEmpty(),
            onClick = { privacyOpen = true },
        )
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (downloadingId == track.documentId || busyId == track.documentId) {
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
                                    if (isOwnProfile) {
                                        Box {
                                            IconButton(
                                                onClick = { menuFor = track.documentId },
                                            ) {
                                                Icon(
                                                    Icons.Filled.MoreVert,
                                                    contentDescription = strings.profileMusicActions,
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = menuFor == track.documentId,
                                                onDismissRequest = { menuFor = null },
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text(strings.profileMusicMoveUp) },
                                                    enabled = index > 0,
                                                    onClick = {
                                                        menuFor = null
                                                        move(track, index, -1)
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(strings.profileMusicMoveDown) },
                                                    enabled = index < tracks.lastIndex,
                                                    onClick = {
                                                        menuFor = null
                                                        move(track, index, 1)
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(strings.profileMusicRemove) },
                                                    onClick = {
                                                        menuFor = null
                                                        remove(track)
                                                    },
                                                )
                                            }
                                        }
                                    } else {
                                        TextButton(
                                            onClick = { saveToOwnProfile(track) },
                                            enabled = track.documentId !in savedHere,
                                        ) {
                                            Text(
                                                if (track.documentId in savedHere) {
                                                    strings.profileMusicSaved
                                                } else {
                                                    strings.profileMusicSave
                                                },
                                            )
                                        }
                                    }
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
            if (actionFailed) {
                TelegramSettingsRow(
                    title = strings.profileMusicActionFailed,
                    divider = false,
                )
            }
            if (savedNotice) {
                TelegramSettingsRow(
                    title = strings.profileMusicSaved,
                    divider = false,
                )
            }
        }
    }

    if (privacyOpen) {
        val options = listOf(
            PrivacyValue.EVERYBODY to strings.privacyEverybody,
            PrivacyValue.CONTACTS to strings.privacyContacts,
            PrivacyValue.NOBODY to strings.privacyNobody,
        )
        AlertDialog(
            onDismissRequest = { privacyOpen = false },
            title = { Text(strings.profileMusicPrivacy) },
            text = {
                androidx.compose.foundation.layout.Column {
                    options.forEach { (value, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = privacy == value,
                                onClick = {
                                    privacyOpen = false
                                    val previous = privacy
                                    privacy = value
                                    actionFailed = false
                                    scope.launch {
                                        container.telegramRepository
                                            .setPrivacy("saved_music", value)
                                            .onFailure {
                                                privacy = previous
                                                actionFailed = true
                                            }
                                    }
                                },
                            )
                            Box(Modifier.width(12.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { privacyOpen = false }) { Text(strings.cancel) }
            },
        )
    }
}

/**
 * Pure reorder rules of the profile list, kept outside Compose so they can be
 * tested on the JVM without Telegram.
 *
 * Telegram's `account.saveMusic` takes the song that should precede the moved
 * one (`after_id`); omitting it means "move to the top". Moving down therefore
 * uses the original item at the destination as the predecessor, while moving
 * up uses the item just above the destination.
 */
internal object ProfileMusicOrder {

    /** The list after swapping one item by [delta] positions, or `null` if out of range. */
    fun move(tracks: List<MusicTrack>, index: Int, delta: Int): List<MusicTrack>? {
        if (index !in tracks.indices) return null
        val target = index + delta
        if (target !in tracks.indices) return null
        val result = tracks.toMutableList()
        val track = result.removeAt(index)
        result.add(target, track)
        return result
    }

    /** The list without [documentId]; the optimistic remove in the section. */
    fun without(tracks: List<MusicTrack>, documentId: Long): List<MusicTrack> =
        tracks.filterNot { it.documentId == documentId }

    /** `after_id` for the same move; `null` means "put it at the top". */
    fun afterIdForMove(tracks: List<MusicTrack>, index: Int, delta: Int): Long? {
        if (index !in tracks.indices) return null
        val target = index + delta
        if (target !in tracks.indices) return null
        return if (target < index) {
            tracks.getOrNull(target - 1)?.documentId
        } else {
            tracks[target].documentId
        }
    }
}

/** "Everybody", "My contacts", "Nobody" or "Custom" for the music privacy row. */
internal fun savedMusicPrivacyLabel(value: PrivacyValue?, strings: com.ayurust.ui.strings.UiStrings): String =
    when (value) {
        PrivacyValue.EVERYBODY -> strings.privacyEverybody
        PrivacyValue.CONTACTS -> strings.privacyContacts
        PrivacyValue.NOBODY -> strings.privacyNobody
        PrivacyValue.CUSTOM -> strings.privacyCustom
        null -> ""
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
