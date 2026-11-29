package com.ayurust.feature.chats

import com.ayurust.data.model.Chat
import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.Message

/**
 * Shareable t.me link for a message.
 *
 * Telegram only publishes message links for public chats (through the username)
 * and for private supergroups/channels (through the internal id in `t.me/c`).
 * Saved messages, one-to-one chats without a username and secret chats have no
 * addressable link, so they return `null` and the UI hides "Copy link".
 */
object MessageLink {
    /** Supergroup/channel ids are `-100` followed by the internal id. */
    private const val SUPERGROUP_ID_OFFSET = 1_000_000_000_000L

    fun forMessage(chat: Chat, message: Message, username: String? = null): String? =
        forMessage(
            chatId = chat.id,
            messageId = message.id,
            username = username,
            kind = chat.kind,
        )

    /**
     * Id-based overload for screens that know the dialog id but not the whole
     * [Chat]. When [kind] is `null` the id alone decides whether a `t.me/c`
     * link exists; a username still takes precedence.
     */
    fun forMessage(
        chatId: Long,
        messageId: Long,
        username: String? = null,
        kind: ChatKind? = null,
    ): String? {
        if (messageId <= 0L) return null
        if (kind == ChatKind.SAVED_MESSAGES) return null

        val name = username?.trim()?.removePrefix("@")?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null && kind != ChatKind.SECRET) {
            return "https://t.me/$name/$messageId"
        }

        // Without a username only supergroups and channels are addressable.
        val addressable = kind == null || kind == ChatKind.GROUP || kind == ChatKind.CHANNEL
        if (!addressable) return null
        if (chatId >= -SUPERGROUP_ID_OFFSET) return null

        val internalId = -chatId - SUPERGROUP_ID_OFFSET
        if (internalId <= 0L) return null
        return "https://t.me/c/$internalId/$messageId"
    }
}
