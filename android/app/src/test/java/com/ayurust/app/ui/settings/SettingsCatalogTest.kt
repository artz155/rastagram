package com.ayurust.app.ui.settings

import com.ayurust.app.shouldEnableBottomTabs
import com.ayurust.app.shouldShowBottomNavigation
import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCatalogTest {

    @Test
    fun catalogListsTheSixRequestedSectionsInOrder() {
        assertEquals(
            listOf(
                SettingsPage.GENERAL,
                SettingsPage.APPEARANCE,
                SettingsPage.CHATS,
                SettingsPage.GHOST,
                SettingsPage.PLUGINS,
                SettingsPage.DATA,
            ),
            SettingsCatalog.pages,
        )
    }

    @Test
    fun everyLegacyRowHasExactlyOneSection() {
        val names = SettingsEntry.entries.map { it.name }
        assertEquals(names.size, names.toSet().size)
        SettingsEntry.entries.forEach { entry ->
            assertTrue("${entry.name} must not live on the catalog", entry.page != SettingsPage.CATALOG)
            assertTrue(
                "${entry.name} is not on a catalog page",
                SettingsCatalog.pages.contains(entry.page),
            )
        }
    }

    @Test
    fun generalKeepsAccountNotificationsPrivacySecurityAndUpdates() {
        val entries = SettingsCatalog.entries(SettingsPage.GENERAL)
        assertTrue(
            entries.containsAll(
                listOf(
                    SettingsEntry.ACCOUNT,
                    SettingsEntry.BLOCKED_USERS,
                    SettingsEntry.LANGUAGE,
                    SettingsEntry.SESSIONS,
                    SettingsEntry.SIGN_OUT,
                    SettingsEntry.NOTIFICATIONS_ENABLED,
                    SettingsEntry.NOTIFICATION_PREVIEW,
                    SettingsEntry.NOTIFICATION_SCREEN_OFF,
                    SettingsEntry.PRIVACY_LAST_SEEN,
                    SettingsEntry.PRIVACY_PHOTO,
                    SettingsEntry.PRIVACY_CALLS,
                    SettingsEntry.PRIVACY_FORWARDS,
                    SettingsEntry.APP_LOCK,
                    SettingsEntry.UPDATES,
                ),
            ),
        )
    }

    @Test
    fun appearanceKeepsThemeTextAccentWallpaperAndTheTwoOptOuts() {
        assertEquals(
            listOf(
                SettingsEntry.THEME,
                SettingsEntry.TEXT_SIZE,
                SettingsEntry.ACCENT,
                SettingsEntry.WALLPAPER,
                SettingsEntry.SHOW_STORIES,
                SettingsEntry.FOLDER_COUNTERS,
                SettingsEntry.FOLDER_ICONS,
                SettingsEntry.UNDERLINE_ACTIVE_FOLDER,
                SettingsEntry.GHOST_SHORTCUT,
                SettingsEntry.ARCHIVE_SHORTCUT,
                SettingsEntry.CENTER_CHAT_TITLE,
                SettingsEntry.ROUNDED_CHAT_AVATARS,
                SettingsEntry.BOTTOM_NAVIGATION,
                SettingsEntry.COMPACT_CHAT_ROWS,
                SettingsEntry.SHOW_CHAT_PREVIEWS,
                SettingsEntry.LESS_ROUNDED_TEXT_BUBBLES,
                SettingsEntry.REDUCE_AYU_MOTION,
                SettingsEntry.RESET_THEME_DISPLAY,
                SettingsEntry.SEARCH_IN_TOP_BAR,
            ),
            SettingsCatalog.entries(SettingsPage.APPEARANCE),
        )
    }

    @Test
    fun chatsKeepsTheSwipeActionSwitch() {
        assertEquals(
            listOf(
                SettingsEntry.SWIPE_ACTIONS,
                SettingsEntry.SWIPE_TO_REPLY,
                SettingsEntry.DOUBLE_TAP_TO_REPLY,
                SettingsEntry.SHOW_MESSAGE_REACTIONS,
                SettingsEntry.REDUCED_STICKERS,
                SettingsEntry.TRANSLATION,
            ),
            SettingsCatalog.entries(SettingsPage.CHATS),
        )
    }

    @Test
    fun pluginsKeepsTheExistingPluginManagerRoute() {
        assertEquals(
            listOf(SettingsEntry.PLUGINS),
            SettingsCatalog.entries(SettingsPage.PLUGINS),
        )
    }

    @Test
    fun ghostKeepsFlagsHistoryAndLog() {
        val entries = SettingsCatalog.entries(SettingsPage.GHOST)
        assertTrue(
            entries.containsAll(
                listOf(
                    SettingsEntry.NO_BACKGROUND_NOTE,
                    SettingsEntry.GHOST_ONLINE,
                    SettingsEntry.GHOST_TYPING,
                    SettingsEntry.GHOST_READS,
                    SettingsEntry.GHOST_STORIES,
                    SettingsEntry.PROTOCOL_NOTE,
                    SettingsEntry.ANTI_RECALL,
                    SettingsEntry.DELETED_MESSAGES,
                    SettingsEntry.MESSAGE_FILTERS,
                    SettingsEntry.ACTIVITY_LOG,
                ),
            ),
        )
    }

    @Test
    fun dataKeepsBackupRestoreCacheAndDiagnostics() {
        assertEquals(
            listOf(
                SettingsEntry.BACKUP,
                SettingsEntry.BACKUP_SAVE,
                SettingsEntry.RESTORE,
                SettingsEntry.MEDIA_CACHE,
                SettingsEntry.DOWNLOADS,
                SettingsEntry.DIAGNOSTICS,
            ),
            SettingsCatalog.entries(SettingsPage.DATA),
        )
    }

    @Test
    fun everyPageHasAtLeastOneRow() {
        SettingsCatalog.pages.forEach { page ->
            assertFalse("$page is empty", SettingsCatalog.entries(page).isEmpty())
        }
    }

    @Test
    fun backFromASectionReturnsToTheCatalog() {
        SettingsCatalog.pages.forEach { page ->
            assertEquals(SettingsPage.CATALOG, SettingsNavigation.back(page))
        }
    }

    @Test
    fun backFromTheCatalogLeavesTheSettingsRoute() {
        assertNull(SettingsNavigation.back(SettingsPage.CATALOG))
    }

    @Test
    fun drawerOpensTheCatalogOrTheGhostSection() {
        assertEquals(SettingsPage.CATALOG, SettingsNavigation.fromDrawer(ghost = false))
        assertEquals(SettingsPage.GHOST, SettingsNavigation.fromDrawer(ghost = true))
    }

    @Test
    fun bottomTabResetsStaleSectionOnlyWhenArrivingFromAnotherScreen() {
        assertEquals(SettingsPage.CATALOG, SettingsNavigation.fromTab(currentlyOnSettings = false))
        assertNull(SettingsNavigation.fromTab(currentlyOnSettings = true))
    }

    @Test
    fun ghostEntryBackVisitsTheCatalogBeforeLeavingSettings() {
        var page: SettingsPage? = SettingsNavigation.fromDrawer(ghost = true)
        assertEquals(SettingsPage.GHOST, page)
        page = SettingsNavigation.back(page!!)
        assertEquals(SettingsPage.CATALOG, page)
        assertNull(SettingsNavigation.back(page!!))
    }

    @Test
    fun chatsSummaryNamesSwipeReactionsAndStickerSize() {
        assertEquals(
            "Swipe actions, message reactions and sticker size.",
            EnglishStrings.settingsChatsSummary,
        )
        assertEquals(
            "Свайпы, реакции под сообщениями и размер стикеров.",
            RussianStrings.settingsChatsSummary,
        )
    }

    @Test
    fun appearanceSummaryMatchesTheRowsItDescribes() {
        assertEquals(
            "Theme, text, accent, wallpaper, stories, folders, Ghost shortcut, title, " +
                "avatars, compact rows and navigation.",
            EnglishStrings.settingsAppearanceSummary,
        )
        assertEquals(
            "Тема, текст, акцент, фон, истории, папки, ярлык Ghost, заголовок, аватары, " +
                "компактные строки и навигация.",
            RussianStrings.settingsAppearanceSummary,
        )
    }

    @Test
    fun bottomNavigationDecisionFollowsThePreference() {
        assertTrue(shouldShowBottomNavigation(enabled = true, routeSupportsBottomBar = true))
        assertFalse(shouldShowBottomNavigation(enabled = false, routeSupportsBottomBar = true))
    }

    @Test
    fun bottomNavigationDecisionFollowsTheRoute() {
        assertFalse(shouldShowBottomNavigation(enabled = true, routeSupportsBottomBar = false))
        assertFalse(shouldShowBottomNavigation(enabled = false, routeSupportsBottomBar = false))
    }

    @Test
    fun bottomNavigationDecisionNeedsBothConditions() {
        assertTrue(shouldShowBottomNavigation(true, true))
        assertFalse(shouldShowBottomNavigation(true, false))
        assertFalse(shouldShowBottomNavigation(false, true))
        assertFalse(shouldShowBottomNavigation(false, false))
    }

    @Test
    fun bottomTabsAreDisabledOnlyWhileTheDrawerIsOpen() {
        assertTrue(shouldEnableBottomTabs(bottomBarVisible = true, drawerOpen = false))
        assertFalse(shouldEnableBottomTabs(bottomBarVisible = true, drawerOpen = true))
        assertFalse(shouldEnableBottomTabs(bottomBarVisible = false, drawerOpen = false))
        assertFalse(shouldEnableBottomTabs(bottomBarVisible = false, drawerOpen = true))
    }

    @Test
    fun navigationLabelsHaveExpectedEnglishAndRussianValues() {
        assertEquals("Chats", EnglishStrings.chats)
        assertEquals("Чаты", RussianStrings.chats)
        assertEquals("Settings", EnglishStrings.settings)
        assertEquals("Настройки", RussianStrings.settings)
        assertEquals("Profile", EnglishStrings.profile)
        assertEquals("Профиль", RussianStrings.profile)
        assertEquals("All", EnglishStrings.all)
        assertEquals("Все", RussianStrings.all)
        assertEquals("Center title", EnglishStrings.centerChatTitle)
        assertEquals("Заголовок по центру", RussianStrings.centerChatTitle)
        assertEquals("Open profile", EnglishStrings.openProfile)
        assertEquals("Открыть профиль", RussianStrings.openProfile)
        assertEquals("Folder icons", EnglishStrings.folderIcons)
        assertEquals("Значки папок", RussianStrings.folderIcons)
        assertEquals("Underline active folder", EnglishStrings.underlineActiveFolder)
        assertEquals("Подчёркивать активную папку", RussianStrings.underlineActiveFolder)
        assertEquals("Ghost shortcut", EnglishStrings.ghostShortcut)
        assertEquals("Ярлык Ghost", RussianStrings.ghostShortcut)
        assertEquals("Archive shortcut", EnglishStrings.archiveShortcut)
        assertEquals("Ярлык архива", RussianStrings.archiveShortcut)
        assertEquals("Rounded square avatars", EnglishStrings.roundedChatAvatars)
        assertEquals("Скруглённые квадратные аватары", RussianStrings.roundedChatAvatars)
        assertEquals("Bottom navigation", EnglishStrings.bottomNavigation)
        assertEquals("Нижняя навигация", RussianStrings.bottomNavigation)
        assertEquals("Compact chat list", EnglishStrings.compactChatRows)
        assertEquals("Компактный список чатов", RussianStrings.compactChatRows)
        assertEquals("Show chat previews", EnglishStrings.showChatPreviews)
        assertEquals("Показывать превью чатов", RussianStrings.showChatPreviews)
        assertEquals("Less rounded text messages", EnglishStrings.lessRoundedTextBubbles)
        assertEquals(
            "Менее скруглённые текстовые сообщения",
            RussianStrings.lessRoundedTextBubbles,
        )
        assertEquals("Show reactions under messages", EnglishStrings.showMessageReactions)
        assertEquals("Показывать реакции под сообщениями", RussianStrings.showMessageReactions)
        assertEquals("Search in top bar", EnglishStrings.searchInTopBar)
        assertEquals("Поиск в верхней панели", RussianStrings.searchInTopBar)
        assertEquals("Smaller stickers", EnglishStrings.reducedStickers)
        assertEquals("Уменьшенные стикеры", RussianStrings.reducedStickers)
        assertEquals("Reduce animations", EnglishStrings.reduceAyuMotion)
        assertEquals("Меньше анимаций", RussianStrings.reduceAyuMotion)
        assertEquals("Reset theme and display", EnglishStrings.resetThemeDisplay)
        assertEquals("Сбросить тему и оформление", RussianStrings.resetThemeDisplay)
        assertEquals("Swipe to reply", EnglishStrings.swipeToReply)
        assertEquals("Свайп для ответа", RussianStrings.swipeToReply)
        assertEquals("Double tap to reply", EnglishStrings.doubleTapToReply)
        assertEquals("Двойное касание для ответа", RussianStrings.doubleTapToReply)
    }

    @Test
    fun chatRowSwipeSettingsStringsExistInBothLanguages() {
        listOf(EnglishStrings, RussianStrings).forEach { strings ->
            listOf(
                strings.chatSwipeRightAction,
                strings.chatSwipeRightActionDescription,
                strings.chatSwipeLeftAction,
                strings.chatSwipeLeftActionDescription,
                strings.chatSwipeActionNone,
                strings.chatSwipeActionArchive,
                strings.chatSwipeActionUnarchive,
                strings.chatSwipeActionMute,
                strings.chatSwipeActionDelete,
            ).forEach { value ->
                assertTrue("Missing localized chat-swipe string", value.isNotBlank())
            }
        }
        assertEquals("Nothing", EnglishStrings.chatSwipeActionNone)
        assertEquals("Ничего", RussianStrings.chatSwipeActionNone)
        assertEquals("Unarchive", EnglishStrings.chatSwipeActionUnarchive)
        assertEquals("Из архива", RussianStrings.chatSwipeActionUnarchive)
    }

    @Test
    fun backupSaveStringsHaveExpectedEnglishAndRussianValues() {
        assertEquals("Save copy to file", EnglishStrings.backupSave)
        assertEquals("Сохранить копию в файл", RussianStrings.backupSave)
        assertEquals(
            "Choose where to save ayurust-settings.json.",
            EnglishStrings.backupSaveDescription,
        )
        assertEquals(
            "Выберите место для ayurust-settings.json.",
            RussianStrings.backupSaveDescription,
        )
        assertEquals("Saving…", EnglishStrings.backupSaveInProgress)
        assertEquals("Сохранение…", RussianStrings.backupSaveInProgress)
        assertEquals("Settings backup saved.", EnglishStrings.backupSaveDone)
        assertEquals("Копия настроек сохранена.", RussianStrings.backupSaveDone)
        assertEquals(
            "Could not save the settings backup.",
            EnglishStrings.backupSaveFailed,
        )
        assertEquals(
            "Не удалось сохранить копию настроек.",
            RussianStrings.backupSaveFailed,
        )
    }

    @Test
    fun catalogAndMovedRowStringsExistInBothLanguages() {
        listOf(EnglishStrings, RussianStrings).forEach { strings ->
            listOf(
                strings.settingsTitle,
                strings.settingsSectionGeneral,
                strings.settingsSectionAppearance,
                strings.settingsSectionChats,
                strings.settingsSectionGhost,
                strings.settingsSectionPlugins,
                strings.settingsSectionData,
                strings.settingsGeneralDescription,
                strings.settingsAppearanceSummary,
                strings.settingsChatsSummary,
                strings.settingsGhostSummary,
                strings.settingsPluginsSummary,
                strings.settingsDataSummary,
                strings.settingsSecurity,
                strings.ghostFlags,
                strings.ghostHistory,
                strings.settingsBackupRestore,
                strings.theme,
                strings.textSize,
                strings.textSizeDescription,
                strings.textSizeSmall,
                strings.textSizeNormal,
                strings.textSizeLarge,
                strings.textSizeExtraLarge,
                strings.showStories,
                strings.showStoriesDescription,
                strings.folderCounters,
                strings.folderCountersDescription,
                strings.folderIcons,
                strings.folderIconsDescription,
                strings.underlineActiveFolder,
                strings.underlineActiveFolderDescription,
                strings.ghostShortcut,
                strings.ghostShortcutDescription,
                strings.archiveShortcut,
                strings.archiveShortcutDescription,
                strings.roundedChatAvatars,
                strings.roundedChatAvatarsDescription,
                strings.bottomNavigation,
                strings.bottomNavigationDescription,
                strings.compactChatRows,
                strings.compactChatRowsDescription,
                strings.showChatPreviews,
                strings.showChatPreviewsDescription,
                strings.lessRoundedTextBubbles,
                strings.lessRoundedTextBubblesDescription,
                strings.searchInTopBar,
                strings.searchInTopBarDescription,
                strings.centerChatTitle,
                strings.centerChatTitleDescription,
                strings.restoreInProgress,
                strings.backupSave,
                strings.backupSaveDescription,
                strings.backupSaveInProgress,
                strings.backupSaveDone,
                strings.backupSaveFailed,
                strings.swipeToReply,
                strings.swipeToReplyDescription,
                strings.doubleTapToReply,
                strings.doubleTapToReplyDescription,
                strings.showMessageReactions,
                strings.showMessageReactionsDescription,
                strings.reducedStickers,
                strings.reducedStickersDescription,
                strings.reduceAyuMotion,
                strings.reduceAyuMotionDescription,
                strings.resetThemeDisplay,
                strings.resetThemeDisplayDescription,
                strings.notificationsAllow,
                strings.notificationsAllowDescription,
                strings.notificationsPreview,
                strings.notificationsPreviewDescription,
                strings.notificationsScreenOff,
                strings.notificationsScreenOffDescription,
            ).forEach { value ->
                assertTrue("Missing localized settings string", value.isNotBlank())
            }
        }
    }
}
