package com.ayurust.app.ui

import com.ayurust.data.model.ChatKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Author labels are limited to conversation groups, never private or broadcast chats. */
class GroupSenderPolicyTest {

    @Test
    fun onlyGroupChatsShowAuthorNames() {
        assertTrue(shouldShowSenderNames(ChatKind.GROUP))
        assertFalse(shouldShowSenderNames(ChatKind.PRIVATE))
        assertFalse(shouldShowSenderNames(ChatKind.CHANNEL))
        assertFalse(shouldShowSenderNames(ChatKind.SAVED_MESSAGES))
        assertFalse(shouldShowSenderNames(ChatKind.SECRET))
        assertFalse(shouldShowSenderNames(null))
    }
}
