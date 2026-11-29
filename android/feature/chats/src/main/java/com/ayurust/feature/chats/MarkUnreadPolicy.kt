package com.ayurust.feature.chats

import com.ayurust.data.model.ChatKind

/**
 * Pure rules for the chat-list "Mark as unread" action.
 *
 * Telegram stores this as a dialog flag (`messages.markDialogUnread`), so it
 * only applies to real dialogs:
 * - Saved messages and secret chats are not server dialogs, so the call has no
 *   valid peer and the item is hidden.
 * - A row that already has unread messages is left alone: the action would be a
 *   no-op and the existing badge already says "unread".
 *
 * The chat that is currently open is deliberately not excluded. Opening a chat
 * marks it read locally and on the server, so by the time the user long-presses
 * it in the list it is read again; suppressing the item based on navigation
 * history would only block a legitimate action after coming back.
 */
object MarkUnreadPolicy {

    fun canMarkUnread(kind: ChatKind, unreadCount: Int): Boolean = when (kind) {
        ChatKind.PRIVATE, ChatKind.GROUP, ChatKind.CHANNEL -> unreadCount == 0
        ChatKind.SAVED_MESSAGES, ChatKind.SECRET -> false
    }
}
