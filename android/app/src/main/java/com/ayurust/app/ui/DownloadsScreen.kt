package com.ayurust.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.data.model.MediaKind
import com.ayurust.feature.chats.DownloadEntry
import com.ayurust.feature.chats.DownloadList
import com.ayurust.feature.chats.DownloadRegistry
import com.ayurust.feature.chats.DownloadRetryQueue
import com.ayurust.feature.chats.DownloadStatus
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.components.formatByteSize
import java.text.DateFormat
import java.util.Date

/**
 * Settings → Data & diagnostics → Downloads.
 *
 * Shows media downloads requested from chats, including ones whose chat has
 * since been closed. Finished entries stay after the process restarts only for
 * the current session; the actual files live in the media cache.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onOpenChat: (chatId: Long, messageId: Long) -> Unit,
) {
    val strings = LocalUiStrings.current
    val entries by DownloadRegistry.entries.collectAsState()
    val visible = DownloadList.visible(entries)
    val hasFinished = entries.any { it.status != DownloadStatus.RUNNING }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(strings.downloads) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                actions = {
                    if (hasFinished) {
                        TextButton(onClick = { DownloadRegistry.clearFinished() }) {
                            Text(strings.downloadsClearFinished)
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (visible.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.size(64.dp))
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.size(12.dp))
                Text(
                    text = strings.downloadsEmpty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(visible, key = { it.key }) { entry ->
                DownloadRow(
                    entry = entry,
                    onOpenChat = onOpenChat,
                )
            }
        }
    }
}

@Composable
private fun DownloadRow(
    entry: DownloadEntry,
    onOpenChat: (Long, Long) -> Unit,
) {
    val strings = LocalUiStrings.current
    val secondary = when (entry.status) {
        DownloadStatus.RUNNING -> strings.downloadsRunning
        DownloadStatus.DONE -> formatByteSize(entry.sizeBytes) + " · " +
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(entry.finishedAt ?: entry.startedAt))
        DownloadStatus.FAILED -> entry.error ?: strings.downloadsFailed
        DownloadStatus.CANCELLED -> strings.downloadsCancelled
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = entry.kind.icon(),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = secondary,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.status == DownloadStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (entry.status) {
            DownloadStatus.RUNNING -> CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
            )
            DownloadStatus.DONE -> TextButton(
                onClick = { onOpenChat(entry.chatId, entry.messageId) },
            ) { Text(strings.downloadsOpenChat) }
            DownloadStatus.FAILED, DownloadStatus.CANCELLED -> TextButton(
                onClick = {
                    DownloadRetryQueue.enqueue(entry.chatId, entry.messageId)
                    onOpenChat(entry.chatId, entry.messageId)
                },
            ) { Text(strings.downloadsRetry) }
        }
        if (entry.status != DownloadStatus.RUNNING) {
            IconButton(
                onClick = { DownloadRegistry.remove(entry.chatId, entry.messageId) },
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = strings.downloadsRemove,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun MediaKind?.icon(): ImageVector = when (this) {
    MediaKind.VIDEO, MediaKind.VIDEO_NOTE, MediaKind.ANIMATION -> Icons.Filled.Movie
    MediaKind.VOICE, MediaKind.AUDIO -> Icons.Filled.MusicNote
    MediaKind.STICKER -> Icons.Filled.StickyNote2
    MediaKind.PHOTO -> Icons.Filled.Description
    else -> Icons.Filled.Description
}
