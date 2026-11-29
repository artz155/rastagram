package com.ayurust.app.ui.settings

import com.ayurust.ui.strings.UiStrings

/**
 * Pages rendered by the settings screen. [CATALOG] is the top-level list of
 * sections; every other value is a subpage reached from it.
 */
enum class SettingsPage {
    CATALOG,
    GENERAL,
    APPEARANCE,
    CHATS,
    GHOST,
    PLUGINS,
    DATA,
}

/**
 * Inventory of the rows that used to live on the single long settings screen.
 * Keeping the mapping explicit lets tests catch a row that was dropped or
 * accidentally moved while the UI was split into subpages.
 */
enum class SettingsEntry(val page: SettingsPage) {
    ACCOUNT(SettingsPage.GENERAL),
    BLOCKED_USERS(SettingsPage.GENERAL),
    LANGUAGE(SettingsPage.GENERAL),
    SESSIONS(SettingsPage.GENERAL),
    SIGN_OUT(SettingsPage.GENERAL),
    NOTIFICATIONS_ENABLED(SettingsPage.GENERAL),
    NOTIFICATION_PREVIEW(SettingsPage.GENERAL),
    NOTIFICATION_SCREEN_OFF(SettingsPage.GENERAL),
    PRIVACY_LAST_SEEN(SettingsPage.GENERAL),
    PRIVACY_PHOTO(SettingsPage.GENERAL),
    PRIVACY_CALLS(SettingsPage.GENERAL),
    PRIVACY_FORWARDS(SettingsPage.GENERAL),
    APP_LOCK(SettingsPage.GENERAL),
    UPDATES(SettingsPage.GENERAL),

    THEME(SettingsPage.APPEARANCE),
    TEXT_SIZE(SettingsPage.APPEARANCE),
    ACCENT(SettingsPage.APPEARANCE),
    WALLPAPER(SettingsPage.APPEARANCE),
    SHOW_STORIES(SettingsPage.APPEARANCE),
    FOLDER_COUNTERS(SettingsPage.APPEARANCE),
    FOLDER_ICONS(SettingsPage.APPEARANCE),
    UNDERLINE_ACTIVE_FOLDER(SettingsPage.APPEARANCE),
    GHOST_SHORTCUT(SettingsPage.APPEARANCE),
    ARCHIVE_SHORTCUT(SettingsPage.APPEARANCE),
    CENTER_CHAT_TITLE(SettingsPage.APPEARANCE),
    ROUNDED_CHAT_AVATARS(SettingsPage.APPEARANCE),
    BOTTOM_NAVIGATION(SettingsPage.APPEARANCE),
    COMPACT_CHAT_ROWS(SettingsPage.APPEARANCE),
    SHOW_CHAT_PREVIEWS(SettingsPage.APPEARANCE),
    LESS_ROUNDED_TEXT_BUBBLES(SettingsPage.APPEARANCE),
    REDUCE_AYU_MOTION(SettingsPage.APPEARANCE),
    RESET_THEME_DISPLAY(SettingsPage.APPEARANCE),
    SEARCH_IN_TOP_BAR(SettingsPage.APPEARANCE),

    SWIPE_ACTIONS(SettingsPage.CHATS),
    SWIPE_TO_REPLY(SettingsPage.CHATS),
    DOUBLE_TAP_TO_REPLY(SettingsPage.CHATS),
    SHOW_MESSAGE_REACTIONS(SettingsPage.CHATS),
    REDUCED_STICKERS(SettingsPage.CHATS),
    TRANSLATION(SettingsPage.CHATS),

    NO_BACKGROUND_NOTE(SettingsPage.GHOST),
    GHOST_ONLINE(SettingsPage.GHOST),
    GHOST_TYPING(SettingsPage.GHOST),
    GHOST_READS(SettingsPage.GHOST),
    GHOST_STORIES(SettingsPage.GHOST),
    PROTOCOL_NOTE(SettingsPage.GHOST),
    ANTI_RECALL(SettingsPage.GHOST),
    DELETED_MESSAGES(SettingsPage.GHOST),
    MESSAGE_FILTERS(SettingsPage.GHOST),
    ACTIVITY_LOG(SettingsPage.GHOST),

    PLUGINS(SettingsPage.PLUGINS),

    BACKUP(SettingsPage.DATA),
    BACKUP_SAVE(SettingsPage.DATA),
    RESTORE(SettingsPage.DATA),
    MEDIA_CACHE(SettingsPage.DATA),
    DOWNLOADS(SettingsPage.DATA),
    DIAGNOSTICS(SettingsPage.DATA),
    ;

    companion object {
        fun forPage(page: SettingsPage): List<SettingsEntry> =
            entries.filter { it.page == page }
    }
}

object SettingsCatalog {

    /** Subpages in the order shown by the catalog. */
    val pages: List<SettingsPage> = SettingsPage.entries.filter { it != SettingsPage.CATALOG }

    fun entries(page: SettingsPage): List<SettingsEntry> = SettingsEntry.forPage(page)
}

/** Localized label of a section, shared by the catalog, the top bar and search. */
internal fun SettingsPage.sectionTitle(strings: UiStrings): String = when (this) {
    SettingsPage.CATALOG -> strings.settingsTitle
    SettingsPage.GENERAL -> strings.settingsSectionGeneral
    SettingsPage.APPEARANCE -> strings.settingsSectionAppearance
    SettingsPage.CHATS -> strings.settingsSectionChats
    SettingsPage.GHOST -> strings.settingsSectionGhost
    SettingsPage.PLUGINS -> strings.settingsSectionPlugins
    SettingsPage.DATA -> strings.settingsSectionData
}

object SettingsNavigation {

    /**
     * Where the back action goes. `null` means the catalog itself is showing,
     * so the caller should leave the settings route.
     */
    fun back(page: SettingsPage): SettingsPage? =
        if (page == SettingsPage.CATALOG) null else SettingsPage.CATALOG

    /** The drawer opens the catalog, while its Ghost shortcut opens the Ghost subpage. */
    fun fromDrawer(ghost: Boolean): SettingsPage =
        if (ghost) SettingsPage.GHOST else SettingsPage.CATALOG

    /**
     * Bottom-tab entry: arriving from another screen must reset to the catalog,
     * while a repeated tap on the Settings tab keeps the section already open.
     * `null` means "leave the current section as it is".
     */
    fun fromTab(currentlyOnSettings: Boolean): SettingsPage? =
        if (currentlyOnSettings) null else SettingsPage.CATALOG
}
