package com.ayurust.app.ui

import com.ayurust.data.model.ChatKind
import com.ayurust.data.model.UserProfile

/**
 * What the peer-profile screen offers for [UserProfile] and the chat it was
 * opened from. Kept out of Compose so the visibility rules stay testable on the
 * JVM: the screen only renders what this decides.
 */
data class ProfileActions(
    /** `@name` shown in the profile rows and copied on tap. */
    val username: String?,
    /** Phone shown in the profile rows and copied on tap. */
    val phone: String?,
    val isBot: Boolean,
    val isChannel: Boolean,
    /** "Message" action: opens the private conversation. */
    val canMessage: Boolean,
    /** "Block"/"Unblock" action, backed by `setBlocked`. */
    val canBlock: Boolean,
    /** Payload of the system share sheet; null hides "Share contact". */
    val share: ProfileShare?,
    /** Inline shared-media block under the bio. */
    val showSharedMedia: Boolean,
    /** Add/delete contact row; bots are not address-book contacts. */
    val showContactAction: Boolean,
)

/** Text handed to `ACTION_SEND` by the "Share contact" action. */
data class ProfileShare(val subject: String, val text: String)

/**
 * Actions of the peer profile. [chatId] is the dialog id the screen was opened
 * with (zero when only the profile model is known), [kind] its chat kind when
 * the chat list has already loaded that row.
 *
 * A channel cannot be messaged, blocked or browsed for shared media from this
 * screen, so those actions are hidden for it instead of failing server-side.
 */
fun profileActions(
    profile: UserProfile,
    chatId: Long,
    kind: ChatKind?,
): ProfileActions {
    val channel = kind == ChatKind.CHANNEL
    val bot = isBotUsername(profile.username)
    val knownChat = chatId != 0L
    return ProfileActions(
        username = profileUsernameHandle(profile.username),
        phone = profilePhoneNumber(profile.phone),
        isBot = bot,
        isChannel = channel,
        canMessage = knownChat && !channel,
        canBlock = knownChat && !channel,
        share = profileShare(profile),
        showSharedMedia = knownChat && !channel,
        showContactAction = knownChat && (!bot || profile.isContact),
    )
}

/**
 * Formatted handle for the profile rows: trimmed, exactly one leading `@`.
 * Null when the account hides its username or has none.
 */
fun profileUsernameHandle(raw: String?): String? =
    profileUsernameSlug(raw)?.let { "@$it" }

/** Username without the `@`, as used to build a `t.me` link. */
fun profileUsernameSlug(raw: String?): String? =
    raw?.trim()?.trimStart('@')?.trim()?.takeIf { it.isNotEmpty() }

/** Phone exactly as the server returned it, or null when it is hidden. */
fun profilePhoneNumber(raw: String?): String? =
    raw?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Telegram reserves the `bot` username suffix for bot accounts, so the public
 * username alone identifies a bot: `UserProfile` carries no bot flag.
 */
fun isBotUsername(raw: String?): Boolean =
    profileUsernameSlug(raw)?.endsWith("bot", ignoreCase = true) == true

/**
 * Text of the "Share contact" action: the `t.me` link when the account has a
 * public username, the phone number otherwise. Null when neither is known, so
 * the action is hidden rather than sharing a bare name.
 */
fun profileShare(profile: UserProfile): ProfileShare? {
    val name = profile.name.trim()
    val slug = profileUsernameSlug(profile.username)
    val phone = profilePhoneNumber(profile.phone)
    val body = when {
        slug != null -> joinShareBody(name, "https://t.me/$slug")
        phone != null -> joinShareBody(name, phone)
        else -> return null
    }
    return ProfileShare(subject = name.ifEmpty { body }, text = body)
}

private fun joinShareBody(name: String, detail: String): String =
    if (name.isEmpty()) detail else "$name\n$detail"
