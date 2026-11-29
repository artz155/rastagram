package com.ayurust.app.debug

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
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
 * Debug-only synthetic chat list used to verify the appearance opt-outs
 * independently of preferences and to exercise centred-title bounds.
 */
class ChatListAppearanceHarnessActivity : ComponentActivity() {

    @Volatile
    var lastAction: String? = null
        private set

    @Volatile
    var lastChatClickId: Long? = null
        private set

    @Volatile
    var lastMuteSeconds: Long? = null
        private set

    @Volatile
    var lastDeletedChatId: Long? = null
        private set

    @Volatile
    var lastToggledPinId: Long? = null
        private set

    @Volatile
    var lastMarkedReadId: Long? = null
        private set

    private val storiesVisible = mutableStateOf(true)
    private val countersVisible = mutableStateOf(true)
    private val folderIconsVisible = mutableStateOf(true)
    private val underlineFolders = mutableStateOf(false)
    private val selectedFolderId = mutableStateOf<Long?>(null)
    private val centeredTitle = mutableStateOf(false)
    private val roundedAvatars = mutableStateOf(false)
    private val compactRows = mutableStateOf(false)
    private val chatPreviewsVisible = mutableStateOf(true)
    private val draftPreviewVisible = mutableStateOf(false)
    private val swipeActions = mutableStateOf(true)
    private val largeText = mutableStateOf(false)
    private val avatarPreview = mutableStateOf(false)
    private val searchInTopBar = mutableStateOf(true)

    private val imageAvatarPath: String by lazy {
        val file = File(cacheDir, "avatar-shape-harness.png")
        if (!file.exists() || file.length() == 0L) {
            val bitmap = Bitmap.createBitmap(54, 54, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(46, 158, 99))
            file.outputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            bitmap.recycle()
        }
        file.absolutePath
    }

    fun setStoriesVisible(visible: Boolean) {
        runOnUiThread { storiesVisible.value = visible }
    }

    fun setFolderCountersVisible(visible: Boolean) {
        runOnUiThread { countersVisible.value = visible }
    }

    fun setFolderIconsVisible(visible: Boolean) {
        runOnUiThread { folderIconsVisible.value = visible }
    }

    val currentFolderId: Long?
        get() = selectedFolderId.value

    fun setUnderlineFolders(enabled: Boolean) {
        runOnUiThread { underlineFolders.value = enabled }
    }

    fun setCenterTitle(enabled: Boolean) {
        runOnUiThread { centeredTitle.value = enabled }
    }

    fun setRoundedAvatars(enabled: Boolean) {
        runOnUiThread { roundedAvatars.value = enabled }
    }

    fun setCompactRows(enabled: Boolean) {
        runOnUiThread { compactRows.value = enabled }
    }

    fun setChatPreviewsVisible(enabled: Boolean) {
        runOnUiThread { chatPreviewsVisible.value = enabled }
    }

    fun setDraftPreviewVisible(enabled: Boolean) {
        runOnUiThread { draftPreviewVisible.value = enabled }
    }

    fun setSwipeActionsEnabled(enabled: Boolean) {
        runOnUiThread { swipeActions.value = enabled }
    }

    fun setLargeTextEnabled(enabled: Boolean) {
        runOnUiThread { largeText.value = enabled }
    }

    fun setAvatarPreview(enabled: Boolean) {
        runOnUiThread { avatarPreview.value = enabled }
    }

    fun setSearchInTopBar(enabled: Boolean) {
        runOnUiThread { searchInTopBar.value = enabled }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val showStories by storiesVisible
            val showCounters by countersVisible
            val showFolderIcons by folderIconsVisible
            val underline by underlineFolders
            val folderId by selectedFolderId
            val centerTitle by centeredTitle
            val showRoundedAvatars by roundedAvatars
            val compact by compactRows
            val previews by chatPreviewsVisible
            val showDrafts by draftPreviewVisible
            val swipes by swipeActions
            val large by largeText
            val previewRows by avatarPreview
            val topBarSearch by searchInTopBar
            val chats = if (previewRows) {
                listOf(
                    Chat(
                        id = 101L,
                        kind = ChatKind.PRIVATE,
                        title = "Pinned avatar",
                        lastMessagePreview = "solid image",
                        lastMessageTs = 1L,
                        unreadCount = 0,
                        pinned = true,
                        muted = false,
                        archived = false,
                        avatarColor = 0xFF2E9E63.toInt(),
                    ),
                    Chat(
                        id = 102L,
                        kind = ChatKind.PRIVATE,
                        title = "Rest avatar",
                        lastMessagePreview = "initials",
                        lastMessageTs = 2L,
                        unreadCount = 4,
                        pinned = false,
                        muted = false,
                        archived = false,
                        avatarColor = 0xFFD9564F.toInt(),
                    ),
                )
            } else {
                emptyList()
            }
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = if (large) 2f else baseDensity.fontScale,
                ),
            ) {
                AyuTheme {
                    ProvideUiStrings(language = "en") {
                        ChatListScreen(
                        state = ChatListState(
                            chats = chats,
                            drafts = if (showDrafts) {
                                mapOf(101L to "Unsent reply")
                            } else {
                                emptyMap()
                            },
                            loading = false,
                        ),
                        bridgeStatus = BridgeStatus.Idle,
                        startupPhase = StartupPhase.UiVisible,
                        onChatClick = { chat -> lastChatClickId = chat.id },
                        onTogglePin = { chat -> lastToggledPinId = chat.id },
                        onMarkRead = { chat -> lastMarkedReadId = chat.id },
                        onMuteFor = { chat, seconds ->
                            lastAction = "mute-${chat.id}"
                            lastMuteSeconds = seconds
                        },
                        onDeleteChat = { chat ->
                            lastAction = "delete-${chat.id}"
                            lastDeletedChatId = chat.id
                        },
                        onOpenSettings = {},
                        onSearchMessages = {},
                        onToggleArchived = {},
                        onLoadMore = {},
                        folders = listOf(
                            Folder(
                                id = 3L,
                                title = "Team 🚀",
                                emoticon = "🔥",
                                unreadCount = 3,
                            ),
                            Folder(id = 1L, title = "News", emoticon = null, unreadCount = 7),
                            Folder(id = 2L, title = "Work", emoticon = null, unreadCount = 12),
                        ),
                        avatars = if (previewRows) {
                            mapOf(101L to imageAvatarPath)
                        } else {
                            emptyMap()
                        },
                        folderCountersVisible = showCounters,
                        folderIconsVisible = showFolderIcons,
                        underlineActiveFolder = underline,
                        selectedFolderId = folderId,
                        onSelectFolder = { selectedFolderId.value = it },
                        storiesVisible = showStories,
                        centerTitle = centerTitle,
                        roundedChatAvatars = showRoundedAvatars,
                        compactChatRows = compact,
                        chatPreviewsVisible = previews,
                        swipeActionsEnabled = swipes,
                        searchInTopBar = topBarSearch,
                        profileName = "Harness profile",
                    )
                }
            }
            }
        }
    }

    override fun onDestroy() {
        File(cacheDir, "avatar-shape-harness.png").delete()
        super.onDestroy()
    }
}
