package com.ayurust.app.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.StartupPhase
import com.ayurust.data.repository.ChatListState
import com.ayurust.feature.chats.ChatListScreen
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme

/**
 * Debug-only host for the real chat-list drawer. It feeds a synthetic empty
 * state and records which drawer entry was tapped, so an instrumentation test
 * can verify the drawer without touching an account, Telegram or the network.
 */
class DrawerHarnessActivity : ComponentActivity() {

    @Volatile
    var lastAction: String? = null
        private set

    @Volatile
    var drawerOpenSignal: Boolean = false
        private set

    private var profileEnabled by mutableStateOf(true)
    private var ghostShortcutVisible by mutableStateOf(true)
    private var archiveShortcutVisible by mutableStateOf(true)
    private var rtl by mutableStateOf(false)
    private var largeText by mutableStateOf(false)

    fun setProfileActionEnabled(enabled: Boolean) {
        runOnUiThread { profileEnabled = enabled }
    }

    fun setGhostShortcutEnabled(visible: Boolean) {
        runOnUiThread { ghostShortcutVisible = visible }
    }

    fun setArchiveShortcutEnabled(visible: Boolean) {
        runOnUiThread { archiveShortcutVisible = visible }
    }

    fun setRtlEnabled(enabled: Boolean) {
        runOnUiThread { rtl = enabled }
    }

    fun setLargeTextEnabled(enabled: Boolean) {
        runOnUiThread { largeText = enabled }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = if (largeText) 2f else baseDensity.fontScale,
                ),
                LocalLayoutDirection provides if (rtl) {
                    LayoutDirection.Rtl
                } else {
                    LayoutDirection.Ltr
                },
            ) {
                AyuTheme {
                    ProvideUiStrings(language = "en") {
                        val profileCallback: (() -> Unit)? = if (profileEnabled) {
                            { lastAction = "profile" }
                        } else {
                            null
                        }
                        ChatListScreen(
                            state = ChatListState(loading = false),
                            bridgeStatus = BridgeStatus.Idle,
                            startupPhase = StartupPhase.UiVisible,
                            onChatClick = {},
                            onOpenSettings = { lastAction = "settings" },
                            onOpenProfile = profileCallback,
                            onDrawerOpenChange = { drawerOpenSignal = it },
                            onOpenGhost = { lastAction = "ghost" },
                            onSearchMessages = {},
                            onToggleArchived = { lastAction = "archive" },
                            onLoadMore = {},
                            onOpenPlugins = { lastAction = "plugins" },
                            profileName = "Drawer profile",
                            ghostShortcutVisible = ghostShortcutVisible,
                            archiveShortcutVisible = archiveShortcutVisible,
                        )
                    }
                }
            }
        }
    }
}
