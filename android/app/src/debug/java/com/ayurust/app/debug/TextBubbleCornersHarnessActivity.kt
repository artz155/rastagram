package com.ayurust.app.debug

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color as ComposeColor
import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.feature.chats.ChatScreen
import com.ayurust.feature.chats.ChatUiState
import com.ayurust.ui.components.WallpaperStyle
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme
import java.io.File
import java.io.FileOutputStream

/** Debug-only synthetic chat with one plain text and one captioned media bubble. */
class TextBubbleCornersHarnessActivity : ComponentActivity() {

    private var lessRounded by mutableStateOf(false)

    private val photoPath by lazy {
        File(cacheDir, "text-bubble-corners-harness.png").also { file ->
            val bitmap = Bitmap.createBitmap(260, 180, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(46, 158, 99))
            FileOutputStream(file).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            bitmap.recycle()
        }
    }

    fun setLessRoundedTextBubblesEnabled(enabled: Boolean) {
        runOnUiThread { lessRounded = enabled }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val photo = MediaRef(
            id = "photo",
            kind = MediaKind.PHOTO,
            sizeBytes = 1L,
            mimeType = "image/png",
            width = 260,
            height = 180,
        )
        val text = Message(
            id = 1L,
            chatId = 1L,
            senderId = 2L,
            sentAt = 1L,
            text = "Text corner probe",
            outgoing = true,
            status = MessageStatus.SENT,
            replyTo = null,
            media = null,
        )
        val media = Message(
            id = 2L,
            chatId = 1L,
            senderId = 2L,
            sentAt = 2L,
            text = "Media corner probe",
            outgoing = true,
            status = MessageStatus.SENT,
            replyTo = null,
            media = photo,
        )
        val state = ChatUiState(
            messages = listOf(text, media),
            loading = false,
            reachedStart = true,
            thumbnails = mapOf(2L to photoPath.absolutePath),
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
                            title = "Text bubble corners harness",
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
                            lessRoundedTextBubbles = lessRounded,
                            wallpaper = WallpaperStyle.PLAIN,
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        File(cacheDir, "text-bubble-corners-harness.png").delete()
        super.onDestroy()
    }
}
