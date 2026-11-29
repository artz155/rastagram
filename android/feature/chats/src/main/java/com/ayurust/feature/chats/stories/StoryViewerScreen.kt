package com.ayurust.feature.chats.stories

import android.net.Uri
import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.ayurust.data.model.Story
import com.ayurust.data.model.StoryPeer
import com.ayurust.ui.components.InitialsAvatar
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.strings.UiStrings
import kotlinx.coroutines.delay
import java.io.File

/**
 * Full-screen story viewer. Photos advance after five seconds, videos advance
 * when ExoPlayer reports the end, and the whole screen is split into tap zones
 * (left = previous, right = next). Read receipts are requested by
 * [StoriesViewModel]; Rust decides whether Ghost Mode suppresses them.
 */
@Composable
fun StoryViewerScreen(
    state: StoriesUiState,
    avatars: Map<Long, String>,
    onClose: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onRetry: () -> Unit,
    onReact: (String) -> Unit,
    onReplyDraftChange: (String) -> Unit = {},
    onSendReply: () -> Unit = {},
    onOpenViewers: () -> Unit = {},
    onCloseViewers: () -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val peer = state.activePeerId?.let { id -> state.peers.firstOrNull { it.peerId == id } }
        ?: return
    val story = peer.stories.getOrNull(state.index) ?: return
    val key = storyKey(peer.peerId, story.id)
    val media = state.media[key]
    var videoProgress by remember(key) { mutableFloatStateOf(0f) }
    var videoPlaying by remember(key) { mutableStateOf(true) }
    var videoAttempt by remember(key) { androidx.compose.runtime.mutableIntStateOf(0) }
    var playbackError by remember(key) { mutableStateOf<String?>(null) }
    var replyFocused by remember { mutableStateOf(false) }
    val photoProgress = remember(key) { Animatable(0f) }

    LaunchedEffect(key, media?.path) {
        playbackError = null
    }

    // A focused reply composer holds the photo: its timer and the progress bar
    // restart when the field loses focus.
    LaunchedEffect(key, media?.path, replyFocused) {
        if (media != null && !media.isVideo && !replyFocused) {
            photoProgress.snapTo(0f)
            photoProgress.animateTo(1f, tween(durationMillis = 5_000, easing = LinearEasing))
        }
    }

    // Swiping to another story drops the composer (the ViewModel clears the
    // draft), so the focus and the keyboard go with it.
    LaunchedEffect(key) {
        focusManager.clearFocus()
        replyFocused = false
    }

    // A successful reply clears the draft; drop focus so the keyboard closes.
    LaunchedEffect(state.repliesSent) {
        if (state.repliesSent > 0) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val playbackFailure = playbackError
        // Media or a state overlay fills the screen.
        when {
            playbackFailure != null -> StoryError(
                message = playbackFailure,
                onRetry = {
                    playbackError = null
                    videoAttempt += 1
                },
            )

            state.storyError != null -> StoryError(
                message = state.storyError,
                onRetry = onRetry,
            )

            media == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }

            media.isVideo -> StoryVideo(
                media = media,
                attempt = videoAttempt,
                paused = !videoPlaying || replyFocused,
                onProgress = { videoProgress = it },
                onFinished = onNext,
                onError = { message -> playbackError = message },
            )

            else -> StoryPhoto(
                media = media,
                story = story,
                paused = replyFocused,
                onFinished = onNext,
            )
        }

        // Tap zones sit above the media but below the chrome.
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(0.3f)
                    .fillMaxHeight()
                    .clickable { onPrevious() },
            )
            Box(
                Modifier
                    .weight(0.4f)
                    .fillMaxHeight()
                    .clickable {
                        if (media?.isVideo == true) videoPlaying = !videoPlaying
                    },
            )
            Box(
                Modifier
                    .weight(0.3f)
                    .fillMaxHeight()
                    .clickable { onNext() },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            StoryProgress(
                count = peer.stories.size,
                index = state.index,
                currentProgress = if (media?.isVideo == true) {
                    videoProgress
                } else {
                    photoProgress.value
                },
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val avatarPath = avatars[peer.peerId]
                if (avatarPath != null) {
                    AsyncImage(
                        model = File(avatarPath),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(50)),
                    )
                } else {
                    InitialsAvatar(
                        title = peer.title,
                        color = 0xFF3390EC.toInt(),
                        size = 34.dp,
                    )
                }
                Spacer(Modifier.size(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = peer.title.ifBlank { strings.stories },
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = storyTime(story.date, strings),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
                IconButton(onClick = onOpenViewers) {
                    Icon(
                        Icons.Filled.Visibility,
                        contentDescription = "Viewers",
                        tint = Color.White,
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = strings.closeStories,
                        tint = Color.White,
                    )
                }
            }
            if (state.ghostSuppressed) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = strings.ghostViewNotSent,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            if (state.readStatus == StoryReadStatus.FAILED) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = strings.storyReadFailed,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (story.caption.isNotBlank()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                            ),
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text(
                        text = story.caption,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            StoryReactions(
                chosen = story.sentReaction,
                error = state.reactionError,
                onReact = onReact,
            )

            Spacer(Modifier.height(10.dp))
            StoryReplyBar(
                draft = state.replyDraft,
                sending = state.sendingReply,
                error = state.replyError,
                onDraftChange = onReplyDraftChange,
                onSend = onSendReply,
                onFocusChange = { replyFocused = it },
            )
            Spacer(Modifier.height(12.dp))
        }
    }

    val viewers = state.viewers
    if (viewers != null || state.viewersLoading || state.viewersError != null) {
        AlertDialog(
            onDismissRequest = onCloseViewers,
            title = { Text("Viewers") },
            text = {
                when {
                    state.viewersLoading -> Box(
                        Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator(Modifier.size(24.dp)) }

                    state.viewersError != null -> Text(
                        state.viewersError,
                        color = MaterialTheme.colorScheme.error,
                    )

                    viewers.isNullOrEmpty() -> Text("No views yet")

                    else -> LazyColumn(Modifier.height(320.dp)) {
                        items(viewers, key = { viewer -> viewer.userId }) { viewer ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        viewer.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!viewer.username.isNullOrBlank()) {
                                        Text(
                                            "@${viewer.username}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                val reaction = viewer.reaction
                                if (!reaction.isNullOrBlank()) {
                                    Text(reaction, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseViewers) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun StoryReactions(
    chosen: String?,
    error: String?,
    onReact: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("❤️", "🔥", "😂", "😮", "😢").forEach { emoticon ->
                val selected = chosen == emoticon
                androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(50),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                    } else {
                        Color.White.copy(alpha = 0.16f)
                    },
                    modifier = Modifier.clickable { onReact(emoticon) },
                ) {
                    Text(
                        text = emoticon,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
        error?.let {
            Spacer(Modifier.height(6.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.8f),
            )
        }
    }
}


/**
 * Compact reply composer pinned to the bottom of the viewer. The field and the
 * send button are disabled while a reply is in flight, and the button also
 * stays inert for a whitespace-only draft.
 */
@Composable
private fun StoryReplyBar(
    draft: String,
    sending: Boolean,
    error: String?,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
) {
    val strings = LocalUiStrings.current
    val sendEnabled = canSendStoryReply(draft, sending)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.4f))
                    .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = strings.reply,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.55f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    enabled = !sending,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = if (sending) {
                            Color.White.copy(alpha = 0.6f)
                        } else {
                            Color.White
                        },
                    ),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = { if (sendEnabled) onSend() },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onFocusChange(it.isFocused) },
                )
            }
            Spacer(Modifier.size(8.dp))
            if (sending) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(42.dp)
                        .padding(10.dp),
                    color = Color.White.copy(alpha = 0.85f),
                    strokeWidth = 2.dp,
                )
            } else {
                IconButton(onClick = onSend, enabled = sendEnabled) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = strings.reply,
                        tint = if (sendEnabled) {
                            Color.White
                        } else {
                            Color.White.copy(alpha = 0.35f)
                        },
                    )
                }
            }
        }
        error?.let { message ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.85f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StoryProgress(count: Int, index: Int, currentProgress: Float) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
        repeat(count) { segment ->
            LinearProgressIndicator(
                progress = {
                    when {
                        segment < index -> 1f
                        segment == index -> currentProgress.coerceIn(0f, 1f)
                        else -> 0f
                    }
                },
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.3f),
                modifier = Modifier
                    .weight(1f)
                    .height(2.dp),
            )
        }
    }
}

@Composable
private fun StoryPhoto(
    media: StoryMedia,
    story: Story,
    paused: Boolean,
    onFinished: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val ratio = story.media?.let { ref ->
        val width = ref.width ?: 0
        val height = ref.height ?: 0
        if (width > 0 && height > 0) width.toFloat() / height.toFloat() else null
    }
    // Typing a reply holds the story: the five-second timer restarts when the
    // composer loses focus.
    LaunchedEffect(media.path, paused) {
        if (paused) return@LaunchedEffect
        delay(5_000)
        onFinished()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = File(media.path),
            contentDescription = strings.storyPhoto,
            contentScale = ContentScale.Fit,
            modifier = if (ratio != null) {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio)
            } else {
                Modifier.fillMaxSize()
            },
        )
    }
}

/**
 * Story video player. Uses the same Media3 ExoPlayer stack as chat videos, but
 * without chat controls: the story chrome owns navigation and progress.
 */
@Composable
private fun StoryVideo(
    media: StoryMedia,
    attempt: Int,
    paused: Boolean,
    onProgress: (Float) -> Unit,
    onFinished: () -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val strings = LocalUiStrings.current
    val player = remember(media.path, attempt) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(media.path))))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    LaunchedEffect(player, paused) {
        if (paused) player.pause() else player.play()
    }
    LaunchedEffect(player) {
        player.addListener(
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) onFinished()
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    onError(error.message ?: strings.couldNotPlayVideo)
                }
            },
        )
    }
    LaunchedEffect(player) {
        while (true) {
            val duration = player.duration
            if (duration > 0) {
                onProgress((player.currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f))
            }
            delay(120)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { view -> player.setVideoTextureView(view) }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun StoryError(message: String, onRetry: () -> Unit) {
    val strings = LocalUiStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = strings.couldNotLoadStory,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.75f),
        )
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onRetry) {
            Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White)
            Spacer(Modifier.size(6.dp))
            Text(strings.retry, color = Color.White)
        }
    }
}

private fun storyTime(unixSeconds: Long, strings: UiStrings): String {
    val minutes = ((System.currentTimeMillis() / 1_000L - unixSeconds).coerceAtLeast(0L)) / 60L
    return when {
        minutes < 1 -> strings.justNow
        minutes < 60 -> String.format(strings.minutesAgo, minutes)
        minutes < 24 * 60 -> String.format(strings.hoursAgo, minutes / 60)
        else -> String.format(strings.daysAgo, minutes / (24 * 60))
    }
}
