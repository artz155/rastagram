package com.ayurust.feature.chats

import com.ayurust.data.model.Message

/**
 * Resolves an incoming author for a bubble.
 *
 * The live participant snapshot wins because it reflects renames, then the name
 * the server sent with the message (kept in the local cache, so authors stay
 * visible offline), and only then the caller's localized fallback.
 */
internal fun incomingSenderLabel(
    names: Map<Long, String>,
    senderId: Long?,
    fallback: String,
    storedName: String? = null,
): String = names[senderId]?.takeIf { it.isNotBlank() }
    ?: storedName?.takeIf { it.isNotBlank() }
    ?: fallback

/**
 * Author label for a message, including supergroup posts made "on behalf of the
 * group": the server sends them with the group's own peer as the sender, so the
 * participant lookup cannot succeed. [Message.anonymousAdmin] comes from Rust;
 * the id comparison covers cached rows written before that flag existed.
 */
internal fun incomingAuthorLabel(
    names: Map<Long, String>,
    message: Message,
    fallback: String,
    anonymousLabel: String,
): String {
    val onBehalfOfChat = message.anonymousAdmin ||
        (message.senderId != null && message.senderId == message.chatId)
    if (onBehalfOfChat) return anonymousLabel
    return incomingSenderLabel(names, message.senderId, fallback, message.senderName)
}
