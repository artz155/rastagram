package com.ayurust.app.debug

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.Folder
import com.ayurust.data.model.StartupPhase
import com.ayurust.data.repository.ChatListState
import com.ayurust.feature.chats.ChatListScreen
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme
import java.io.File

/**
 * Debug-only long chat list (150 dialogs) used for frame-time measurements.
 *
 * Run with:
 * `adb shell am start -n com.ayurust.app.debug/com.ayurust.app.debug.ChatScrollHarnessActivity`
 * and then `dumpsys gfxinfo` around a series of swipes.
 */
class ChatScrollHarnessActivity : ComponentActivity() {

    private val avatarPath by lazy {
        File(cacheDir, "scroll-avatar.png").also { file ->
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(46, 158, 99))
            file.outputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            bitmap.recycle()
        }.absolutePath
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val count = intent.getIntExtra(EXTRA_CHAT_COUNT, CHAT_COUNT).coerceIn(0, 10_000)
        val chats = List(count) { index ->
            Chat(
                id = 1000L + index,
                kind = when (index % 3) {
                    0 -> ChatKind.PRIVATE
                    1 -> ChatKind.GROUP
                    else -> ChatKind.CHANNEL
                },
                title = "Dialog ${index + 1} with a fairly long preview title",
                lastMessagePreview = "The last message preview for dialog ${index + 1}, " +
                    "long enough to be ellipsized by the row",
                lastMessageTs = 1_700_000_000L - index * 60L,
                unreadCount = if (index % 5 == 0) index % 17 else 0,
                pinned = index % 41 == 0,
                muted = index % 7 == 0,
                archived = false,
                avatarColor = 0xFF336699.toInt(),
                folderIds = if (index % 2 == 0) listOf(1L) else emptyList(),
            )
        }
        val avatars = chats
            .filterIndexed { index, _ -> index % 3 == 0 }
            .associate { it.id to avatarPath }
        setContent {
            AyuTheme(darkTheme = false) {
                ProvideUiStrings(language = "en") {
                    ChatListScreen(
                        state = ChatListState(
                            chats = chats,
                            loading = false,
                            endReached = true,
                            drafts = mapOf(1000L to "Draft message"),
                        ),
                        bridgeStatus = BridgeStatus.Idle,
                        startupPhase = StartupPhase.UiVisible,
                        onChatClick = {},
                        onOpenSettings = {},
                        onSearchMessages = {},
                        onToggleArchived = {},
                        onLoadMore = {},
                        folders = listOf(
                            Folder(id = 1L, title = "Work", emoticon = null, unreadCount = 12),
                            Folder(id = 2L, title = "News", emoticon = null, unreadCount = 3),
                        ),
                        avatars = avatars,
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        File(cacheDir, "scroll-avatar.png").delete()
        super.onDestroy()
    }

    private companion object {
        const val CHAT_COUNT = 150
        const val EXTRA_CHAT_COUNT = "chat_count"
    }
}
