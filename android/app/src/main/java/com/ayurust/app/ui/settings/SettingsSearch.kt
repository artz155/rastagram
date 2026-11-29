package com.ayurust.app.ui.settings

import com.ayurust.ui.strings.UiStrings

/**
 * One searchable settings row. Search results navigate to [page]; the actual
 * row (with its toggle state and handler) keeps living on that page, so the
 * search never duplicates or resets any preference.
 */
data class SettingsSearchEntry(
    val page: SettingsPage,
    val key: String,
    val title: String,
    val description: String,
    val section: String,
) {
    /** Normalized haystack: title, description and section name, lowercased. */
    val searchText: String by lazy(LazyThreadSafetyMode.NONE) {
        SettingsSearch.normalize("$title $description $section")
    }
}

/**
 * Pure matching logic for the settings search field. Queries are normalized
 * (trimmed, lowercased, `ё` folded to `е`, whitespace collapsed) and every
 * word of the query must appear as a substring of the row's title,
 * description or section name.
 */
object SettingsSearch {

    private const val NO_BREAK_SPACE = '\u00A0'
    private const val NARROW_NO_BREAK_SPACE = '\u202F'

    fun normalize(value: String): String {
        val result = StringBuilder(value.length)
        var pendingSpace = false
        value.forEach { char ->
            val lowered = when (char) {
                'ё', 'Ё' -> 'е'
                else -> char.lowercaseChar()
            }
            val whitespace = lowered.isWhitespace() ||
                lowered == NO_BREAK_SPACE ||
                lowered == NARROW_NO_BREAK_SPACE
            if (whitespace) {
                pendingSpace = result.isNotEmpty()
            } else {
                if (pendingSpace) {
                    result.append(' ')
                }
                result.append(lowered)
                pendingSpace = false
            }
        }
        return result.toString()
    }

    fun filter(entries: List<SettingsSearchEntry>, query: String): List<SettingsSearchEntry> {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return entries
        return entries.filter { entry ->
            val haystack = entry.searchText
            words.all { word -> haystack.contains(word) }
        }
    }

    /** Localized inventory of every stable row shown by the settings subpages. */
    fun index(strings: UiStrings): List<SettingsSearchEntry> = buildList {
        fun add(
            page: SettingsPage,
            key: String,
            title: String,
            description: String = "",
        ) {
            this.add(SettingsSearchEntry(page, key, title, description, page.sectionTitle(strings)))
        }

        add(SettingsPage.GENERAL, "account", strings.telegramAccount, strings.settingsConnected)
        add(SettingsPage.GENERAL, "blocked_users", strings.blockedUsers)
        add(SettingsPage.GENERAL, "language", strings.language)
        add(SettingsPage.GENERAL, "sessions", strings.sessions)
        add(SettingsPage.GENERAL, "sign_out", strings.signOut)
        add(
            SettingsPage.GENERAL,
            "notifications",
            strings.notificationsAllow,
            strings.notificationsAllowDescription,
        )
        add(
            SettingsPage.GENERAL,
            "notification_preview",
            strings.notificationsPreview,
            strings.notificationsPreviewDescription,
        )
        add(
            SettingsPage.GENERAL,
            "notification_screen_off",
            strings.notificationsScreenOff,
            strings.notificationsScreenOffDescription,
        )
        add(SettingsPage.GENERAL, "quiet_hours", strings.quietHours, strings.quietHoursDescription)
        add(SettingsPage.GENERAL, "quiet_hours_start", strings.quietHoursStart)
        add(SettingsPage.GENERAL, "quiet_hours_end", strings.quietHoursEnd)
        add(SettingsPage.GENERAL, "privacy_last_seen", strings.privacyLastSeen)
        add(SettingsPage.GENERAL, "privacy_photo", strings.privacyPhoto)
        add(SettingsPage.GENERAL, "privacy_calls", strings.privacyCalls)
        add(SettingsPage.GENERAL, "privacy_forwards", strings.privacyForwards)
        add(SettingsPage.GENERAL, "app_lock", strings.appLock, strings.appLockDisabledDescription)
        add(SettingsPage.GENERAL, "updates", strings.checkForUpdates)

        add(SettingsPage.APPEARANCE, "theme", strings.theme, strings.appearanceDescription)
        add(SettingsPage.APPEARANCE, "text_size", strings.textSize, strings.textSizeDescription)
        add(SettingsPage.APPEARANCE, "custom_font", strings.customFont, strings.customFontDescription)
        add(SettingsPage.APPEARANCE, "accent", strings.accentColor, strings.accentColorDescription)
        add(
            SettingsPage.APPEARANCE,
            "wallpaper",
            strings.chatWallpaper,
            strings.chatWallpaperDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "wallpaper_blur",
            strings.wallpaperBlur,
            strings.wallpaperBlurDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "wallpaper_dim",
            strings.wallpaperDim,
            strings.wallpaperDimDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "reduce_motion",
            strings.reduceAyuMotion,
            strings.reduceAyuMotionDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "quick_transitions",
            strings.quickTransitions,
            strings.quickTransitionsDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "import_theme",
            strings.importTelegramTheme,
            strings.importTelegramThemeDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "reset_theme",
            strings.resetThemeDisplay,
            strings.resetThemeDisplayDescription,
        )
        add(SettingsPage.APPEARANCE, "show_stories", strings.showStories, strings.showStoriesDescription)
        add(
            SettingsPage.APPEARANCE,
            "folder_counters",
            strings.folderCounters,
            strings.folderCountersDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "folder_icons",
            strings.folderIcons,
            strings.folderIconsDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "folder_tab_mode",
            strings.folderTabMode,
            strings.folderTabModeDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "folder_counter_mode",
            strings.folderCounterMode,
            strings.folderCounterModeDescription,
        )
        add(SettingsPage.APPEARANCE, "folders", strings.folders, strings.foldersDescription)
        add(
            SettingsPage.APPEARANCE,
            "hide_all_chats_tab",
            strings.hideAllChatsTab,
            strings.hideAllChatsTabDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "hide_archive",
            strings.hideArchiveFromChatList,
            strings.hideArchiveFromChatListDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "block_archive_swipe",
            strings.blockArchiveUnarchiveSwipe,
            strings.blockArchiveUnarchiveSwipeDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "archive_on_mute",
            strings.archiveOnMute,
            strings.archiveOnMuteDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "unarchive_on_unmute",
            strings.unarchiveOnUnmute,
            strings.unarchiveOnUnmuteDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "keep_archived_on_open",
            strings.keepArchivedOnOpen,
            strings.keepArchivedOnOpenDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "hide_new_message_fab",
            strings.hideNewMessageFab,
            strings.hideNewMessageFabDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "underline_active_folder",
            strings.underlineActiveFolder,
            strings.underlineActiveFolderDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "rounded_avatars",
            strings.roundedChatAvatars,
            strings.roundedChatAvatarsDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "compact_chat_rows",
            strings.compactChatRows,
            strings.compactChatRowsDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "chat_previews",
            strings.showChatPreviews,
            strings.showChatPreviewsDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "less_rounded_bubbles",
            strings.lessRoundedTextBubbles,
            strings.lessRoundedTextBubblesDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "hide_keyboard_on_scroll",
            strings.hideKeyboardOnScroll,
            strings.hideKeyboardOnScrollDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "center_chat_title",
            strings.centerChatTitle,
            strings.centerChatTitleDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "search_in_top_bar",
            strings.searchInTopBar,
            strings.searchInTopBarDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "bottom_navigation",
            strings.bottomNavigation,
            strings.bottomNavigationDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "ghost_shortcut",
            strings.ghostShortcut,
            strings.ghostShortcutDescription,
        )
        add(
            SettingsPage.APPEARANCE,
            "archive_shortcut",
            strings.archiveShortcut,
            strings.archiveShortcutDescription,
        )

        add(
            SettingsPage.CHATS,
            "swipe_actions",
            strings.swipeActionsTitle,
            strings.swipeActionsDescription,
        )
        add(
            SettingsPage.CHATS,
            "chat_swipe_right",
            strings.chatSwipeRightAction,
            strings.chatSwipeRightActionDescription,
        )
        add(
            SettingsPage.CHATS,
            "chat_swipe_left",
            strings.chatSwipeLeftAction,
            strings.chatSwipeLeftActionDescription,
        )
        add(
            SettingsPage.CHATS,
            "swipe_to_reply",
            strings.swipeToReply,
            strings.swipeToReplyDescription,
        )
        add(
            SettingsPage.CHATS,
            "swipe_right_action",
            strings.swipeRightAction,
            strings.swipeRightActionDescription,
        )
        add(
            SettingsPage.CHATS,
            "swipe_left_action",
            strings.swipeLeftAction,
            strings.swipeLeftActionDescription,
        )
        add(
            SettingsPage.CHATS,
            "double_tap_to_reply",
            strings.doubleTapToReply,
            strings.doubleTapToReplyDescription,
        )
        add(
            SettingsPage.CHATS,
            "double_tap_action",
            strings.doubleTapAction,
            strings.doubleTapActionDescription,
        )
        add(
            SettingsPage.CHATS,
            "message_reactions",
            strings.showMessageReactions,
            strings.showMessageReactionsDescription,
        )
        add(
            SettingsPage.CHATS,
            "quick_reactions",
            strings.quickReactions,
            strings.quickReactionsDescription,
        )
        add(
            SettingsPage.CHATS,
            "reduced_stickers",
            strings.reducedStickers,
            strings.reducedStickersDescription,
        )
        add(
            SettingsPage.CHATS,
            "translation",
            strings.translationSettings,
            strings.translationSettingsDescription,
        )

        add(
            SettingsPage.GHOST,
            "ghost_background",
            strings.noBackgroundService,
            strings.noBackgroundServiceDescription,
        )
        add(
            SettingsPage.GHOST,
            "ghost_online",
            strings.hideOnlineStatus,
            strings.hideOnlineStatusDescription,
        )
        add(SettingsPage.GHOST, "ghost_typing", strings.hideTyping, strings.hideTypingDescription)
        add(
            SettingsPage.GHOST,
            "ghost_reads",
            strings.hideReadReceipts,
            strings.hideReadReceiptsDescription,
        )
        add(
            SettingsPage.GHOST,
            "ghost_mark_read",
            strings.markReadAfterSend,
            strings.markReadAfterSendDescription,
        )
        add(
            SettingsPage.GHOST,
            "ghost_stories",
            strings.hideStoryViews,
            strings.hideStoryViewsDescription,
        )
        add(
            SettingsPage.GHOST,
            "keep_deleted_messages",
            strings.keepDeletedMessages,
            strings.keepDeletedMessagesDescription,
        )
        add(
            SettingsPage.GHOST,
            "deleted_messages",
            strings.deletedMessages,
            strings.deletedMessagesDescription,
        )
        add(
            SettingsPage.GHOST,
            "message_filters",
            strings.messageFilters,
            strings.messageFiltersDescription,
        )
        add(
            SettingsPage.GHOST,
            "filters_in_chats",
            strings.filtersInChats,
            strings.filtersInChatsDescription,
        )
        add(SettingsPage.GHOST, "filters_chats", strings.filtersChats, strings.filtersChatsHint)
        add(SettingsPage.GHOST, "activity_log", strings.ghostActivityLog)

        add(
            SettingsPage.PLUGINS,
            "plugins",
            strings.managePlugins,
            strings.settingsPluginsDescription,
        )

        add(
            SettingsPage.DATA,
            "backup_settings",
            strings.backupSettings,
            strings.backupSettingsDescription,
        )
        add(SettingsPage.DATA, "backup_save", strings.backupSave, strings.backupSaveDescription)
        add(
            SettingsPage.DATA,
            "restore_settings",
            strings.restoreSettings,
            strings.restoreSettingsDescription,
        )
        add(SettingsPage.DATA, "media_cache", strings.mediaCache, strings.mediaCacheDescription)
        add(SettingsPage.DATA, "downloads", strings.downloads, strings.downloadsDescription)
        add(SettingsPage.DATA, "storage", strings.storageTitle, strings.storageSummary)
        add(
            SettingsPage.DATA,
            "auto_download_photos",
            strings.autoDownloadPhotos,
            "${strings.autoDownloadSection} · ${strings.autoDownloadPhotoHint}",
        )
        add(
            SettingsPage.DATA,
            "auto_download_videos",
            strings.autoDownloadVideos,
            "${strings.autoDownloadSection} · ${strings.autoDownloadVideoLimit}",
        )
        add(
            SettingsPage.DATA,
            "auto_download_files",
            strings.autoDownloadFiles,
            "${strings.autoDownloadSection} · ${strings.autoDownloadFileLimit}",
        )
        add(SettingsPage.DATA, "diagnostics", strings.diagnostics)
    }
}
