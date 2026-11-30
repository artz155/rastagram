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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.rememberUpdatedState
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
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.feature.chats.TranslationOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ayurust.data.model.ContactCard
import com.ayurust.data.model.DiceRoll
import com.ayurust.data.model.GeoPlace
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.InlineButton
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.model.Poll
import com.ayurust.data.model.Reaction
import com.ayurust.data.model.WebPagePreview
import com.ayurust.data.model.displayableWebPage
import com.ayurust.data.model.locationCaption
import com.ayurust.feature.chats.ExternalLinks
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
    onDoubleClick: (() -> Unit)? = null,
    onReaction: (Message, String) -> Unit = { _, _ -> },
    onVote: (Message, Int) -> Unit = { _, _ -> },
    onInlineButton: (InlineButton) -> Unit = {},
    showMessageReactions: Boolean = true,
    lessRoundedTextBubbles: Boolean = false,
    reducedStickers: Boolean = false,
    selected: Boolean = false,
    voicePlayback: com.ayurust.feature.chats.VoicePlayback? = null,
    /** A manual/auto media transfer is running for this message. */
    downloading: Boolean = false,
    onVoiceToggle: (Message) -> Unit = {},
    onVoiceSpeed: (Message) -> Unit = {},
    /** Seek inside the active voice/audio message, in milliseconds. */
    onVoiceSeek: (Message, Long) -> Unit = { _, _ -> },
    joinsPrevious: Boolean = false,
    joinsNext: Boolean = false,
    translatedText: String? = null,
    /** Detected/requested languages of [translatedText], when known. */
    translationOrigin: TranslationOrigin? = null,
    transcription: String? = null,
    senderName: String? = null,
    highlighted: Boolean = false,
    /** Callback buttons with an in-flight request, keyed by `messageId:index`. */
    pendingInlineKeys: Set<String> = emptySet(),
    /** Cached custom-emoji images keyed by Telegram document id. */
    customEmojiPaths: Map<Long, String> = emptyMap(),
    /** Adds a received contact card to the address book. */
    onAddContact: (com.ayurust.data.model.ContactCard) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val uriHandler = LocalUriHandler.current
    val media = message.media
    val outgoing = message.outgoing
    val sticker = media?.takeIf { it.kind == MediaKind.STICKER }
    val colorsForBubble = messageBubbleColors(outgoing)
    val corners = textBubbleCorners(
        lessRoundedTextBubbles = lessRoundedTextBubbles && isPlainTextBubble(message),
        outgoing = outgoing,
        joinsPrevious = joinsPrevious,
        joinsNext = joinsNext,
    )
    val shape = RoundedCornerShape(
        topStart = corners.topStart,
        topEnd = corners.topEnd,
        bottomStart = corners.bottomStart,
        bottomEnd = corners.bottomEnd,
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
                    StickerImage(
                        message,
                        sticker,
                        thumbnailPath,
                        overlayMeta = true,
                        reducedStickers = reducedStickers,
                    )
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
                        .combinedClickable(
                            onClick = onTap,
                            onLongClick = onLongPress,
                            onDoubleClick = onDoubleClick,
                        ),
                ) {
                    Column {
                        if (message.forwardFromName != null || message.forwardFromId != null) {
                            Text(
                                text = message.forwardFromName
                                    ?.let { String.format(strings.forwardedFrom, it) }
                                    ?: strings.forwarded,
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
                        val contact = message.contact
                        val dice = message.dice
                        val location = message.location
                        when {
                            poll != null -> PollContent(message, poll, onVote)
                            contact != null -> ContactContent(
                                message,
                                contact,
                                uriHandler,
                                onAddContact,
                            )
                            dice != null -> DiceContent(message, dice)
                            location != null -> GeoContent(message, location, uriHandler)
                            else -> when (media?.kind) {
                                null -> TextContent(message, customEmojiPaths = customEmojiPaths)
                                MediaKind.PHOTO, MediaKind.ANIMATION, MediaKind.VIDEO ->
                                    ImageContent(message, media, thumbnailPath, customEmojiPaths)
                                MediaKind.VIDEO_NOTE -> VideoNoteContent(message, media, thumbnailPath)
                                MediaKind.VOICE -> VoiceContent(
                                    message = message,
                                    media = media,
                                    playback = voicePlayback,
                                    onToggle = onVoiceToggle,
                                    onSpeed = onVoiceSpeed,
                                    onSeek = onVoiceSeek,
                                )
                                MediaKind.AUDIO -> AudioContent(
                                    message = message,
                                    media = media,
                                    playback = voicePlayback,
                                    onToggle = onVoiceToggle,
                                    onSpeed = onVoiceSpeed,
                                    onSeek = onVoiceSeek,
                                )
                                MediaKind.DOCUMENT -> DocumentContent(message, media, downloading)
                                MediaKind.STICKER -> StickerContent(
                                    message,
                                    media,
                                    thumbnailPath,
                                    reducedStickers,
                                    customEmojiPaths,
                                )
                            }
                        }
                        translatedText?.takeIf { it.isNotBlank() }?.let { text ->
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = colorsForBubble.meta.copy(alpha = 0.4f),
                            )
                            translationOrigin?.let { origin ->
                                Text(
                                    text = buildString {
                                        append(origin.sourceTag.uppercase(java.util.Locale.ROOT))
                                        append(" → ")
                                        append(origin.targetTag.uppercase(java.util.Locale.ROOT))
                                        if (origin.offline) {
                                            append(" · ")
                                            append(strings.translatedOffline)
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorsForBubble.meta.copy(alpha = 0.8f),
                                    modifier = Modifier.padding(start = 12.dp, end = 10.dp),
                                )
                            }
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
            InlineKeyboard(
                messageId = message.id,
                rows = rows,
                pendingKeys = pendingInlineKeys,
                onButton = onInlineButton,
            )
        }
        ReactionRow(
            message = message,
            outgoing = outgoing,
            onReaction = onReaction,
            visible = showMessageReactions,
        )
    }
}

/**
 * Telegram-style inline keyboard: one row per bot row, equal-width buttons.
 * A callback button whose request is still in flight is shown disabled so a
 * second tap cannot send the same callback again.
 */
@Composable
private fun InlineKeyboard(
    messageId: Long,
    rows: List<List<InlineButton>>,
    pendingKeys: Set<String>,
    onButton: (InlineButton) -> Unit,
) {
    Column(
        modifier = Modifier.padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        rows.filter { it.isNotEmpty() }.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                row.forEach { button ->
                    val key = com.ayurust.feature.chats.inlineButtonKey(messageId, rows, button)
                    val enabled = key == null || key !in pendingKeys
                    Surface(
                        onClick = { if (enabled) onButton(button) },
                        enabled = enabled,
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(
                            alpha = if (enabled) 1f else 0.6f,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = button.text,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary.copy(
                                alpha = if (enabled) 1f else 0.38f,
                            ),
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
    translationOrigin: TranslationOrigin? = null,
    transcription: String? = null,
    highlighted: Boolean = false,
    showMessageReactions: Boolean = true,
    senderName: String? = null,
    /** Cached custom-emoji images keyed by Telegram document id. */
    customEmojiPaths: Map<Long, String> = emptyMap(),
) {
    val ordered = remember(messages) { messages.sortedBy { it.id } }
    val strings = LocalUiStrings.current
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
                        TextContent(
                            caption,
                            metaMessage = newest,
                            customEmojiPaths = customEmojiPaths,
                        )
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
                        translationOrigin?.let { origin ->
                            Text(
                                text = buildString {
                                    append(origin.sourceTag.uppercase(java.util.Locale.ROOT))
                                    append(" → ")
                                    append(origin.targetTag.uppercase(java.util.Locale.ROOT))
                                    if (origin.offline) {
                                        append(" · ")
                                        append(strings.translatedOffline)
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = colorsForBubble.meta.copy(alpha = 0.8f),
                                modifier = Modifier.padding(start = 12.dp, end = 10.dp),
                            )
                        }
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
            visible = showMessageReactions,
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
    visible: Boolean,
) {
    val motionEnabled = LocalAyuMotionEnabled.current
    val history = remember(message.id) { ReactionHistory(message.reactions) }
    SideEffect { history.lastComposed = message.reactions }
    if (!visible || message.reactions.isEmpty()) return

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
    val strings = LocalUiStrings.current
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
                    poll.closed -> strings.closed
                    poll.quiz -> strings.quiz
                    else -> strings.anonymousPoll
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
    customEmojiPaths: Map<Long, String> = emptyMap(),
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
    val formatted = remember(
        message.id,
        message.text,
        message.entities,
        linkStyles,
        customEmojiPaths,
    ) {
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
                emojiPaths = customEmojiPaths,
            )
        }
    }
    val emojiInline = remember(message.text, message.entities, customEmojiPaths) {
        if (customEmojiPaths.isEmpty()) {
            emptyMap<String, InlineTextContent>()
        } else {
            CustomEmojiText.placements(message.text.length, message.entities, customEmojiPaths)
                .associate { placement ->
                    placement.placeholderId to InlineTextContent(
                        Placeholder(
                            width = 1.15f.em,
                            height = 1.15f.em,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                        ),
                    ) { _ ->
                        CustomEmojiImage(placement.path)
                    }
                }
        }
    }
    val webPage = message.displayableWebPage()
    if (webPage != null) {
        // The preview card sits between the text and the time, like Telegram.
        Column(modifier.then(padding)) {
            Text(
                text = formatted,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                color = if (message.deleted) metaColor else LocalContentColor.current,
                inlineContent = emojiInline,
            )
            Spacer(Modifier.height(6.dp))
            WebPageCard(webPage, uriHandler)
            MetaRow(metaMessage, Modifier.align(Alignment.End).padding(top = 2.dp))
        }
        return
    }
    Layout(
        modifier = modifier.then(padding),
        content = {
            Text(
                text = formatted,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                color = if (message.deleted) metaColor else LocalContentColor.current,
                inlineContent = emojiInline,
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

/**
 * Compact link preview: site, title and description on a subtle bordered card.
 * Tapping it opens the target through the same scheme-checked handler as links
 * in the message text; a preview without an http(s) URL is not clickable.
 */
@Composable
private fun WebPageCard(preview: WebPagePreview, uriHandler: UriHandler) {
    val contentColor = LocalContentColor.current
    val url = preview.url
    val shape = RoundedCornerShape(10.dp)
    Surface(
        shape = shape,
        color = contentColor.copy(alpha = 0.06f),
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.16f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (url != null) {
                    Modifier.clickable { uriHandler.openExternalLink(url) }
                } else {
                    Modifier
                },
            ),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            (preview.siteName ?: url)?.let { site ->
                Text(
                    text = site,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            preview.title?.let { title ->
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            preview.description?.let { description ->
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.7f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/**
 * Phone card: name and number with a single "write" action. Telegram accepts
 * `tg://resolve?phone=` and `tg://user?id=` deep links; the existing scheme-
 * checked handler opens whichever is available and silently ignores a device
 * without a `tg:` handler, so the action never crashes.
 */
@Composable
private fun ContactContent(
    message: Message,
    contact: ContactCard,
    uriHandler: UriHandler,
    onAddContact: (ContactCard) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val contentColor = LocalContentColor.current
    val action = contactActionUri(contact)
    Column(Modifier.padding(start = 12.dp, end = 10.dp, top = 7.dp, bottom = 6.dp)) {
        Text(
            text = contact.displayName,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (contact.phone.isNotBlank() && contact.phone.trim() != contact.displayName) {
            Text(
                text = contact.phone,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        if (action != null) {
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    onClick = { uriHandler.openExternalLink(action) },
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                ) {
                    Text(
                        text = strings.contactWrite,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                if (contact.phone.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = { onAddContact(contact) },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = strings.contactAdd,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        } else if (contact.phone.isNotBlank()) {
            Spacer(Modifier.height(7.dp))
            Surface(
                onClick = { onAddContact(contact) },
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            ) {
                Text(
                    text = strings.contactAdd,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
        MetaRow(message, Modifier.align(Alignment.End).padding(top = 2.dp))
    }
}

/** Dice result: the large die emoticon and the rolled face, no animation. */
@Composable
private fun DiceContent(message: Message, dice: DiceRoll) {
    Column(Modifier.padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = dice.emoticon.ifBlank { "🎲" },
                fontSize = 40.sp,
                lineHeight = 44.sp,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = dice.value.toString(),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        MetaRow(message, Modifier.align(Alignment.End))
    }
}

/**
 * Pin or venue: title, address and the coordinate line. Tapping opens the
 * platform maps app through `geo:` when the scheme is allowed; the coordinates
 * stay visible either way, so a device without a handler still shows the place.
 */
@Composable
private fun GeoContent(message: Message, place: GeoPlace, uriHandler: UriHandler) {
    val contentColor = LocalContentColor.current
    val shape = RoundedCornerShape(10.dp)
    val target = geoUri(place)
    val openable = ExternalLinks.isAllowedExternalScheme(target)
    Column(Modifier.padding(start = 12.dp, end = 10.dp, top = 7.dp, bottom = 6.dp)) {
        Surface(
            shape = shape,
            color = contentColor.copy(alpha = 0.06f),
            border = BorderStroke(1.dp, contentColor.copy(alpha = 0.16f)),
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .then(
                    if (openable) {
                        Modifier.clickable { uriHandler.openExternalLink(target) }
                    } else {
                        Modifier
                    },
                ),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                place.title?.takeIf { it.isNotBlank() }?.let { title ->
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                place.address?.takeIf { it.isNotBlank() }?.let { address ->
                    Text(
                        text = address,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.7f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
                Text(
                    text = place.coordinates,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        message.locationCaption()?.let { caption ->
            Spacer(Modifier.height(5.dp))
            Text(
                text = caption,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 23.sp),
                color = if (message.deleted) contentColor.copy(alpha = 0.6f) else LocalContentColor.current,
            )
        }
        MetaRow(message, Modifier.align(Alignment.End).padding(top = 2.dp))
    }
}

/**
 * Deep link for the "write" action: the phone number when it has enough digits,
 * otherwise the account id, otherwise nothing (the button is hidden).
 */
internal fun contactActionUri(contact: ContactCard): String? {
    val digits = contact.phone.filter { it.isDigit() }
    if (digits.length >= 5) return "tg://resolve?phone=$digits"
    if (contact.userId > 0) return "tg://user?id=${contact.userId}"
    return null
}

/** `geo:55.75,37.62?q=55.75,37.62` opens the platform maps app on the pin. */
internal fun geoUri(place: GeoPlace): String {
    val lat = place.lat
    val long = place.long
    return "geo:$lat,$long?q=$lat,$long"
}

@Composable
private fun ImageContent(
    message: Message,
    media: MediaRef,
    thumbnailPath: String?,
    customEmojiPaths: Map<Long, String> = emptyMap(),
) {
    val strings = LocalUiStrings.current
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
                        text = strings.spoilerTap,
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
        if (hasCaption) {
            TextContent(message, Modifier.fillMaxWidth(), customEmojiPaths = customEmojiPaths)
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
    onSpeed: (Message) -> Unit,
    onSeek: (Message, Long) -> Unit,
) {
    val active = playback?.takeIf { it.messageId == message.id }
    val durationMs = active?.durationMs ?: 0L
    val progress = VoicePlaybackState.progressOf(active?.positionMs ?: 0L, durationMs)
    Column(Modifier.width(240.dp)) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .padding(top = 8.dp)
                .clickable { onToggle(message) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                if (active?.playing == true) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            )
            Spacer(Modifier.width(8.dp))
            Waveform(
                seed = media.id,
                modifier = Modifier.weight(1f).height(22.dp),
                samples = media.waveform,
                progress = progress,
            )
        }
        if (active != null) {
            PlaybackProgress(
                progress = progress,
                durationMs = durationMs,
                onSeek = { onSeek(message, it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 4.dp),
            )
        }
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            SpeedButton(
                speed = active?.speed ?: VoicePlaybackState.DEFAULT_SPEED,
                onClick = { onSpeed(message) },
            )
        }
        MetaRow(message, Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 6.dp))
    }
}

@Composable
private fun AudioContent(
    message: Message,
    media: MediaRef,
    playback: com.ayurust.feature.chats.VoicePlayback?,
    onToggle: (Message) -> Unit,
    onSpeed: (Message) -> Unit,
    onSeek: (Message, Long) -> Unit,
) {
    val strings = LocalUiStrings.current
    val active = playback?.takeIf { it.messageId == message.id }
    val durationMs = active?.durationMs ?: 0L
    val progress = VoicePlaybackState.progressOf(active?.positionMs ?: 0L, durationMs)
    Column(Modifier.width(240.dp)) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .padding(top = 8.dp)
                .clickable { onToggle(message) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIcon(
                when {
                    active?.playing == true -> Icons.Filled.Pause
                    active != null -> Icons.Filled.PlayArrow
                    else -> Icons.Filled.MusicNote
                },
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = media.fileName?.ifBlank { null } ?: strings.audio,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (active != null) {
            PlaybackProgress(
                progress = progress,
                durationMs = durationMs,
                onSeek = { onSeek(message, it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 4.dp),
            )
        }
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            SpeedButton(
                speed = active?.speed ?: VoicePlaybackState.DEFAULT_SPEED,
                onClick = { onSpeed(message) },
            )
        }
        MetaRow(message, Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 6.dp))
    }
}

/**
 * Thin seek bar: a tap jumps to the touched position, a horizontal drag scrubs
 * while the finger is down. Disabled until the player reports a duration.
 */
@Composable
private fun PlaybackProgress(
    progress: Float,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled = durationMs > 0L
    val currentOnSeek by rememberUpdatedState(onSeek)
    var draggingMs by remember { mutableStateOf<Long?>(null) }
    val shown = draggingMs?.let { VoicePlaybackState.progressOf(it, durationMs) } ?: progress
    val gestures = if (enabled) {
        Modifier
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        currentOnSeek(VoicePlaybackState.seekTarget(offset.x / size.width, durationMs))
                    }
                }
            }
            .pointerInput(durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (size.width > 0) {
                            draggingMs = VoicePlaybackState.seekTarget(offset.x / size.width, durationMs)
                        }
                    },
                    onDragEnd = { draggingMs = null },
                    onDragCancel = { draggingMs = null },
                ) { change, _ ->
                    if (size.width > 0) {
                        val target = VoicePlaybackState.seekTarget(
                            change.position.x / size.width,
                            durationMs,
                        )
                        draggingMs = target
                        currentOnSeek(target)
                    }
                    change.consume()
                }
            }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .height(18.dp)
            .then(gestures)
            .semantics {
                if (enabled) progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
            },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.LinearProgressIndicator(
            progress = { shown },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp)),
        )
    }
}

/** Compact playback-rate button; its label doubles as the accessibility name. */
@Composable
private fun SpeedButton(speed: Float, onClick: () -> Unit) {
    val label = VoicePlaybackState.formatSpeed(speed)
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .semantics { contentDescription = label },
    )
}

@Composable
private fun DocumentContent(message: Message, media: MediaRef, downloading: Boolean = false) {
    val strings = LocalUiStrings.current
    Column(Modifier.width(240.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (downloading) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                CircleIcon(Icons.Filled.Description)
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = media.fileName?.ifBlank { null } ?: strings.document,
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
private fun StickerContent(
    message: Message,
    media: MediaRef,
    thumbnailPath: String?,
    reducedStickers: Boolean,
    customEmojiPaths: Map<Long, String> = emptyMap(),
) {
    Column {
        StickerImage(message, media, thumbnailPath, overlayMeta = false, reducedStickers)
        TextContent(message, customEmojiPaths = customEmojiPaths)
    }
}

@Composable
private fun StickerImage(
    message: Message,
    media: MediaRef,
    thumbnailPath: String?,
    overlayMeta: Boolean,
    reducedStickers: Boolean = false,
) {
    val stickerSize = if (reducedStickers) 108.dp else 140.dp
    Box(Modifier.padding(3.dp)) {
        MediaThumbnail(
            media = media,
            path = thumbnailPath,
            modifier = Modifier.size(stickerSize).clip(RoundedCornerShape(10.dp)),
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
    val strings = LocalUiStrings.current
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
            Text(text = strings.editedShort, style = style, color = muted, maxLines = 1, softWrap = false)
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
                MessageStatus.SENDING -> strings.deliverySending
                MessageStatus.SENT -> strings.deliverySent
                MessageStatus.READ -> strings.deliveryRead
                MessageStatus.FAILED -> strings.deliveryFailed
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
    val strings = LocalUiStrings.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(3.dp)
                .height(26.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = repliedTo?.text?.take(80)?.ifBlank { null }
                ?: String.format(strings.messageNumber, replyToId),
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
 * Waveform of a voice message. Telegram-supplied samples win; messages without
 * a stored waveform keep the deterministic bars derived from the media id.
 * Bars behind the playback cursor use the accent colour.
 */
@Composable
private fun Waveform(
    seed: String,
    modifier: Modifier = Modifier,
    samples: List<Int> = emptyList(),
    progress: Float = 0f,
) {
    val bars = remember(seed, samples) {
        if (samples.isEmpty()) {
            waveformBars(seed)
        } else {
            WaveformLogic.bars(samples, WAVEFORM_BARS)
        }
    }
    val played = WaveformLogic.playedBars(progress, bars.size)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        bars.forEachIndexed { index, value ->
            val color = if (index < played) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            }
            Box(
                Modifier
                    .width(2.dp)
                    .height((5f + value * 17f).dp)
                    .background(color, RoundedCornerShape(1.dp)),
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
    if (!ExternalLinks.isAllowedExternalScheme(url)) return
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

/** Corner radii for ordinary message bubbles; media keeps the default table. */
internal data class TextBubbleCorners(
    val topStart: androidx.compose.ui.unit.Dp,
    val topEnd: androidx.compose.ui.unit.Dp,
    val bottomStart: androidx.compose.ui.unit.Dp,
    val bottomEnd: androidx.compose.ui.unit.Dp,
)

/** True only for plain, visible text messages; every media/bot/poll variant is excluded. */
internal fun isPlainTextBubble(message: com.ayurust.data.model.Message): Boolean =
    message.media == null &&
        message.poll == null &&
        message.contact == null &&
        message.dice == null &&
        message.location == null &&
        message.groupedId == null &&
        message.markup.isEmpty() &&
        message.text.isNotBlank() &&
        !message.deleted

internal fun textBubbleCorners(
    lessRoundedTextBubbles: Boolean,
    outgoing: Boolean,
    joinsPrevious: Boolean,
    joinsNext: Boolean,
): TextBubbleCorners {
    val outer = androidx.compose.ui.unit.Dp(if (lessRoundedTextBubbles) 10f else 18f)
    val joinedTop = androidx.compose.ui.unit.Dp(if (lessRoundedTextBubbles) 6f else 8f)
    val joinedBottom = androidx.compose.ui.unit.Dp(if (lessRoundedTextBubbles) 6f else 8f)
    val freeBottom = androidx.compose.ui.unit.Dp(if (lessRoundedTextBubbles) 3f else 5f)
    val topEdge = if (joinsPrevious) joinedTop else outer
    val bottomEdge = if (joinsNext) joinedBottom else freeBottom
    return if (outgoing) {
        TextBubbleCorners(
            topStart = outer,
            topEnd = topEdge,
            bottomStart = outer,
            bottomEnd = bottomEdge,
        )
    } else {
        TextBubbleCorners(
            topStart = topEdge,
            topEnd = outer,
            bottomStart = bottomEdge,
            bottomEnd = outer,
        )
    }
}
