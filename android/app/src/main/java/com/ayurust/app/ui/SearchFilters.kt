package com.ayurust.app.ui

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MessageSearchHit
import com.ayurust.ui.strings.UiStrings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Message-type filter of the global search panel.
 *
 * [TEXT] is the complement of every media bucket: a plain message without an
 * attachment and without a link. [LINKS] matches any message whose text or
 * caption carries a URL, whatever its media kind.
 */
enum class SearchMediaFilter { ALL, TEXT, PHOTO, VIDEO, FILES, LINKS }

/**
 * How far back a hit must be dated. Windows are calendar based, end today and
 * include the whole first day: [DAY] is today, [WEEK] the last 7 days, [MONTH]
 * the last 30 days and [YEAR] the last 365 days.
 */
enum class SearchPeriod { ANY, DAY, WEEK, MONTH, YEAR }

/** Who wrote the hit. */
enum class SearchDirection { ALL, INCOMING, OUTGOING }

/**
 * One row of the search list.
 *
 * [MessageSearchHit] (the Rust/local search row and the Telegram hit alike) only
 * carries text, so the ViewModel enriches the rows it builds from Telegram
 * messages with their media kind and sender. Locally cached rows keep the
 * defaults, which means "unknown" and therefore never get filtered out by a
 * sender or media-type restriction they cannot satisfy.
 */
data class SearchResultItem(
    val hit: MessageSearchHit,
    val mediaKind: MediaKind? = null,
    val senderId: Long? = null,
    val senderName: String? = null,
    /** Text used by [apply]; defaults to the visible preview when no fuller text is known. */
    val text: String = hit.preview,
)

/** A sender offered by the sender filter of a group conversation. */
data class SearchSender(val id: Long, val name: String?)

/**
 * Selected search filters. [query] is an optional extra substring check: the
 * search screen leaves it empty because the repository already matches the full
 * message text and its own tokenisation, and re-checking a truncated preview
 * would drop legitimate hits.
 */
data class SearchFilter(
    val media: SearchMediaFilter = SearchMediaFilter.ALL,
    val senderId: Long? = null,
    val period: SearchPeriod = SearchPeriod.ANY,
    val direction: SearchDirection = SearchDirection.ALL,
    val query: String = "",
) {
    /** True when something would actually narrow the result list. */
    val isActive: Boolean
        get() = media != SearchMediaFilter.ALL ||
            senderId != null ||
            period != SearchPeriod.ANY ||
            direction != SearchDirection.ALL

    /** Everything back to "no filters"; the query itself is not a filter. */
    fun cleared(): SearchFilter = SearchFilter()
}

/**
 * Applies [filter] to [results] in their original order. [now] is unix seconds
 * used to anchor the period window; [zone] decides where "today" starts.
 *
 * Empty or ambiguous values never exclude a row: a hit without a sender id is
 * kept by the sender filter, a hit without a timestamp is kept by the period
 * filter, and a hit without a media kind is never treated as photo/video/file.
 */
fun apply(
    results: List<SearchResultItem>,
    filter: SearchFilter,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<SearchResultItem> {
    val since = periodStart(filter.period, now, zone)
    val query = filter.query.trim()
    return results.filter { item ->
        matchesMedia(item, filter.media) &&
            matchesSender(item, filter.senderId) &&
            matchesDirection(item, filter.direction) &&
            matchesPeriod(item.hit.sentAt, since) &&
            matchesQuery(item.text, query)
    }
}

/** First second of [period] counted from [now], or `null` for "any time". */
fun periodStart(
    period: SearchPeriod,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): Long? {
    if (period == SearchPeriod.ANY || now <= 0L) return null
    val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    val first: LocalDate = when (period) {
        SearchPeriod.ANY -> return null
        SearchPeriod.DAY -> today
        SearchPeriod.WEEK -> today.minusDays(6)
        SearchPeriod.MONTH -> today.minusDays(29)
        SearchPeriod.YEAR -> today.minusDays(364)
    }
    return first.atStartOfDay(zone).toEpochSecond()
}

/** Distinct senders of [results], sorted by name with unnamed senders last. */
fun searchSenders(results: List<SearchResultItem>): List<SearchSender> {
    val names = LinkedHashMap<Long, String?>()
    results.forEach { item ->
        val id = item.senderId ?: return@forEach
        val name = item.senderName?.trim()?.takeIf { it.isNotEmpty() }
        names[id] = names[id] ?: name
    }
    return names.map { (id, name) -> SearchSender(id, name) }
        .sortedWith(
            compareBy(
                { it.name == null },
                { (it.name ?: "").lowercase(Locale.ROOT) },
                { it.id },
            ),
        )
}

/**
 * The sender filter only makes sense for a conversation group that actually
 * carries sender ids: private chats have a single author, and a broadcast
 * channel has no per-message sender at all.
 */
fun shouldOfferSenderFilter(
    results: List<SearchResultItem>,
    isGroupChat: (chatId: Long) -> Boolean,
): Boolean = results.any { item ->
    item.senderId != null && isGroupChat(item.hit.chatId)
}

/** Localized chip label of [value]. */
fun searchMediaLabel(value: SearchMediaFilter, strings: UiStrings): String = when (value) {
    SearchMediaFilter.ALL -> strings.all
    SearchMediaFilter.TEXT -> strings.searchTypeText
    SearchMediaFilter.PHOTO -> strings.photos
    SearchMediaFilter.VIDEO -> strings.videos
    SearchMediaFilter.FILES -> strings.files
    SearchMediaFilter.LINKS -> strings.links
}

/** Localized chip label of [value]. */
fun searchPeriodLabel(value: SearchPeriod, strings: UiStrings): String = when (value) {
    SearchPeriod.ANY -> strings.searchPeriodAny
    SearchPeriod.DAY -> strings.searchPeriodDay
    SearchPeriod.WEEK -> strings.searchPeriodWeek
    SearchPeriod.MONTH -> strings.searchPeriodMonth
    SearchPeriod.YEAR -> strings.searchPeriodYear
}

/** Localized chip label of [value]. */
fun searchDirectionLabel(value: SearchDirection, strings: UiStrings): String = when (value) {
    SearchDirection.ALL -> strings.all
    SearchDirection.INCOMING -> strings.searchDirectionIncoming
    SearchDirection.OUTGOING -> strings.searchDirectionOutgoing
}

/** Localized menu label of [sender], falling back to the numeric id. */
fun searchSenderLabel(sender: SearchSender, strings: UiStrings): String =
    sender.name ?: "${strings.unknownSender} #${sender.id}"

private val LINK_PATTERN = Regex(
    """(?i)\b(?:https?://|tg://|www\.|t\.me/|telegram\.me/)\S+""",
)

private fun matchesMedia(item: SearchResultItem, media: SearchMediaFilter): Boolean {
    val kind = item.mediaKind
    return when (media) {
        SearchMediaFilter.ALL -> true
        SearchMediaFilter.LINKS -> containsLink(item.text)
        SearchMediaFilter.TEXT ->
            kind == null && item.text.isNotBlank() && !containsLink(item.text)
        SearchMediaFilter.PHOTO -> kind == MediaKind.PHOTO
        SearchMediaFilter.VIDEO ->
            kind == MediaKind.VIDEO || kind == MediaKind.VIDEO_NOTE || kind == MediaKind.ANIMATION
        // Everything that is an attachment but neither a photo nor a video:
        // documents, voice notes, music and stickers.
        SearchMediaFilter.FILES ->
            kind == MediaKind.DOCUMENT ||
                kind == MediaKind.VOICE ||
                kind == MediaKind.AUDIO ||
                kind == MediaKind.STICKER
    }
}

private fun matchesSender(item: SearchResultItem, senderId: Long?): Boolean =
    senderId == null || item.senderId == null || item.senderId == senderId

private fun matchesDirection(item: SearchResultItem, direction: SearchDirection): Boolean =
    when (direction) {
        SearchDirection.ALL -> true
        SearchDirection.INCOMING -> !item.hit.outgoing
        SearchDirection.OUTGOING -> item.hit.outgoing
    }

private fun matchesPeriod(sentAt: Long, since: Long?): Boolean =
    since == null || sentAt <= 0L || sentAt >= since

private fun matchesQuery(text: String, query: String): Boolean =
    query.isEmpty() || text.contains(query, ignoreCase = true)

private fun containsLink(text: String): Boolean = LINK_PATTERN.containsMatchIn(text)
