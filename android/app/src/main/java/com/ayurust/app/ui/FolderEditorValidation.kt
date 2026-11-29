package com.ayurust.app.ui

/**
 * Pure rules for the folder editor. Kept out of the composable so the limits
 * are unit-testable on the JVM without Compose or a native core.
 */
object FolderRules {
    /** Longest folder name Telegram accepts, in code points. */
    const val MAX_TITLE_LENGTH = 32

    /** Longest emoji Telegram accepts, in code points. */
    const val MAX_EMOTICON_LENGTH = 8

    /** Telegram caps both the include and the exclude list at 100 peers. */
    const val MAX_PEERS = 100

    /** Folder 0 is "All chats" and folder 1 is the archive. */
    const val FIRST_FOLDER_ID = 2L
    const val LAST_FOLDER_ID = 255L

    fun validate(
        id: Long,
        title: String,
        emoticon: String?,
        includeIds: List<Long>,
        excludeIds: List<Long>,
    ): FolderDraftResult {
        val trimmedTitle = title.trim()
        val titleLength = codePointLength(trimmedTitle)
        if (titleLength !in 1..MAX_TITLE_LENGTH) {
            return FolderDraftResult.Invalid(FolderValidationError.TITLE_LENGTH)
        }
        val trimmedEmoticon = emoticon?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedEmoticon != null && codePointLength(trimmedEmoticon) > MAX_EMOTICON_LENGTH) {
            return FolderDraftResult.Invalid(FolderValidationError.EMOTICON_LENGTH)
        }
        val include = includeIds.distinct()
        val exclude = excludeIds.distinct()
        if (include.size > MAX_PEERS) {
            return FolderDraftResult.Invalid(FolderValidationError.TOO_MANY_INCLUDES)
        }
        if (exclude.size > MAX_PEERS) {
            return FolderDraftResult.Invalid(FolderValidationError.TOO_MANY_EXCLUDES)
        }
        if (id != 0L && id !in FIRST_FOLDER_ID..LAST_FOLDER_ID) {
            return FolderDraftResult.Invalid(FolderValidationError.RESERVED_ID)
        }
        return FolderDraftResult.Valid(
            FolderDraft(
                id = id,
                title = trimmedTitle,
                emoticon = trimmedEmoticon,
                includeIds = include,
                excludeIds = exclude,
            ),
        )
    }

    /** Whether an existing folder may be deleted or updated. */
    fun isEditable(id: Long): Boolean = id in FIRST_FOLDER_ID..LAST_FOLDER_ID

    private fun codePointLength(value: String): Int = value.codePointCount(0, value.length)
}

/** Normalised folder payload ready for `telegramSaveFolder`. */
data class FolderDraft(
    val id: Long,
    val title: String,
    val emoticon: String?,
    val includeIds: List<Long>,
    val excludeIds: List<Long>,
)

sealed interface FolderDraftResult {
    data class Valid(val draft: FolderDraft) : FolderDraftResult
    data class Invalid(val error: FolderValidationError) : FolderDraftResult
}

enum class FolderValidationError {
    TITLE_LENGTH,
    EMOTICON_LENGTH,
    TOO_MANY_INCLUDES,
    TOO_MANY_EXCLUDES,
    RESERVED_ID,
}
