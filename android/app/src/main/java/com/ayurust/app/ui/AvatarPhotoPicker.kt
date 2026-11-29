package com.ayurust.app.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.ayurust.app.AppContainer
import com.ayurust.ui.strings.LocalUiStrings
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A picked image, read before anything is copied or uploaded. */
data class AvatarCandidate(
    val uri: Uri,
    val name: String,
    val mimeType: String?,
    val sizeBytes: Long?,
    val extension: String,
) {
    val error: AvatarPhotoError?
        get() = AvatarPhotoRules.error(name, mimeType, sizeBytes)
}

/**
 * Reads the display name, mime type and size of a picked image. Returns `null`
 * when the provider exposes neither a supported mime type nor a supported
 * extension.
 */
fun readAvatarCandidate(resolver: ContentResolver, uri: Uri): AvatarCandidate? {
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
    val name = AvatarPhotoRules.displayName(displayName ?: uri.lastPathSegment)
    val extension = AvatarPhotoRules.uploadExtension(name, mimeType) ?: return null
    return AvatarCandidate(
        uri = uri,
        name = name,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        extension = extension,
    )
}

/** Picker state handed to the profile and chat-info screens. */
class AvatarPhotoPicker internal constructor(
    val busy: Boolean,
    val error: String?,
    private val openPicker: () -> Unit,
) {
    /** Opens the system image picker unless an upload is already running. */
    fun open() {
        if (!busy) openPicker()
    }
}

/**
 * Wires the photo picker to the upload call. [chatId] is `null` for the
 * account's own photo and the chat id for a group or channel. [onUploaded] runs
 * on the main thread after Telegram accepted the image, so the caller can
 * refresh the cached avatar and report success.
 */
@Composable
fun rememberAvatarPhotoPicker(
    container: AppContainer,
    chatId: Long?,
    onUploaded: () -> Unit,
): AvatarPhotoPicker {
    val strings = LocalUiStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun errorText(reason: AvatarPhotoError): String = when (reason) {
        AvatarPhotoError.INVALID_NAME -> strings.avatarInvalidName
        AvatarPhotoError.UNSUPPORTED_TYPE -> strings.avatarUnsupportedFile
        AvatarPhotoError.EMPTY_FILE -> strings.avatarFileEmpty
        AvatarPhotoError.TOO_LARGE -> strings.avatarFileTooLarge
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            error = null
            var failure: String? = null
            withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                val directory = File(context.cacheDir, "avatar_out")
                var target: File? = null
                try {
                    val candidate = readAvatarCandidate(resolver, uri)
                    if (candidate == null) {
                        failure = strings.avatarUnsupportedFile
                        return@withContext
                    }
                    candidate.error?.let { reason ->
                        failure = errorText(reason)
                        return@withContext
                    }
                    target = File(
                        directory,
                        "avatar_${System.currentTimeMillis()}.${candidate.extension}",
                    )
                    directory.mkdirs()
                    resolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    } ?: run {
                        failure = strings.avatarUploadFailed
                        return@withContext
                    }
                    if (target.length() <= 0L) {
                        failure = strings.avatarFileEmpty
                        return@withContext
                    }
                    AvatarPhotoRules.error(target.name, candidate.mimeType, target.length())
                        ?.let { reason ->
                            failure = errorText(reason)
                            return@withContext
                        }
                    val uploaded = if (chatId == null) {
                        container.telegramRepository.setOwnPhoto(target.absolutePath)
                    } else {
                        container.telegramRepository.setChatPhoto(chatId, target.absolutePath)
                    }
                    uploaded.exceptionOrNull()?.let { throwable ->
                        failure = throwable.message ?: strings.avatarUploadFailed
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (throwable: Throwable) {
                    failure = throwable.message ?: strings.avatarUploadFailed
                } finally {
                    target?.delete()
                }
            }
            busy = false
            val problem = failure
            if (problem == null) {
                onUploaded()
            } else {
                error = problem
            }
        }
    }

    return AvatarPhotoPicker(
        busy = busy,
        error = error,
        openPicker = {
            error = null
            launcher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
    )
}
