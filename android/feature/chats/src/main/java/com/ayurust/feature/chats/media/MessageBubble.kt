package com.ayurust.feature.chats.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.components.formatMessageTime
import java.io.File
import java.util.Locale

/**
 * One conversation row: a Telegram-like bubble with text, media or both.
 *
 * The composable only receives a thumbnail *path*; decoded pixels stay in
 * Coil's memory cache, never in [com.ayurust.feature.chats.ChatUiState].
 * [onTap] opens the media (in-app viewer for photos, external app otherwise),
 * [onLongPress] shows the reply/delete/download menu.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun MessageBubble(
    message: Message,
    repliedTo: Message?,
    thumbnailPath: String?,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onReaction: (Message, String) -> Unit = { _, _ -> },
    selected: Boolean = false,
    voicePlayback: com.ayurust.feature.chats.VoicePlayback? = null,
    onVoiceToggle: (Message) -> Unit = {},
) {
    val media = message.media
    val outgoing = message.outgoing
    val sticker = media?.takeIf { it.kind == MediaKind.STICKER }
    Column {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
    ) {
        if (sticker != null && message.text.isBlank()) {
            Box(
                modifier = Modifier
                    .widthIn(max = 148.dp)
                    .combinedClickable(onClick = {}, onLongClick = onLongPress),
            ) {
                StickerImage(message, sticker, thumbnailPath)
            }
        } else {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 16.dp,
                    topEnd = 16.dp,
                    bottomStart = if (outgoing) 16.dp else 4.dp,
                    bottomEnd = if (outgoing) 4.dp else 16.dp,
                ),
                color = if (outgoing) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .then(
                        if (selected) {
                            Modifier.border(
                                2.dp,
                                MaterialTheme.colorScheme.primary,
                                RoundedCornerShape(16.dp),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .combinedClickable(onClick = onTap, onLongClick = onLongPress),
            ) {
                Column {
                    val replyToId = message.replyTo
                    if (replyToId != null) {
                        ReplyPreview(
                            repliedTo = repliedTo,
                            replyToId = replyToId,
                            modifier = Modifier.padding(start = 10.dp, top = 6.dp, end = 10.dp),
                        )
                    }
                    when (media?.kind) {
                        null -> TextContent(message)
                        MediaKind.PHOTO, MediaKind.ANIMATION, MediaKind.VIDEO ->
                            ImageContent(message, media, thumbnailPath)
                        MediaKind.VIDEO_NOTE -> VideoNoteContent(message, media, thumbnailPath)
                        MediaKind.VOICE -> VoiceContent(
                            message = message,
                            media = media,
                            playback = voicePlayback,
                            onToggle = onVoiceToggle,
                        )
                        MediaKind.AUDIO -> AudioContent(message, media)
                        MediaKind.DOCUMENT -> DocumentContent(message, media)
                        MediaKind.STICKER -> StickerContent(message, media, thumbnailPath)
                    }
                }
            }
        }
    }
    if (message.reactions.isNotEmpty()) {
        ReactionRow(
            message = message,
            outgoing = outgoing,
            onReaction = onReaction,
        )
    }
    }
}

/** Telegram-style reaction chips under the bubble; tapping toggles the account's reaction. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReactionRow(
    message: Message,
    outgoing: Boolean,
    onReaction: (Message, String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = if (outgoing) 0.dp else 8.dp,
                end = if (outgoing) 8.dp else 0.dp,
                top = 2.dp,
            ),
        horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
    ) {
        message.reactions.forEach { reaction ->
            val background = if (reaction.chosen) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = background,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .combinedClickable(
                        onClick = { onReaction(message, reaction.emoticon) },
                        onLongClick = {},
                    ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(reaction.emoticon, style = MaterialTheme.typography.labelMedium)
                    if (reaction.count > 1) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = reaction.count.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TextContent(message: Message) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        if (message.text.isNotEmpty()) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (message.deleted) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
        Spacer(Modifier.height(2.dp))
        MetaRow(message, Modifier.align(Alignment.End))
    }
}

@Composable
private fun ImageContent(message: Message, media: MediaRef, thumbnailPath: String?) {
    val aspect = media.aspectRatio()
    val width = 260.dp
    val height = (width / aspect).coerceIn(120.dp, 340.dp)
    Column {
        Box(Modifier.padding(3.dp)) {
            MediaThumbnail(
                media = media,
                path = thumbnailPath,
                modifier = Modifier
                    .width(width)
                    .height(height)
                    .clip(RoundedCornerShape(12.dp)),
            )
            if (media.kind == MediaKind.VIDEO) {
                PlayBadge(Modifier.align(Alignment.Center))
                media.durationSecs?.let { seconds ->
                    DurationPill(seconds, Modifier.align(Alignment.BottomStart).padding(6.dp))
                }
            }
            MetaPill(message, Modifier.align(Alignment.BottomEnd).padding(6.dp))
        }
        if (message.text.isNotBlank()) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun VideoNoteContent(message: Message, media: MediaRef, thumbnailPath: String?) {
    Column {
        Box(Modifier.padding(6.dp)) {
            MediaThumbnail(
                media = media,
                path = thumbnailPath,
                modifier = Modifier.size(200.dp).clip(CircleShape),
            )
            PlayBadge(Modifier.align(Alignment.Center), size = 56.dp)
            media.durationSecs?.let { seconds ->
                DurationPill(seconds, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
            }
        }
        MetaRow(message, Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 6.dp))
    }
}

@Composable
private fun VoiceContent(
    message: Message,
    media: MediaRef,
    playback: com.ayurust.feature.chats.VoicePlayback?,
    onToggle: (Message) -> Unit,
) {
    val active = playback?.takeIf { it.messageId == message.id }
    val progress = if (active != null && active.durationMs > 0L) {
        (active.positionMs.toFloat() / active.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(Modifier.width(240.dp)) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clickable { onToggle(message) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                if (active?.playing == true) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Waveform(media.id, Modifier.fillMaxWidth().height(22.dp))
                if (active != null) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
                Text(
                    text = formatDuration(
                        if (active != null && active.durationMs > 0L) {
                            (active.positionMs / 1000L).toInt()
                        } else {
                            media.durationSecs ?: 0
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        MetaRow(message, Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 6.dp))
    }
}

@Composable
private fun AudioContent(message: Message, media: MediaRef) {
    Column(Modifier.width(240.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(Icons.Filled.MusicNote)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = media.fileName?.ifBlank { null } ?: "Audio",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                media.durationSecs?.let { seconds ->
                    Text(
                        text = formatDuration(seconds),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        MetaRow(message, Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 6.dp))
    }
}

@Composable
private fun DocumentContent(message: Message, media: MediaRef) {
    Column(Modifier.width(240.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(Icons.Filled.Description)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = media.fileName?.ifBlank { null } ?: "Document",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatByteSize(media.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        MetaRow(message, Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 6.dp))
    }
}

@Composable
private fun StickerContent(message: Message, media: MediaRef, thumbnailPath: String?) {
    Column {
        StickerImage(message, media, thumbnailPath)
        if (message.text.isNotBlank()) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun StickerImage(message: Message, media: MediaRef, thumbnailPath: String?) {
    Box(Modifier.padding(3.dp)) {
        MediaThumbnail(
            media = media,
            path = thumbnailPath,
            modifier = Modifier.size(140.dp).clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Fit,
        )
        MetaPill(message, Modifier.align(Alignment.BottomEnd).padding(4.dp))
    }
}

@Composable
private fun MediaThumbnail(
    media: MediaRef,
    path: String?,
    modifier: Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    if (path != null) {
        AsyncImage(
            model = File(path),
            contentDescription = media.kind.name.lowercase(Locale.US).replace('_', ' '),
            contentScale = contentScale,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = placeholderIcon(media.kind),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(36.dp),
            )
        }
    }
}

@Composable
private fun PlayBadge(modifier: Modifier = Modifier, size: Dp = 48.dp) {
    Box(
        modifier = modifier
            .size(size)
            .background(Color.Black.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.6f),
        )
    }
}

@Composable
private fun DurationPill(seconds: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = Color.Black.copy(alpha = 0.5f),
        contentColor = Color.White,
    ) {
        Text(
            text = formatDuration(seconds),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Time and delivery ticks on a translucent scrim over a thumbnail. */
@Composable
private fun MetaPill(message: Message, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = Color.Black.copy(alpha = 0.5f),
        contentColor = Color.White,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(formatMessageTime(message.sentAt), style = MaterialTheme.typography.labelSmall)
            if (message.outgoing) {
                Spacer(Modifier.width(3.dp))
                Text(statusGlyph(message.status), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Time and delivery ticks inside the bubble body (no media behind them). */
@Composable
private fun MetaRow(message: Message, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (message.edited) {
            Text(
                text = "изм.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(4.dp))
        }
        if (message.deleted) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "Удалено у собеседника",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(11.dp),
            )
            Spacer(Modifier.width(3.dp))
        }
        Text(
            text = formatMessageTime(message.sentAt),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (message.outgoing) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = statusGlyph(message.status),
                style = MaterialTheme.typography.labelSmall,
                color = if (message.status == MessageStatus.READ) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun ReplyPreview(repliedTo: Message?, replyToId: Long, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(3.dp)
                .height(26.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = repliedTo?.text?.take(80)?.ifBlank { null } ?: "message #$replyToId",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CircleIcon(icon: ImageVector, size: Dp = 40.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}

/**
 * Static waveform derived from the media id, so the same voice message always
 * draws the same bars without storing them anywhere.
 */
@Composable
private fun Waveform(seed: String, modifier: Modifier = Modifier) {
    val bars = remember(seed) { waveformBars(seed) }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        bars.forEach { value ->
            Box(
                Modifier
                    .width(2.dp)
                    .height((5f + value * 17f).dp)
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                        RoundedCornerShape(1.dp),
                    ),
            )
        }
    }
}

private fun waveformBars(seed: String): List<Float> {
    var hash = seed.hashCode()
    return List(WAVEFORM_BARS) { index ->
        hash = hash * 31 + index * 17
        val level = (hash ushr 8) and 0xFF
        0.25f + (level / 255f) * 0.75f
    }
}

private fun MediaRef.aspectRatio(): Float {
    val mediaWidth = width ?: 0
    val mediaHeight = height ?: 0
    if (mediaWidth <= 0 || mediaHeight <= 0) return 4f / 3f
    return (mediaWidth.toFloat() / mediaHeight).coerceIn(0.55f, 1.91f)
}

private fun placeholderIcon(kind: MediaKind): ImageVector = when (kind) {
    MediaKind.PHOTO, MediaKind.ANIMATION, MediaKind.STICKER -> Icons.Filled.Photo
    MediaKind.VIDEO, MediaKind.VIDEO_NOTE -> Icons.Filled.Videocam
    MediaKind.VOICE -> Icons.Filled.Mic
    MediaKind.AUDIO -> Icons.Filled.MusicNote
    MediaKind.DOCUMENT -> Icons.Filled.Description
}

/** `1:05` for clips, `1:02:03` for long files. */
internal fun formatDuration(seconds: Int): String {
    val total = seconds.coerceAtLeast(0)
    val minutes = total / 60
    val secs = total % 60
    return if (minutes >= 60) {
        String.format(Locale.US, "%d:%02d:%02d", minutes / 60, minutes % 60, secs)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, secs)
    }
}

internal fun statusGlyph(status: MessageStatus): String = when (status) {
    MessageStatus.SENDING -> "\u2026"
    MessageStatus.SENT -> "\u2713"
    MessageStatus.READ -> "\u2713\u2713"
    MessageStatus.FAILED -> "!"
}

private const val WAVEFORM_BARS = 24
