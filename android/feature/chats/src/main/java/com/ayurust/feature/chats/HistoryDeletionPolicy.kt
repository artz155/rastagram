package com.ayurust.feature.chats

import com.ayurust.data.model.Message

/**
 * Pure decisions behind "clear history up to this message".
 *
 * The action deletes every message with `id <= maxId` for the account, so it
 * only makes sense for real server messages: optimistic rows (negative ids,
 * still being sent) and locally kept recalled rows have nothing to delete on
 * the server.
 */
object HistoryDeletionPolicy {

    fun canDeleteUntil(message: Message): Boolean = message.id > 0 && !message.deleted
}
