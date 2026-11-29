package com.ayurust.app.security

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ayurust.app.fonts.CustomFontStore
import com.ayurust.feature.chats.ChatRowSwipePolicy
import com.ayurust.feature.chats.ChatSwipeAction
import com.ayurust.feature.chats.GestureAction
import com.ayurust.feature.chats.GesturePolicy
import com.ayurust.feature.chats.GestureSettings
import com.ayurust.feature.chats.SwipeDirection
import java.io.File
import java.io.IOException

/**
 * App-wide light/dark preference. "System" is the default; the other values are
 * stored in SharedPreferences and observed by the Compose root so the whole
 * window (including the lock screen) switches immediately.
 */
class Appearance(context: Context) {

    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    var mode: Mode by mutableStateOf(read())
        private set

    /**
     * Active import of a Telegram `.attheme`, or null for the built-in palette.
     * Setting it switches the whole app to the file's colours; disabling drops
     * only the import, so the previously selected mode, accent and wallpaper
     * come back exactly as they were.
     */
    var importedTheme: com.ayurust.app.security.ImportedTheme? by
        mutableStateOf(com.ayurust.app.security.ThemeImportStore.load(context))
        private set

    /** Chat/interface text multiplier; 1.0 is the default and 0.8..1.4 is supported. */
    var textScale: Float by mutableStateOf(readTextScale())
        private set

    /** True while the platform typeface is used; false keeps [customFontPath]. */
    var useSystemFonts: Boolean by mutableStateOf(readUseSystemFonts())
        private set

    /**
     * Private copy of the picked interface font. Only a canonical path inside
     * `filesDir/fonts` is ever exposed; a stale or tampered value reads as null.
     */
    var customFontPath: String? by mutableStateOf(readCustomFontPath())
        private set

    /** Provider name of the active font, shown in Settings. */
    var customFontName: String? by mutableStateOf(readCustomFontName())
        private set

    /**
     * Bumped whenever the private copy is replaced, so the theme reloads the
     * typeface even though the file path stays `app.ttf`.
     */
    var customFontVersion: Int by mutableStateOf(0)
        private set

    init {
        // A stale custom-font flag with no readable file must not hide the
        // system font from Settings; the missing copy is already treated as null.
        if (!useSystemFonts && customFontPath == null) {
            useSystemFonts = true
            prefs.edit().putBoolean(KEY_USE_SYSTEM_FONTS, true).apply()
        }
    }

    /** Quick pin/mute swipes on chat rows. Off restores swiping between folders. */
    var chatSwipeActions: Boolean by mutableStateOf(prefs.getBoolean(KEY_CHAT_SWIPE, true))
        private set

    /**
     * Action of a rightward swipe on a chat row. Missing keys keep the behaviour
     * from before the setting existed: right pinned, left muted. The stored
     * name is resolved through [ChatRowSwipePolicy], so an unknown value after a
     * downgrade or a hand-edited backup falls back to that default.
     */
    var chatSwipeRightAction: ChatSwipeAction by mutableStateOf(
        ChatRowSwipePolicy.action(
            SwipeDirection.RIGHT,
            prefs.getString(KEY_CHAT_SWIPE_RIGHT_ACTION, null),
        ),
    )
        private set

    /** Action of a leftward swipe on a chat row. */
    var chatSwipeLeftAction: ChatSwipeAction by mutableStateOf(
        ChatRowSwipePolicy.action(
            SwipeDirection.LEFT,
            prefs.getString(KEY_CHAT_SWIPE_LEFT_ACTION, null),
        ),
    )
        private set

    /** Accent palette for bubbles, links and selected controls. */
    var accent: com.ayurust.ui.theme.AyuAccent by mutableStateOf(readAccent())
        private set

    /** Built-in conversation background; ignored while an imported theme is active. */
    var wallpaper: com.ayurust.ui.components.WallpaperStyle by mutableStateOf(readWallpaper())
        private set

    /** Embedded wallpaper of the active import, drawn behind the messages. */
    val importedWallpaperPath: String?
        get() = importedTheme?.wallpaperFile?.absolutePath

    /** Wallpaper blur radius in dp, 0..25; 0 leaves the background unchanged. */
    var wallpaperBlur: Int by mutableStateOf(readWallpaperBlur())
        private set

    /** Black scrim over the wallpaper in percent, 0..80; 0 disables dimming. */
    var wallpaperDim: Int by mutableStateOf(readWallpaperDim())
        private set

    /** Story rings and the publish button above the chat list. */
    var showStories: Boolean by mutableStateOf(prefs.getBoolean(KEY_SHOW_STORIES, true))
        private set

    /** Unread badges on folder tabs. Never changes the unread state itself. */
    var showFolderCounters: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_FOLDER_COUNTERS, true),
    )
        private set

    /** Centers the normal chat-list title; the search field keeps its layout. */
    var centerChatTitle: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_CENTER_CHAT_TITLE, false),
    )
        private set

    /** Prefixes folder tabs with the server-provided emoji. */
    var showFolderIcons: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_FOLDER_ICONS, true),
    )
        private set

    /** Text-style folder tabs with an underline on the active one. */
    var underlineActiveFolder: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_UNDERLINE_ACTIVE_FOLDER, false),
    )
        private set

    /** Folder tab label: emoji, title, or both. Titles remain the default. */
    var folderTabMode: com.ayurust.ui.components.FolderTabMode by
        mutableStateOf(readFolderTabMode())
        private set

    /** Which unread chats folder badges count. Defaults to the server totals. */
    var folderCounterMode: com.ayurust.ui.components.FolderCounterMode by
        mutableStateOf(readFolderCounterMode())
        private set

    /** Removes the "All chats" tab; without folders the plain list is kept. */
    var hideAllChatsTab: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_HIDE_ALL_CHATS_TAB, false),
    )
        private set

    /** Hides the archive row in the chat list; the More menu still opens it. */
    var hideArchiveFromChatList: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_HIDE_ARCHIVE_ROW, false),
    )
        private set

    /** Swipes never unarchive an archived chat; other swipes keep working. */
    var blockArchiveUnarchiveSwipe: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_BLOCK_ARCHIVE_SWIPE, false),
    )
        private set

    /** Removes the new-message FAB; the More menu still starts a chat. */
    var hideNewMessageFab: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_HIDE_NEW_MESSAGE_FAB, false),
    )
        private set

    /** Shows the Ghost Mode shortcut in the side drawer. */
    var showGhostShortcut: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_GHOST_SHORTCUT, true),
    )
        private set

    /** Shows the archive action in the side drawer; the More menu route is independent. */
    var showArchiveShortcut: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_ARCHIVE_SHORTCUT, true),
    )
        private set

    /** Uses rounded squares for chat-list avatars; every other avatar stays a circle. */
    var roundedChatAvatars: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_ROUNDED_CHAT_AVATARS, false),
    )
        private set

    /** Shows the bottom navigation bar; routes and back handling are unchanged. */
    var bottomNavigation: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_BOTTOM_NAVIGATION, true),
    )
        private set

    /** Reaction chips under ordinary bubbles and albums; reaction actions are unchanged. */
    var showMessageReactions: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_SHOW_MESSAGE_REACTIONS, true),
    )
        private set

    /**
     * Ordered emoji of the quick-reaction picker. The stored comma-separated
     * value is validated on every read; anything malformed falls back to the
     * original built-in set in [com.ayurust.feature.chats.ReactionPalette].
     */
    var quickReactions: List<String> by mutableStateOf(
        com.ayurust.feature.chats.ReactionPalette.parse(
            prefs.getString(KEY_QUICK_REACTIONS, null),
        ),
    )
        private set

    /** Flatter corners for ordinary text bubbles only; media keeps the default shape. */
    var lessRoundedTextBubbles: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_LESS_ROUNDED_TEXT_BUBBLES, false),
    )
        private set

    /** Reduces only AyuRust's own transitions; the system animator setting still wins. */
    var reduceAyuMotion: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_REDUCE_AYU_MOTION, false),
    )
        private set

    /** Skips AyuRust screen and element transitions; the system animator setting still wins. */
    var quickTransitions: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_QUICK_TRANSITIONS, false),
    )
        private set

    /** Dismisses the keyboard while the message list is scrolled towards older history. */
    var hideKeyboardOnScroll: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_HIDE_KEYBOARD_ON_SCROLL, false),
    )
        private set

    /**
     * Shows the compact Markdown toolbar in the composer. Sending then parses
     * the markers into Telegram formatting entities.
     */
    var markdownCompose: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_MARKDOWN_COMPOSE, false),
    )
        private set

    /** Right-swipe to reply on ordinary messages; list swipes are separate. */
    var swipeToReply: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_SWIPE_TO_REPLY, true),
    )
        private set

    /** Shows the chat search magnifier in the top bar; the handler is unchanged. */
    var searchInTopBar: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_SEARCH_IN_TOP_BAR, true),
    )
        private set

    /** Double-tap to reply on plain text bubbles; independent of swipe-to-reply. */
    var doubleTapToReply: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_DOUBLE_TAP_TO_REPLY, false),
    )
        private set

    /**
     * Configurable replacement for [doubleTapToReply]. While its key is absent
     * the policy migrates the legacy switch, so an upgrade keeps the previous
     * behaviour until the user picks something explicitly.
     */
    var doubleTapAction: GestureAction by mutableStateOf(
        GesturePolicy.doubleTapAction(gestureSettings()),
    )
        private set

    /** Configurable right-swipe action; REPLY while the legacy switch is on. */
    var swipeRightAction: GestureAction by mutableStateOf(
        GesturePolicy.swipeAction(SwipeDirection.RIGHT, gestureSettings()),
    )
        private set

    /** Configurable left-swipe action; NONE until the user explicitly enables it. */
    var swipeLeftAction: GestureAction by mutableStateOf(
        GesturePolicy.swipeAction(SwipeDirection.LEFT, gestureSettings()),
    )
        private set

    /** Smaller stickers in message bubbles; media and picker behaviour are unchanged. */
    var reducedStickers: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_REDUCED_STICKERS, false),
    )
        private set

    /** Tightens only the chat-list rows; every other list keeps its dimensions. */
    var compactChatRows: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_COMPACT_CHAT_ROWS, false),
    )
        private set

    /** Last-message and draft text in chat list rows. */
    var showChatPreviews: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_SHOW_CHAT_PREVIEWS, true),
    )
        private set

    /** Muting a chat from the list also moves it to the archive. */
    var archiveOnMute: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_ARCHIVE_ON_MUTE, false),
    )
        private set

    /** Unmuting an archived chat returns it to the main list. */
    var unarchiveOnUnmute: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_UNARCHIVE_ON_UNMUTE, false),
    )
        private set

    /** Opening a chat from the archive leaves it there; on by default. */
    var keepArchivedOnOpen: Boolean by mutableStateOf(
        prefs.getBoolean(KEY_KEEP_ARCHIVED_ON_OPEN, true),
    )
        private set

    fun updateAccent(value: com.ayurust.ui.theme.AyuAccent) {
        accent = value
        prefs.edit().putString(KEY_ACCENT, value.name).apply()
    }

    /** Switches the app to a freshly imported Telegram theme. */
    fun activateImportedTheme(value: com.ayurust.app.security.ImportedTheme) {
        importedTheme = value
    }

    /** Drops the import and restores the previously selected built-in palette. */
    fun disableImportedTheme() {
        com.ayurust.app.security.ThemeImportStore.disable(appContext)
        importedTheme = null
    }

    /** Re-reads the private copy after an import replaced it on disk. */
    fun refreshImportedTheme() {
        importedTheme = com.ayurust.app.security.ThemeImportStore.load(appContext)
    }

    fun updateWallpaper(value: com.ayurust.ui.components.WallpaperStyle) {
        wallpaper = value
        prefs.edit().putString(KEY_WALLPAPER, value.name).apply()
    }

    fun updateWallpaperBlur(value: Int) {
        wallpaperBlur = com.ayurust.ui.components.WallpaperEffectsPolicy
            .clampBlur(value.toFloat())
            .toInt()
        prefs.edit().putInt(KEY_WALLPAPER_BLUR, wallpaperBlur).apply()
    }

    fun updateWallpaperDim(value: Int) {
        wallpaperDim = com.ayurust.ui.components.WallpaperEffectsPolicy.clampDim(value)
        prefs.edit().putInt(KEY_WALLPAPER_DIM, wallpaperDim).apply()
    }

    fun updateShowStories(enabled: Boolean) {
        showStories = enabled
        prefs.edit().putBoolean(KEY_SHOW_STORIES, enabled).apply()
    }

    fun updateShowFolderCounters(enabled: Boolean) {
        showFolderCounters = enabled
        prefs.edit().putBoolean(KEY_FOLDER_COUNTERS, enabled).apply()
    }

    fun updateCenterChatTitle(enabled: Boolean) {
        centerChatTitle = enabled
        prefs.edit().putBoolean(KEY_CENTER_CHAT_TITLE, enabled).apply()
    }

    fun updateShowFolderIcons(enabled: Boolean) {
        showFolderIcons = enabled
        prefs.edit().putBoolean(KEY_FOLDER_ICONS, enabled).apply()
    }

    fun updateUnderlineActiveFolder(enabled: Boolean) {
        underlineActiveFolder = enabled
        prefs.edit().putBoolean(KEY_UNDERLINE_ACTIVE_FOLDER, enabled).apply()
    }

    fun updateFolderTabMode(value: com.ayurust.ui.components.FolderTabMode) {
        folderTabMode = value
        prefs.edit().putString(KEY_FOLDER_TAB_MODE, value.name).apply()
    }

    fun updateFolderCounterMode(value: com.ayurust.ui.components.FolderCounterMode) {
        folderCounterMode = value
        prefs.edit().putString(KEY_FOLDER_COUNTER_MODE, value.name).apply()
    }

    fun updateHideAllChatsTab(enabled: Boolean) {
        hideAllChatsTab = enabled
        prefs.edit().putBoolean(KEY_HIDE_ALL_CHATS_TAB, enabled).apply()
    }

    fun updateHideArchiveFromChatList(enabled: Boolean) {
        hideArchiveFromChatList = enabled
        prefs.edit().putBoolean(KEY_HIDE_ARCHIVE_ROW, enabled).apply()
    }

    fun updateBlockArchiveUnarchiveSwipe(enabled: Boolean) {
        blockArchiveUnarchiveSwipe = enabled
        prefs.edit().putBoolean(KEY_BLOCK_ARCHIVE_SWIPE, enabled).apply()
    }

    fun updateHideNewMessageFab(enabled: Boolean) {
        hideNewMessageFab = enabled
        prefs.edit().putBoolean(KEY_HIDE_NEW_MESSAGE_FAB, enabled).apply()
    }

    fun updateShowGhostShortcut(enabled: Boolean) {
        showGhostShortcut = enabled
        prefs.edit().putBoolean(KEY_GHOST_SHORTCUT, enabled).apply()
    }

    fun updateShowArchiveShortcut(enabled: Boolean) {
        showArchiveShortcut = enabled
        prefs.edit().putBoolean(KEY_ARCHIVE_SHORTCUT, enabled).apply()
    }

    fun updateRoundedChatAvatars(enabled: Boolean) {
        roundedChatAvatars = enabled
        prefs.edit().putBoolean(KEY_ROUNDED_CHAT_AVATARS, enabled).apply()
    }

    fun updateBottomNavigation(enabled: Boolean) {
        bottomNavigation = enabled
        prefs.edit().putBoolean(KEY_BOTTOM_NAVIGATION, enabled).apply()
    }

    fun updateShowMessageReactions(enabled: Boolean) {
        showMessageReactions = enabled
        prefs.edit().putBoolean(KEY_SHOW_MESSAGE_REACTIONS, enabled).apply()
    }

    /** Stores the picker palette after validating and de-duplicating it. */
    fun updateQuickReactions(values: List<String>) {
        quickReactions = com.ayurust.feature.chats.ReactionPalette.sanitize(values)
        prefs.edit()
            .putString(
                KEY_QUICK_REACTIONS,
                com.ayurust.feature.chats.ReactionPalette.serialize(quickReactions),
            )
            .apply()
    }

    fun updateLessRoundedTextBubbles(enabled: Boolean) {
        lessRoundedTextBubbles = enabled
        prefs.edit().putBoolean(KEY_LESS_ROUNDED_TEXT_BUBBLES, enabled).apply()
    }

    fun updateReduceAyuMotion(enabled: Boolean) {
        reduceAyuMotion = enabled
        prefs.edit().putBoolean(KEY_REDUCE_AYU_MOTION, enabled).apply()
    }

    fun updateQuickTransitions(enabled: Boolean) {
        quickTransitions = enabled
        prefs.edit().putBoolean(KEY_QUICK_TRANSITIONS, enabled).apply()
    }

    fun updateHideKeyboardOnScroll(enabled: Boolean) {
        hideKeyboardOnScroll = enabled
        prefs.edit().putBoolean(KEY_HIDE_KEYBOARD_ON_SCROLL, enabled).apply()
    }

    fun updateMarkdownCompose(enabled: Boolean) {
        markdownCompose = enabled
        prefs.edit().putBoolean(KEY_MARKDOWN_COMPOSE, enabled).apply()
    }

    /** Restores only the Theme and display group, leaving every other setting alone. */
    fun resetThemeAndDisplay() {
        updateMode(Mode.SYSTEM)
        updateTextScale(DEFAULT_TEXT_SCALE)
        updateAccent(com.ayurust.ui.theme.AyuAccent.RED)
        updateWallpaper(com.ayurust.ui.components.WallpaperStyle.PATTERN)
        updateWallpaperBlur(0)
        updateWallpaperDim(0)
        updateReduceAyuMotion(false)
    }

    fun updateSwipeToReply(enabled: Boolean) {
        swipeToReply = enabled
        swipeRightAction = if (enabled) GestureAction.REPLY else GestureAction.NONE
        prefs.edit()
            .putBoolean(KEY_SWIPE_TO_REPLY, enabled)
            .putString(KEY_SWIPE_RIGHT_ACTION, swipeRightAction.name)
            .apply()
    }

    /** Keeps the legacy switch in sync so both controls show the same state. */
    fun updateSwipeRightAction(value: GestureAction) {
        val action = when (value) {
            GestureAction.REPLY, GestureAction.PIN -> value
            else -> GestureAction.NONE
        }
        swipeRightAction = action
        swipeToReply = action == GestureAction.REPLY
        prefs.edit()
            .putString(KEY_SWIPE_RIGHT_ACTION, action.name)
            .putBoolean(KEY_SWIPE_TO_REPLY, swipeToReply)
            .apply()
    }

    fun updateSwipeLeftAction(value: GestureAction) {
        val action = when (value) {
            GestureAction.REPLY, GestureAction.PIN -> value
            else -> GestureAction.NONE
        }
        swipeLeftAction = action
        prefs.edit().putString(KEY_SWIPE_LEFT_ACTION, action.name).apply()
    }

    fun updateSearchInTopBar(enabled: Boolean) {
        searchInTopBar = enabled
        prefs.edit().putBoolean(KEY_SEARCH_IN_TOP_BAR, enabled).apply()
    }

    fun updateDoubleTapToReply(enabled: Boolean) {
        doubleTapToReply = enabled
        doubleTapAction = if (enabled) GestureAction.REPLY else GestureAction.NONE
        prefs.edit()
            .putBoolean(KEY_DOUBLE_TAP_TO_REPLY, enabled)
            .putString(KEY_DOUBLE_TAP_ACTION, doubleTapAction.name)
            .apply()
    }

    /** Keeps the legacy switch in sync so both controls show the same state. */
    fun updateDoubleTapAction(value: GestureAction) {
        val action = when (value) {
            GestureAction.REPLY, GestureAction.REACTION -> value
            else -> GestureAction.NONE
        }
        doubleTapAction = action
        doubleTapToReply = action == GestureAction.REPLY
        prefs.edit()
            .putString(KEY_DOUBLE_TAP_ACTION, action.name)
            .putBoolean(KEY_DOUBLE_TAP_TO_REPLY, doubleTapToReply)
            .apply()
    }

    fun updateReducedStickers(enabled: Boolean) {
        reducedStickers = enabled
        prefs.edit().putBoolean(KEY_REDUCED_STICKERS, enabled).apply()
    }

    fun updateCompactChatRows(enabled: Boolean) {
        compactChatRows = enabled
        prefs.edit().putBoolean(KEY_COMPACT_CHAT_ROWS, enabled).apply()
    }

    fun updateShowChatPreviews(enabled: Boolean) {
        showChatPreviews = enabled
        prefs.edit().putBoolean(KEY_SHOW_CHAT_PREVIEWS, enabled).apply()
    }

    fun updateArchiveOnMute(enabled: Boolean) {
        archiveOnMute = enabled
        prefs.edit().putBoolean(KEY_ARCHIVE_ON_MUTE, enabled).apply()
    }

    fun updateUnarchiveOnUnmute(enabled: Boolean) {
        unarchiveOnUnmute = enabled
        prefs.edit().putBoolean(KEY_UNARCHIVE_ON_UNMUTE, enabled).apply()
    }

    fun updateKeepArchivedOnOpen(enabled: Boolean) {
        keepArchivedOnOpen = enabled
        prefs.edit().putBoolean(KEY_KEEP_ARCHIVED_ON_OPEN, enabled).apply()
    }

    /** Explicit theme choice; keeps the existing [KEY_MODE] storage contract. */
    fun updateMode(value: Mode) {
        mode = value
        prefs.edit().putString(KEY_MODE, value.name).apply()
    }

    fun updateChatSwipeActions(enabled: Boolean) {
        chatSwipeActions = enabled
        prefs.edit().putBoolean(KEY_CHAT_SWIPE, enabled).apply()
    }

    fun updateChatSwipeRightAction(value: ChatSwipeAction) {
        chatSwipeRightAction = value
        prefs.edit().putString(KEY_CHAT_SWIPE_RIGHT_ACTION, value.name).apply()
    }

    fun updateChatSwipeLeftAction(value: ChatSwipeAction) {
        chatSwipeLeftAction = value
        prefs.edit().putString(KEY_CHAT_SWIPE_LEFT_ACTION, value.name).apply()
    }

    fun cycle() {
        mode = when (mode) {
            Mode.SYSTEM -> Mode.LIGHT
            Mode.LIGHT -> Mode.DARK
            Mode.DARK -> Mode.SYSTEM
        }
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    fun updateTextScale(value: Float) {
        textScale = value.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)
        prefs.edit().putFloat(KEY_TEXT_SCALE, textScale).apply()
    }

    /**
     * Activates a font already imported into `filesDir/fonts`. Returns false and
     * keeps the current appearance when [path] is outside that directory.
     */
    fun applyCustomFont(path: String, displayName: String? = null): Boolean {
        if (!CustomFontStore.isUsableFont(appContext.filesDir, path)) return false
        val canonical = try {
            File(path).canonicalPath
        } catch (_: IOException) {
            return false
        }
        customFontPath = canonical
        customFontName = CustomFontStore.displayNameFor(displayName, File(canonical).name)
        useSystemFonts = false
        customFontVersion += 1
        prefs.edit()
            .putBoolean(KEY_USE_SYSTEM_FONTS, false)
            .putString(KEY_CUSTOM_FONT_PATH, canonical)
            .putString(KEY_CUSTOM_FONT_NAME, customFontName)
            .apply()
        return true
    }

    /** Returns to the platform font and removes the private copy. */
    fun clearCustomFont() {
        customFontPath = null
        customFontName = null
        customFontVersion += 1
        useSystemFonts = true
        prefs.edit()
            .putBoolean(KEY_USE_SYSTEM_FONTS, true)
            .remove(KEY_CUSTOM_FONT_PATH)
            .remove(KEY_CUSTOM_FONT_NAME)
            .apply()
        CustomFontStore.delete(appContext.filesDir)
    }

    /** Name shown in Settings, or null while the platform font is active. */
    val activeCustomFontName: String?
        get() = if (useSystemFonts) {
            null
        } else {
            customFontName ?: customFontPath?.let { File(it).name }
        }

    /** True when the theme should be dark; [systemDark] comes from the OS. */
    fun isDark(systemDark: Boolean): Boolean = when (mode) {
        Mode.SYSTEM -> systemDark
        Mode.LIGHT -> false
        Mode.DARK -> true
    }

    private fun gestureSettings(): GestureSettings = GestureSettings(
        doubleTapAction = prefs.getString(KEY_DOUBLE_TAP_ACTION, null),
        swipeRightAction = prefs.getString(KEY_SWIPE_RIGHT_ACTION, null),
        swipeLeftAction = prefs.getString(KEY_SWIPE_LEFT_ACTION, null),
        legacyDoubleTapToReply = prefs.getBoolean(KEY_DOUBLE_TAP_TO_REPLY, false),
        legacySwipeToReply = prefs.getBoolean(KEY_SWIPE_TO_REPLY, true),
    )

    private fun read(): Mode = prefs.getString(KEY_MODE, null)
        ?.let { stored -> Mode.entries.firstOrNull { it.name == stored } }
        ?: Mode.SYSTEM

    private fun readTextScale(): Float =
        prefs.getFloat(KEY_TEXT_SCALE, DEFAULT_TEXT_SCALE)
            .coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)

    private fun readUseSystemFonts(): Boolean =
        prefs.getBoolean(KEY_USE_SYSTEM_FONTS, true)

    private fun readCustomFontPath(): String? {
        val stored = prefs.getString(KEY_CUSTOM_FONT_PATH, null) ?: return null
        if (!CustomFontStore.isUsableFont(appContext.filesDir, stored)) return null
        return try {
            File(stored).canonicalPath
        } catch (_: IOException) {
            null
        }
    }

    private fun readCustomFontName(): String? =
        prefs.getString(KEY_CUSTOM_FONT_NAME, null)
            ?.let { stored -> CustomFontStore.displayNameFor(stored, CustomFontStore.FILE_NAME) }

    private fun readAccent(): com.ayurust.ui.theme.AyuAccent =
        prefs.getString(KEY_ACCENT, null)
            ?.let { stored ->
                com.ayurust.ui.theme.AyuAccent.entries.firstOrNull { it.name == stored }
            }
            ?: com.ayurust.ui.theme.AyuAccent.RED

    private fun readWallpaper(): com.ayurust.ui.components.WallpaperStyle =
        prefs.getString(KEY_WALLPAPER, null)
            ?.let { stored ->
                com.ayurust.ui.components.WallpaperStyle.entries.firstOrNull { it.name == stored }
            }
            ?: com.ayurust.ui.components.WallpaperStyle.PATTERN

    private fun readWallpaperBlur(): Int =
        com.ayurust.ui.components.WallpaperEffectsPolicy
            .clampBlur(prefs.getInt(KEY_WALLPAPER_BLUR, 0).toFloat())
            .toInt()

    private fun readWallpaperDim(): Int =
        com.ayurust.ui.components.WallpaperEffectsPolicy
            .clampDim(prefs.getInt(KEY_WALLPAPER_DIM, 0))

    private fun readFolderTabMode(): com.ayurust.ui.components.FolderTabMode =
        prefs.getString(KEY_FOLDER_TAB_MODE, null)
            ?.let { stored ->
                com.ayurust.ui.components.FolderTabMode.entries.firstOrNull { it.name == stored }
            }
            ?: com.ayurust.ui.components.FolderTabMode.ICONS_AND_TITLES

    private fun readFolderCounterMode(): com.ayurust.ui.components.FolderCounterMode =
        prefs.getString(KEY_FOLDER_COUNTER_MODE, null)
            ?.let { stored ->
                com.ayurust.ui.components.FolderCounterMode.entries.firstOrNull { it.name == stored }
            }
            ?: com.ayurust.ui.components.FolderCounterMode.ALL_UNREAD

    enum class Mode { SYSTEM, LIGHT, DARK }

    private companion object {
        const val KEY_MODE = "theme_mode"
        const val KEY_TEXT_SCALE = "text_scale"
        const val KEY_USE_SYSTEM_FONTS = "use_system_fonts"
        const val KEY_CUSTOM_FONT_PATH = "custom_font_path"
        const val KEY_CUSTOM_FONT_NAME = "custom_font_name"
        const val KEY_CHAT_SWIPE = "chat_swipe_actions"
        const val KEY_CHAT_SWIPE_RIGHT_ACTION = "chat_swipe_right_action"
        const val KEY_CHAT_SWIPE_LEFT_ACTION = "chat_swipe_left_action"
        const val KEY_ACCENT = "accent_colour"
        const val KEY_WALLPAPER = "chat_wallpaper"
        const val KEY_WALLPAPER_BLUR = "chat_wallpaper_blur"
        const val KEY_WALLPAPER_DIM = "chat_wallpaper_dim"
        const val KEY_SHOW_STORIES = "show_stories"
        const val KEY_FOLDER_COUNTERS = "folder_counters"
        const val KEY_CENTER_CHAT_TITLE = "center_chat_title"
        const val KEY_FOLDER_ICONS = "folder_icons"
        const val KEY_UNDERLINE_ACTIVE_FOLDER = "underline_active_folder"
        const val KEY_FOLDER_TAB_MODE = "folder_tab_mode"
        const val KEY_FOLDER_COUNTER_MODE = "folder_counter_mode"
        const val KEY_HIDE_ALL_CHATS_TAB = "hide_all_chats_tab"
        const val KEY_HIDE_ARCHIVE_ROW = "hide_archive_row"
        const val KEY_BLOCK_ARCHIVE_SWIPE = "block_archive_unarchive_swipe"
        const val KEY_HIDE_NEW_MESSAGE_FAB = "hide_new_message_fab"
        const val KEY_GHOST_SHORTCUT = "ghost_shortcut"
        const val KEY_ARCHIVE_SHORTCUT = "archive_shortcut"
        const val KEY_ROUNDED_CHAT_AVATARS = "rounded_chat_avatars"
        const val KEY_BOTTOM_NAVIGATION = "bottom_navigation"
        const val KEY_SHOW_MESSAGE_REACTIONS = "show_message_reactions"
        const val KEY_QUICK_REACTIONS = "quick_reactions"
        const val KEY_LESS_ROUNDED_TEXT_BUBBLES = "less_rounded_text_bubbles"
        const val KEY_REDUCE_AYU_MOTION = "reduce_ayu_motion"
        const val KEY_QUICK_TRANSITIONS = "quick_transitions"
        const val KEY_HIDE_KEYBOARD_ON_SCROLL = "hide_keyboard_on_scroll"
        const val KEY_MARKDOWN_COMPOSE = "markdown_compose"
        const val KEY_SWIPE_TO_REPLY = "swipe_to_reply"
        const val KEY_SEARCH_IN_TOP_BAR = "search_in_top_bar"
        const val KEY_DOUBLE_TAP_TO_REPLY = "double_tap_to_reply"
        const val KEY_DOUBLE_TAP_ACTION = "gesture_double_tap_action"
        const val KEY_SWIPE_RIGHT_ACTION = "gesture_swipe_right_action"
        const val KEY_SWIPE_LEFT_ACTION = "gesture_swipe_left_action"
        const val KEY_REDUCED_STICKERS = "reduced_stickers"
        const val KEY_COMPACT_CHAT_ROWS = "compact_chat_rows"
        const val KEY_SHOW_CHAT_PREVIEWS = "show_chat_previews"
        const val KEY_ARCHIVE_ON_MUTE = "archive_on_mute"
        const val KEY_UNARCHIVE_ON_UNMUTE = "unarchive_on_unmute"
        const val KEY_KEEP_ARCHIVED_ON_OPEN = "keep_archived_on_open"
        const val DEFAULT_TEXT_SCALE = 1f
        const val MIN_TEXT_SCALE = 0.8f
        const val MAX_TEXT_SCALE = 1.4f
    }
}
