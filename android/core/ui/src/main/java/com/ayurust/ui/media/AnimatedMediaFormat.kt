package com.ayurust.ui.media

import java.io.File
import java.io.FileInputStream

/**
 * Container formats the shared animated-media engine understands.
 *
 * Static formats stay on the existing Coil path; only [LOTTIE_TGS],
 * [LOTTIE_JSON] and [WEBM] need a decoder lease from the scheduler.
 */
enum class AnimatedMediaFormat {
    /** WebP, JPEG, PNG, GIF and any other still image Coil can decode. */
    STATIC_IMAGE,

    /** Telegram Lottie sticker: gzip-compressed Lottie JSON (`.tgs`). */
    LOTTIE_TGS,

    /** Uncompressed Lottie JSON (`.json`). */
    LOTTIE_JSON,

    /** WebM/Matroska video, the container Telegram uses for video stickers. */
    WEBM,

    /** Header not recognised; callers must keep their static fallback. */
    UNKNOWN;

    val isAnimated: Boolean
        get() = this == LOTTIE_TGS || this == LOTTIE_JSON || this == WEBM

    val isLottie: Boolean
        get() = this == LOTTIE_TGS || this == LOTTIE_JSON
}

/** Result of reading the first bytes and metadata of a media file. */
data class AnimatedMediaProbe(
    val format: AnimatedMediaFormat,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
) {
    /** Stable identity for caches and decoder leases. */
    val cacheKey: String get() = "$format:$sizeBytes:$lastModifiedMs"
}

/**
 * Format detection without Android dependencies.
 *
 * Detection is header-first and extension-second: a Telegram `.tgs` file is a
 * gzip stream, a video sticker is EBML/WebM, and a still sticker is RIFF/WebP.
 * The extension only decides when the header is missing or empty, which keeps
 * truncated and partially downloaded files on the static fallback path.
 */
object AnimatedMediaFiles {

    /** Enough to cover gzip, EBML, RIFF/WebP, JPEG and PNG signatures. */
    const val HEADER_BYTES = 64

    /** Extensions checked next to a preview when a full animated file may exist. */
    private val ANIMATED_SIBLING_EXTENSIONS = listOf("tgs", "webm")

    /** Static preview extensions used when an animated file cannot be decoded. */
    private val STATIC_SIBLING_EXTENSIONS = listOf("webp", "jpg", "jpeg", "png")

    fun detect(fileName: String, header: ByteArray): AnimatedMediaFormat {
        if (startsWithGzip(header)) return AnimatedMediaFormat.LOTTIE_TGS
        if (startsWithEbml(header)) return AnimatedMediaFormat.WEBM
        if (startsWithJpeg(header) || startsWithPng(header) || startsWithWebp(header)) {
            return AnimatedMediaFormat.STATIC_IMAGE
        }
        val firstContent = header.firstOrNull { !it.toInt().toChar().isWhitespace() }
        if (firstContent != null && firstContent.toInt().toChar() == '{') {
            return AnimatedMediaFormat.LOTTIE_JSON
        }
        return when (fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()) {
            "tgs" -> AnimatedMediaFormat.LOTTIE_TGS
            "json" -> AnimatedMediaFormat.LOTTIE_JSON
            "webm" -> AnimatedMediaFormat.WEBM
            "webp", "jpg", "jpeg", "png", "gif", "bmp", "heic", "heif" ->
                AnimatedMediaFormat.STATIC_IMAGE
            else -> AnimatedMediaFormat.UNKNOWN
        }
    }

    fun detect(file: File): AnimatedMediaFormat = probe(file)?.format ?: AnimatedMediaFormat.UNKNOWN

    /**
     * Reads the header and metadata. `null` means the file is missing or
     * unreadable, which callers treat exactly like [AnimatedMediaFormat.UNKNOWN].
     */
    fun probe(file: File): AnimatedMediaProbe? {
        if (!file.isFile) return null
        val buffer = ByteArray(HEADER_BYTES)
        val read = try {
            FileInputStream(file).use { it.read(buffer) }
        } catch (_: Throwable) {
            return null
        }
        if (read <= 0) {
            return AnimatedMediaProbe(
                format = AnimatedMediaFormat.UNKNOWN,
                sizeBytes = file.length(),
                lastModifiedMs = file.lastModified(),
            )
        }
        val format = detect(file.name, buffer.copyOf(read))
        return AnimatedMediaProbe(format, file.length(), file.lastModified())
    }

    /**
     * Prefers a full animated file next to a static preview.
     *
     * Telegram thumbnails are cached as `<id>.jpg` / `<id>.webp`; when the
     * pipeline also kept `<id>.tgs` or `<id>.webm`, that full file is the only
     * source of an actual animation. The original path is returned when no
     * usable sibling exists, so the caller's static fallback never regresses.
     */
    fun preferAnimatedSource(path: String): String {
        val file = File(path)
        if (!file.isFile) return path
        val current = detect(file)
        if (current.isAnimated) return path
        return siblingWithExtension(file, ANIMATED_SIBLING_EXTENSIONS) ?: path
    }

    /**
     * Static preview next to an animated file, used as the failure fallback.
     * Returns the original path when it is already static or no sibling exists.
     */
    fun staticPreviewPath(path: String): String {
        val file = File(path)
        if (!file.isFile) return path
        if (!detect(file).isAnimated) return path
        return siblingWithExtension(file, STATIC_SIBLING_EXTENSIONS) ?: path
    }

    private fun siblingWithExtension(file: File, extensions: List<String>): String? {
        val parent = file.parentFile ?: return null
        val base = file.nameWithoutExtension
        for (extension in extensions) {
            val candidate = File(parent, "$base.$extension")
            if (candidate.isFile && candidate.length() > 0L) return candidate.absolutePath
        }
        return null
    }

    private fun startsWithGzip(bytes: ByteArray): Boolean =
        bytes.size >= 3 &&
            bytes[0] == 0x1F.toByte() &&
            bytes[1] == 0x8B.toByte() &&
            bytes[2] == 0x08.toByte()

    private fun startsWithEbml(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x1A.toByte() &&
            bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() &&
            bytes[3] == 0xA3.toByte()

    private fun startsWithJpeg(bytes: ByteArray): Boolean =
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()

    private fun startsWithPng(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()

    private fun startsWithWebp(bytes: ByteArray): Boolean =
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
}
