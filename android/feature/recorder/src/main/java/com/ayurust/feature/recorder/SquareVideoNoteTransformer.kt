package com.ayurust.feature.recorder

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File

/** Logcat tag for recorder problems that are worth investigating on a device. */
internal const val VIDEO_NOTE_LOG_TAG = "AyuVideoNote"

/** Side length, in pixels, of the square video note produced by Media3. */
internal const val SQUARE_VIDEO_NOTE_SIZE = 512

/**
 * Handle to a running square video note export.
 *
 * Keeps Media3's unstable transformer types inside this file so the screen only depends on this
 * small stable surface.
 */
@OptIn(UnstableApi::class)
internal class SquareVideoNoteTransform internal constructor(
    private val transformer: Transformer,
) {
    /**
     * Cancels the export. Neither the completion nor the failure callback is delivered after
     * this call, and any output written so far is left for the caller to delete.
     */
    fun cancel() {
        transformer.cancel()
    }
}

/**
 * Starts a Media3 export of [input] as a square H.264/AAC video note at [output].
 *
 * The video is scaled to fill a [SQUARE_VIDEO_NOTE_SIZE] square and center-cropped
 * ([Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP]); the audio track is kept because no audio
 * processors are installed. [onCompleted] and [onFailed] are delivered on the main thread.
 * Cancelling the returned transform delivers neither callback. [onFailed] receives the Media3
 * exception as a plain [Throwable] so that unstable Media3 types do not leak out of this file.
 *
 * Must be called from the main thread. The caller owns [output] and must delete it whenever the
 * export fails.
 */
@OptIn(UnstableApi::class)
internal fun startSquareVideoNoteTransform(
    context: Context,
    inputs: List<File>,
    output: File,
    onCompleted: () -> Unit,
    onFailed: (Throwable) -> Unit,
): SquareVideoNoteTransform {
    require(inputs.isNotEmpty()) { "a video note needs at least one input" }
    val effects = Effects(
        emptyList<AudioProcessor>(),
        listOf<Effect>(
            Presentation.createForWidthAndHeight(
                SQUARE_VIDEO_NOTE_SIZE,
                SQUARE_VIDEO_NOTE_SIZE,
                Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP,
            ),
        ),
    )
    val items = inputs.map { input ->
        EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input)))
            .setEffects(effects)
            .build()
    }
    // Recording across a camera switch produces one file per lens; Media3
    // concatenates them in order, then the effects produce the square output.
    val composition = Composition.Builder(EditedMediaItemSequence(items)).build()
    val transformer = Transformer.Builder(context)
        .setVideoMimeType(MimeTypes.VIDEO_H264)
        .setAudioMimeType(MimeTypes.AUDIO_AAC)
        .setLooper(Looper.getMainLooper())
        .addListener(
            object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    onCompleted()
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    onFailed(exportException)
                }
            },
        )
        .build()
    if (output.exists()) {
        output.delete()
    }
    transformer.start(composition, output.absolutePath)
    return SquareVideoNoteTransform(transformer)
}
