package com.ayurust.feature.chats.media

import android.net.Uri
import android.view.TextureView
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import com.ayurust.ui.strings.LocalUiStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

/**
 * Full-screen media viewer for the photos and videos loaded in a chat.
 *
 * Photos support pinch zoom (1x–5x), panning, double tap (1x ↔ 2.5x around the
 * tapped point) and drag-to-dismiss. At 1x a vertical drag past the threshold
 * closes the viewer with an animation, while a horizontal swipe moves to the
 * previous or next loaded media. Videos keep their player but ignore zoom;
 * the same swipe and drag gestures still page/close them.
 *
 * All paging uses [ViewerEntry.path] files that already exist locally: the
 * viewer never starts a network request. Entries without a downloaded file
 * fall back to the cached thumbnail and are marked as a preview.
 *
 * @param entries media of the current chat in chronological order.
 * @param initialMessageId message to open first.
 * @param onClose called once the close animation (tap/drag) has finished.
 * @param onSave invoked with the message id of the visible media.
 * @param onForward invoked with the message id of the visible media.
 * @param onShowInChat invoked with the message id of the visible media.
 */
@Composable
internal fun MediaViewer(
    entries: List<ViewerEntry>,
    initialMessageId: Long,
    onClose: () -> Unit,
    onSave: (Long) -> Unit = {},
    onForward: (Long) -> Unit = {},
    onShowInChat: (Long) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()

    val ids = remember(entries) { entries.map { it.messageId } }
    var state by remember(initialMessageId) {
        mutableStateOf(
            MediaViewerState(
                ids = ids,
                index = MediaViewerState.indexOf(ids, initialMessageId).coerceAtLeast(0),
            ),
        )
    }
    // A background refresh replaces the loaded window; keep the visible item.
    LaunchedEffect(ids) { state = state.withIds(ids) }

    val latestEntries by rememberUpdatedState(entries)
    val latestClose by rememberUpdatedState(onClose)

    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var mediaBounds by remember(state.currentId) { mutableStateOf(IntSize.Zero) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var closing by remember { mutableStateOf(false) }

    fun springBack() {
        if (dragY == 0f) return
        scope.launch {
            animate(initialValue = dragY, targetValue = 0f, animationSpec = tween(160)) { value, _ ->
                dragY = value
            }
        }
    }

    fun dismiss() {
        if (closing) return
        closing = true
        val target = viewport.height.toFloat().takeIf { it > 0f } ?: 1_000f
        scope.launch {
            animate(initialValue = dragY, targetValue = target, animationSpec = tween(200)) { value, _ ->
                dragY = value
            }
            latestClose()
        }
    }

    fun showRelative(step: Int) {
        val next = state.showIndex(state.index + step)
        if (next != state) {
            state = next
            dragY = 0f
        }
    }

    val current = entries.getOrNull(state.index)
    val heightPx = viewport.height.toFloat().takeIf { it > 0f } ?: 1_000f
    val widthPx = viewport.width.toFloat().takeIf { it > 0f } ?: 1_000f
    val scrimAlpha = (1f - MediaViewerState.dismissProgress(dragY, heightPx) * 0.65f)
        .coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .onSizeChanged { viewport = it }
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var dx = 0f
                    var dy = 0f
                    var dragging = false
                    var multiTouch = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size > 1 && !multiTouch) {
                            multiTouch = true
                            // A second finger turns the drag into a pinch.
                            dragY = 0f
                        }
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: pressed.first()
                        tracker.addPosition(pointer.uptimeMillis, pointer.position)
                        dx = pointer.position.x - down.position.x
                        dy = pointer.position.y - down.position.y
                        val video = latestEntries.getOrNull(state.index)?.isVideo == true
                        // Clamp against the drawn image when it is smaller than
                        // the screen; the viewer centres it, so x is enough.
                        val boundsX = mediaBounds.width.toFloat().takeIf { it > 0f } ?: widthPx
                        val boundsY = mediaBounds.height.toFloat().takeIf { it > 0f } ?: heightPx
                        when {
                            multiTouch -> {
                                if (!video) {
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    if (zoomChange != 1f) {
                                        state = state.zoomBy(zoomChange, boundsX, boundsY)
                                    }
                                    if (panChange != Offset.Zero) {
                                        state = state.panBy(
                                            panChange.x,
                                            panChange.y,
                                            boundsX,
                                            boundsY,
                                        )
                                    }
                                }
                                event.changes.forEach { change ->
                                    if (change.pressed) change.consume()
                                }
                                dragging = true
                            }
                            state.zoom > MediaViewerState.ZOOMED_EPSILON -> {
                                val panChange = event.calculatePan()
                                state = state.panBy(panChange.x, panChange.y, boundsX, boundsY)
                                event.changes.forEach { change ->
                                    if (change.pressed) change.consume()
                                }
                                dragging = true
                            }
                            else -> {
                                if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                                    dragging = true
                                }
                                if (dragging) {
                                    pointer.consume()
                                    dragY = if (abs(dy) > abs(dx)) dy else 0f
                                }
                            }
                        }
                    }
                    if (!dragging || multiTouch) {
                        springBack()
                    } else if (state.zoom > MediaViewerState.ZOOMED_EPSILON) {
                        springBack()
                    } else {
                        val velocity = tracker.calculateVelocity()
                        if (abs(dy) > abs(dx)) {
                            if (MediaViewerState.shouldDismiss(dy, velocity.y, heightPx)) {
                                dismiss()
                            } else {
                                springBack()
                            }
                        } else {
                            val step = MediaViewerState.swipeStep(dx, velocity.x, widthPx)
                            if (step == 0) {
                                springBack()
                            } else {
                                showRelative(step)
                            }
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        if (state.zoom > MediaViewerState.ZOOMED_EPSILON) {
                            state = state.resetZoom()
                        } else {
                            latestClose()
                        }
                    },
                    onDoubleTap = { tap ->
                        val video = latestEntries.getOrNull(state.index)?.isVideo == true
                        if (!video) {
                            val boundsX = mediaBounds.width.toFloat().takeIf { it > 0f } ?: widthPx
                            val boundsY = mediaBounds.height.toFloat().takeIf { it > 0f } ?: heightPx
                            // The photo is centred, so the pointer position is
                            // shifted into the photo's own coordinate space.
                            val left = (widthPx - boundsX) / 2f
                            val top = (heightPx - boundsY) / 2f
                            state = state.doubleTap(
                                tapX = tap.x - left,
                                tapY = tap.y - top,
                                viewportWidth = boundsX,
                                viewportHeight = boundsY,
                            )
                        }
                    },
                )
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = dragY },
        ) {
            if (current != null) {
                if (current.isVideo) {
                    ViewerVideo(current)
                } else {
                    ViewerPhoto(
                        entry = current,
                        zoom = state.zoom,
                        panX = state.panX,
                        panY = state.panY,
                        onBoundsChanged = { mediaBounds = it },
                    )
                }
            }
            if (current != null && !current.fullSize) {
                Text(
                    text = "Preview",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 76.dp),
                )
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .swallowTaps()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { dismiss() }) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = strings.close,
                    tint = Color.White,
                )
            }
            Spacer(Modifier.weight(1f))
            if (entries.size > 1) {
                Text(
                    text = "${state.index + 1} / ${entries.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.85f),
                )
            }
            Spacer(Modifier.weight(1f))
            // Balances the close button so the counter stays centred.
            Spacer(Modifier.size(48.dp))
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
                .swallowTaps()
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val messageId = current?.messageId
            IconButton(
                onClick = { messageId?.let(onSave) },
                enabled = messageId != null,
            ) {
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = strings.save,
                    tint = Color.White,
                )
            }
            IconButton(
                onClick = { messageId?.let(onForward) },
                enabled = messageId != null,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Forward,
                    contentDescription = strings.forward,
                    tint = Color.White,
                )
            }
            IconButton(
                onClick = { messageId?.let(onShowInChat) },
                enabled = messageId != null,
            ) {
                Icon(
                    imageVector = Icons.Filled.Chat,
                    contentDescription = "Show in chat",
                    tint = Color.White,
                )
            }
        }
    }
}

@Composable
private fun ViewerPhoto(
    entry: ViewerEntry,
    zoom: Float,
    panX: Float,
    panY: Float,
    onBoundsChanged: (IntSize) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val ratio = aspectOf(entry)
        val availableRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else ratio
        val fitted = if (availableRatio > ratio) {
            Modifier.fillMaxHeight().aspectRatio(ratio)
        } else {
            Modifier.fillMaxWidth().aspectRatio(ratio)
        }
        AsyncImage(
            model = File(entry.path),
            contentDescription = "Photo",
            contentScale = ContentScale.Fit,
            modifier = fitted
                .onSizeChanged(onBoundsChanged)
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = panX
                    translationY = panY
                },
        )
    }
}

@Composable
private fun ViewerVideo(entry: ViewerEntry) {
    if (!entry.fullSize) {
        // Only the chat thumbnail is cached; showing a player over a JPEG would
        // fail, so the page stays a static preview until the message is opened
        // from the chat again.
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val ratio = aspectOf(entry, fallback = 16f / 9f)
            val availableRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else ratio
            val fitted = if (availableRatio > ratio) {
                Modifier.fillMaxHeight().aspectRatio(ratio)
            } else {
                Modifier.fillMaxWidth().aspectRatio(ratio)
            }
            AsyncImage(
                model = File(entry.path),
                contentDescription = "Video preview",
                contentScale = ContentScale.Fit,
                modifier = fitted,
            )
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(64.dp),
            )
        }
        return
    }

    val context = LocalContext.current
    val player = remember(entry.path) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(entry.path))))
            prepare()
            playWhenReady = true
            repeatMode = if (entry.roundVideo) {
                androidx.media3.common.Player.REPEAT_MODE_ONE
            } else {
                androidx.media3.common.Player.REPEAT_MODE_OFF
            }
        }
    }
    var playing by remember { mutableStateOf(true) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.takeIf { it > 0L } ?: 0L
            playing = player.isPlaying
            delay(250)
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val ratio = if (entry.roundVideo) 1f else aspectOf(entry, fallback = 16f / 9f)
        val availableRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else ratio
        val videoModifier = if (entry.roundVideo) {
            Modifier
                .size(320.dp)
                .clip(CircleShape)
        } else {
            (if (availableRatio > ratio) {
                Modifier.fillMaxHeight().aspectRatio(ratio)
            } else {
                Modifier.fillMaxWidth().aspectRatio(ratio)
            }).clip(RoundedCornerShape(8.dp))
        }
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { view -> player.setVideoTextureView(view) }
            },
            modifier = videoModifier.clickable {
                if (player.isPlaying) player.pause() else player.play()
            },
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, bottom = 76.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    if (player.isPlaying) player.pause() else player.play()
                }) {
                    Icon(
                        imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playing) "Pause" else "Play",
                        tint = Color.White,
                    )
                }
                Text(
                    text = "${formatClock(positionMs)} / ${formatClock(durationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                )
            }
            LinearProgressIndicator(
                progress = {
                    if (durationMs > 0L) {
                        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Aspect ratio of the media, clamped so a bogus server value cannot break layout. */
private fun aspectOf(entry: ViewerEntry, fallback: Float = 1f): Float {
    val width = entry.width ?: 0
    val height = entry.height ?: 0
    if (width <= 0 || height <= 0) return fallback
    return (width.toFloat() / height).coerceIn(0.2f, 5f)
}

/** Keeps a tap on empty space inside the chrome from closing the viewer. */
private fun Modifier.swallowTaps(): Modifier = pointerInput(Unit) {
    detectTapGestures(onTap = {})
}

private fun formatClock(millis: Long): String {
    val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}
