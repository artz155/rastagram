package com.ayurust.app.ui

/** Why a picked image cannot be used as an avatar. */
enum class AvatarPhotoError {
    INVALID_NAME,
    UNSUPPORTED_TYPE,
    EMPTY_FILE,
    TOO_LARGE,
}

/**
 * Pure validation for profile and chat photo uploads, kept out of the
 * composables so the limits are unit-testable on the JVM without Compose or a
 * native core. Rust enforces the same 10 MB cap and extension whitelist; the
 * check here avoids copying and uploading a file the core would reject anyway.
 */
object AvatarPhotoRules {
    /** Same 10 MB cap the profile and chat photo calls have in the core. */
    const val MAX_FILE_BYTES: Long = 10L * 1024L * 1024L

    /** Extensions Telegram renders as a profile picture. */
    val ALLOWED_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "png", "webp")

    private val JPEG_EXTENSIONS = setOf("jpg", "jpeg")

    /** Last path segment of a picker name; full paths are stripped. */
    fun displayName(raw: String?): String = raw
        ?.trim()
        .orEmpty()
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .trim()

    /** Lowercase extension without the dot, or an empty string. */
    fun extensionOf(fileName: String?): String =
        displayName(fileName).substringAfterLast('.', "").lowercase()

    /**
     * Extension for the cache copy used by the upload. `null` rejects the file.
     * A name without an extension falls back to the mime type the picker
     * reported, because some providers expose only a content type.
     */
    fun uploadExtension(fileName: String?, mimeType: String?): String? {
        val name = displayName(fileName)
        if (name.isEmpty()) return null
        val extension = extensionOf(name)
        if (extension.isNotEmpty()) {
            return when (extension) {
                in JPEG_EXTENSIONS -> "jpg"
                "png" -> "png"
                "webp" -> "webp"
                else -> null
            }
        }
        return when (mimeType?.substringBefore(';')?.trim()?.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> null
        }
    }

    /**
     * `null` when the image can be uploaded. An unknown size (`null`) is
     * allowed: the provider may not expose it and the core measures the copy.
     */
    fun error(fileName: String?, mimeType: String?, sizeBytes: Long?): AvatarPhotoError? {
        if (displayName(fileName).isEmpty()) return AvatarPhotoError.INVALID_NAME
        if (uploadExtension(fileName, mimeType) == null) return AvatarPhotoError.UNSUPPORTED_TYPE
        if (sizeBytes != null && sizeBytes <= 0L) return AvatarPhotoError.EMPTY_FILE
        if (sizeBytes != null && sizeBytes > MAX_FILE_BYTES) return AvatarPhotoError.TOO_LARGE
        return null
    }

    fun isAccepted(fileName: String?, mimeType: String?, sizeBytes: Long?): Boolean =
        error(fileName, mimeType, sizeBytes) == null
}
