package com.ayurust.app.debug

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color as ComposeColor
import com.ayurust.data.model.EntityKind
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.data.model.TextEntity
import com.ayurust.feature.chats.ChatScreen
import com.ayurust.feature.chats.ChatUiState
import com.ayurust.ui.components.WallpaperStyle
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme
import java.io.File
import java.io.FileOutputStream

/**
 * Debug-only conversation with one custom-emoji message whose image is a solid
 * magenta square, so an instrumented test can prove the inline image is drawn.
 */
class CustomEmojiHarnessActivity : ComponentActivity() {

    private val emojiPath by lazy {
        File(cacheDir, "custom-emoji-harness.png").also { file ->
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(255, 0, 255))
            FileOutputStream(file).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            bitmap.recycle()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val message = Message(
            id = 7L,
            chatId = 1L,
            senderId = 2L,
            sentAt = 1L,
            text = "Hi \uD83D\uDE00!",
            outgoing = false,
            status = MessageStatus.SENT,
            replyTo = null,
            media = null,
            entities = listOf(
                TextEntity(
                    kind = EntityKind.CUSTOM_EMOJI,
                    offset = 3,
                    length = 2,
                    documentId = RESULT_ID,
                ),
            ),
        )
        val state = ChatUiState(
            messages = listOf(message),
            loading = false,
            reachedStart = true,
            customEmojiPaths = mapOf(RESULT_ID to emojiPath.absolutePath),
        )
        setContent {
            AyuTheme(darkTheme = false) {
                MaterialTheme(
                    colorScheme = lightColorScheme(
                        primary = ComposeColor(0xFF1565C0),
                        onPrimary = ComposeColor(0xFFFFFFFF),
                        primaryContainer = ComposeColor(0xFFFFFFFF),
                        onPrimaryContainer = ComposeColor(0xFF000000),
                        secondaryContainer = ComposeColor(0xFFFFFFFF),
                        onSecondaryContainer = ComposeColor(0xFF000000),
                        surface = ComposeColor(0xFF000000),
                        surfaceDim = ComposeColor(0xFF000000),
                        onSurface = ComposeColor(0xFFFFFFFF),
                        surfaceVariant = ComposeColor(0xFF202020),
                        onSurfaceVariant = ComposeColor(0xFFE0E0E0),
                        outlineVariant = ComposeColor(0xFF404040),
                    ),
                ) {
                    ProvideUiStrings(language = "en") {
                        ChatScreen(
                            title = "Custom emoji harness",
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
                            wallpaper = WallpaperStyle.PLAIN,
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        File(cacheDir, "custom-emoji-harness.png").delete()
        super.onDestroy()
    }

    companion object {
        const val RESULT_ID = 4242L
    }
}
