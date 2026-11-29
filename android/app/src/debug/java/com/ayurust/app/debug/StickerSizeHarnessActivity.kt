package com.ayurust.app.debug

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.feature.chats.ChatScreen
import com.ayurust.feature.chats.ChatUiState
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme
import java.io.File
import java.io.FileOutputStream

/** Debug-only synthetic chat with standalone and captioned stickers. */
class StickerSizeHarnessActivity : ComponentActivity() {

    private var reducedStickers by mutableStateOf(false)

    private val stickerPath by lazy {
        File(cacheDir, "sticker-size-harness.png").also { file ->
            val bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.GREEN)
            FileOutputStream(file).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            bitmap.recycle()
        }
    }

    fun setReducedStickersEnabled(enabled: Boolean) {
        runOnUiThread { reducedStickers = enabled }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sticker = MediaRef(
            id = "sticker",
            kind = MediaKind.STICKER,
            sizeBytes = 1L,
            mimeType = "image/png",
        )
        val standalone = Message(
            id = 1L,
            chatId = 1L,
            senderId = 2L,
            sentAt = 1L,
            text = "",
            outgoing = false,
            status = MessageStatus.SENT,
            replyTo = null,
            media = sticker,
        )
        val captioned = standalone.copy(id = 2L, sentAt = 2L, text = "Sticker caption")
        val state = ChatUiState(
            messages = listOf(standalone, captioned),
            loading = false,
            reachedStart = true,
            thumbnails = mapOf(
                1L to stickerPath.absolutePath,
                2L to stickerPath.absolutePath,
            ),
        )
        setContent {
            AyuTheme {
                ProvideUiStrings(language = "en") {
                    ChatScreen(
                        title = "Sticker size harness",
                        state = state,
                        onBack = {},
                        onLoadOlder = {},
                        onRetry = {},
                        onSend = {},
                        onDraftChange = {},
                        onReply = {},
                        onDelete = {},
                        onDownload = {},
                        onDownloadHandled = {},
                        onCancelReply = {},
                        onRefresh = {},
                        reducedStickers = reducedStickers,
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        File(cacheDir, "sticker-size-harness.png").delete()
        super.onDestroy()
    }
}
