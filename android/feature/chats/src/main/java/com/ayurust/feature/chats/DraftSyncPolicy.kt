package com.ayurust.feature.chats

import com.ayurust.data.repository.ChatListState

/**
 * Pure rules behind the cloud draft sync (`messages.saveDraft` /
 * `messages.getAllDrafts`).
 *
 * Drafts are a convenience, never a delivery guarantee: the composer must keep
 * working while offline, so every rule here returns a decision and the caller
 * ignores a failed network call instead of reporting it to the UI.
 */
object DraftSyncPolicy {

    /** Wait for typing to pause this long before the server call. */
    const val DEBOUNCE_MS = 1_500L

    /** Telegram stores at most this many code points of a draft body. */
    const val MAX_CODE_POINTS = 4_096

    /**
     * Whether [text] should be uploaded to the server. The composer holds the
     * original message while an edit is open, so that state is never a draft,
     * and an unchanged body needs no request (which also keeps the first call
     * from rewriting a draft that was just restored from the server).
     */
    fun shouldSave(text: String, editing: Boolean, lastSaved: String?): Boolean =
        !editing && payload(text) != lastSaved

    /**
     * Whether a finished send or edit must also clear the cloud copy. Telegram
     * does not drop the draft itself, so a non-empty last saved body always
     * needs an explicit empty `messages.saveDraft`; edit flows force it because
     * the composer held a message rather than a draft.
     */
    fun shouldClearCloudDraft(lastSaved: String?, force: Boolean = false): Boolean =
        force || !lastSaved.isNullOrEmpty()

    /**
     * Body sent to Telegram: exactly what the user typed (no trimming) capped
     * at [MAX_CODE_POINTS] code points, so a paste cannot split a surrogate
     * pair. Clients limit the composer anyway; the cap is a safety net.
     */
    fun payload(text: String): String {
        if (text.codePointCount(0, text.length) <= MAX_CODE_POINTS) return text
        return text.substring(0, text.offsetByCodePoints(0, MAX_CODE_POINTS))
    }

    /**
     * Draft restored when a conversation opens. A local draft always wins; the
     * server copy is used only when the local one is missing or blank.
     */
    fun initialDraft(local: String?, server: String?): String? =
        local?.takeIf { it.isNotEmpty() } ?: server?.takeIf { it.isNotEmpty() }

    /**
     * Same choice as [initialDraft], but never replaces text the user already
     * typed while the server draft was loading. `null` means "leave the
     * composer alone".
     */
    fun restoredDraft(local: String?, server: String?, composer: String): String? {
        if (composer.isNotEmpty()) return null
        return initialDraft(local, server)
    }

    /**
     * Adds cloud drafts to the chat-list previews. Local drafts win over the
     * server copy, and chats without a draft keep their last message exactly
     * as the repository loaded it.
     */
    fun mergeDrafts(base: ChatListState, server: Map<Long, String>): ChatListState {
        if (server.isEmpty()) return base
        return base.copy(drafts = server + base.drafts)
    }
}
