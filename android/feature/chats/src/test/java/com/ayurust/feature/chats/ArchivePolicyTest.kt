package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.repository.ChatListState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchivePolicyTest {

    private fun chat(
        id: Long,
        muted: Boolean = false,
        archived: Boolean = false,
        pinned: Boolean = false,
        lastMessageTs: Long = id,
    ) = Chat(
        id = id,
        kind = ChatKind.PRIVATE,
        title = "Chat $id",
        lastMessagePreview = "text",
        lastMessageTs = lastMessageTs,
        unreadCount = 0,
        pinned = pinned,
        muted = muted,
        archived = archived,
        avatarColor = 0,
    )

    private fun state(chats: List<Chat>, archived: Boolean = false) =
        ChatListState(chats = chats, archived = archived, loading = false)

    @Test
    fun archiveOnMuteOnlyFiresForANewMute() {
        assertTrue(
            ArchivePolicy.shouldArchiveOnMute(
                muted = true,
                archiveOnMute = true,
                archived = false,
            ),
        )
        assertFalse(
            "setting off",
            ArchivePolicy.shouldArchiveOnMute(
                muted = true,
                archiveOnMute = false,
                archived = false,
            ),
        )
        assertFalse(
            "already archived",
            ArchivePolicy.shouldArchiveOnMute(
                muted = true,
                archiveOnMute = true,
                archived = true,
            ),
        )
        assertFalse(
            "unmuting never archives",
            ArchivePolicy.shouldArchiveOnMute(
                muted = false,
                archiveOnMute = true,
                archived = false,
            ),
        )
    }

    @Test
    fun unarchiveOnUnmuteOnlyFiresForAnArchivedChat() {
        assertTrue(
            ArchivePolicy.shouldUnarchiveOnUnmute(
                muted = false,
                unarchiveOnUnmute = true,
                archived = true,
            ),
        )
        assertFalse(
            "setting off",
            ArchivePolicy.shouldUnarchiveOnUnmute(
                muted = false,
                unarchiveOnUnmute = false,
                archived = true,
            ),
        )
        assertFalse(
            "still muted",
            ArchivePolicy.shouldUnarchiveOnUnmute(
                muted = true,
                unarchiveOnUnmute = true,
                archived = true,
            ),
        )
        assertFalse(
            "ordinary chat",
            ArchivePolicy.shouldUnarchiveOnUnmute(
                muted = false,
                unarchiveOnUnmute = true,
                archived = false,
            ),
        )
    }

    @Test
    fun unarchiveOnOpenOnlyFiresWhenTheChatIsArchivedAndKeepingIsOff() {
        assertTrue(
            ArchivePolicy.shouldUnarchiveOnOpen(keepArchivedOnOpen = false, archived = true),
        )
        assertFalse(
            "default keeps the archive",
            ArchivePolicy.shouldUnarchiveOnOpen(keepArchivedOnOpen = true, archived = true),
        )
        assertFalse(
            "ordinary chat",
            ArchivePolicy.shouldUnarchiveOnOpen(keepArchivedOnOpen = false, archived = false),
        )
    }

    @Test
    fun noOverridesLeaveTheServerStateUntouched() {
        val base = state(listOf(chat(1L), chat(2L)))
        assertSame(
            base,
            ArchivePolicy.applyLocalOverrides(base, emptyMap(), emptyMap()),
        )
    }

    @Test
    fun mainFolderHidesLocallyArchivedChatsAndKeepsTheOrder() {
        val first = chat(1L)
        val hidden = chat(2L)
        val third = chat(3L)
        val base = state(listOf(first, hidden, third))

        val result = ArchivePolicy.applyLocalOverrides(
            base = base,
            locallyArchived = mapOf(hidden.id to hidden),
            locallyUnarchived = emptyMap(),
        )

        assertEquals(listOf(1L, 3L), result.chats.map { it.id })
        assertEquals(first, result.chats[0])
        assertEquals(third, result.chats[1])
        assertFalse(result.archived)
    }

    @Test
    fun archiveFolderAddsLocallyArchivedChatsWithTheArchiveMark() {
        val remote = chat(9L, archived = true)
        val local = chat(2L, muted = true)
        val base = state(listOf(remote), archived = true)

        val result = ArchivePolicy.applyLocalOverrides(
            base = base,
            locallyArchived = mapOf(local.id to local),
            locallyUnarchived = emptyMap(),
        )

        assertEquals(listOf(9L, 2L), result.chats.map { it.id })
        assertTrue(result.chats.first { it.id == 2L }.archived)
        assertTrue(result.chats.first { it.id == 2L }.muted)
        assertTrue(result.archived)
    }

    @Test
    fun unarchivedServerChatLeavesTheArchiveAndAppearsInTheMainFolder() {
        val remote = chat(5L, archived = true)
        val archive = state(listOf(remote), archived = true)

        val withoutRemote = ArchivePolicy.applyLocalOverrides(
            base = archive,
            locallyArchived = emptyMap(),
            locallyUnarchived = mapOf(remote.id to remote),
        )
        assertTrue(withoutRemote.chats.isEmpty())

        val main = state(listOf(chat(1L)))
        val restored = ArchivePolicy.applyLocalOverrides(
            base = main,
            locallyArchived = emptyMap(),
            locallyUnarchived = mapOf(remote.id to remote),
        )
        assertEquals(listOf(5L, 1L), restored.chats.map { it.id })
        assertFalse(restored.chats.first { it.id == 5L }.archived)
    }

    @Test
    fun locallyArchivedSnapshotIsInsertedByRecency() {
        val fresh = chat(4L, muted = true, lastMessageTs = 99L)
        val base = state(listOf(chat(1L, lastMessageTs = 10L)), archived = true)

        // The archive folder never receives the server row, so the snapshot is
        // used and placed by the same order the repository applies.
        val result = ArchivePolicy.applyLocalOverrides(
            base = base,
            locallyArchived = mapOf(fresh.id to fresh),
            locallyUnarchived = emptyMap(),
        )
        assertEquals(listOf(4L, 1L), result.chats.map { it.id })
        assertEquals(99L, result.chats.first().lastMessageTs)
        assertTrue(result.chats.first().archived)
    }

    @Test
    fun pinnedLocalArchiveStaysAboveOrdinaryChats() {
        val pinned = chat(7L, pinned = true, lastMessageTs = 1L)
        val base = state(listOf(chat(1L, lastMessageTs = 50L)), archived = true)

        val result = ArchivePolicy.applyLocalOverrides(
            base = base,
            locallyArchived = mapOf(pinned.id to pinned),
            locallyUnarchived = emptyMap(),
        )
        assertEquals(listOf(7L, 1L), result.chats.map { it.id })
    }

    @Test
    fun localArchiveRowNeverDuplicatesAServerRow() {
        val remote = chat(3L, archived = true, lastMessageTs = 5L)
        val local = chat(3L, muted = true, lastMessageTs = 5L)
        val base = state(listOf(remote), archived = true)

        val result = ArchivePolicy.applyLocalOverrides(
            base = base,
            locallyArchived = mapOf(local.id to local),
            locallyUnarchived = emptyMap(),
        )
        assertEquals(listOf(3L), result.chats.map { it.id })
        // The server row wins over the older snapshot, so muting and previews
        // stay as fresh as the last sync.
        assertEquals(remote, result.chats.single())
    }
}
