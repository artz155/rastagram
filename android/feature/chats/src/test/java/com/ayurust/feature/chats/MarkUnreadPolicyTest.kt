package com.ayurust.feature.chats

import com.ayurust.data.model.ChatKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure rules of the "Mark as unread" item. The network half is covered by the
 * ViewModel test with a fake bridge.
 */
class MarkUnreadPolicyTest {

    @Test
    fun realDialogsWithoutUnreadCanBeMarked() {
        for (kind in listOf(ChatKind.PRIVATE, ChatKind.GROUP, ChatKind.CHANNEL)) {
            assertTrue("$kind should be markable", MarkUnreadPolicy.canMarkUnread(kind, 0))
        }
    }

    @Test
    fun anAlreadyUnreadDialogIsLeftAlone() {
        assertFalse(MarkUnreadPolicy.canMarkUnread(ChatKind.PRIVATE, 1))
        assertFalse(MarkUnreadPolicy.canMarkUnread(ChatKind.GROUP, 42))
    }

    @Test
    fun savedMessagesAndSecretChatsHaveNoDialogFlag() {
        for (kind in listOf(ChatKind.SAVED_MESSAGES, ChatKind.SECRET)) {
            assertFalse("$kind has no server dialog", MarkUnreadPolicy.canMarkUnread(kind, 0))
        }
    }
}
