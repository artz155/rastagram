package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.Folder
import com.ayurust.ui.components.FolderCounterMode
import com.ayurust.ui.components.FolderTabMode

/**
 * Pure decisions behind the chat-list appearance settings. The composables only
 * apply the results, so every rule here is testable on the JVM.
 */
object FolderTabPolicy {

    /**
     * The legacy "folder icons" switch still wins: with icons disabled the tabs
     * fall back to titles even when the configured mode asks for emoji.
     */
    fun effectiveMode(configured: FolderTabMode, iconsAllowed: Boolean): FolderTabMode =
        if (iconsAllowed) configured else FolderTabMode.TITLES

    /**
     * Pager pages for the folder strip. `null` is the "All chats" page. When the
     * All tab is hidden the pages start with the first folder; without folders
     * the single unfiltered page is kept, so the chat list stays a plain list
     * instead of an empty strip.
     */
    fun pages(folders: List<Folder>, hideAllChatsTab: Boolean): List<Long?> {
        val folderPages = folders.map { it.id }
        return if (hideAllChatsTab && folderPages.isNotEmpty()) {
            folderPages
        } else {
            listOf<Long?>(null) + folderPages
        }
    }
}

/**
 * Folder tab counters.
 *
 * [FolderCounterMode.UNMUTED_ONLY] can only count chats that are already loaded
 * into [com.ayurust.data.repository.ChatListState.chats]: the folder model
 * carries one aggregate unread number without a per-chat mute split, and the
 * bridge exposes no unmuted-only counter. A folder whose chats are not loaded
 * yet therefore shows 0 rather than a made-up number; the badge catches up as
 * the list pages in.
 */
object FilterCountersPolicy {

    fun count(
        mode: FolderCounterMode,
        serverUnread: Int,
        folderId: Long,
        chats: List<Chat>,
    ): Int = when (mode) {
        FolderCounterMode.ALL_UNREAD -> serverUnread.coerceAtLeast(0)
        FolderCounterMode.HIDDEN -> 0
        FolderCounterMode.UNMUTED_ONLY -> chats.count { chat ->
            chat.unreadCount > 0 && !chat.muted && folderId in chat.folderIds
        }
    }
}

object ArchiveVisibilityPolicy {

    /**
     * The archive row is drawn in the drawer only while the shortcut is enabled
     * and the user has not hidden the archive from the chat list. The More menu
     * entry that opens the archive is intentionally independent.
     */
    fun showsArchiveRow(shortcutVisible: Boolean, hideFromChatList: Boolean): Boolean =
        shortcutVisible && !hideFromChatList
}
