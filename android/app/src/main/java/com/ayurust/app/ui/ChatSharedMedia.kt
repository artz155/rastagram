package com.ayurust.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ayurust.app.AppContainer
import com.ayurust.app.ui.components.TelegramSectionHeader
import com.ayurust.app.ui.components.TelegramSettingsRow
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Message
import com.ayurust.ui.components.formatListTimestamp
import com.ayurust.ui.strings.LocalUiStrings
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val SHARED_MEDIA_LIMIT = 50
/** How many previews of an opened tab are fetched eagerly; the rest stay icons. */
private const val SHARED_MEDIA_PREVIEW_LIMIT = 12
private const val TILE_COLUMNS = 3

/**
 * Bounds thumbnail requests from the shared-media grid: without it every tile
 * of a non-lazy grid would hit the single MTProto session at once.
 */
private val sharedMediaPreviewPermits = Semaphore(3)

/**
 * Shared-media block of the chat-info screen. Each tab is fetched on its first
 * activation and kept in this composable's state, so switching tabs never
 * reloads the screen or the network. Tapping a row asks the caller to open the
 * chat at that message.
 */
@Composable
internal fun SharedMediaSection(
    container: AppContainer,
    chatId: Long,
    onOpenMessage: (Long) -> Unit,
) {
    val strings = LocalUiStrings.current
    var tab by remember(chatId) { mutableStateOf(SharedMediaTab.MEDIA) }
    var results by remember(chatId) {
        mutableStateOf<Map<SharedMediaTab, List<Message>>>(emptyMap())
    }
    var failedTabs by remember(chatId) { mutableStateOf<Set<SharedMediaTab>>(emptySet()) }
    var reload by remember(chatId) { mutableIntStateOf(0) }

    LaunchedEffect(chatId, tab, reload) {
        if (results.containsKey(tab)) return@LaunchedEffect
        failedTabs = failedTabs - tab
        val loaded = container.telegramRepository
            .searchMedia(chatId, tab.filter, "", SHARED_MEDIA_LIMIT)
            .getOrNull()
        if (loaded != null) {
            results = results + (tab to cleanSharedMedia(loaded))
        } else {
            failedTabs = failedTabs + tab
        }
    }

    val items = results[tab]
    TelegramSectionHeader(
        title = strings.sharedMedia,
        trailing = {
            if (!items.isNullOrEmpty()) {
                Text(
                    "${items.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SharedMediaTab.entries.forEach { candidate ->
            key(candidate) {
                FilterChip(
                    selected = tab == candidate,
                    onClick = { tab = candidate },
                    label = { Text(sharedMediaTitle(candidate, strings)) },
                )
            }
        }
    }
    when {
        tab in failedTabs -> Column(
            modifier = Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(
                strings.sharedMediaUnavailable,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(
                onClick = {
                    failedTabs = failedTabs - tab
                    reload += 1
                },
            ) { Text(strings.retry) }
        }

        items == null -> Box(
            modifier = Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .height(64.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }

        items.isEmpty() -> Text(
            strings.sharedMediaEmpty,
            modifier = Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        tab == SharedMediaTab.MEDIA -> SharedMediaGrid(
            container = container,
            chatId = chatId,
            items = items.orEmpty(),
            onOpenMessage = onOpenMessage,
        )

        else -> SharedMediaRows(
            tab = tab,
            items = items.orEmpty(),
            onOpenMessage = onOpenMessage,
        )
    }
}

@Composable
private fun SharedMediaGrid(
    container: AppContainer,
    chatId: Long,
    items: List<Message>,
    onOpenMessage: (Long) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        items.withIndex().chunked(TILE_COLUMNS).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                rowItems.forEach { (index, message) ->
                    key(message.id) {
                        SharedMediaTile(
                            container = container,
                            chatId = chatId,
                            message = message,
                            loadPreview = index < SHARED_MEDIA_PREVIEW_LIMIT,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenMessage(message.id) },
                        )
                    }
                }
                repeat(TILE_COLUMNS - rowItems.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SharedMediaTile(
    container: AppContainer,
    chatId: Long,
    message: Message,
    loadPreview: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val strings = LocalUiStrings.current
    // The producer assigns `value`; the checker misfires under K2 UAST
    // resolution (b/349411310).
    @Suppress("ProduceStateDoesNotAssignValue")
    val preview by produceState<ImageBitmap?>(
        initialValue = null,
        chatId,
        message.id,
        loadPreview,
    ) {
        if (loadPreview) {
            value = sharedMediaPreviewPermits.withPermit {
                withContext(Dispatchers.IO) {
                    loadThumbnail(container, chatId, message.id)
                }
            }
        }
    }
    val video = message.media?.kind == MediaKind.VIDEO ||
        message.media?.kind == MediaKind.ANIMATION ||
        message.media?.kind == MediaKind.VIDEO_NOTE
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(
                role = Role.Button,
                onClickLabel = strings.sharedMediaOpen,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = preview
        when {
            bitmap != null -> Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            video -> Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            else -> Icon(
                Icons.Filled.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (video && bitmap != null) {
            Box(
                modifier = Modifier.size(32.dp)
                    .background(Color.Black.copy(alpha = 0.35f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun SharedMediaRows(
    tab: SharedMediaTab,
    items: List<Message>,
    onOpenMessage: (Long) -> Unit,
) {
    val strings = LocalUiStrings.current
    val icon = when (tab) {
        SharedMediaTab.FILES -> Icons.Filled.InsertDriveFile
        SharedMediaTab.VOICE -> Icons.Filled.Mic
        SharedMediaTab.LINKS -> Icons.Filled.Link
        SharedMediaTab.MUSIC -> Icons.Filled.MusicNote
        SharedMediaTab.MEDIA -> Icons.Filled.Image
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        items.forEachIndexed { index, message ->
            key(message.id) {
                TelegramSettingsRow(
                    title = sharedMediaRowTitle(message, strings),
                    subtitle = sharedMediaRowSubtitle(
                        message,
                        formatListTimestamp(message.sentAt),
                    ).takeIf { it.isNotBlank() },
                    icon = icon,
                    divider = index != items.lastIndex,
                    onClick = { onOpenMessage(message.id) },
                )
            }
        }
    }
}

/** Disk-cached 320 px preview of one photo/video message, decoded off the UI thread. */
private suspend fun loadThumbnail(
    container: AppContainer,
    chatId: Long,
    messageId: Long,
): ImageBitmap? {
    // Same directory and size as the conversation's ThumbnailStore, so an
    // already cached preview is reused instead of downloaded again at 320px.
    val dir = File(container.appContext.cacheDir, "media/thumbs/$chatId").apply { mkdirs() }
    val file = File(dir, "$messageId.jpg")
    if (!file.isFile || file.length() == 0L) {
        container.telegramRepository
            .downloadThumbnail(chatId, messageId, file.absolutePath, 320)
    }
    if (!file.isFile || file.length() == 0L) return null
    return BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
}
