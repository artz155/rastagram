package com.ayurust.feature.recorder

import android.os.SystemClock
import android.view.Surface
import androidx.camera.core.Preview
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** Presses shorter than this toggle recording; longer presses record only while held. */
private const val HOLD_TO_RECORD_MS = 350L

/** Telegram-style red used for the record button and the "live" indicator. */
private val RecorderRed = Color(0xFFFF3B30)

/** Primary color of the round video note button. */
private val RecorderAccent = Color(0xFF3390EC)

/** Reasons for showing the blocking error panel instead of the camera controls. */
internal enum class FailureAction {
    AskAgain,
    OpenSettings,
    RetryCamera,
}

/** A blocking recorder problem with the recovery action offered to the user. */
internal data class RecorderFailure(
    val message: String,
    val action: FailureAction,
) {
    val primaryLabel: String
        get() = when (action) {
            FailureAction.AskAgain -> "Allow access"
            FailureAction.OpenSettings -> "Open settings"
            FailureAction.RetryCamera -> "Try again"
        }
}

/** Full-width bar with the cancel action, the room title and the lens switch. */
@Composable
internal fun RecorderTopBar(
    title: String,
    canSwitchCamera: Boolean,
    onClose: () -> Unit,
    onSwitchCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Cancel recording",
                tint = Color.White,
            )
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = onSwitchCamera, enabled = canSwitchCamera) {
            Icon(
                imageVector = Icons.Filled.Cameraswitch,
                contentDescription = "Switch camera",
                tint = if (canSwitchCamera) Color.White else Color.White.copy(alpha = 0.35f),
            )
        }
    }
}

/**
 * Camera preview clipped to a circle by the caller.
 *
 * [PreviewView] runs in compatible (TextureView) mode so that the Compose circular clip is
 * honoured; the surface view implementation ignores arbitrary clipping on some devices.
 */
@Composable
internal fun CircularCameraPreview(
    preview: Preview,
    videoCapture: VideoCapture<Recorder>,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { context ->
            PreviewView(context).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                setBackgroundColor(android.graphics.Color.BLACK)
                preview.setSurfaceProvider(surfaceProvider)
            }
        },
        update = { view ->
            val rotation = view.display?.rotation ?: Surface.ROTATION_0
            if (preview.targetRotation != rotation) {
                preview.targetRotation = rotation
                videoCapture.targetRotation = rotation
            }
        },
        modifier = modifier,
    )
}

/**
 * Round record button with an elapsed-time ring.
 *
 * A quick tap toggles recording; holding the button records for as long as it stays pressed.
 */
@Composable
internal fun RecordButton(
    isRecording: Boolean,
    enabled: Boolean,
    progress: Float,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val actionLabel = if (isRecording) "Stop recording" else "Start recording"
    // The gesture block must survive the isRecording state change that it itself triggers,
    // otherwise the press coroutine would be cancelled before the finger is released.
    val recordingState = rememberUpdatedState(isRecording)

    Box(
        modifier = modifier
            .size(96.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics {
                role = Role.Button
                contentDescription = actionLabel
                if (enabled) {
                    onClick(label = actionLabel) {
                        if (isRecording) onStop() else onStart()
                        true
                    }
                }
            }
            .pointerInput(enabled) {
                if (!enabled) {
                    return@pointerInput
                }
                detectTapGestures(
                    onPress = {
                        if (recordingState.value) {
                            if (tryAwaitRelease()) {
                                onStop()
                            }
                        } else {
                            val pressedAt = SystemClock.elapsedRealtime()
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onStart()
                            val released = tryAwaitRelease()
                            val heldLongEnough =
                                SystemClock.elapsedRealtime() - pressedAt >= HOLD_TO_RECORD_MS
                            if (released && heldLongEnough) {
                                onStop()
                            }
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 5.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            val topLeft = Offset(inset, inset)
            drawArc(
                color = Color.White.copy(alpha = 0.22f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth),
            )
            if (progress > 0f) {
                drawArc(
                    color = Color.White,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(if (isRecording) Color.White else RecorderAccent),
            contentAlignment = Alignment.Center,
        ) {
            if (isRecording) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(RecorderRed),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.18f)),
                )
            }
        }
    }
}

/** Blocking error state: explains the problem and offers recovery or cancel. */
@Composable
internal fun RecorderFailurePanel(
    failure: RecorderFailure,
    onPrimaryAction: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (failure.action == FailureAction.OpenSettings) {
                    Icons.Filled.Lock
                } else {
                    Icons.Filled.VideocamOff
                },
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(32.dp),
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "Cannot record",
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = failure.message,
            color = Color.White.copy(alpha = 0.7f),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(28.dp))
        Button(
            onClick = onPrimaryAction,
            colors = ButtonDefaults.buttonColors(
                containerColor = RecorderAccent,
                contentColor = Color.White,
            ),
        ) {
            Text(text = failure.primaryLabel)
        }
        Spacer(modifier = Modifier.height(4.dp))
        TextButton(onClick = onCancel) {
            Text(text = "Cancel", color = Color.White.copy(alpha = 0.7f))
        }
    }
}

/** Blocking progress overlay shown while Media3 transcodes the note into a square. */
@Composable
internal fun PreparingVideoNoteOverlay(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.8f))
            .pointerInput(Unit) {
                // Swallow taps so the disabled camera controls underneath stay inert.
                detectTapGestures { }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            color = Color.White,
            strokeWidth = 3.dp,
        )
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Preparing video message…",
            color = Color.White,
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Cropping to a square and re-encoding",
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(20.dp))
        TextButton(onClick = onCancel) {
            Text(text = "Cancel", color = Color.White.copy(alpha = 0.75f))
        }
    }
}

/** Timer under the preview: "m:ss / max" while recording, the limit otherwise. */
@Composable
internal fun RecordingIndicator(
    isRecording: Boolean,
    elapsedMillis: Long,
    maxDurationSecs: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (isRecording) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(RecorderRed),
            )
            Spacer(modifier = Modifier.size(8.dp))
            Text(
                text = "${formatDuration(elapsedMillis)} / ${formatDuration(maxDurationSecs * 1000L)}",
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
            )
        } else {
            Text(
                text = "Up to ${formatDuration(maxDurationSecs * 1000L)}",
                color = Color.White.copy(alpha = 0.55f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
