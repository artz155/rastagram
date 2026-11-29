package com.ayurust.app.debug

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
import com.ayurust.data.model.Reaction
import com.ayurust.feature.chats.ChatScreen
import com.ayurust.feature.chats.ChatUiState
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme

/**
 * Debug-only synthetic conversation used to check reaction-strip visibility on
 * both an ordinary bubble and an album without network or account state.
 */
class ChatReactionsHarnessActivity : ComponentActivity() {

    private var showReactions by mutableStateOf(true)
    private var swipeToReply by mutableStateOf(true)
    private var doubleTapToReply by mutableStateOf(false)

    @Volatile
    var lastReplyId: Long? = null
        private set

    fun setShowMessageReactions(enabled: Boolean) {
        runOnUiThread { showReactions = enabled }
    }

    fun setSwipeToReplyEnabled(enabled: Boolean) {
        runOnUiThread { swipeToReply = enabled }
    }

    fun setDoubleTapToReplyEnabled(enabled: Boolean) {
        runOnUiThread { doubleTapToReply = enabled }
    }

    fun resetReply() {
        lastReplyId = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val normal = Message(
            id = 1L,
            chatId = 1L,
            senderId = 2L,
            sentAt = 1L,
            text = "Normal bubble",
            outgoing = false,
            status = MessageStatus.SENT,
            replyTo = null,
            media = null,
            reactions = listOf(Reaction("👍", 1, false)),
        )
        val albumFirst = Message(
            id = 2L,
            chatId = 1L,
            senderId = 2L,
            sentAt = 2L,
            text = "",
            outgoing = false,
            status = MessageStatus.SENT,
            replyTo = null,
            media = MediaRef(
                id = "album-1",
                kind = MediaKind.PHOTO,
                sizeBytes = 1L,
                mimeType = "image/jpeg",
            ),
            groupedId = 99L,
        )
        val albumSecond = albumFirst.copy(
            id = 3L,
            sentAt = 3L,
            media = albumFirst.media?.copy(id = "album-2"),
            reactions = listOf(Reaction("❤️", 1, false)),
        )
        val state = ChatUiState(
            messages = listOf(normal, albumFirst, albumSecond),
            loading = false,
            reachedStart = true,
        )
        setContent {
            AyuTheme {
                ProvideUiStrings(language = "en") {
                    ChatScreen(
                        title = "Reactions harness",
                        state = state,
                        onBack = {},
                        onLoadOlder = {},
                        onRetry = {},
                        onSend = {},
                        onDraftChange = {},
                        onReply = { lastReplyId = it.id },
                        onDelete = {},
                        onDownload = {},
                        onDownloadHandled = {},
                        onCancelReply = {},
                        onRefresh = {},
                        showMessageReactions = showReactions,
                        swipeToReplyEnabled = swipeToReply,
                        doubleTapToReplyEnabled = doubleTapToReply,
                    )
                }
            }
        }
    }
}
