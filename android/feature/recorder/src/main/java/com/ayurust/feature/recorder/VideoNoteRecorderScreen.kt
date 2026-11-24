package com.ayurust.feature.recorder

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Telegram caps round video messages at one minute. */
private const val MAX_VIDEO_NOTE_SECS = 60

/** Shortest accepted video note, in seconds. */
private const val MIN_VIDEO_NOTE_SECS = 1

private const val NANOS_PER_MILLI = 1_000_000L

/**
 * Full-screen recorder for round video messages ("video notes").
 *
 * Shows a dark, circular camera preview and records an H.264/AAC MP4 with sound into the
 * application cache. A quick tap on the record button starts and stops recording; holding the
 * button records only while it stays pressed. Recording stops automatically at [maxDurationSecs].
 *
 * CameraX 1.4 cannot encode a 1:1 track, so the camera writes a 4:3 file first. Media3 then
 * center-crops and scales it into a 512x512 square while keeping the audio track; only that
 * square file is handed to [onRecorded]. If the transform fails the raw recording is returned
 * instead, so a video note is never lost.
 *
 * When the user leaves the screen, any active recording is stopped and its partial file deleted.
 * [onRecorded] is called on the main thread with an absolute path to a finished file together with
 * its display size and rounded duration in seconds. The caller owns that file from then on.
 *
 * @param title room or chat title shown in the top bar.
 * @param maxDurationSecs hard limit for one video note, clamped to 1..60 seconds.
 * @param onCancel invoked when the user dismisses the recorder.
 * @param onRecorded invoked once per finished video note. The file lives in the application
 *   cache; copy or move it if it must outlive the cache.
 */
// Camera and microphone access is requested and checked at runtime before any capture call,
// which lint cannot infer from the permission launcher alone.
@SuppressLint("MissingPermission")
@Composable
fun VideoNoteRecorderScreen(
    title: String,
    maxDurationSecs: Int = 60,
    onCancel: () -> Unit,
    onRecorded: (filePath: String, width: Int, height: Int, durationSecs: Int) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val screenAlive = remember { AtomicBoolean(true) }
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentOnRecorded by rememberUpdatedState(onRecorded)

    val boundedMaxDuration = maxDurationSecs.coerceIn(MIN_VIDEO_NOTE_SECS, MAX_VIDEO_NOTE_SECS)
    val maxDurationMs = boundedMaxDuration * 1000L

    var permissionGranted by remember { mutableStateOf(context.hasRecorderPermissions()) }
    var permissionRequested by remember { mutableStateOf(false) }
    var permissionPermanentlyDenied by remember { mutableStateOf(false) }

    var cameraFailure by remember { mutableStateOf<RecorderFailure?>(null) }
    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var bindAttempt by remember { mutableIntStateOf(0) }
    var isCameraBound by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    var hasMultipleCameras by remember { mutableStateOf(false) }

    // Segments already finished by a mid-recording camera switch, plus the
    // elapsed time they represent. The final note is their concatenation.
    var segments by remember { mutableStateOf<List<File>>(emptyList()) }
    var segmentDurationMs by remember { mutableLongStateOf(0L) }
    var resumeSegmentAfterBind by remember { mutableStateOf(false) }

    var recording by remember { mutableStateOf<Recording?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recordingStartedAtMs by remember { mutableLongStateOf(0L) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var lastRecordedMs by remember { mutableLongStateOf(0L) }
    var finalizing by remember { mutableStateOf(false) }
    var cancelRequested by remember { mutableStateOf(false) }
    var transforming by remember { mutableStateOf(false) }
    var transformGeneration by remember { mutableIntStateOf(0) }
    var activeTransformer by remember { mutableStateOf<SquareVideoNoteTransform?>(null) }
    var intermediateFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var squareOutputFile by remember { mutableStateOf<File?>(null) }

    // CameraX has no 1:1 encoder: Recorder#setAspectRatio accepts only 4:3 or 16:9. 4:3 keeps
    // the largest part of the sensor; Media3 crops the result to a square afterwards.
    val recorder = remember {
        Recorder.Builder()
            .setQualitySelector(
                QualitySelector.fromOrderedList(
                    listOf(Quality.FHD, Quality.HD, Quality.SD),
                    FallbackStrategy.higherQualityOrLowerThan(Quality.FHD),
                ),
            )
            .setAspectRatio(AspectRatio.RATIO_4_3)
            .build()
    }
    val videoCapture = remember { VideoCapture.withOutput(recorder) }
    val preview = remember { Preview.Builder().build() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionRequested = true
        val granted = context.hasRecorderPermissions()
        permissionGranted = granted
        permissionPermanentlyDenied = !granted && RecorderPermissions.none { permission ->
            context.findActivity()?.shouldShowRequestPermissionRationale(permission) == true
        }
        if (granted) {
            cameraFailure = null
        }
    }

    fun resetPreparingState() {
        transforming = false
        finalizing = false
        activeTransformer = null
        intermediateFiles = emptyList()
        squareOutputFile = null
        segments = emptyList()
        segmentDurationMs = 0L
        resumeSegmentAfterBind = false
        elapsedMs = 0L
    }

    fun finishWithRawNote(rawFile: File, recordedMs: Long, generation: Int) {
        scope.launch {
            val metadata = withContext(Dispatchers.IO) {
                readVideoNoteMetadata(rawFile, recordedMs)
            }
            if (generation != transformGeneration) {
                return@launch
            }
            squareOutputFile?.delete()
            if (!screenAlive.get()) {
                rawFile.delete()
                return@launch
            }
            resetPreparingState()
            if (metadata == null) {
                rawFile.delete()
                cameraFailure = RecorderFailure(
                    message = "The recorded video could not be read. Please try again.",
                    action = FailureAction.RetryCamera,
                )
            } else {
                currentOnRecorded(
                    rawFile.absolutePath,
                    metadata.width,
                    metadata.height,
                    metadata.durationSecs.coerceIn(1, boundedMaxDuration),
                )
            }
        }
    }

    fun finishSquareNote(
        squareFile: File,
        rawFiles: List<File>,
        recordedMs: Long,
        generation: Int,
    ) {
        scope.launch {
            val metadata = withContext(Dispatchers.IO) {
                readVideoNoteMetadata(squareFile, recordedMs)
            }
            if (generation != transformGeneration) {
                return@launch
            }
            if (!screenAlive.get()) {
                squareFile.delete()
                rawFiles.forEach { it.delete() }
                return@launch
            }
            if (metadata == null) {
                Log.w(
                    VIDEO_NOTE_LOG_TAG,
                    "Square video note is unreadable; falling back to the raw recording",
                )
                squareFile.delete()
                if (rawFiles.size == 1) {
                    finishWithRawNote(rawFiles.single(), recordedMs, generation)
                } else {
                    rawFiles.forEach { it.delete() }
                    resetPreparingState()
                    cameraFailure = RecorderFailure(
                        message = "The video note could not be prepared. Please record again.",
                        action = FailureAction.RetryCamera,
                    )
                }
                return@launch
            }
            rawFiles.forEach { it.delete() }
            resetPreparingState()
            currentOnRecorded(
                squareFile.absolutePath,
                metadata.width,
                metadata.height,
                metadata.durationSecs.coerceIn(1, boundedMaxDuration),
            )
        }
    }

    fun cancelPreparation(leaveScreen: Boolean) {
        if (!transforming) {
            return
        }
        transformGeneration += 1
        val transformer = activeTransformer
        activeTransformer = null
        runCatching { transformer?.cancel() }
        squareOutputFile?.delete()
        intermediateFiles.forEach { it.delete() }
        resetPreparingState()
        if (leaveScreen) {
            currentOnCancel()
        }
    }

    fun startPreparingSquareNote(rawFiles: List<File>, recordedMs: Long) {
        val first = rawFiles.firstOrNull() ?: return
        val squareFile = squareVideoNoteFile(first)
        transformGeneration += 1
        val generation = transformGeneration
        intermediateFiles = rawFiles
        squareOutputFile = squareFile
        transforming = true
        finalizing = true
        val transformer = try {
            startSquareVideoNoteTransform(
                context = context,
                inputs = rawFiles,
                output = squareFile,
                onCompleted = {
                    if (generation == transformGeneration) {
                        finishSquareNote(squareFile, rawFiles, recordedMs, generation)
                    }
                },
                onFailed = { error ->
                    if (generation == transformGeneration) {
                        Log.w(
                            VIDEO_NOTE_LOG_TAG,
                            "Square video note transform failed; using the raw recording",
                            error,
                        )
                        squareFile.delete()
                        if (rawFiles.size == 1) {
                            finishWithRawNote(rawFiles.single(), recordedMs, generation)
                        } else {
                            rawFiles.forEach { it.delete() }
                            resetPreparingState()
                            cameraFailure = RecorderFailure(
                                message = "The video note could not be prepared. Please record again.",
                                action = FailureAction.RetryCamera,
                            )
                        }
                    }
                },
            )
        } catch (error: Exception) {
            Log.w(
                VIDEO_NOTE_LOG_TAG,
                "Square video note transform could not start; using the raw recording",
                error,
            )
            squareFile.delete()
            if (rawFiles.size == 1) {
                finishWithRawNote(rawFiles.single(), recordedMs, generation)
            } else {
                rawFiles.forEach { it.delete() }
                resetPreparingState()
                cameraFailure = RecorderFailure(
                    message = "The video note could not be prepared. Please record again.",
                    action = FailureAction.RetryCamera,
                )
            }
            return
        }
        activeTransformer = transformer
    }

    val onVideoRecordEvent: (VideoRecordEvent, File) -> Unit = { event, file ->
        when (event) {
            is VideoRecordEvent.Status -> {
                lastRecordedMs = event.recordingStats.recordedDurationNanos / NANOS_PER_MILLI
            }

            is VideoRecordEvent.Finalize -> {
                val cancelled = cancelRequested
                val measuredMs = event.recordingStats.recordedDurationNanos / NANOS_PER_MILLI
                val recordedMs = if (measuredMs > 0L) measuredMs else lastRecordedMs
                Log.d(
                    VIDEO_NOTE_LOG_TAG,
                    "finalize cancelled=$cancelled error=${event.error} " +
                        "resume=$resumeSegmentAfterBind ms=$recordedMs",
                )
                recording = null
                recordingFile = null
                recordingStartedAtMs = 0L
                cancelRequested = false
                when {
                    cancelled -> {
                        file.delete()
                        segments.forEach { it.delete() }
                        segments = emptyList()
                        segmentDurationMs = 0L
                        resumeSegmentAfterBind = false
                        finalizing = false
                        if (screenAlive.get()) {
                            currentOnCancel()
                        }
                    }

                    event.hasError() -> {
                        file.delete()
                        segments.forEach { it.delete() }
                        segments = emptyList()
                        segmentDurationMs = 0L
                        resumeSegmentAfterBind = false
                        finalizing = false
                        if (screenAlive.get()) {
                            cameraFailure = RecorderFailure(
                                message = "Recording stopped unexpectedly " +
                                    "(camera error ${event.error}). Please try again.",
                                action = FailureAction.RetryCamera,
                            )
                        }
                    }

                    resumeSegmentAfterBind -> {
                        // Camera switch mid-recording: keep this file as a
                        // segment and continue on the new lens after the rebind.
                        segments = segments + file
                        segmentDurationMs += recordedMs
                        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                            CameraSelector.LENS_FACING_FRONT
                        } else {
                            CameraSelector.LENS_FACING_BACK
                        }
                    }

                    else -> {
                        val allFiles = segments + file
                        val totalMs = segmentDurationMs + recordedMs
                        segments = emptyList()
                        segmentDurationMs = 0L
                        startPreparingSquareNote(allFiles, totalMs)
                    }
                }
            }

            else -> Unit
        }
    }

    fun startRecording() {
        if (!permissionGranted || !isCameraBound || cameraFailure != null ||
            finalizing || recording != null
        ) {
            Log.d(
                VIDEO_NOTE_LOG_TAG,
                "startRecording skipped permission=$permissionGranted bound=$isCameraBound " +
                    "failure=${cameraFailure != null} finalizing=$finalizing " +
                    "recording=${recording != null}",
            )
            return
        }
        if (!context.hasAudioPermission()) {
            cameraFailure = RecorderFailure(
                message = "Microphone access is required for video notes.",
                action = FailureAction.AskAgain,
            )
            return
        }
        val file = try {
            createVideoNoteFile(context)
        } catch (_: IllegalStateException) {
            cameraFailure = RecorderFailure(
                message = "A video note file could not be created in the cache.",
                action = FailureAction.RetryCamera,
            )
            return
        }
        val pending = runCatching {
            videoCapture.output
                .prepareRecording(context, FileOutputOptions.Builder(file).build())
                .withAudioEnabled()
        }.getOrElse {
            file.delete()
            cameraFailure = RecorderFailure(
                message = "The camera could not start recording. Please try again.",
                action = FailureAction.RetryCamera,
            )
            return
        }
        cancelRequested = false
        recordingFile = file
        elapsedMs = segmentDurationMs
        lastRecordedMs = 0L
        val started = runCatching {
            pending.start(ContextCompat.getMainExecutor(context)) { event ->
                onVideoRecordEvent(event, file)
            }
        }
        started.onSuccess { active ->
            recording = active
            recordingStartedAtMs = SystemClock.elapsedRealtime()
        }.onFailure {
            file.delete()
            recordingFile = null
            cameraFailure = RecorderFailure(
                message = "The camera could not start recording. Please try again.",
                action = FailureAction.RetryCamera,
            )
        }
    }

    fun stopRecording(discard: Boolean) {
        if (finalizing) {
            return
        }
        val active = recording ?: return
        if (discard) {
            cancelRequested = true
        }
        finalizing = true
        runCatching { active.stop() }.onFailure {
            val file = recordingFile
            recording = null
            recordingFile = null
            recordingStartedAtMs = 0L
            finalizing = false
            file?.delete()
            if (discard) {
                cancelRequested = false
                if (screenAlive.get()) {
                    currentOnCancel()
                }
            } else {
                cameraFailure = RecorderFailure(
                    message = "The recording could not be stopped. Please try again.",
                    action = FailureAction.RetryCamera,
                )
            }
        }
    }

    fun switchCamera() {
        if (!isCameraBound || cameraFailure != null || transforming) return
        Log.d(
            VIDEO_NOTE_LOG_TAG,
            "switchCamera recording=${recording != null} finalizing=$finalizing",
        )
        if (recording != null && !finalizing) {
            // CameraX cannot move an in-flight recording to another lens, so the
            // current file is closed as a segment and the next one starts after
            // the rebind; both are concatenated when the user stops.
            resumeSegmentAfterBind = true
            finalizing = true
            runCatching { recording?.stop() }.onFailure {
                resumeSegmentAfterBind = false
                finalizing = false
                cameraFailure = RecorderFailure(
                    message = "The camera could not be switched. Please try again.",
                    action = FailureAction.RetryCamera,
                )
            }
        } else if (recording == null && !finalizing) {
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else {
                CameraSelector.LENS_FACING_BACK
            }
        }
    }

    val onClose: () -> Unit = {
        when {
            transforming -> cancelPreparation(leaveScreen = true)
            resumeSegmentAfterBind && recording == null -> {
                segments.forEach { it.delete() }
                segments = emptyList()
                segmentDurationMs = 0L
                resumeSegmentAfterBind = false
                finalizing = false
                currentOnCancel()
            }

            finalizing -> Unit
            recording != null -> stopRecording(discard = true)
            else -> currentOnCancel()
        }
    }

    LaunchedEffect(Unit) {
        if (!context.hasRecorderPermissions()) {
            permissionLauncher.launch(RecorderPermissions)
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { purgeStaleVideoNotes(context) }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = context.hasRecorderPermissions()
        if (granted != permissionGranted) {
            permissionGranted = granted
            permissionPermanentlyDenied = false
        }
    }

    DisposableEffect(lifecycleOwner, lensFacing, permissionGranted, bindAttempt) {
        if (!permissionGranted) {
            return@DisposableEffect onDispose { }
        }
        isCameraBound = false
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val executor = ContextCompat.getMainExecutor(context)
        var boundProvider: ProcessCameraProvider? = null
        var disposed = false
        providerFuture.addListener(
            {
                if (disposed) {
                    return@addListener
                }
                try {
                    val provider = providerFuture.get()
                    boundProvider = provider
                    val hasBack = runCatching {
                        provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                    }.getOrDefault(false)
                    val hasFront = runCatching {
                        provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                    }.getOrDefault(false)
                    hasMultipleCameras = hasBack && hasFront
                    val facing = when {
                        lensFacing == CameraSelector.LENS_FACING_BACK && hasBack -> lensFacing
                        lensFacing == CameraSelector.LENS_FACING_FRONT && hasFront -> lensFacing
                        hasBack -> CameraSelector.LENS_FACING_BACK
                        hasFront -> CameraSelector.LENS_FACING_FRONT
                        else -> error("No camera is available on this device.")
                    }
                    if (facing != lensFacing) {
                        // Rebind once with the only available lens.
                        lensFacing = facing
                        return@addListener
                    }
                    val selector = CameraSelector.Builder()
                        .requireLensFacing(facing)
                        .build()
                    provider.unbindAll()
                    boundCamera = provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        preview,
                        videoCapture,
                    )
                    cameraFailure = null
                    isCameraBound = true
                    Log.d(VIDEO_NOTE_LOG_TAG, "camera bound resume=$resumeSegmentAfterBind")
                    if (resumeSegmentAfterBind) {
                        resumeSegmentAfterBind = false
                        finalizing = false
                        startRecording()
                    }
                } catch (error: Exception) {
                    isCameraBound = false
                    boundCamera = null
                    if (resumeSegmentAfterBind) {
                        resumeSegmentAfterBind = false
                        finalizing = false
                        segments.forEach { it.delete() }
                        segments = emptyList()
                        segmentDurationMs = 0L
                    }
                    cameraFailure = RecorderFailure(
                        message = "The camera could not be opened. Close other camera apps " +
                            "and try again.",
                        action = FailureAction.RetryCamera,
                    )
                }
            },
            executor,
        )
        onDispose {
            disposed = true
            isCameraBound = false
            boundCamera = null
            runCatching { boundProvider?.unbindAll() }
        }
    }

    LaunchedEffect(recording, maxDurationMs) {
        if (recording == null) {
            return@LaunchedEffect
        }
        while (isActive) {
            if (finalizing) {
                break
            }
            val startedAt = recordingStartedAtMs
            if (startedAt != 0L) {
                val elapsed = segmentDurationMs + (SystemClock.elapsedRealtime() - startedAt)
                elapsedMs = elapsed
                if (elapsed >= maxDurationMs) {
                    stopRecording(discard = false)
                    break
                }
            }
            delay(100L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            screenAlive.set(false)
            val active = recording
            if (active != null) {
                runCatching { active.stop() }
            }
            recordingFile?.delete()
            transformGeneration += 1
            val transformer = activeTransformer
            activeTransformer = null
            runCatching { transformer?.cancel() }
            intermediateFiles.forEach { it.delete() }
            segments.forEach { it.delete() }
            squareOutputFile?.delete()
        }
    }

    val failure = cameraFailure ?: when {
        permissionRequested && !permissionGranted && permissionPermanentlyDenied -> RecorderFailure(
            message = "Camera and microphone access is blocked. Allow both permissions " +
                "in system settings to record video notes.",
            action = FailureAction.OpenSettings,
        )

        permissionRequested && !permissionGranted -> RecorderFailure(
            message = "Camera and microphone access is required to record video notes.",
            action = FailureAction.AskAgain,
        )

        else -> null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            RecorderTopBar(
                title = title,
                canSwitchCamera = hasMultipleCameras && isCameraBound && failure == null &&
                    !finalizing,
                onClose = onClose,
                onSwitchCamera = { switchCamera() },
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (failure == null) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val previewSize = minOf(maxWidth * 0.86f, maxHeight * 0.7f)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularCameraPreview(
                                preview = preview,
                                videoCapture = videoCapture,
                                modifier = Modifier
                                    .size(previewSize)
                                    .pointerInput(boundCamera) {
                                        detectTransformGestures { _, _, zoom, _ ->
                                            val camera = boundCamera ?: return@detectTransformGestures
                                            val state = camera.cameraInfo.zoomState.value
                                                ?: return@detectTransformGestures
                                            val target = (state.zoomRatio * zoom).coerceIn(
                                                state.minZoomRatio,
                                                state.maxZoomRatio,
                                            )
                                            runCatching {
                                                camera.cameraControl.setZoomRatio(target)
                                            }
                                        }
                                    }
                                    .clip(CircleShape),
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            RecordingIndicator(
                                isRecording = recording != null && !finalizing,
                                elapsedMillis = elapsedMs,
                                maxDurationSecs = boundedMaxDuration,
                            )
                        }
                    }
                }
                failure?.let { activeFailure ->
                    RecorderFailurePanel(
                        failure = activeFailure,
                        onPrimaryAction = {
                            when (activeFailure.action) {
                                FailureAction.AskAgain -> {
                                    permissionLauncher.launch(RecorderPermissions)
                                }

                                FailureAction.OpenSettings -> context.openAppSettings()

                                FailureAction.RetryCamera -> {
                                    cameraFailure = null
                                    bindAttempt += 1
                                }
                            }
                        },
                        onCancel = onClose,
                    )
                }
            }
            if (failure == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    RecordButton(
                        isRecording = recording != null && !finalizing,
                        enabled = permissionGranted && isCameraBound && !finalizing,
                        progress = if (maxDurationMs > 0L) {
                            elapsedMs.toFloat() / maxDurationMs.toFloat()
                        } else {
                            0f
                        },
                        onStart = { startRecording() },
                        onStop = { stopRecording(discard = false) },
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = when {
                            finalizing -> "Finishing video note…"
                            recording != null -> "Tap to stop"
                            else -> "Tap to record · hold to record"
                        },
                        color = Color.White.copy(alpha = 0.65f),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (transforming) {
            PreparingVideoNoteOverlay(
                onCancel = { cancelPreparation(leaveScreen = false) },
            )
        }
    }
}
