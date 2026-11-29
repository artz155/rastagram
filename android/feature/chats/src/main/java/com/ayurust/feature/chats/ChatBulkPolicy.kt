package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind

/** Action a selection of chats can run from the bulk bar. */
enum class ChatBulkAction { DELETE, ARCHIVE, UNARCHIVE }

/**
 * Pure decisions behind multi-select on the chat list.
 *
 * Saved Messages is the one dialog Telegram does not let a client delete or
 * archive, so every bulk action filters it out. The rules live here, away from
 * Compose and the repository, so the selection bar and the ViewModel agree on
 * what is allowed and a mixed selection never sends a call the server rejects.
 */
object ChatBulkPolicy {

    /** Upper bound of one selection; a long list must not become a mass action. */
    const val MAX_SELECTION = 100

    /** Saved Messages is the account's own storage, not a real dialog. */
    fun canDelete(chat: Chat): Boolean = chat.kind != ChatKind.SAVED_MESSAGES

    /** Same restriction as delete: the server has no archive folder entry for it. */
    fun canArchive(chat: Chat): Boolean = chat.kind != ChatKind.SAVED_MESSAGES

    /** True when the bar may offer "Delete" for the whole selection. */
    fun allCanDelete(chats: Collection<Chat>): Boolean =
        chats.isNotEmpty() && chats.all(::canDelete)

    /** True when the bar may offer "Archive"/"Unarchive" for the whole selection. */
    fun allCanArchive(chats: Collection<Chat>): Boolean =
        chats.isNotEmpty() && chats.all(::canArchive)

    /** Chats the ViewModel is allowed to delete; defensive filter for callers. */
    fun eligibleForDelete(chats: Collection<Chat>): List<Chat> = chats.filter(::canDelete)

    /** Chats the ViewModel is allowed to archive or unarchive. */
    fun eligibleForArchive(chats: Collection<Chat>): List<Chat> = chats.filter(::canArchive)

    /**
     * Direction of the archive button. A mixed selection archives, which is the
     * predictable default: only a selection that is wholly archived gets the
     * "Unarchive" action.
     */
    fun archiveAction(chats: Collection<Chat>): ChatBulkAction =
        if (chats.isNotEmpty() && chats.all { it.archived }) {
            ChatBulkAction.UNARCHIVE
        } else {
            ChatBulkAction.ARCHIVE
        }

    /**
     * Adds or removes [chatId] without exceeding [limit]. Returning the same set
     * when the cap is reached keeps Compose state stable and makes double taps
     * harmless.
     */
    fun toggleSelection(
        selected: Set<Long>,
        chatId: Long,
        limit: Int = MAX_SELECTION,
    ): Set<Long> {
        if (chatId in selected) return selected - chatId
        val cap = limit.coerceAtLeast(0)
        return if (selected.size >= cap) selected else selected + chatId
    }

    /** True when no further chat can be added to the selection. */
    fun atSelectionLimit(selected: Set<Long>, limit: Int = MAX_SELECTION): Boolean =
        selected.size >= limit.coerceAtLeast(0)

    /**
     * One notice for a partially failed batch, or `null` when everything
     * succeeded. The screen shows it as a toast; the successful rows are
     * already removed by the repository and failed rows stay in place.
     */
    fun failureNotice(failed: Int, action: ChatBulkAction): String? {
        if (failed <= 0) return null
        val chats = if (failed == 1) "1 chat" else "$failed chats"
        return when (action) {
            ChatBulkAction.DELETE -> "Could not delete $chats"
            ChatBulkAction.ARCHIVE -> "Could not archive $chats"
            ChatBulkAction.UNARCHIVE -> "Could not unarchive $chats"
        }
    }
}
