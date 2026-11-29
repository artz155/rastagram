package com.ayurust.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline rules of the folder editor: no Compose, no native core. */
class FolderEditorValidationTest {

    private fun validate(
        id: Long = 0L,
        title: String = "Work",
        emoticon: String? = null,
        include: List<Long> = emptyList(),
        exclude: List<Long> = emptyList(),
    ): FolderDraftResult = FolderRules.validate(id, title, emoticon, include, exclude)

    @Test
    fun trimsTheNameAndDropsAnEmptyEmoticon() {
        val result = validate(title = "  Work  ", emoticon = "   ")
        assertTrue(result is FolderDraftResult.Valid)
        val draft = (result as FolderDraftResult.Valid).draft
        assertEquals("Work", draft.title)
        assertEquals(null, draft.emoticon)
    }

    @Test
    fun keepsAnEmoticonAndDeduplicatesPeersInOrder() {
        val result = validate(
            emoticon = " 💼 ",
            include = listOf(10L, 10L, 20L),
            exclude = listOf(-100L, -100L),
        )
        val draft = (result as FolderDraftResult.Valid).draft
        assertEquals("💼", draft.emoticon)
        assertEquals(listOf(10L, 20L), draft.includeIds)
        assertEquals(listOf(-100L), draft.excludeIds)
    }

    @Test
    fun rejectsAnEmptyOrOverlongName() {
        assertEquals(
            FolderDraftResult.Invalid(FolderValidationError.TITLE_LENGTH),
            validate(title = "   "),
        )
        assertTrue(validate(title = "я".repeat(FolderRules.MAX_TITLE_LENGTH)) is FolderDraftResult.Valid)
        assertEquals(
            FolderDraftResult.Invalid(FolderValidationError.TITLE_LENGTH),
            validate(title = "я".repeat(FolderRules.MAX_TITLE_LENGTH + 1)),
        )
    }

    @Test
    fun countsEmojiAsSingleCodePointsForTheEmoticonLimit() {
        assertTrue(validate(emoticon = "💼".repeat(FolderRules.MAX_EMOTICON_LENGTH)) is FolderDraftResult.Valid)
        assertEquals(
            FolderDraftResult.Invalid(FolderValidationError.EMOTICON_LENGTH),
            validate(emoticon = "💼".repeat(FolderRules.MAX_EMOTICON_LENGTH + 1)),
        )
    }

    @Test
    fun capsBothPeerListsAtOneHundred() {
        val atLimit = (1L..FolderRules.MAX_PEERS.toLong()).toList()
        assertTrue(validate(include = atLimit) is FolderDraftResult.Valid)
        assertEquals(
            FolderDraftResult.Invalid(FolderValidationError.TOO_MANY_INCLUDES),
            validate(include = atLimit + 1_000L),
        )
        assertTrue(validate(exclude = atLimit) is FolderDraftResult.Valid)
        assertEquals(
            FolderDraftResult.Invalid(FolderValidationError.TOO_MANY_EXCLUDES),
            validate(exclude = atLimit + 1_000L),
        )
    }

    @Test
    fun zeroMeansCreateAndTheReservedIdsAreRejected() {
        assertTrue(validate(id = 0L) is FolderDraftResult.Valid)
        assertTrue(validate(id = FolderRules.FIRST_FOLDER_ID) is FolderDraftResult.Valid)
        assertTrue(validate(id = FolderRules.LAST_FOLDER_ID) is FolderDraftResult.Valid)
        for (id in listOf(1L, -1L, FolderRules.LAST_FOLDER_ID + 1)) {
            assertEquals(
                FolderDraftResult.Invalid(FolderValidationError.RESERVED_ID),
                validate(id = id),
            )
            assertTrue(!FolderRules.isEditable(id))
        }
    }
}
