package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.repository.ChatListState

/**
 * Pure decisions behind the archive settings of the chat list.
 *
 * The bridge exposes no per-chat archive call yet, so the chat list keeps the
 * overrides locally: an archived chat disappears from the main folder and is
 * drawn in the archive folder until the app restarts. Nothing is sent to
 * Telegram and the server-side archive state is never touched.
 */
object ArchivePolicy {

    /** Muting an ordinary chat also moves it to the archive. */
    fun shouldArchiveOnMute(
        muted: Boolean,
        archiveOnMute: Boolean,
        archived: Boolean,
    ): Boolean = muted && archiveOnMute && !archived

    /** Restoring the sound of an archived chat brings it back to the main list. */
    fun shouldUnarchiveOnUnmute(
        muted: Boolean,
        unarchiveOnUnmute: Boolean,
        archived: Boolean,
    ): Boolean = !muted && unarchiveOnUnmute && archived

    /** Opening an archived chat drops the mark unless the setting keeps it. */
    fun shouldUnarchiveOnOpen(
        keepArchivedOnOpen: Boolean,
        archived: Boolean,
    ): Boolean = !keepArchivedOnOpen && archived

    /**
     * Folds the local overrides into [base]. In the main folder locally archived
     * chats are hidden; in the archive folder they are added, and chats that were
     * unarchived locally are dropped from the server list. Without overrides the
     * state is returned untouched, keeping the server order exactly as loaded.
     */
    fun applyLocalOverrides(
        base: ChatListState,
        locallyArchived: Map<Long, Chat>,
        locallyUnarchived: Map<Long, Chat>,
    ): ChatListState {
        if (locallyArchived.isEmpty() && locallyUnarchived.isEmpty()) return base
        val byId = base.chats.associateBy { it.id }
        return if (base.archived) {
            val kept = base.chats.filter { it.id !in locallyUnarchived }
            val added = locallyArchived
                .filterKeys { it !in locallyUnarchived }
                .map { (id, chat) -> (byId[id] ?: chat).copy(archived = true) }
            base.copy(chats = merge(kept, added))
        } else {
            val kept = base.chats.filter { it.id !in locallyArchived }
            val added = locallyUnarchived
                .filterKeys { it !in locallyArchived }
                .map { (id, chat) -> (byId[id] ?: chat).copy(archived = false) }
            base.copy(chats = merge(kept, added))
        }
    }

    /** Same order the repository uses after a pin change. */
    private val chatOrder = compareByDescending<Chat> { it.pinned }
        .thenByDescending { it.lastMessageTs }
        .thenByDescending { it.lastMessageId }
        .thenByDescending { it.id }

    private fun merge(base: List<Chat>, extra: List<Chat>): List<Chat> {
        if (extra.isEmpty()) return base
        val result = base.toMutableList()
        for (chat in extra) {
            val existing = result.indexOfFirst { it.id == chat.id }
            if (existing >= 0) {
                // The server row is fresher than any snapshot; only the local
                // archive decision is applied to it.
                result[existing] = result[existing].copy(archived = chat.archived)
            } else {
                val index = result.indexOfFirst { chatOrder.compare(it, chat) > 0 }
                result.add(if (index < 0) result.size else index, chat)
            }
        }
        return result
    }
}
