package com.ayurust.feature.chats.media

import android.content.ActivityNotFoundException
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.InlineButton
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.model.Poll
import com.ayurust.data.model.Reaction
import com.ayurust.ui.animation.AyuMotion
import com.ayurust.ui.animation.LocalAyuMotionEnabled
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
    onVote: (Message, Int) -> Unit = { _, _ -> },
    onInlineButton: (InlineButton) -> Unit = {},
    selected: Boolean = false,
    voicePlayback: com.ayurust.feature.chats.VoicePlayback? = null,
    onVoiceToggle: (Message) -> Unit = {},
    onVoiceSpeed: (Message) -> Unit = {},
    joinsPrevious: Boolean = false,
    joinsNext: Boolean = false,
    translatedText: String? = null,
    transcription: String? = null,
    senderName: String? = null,
    highlighted: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val media = message.media
    val outgoing = message.outgoing
    val sticker = media?.takeIf { it.kind == MediaKind.STICKER }
    val colorsForBubble = messageBubbleColors(outgoing)
    val topEdge = if (joinsPrevious) 8.dp else 18.dp
    val bottomEdge = if (joinsNext) 8.dp else 5.dp
    val shape = RoundedCornerShape(
        topStart = if (outgoing) 18.dp else topEdge,
        topEnd = if (outgoing) topEdge else 18.dp,
        bottomStart = if (outgoing) 18.dp else bottomEdge,
        bottomEnd = if (outgoing) bottomEdge else 18.dp,
    )
    val selectionBorder = when {
        selected -> BorderStroke(2.dp, colors.primary)
        highlighted -> BorderStroke(2.dp, colors.primary.copy(alpha = 0.55f))
        else -> null
    }
    Column(optimisticEntrance(message)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = if (joinsPrevious) 2.dp else 6.dp),
            horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
        ) {
            if (sticker != null && message.text.isBlank()) {
                val stickerShape = RoundedCornerShape(16.dp)
                Surface(
                    shape = stickerShape,
                    color = if (selected) colors.primary.copy(alpha = 0.14f) else Color.Transparent,
                    border = selectionBorder,
                    modifier = Modifier
                        .widthIn(max = 148.dp)
                        .clip(stickerShape)
                        .combinedClickable(onClick = {}, onLongClick = onLongPress),
                ) {
                    StickerImage(message, sticker, thumbnailPath, overlayMeta = true)
                }
            } else {
                Surface(
                    shape = shape,
                    color = if (selected) lerp(colorsForBubble.fill, colors.primary, 0.10f) else colorsForBubble.fill,
                    contentColor = colorsForBubble.content,
                    border = selectionBorder,
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            val maxWidth = if (constraints.hasBoundedWidth) {
                                (constraints.maxWidth * 0.86f).toInt().coerceAtLeast(constraints.minWidth)
                            } else {
                                constraints.maxWidth
                            }
                            val bubble = measurable.measure(constraints.copy(maxWidth = maxWidth))
                            layout(bubble.width, bubble.height) { bubble.placeRelative(0, 0) }
                        }
                        .widthIn(max = 340.dp)
                        .clip(shape)
                        .combinedClickable(onClick = onTap, onLongClick = onLongPress),
                ) {
                    Column {
                        if (message.forwardFromName != null || message.forwardFromId != null) {
                            Text(
                                text = message.forwardFromName
                                    ?.let { "Forwarded from $it" }
                                    ?: "Forwarded",
                                style = MaterialTheme.typography.labelSmall,
                                color = colorsForBubble.meta,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    start = 12.dp,
                                    top = 6.dp,
                                    end = 10.dp,
                                ),
                            )
                        }
                        senderName?.let { name ->
                            Text(
                                text = name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    start = 12.dp,
                                    top = 6.dp,
                                    end = 10.dp,
                                ),
                            )
                        }
                        val replyToId = message.replyTo
                        if (replyToId != null) {
                            ReplyPreview(
                                repliedTo = repliedTo,
                                replyToId = replyToId,
                                modifier = Modifier.padding(start = 10.dp, top = 6.dp, end = 10.dp),
                            )
                        }
                        val poll = message.poll
                        when {
                            poll != null -> PollContent(message, poll, onVote)
                            else -> when (media?.kind) {
                                null -> TextContent(message)
                                MediaKind.PHOTO, MediaKind.ANIMATION, MediaKind.VIDEO ->
                                    ImageContent(message, media, thumbnailPath)
                                MediaKind.VIDEO_NOTE -> VideoNoteContent(message, media, thumbnailPath)
                                MediaKind.VOICE -> VoiceContent(
                                    message = message,
                                    media = media,
                                    playback = voicePlayback,
                                    onToggle = onVoiceToggle,
                                    onSpeed = onVoiceSpeed,
                                )
                                MediaKind.AUDIO -> AudioContent(message, media)
                                MediaKind.DOCUMENT -> DocumentContent(message, media)
                                MediaKind.STICKER -> StickerContent(message, media, thumbnailPath)
                            }
                        }
                        translatedText?.takeIf { it.isNotBlank() }?.let { text ->
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = colorsForBubble.meta.copy(alpha = 0.4f),
                            )
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                ),
                                color = colorsForBubble.meta,
                                modifier = Modifier.padding(
                                    start = 12.dp,
                                    end = 10.dp,
                                    bottom = 6.dp,
                                ),
                            )
                        }
                        transcription?.takeIf { it.isNotBlank() }?.let { text ->
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = colorsForBubble.meta.copy(alpha = 0.4f),
                            )
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                ),
                                color = colorsForBubble.meta,
                                modifier = Modifier.padding(
                                    start = 12.dp,
                                    end = 10.dp,
                                    bottom = 6.dp,
                                ),
                            )
                        }
                    }
                }
            }
        }
        message.markup.takeIf { it.any { row -> row.isNotEmpty() } }?.let { rows ->
            InlineKeyboard(rows = rows, onButton = onInlineButton)
        }
        ReactionRow(
            message = message,
            outgoing = outgoing,
            onReaction = onReaction,
        )
    }
}

/** Telegram-style inline keyboard: one row per bot row, equal-width buttons. */
@Composable
private fun InlineKeyboard(rows: List<List<InlineButton>>, onButton: (InlineButton) -> Unit) {
    Column(
        modifier = Modifier.padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        rows.filter { it.isNotEmpty() }.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                row.forEach { button ->
                    Surface(
                        onClick = { onButton(button) },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = button.text,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Grid width shared by every album layout; matches a single-photo bubble. */
private val AlbumWidth = 264.dp
private val AlbumGap = 2.dp
private val AlbumTileShape = RoundedCornerShape(2.dp)

/** Grid cells rendered before the "+N" overlay takes over. */
private const val AlbumVisibleTiles = 4

/**
 * One album bubble: photos Telegram delivered in a single `messages.sendMultiMedia`
 * request, rendered as a compact grid instead of one bubble per photo.
 *
 * [messages] may arrive in any order; the grid sorts them by message id so the
 * first uploaded photo stays first. The caption of any member (Telegram stores
 * it on the first item) is shown under the grid, while time, ticks and reactions
 * come from the newest item, which is the row the server updates.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun AlbumBubble(
    messages: List<Message>,
    repliedTo: Message?,
    thumbnails: Map<Long, String>,
    onTap: (Message) -> Unit,
    onLongPress: (Message) -> Unit,
    onReaction: (Message, String) -> Unit = { _, _ -> },
    selected: Boolean = false,
    joinsPrevious: Boolean = false,
    joinsNext: Boolean = false,
    translatedText: String? = null,
    transcription: String? = null,
    highlighted: Boolean = false,
) {
    val ordered = remember(messages) { messages.sortedBy { it.id } }
    if (ordered.isEmpty()) return

    val newest = ordered.last()
    val caption = ordered.firstOrNull { it.text.isNotBlank() }
    val outgoing = newest.outgoing
    val colors = MaterialTheme.colorScheme
    val colorsForBubble = messageBubbleColors(outgoing)
    val topEdge = if (joinsPrevious) 8.dp else 18.dp
    val bottomEdge = if (joinsNext) 8.dp else 5.dp
    val shape = RoundedCornerShape(
        topStart = if (outgoing) 18.dp else topEdge,
        topEnd = if (outgoing) topEdge else 18.dp,
        bottomStart = if (outgoing) 18.dp else bottomEdge,
        bottomEnd = if (outgoing) bottomEdge else 18.dp,
    )
    val selectionBorder = when {
        selected -> BorderStroke(2.dp, colors.primary)
        highlighted -> BorderStroke(2.dp, colors.primary.copy(alpha = 0.55f))
        else -> null
    }
    Column(optimisticEntrance(newest)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = if (joinsPrevious) 2.dp else 6.dp),
            horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
        ) {
            Surface(
                shape = shape,
                color = if (selected) lerp(colorsForBubble.fill, colors.primary, 0.10f) else colorsForBubble.fill,
                contentColor = colorsForBubble.content,
                border = selectionBorder,
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val maxWidth = if (constraints.hasBoundedWidth) {
                            (constraints.maxWidth * 0.86f).toInt().coerceAtLeast(constraints.minWidth)
                        } else {
                            constraints.maxWidth
                        }
                        val bubble = measurable.measure(constraints.copy(maxWidth = maxWidth))
                        layout(bubble.width, bubble.height) { bubble.placeRelative(0, 0) }
                    }
                    .widthIn(max = 340.dp)
                    .clip(shape)
                    .combinedClickable(
                        onClick = { onTap(newest) },
                        onLongClick = { onLongPress(newest) },
                    ),
            ) {
                Column {
                    val replyToId = ordered.firstNotNullOfOrNull { it.replyTo }
                    if (replyToId != null) {
                        ReplyPreview(
                            repliedTo = repliedTo,
                            replyToId = replyToId,
                            modifier = Modifier.padding(start = 10.dp, top = 6.dp, end = 10.dp),
                        )
                    }
                    AlbumGrid(ordered, thumbnails, onTap, onLongPress)
                    if (caption != null) {
                        TextContent(caption, metaMessage = newest)
                    } else {
                        MetaRow(
                            message = newest,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(end = 10.dp, top = 3.dp, bottom = 5.dp),
                        )
                    }
                    translatedText?.takeIf { it.isNotBlank() }?.let { text ->
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = colorsForBubble.meta.copy(alpha = 0.4f),
                        )
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            ),
                            color = colorsForBubble.meta,
                            modifier = Modifier.padding(
                                start = 12.dp,
                                end = 10.dp,
                                bottom = 6.dp,
                            ),
                        )
                    }
                }
            }
        }
        ReactionRow(
            message = newest,
            outgoing = outgoing,
            onReaction = onReaction,
        )
    }
}

/**
 * Telegram album layouts: two halves for a pair, one large plus two small for
 * three, and a 2x2 grid for four or more. Extra photos collapse into a "+N"
 * overlay on the last visible tile.
 */
@Composable
private fun AlbumGrid(
    photos: List<Message>,
    thumbnails: Map<Long, String>,
    onTap: (Message) -> Unit,
    onLongPress: (Message) -> Unit,
) {
    val extra = (photos.size - AlbumVisibleTiles).coerceAtLeast(0)
    Box(Modifier.padding(3.dp).clip(RoundedCornerShape(12.dp))) {
        when (photos.size) {
            2 -> {
                val cell = (AlbumWidth - AlbumGap) * 0.5f
                Row(horizontalArrangement = Arrangement.spacedBy(AlbumGap)) {
                    AlbumTile(photos[0], thumbnails, Modifier.size(cell), onTap, onLongPress)
                    AlbumTile(photos[1], thumbnails, Modifier.size(cell), onTap, onLongPress)
                }
            }
            3 -> {
                val large = (AlbumWidth - AlbumGap) * (2f / 3f)
                val height = 174.dp
                Row(
                    modifier = Modifier.width(AlbumWidth).height(height),
                    horizontalArrangement = Arrangement.spacedBy(AlbumGap),
                ) {
                    AlbumTile(
                        photos[0],
                        thumbnails,
                        Modifier.width(large).fillMaxHeight(),
                        onTap,
                        onLongPress,
                    )
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(AlbumGap),
                    ) {
                        AlbumTile(
                            photos[1],
                            thumbnails,
                            Modifier.weight(1f).fillMaxWidth(),
                            onTap,
                            onLongPress,
                        )
                        AlbumTile(
                            photos[2],
                            thumbnails,
                            Modifier.weight(1f).fillMaxWidth(),
                            onTap,
                            onLongPress,
                        )
                    }
                }
            }
            else -> {
                val cell = (AlbumWidth - AlbumGap) * 0.5f
                Column(verticalArrangement = Arrangement.spacedBy(AlbumGap)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(AlbumGap)) {
                        AlbumTile(photos[0], thumbnails, Modifier.size(cell), onTap, onLongPress)
                        AlbumTile(photos[1], thumbnails, Modifier.size(cell), onTap, onLongPress)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(AlbumGap)) {
                        AlbumTile(photos[2], thumbnails, Modifier.size(cell), onTap, onLongPress)
                        AlbumTile(
                            photos[3],
                            thumbnails,
                            Modifier.size(cell),
                            onTap,
                            onLongPress,
                            extraCount = extra,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AlbumTile(
    message: Message,
    thumbnails: Map<Long, String>,
    modifier: Modifier,
    onTap: (Message) -> Unit,
    onLongPress: (Message) -> Unit,
    extraCount: Int = 0,
) {
    val media = message.media ?: return
    Box(
        modifier
            .clip(AlbumTileShape)
            .combinedClickable(
                onClick = { onTap(message) },
                onLongClick = { onLongPress(message) },
            ),
    ) {
        MediaThumbnail(
            media = media,
            path = thumbnails[message.id],
            modifier = Modifier.matchParentSize(),
        )
        if (extraCount > 0) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.46f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+$extraCount",
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
    }
}

@Composable
private fun optimisticEntrance(message: Message): Modifier {
    val optimistic = remember(message.id) {
        message.outgoing && (message.id < 0 || message.status == MessageStatus.SENDING)
    }
    if (!optimistic) return Modifier

    // The keyed lazy item's saved flag avoids replaying the entrance on scroll.
    var shown by rememberSaveable(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) { shown = true }
    if (!LocalAyuMotionEnabled.current) return Modifier

    val progress = animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = AyuMotion.tween(AyuMotion.Standard),
        label = "Outgoing bubble entrance",
    )
    val origin = if (LocalLayoutDirection.current == LayoutDirection.Ltr) EndOriginLtr else EndOriginRtl
    return Modifier.graphicsLayer {
        val fraction = progress.value
        val scale = 0.96f + 0.04f * fraction
        scaleX = scale
        scaleY = scale
        alpha = 0.65f + 0.35f * fraction
        transformOrigin = origin
    }
}

private val EndOriginLtr = TransformOrigin(1f, 1f)
private val EndOriginRtl = TransformOrigin(0f, 1f)

private data class BubbleColors(val fill: Color, val content: Color, val meta: Color)

@Composable
private fun messageBubbleColors(outgoing: Boolean): BubbleColors {
    val colors = MaterialTheme.colorScheme
    if (!outgoing) return BubbleColors(colors.surface, colors.onSurface, colors.onSurfaceVariant)

    val dark = colors.surface.luminance() < colors.onSurface.luminance()
    val fill = if (dark) colors.primaryContainer else colors.secondaryContainer
    val content = if (dark) colors.onPrimaryContainer else colors.onSecondaryContainer
    return BubbleColors(fill, content, lerp(content, colors.onSurfaceVariant, 0.65f))
}

/** Telegram-style reaction chips under the bubble; tapping toggles the account's reaction. */
@Composable
private fun ReactionRow(
    message: Message,
    outgoing: Boolean,
    onReaction: (Message, String) -> Unit,
) {
    val motionEnabled = LocalAyuMotionEnabled.current
    val history = remember(message.id) { ReactionHistory(message.reactions) }
    SideEffect { history.lastComposed = message.reactions }
    if (message.reactions.isEmpty()) return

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
            key(reaction.emoticon) {
                // Existing reactions are immediately visible when scrolling the row into view.
                val visibility = remember {
                    val existing = history.lastComposed.any { it.emoticon == reaction.emoticon }
                    MutableTransitionState(existing || !motionEnabled).apply { targetState = true }
                }
                AnimatedVisibility(
                    visibleState = visibility,
                    enter = if (motionEnabled) {
                        expandVertically(AyuMotion.tween(AyuMotion.Standard), expandFrom = Alignment.CenterVertically) +
                            fadeIn(AyuMotion.tween(AyuMotion.Standard))
                    } else {
                        EnterTransition.None
                    },
                    exit = ExitTransition.None,
                    label = "Reaction chip",
                ) {
                    ReactionChip(reaction, onClick = { onReaction(message, reaction.emoticon) })
                }
            }
        }
    }
}

private class ReactionHistory(var lastComposed: List<Reaction>)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ReactionChip(reaction: Reaction, onClick: () -> Unit) {
    val background = if (reaction.chosen) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val shape = RoundedCornerShape(50)
    Surface(
        shape = shape,
        color = background,
        modifier = Modifier
            .padding(end = 4.dp)
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = {}),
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

/**
 * Poll card: bold question, one row per answer with a progress bar and voter
 * count, a check mark on the account's choice, and an anonymity/quiz caption.
 * Open polls accept a tap on any answer; closed polls are read-only.
 */
@Composable
private fun PollContent(
    message: Message,
    poll: Poll,
    onVote: (Message, Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bubbleColors = messageBubbleColors(message.outgoing)
    val total = maxOf(poll.totalVoters, poll.options.sumOf { it.voters })
    Column(
        modifier = Modifier
            .width(280.dp)
            .padding(start = 12.dp, top = 8.dp, end = 10.dp, bottom = 6.dp),
    ) {
        Text(
            text = poll.question,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = bubbleColors.content,
        )
        Spacer(Modifier.height(6.dp))
        poll.options.forEachIndexed { index, option ->
            val chosen = poll.chosen == index
            val fraction = if (total > 0) {
                (option.voters.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val shape = RoundedCornerShape(10.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(shape)
                    .clickable(enabled = !poll.closed) { onVote(message, index) }
                    .background(
                        if (chosen) {
                            colors.primary.copy(alpha = 0.16f)
                        } else {
                            colors.surfaceVariant.copy(alpha = 0.45f)
                        },
                    )
                    .padding(horizontal = 9.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = option.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = bubbleColors.content,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (chosen) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = "Your choice",
                            tint = colors.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = option.voters.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = bubbleColors.meta,
                    )
                }
                Spacer(Modifier.height(4.dp))
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = if (chosen) colors.primary else colors.primary.copy(alpha = 0.45f),
                    trackColor = bubbleColors.meta.copy(alpha = 0.18f),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    poll.closed -> "Closed"
                    poll.quiz -> "Quiz"
                    else -> "Anonymous poll"
                },
                style = MaterialTheme.typography.labelSmall,
                color = bubbleColors.meta,
            )
            MetaRow(message)
        }
    }
}

@Composable
private fun TextContent(
    message: Message,
    modifier: Modifier = Modifier,
    metaMessage: Message = message,
) {
    val padding = Modifier.padding(start = 12.dp, end = 10.dp, top = 7.dp, bottom = 6.dp)
    val metaColor = messageBubbleColors(message.outgoing).meta
    if (message.text.isEmpty()) {
        MetaRow(metaMessage, modifier.then(padding))
        return
    }
    val uriHandler = LocalUriHandler.current
    // Compose 1.7 only applies link styling when it is attached to the annotation,
    // so links get an explicit primary/underline treatment (muted for deleted text).
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = if (message.deleted) metaColor else MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
        ),
    )
    val formatted = remember(message.id, message.text, message.entities, linkStyles) {
        if (message.entities.isEmpty()) {
            TelegramText.parse(
                text = message.text,
                linkStyles = linkStyles,
                onUrlClick = { url -> uriHandler.openExternalLink(url) },
            )
        } else {
            TelegramText.parseEntities(
                text = message.text,
                entities = message.entities,
                linkStyles = linkStyles,
                onUrlClick = { url -> uriHandler.openExternalLink(url) },
            )
        }
    }
    Layout(
        modifier = modifier.then(padding),
        content = {
            Text(
                text = formatted,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                color = if (message.deleted) metaColor else LocalContentColor.current,
            )
            MetaRow(metaMessage)
        },
    ) { measurables, constraints ->
        // A short message and its meta share a baseline; long messages keep the full text width.
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val body = measurables[0].measure(childConstraints)
        val meta = measurables[1].measure(childConstraints)
        val gap = 8.dp.roundToPx()
        val bodyBaseline = body[FirstBaseline]
        val metaBaseline = meta[FirstBaseline]
        val inline = bodyBaseline != AlignmentLine.Unspecified &&
            bodyBaseline == body[LastBaseline] && metaBaseline != AlignmentLine.Unspecified &&
            body.width + gap + meta.width <= constraints.maxWidth
        val bodyY = if (inline) (metaBaseline - bodyBaseline).coerceAtLeast(0) else 0
        val metaY = if (inline) (bodyBaseline - metaBaseline).coerceAtLeast(0) else body.height + 1.dp.roundToPx()
        val width = constraints.constrainWidth(
            if (inline) body.width + gap + meta.width else maxOf(body.width, meta.width),
        )
        val height = constraints.constrainHeight(maxOf(bodyY + body.height, metaY + meta.height))
        layout(width, height) {
            body.placeRelative(0, bodyY)
            meta.placeRelative(width - meta.width, metaY)
        }
    }
}

@Composable
private fun ImageContent(message: Message, media: MediaRef, thumbnailPath: String?) {
    val aspect = media.aspectRatio()
    val width = 260.dp
    val height = (width / aspect).coerceIn(120.dp, 340.dp)
    val hasCaption = message.text.isNotBlank()
    var revealed by rememberSaveable(message.id) { mutableStateOf(false) }
    val spoiled = media.spoiler && !revealed
    Column(Modifier.width(width + 6.dp)) {
        Box(Modifier.padding(3.dp)) {
            MediaThumbnail(
                media = media,
                path = thumbnailPath,
                modifier = Modifier
                    .width(width)
                    .height(height)
                    .clip(RoundedCornerShape(12.dp))
                    .then(if (spoiled) Modifier.blur(24.dp) else Modifier),
            )
            if (spoiled) {
                Box(
                    Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.25f))
                        .clickable { revealed = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Spoiler · tap to reveal",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                    )
                }
            }
            if (media.kind == MediaKind.VIDEO) {
                PlayBadge(Modifier.align(Alignment.Center))
                media.durationSecs?.let { seconds ->
                    DurationPill(seconds, Modifier.align(Alignment.TopStart).padding(6.dp))
                }
            }
            if (!hasCaption) MetaPill(message, Modifier.align(Alignment.BottomEnd).padding(6.dp))
        }
        if (hasCaption) TextContent(message, Modifier.fillMaxWidth())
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
    onSpeed: (Message) -> Unit = {},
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
                Row(verticalAlignment = Alignment.CenterVertically) {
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
                    Spacer(Modifier.width(8.dp))
                    val speed = active?.speed ?: 1f
                    Text(
                        text = when (speed) {
                            1.5f -> "1.5x"
                            2f -> "2x"
                            else -> "1x"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onSpeed(message) },
                    )
                }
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
        StickerImage(message, media, thumbnailPath, overlayMeta = false)
        TextContent(message)
    }
}

@Composable
private fun StickerImage(
    message: Message,
    media: MediaRef,
    thumbnailPath: String?,
    overlayMeta: Boolean,
) {
    Box(Modifier.padding(3.dp)) {
        MediaThumbnail(
            media = media,
            path = thumbnailPath,
            modifier = Modifier.size(140.dp).clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Fit,
        )
        if (overlayMeta) MetaPill(message, Modifier.align(Alignment.BottomEnd).padding(4.dp))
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
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.54f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = mediaOverlayContentColor(),
            modifier = Modifier.size(size * 0.6f),
        )
    }
}

@Composable
private fun DurationPill(seconds: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.64f),
        contentColor = mediaOverlayContentColor(),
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
        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.64f),
        contentColor = mediaOverlayContentColor(),
    ) {
        MetaRow(
            message = message,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            overlay = true,
        )
    }
}

@Composable
private fun mediaOverlayContentColor(): Color {
    val colors = MaterialTheme.colorScheme
    return if (colors.onSurface.luminance() > colors.surface.luminance()) colors.onSurface else colors.surface
}

/** Time and delivery ticks inside the bubble body (no media behind them). */
@Composable
private fun MetaRow(message: Message, modifier: Modifier = Modifier, overlay: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val bubbleColors = messageBubbleColors(message.outgoing)
    val muted = if (overlay) LocalContentColor.current else bubbleColors.meta
    val style = MaterialTheme.typography.labelSmall
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (message.edited) {
            Text(text = "edited", style = style, color = muted, maxLines = 1, softWrap = false)
        }
        if (message.deleted) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = "Deleted on Telegram",
                tint = muted,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = formatMessageTime(message.sentAt),
            style = style,
            color = muted,
            maxLines = 1,
            softWrap = false,
        )
        if (message.outgoing) {
            val description = when (message.status) {
                MessageStatus.SENDING -> "Sending"
                MessageStatus.SENT -> "Sent"
                MessageStatus.READ -> "Read"
                MessageStatus.FAILED -> "Send failed"
            }
            Crossfade(
                targetState = message.status,
                modifier = Modifier.size(15.dp).semantics { contentDescription = description },
                animationSpec = if (LocalAyuMotionEnabled.current) AyuMotion.tween(AyuMotion.Quick) else snap(),
                label = "Delivery status",
            ) { status ->
                Icon(
                    imageVector = when (status) {
                        MessageStatus.SENDING -> Icons.Filled.Schedule
                        MessageStatus.SENT -> Icons.Filled.Done
                        MessageStatus.READ -> Icons.Filled.DoneAll
                        MessageStatus.FAILED -> Icons.Filled.ErrorOutline
                    },
                    contentDescription = null,
                    tint = when {
                        overlay -> muted
                        status == MessageStatus.READ -> lerp(colors.primary, bubbleColors.content, 0.35f)
                        status == MessageStatus.FAILED -> colors.error
                        else -> muted
                    },
                    modifier = Modifier.size(15.dp),
                )
            }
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

/**
 * Opens [url] through the platform handler. A scheme with no installed app
 * (for example `tg://` when Telegram is absent) is a no-op instead of a crash.
 */
private fun UriHandler.openExternalLink(url: String) {
    try {
        openUri(url)
    } catch (_: ActivityNotFoundException) {
        // Nothing on the device can handle this scheme.
    } catch (_: IllegalArgumentException) {
        // A malformed URI stored in the message; keep the tap a no-op.
    }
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

private const val WAVEFORM_BARS = 24
