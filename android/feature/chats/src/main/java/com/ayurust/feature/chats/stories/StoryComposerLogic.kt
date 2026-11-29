package com.ayurust.feature.chats.stories

/** Media a story carries. [wire] matches the Rust/FFI value. */
enum class StoryKind(val wire: String) {
    PHOTO("photo"),
    VIDEO("video"),
}

/** Who may see a story. [wire] matches the Rust/FFI value. */
enum class StoryPrivacy(val wire: String) {
    EVERYONE("everyone"),
    CONTACTS("contacts"),
}

/** Why the picked file cannot be published. */
enum class StoryFileError {
    UNSUPPORTED_TYPE,
    EMPTY_FILE,
    TOO_LARGE,
}

/** Why the caption cannot be published. */
enum class StoryCaptionError {
    TOO_LONG,
}

/**
 * Pure validation and mapping rules for the story composer. Rust enforces the
 * same limits; checking here first avoids copying and uploading a file the core
 * would reject anyway.
 */
object StoryComposerRules {
    /** Same 20 MB limit `stories.sendStory` media has on the server. */
    const val MAX_FILE_BYTES: Long = 20L * 1024L * 1024L

    /** Story captions are limited to 200 Unicode code points. */
    const val MAX_CAPTION_CODE_POINTS: Int = 200

    private val PHOTO_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")
    private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "m4v", "webm", "mkv")

    /**
     * Resolves the story kind from the picked file. The mime type wins because
     * pickers report it reliably for content URIs; the extension is the fallback
     * for providers that only expose a name.
     */
    fun kindFor(mimeType: String?, fileName: String?): StoryKind? {
        val mime = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            .orEmpty()
        if (mime.startsWith("image/")) return StoryKind.PHOTO
        if (mime.startsWith("video/")) return StoryKind.VIDEO

        val extension = fileName
            ?.substringAfterLast('.', "")
            ?.trim()
            ?.lowercase()
            .orEmpty()
        return when (extension) {
            in PHOTO_EXTENSIONS -> StoryKind.PHOTO
            in VIDEO_EXTENSIONS -> StoryKind.VIDEO
            else -> null
        }
    }

    /** Wire value the FFI expects for [privacy]. */
    fun privacyWire(privacy: StoryPrivacy): String = privacy.wire

    /**
     * Extension for the cache copy. Keeping it close to the real container lets
     * Rust pick the right mime type for the uploaded video document.
     */
    fun fileExtension(mimeType: String?, kind: StoryKind): String {
        val mime = mimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            .orEmpty()
        if (kind == StoryKind.VIDEO) {
            return when (mime) {
                "video/quicktime" -> "mov"
                "video/webm" -> "webm"
                "video/x-matroska" -> "mkv"
                else -> "mp4"
            }
        }
        return when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic", "image/heif" -> "heic"
            else -> "jpg"
        }
    }

    /** Caption length in code points, matching Rust's `chars().count()`. */
    fun captionLength(caption: String): Int = caption.codePointCount(0, caption.length)

    /** `null` when the caption fits after trimming, like the Rust validator. */
    fun captionError(caption: String): StoryCaptionError? {
        val trimmed = caption.trim()
        return if (captionLength(trimmed) > MAX_CAPTION_CODE_POINTS) {
            StoryCaptionError.TOO_LONG
        } else {
            null
        }
    }

    /**
     * `null` when the file can be published. An unknown size (`null`) is
     * allowed: the provider may not expose it and Rust measures the copied file.
     */
    fun fileError(fileName: String?, mimeType: String?, sizeBytes: Long?): StoryFileError? {
        if (kindFor(mimeType, fileName) == null) return StoryFileError.UNSUPPORTED_TYPE
        if (sizeBytes == null) return null
        if (sizeBytes <= 0L) return StoryFileError.EMPTY_FILE
        if (sizeBytes > MAX_FILE_BYTES) return StoryFileError.TOO_LARGE
        return null
    }

    /** Enables the publish button only when both the file and caption are valid. */
    fun canPublish(
        fileName: String?,
        mimeType: String?,
        sizeBytes: Long?,
        caption: String,
    ): Boolean =
        fileError(fileName, mimeType, sizeBytes) == null && captionError(caption) == null

    /** Last path segment of a file name; the picker may return a full path. */
    fun displayName(name: String?): String {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isEmpty()) return "story"
        return trimmed
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .ifBlank { "story" }
    }
}
