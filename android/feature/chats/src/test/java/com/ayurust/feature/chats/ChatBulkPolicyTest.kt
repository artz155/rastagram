package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rules of the chat-list multi-select: Saved Messages is excluded from both
 * bulk actions, a mixed archive selection archives, and the limit keeps the
 * selection set stable.
 */
class ChatBulkPolicyTest {

    private fun chat(
        id: Long,
        kind: ChatKind = ChatKind.PRIVATE,
        archived: Boolean = false,
    ) = Chat(
        id = id,
        kind = kind,
        title = "Chat $id",
        lastMessagePreview = "text",
        lastMessageTs = id,
        unreadCount = 0,
        pinned = false,
        muted = false,
        archived = archived,
        avatarColor = 0,
    )

    @Test
    fun savedMessagesCannotBeDeleted() {
        assertFalse(ChatBulkPolicy.canDelete(chat(7, ChatKind.SAVED_MESSAGES)))
    }

    @Test
    fun savedMessagesCannotBeArchived() {
        assertFalse(ChatBulkPolicy.canArchive(chat(7, ChatKind.SAVED_MESSAGES)))
    }

    @Test
    fun privateGroupsChannelsAndSecretChatsCanBeDeleted() {
        val allowed = listOf(
            ChatKind.PRIVATE,
            ChatKind.GROUP,
            ChatKind.CHANNEL,
            ChatKind.SECRET,
        )
        allowed.forEach { kind ->
            assertTrue("$kind must be deletable", ChatBulkPolicy.canDelete(chat(1, kind)))
        }
    }

    @Test
    fun privateGroupsChannelsAndSecretChatsCanBeArchived() {
        val allowed = listOf(
            ChatKind.PRIVATE,
            ChatKind.GROUP,
            ChatKind.CHANNEL,
            ChatKind.SECRET,
        )
        allowed.forEach { kind ->
            assertTrue("$kind must be archivable", ChatBulkPolicy.canArchive(chat(1, kind)))
        }
    }

    @Test
    fun aMixedSelectionWithSavedMessagesShowsNoDeleteAction() {
        val selected = listOf(
            chat(1, ChatKind.PRIVATE),
            chat(2, ChatKind.SAVED_MESSAGES),
        )
        assertFalse(ChatBulkPolicy.allCanDelete(selected))
        assertFalse(ChatBulkPolicy.allCanArchive(selected))
    }

    @Test
    fun anEmptySelectionOffersNoBulkAction() {
        assertFalse(ChatBulkPolicy.allCanDelete(emptyList()))
        assertFalse(ChatBulkPolicy.allCanArchive(emptyList()))
    }

    @Test
    fun anAllOrdinarySelectionOffersBothActions() {
        val selected = listOf(
            chat(1, ChatKind.PRIVATE),
            chat(2, ChatKind.GROUP),
            chat(3, ChatKind.CHANNEL),
        )
        assertTrue(ChatBulkPolicy.allCanDelete(selected))
        assertTrue(ChatBulkPolicy.allCanArchive(selected))
    }

    @Test
    fun aSelectionThatIsNotArchivedGetsTheArchiveAction() {
        assertEquals(
            ChatBulkAction.ARCHIVE,
            ChatBulkPolicy.archiveAction(listOf(chat(1), chat(2))),
        )
    }

    @Test
    fun aWhollyArchivedSelectionGetsTheUnarchiveAction() {
        assertEquals(
            ChatBulkAction.UNARCHIVE,
            ChatBulkPolicy.archiveAction(
                listOf(chat(1, archived = true), chat(2, archived = true)),
            ),
        )
    }

    @Test
    fun aMixedArchiveSelectionArchivesEverything() {
        assertEquals(
            ChatBulkAction.ARCHIVE,
            ChatBulkPolicy.archiveAction(
                listOf(chat(1, archived = true), chat(2, archived = false)),
            ),
        )
    }

    @Test
    fun anEmptySelectionFallsBackToArchiveInsteadOfUnarchive() {
        assertEquals(ChatBulkAction.ARCHIVE, ChatBulkPolicy.archiveAction(emptyList()))
    }

    @Test
    fun eligibleListsDropOnlySavedMessagesAndKeepOrder() {
        val selected = listOf(
            chat(3, ChatKind.GROUP),
            chat(1, ChatKind.SAVED_MESSAGES),
            chat(2, ChatKind.CHANNEL),
        )
        assertEquals(listOf(3L, 2L), ChatBulkPolicy.eligibleForDelete(selected).map { it.id })
        assertEquals(listOf(3L, 2L), ChatBulkPolicy.eligibleForArchive(selected).map { it.id })
    }

    @Test
    fun togglingAnUnselectedChatAddsIt() {
        assertEquals(
            setOf(4L),
            ChatBulkPolicy.toggleSelection(emptySet(), 4L, limit = 100),
        )
    }

    @Test
    fun togglingASelectedChatRemovesIt() {
        assertEquals(
            setOf(1L, 3L),
            ChatBulkPolicy.toggleSelection(setOf(1L, 2L, 3L), 2L, limit = 100),
        )
    }

    @Test
    fun theLimitStopsNewChatsFromBeingAdded() {
        val full = (1L..100L).toSet()
        assertEquals(full, ChatBulkPolicy.toggleSelection(full, 101L))
        assertTrue(ChatBulkPolicy.atSelectionLimit(full))
    }

    @Test
    fun anUnselectedChatCanStillBeRemovedAtTheLimit() {
        val full = (1L..100L).toSet()
        assertEquals(
            full - 50L,
            ChatBulkPolicy.toggleSelection(full, 50L),
        )
    }

    @Test
    fun aCustomLimitIsHonoured() {
        assertEquals(setOf(1L, 2L), ChatBulkPolicy.toggleSelection(setOf(1L, 2L), 3L, limit = 2))
        assertTrue(ChatBulkPolicy.atSelectionLimit(setOf(1L, 2L), limit = 2))
        assertFalse(ChatBulkPolicy.atSelectionLimit(setOf(1L), limit = 2))
    }

    @Test
    fun aNegativeOrZeroLimitBlocksEveryAdditionButNotRemoval() {
        assertEquals(emptySet<Long>(), ChatBulkPolicy.toggleSelection(emptySet(), 1L, limit = 0))
        assertEquals(
            emptySet<Long>(),
            ChatBulkPolicy.toggleSelection(setOf(1L), 1L, limit = 0),
        )
    }

    @Test
    fun noNoticeIsNeededWhenNothingFailed() {
        assertNull(ChatBulkPolicy.failureNotice(0, ChatBulkAction.DELETE))
        assertNull(ChatBulkPolicy.failureNotice(-1, ChatBulkAction.ARCHIVE))
    }

    @Test
    fun oneFailedDeleteUsesTheSingularForm() {
        assertEquals("Could not delete 1 chat", ChatBulkPolicy.failureNotice(1, ChatBulkAction.DELETE))
    }

    @Test
    fun severalFailedArchivesUseThePluralForm() {
        assertEquals(
            "Could not archive 3 chats",
            ChatBulkPolicy.failureNotice(3, ChatBulkAction.ARCHIVE),
        )
    }

    @Test
    fun failedUnarchivesNameTheirDirection() {
        assertEquals(
            "Could not unarchive 2 chats",
            ChatBulkPolicy.failureNotice(2, ChatBulkAction.UNARCHIVE),
        )
    }
}
