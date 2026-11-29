package com.ayurust.feature.chats.stories

/** Telegram's message limit, counted in Unicode code points. */
const val STORY_REPLY_MAX_CHARS = 4096

/**
 * Text of a story reply as it should be sent, or `null` when the draft holds
 * nothing but whitespace. Pure so the composer and its tests share one rule.
 */
fun storyReplyPayload(draft: String): String? =
    draft.trim().takeIf { it.isNotEmpty() }?.let(::clampStoryReply)

/**
 * Caps [draft] at [limit] code points. Code points (not UTF-16 units) are
 * counted so an emoji at the boundary is never cut in half.
 */
fun clampStoryReply(draft: String, limit: Int = STORY_REPLY_MAX_CHARS): String {
    if (limit <= 0) return ""
    if (draft.codePointCount(0, draft.length) <= limit) return draft
    return draft.substring(0, draft.offsetByCodePoints(0, limit))
}

/**
 * Whether the send button is active: there is something to send and no request
 * is already in flight for this story.
 */
fun canSendStoryReply(draft: String, sending: Boolean): Boolean =
    !sending && storyReplyPayload(draft) != null
