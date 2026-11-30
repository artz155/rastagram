package com.ayurust.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.ayurust.app.ui.DownloadsScreen
import com.ayurust.data.model.MediaKind
import com.ayurust.feature.chats.DownloadRegistry
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme

/**
 * Debug-only Downloads screen with four synthetic entries: running, finished,
 * failed and cancelled.
 */
class DownloadsHarnessActivity : ComponentActivity() {

    @Volatile
    var openedChatId: Long? = null
        private set

    @Volatile
    var openedMessageId: Long? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DownloadRegistry.reset()
        DownloadRegistry.started(11L, 101L, "running file", MediaKind.DOCUMENT, now = 1L)
        DownloadRegistry.started(22L, 202L, "finished file", MediaKind.VIDEO, now = 2L)
        DownloadRegistry.finished(22L, 202L, "/cache/202.mp4", 2_048L, now = 3L)
        DownloadRegistry.started(33L, 303L, "failed file", MediaKind.DOCUMENT, now = 4L)
        DownloadRegistry.failed(33L, 303L, "network unreachable", now = 5L)
        DownloadRegistry.started(44L, 404L, "cancelled file", MediaKind.DOCUMENT, now = 6L)
        DownloadRegistry.cancelled(44L, 404L, now = 7L)
        setContent {
            AyuTheme(darkTheme = false) {
                ProvideUiStrings(language = "en") {
                    DownloadsScreen(
                        onBack = {},
                        onOpenChat = { chatId, messageId ->
                            openedChatId = chatId
                            openedMessageId = messageId
                        },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        DownloadRegistry.reset()
        super.onDestroy()
    }
}
