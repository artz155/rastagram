package com.ayurust.app.music

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.ui.components.PixelGlyph
import com.ayurust.ui.components.PixelIcon
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicScreen(container: AppContainer, onBack: () -> Unit) {
    val strings = LocalUiStrings.current
    val context = LocalContext.current
    val store = container.musicLibrary
    val player = container.musicPlayer
    val scope = rememberCoroutineScope()
    val playback by player.state.collectAsState()
    var library by remember { mutableStateOf(store.load()) }
    var selectedPlaylist by remember { mutableStateOf<String?>(null) }
    var createDialog by remember { mutableStateOf(false) }
    var addTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var playlistName by remember { mutableStateOf("") }

    fun persist(updated: MusicLibrary) {
        library = updated
        store.save(updated)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                val track = withContext(Dispatchers.IO) { store.readTrack(context, uri) }
                persist(MusicLibraryLogic.addTrack(library, track))
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(strings.music) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    IconButton(onClick = { picker.launch(arrayOf("audio/*")) }) {
                        Icon(Icons.Filled.Add, contentDescription = strings.musicAddTrack)
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (playback.track != null) {
                NowPlayingCard(playback, player)
            }
            Text(
                strings.musicLocalOnly,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    strings.musicPlaylists,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { createDialog = true }) {
                    Text(strings.musicNewPlaylist)
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                item(key = "playlist-all") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selectedPlaylist == null,
                            onClick = { selectedPlaylist = null },
                            label = { Text(strings.all) },
                        )
                        library.playlists.forEach { playlist ->
                            FilterChip(
                                selected = selectedPlaylist == playlist.id,
                                onClick = { selectedPlaylist = playlist.id },
                                label = { Text(playlist.name, maxLines = 1) },
                            )
                        }
                    }
                }
                val visible = MusicLibraryLogic.playlistTracks(library, selectedPlaylist)
                if (visible.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            strings.musicEmpty,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                } else {
                    items(visible, key = { it.id }) { track ->
                        MusicTrackRow(
                            track = track,
                            playing = playback.track?.id == track.id && playback.playing,
                            onPlay = {
                                player.play(visible, visible.indexOf(track))
                            },
                            onAdd = { addTrack = track },
                        )
                    }
                }
            }
        }
    }

    if (createDialog) {
        AlertDialog(
            onDismissRequest = { createDialog = false },
            title = { Text(strings.musicNewPlaylist) },
            text = {
                OutlinedTextField(
                    value = playlistName,
                    onValueChange = { playlistName = it },
                    label = { Text(strings.musicPlaylistName) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = MusicLibraryLogic.playlistName(playlistName) != null,
                    onClick = {
                        val (updated, _) = MusicLibraryLogic.createPlaylist(library, playlistName)
                        persist(updated)
                        playlistName = ""
                        createDialog = false
                    },
                ) { Text(strings.save) }
            },
            dismissButton = {
                TextButton(onClick = { createDialog = false }) { Text(strings.cancel) }
            },
        )
    }

    addTrack?.let { track ->
        AlertDialog(
            onDismissRequest = { addTrack = null },
            title = { Text(strings.musicAddToPlaylist) },
            text = {
                Column {
                    if (library.playlists.isEmpty()) {
                        Text(strings.musicNoPlaylists)
                    } else {
                        library.playlists.forEach { playlist ->
                            TextButton(
                                onClick = {
                                    persist(
                                        MusicLibraryLogic.addToPlaylist(
                                            library,
                                            playlist.id,
                                            track.id,
                                        ),
                                    )
                                    addTrack = null
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(playlist.name, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { addTrack = null }) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun NowPlayingCard(
    state: MusicPlayerState,
    player: MusicPlayerController,
) {
    val strings = LocalUiStrings.current
    val duration = state.durationMs.coerceAtLeast(0L)
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(28.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                strings.musicNowPlaying,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(52.dp)
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            RoundedCornerShape(14.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    PixelIcon(
                        glyph = PixelGlyph.MUSIC,
                        size = 26.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.track?.title.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        state.track?.artist?.takeIf { it.isNotBlank() } ?: "—",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Slider(
                value = state.positionMs.coerceIn(0L, duration).toFloat(),
                onValueChange = { player.seekTo(it.toLong()) },
                valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = player::previous) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = strings.music)
                }
                IconButton(
                    onClick = player::toggle,
                    modifier = Modifier.size(58.dp),
                ) {
                    Icon(
                        if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = strings.music,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = player::next) {
                    Icon(Icons.Filled.SkipNext, contentDescription = strings.music)
                }
            }
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun MusicTrackRow(
    track: MusicTrack,
    playing: Boolean,
    onPlay: () -> Unit,
    onAdd: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist.takeIf { it.isNotBlank() } ?: formatDuration(track.durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onAdd) {
            Icon(Icons.Filled.PlaylistAdd, contentDescription = null)
        }
    }
}

private fun formatDuration(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(total / 60L, total % 60L)
}
