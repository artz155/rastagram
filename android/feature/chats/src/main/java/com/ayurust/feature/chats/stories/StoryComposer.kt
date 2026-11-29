package com.ayurust.feature.chats.stories

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ayurust.ui.strings.LocalUiStrings
import com.ayurust.ui.strings.UiStrings

/** A picked photo or video, read before anything is copied or uploaded. */
data class StoryCandidate(
    val uri: Uri,
    val name: String,
    val mimeType: String?,
    val sizeBytes: Long?,
    val kind: StoryKind,
) {
    val fileError: StoryFileError?
        get() = StoryComposerRules.fileError(name, mimeType, sizeBytes)
}

/**
 * Reads the display name, mime type and size of a picked media item. Returns
 * `null` when the provider exposes neither a supported mime type nor extension.
 */
fun readStoryCandidate(resolver: ContentResolver, uri: Uri): StoryCandidate? {
    var displayName: String? = null
    var sizeBytes: Long? = null
    resolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        null,
        null,
        null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                displayName = cursor.getString(nameIndex)
            }
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                sizeBytes = cursor.getLong(sizeIndex)
            }
        }
    }
    val mimeType = resolver.getType(uri)
    val name = StoryComposerRules.displayName(displayName ?: uri.lastPathSegment)
    val kind = StoryComposerRules.kindFor(mimeType, name) ?: return null
    return StoryCandidate(
        uri = uri,
        name = name,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        kind = kind,
    )
}

/**
 * Caption and privacy dialog shown before a story is uploaded. The caption is
 * kept while an upload fails so the user can retry without retyping it.
 */
@Composable
fun StoryComposerDialog(
    candidate: StoryCandidate,
    uploading: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onPublish: (caption: String, privacy: StoryPrivacy) -> Unit,
    onClearError: () -> Unit,
) {
    val strings = LocalUiStrings.current
    var caption by remember(candidate.uri) { mutableStateOf("") }
    var privacy by remember(candidate.uri) { mutableStateOf(StoryPrivacy.EVERYONE) }
    val captionError = StoryComposerRules.captionError(caption)
    val fileError = candidate.fileError
    val canPublish = !uploading && fileError == null && captionError == null

    LaunchedEffect(candidate.uri) { onClearError() }

    AlertDialog(
        onDismissRequest = { if (!uploading) onDismiss() },
        title = { Text(strings.addStory) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = candidate.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (candidate.kind == StoryKind.PHOTO) {
                        strings.photoStory
                    } else {
                        strings.videoStory
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                fileError?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = storyFileErrorText(it, strings),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = caption,
                    onValueChange = { caption = it },
                    label = { Text(strings.storyCaption) },
                    enabled = !uploading,
                    isError = captionError != null,
                    maxLines = 3,
                    supportingText = {
                        Text(
                            captionError?.let {
                                String.format(
                                    strings.storyCaptionTooLong,
                                    StoryComposerRules.MAX_CAPTION_CODE_POINTS,
                                )
                            } ?: "${StoryComposerRules.captionLength(caption)}/" +
                                StoryComposerRules.MAX_CAPTION_CODE_POINTS,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = strings.storyPrivacy,
                    style = MaterialTheme.typography.titleSmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StoryPrivacy.entries.forEach { option ->
                        FilterChip(
                            selected = privacy == option,
                            onClick = { privacy = option },
                            enabled = !uploading,
                            label = {
                                Text(
                                    if (option == StoryPrivacy.EVERYONE) {
                                        strings.storyPrivacyEveryone
                                    } else {
                                        strings.storyPrivacyContacts
                                    },
                                )
                            },
                        )
                    }
                }
                if (uploading) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = strings.storyPublishing,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canPublish,
                onClick = { onPublish(caption, privacy) },
            ) { Text(strings.storyPublish) }
        },
        dismissButton = {
            TextButton(
                enabled = !uploading,
                onClick = onDismiss,
            ) { Text(strings.cancel) }
        },
    )
}

private fun storyFileErrorText(error: StoryFileError, strings: UiStrings): String = when (error) {
    StoryFileError.UNSUPPORTED_TYPE -> strings.storyUnsupportedFile
    StoryFileError.EMPTY_FILE -> strings.storyFileEmpty
    StoryFileError.TOO_LARGE -> strings.storyFileTooLarge
}
