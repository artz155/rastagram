package com.ayurust.app.ui

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Message
import com.ayurust.ui.components.formatByteSize
import com.ayurust.ui.strings.UiStrings

/**
 * Tabs of the shared-media block in chat info. [filter] is the exact kind
 * accepted by `TelegramRepository.searchMedia` (and the Rust `search_media`).
 */
enum class SharedMediaTab(val filter: String) {
    MEDIA("photo_video"),
    FILES("file"),
    VOICE("voice"),
    LINKS("link"),
    MUSIC("music"),
}

/** Localized chip label of [tab]. */
fun sharedMediaTitle(tab: SharedMediaTab, strings: UiStrings): String = when (tab) {
    SharedMediaTab.MEDIA -> strings.sharedMediaMedia
    SharedMediaTab.FILES -> strings.files
    SharedMediaTab.VOICE -> strings.voice
    SharedMediaTab.LINKS -> strings.links
    SharedMediaTab.MUSIC -> strings.music
}

/** Reverse lookup used by tests and callers that only have a repository kind. */
fun sharedMediaTab(filter: String): SharedMediaTab? =
    SharedMediaTab.entries.firstOrNull { it.filter == filter }

/**
 * Search results may repeat a message id across pages and contain rows the UI
 * cannot open. Keep the first occurrence of every positive id, in server order.
 */
fun cleanSharedMedia(messages: List<Message>): List<Message> =
    messages.filter { it.id > 0L }.distinctBy { it.id }

private const val TITLE_LIMIT = 96

/**
 * One-line label for a list row: the document name when present, then the
 * first non-blank line of the caption/text, then a generic kind label.
 */
fun sharedMediaRowTitle(message: Message, strings: UiStrings): String {
    val fileName = message.media?.fileName?.trim().orEmpty()
    val text = message.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    val candidate = fileName.ifEmpty { text }.ifEmpty {
        when (message.media?.kind) {
            MediaKind.VOICE -> strings.voice
            MediaKind.AUDIO -> strings.music
            MediaKind.DOCUMENT -> strings.files
            else -> strings.sharedMedia
        }
    }
    return if (candidate.length > TITLE_LIMIT) {
        candidate.take(TITLE_LIMIT).trimEnd() + "…"
    } else {
        candidate
    }
}

/**
 * Secondary row line: byte size and the already formatted date, separated the
 * same way Telegram does (`1.5 MB · 3 Mar`). Empty parts are skipped.
 */
fun sharedMediaRowSubtitle(message: Message, dateLabel: String): String {
    val parts = buildList {
        val size = message.media?.sizeBytes ?: 0L
        if (size > 0L) add(formatByteSize(size))
        val date = dateLabel.trim()
        if (date.isNotEmpty()) add(date)
    }
    return parts.joinToString(" · ")
}
