package com.ayurust.app.debug

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.ayurust.app.AyuApplication
import com.ayurust.app.security.Appearance
import com.ayurust.app.ui.SettingsScreen
import com.ayurust.app.ui.settings.SettingsNavigation
import com.ayurust.app.ui.settings.SettingsPage
import com.ayurust.ui.strings.ProvideUiStrings
import com.ayurust.ui.theme.AyuTheme

/**
 * Debug-only host for the real settings screen. The page state and the back
 * rule mirror [com.ayurust.app.AyuApp], while the screen itself uses the normal
 * local container. No account or Telegram action is performed by the harness.
 */
class SettingsHarnessActivity : ComponentActivity() {

    @Volatile
    var lastAction: String? = null
        private set

    @Volatile
    var closed: Boolean = false
        private set

    private val page = mutableStateOf(SettingsPage.CATALOG)
    private var russian by mutableStateOf(false)
    private var largeText by mutableStateOf(false)
    private var boundedHeight by mutableStateOf(false)
    private val restoreRegistry = FakeRestoreRegistry(this)
    private val restoreRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry
            get() = restoreRegistry
    }

    val lastSaveRequest: SaveRequest?
        get() = restoreRegistry.lastSaveRequest

    fun completeRestorePicker(uri: Uri?) {
        runOnUiThread { restoreRegistry.deliver(uri, create = false) }
    }

    fun completeSavePicker(uri: Uri?) {
        runOnUiThread { restoreRegistry.deliver(uri, create = true) }
    }

    val appearanceMode: Appearance.Mode
        get() = (application as AyuApplication).container.appearance.mode

    val ghostShortcutVisible: Boolean
        get() = (application as AyuApplication).container.appearance.showGhostShortcut

    val archiveShortcutVisible: Boolean
        get() = (application as AyuApplication).container.appearance.showArchiveShortcut

    val roundedChatAvatars: Boolean
        get() = (application as AyuApplication).container.appearance.roundedChatAvatars

    val bottomNavigation: Boolean
        get() = (application as AyuApplication).container.appearance.bottomNavigation

    val showMessageReactions: Boolean
        get() = (application as AyuApplication).container.appearance.showMessageReactions

    val reduceAyuMotion: Boolean
        get() = (application as AyuApplication).container.appearance.reduceAyuMotion

    fun setReduceAyuMotion(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateReduceAyuMotion(enabled)
        }
    }

    val reducedStickers: Boolean
        get() = (application as AyuApplication).container.appearance.reducedStickers

    fun setReducedStickers(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateReducedStickers(enabled)
        }
    }

    fun setShowMessageReactions(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateShowMessageReactions(enabled)
        }
    }

    val swipeToReply: Boolean
        get() = (application as AyuApplication).container.appearance.swipeToReply

    fun setSwipeToReply(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateSwipeToReply(enabled)
        }
    }

    val doubleTapToReply: Boolean
        get() = (application as AyuApplication).container.appearance.doubleTapToReply

    fun setDoubleTapToReply(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateDoubleTapToReply(enabled)
        }
    }

    val searchInTopBar: Boolean
        get() = (application as AyuApplication).container.appearance.searchInTopBar

    fun setSearchInTopBar(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateSearchInTopBar(enabled)
        }
    }

    val compactChatRows: Boolean
        get() = (application as AyuApplication).container.appearance.compactChatRows

    val wallpaper: com.ayurust.ui.components.WallpaperStyle
        get() = (application as AyuApplication).container.appearance.wallpaper

    val accentColor: com.ayurust.ui.theme.AyuAccent
        get() = (application as AyuApplication).container.appearance.accent

    val textScale: Float
        get() = (application as AyuApplication).container.appearance.textScale

    fun setTextScale(value: Float) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateTextScale(value)
        }
    }

    fun setAccentColor(accent: com.ayurust.ui.theme.AyuAccent) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateAccent(accent)
        }
    }

    fun setWallpaper(style: com.ayurust.ui.components.WallpaperStyle) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateWallpaper(style)
        }
    }

    fun setAppearanceMode(mode: Appearance.Mode) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateMode(mode)
        }
    }

    fun setBottomNavigation(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateBottomNavigation(enabled)
        }
    }

    fun setCompactChatRows(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateCompactChatRows(enabled)
        }
    }

    fun setGhostShortcutVisible(visible: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateShowGhostShortcut(visible)
        }
    }

    fun setArchiveShortcutVisible(visible: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateShowArchiveShortcut(visible)
        }
    }

    fun setRoundedChatAvatars(enabled: Boolean) {
        runOnUiThread {
            (application as AyuApplication).container.appearance.updateRoundedChatAvatars(enabled)
        }
    }

    fun setRussianEnabled(enabled: Boolean) {
        runOnUiThread { russian = enabled }
    }

    fun setLargeTextEnabled(enabled: Boolean) {
        runOnUiThread { largeText = enabled }
    }

    fun setBoundedHeightEnabled(enabled: Boolean) {
        runOnUiThread { boundedHeight = enabled }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as AyuApplication).container
        if (container.telegramRepository.state.value.authorized) {
            // A stale signed-in session must never make this synthetic test
            // touch Telegram. Fail visibly instead of opening the real screen.
            setContent {
                androidx.compose.material3.Text(
                    "Synthetic settings harness requires a signed-out app state",
                )
            }
            return
        }
        setContent {
            val current by page
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides restoreRegistryOwner,
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = if (largeText) 2f else baseDensity.fontScale,
                ),
            ) {
                BackHandler {
                    when (val target = SettingsNavigation.back(current)) {
                        null -> closed = true
                        else -> page.value = target
                    }
                }
                AyuTheme {
                    ProvideUiStrings(language = if (russian) "ru" else "en") {
                        Box(
                            modifier = if (boundedHeight) {
                                androidx.compose.ui.Modifier.fillMaxWidth().height(360.dp)
                            } else {
                                androidx.compose.ui.Modifier.fillMaxSize()
                            },
                        ) {
                            SettingsScreen(
                                container = container,
                                onBack = { closed = true },
                                onOpenPlugins = { lastAction = "plugins" },
                                onOpenDeleted = { lastAction = "deleted" },
                                page = current,
                                onPageChange = { page.value = it },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Debug-only registry: replaces the system file picker with a controlled
 * ActivityResult so the real SettingsScreen restore row can be exercised.
 */
private class FakeRestoreRegistry(
    private val context: Context,
) : ActivityResultRegistry() {

    private var pendingRequestCode: Int? = null
    private var pendingCreate = false

    var lastSaveRequest: SaveRequest? = null
        private set

    override fun <I, O> onLaunch(
        requestCode: Int,
        contract: ActivityResultContract<I, O>,
        input: I,
        options: ActivityOptionsCompat?,
    ) {
        pendingRequestCode = requestCode
        pendingCreate = contract is ActivityResultContracts.CreateDocument
        if (pendingCreate) {
            val intent = contract.createIntent(context, input)
            lastSaveRequest = SaveRequest(
                action = intent.action,
                mimeType = intent.type,
                suggestedName = intent.getStringExtra(Intent.EXTRA_TITLE),
            )
        }
    }

    fun deliver(uri: Uri?, create: Boolean) {
        if (pendingCreate != create) return
        val requestCode = pendingRequestCode ?: return
        pendingRequestCode = null
        val intent = uri?.let { Intent().setData(it) }
        dispatchResult(
            requestCode,
            if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
            intent,
        )
    }
}

/** Debug-only snapshot of the contract-created save intent. */
data class SaveRequest(
    val action: String?,
    val mimeType: String?,
    val suggestedName: String?,
)
