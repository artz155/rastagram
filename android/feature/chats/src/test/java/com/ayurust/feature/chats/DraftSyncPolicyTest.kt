package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.repository.ChatListState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftSyncPolicyTest {

    private fun chat(id: Long, preview: String = "last message") = Chat(
        id = id,
        kind = ChatKind.PRIVATE,
        title = "Chat $id",
        lastMessagePreview = preview,
        lastMessageTs = id,
        unreadCount = 0,
        pinned = false,
        muted = false,
        archived = false,
        avatarColor = 0,
    )

    @Test
    fun debounceSaveSkipsEditsAndUnchangedBodies() {
        assertTrue(
            "a changed draft is uploaded",
            DraftSyncPolicy.shouldSave("hello", editing = false, lastSaved = null),
        )
        assertFalse(
            "the server copy is already up to date",
            DraftSyncPolicy.shouldSave("hello", editing = false, lastSaved = "hello"),
        )
        assertFalse(
            "the composer holds a message being edited",
            DraftSyncPolicy.shouldSave("hello", editing = true, lastSaved = null),
        )
        assertTrue(
            "clearing the composer removes the cloud draft",
            DraftSyncPolicy.shouldSave("", editing = false, lastSaved = "hello"),
        )
        assertFalse(
            "an empty composer with no cloud draft needs no request",
            DraftSyncPolicy.shouldSave("", editing = false, lastSaved = ""),
        )
    }

    @Test
    fun debounceComparesTheCappedBody() {
        val long = "а".repeat(DraftSyncPolicy.MAX_CODE_POINTS + 40)
        assertFalse(
            "a body past the limit is already fully stored",
            DraftSyncPolicy.shouldSave(long, editing = false, lastSaved = DraftSyncPolicy.payload(long)),
        )
    }

    @Test
    fun payloadKeepsWhitespaceAndCapsCodePoints() {
        assertEquals("  hello \n", DraftSyncPolicy.payload("  hello \n"))
        assertEquals("", DraftSyncPolicy.payload(""))

        val capped = DraftSyncPolicy.payload("😀".repeat(DraftSyncPolicy.MAX_CODE_POINTS + 5))
        assertEquals(DraftSyncPolicy.MAX_CODE_POINTS, capped.codePointCount(0, capped.length))
        // A surrogate pair is never split: every unit still forms the emoji.
        assertEquals(DraftSyncPolicy.MAX_CODE_POINTS * 2, capped.length)
    }

    @Test
    fun localDraftWinsOverTheServerCopy() {
        assertEquals("local", DraftSyncPolicy.initialDraft("local", "server"))
        assertEquals("server", DraftSyncPolicy.initialDraft(null, "server"))
        assertEquals("server", DraftSyncPolicy.initialDraft("", "server"))
        assertEquals("local", DraftSyncPolicy.initialDraft("local", null))
        assertNull(DraftSyncPolicy.initialDraft(null, null))
        assertNull(DraftSyncPolicy.initialDraft("", ""))
    }

    @Test
    fun restoreNeverOverwritesTypedText() {
        assertNull(
            "the user already typed while drafts were loading",
            DraftSyncPolicy.restoredDraft("local", "server", composer = "typed"),
        )
        assertEquals(
            "an empty composer receives the draft",
            "server",
            DraftSyncPolicy.restoredDraft(null, "server", composer = ""),
        )
    }

    @Test
    fun mergeDraftsKeepsLocalTextAndLastMessage() {
        val plain = chat(1L, preview = "last message")
        val localDraft = chat(2L, preview = "old message")
        val base = ChatListState(
            chats = listOf(plain, localDraft),
            loading = false,
            drafts = mapOf(2L to "local"),
        )

        val merged = DraftSyncPolicy.mergeDrafts(
            base,
            mapOf(1L to "from another device", 2L to "stale server copy"),
        )

        assertEquals("from another device", merged.drafts[1L])
        assertEquals("local", merged.drafts[2L])
        // Rows and their last-message previews are untouched; only the draft
        // line changes in the renderer.
        assertSame(base.chats, merged.chats)
        assertEquals("last message", merged.chats[0].lastMessagePreview)
        assertEquals("old message", merged.chats[1].lastMessagePreview)
    }

    @Test
    fun mergeDraftsWithoutServerDataReturnsTheSameState() {
        val base = ChatListState(chats = listOf(chat(1L)), loading = false)
        assertSame(base, DraftSyncPolicy.mergeDrafts(base, emptyMap()))
    }

    @Test
    fun aSentBodyClearsTheCloudDraftButAnEmptyComposerDoesNot() {
        // Regression: Telegram keeps the last saveDraft body, so a sent message
        // must overwrite it with an empty draft. Otherwise the next launch
        // restores the sent text into the composer and the chat row shows
        // "Черновик: …" instead of the delivered message.
        assertTrue(DraftSyncPolicy.shouldClearCloudDraft("sent body"))
        assertTrue(DraftSyncPolicy.shouldClearCloudDraft("sent body", force = true))
        assertFalse(DraftSyncPolicy.shouldClearCloudDraft(null))
        assertFalse(DraftSyncPolicy.shouldClearCloudDraft(""))
        assertTrue(
            "an edit always clears whatever another device stored",
            DraftSyncPolicy.shouldClearCloudDraft(null, force = true),
        )
    }
}
