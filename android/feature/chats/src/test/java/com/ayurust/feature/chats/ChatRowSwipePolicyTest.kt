package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRowSwipePolicyTest {

    private fun chat(id: Long = 1L, archived: Boolean = false) = Chat(
        id = id,
        kind = ChatKind.PRIVATE,
        title = "Chat $id",
        lastMessagePreview = "text",
        lastMessageTs = 0L,
        unreadCount = 0,
        pinned = false,
        muted = false,
        archived = archived,
        avatarColor = 0,
        folderIds = emptyList(),
    )

    @Test
    fun defaultsKeepTheBehaviourFromBeforeTheSetting() {
        assertEquals(ChatSwipeAction.PIN, ChatRowSwipePolicy.defaultRight)
        assertEquals(ChatSwipeAction.MUTE, ChatRowSwipePolicy.defaultLeft)
        assertEquals(
            ChatSwipeAction.PIN,
            ChatRowSwipePolicy.action(SwipeDirection.RIGHT, stored = null),
        )
        assertEquals(
            ChatSwipeAction.MUTE,
            ChatRowSwipePolicy.action(SwipeDirection.LEFT, stored = null),
        )
    }

    @Test
    fun everyConfiguredActionRoundTrips() {
        ChatSwipeAction.entries.forEach { action ->
            assertEquals(
                action,
                ChatRowSwipePolicy.action(SwipeDirection.RIGHT, stored = action.name),
            )
            assertEquals(
                action,
                ChatRowSwipePolicy.action(SwipeDirection.LEFT, stored = action.name),
            )
        }
    }

    @Test
    fun unknownStoredValueFallsBackToTheDefault() {
        assertEquals(
            ChatSwipeAction.PIN,
            ChatRowSwipePolicy.action(SwipeDirection.RIGHT, stored = "ARCHIVED"),
        )
        assertEquals(
            ChatSwipeAction.MUTE,
            ChatRowSwipePolicy.action(SwipeDirection.LEFT, stored = ""),
        )
        assertEquals(
            ChatSwipeAction.PIN,
            ChatRowSwipePolicy.action(SwipeDirection.RIGHT, stored = "pin"),
        )
    }

    @Test
    fun ltrKeepsRightOnTheStartEdge() {
        assertEquals(
            ChatSwipeSlot.START_TO_END,
            ChatRowSwipePolicy.slot(SwipeDirection.RIGHT, rtl = false),
        )
        assertEquals(
            ChatSwipeSlot.END_TO_START,
            ChatRowSwipePolicy.slot(SwipeDirection.LEFT, rtl = false),
        )
        assertEquals(
            ChatSwipeAction.PIN,
            ChatRowSwipePolicy.actionForSlot(
                ChatSwipeSlot.START_TO_END,
                rtl = false,
                right = ChatSwipeAction.PIN,
                left = ChatSwipeAction.MUTE,
            ),
        )
        assertEquals(
            ChatSwipeAction.MUTE,
            ChatRowSwipePolicy.actionForSlot(
                ChatSwipeSlot.END_TO_START,
                rtl = false,
                right = ChatSwipeAction.PIN,
                left = ChatSwipeAction.MUTE,
            ),
        )
    }

    @Test
    fun rtlMirrorsTheConfiguredDirections() {
        assertEquals(
            ChatSwipeSlot.END_TO_START,
            ChatRowSwipePolicy.slot(SwipeDirection.RIGHT, rtl = true),
        )
        assertEquals(
            ChatSwipeSlot.START_TO_END,
            ChatRowSwipePolicy.slot(SwipeDirection.LEFT, rtl = true),
        )
        // The action follows the user's "right", not the physical start edge.
        assertEquals(
            ChatSwipeAction.DELETE,
            ChatRowSwipePolicy.actionForSlot(
                ChatSwipeSlot.END_TO_START,
                rtl = true,
                right = ChatSwipeAction.DELETE,
                left = ChatSwipeAction.ARCHIVE,
            ),
        )
        assertEquals(
            ChatSwipeAction.ARCHIVE,
            ChatRowSwipePolicy.actionForSlot(
                ChatSwipeSlot.START_TO_END,
                rtl = true,
                right = ChatSwipeAction.DELETE,
                left = ChatSwipeAction.ARCHIVE,
            ),
        )
    }

    @Test
    fun slotAndActionForSlotAreConsistentInBothDirections() {
        listOf(false, true).forEach { rtl ->
            SwipeDirection.entries.forEach { direction ->
                val slot = ChatRowSwipePolicy.slot(direction, rtl)
                assertEquals(
                    ChatRowSwipePolicy.defaultAction(direction),
                    ChatRowSwipePolicy.actionForSlot(
                        slot,
                        rtl,
                        right = ChatSwipeAction.PIN,
                        left = ChatSwipeAction.MUTE,
                    ),
                )
            }
        }
    }

    @Test
    fun noneOnBothSidesNeedsNoSwipeContainer() {
        assertFalse(
            ChatRowSwipePolicy.hasAnyAction(ChatSwipeAction.NONE, ChatSwipeAction.NONE),
        )
        assertTrue(
            ChatRowSwipePolicy.hasAnyAction(ChatSwipeAction.NONE, ChatSwipeAction.MUTE),
        )
        assertTrue(
            ChatRowSwipePolicy.hasAnyAction(ChatSwipeAction.DELETE, ChatSwipeAction.NONE),
        )
    }

    @Test
    fun backupNamesAcceptEveryConfiguredAction() {
        assertEquals(
            setOf("NONE", "ARCHIVE", "MUTE", "PIN", "DELETE"),
            ChatRowSwipePolicy.backupNames,
        )
        ChatRowSwipePolicy.backupNames.forEach { name ->
            assertEquals(
                ChatSwipeAction.valueOf(name),
                ChatRowSwipePolicy.action(SwipeDirection.RIGHT, stored = name),
            )
        }
    }

    @Test
    fun blockUnarchiveOnlyDropsArchiveOnArchivedRows() {
        assertEquals(
            ChatSwipeAction.NONE,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.ARCHIVE,
                chat(archived = true),
                blockArchiveUnarchiveSwipe = true,
            ),
        )
        assertEquals(
            ChatSwipeAction.ARCHIVE,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.ARCHIVE,
                chat(archived = true),
                blockArchiveUnarchiveSwipe = false,
            ),
        )
        assertEquals(
            ChatSwipeAction.ARCHIVE,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.ARCHIVE,
                chat(archived = false),
                blockArchiveUnarchiveSwipe = true,
            ),
        )
        assertEquals(
            ChatSwipeAction.DELETE,
            ChatRowSwipePolicy.allowed(
                ChatSwipeAction.DELETE,
                chat(archived = true),
                blockArchiveUnarchiveSwipe = true,
            ),
        )
    }
}
