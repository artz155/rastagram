package com.ayurust.feature.chats.media

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ayurust.feature.chats.ViewerMedia
import java.io.File

/**
 * Full-screen photo viewer with pinch and double-tap zoom.
 *
 * The scrim itself is tappable and closes the viewer, while gestures on the
 * image are consumed by the image so they never reach the scrim.
 */
@Composable
internal fun MediaViewer(media: ViewerMedia, onClose: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var bounds by remember { mutableStateOf(IntSize.Zero) }

    var requestedFactor by remember(media.path) { mutableStateOf<Int?>(null) }
    var enhanced by remember(media.path) { mutableStateOf<Bitmap?>(null) }
    var showEnhanced by remember(media.path) { mutableStateOf(false) }
    var busy by remember(media.path) { mutableStateOf(false) }
    var error by remember(media.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(media.path, requestedFactor) {
        val factor = requestedFactor ?: return@LaunchedEffect
        busy = true
        error = null
        enhanced = null
        showEnhanced = false
        try {
            enhanced = MediaEnhancer.enhance(File(media.path), factor)
            showEnhanced = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "Photo enhancement failed"
        } finally {
            busy = false
            requestedFactor = null
        }
    }

    fun resetZoom() {
        scale = 1f
        offset = Offset.Zero
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onClose() })
            },
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val ratio = aspectOf(media)
            val availableRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else ratio
            val fitted = if (availableRatio > ratio) {
                Modifier.fillMaxHeight().aspectRatio(ratio)
            } else {
                Modifier.fillMaxWidth().aspectRatio(ratio)
            }
            AsyncImage(
                model = if (showEnhanced) enhanced ?: File(media.path) else File(media.path),
                contentDescription = "Photo",
                contentScale = ContentScale.Fit,
                modifier = fitted
                    .onSizeChanged { bounds = it }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = nextScale
                            offset = if (nextScale <= 1f) {
                                Offset.Zero
                            } else {
                                val maxX = bounds.width * (nextScale - 1f) / 2f
                                val maxY = bounds.height * (nextScale - 1f) / 2f
                                Offset(
                                    x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.01f) resetZoom() else scale = 2.5f
                            },
                        )
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
        }
        if (media.mimeType.startsWith("image/")) {
            Column(
                modifier = Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .background(Color.Black.copy(alpha = 0.85f))
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Offline enhancement (non-AI)", color = Color.White)
                Row {
                    TextButton(onClick = { requestedFactor = 2 }, enabled = !busy) {
                        Text("2×")
                    }
                    TextButton(onClick = { requestedFactor = 4 }, enabled = !busy) {
                        Text("4×")
                    }
                    if (enhanced != null) {
                        TextButton(onClick = { showEnhanced = !showEnhanced }) {
                            Text(if (showEnhanced) "Original" else "Enhanced")
                        }
                    }
                }
                if (busy) Text("Processing…", color = Color.White)
                error?.let { Text(it, color = Color.White) }
            }
        }
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Close",
                tint = Color.White,
            )
        }
    }
}

private fun aspectOf(media: ViewerMedia): Float {
    val width = media.width ?: 0
    val height = media.height ?: 0
    if (width <= 0 || height <= 0) return 1f
    return (width.toFloat() / height).coerceIn(0.2f, 5f)
}
