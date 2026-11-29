package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.Folder
import com.ayurust.ui.components.FolderCounterMode
import com.ayurust.ui.components.FolderTabMode
import com.ayurust.ui.components.rendersIcon
import com.ayurust.ui.components.rendersTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatListAppearancePolicyTest {

    private fun chat(
        id: Long,
        unread: Int = 0,
        muted: Boolean = false,
        archived: Boolean = false,
        folderIds: List<Long> = emptyList(),
    ) = Chat(
        id = id,
        kind = ChatKind.PRIVATE,
        title = "Chat $id",
        lastMessagePreview = "text",
        lastMessageTs = 0L,
        unreadCount = unread,
        pinned = false,
        muted = muted,
        archived = archived,
        avatarColor = 0,
        folderIds = folderIds,
    )

    private fun folder(id: Long, unread: Int = 0) = Folder(
        id = id,
        title = "Folder $id",
        emoticon = null,
        unreadCount = unread,
    )

    @Test
    fun allChatsPageLeadsUnlessTheTabIsHidden() {
        val folders = listOf(folder(1L), folder(2L))

        assertEquals(listOf(null, 1L, 2L), FolderTabPolicy.pages(folders, hideAllChatsTab = false))
        assertEquals(listOf(1L, 2L), FolderTabPolicy.pages(folders, hideAllChatsTab = true))
    }

    @Test
    fun hidingAllChatsWithoutFoldersKeepsThePlainListPage() {
        assertEquals(
            listOf<Long?>(null),
            FolderTabPolicy.pages(emptyList(), hideAllChatsTab = true),
        )
        assertEquals(
            listOf<Long?>(null),
            FolderTabPolicy.pages(emptyList(), hideAllChatsTab = false),
        )
    }

    @Test
    fun legacyIconsSwitchForcesTitles() {
        assertEquals(
            FolderTabMode.ICONS_AND_TITLES,
            FolderTabPolicy.effectiveMode(FolderTabMode.ICONS_AND_TITLES, iconsAllowed = true),
        )
        assertEquals(
            FolderTabMode.TITLES,
            FolderTabPolicy.effectiveMode(FolderTabMode.ICONS_AND_TITLES, iconsAllowed = false),
        )
        assertEquals(
            FolderTabMode.TITLES,
            FolderTabPolicy.effectiveMode(FolderTabMode.TITLES, iconsAllowed = true),
        )
        assertEquals(
            FolderTabMode.ICONS,
            FolderTabPolicy.effectiveMode(FolderTabMode.ICONS, iconsAllowed = true),
        )
        assertEquals(
            FolderTabMode.TITLES,
            FolderTabPolicy.effectiveMode(FolderTabMode.ICONS, iconsAllowed = false),
        )
    }

    @Test
    fun tabModesChooseEmojiTitleOrBothAndFallBackWithoutEmoji() {
        assertTrue(FolderTabMode.ICONS.rendersIcon("🔥"))
        assertFalse(FolderTabMode.ICONS.rendersTitle("🔥"))
        assertFalse(FolderTabMode.ICONS.rendersIcon(null))
        assertTrue(FolderTabMode.ICONS.rendersTitle(null))

        assertFalse(FolderTabMode.TITLES.rendersIcon("🔥"))
        assertTrue(FolderTabMode.TITLES.rendersTitle("🔥"))

        assertTrue(FolderTabMode.ICONS_AND_TITLES.rendersIcon("🔥"))
        assertTrue(FolderTabMode.ICONS_AND_TITLES.rendersTitle("🔥"))
        assertFalse(FolderTabMode.ICONS_AND_TITLES.rendersIcon(null))
        assertTrue(FolderTabMode.ICONS_AND_TITLES.rendersTitle(null))
    }

    @Test
    fun allUnreadModeUsesTheServerTotal() {
        val chats = listOf(chat(1L, unread = 3, folderIds = listOf(7L)))
        assertEquals(
            12,
            FilterCountersPolicy.count(FolderCounterMode.ALL_UNREAD, 12, 7L, chats),
        )
        assertEquals(
            0,
            FilterCountersPolicy.count(FolderCounterMode.ALL_UNREAD, -4, 7L, chats),
        )
    }

    @Test
    fun hiddenModeNeverShowsACounter() {
        val chats = listOf(chat(1L, unread = 3, folderIds = listOf(7L)))
        assertEquals(
            0,
            FilterCountersPolicy.count(FolderCounterMode.HIDDEN, 12, 7L, chats),
        )
    }

    @Test
    fun unmutedModeCountsOnlyUnreadUnmutedChatsOfThatFolder() {
        val chats = listOf(
            chat(1L, unread = 3, folderIds = listOf(7L)),
            chat(2L, unread = 5, muted = true, folderIds = listOf(7L)),
            chat(3L, unread = 0, folderIds = listOf(7L)),
            chat(4L, unread = 9, folderIds = listOf(8L)),
            chat(5L, unread = 2),
        )

        assertEquals(
            1,
            FilterCountersPolicy.count(FolderCounterMode.UNMUTED_ONLY, 12, 7L, chats),
        )
        assertEquals(
            1,
            FilterCountersPolicy.count(FolderCounterMode.UNMUTED_ONLY, 9, 8L, chats),
        )
    }

    @Test
    fun unmutedModeDoesNotInventNumbersBeforeChatsLoad() {
        // Only the server aggregate is known: no loaded chat belongs to the
        // folder, so the badge stays at zero instead of guessing.
        assertEquals(
            0,
            FilterCountersPolicy.count(FolderCounterMode.UNMUTED_ONLY, 12, 7L, emptyList()),
        )
    }

    @Test
    fun archiveRowRespectsBothTheShortcutAndTheNewSwitch() {
        assertTrue(ArchiveVisibilityPolicy.showsArchiveRow(shortcutVisible = true, hideFromChatList = false))
        assertFalse(ArchiveVisibilityPolicy.showsArchiveRow(shortcutVisible = true, hideFromChatList = true))
        assertFalse(ArchiveVisibilityPolicy.showsArchiveRow(shortcutVisible = false, hideFromChatList = false))
        assertFalse(ArchiveVisibilityPolicy.showsArchiveRow(shortcutVisible = false, hideFromChatList = true))
    }

    @Test
    fun swipeUnarchiveBlockOnlyDropsTheArchiveActionOnArchivedRows() {
        val archived = chat(1L, archived = true)
        val ordinary = chat(2L)

        assertEquals(
            ChatSwipeAction.ARCHIVE,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.ARCHIVE,
                ordinary,
                blockArchiveUnarchiveSwipe = true,
            ),
        )
        assertEquals(
            ChatSwipeAction.NONE,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.ARCHIVE,
                archived,
                blockArchiveUnarchiveSwipe = true,
            ),
        )
        assertEquals(
            ChatSwipeAction.ARCHIVE,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.ARCHIVE,
                archived,
                blockArchiveUnarchiveSwipe = false,
            ),
        )
        // Every other action stays available on archived rows.
        assertEquals(
            ChatSwipeAction.MUTE,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.MUTE,
                archived,
                blockArchiveUnarchiveSwipe = true,
            ),
        )
        assertEquals(
            ChatSwipeAction.PIN,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.PIN,
                archived,
                blockArchiveUnarchiveSwipe = true,
            ),
        )
    }
}
