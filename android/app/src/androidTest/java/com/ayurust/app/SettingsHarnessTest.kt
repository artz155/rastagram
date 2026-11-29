package com.ayurust.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ayurust.app.debug.SettingsHarnessActivity
import com.ayurust.app.security.Appearance
import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import com.ayurust.ui.components.WallpaperStyle
import com.ayurust.ui.theme.AyuAccent
import java.io.File
import java.text.NumberFormat
import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Synthetic, account-free checks for the real settings screen: catalog, the
 * Ghost section, system/top-bar back and the existing Plugins/Deleted routes.
 */
@RunWith(AndroidJUnit4::class)
class SettingsHarnessTest {

    @get:Rule
    val compose = createAndroidComposeRule<SettingsHarnessActivity>()

    @Test
    fun appearanceGroupsExposeHeadersAndOneRowEach() {
        scrollToText("Appearance")
        compose.onNodeWithText("Appearance").performClick()

        compose.onNodeWithText("THEME AND DISPLAY").assertIsDisplayed()
        scrollToText("Reduce animations")
        compose.onNodeWithText("Reduce animations").assertIsDisplayed()

        scrollToText("CHAT LIST")
        compose.onNodeWithText("CHAT LIST").assertIsDisplayed()
        scrollToText("Show stories")
        compose.onNodeWithText("Show stories").assertIsDisplayed()

        scrollToText("NAVIGATION")
        compose.onNodeWithText("NAVIGATION").assertIsDisplayed()
        scrollToText("Bottom navigation")
        compose.onNodeWithText("Bottom navigation").assertIsDisplayed()
    }

    private fun scrollToText(text: String) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))
    }

    private fun toggleRow(title: String) =
        compose.onNode(hasText(title) and isToggleable())

    private fun openSaveBackupRow() {
        scrollToText("Data & diagnostics")
        compose.onNodeWithText("Data & diagnostics").performClick()
        scrollToText("Save copy to file")
    }

    private fun openThemeDialogFromAppearance() {
        scrollToText("Appearance")
        compose.onNodeWithText("Appearance").performClick()
        compose.onNodeWithText("Theme · System").assertIsDisplayed()
        compose.onNodeWithText("Theme · System").performClick()
    }

    private fun dismissDialogWithSystemBack() {
        // Compose puts an AlertDialog in its own window. Wait until the dialog
        // owns focus before injecting Back; an early key would hit the activity
        // window and leave the dialog open.
        compose.onNodeWithText("Theme").assertIsDisplayed()
        compose.onNodeWithText("Dark").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.waitForIdle()
        compose.waitUntil(3_000) { !compose.activity.hasWindowFocus() }

        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.waitForIdle(500, 5_000)
        val command = automation.executeShellCommand("input keyevent KEYCODE_BACK")
        ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Cancel").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun catalogListsEverySectionAndGhostBackReturnsToIt() {
        listOf(
            "General",
            "Appearance",
            "Chats",
            "Ghost & history",
            "Plugins",
            "Data & diagnostics",
        ).forEach { section ->
            scrollToText(section)
            compose.onNodeWithText(section).assertIsDisplayed()
            if (section == "Chats") {
                compose.onNodeWithText(
                    "Swipe actions, message reactions and sticker size.",
                ).assertIsDisplayed()
            }
        }

        scrollToText("Ghost & history")
        compose.onNodeWithText("Ghost & history").performClick()
        compose.onNodeWithText("GHOST SWITCHES").assertIsDisplayed()

        Espresso.pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("General").assertIsDisplayed()
    }

    @Test
    fun deletedAndPluginsRoutesKeepTheirSectionsReachable() {
        scrollToText("Ghost & history")
        compose.onNodeWithText("Ghost & history").performClick()

        scrollToText("Deleted messages")
        compose.onNodeWithText("Deleted messages").performClick()
        compose.waitForIdle()
        assertEquals("deleted", compose.activity.lastAction)
        // The route callback must leave the Ghost section as the active page,
        // which is what AyuApp restores after the Deleted screen closes.
        compose.onNodeWithText("Deleted messages").assertIsDisplayed()

        Espresso.pressBack()
        compose.waitForIdle()

        scrollToText("Plugins")
        compose.onNodeWithText("Plugins").performClick()
        scrollToText("Manage plugins")
        compose.onNodeWithText("Manage plugins").performClick()
        compose.waitForIdle()
        assertEquals("plugins", compose.activity.lastAction)
        compose.onNodeWithText("Manage plugins").assertIsDisplayed()
    }

    @Test
    fun topBarBackReturnsFromDataSectionToCatalog() {
        scrollToText("Data & diagnostics")
        compose.onNodeWithText("Data & diagnostics").performClick()
        compose.onNodeWithText("BACKUP AND RESTORE").assertIsDisplayed()

        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("General").assertIsDisplayed()
    }

    @Test
    fun roundedAvatarSwitchTogglesThePersistedPreference() {
        val original = compose.activity.roundedChatAvatars
        try {
            compose.activity.setRoundedChatAvatars(false)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            scrollToText("Rounded square avatars")

            val avatarSwitch = toggleRow("Rounded square avatars")
            avatarSwitch.assertIsOff()
            avatarSwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.roundedChatAvatars)
            avatarSwitch.assertIsOn()

            avatarSwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.roundedChatAvatars)
            avatarSwitch.assertIsOff()
        } finally {
            compose.activity.setRoundedChatAvatars(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun bottomNavigationSwitchTogglesThePersistedPreference() {
        val original = compose.activity.bottomNavigation
        try {
            compose.activity.setBottomNavigation(true)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            scrollToText("Bottom navigation")

            val navigationSwitch = toggleRow("Bottom navigation")
            navigationSwitch.assertIsOn()
            navigationSwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.bottomNavigation)
            navigationSwitch.assertIsOff()

            navigationSwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.bottomNavigation)
            navigationSwitch.assertIsOn()
        } finally {
            compose.activity.setBottomNavigation(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun russianCatalogAtLargeFontReachesLowerSections() {
        try {
            compose.activity.setRussianEnabled(true)
            compose.activity.setLargeTextEnabled(true)
            compose.waitForIdle()

            scrollToText("Ghost и история")
            compose.onNodeWithText("Ghost и история").assertIsDisplayed()

            scrollToText("Данные и диагностика")
            compose.onNodeWithText("Данные и диагностика").assertIsDisplayed()
        } finally {
            compose.activity.setRussianEnabled(false)
            compose.activity.setLargeTextEnabled(false)
            compose.waitForIdle()
        }
    }

    @Test
    fun compactChatRowsSwitchTogglesThePersistedPreference() {
        val original = compose.activity.compactChatRows
        try {
            compose.activity.setCompactChatRows(false)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            scrollToText("Compact chat list")

            val compactSwitch = toggleRow("Compact chat list")
            compactSwitch.assertIsOff()
            compactSwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.compactChatRows)
            compactSwitch.assertIsOn()

            compactSwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.compactChatRows)
            compactSwitch.assertIsOff()
        } finally {
            compose.activity.setCompactChatRows(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun restoreRowShowsSuccessCountAndRestartAdviceFromFakePicker() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "media/restore-ui-success.json")
        val original = Appearance(context).showStories
        try {
            file.parentFile?.mkdirs()
            file.writeText(
                """{"format":1,"prefs":{"appearance":{"show_stories":false}}}""",
            )
            Appearance(context).updateShowStories(true)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.files",
                file,
            )

            scrollToText("Data & diagnostics")
            compose.onNodeWithText("Data & diagnostics").performClick()
            compose.onNodeWithText("Restore settings").performClick()
            compose.waitForIdle()
            compose.activity.completeRestorePicker(uri)

            val success = String.format(EnglishStrings.restoreDone, 1)
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText(success).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(success).assertIsDisplayed()
            assertFalse(Appearance(context).showStories)
        } finally {
            file.delete()
            Appearance(context).updateShowStories(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun restoreRowRejectsInvalidJsonAndCancelLeavesStateUntouched() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "media/restore-ui-invalid.json")
        val original = Appearance(context).showStories
        try {
            file.parentFile?.mkdirs()
            file.writeText("{not a settings backup")
            Appearance(context).updateShowStories(true)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.files",
                file,
            )

            scrollToText("Data & diagnostics")
            compose.onNodeWithText("Data & diagnostics").performClick()

            // A cancelled picker leaves the default row and preferences untouched.
            compose.onNodeWithText("Restore settings").performClick()
            compose.waitForIdle()
            compose.activity.completeRestorePicker(null)
            compose.waitForIdle()
            compose.onNodeWithText(EnglishStrings.restoreSettingsDescription)
                .assertIsDisplayed()
            assertTrue(Appearance(context).showStories)

            compose.onNodeWithText("Restore settings").performClick()
            compose.waitForIdle()
            compose.activity.completeRestorePicker(uri)

            compose.waitUntil(5_000) {
                compose.onAllNodesWithText(EnglishStrings.restoreFailed)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithText(EnglishStrings.restoreFailed).assertIsDisplayed()
            assertTrue(Appearance(context).showStories)
        } finally {
            file.delete()
            Appearance(context).updateShowStories(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun settingSwitchRowIsOneToggleTargetFromTitleAndTrailingEdge() {
        val original = compose.activity.bottomNavigation
        try {
            compose.activity.setBottomNavigation(true)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            scrollToText("Bottom navigation")

            val row = toggleRow("Bottom navigation")
            row.assertIsOn()
            assertEquals(
                1,
                compose.onAllNodes(hasText("Bottom navigation") and isToggleable())
                    .fetchSemanticsNodes()
                    .size,
            )

            row.performTouchInput {
                click(Offset(width * 0.2f, height / 2f))
            }
            compose.waitForIdle()
            row.assertIsOff()
            assertFalse(compose.activity.bottomNavigation)

            row.performTouchInput {
                click(Offset(width * 0.9f, height / 2f))
            }
            compose.waitForIdle()
            row.assertIsOn()
            assertTrue(compose.activity.bottomNavigation)
        } finally {
            compose.activity.setBottomNavigation(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun saveBackupRowWritesRestorableJsonToChosenUri() {
        val context = compose.activity
        val file = File(context.cacheDir, "media/save-backup-test.json")
        val appearance = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val hadStories = appearance.contains("show_stories")
        val originalStories = appearance.getBoolean("show_stories", true)
        file.parentFile?.mkdirs()
        file.delete()
        try {
            appearance.edit().putBoolean("show_stories", false).apply()
            openSaveBackupRow()
            compose.onNodeWithText("Back up settings").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Save copy to file").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Restore settings").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Save copy to file").performScrollTo()
            compose.onNodeWithText("Save copy to file").performClick()
            compose.waitForIdle()
            val request = compose.activity.lastSaveRequest
            assertNotNull(request)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, request?.action)
            assertEquals("application/json", request?.mimeType)
            assertEquals("ayurust-settings.json", request?.suggestedName)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.files",
                file,
            )
            compose.activity.completeSavePicker(uri)

            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Settings backup saved.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Settings backup saved.").assertIsDisplayed()

            val raw = file.readText()
            val root = JSONObject(raw)
            assertEquals(1, root.getInt("format"))
            assertFalse(root.getJSONObject("prefs").getJSONObject("appearance").getBoolean("show_stories"))
            assertTrue(SettingsBackup.restore(context, raw) > 0)
        } finally {
            file.delete()
            appearance.edit().apply {
                if (hadStories) putBoolean("show_stories", originalStories) else remove("show_stories")
            }.apply()
        }
    }

    @Test
    fun saveBackupRowShowsFailureForUnusableDestination() {
        openSaveBackupRow()
        compose.onNodeWithText("Save copy to file").performClick()
        compose.waitForIdle()
        compose.activity.completeSavePicker(
            Uri.parse("content://no.such.provider/ayurust-settings.json"),
        )

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Could not save the settings backup.")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    @Test
    fun saveBackupCancelLeavesTheRowUntouched() {
        openSaveBackupRow()
        compose.onNodeWithText("Save copy to file").performClick()
        compose.waitForIdle()
        compose.activity.completeSavePicker(null)
        compose.waitForIdle()

        compose.onNodeWithText("Choose where to save ayurust-settings.json.")
            .assertIsDisplayed()
        compose.onNodeWithText("Settings backup saved.").assertDoesNotExist()
        compose.onNodeWithText("Could not save the settings backup.").assertDoesNotExist()
    }

    @Test
    fun swipeToReplySwitchTogglesThePersistedPreference() {
        val original = compose.activity.swipeToReply
        try {
            compose.activity.setSwipeToReply(true)
            compose.waitForIdle()

            scrollToText("Chats")
            compose.onNodeWithText("Chats").performClick()
            scrollToText("Swipe to reply")

            val replySwitch = toggleRow("Swipe to reply")
            replySwitch.assertIsOn()
            replySwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.swipeToReply)
            replySwitch.assertIsOff()

            replySwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.swipeToReply)
            replySwitch.assertIsOn()
        } finally {
            compose.activity.setSwipeToReply(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun doubleTapToReplySwitchTogglesThePersistedPreference() {
        val original = compose.activity.doubleTapToReply
        try {
            compose.activity.setDoubleTapToReply(false)
            compose.waitForIdle()

            scrollToText("Chats")
            compose.onNodeWithText("Chats").performClick()
            scrollToText("Double tap to reply")

            val replySwitch = toggleRow("Double tap to reply")
            replySwitch.assertIsOff()
            replySwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.doubleTapToReply)
            replySwitch.assertIsOn()

            replySwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.doubleTapToReply)
            replySwitch.assertIsOff()
        } finally {
            compose.activity.setDoubleTapToReply(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun messageReactionSwitchTogglesThePersistedPreference() {
        val original = compose.activity.showMessageReactions
        try {
            compose.activity.setShowMessageReactions(true)
            compose.waitForIdle()

            scrollToText("Chats")
            compose.onNodeWithText("Chats").performClick()
            scrollToText("Show reactions under messages")

            val reactionSwitch = toggleRow("Show reactions under messages")
            reactionSwitch.assertIsOn()
            reactionSwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.showMessageReactions)
            reactionSwitch.assertIsOff()

            reactionSwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.showMessageReactions)
            reactionSwitch.assertIsOn()
        } finally {
            compose.activity.setShowMessageReactions(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun reducedStickerSwitchTogglesThePersistedPreference() {
        val original = compose.activity.reducedStickers
        try {
            compose.activity.setReducedStickers(false)
            compose.waitForIdle()

            scrollToText("Chats")
            compose.onNodeWithText("Chats").performClick()
            scrollToText("Smaller stickers")

            val stickerSwitch = toggleRow("Smaller stickers")
            stickerSwitch.assertIsOff()
            stickerSwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.reducedStickers)
            stickerSwitch.assertIsOn()

            stickerSwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.reducedStickers)
            stickerSwitch.assertIsOff()
        } finally {
            compose.activity.setReducedStickers(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun boundedHeightCatalogReachesLowerRowsAndBackReturnsToCatalog() {
        compose.activity.setBoundedHeightEnabled(true)
        compose.waitForIdle()
        try {
            scrollToText("Chats")
            compose.onNodeWithText("Chats").assertIsDisplayed()
            scrollToText("Data & diagnostics")
            compose.onNodeWithText("Data & diagnostics").assertIsDisplayed()

            scrollToText("Chats")
            compose.onNodeWithText("Chats").performClick()
            compose.onNodeWithContentDescription("Back").assertIsDisplayed()
            scrollToText("Smaller stickers")
            compose.onNodeWithText("Smaller stickers").assertIsDisplayed()

            Espresso.pressBack()
            compose.waitForIdle()
            assertFalse(compose.activity.closed)
            compose.onNodeWithText("General").assertIsDisplayed()
        } finally {
            compose.activity.setBoundedHeightEnabled(false)
            compose.waitForIdle()
        }
    }

    @Test
    fun reduceAyuMotionSwitchTogglesThePersistedPreference() {
        val original = compose.activity.reduceAyuMotion
        try {
            compose.activity.setReduceAyuMotion(false)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            scrollToText("Reduce animations")

            val motionSwitch = toggleRow("Reduce animations")
            motionSwitch.assertIsOff()
            motionSwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.reduceAyuMotion)
            motionSwitch.assertIsOn()

            motionSwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.reduceAyuMotion)
            motionSwitch.assertIsOff()
        } finally {
            compose.activity.setReduceAyuMotion(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun searchInTopBarSwitchTogglesThePersistedPreference() {
        val original = compose.activity.searchInTopBar
        try {
            compose.activity.setSearchInTopBar(true)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            scrollToText("Search in top bar")

            val searchSwitch = toggleRow("Search in top bar")
            searchSwitch.assertIsOn()
            searchSwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.searchInTopBar)
            searchSwitch.assertIsOff()

            searchSwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.searchInTopBar)
            searchSwitch.assertIsOn()
        } finally {
            compose.activity.setSearchInTopBar(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun ghostSectionRemainsReachableWhenDrawerShortcutIsHidden() {
        val original = compose.activity.ghostShortcutVisible
        try {
            compose.activity.setGhostShortcutVisible(false)
            compose.waitForIdle()
            assertFalse(compose.activity.ghostShortcutVisible)

            scrollToText("Ghost & history")
            compose.onNodeWithText("Ghost & history").performClick()
            compose.onNodeWithText("GHOST SWITCHES").assertIsDisplayed()
        } finally {
            compose.activity.setGhostShortcutVisible(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun archiveShortcutSwitchTogglesThePersistedPreference() {
        val original = compose.activity.archiveShortcutVisible
        try {
            compose.activity.setArchiveShortcutVisible(true)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            scrollToText("Archive shortcut")

            val archiveSwitch = toggleRow("Archive shortcut")
            archiveSwitch.assertIsOn()
            archiveSwitch.performClick()
            compose.waitForIdle()
            assertFalse(compose.activity.archiveShortcutVisible)
            archiveSwitch.assertIsOff()

            archiveSwitch.performClick()
            compose.waitForIdle()
            assertTrue(compose.activity.archiveShortcutVisible)
            archiveSwitch.assertIsOn()
        } finally {
            compose.activity.setArchiveShortcutVisible(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun wallpaperDialogSwatchesKeepSelectionAndCancel() {
        val original = compose.activity.wallpaper
        try {
            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()

            val wallpaperRow = compose.onNode(hasText("Chat wallpaper", substring = true))
            wallpaperRow.performScrollTo().performClick()
            compose.waitForIdle()

            val monoRow = compose.onNode(hasText("Monochrome") and isSelectable())
            monoRow.performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(
                com.ayurust.ui.components.WallpaperStyle.MONO,
                compose.activity.wallpaper,
            )

            compose.onNode(hasText("Chat wallpaper", substring = true))
                .performScrollTo()
                .performClick()
            compose.waitForIdle()
            compose.onNode(hasText("Monochrome") and isSelectable())
                .performScrollTo()
                .assertIsSelected()

            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()
            assertEquals(
                com.ayurust.ui.components.WallpaperStyle.MONO,
                compose.activity.wallpaper,
            )
        } finally {
            compose.activity.setWallpaper(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun wallpaperDialogWorksAtLargeFontScale() {
        val originalWallpaper = compose.activity.wallpaper
        try {
            compose.activity.setLargeTextEnabled(true)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            compose.waitForIdle()

            compose.onNode(hasScrollAction())
                .performScrollToNode(hasText("Chat wallpaper", substring = true))
            compose.onNode(hasText("Chat wallpaper", substring = true)).performClick()
            compose.waitForIdle()

            val monoRow = compose.onNode(hasText("Monochrome") and isSelectable())
            monoRow.performScrollTo().assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(
                com.ayurust.ui.components.WallpaperStyle.MONO,
                compose.activity.wallpaper,
            )

            compose.onNode(hasText("Chat wallpaper", substring = true))
                .performScrollTo()
                .performClick()
            compose.waitForIdle()
            compose.onNode(hasText("Monochrome") and isSelectable())
                .performScrollTo()
                .assertIsSelected()
            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()
            assertEquals(
                com.ayurust.ui.components.WallpaperStyle.MONO,
                compose.activity.wallpaper,
            )
        } finally {
            compose.activity.setWallpaper(originalWallpaper)
            compose.activity.setLargeTextEnabled(false)
            compose.waitForIdle()
        }
    }

    @Test
    fun accentDialogWorksAtLargeFontScale() {
        val originalAccent = compose.activity.accentColor
        try {
            compose.activity.setLargeTextEnabled(true)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            compose.waitForIdle()

            compose.onNode(hasScrollAction())
                .performScrollToNode(hasText("Accent colour", substring = true))
            compose.onNode(hasText("Accent colour", substring = true)).performClick()
            compose.waitForIdle()

            val tealRow = compose.onNode(hasText("Teal") and isSelectable())
            tealRow.performScrollTo().assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(
                com.ayurust.ui.theme.AyuAccent.TEAL,
                compose.activity.accentColor,
            )

            compose.onNode(hasText("Accent colour", substring = true))
                .performScrollTo()
                .performClick()
            compose.waitForIdle()
            compose.onNode(hasText("Teal") and isSelectable())
                .performScrollTo()
                .assertIsSelected()
            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()
            assertEquals(
                com.ayurust.ui.theme.AyuAccent.TEAL,
                compose.activity.accentColor,
            )
        } finally {
            compose.activity.setAccentColor(originalAccent)
            compose.activity.setLargeTextEnabled(false)
            compose.waitForIdle()
        }
    }

    @Test
    fun textSizeDialogShowsPercentAtLargeFontScale() {
        val originalScale = compose.activity.textScale
        try {
            compose.activity.setTextScale(1f)
            compose.activity.setLargeTextEnabled(true)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            compose.waitForIdle()

            compose.onNode(hasScrollAction())
                .performScrollToNode(hasText("Text size", substring = true))
            compose.onNode(hasText("Text size", substring = true)).performClick()
            compose.waitForIdle()

            val lastRow = compose.onNode(hasText("Extra large · 130%") and isSelectable())
            lastRow.performScrollTo()
                .assertIsDisplayed()
                .assert(hasText("Extra large · 130%"))
                .performClick()
            compose.waitForIdle()
            assertEquals(1.3f, compose.activity.textScale, 0.001f)

            compose.onNode(hasText("Text size", substring = true))
                .performScrollTo()
                .performClick()
            compose.waitForIdle()
            compose.onNode(hasText("Extra large · 130%") and isSelectable())
                .performScrollTo()
                .assertIsSelected()
            compose.onNodeWithText("Close").performClick()
            compose.waitForIdle()
            assertEquals(1.3f, compose.activity.textScale, 0.001f)
        } finally {
            compose.activity.setTextScale(originalScale)
            compose.activity.setLargeTextEnabled(false)
            compose.waitForIdle()
        }
    }

    @Test
    fun textSizeDialogShowsRussianPercent() {
        val originalScale = compose.activity.textScale
        try {
            compose.activity.setTextScale(1f)
            compose.activity.setRussianEnabled(true)
            compose.waitForIdle()

            scrollToText("Внешний вид")
            compose.onNodeWithText("Внешний вид").performClick()
            compose.waitForIdle()

            val expectedPercent = NumberFormat
                .getPercentInstance(Locale.forLanguageTag("ru"))
                .format(1.3)
            val expectedLabel = RussianStrings.textSizeExtraLarge + " · " + expectedPercent

            compose.onNode(hasScrollAction())
                .performScrollToNode(hasText("Размер текста", substring = true))
            compose.onNodeWithText("Размер текста", substring = true).performClick()
            compose.waitForIdle()

            compose.onNode(hasText(expectedLabel) and isSelectable())
                .performScrollTo()
                .assertIsDisplayed()
                .assert(hasText(expectedLabel))

            compose.onNodeWithText("Закрыть").performClick()
            compose.waitForIdle()
        } finally {
            compose.activity.setTextScale(originalScale)
            compose.activity.setRussianEnabled(false)
            compose.waitForIdle()
        }
    }

    @Test
    fun resetThemeDisplayResetsOnlyTheFiveThemeSettings() {
        val originalMode = compose.activity.appearanceMode
        val originalScale = compose.activity.textScale
        val originalAccent = compose.activity.accentColor
        val originalWallpaper = compose.activity.wallpaper
        val originalReduce = compose.activity.reduceAyuMotion
        val originalBottomNav = compose.activity.bottomNavigation
        try {
            compose.activity.setAppearanceMode(Appearance.Mode.DARK)
            compose.activity.setTextScale(1.15f)
            compose.activity.setAccentColor(AyuAccent.TEAL)
            compose.activity.setWallpaper(WallpaperStyle.MONO)
            compose.activity.setReduceAyuMotion(true)
            compose.activity.setBottomNavigation(false)
            compose.waitForIdle()

            scrollToText("Appearance")
            compose.onNodeWithText("Appearance").performClick()
            compose.waitForIdle()

            scrollToText("Reset theme and display")
            compose.onNodeWithText("Reset theme and display").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()

            val afterCancel = Appearance(compose.activity)
            assertEquals(Appearance.Mode.DARK, afterCancel.mode)
            assertEquals(1.15f, afterCancel.textScale, 0.001f)
            assertEquals(AyuAccent.TEAL, afterCancel.accent)
            assertEquals(WallpaperStyle.MONO, afterCancel.wallpaper)
            assertTrue(afterCancel.reduceAyuMotion)
            assertFalse(compose.activity.bottomNavigation)

            compose.onNodeWithText("Reset theme and display").performClick()
            compose.waitForIdle()
            compose.onNodeWithText("Reset").performClick()
            compose.waitForIdle()

            val persisted = Appearance(compose.activity)
            assertEquals(Appearance.Mode.SYSTEM, persisted.mode)
            assertEquals(1f, persisted.textScale, 0.001f)
            assertEquals(AyuAccent.RED, persisted.accent)
            assertEquals(WallpaperStyle.PATTERN, persisted.wallpaper)
            assertFalse(persisted.reduceAyuMotion)
            assertFalse(compose.activity.bottomNavigation)
        } finally {
            compose.activity.setAppearanceMode(originalMode)
            compose.activity.setTextScale(originalScale)
            compose.activity.setAccentColor(originalAccent)
            compose.activity.setWallpaper(originalWallpaper)
            compose.activity.setReduceAyuMotion(originalReduce)
            compose.activity.setBottomNavigation(originalBottomNav)
            compose.waitForIdle()
        }
    }

    @Test
    fun themeDialogCancelsChangesAndAppliesExplicitChoices() {
        val original = compose.activity.appearanceMode
        try {
            compose.activity.setAppearanceMode(Appearance.Mode.SYSTEM)
            compose.waitForIdle()

            openThemeDialogFromAppearance()
            compose.onNode(hasText("System") and isSelected()).assertIsDisplayed()
            compose.onNodeWithText("Cancel").performClick()
            compose.waitForIdle()
            assertEquals(Appearance.Mode.SYSTEM, compose.activity.appearanceMode)
            compose.onNodeWithText("Theme · System").assertIsDisplayed()

            // An explicit choice applies immediately instead of cycling.
            compose.onNodeWithText("Theme · System").performClick()
            compose.onNodeWithText("Dark").performClick()
            compose.waitForIdle()
            assertEquals(Appearance.Mode.DARK, compose.activity.appearanceMode)
            compose.onNodeWithText("Theme · Dark").assertIsDisplayed()

            compose.onNodeWithText("Theme · Dark").performClick()
            compose.onNodeWithText("Light").performClick()
            compose.waitForIdle()
            assertEquals(Appearance.Mode.LIGHT, compose.activity.appearanceMode)
            compose.onNodeWithText("Theme · Light").assertIsDisplayed()
        } finally {
            compose.activity.setAppearanceMode(original)
            compose.waitForIdle()
        }
    }

    @Test
    fun themeDialogBackDismissesWithoutChangingMode() {
        val original = compose.activity.appearanceMode
        try {
            compose.activity.setAppearanceMode(Appearance.Mode.SYSTEM)
            compose.waitForIdle()

            openThemeDialogFromAppearance()
            compose.onNode(hasText("System") and isSelected()).assertIsDisplayed()
            dismissDialogWithSystemBack()

            assertEquals(Appearance.Mode.SYSTEM, compose.activity.appearanceMode)
            compose.onNodeWithText("Theme · System").assertIsDisplayed()
        } finally {
            compose.activity.setAppearanceMode(original)
            compose.waitForIdle()
        }
    }
}
