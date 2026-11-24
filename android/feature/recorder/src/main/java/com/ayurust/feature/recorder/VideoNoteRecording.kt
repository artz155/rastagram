package com.ayurust.feature.recorder

import android.content.Context
import android.media.MediaMetadataRetriever
import java.io.File
import kotlin.math.max

/** Directory under the application cache that holds outgoing video notes. */
private const val VIDEO_NOTE_DIR = "video_notes"

/** Recordings that were orphaned by a process death are removed after this age. */
private const val STALE_FILE_AGE_MS = 24L * 60L * 60L * 1000L

/** Display size and rounded duration of a finalised video note file. */
internal data class VideoNoteMetadata(
    val width: Int,
    val height: Int,
    val durationSecs: Int,
)

/** Creates a fresh output file for a video note in the app cache. */
internal fun createVideoNoteFile(context: Context): File {
    val directory = File(context.cacheDir, VIDEO_NOTE_DIR)
    if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
        error("Cannot create the video note cache directory: ${directory.absolutePath}")
    }
    return File(directory, "note_${System.currentTimeMillis()}.mp4")
}

/** Returns the square output path that belongs to a raw camera [rawFile]. */
internal fun squareVideoNoteFile(rawFile: File): File {
    val parent = rawFile.parentFile ?: rawFile.absoluteFile.parentFile
    return File(parent, "${rawFile.nameWithoutExtension}_square.mp4")
}

/** Deletes video note files left behind by earlier sessions. */
internal fun purgeStaleVideoNotes(context: Context, now: Long = System.currentTimeMillis()) {
    val files = File(context.cacheDir, VIDEO_NOTE_DIR).listFiles() ?: return
    files.forEach { file ->
        if (now - file.lastModified() > STALE_FILE_AGE_MS) {
            file.delete()
        }
    }
}

/**
 * Reads the display size and duration of a finished MP4.
 *
 * CameraX writes the rotation as an MP4 orientation hint instead of rotating pixels, so the
 * reported width and height are swapped for 90 and 270 degree hints. [fallbackDurationMs] is
 * used when the container has no usable duration (very short recordings). The duration is
 * rounded up so a video note is never reported shorter than it is.
 *
 * @return null when the file is missing or not a readable video.
 */
internal fun readVideoNoteMetadata(file: File, fallbackDurationMs: Long): VideoNoteMetadata? {
    if (!file.isFile || file.length() == 0L) {
        return null
    }
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            ?.toIntOrNull()
            ?: return null
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            ?.toIntOrNull()
            ?: return null
        if (width <= 0 || height <= 0) {
            return null
        }
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            ?.toIntOrNull()
            ?: 0
        val containerDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
        val durationMs = containerDuration ?: fallbackDurationMs
        val rotated = rotation % 180 != 0
        VideoNoteMetadata(
            width = if (rotated) height else width,
            height = if (rotated) width else height,
            durationSecs = max(1, ((durationMs + 999L) / 1000L).toInt()),
        )
    } catch (error: RuntimeException) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/** Formats elapsed milliseconds as `m:ss`. */
internal fun formatDuration(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L) / 1000L).toInt()
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}
