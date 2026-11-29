package com.ayurust.feature.chats.media

import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

/**
 * Turns the Telegram-flavoured markup stored in chat messages into an [AnnotatedString].
 *
 * Supported markup:
 *  - `**bold**`, `__italic__`, `~~strikethrough~~`
 *  - backtick-delimited inline code and triple-backtick fenced blocks (monospace,
 *    subtle background; one leading and trailing newline inside a fence is trimmed)
 *  - `[label](url)` links, plus bare `http://`, `https://`, `tg://`, `mailto:`,
 *    `t.me/` and `www.` URLs
 *  - `@mentions`, linked to `https://t.me/<name>`
 *  - backslash escapes for `*`, `_`, `~`, the backtick, brackets, parentheses and
 *    the backslash itself
 *
 * Unmatched markers are emitted literally, so input is never truncated and no
 * half-applied span is produced. The parser is a single linear scan: no regular
 * expressions and no backtracking. Nesting is recursive but capped by [MAX_DEPTH].
 */
internal object TelegramText {

    /**
     * @param linkStyles styling attached to every link annotation. Compose 1.7 does
     *   not add a default link colour, so callers should normally pass a primary
     *   colour with an underline; `null` leaves links unstyled but clickable.
     * @param onUrlClick invoked with a normalised `http`/`https`/`tg`/`mailto` URL when a
     *   link is tapped. When `null`, Compose's default `LocalUriHandler` integration is
     *   used.
     */
    fun parse(
        text: String,
        linkStyles: TextLinkStyles? = null,
        onUrlClick: ((String) -> Unit)? = null,
    ): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString("")
        return buildAnnotatedString {
            appendMarkup(
                text = text,
                start = 0,
                end = text.length,
                rules = Rules(linkStyles, onUrlClick),
                linkify = true,
                depth = 0,
            )
        }
    }

    /**
     * Renders server-side [entities] (bold, italic, code, links) instead of
     * guessing markup from the text. Offsets are UTF-16 code units, so they
     * index the Kotlin string directly; out-of-range spans are clamped.
     *
     * Custom-emoji ranges whose image is present in [emojiPaths] become inline
     * placeholders; the rest keep the plain emoji character.
     */
    fun parseEntities(
        text: String,
        entities: List<com.ayurust.data.model.TextEntity>,
        linkStyles: TextLinkStyles? = null,
        onUrlClick: ((String) -> Unit)? = null,
        emojiPaths: Map<Long, String> = emptyMap(),
    ): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString("")
        val rules = Rules(linkStyles, onUrlClick)
        val base = buildAnnotatedString {
            append(text)
            entities.forEach { entity ->
                val start = entity.offset.coerceIn(0, text.length)
                val end = (start + entity.length).coerceIn(start, text.length)
                if (start == end) return@forEach
                when (entity.kind) {
                    com.ayurust.data.model.EntityKind.BOLD ->
                        addStyle(BoldStyle, start, end)
                    com.ayurust.data.model.EntityKind.ITALIC ->
                        addStyle(ItalicStyle, start, end)
                    com.ayurust.data.model.EntityKind.UNDERLINE ->
                        addStyle(SpanStyle(textDecoration = TextDecoration.Underline), start, end)
                    com.ayurust.data.model.EntityKind.STRIKE ->
                        addStyle(StrikeStyle, start, end)
                    com.ayurust.data.model.EntityKind.CODE,
                    com.ayurust.data.model.EntityKind.PRE,
                    ->
                        addStyle(CodeStyle, start, end)
                    com.ayurust.data.model.EntityKind.TEXT_URL ->
                        linkRange(rules, entity.url, start, end)
                    com.ayurust.data.model.EntityKind.URL ->
                        linkRange(rules, text.substring(start, end), start, end)
                    com.ayurust.data.model.EntityKind.EMAIL ->
                        linkRange(rules, "mailto:" + text.substring(start, end), start, end)
                    com.ayurust.data.model.EntityKind.MENTION ->
                        linkRange(rules, "https://t.me/" + text.substring(start, end).removePrefix("@"), start, end)
                    com.ayurust.data.model.EntityKind.PHONE ->
                        linkRange(rules, "tel:" + text.substring(start, end), start, end)
                    else -> Unit
                }
            }
        }
        return withCustomEmoji(base, entities, emojiPaths)
    }

    /**
     * Replaces cached custom-emoji ranges with inline placeholders.
     *
     * Placeholder ids are stable per range, so Compose can look up the image in
     * the caller's `inlineContent` map. Spans outside the replaced ranges are
     * copied from [base] unchanged.
     */
    private fun withCustomEmoji(
        base: AnnotatedString,
        entities: List<com.ayurust.data.model.TextEntity>,
        emojiPaths: Map<Long, String>,
    ): AnnotatedString {
        val placements = CustomEmojiText.placements(base.length, entities, emojiPaths)
        if (placements.isEmpty()) return base
        return buildAnnotatedString {
            var cursor = 0
            placements.forEach { placement ->
                if (placement.start > cursor) {
                    append(base.subSequence(cursor, placement.start))
                }
                appendInlineContent(
                    id = placement.placeholderId,
                    alternateText = base.text.substring(placement.start, placement.end),
                )
                cursor = placement.end
            }
            if (cursor < base.length) append(base.subSequence(cursor, base.length))
        }
    }

    private fun AnnotatedString.Builder.linkRange(
        rules: Rules,
        url: String?,
        start: Int,
        end: Int,
    ) {
        val target = url?.takeIf { it.isNotBlank() } ?: return
        addLink(rules.link(target), start, end)
    }

    /** Per-parse link configuration; the click listener is allocated at most once. */
    private class Rules(
        private val linkStyles: TextLinkStyles?,
        onUrlClick: ((String) -> Unit)?,
    ) {
        private val listener: LinkInteractionListener? =
            onUrlClick?.let { UrlClickListener(it) }

        fun link(url: String): LinkAnnotation.Url = LinkAnnotation.Url(
            url = url,
            styles = linkStyles,
            linkInteractionListener = listener,
        )
    }

    private class UrlClickListener(
        private val onOpen: (String) -> Unit,
    ) : LinkInteractionListener {
        override fun onClick(link: LinkAnnotation) {
            val url = (link as? LinkAnnotation.Url)?.url ?: return
            onOpen(url)
        }
    }

    private class LinkMatch(
        val labelStart: Int,
        val labelEnd: Int,
        val url: String,
        val end: Int,
    )

    private class UrlMatch(val url: String, val end: Int)

    private val BoldStyle = SpanStyle(fontWeight = FontWeight.Bold)
    private val ItalicStyle = SpanStyle(fontStyle = FontStyle.Italic)
    private val StrikeStyle = SpanStyle(textDecoration = TextDecoration.LineThrough)

    /** Theme-independent translucent grey that reads as a tint on light and dark bubbles. */
    private val CodeStyle = SpanStyle(
        fontFamily = FontFamily.Monospace,
        background = Color(0x1A808080),
    )

    private const val MAX_DEPTH = 8
    private const val MARKER_LENGTH = 2

    private fun AnnotatedString.Builder.appendMarkup(
        text: String,
        start: Int,
        end: Int,
        rules: Rules,
        linkify: Boolean,
        depth: Int,
    ) {
        if (depth > MAX_DEPTH) {
            append(text, start, end)
            return
        }
        var i = start
        while (i < end) {
            val current = text[i]

            if (current == '\\') {
                if (i + 1 < end && isEscapable(text[i + 1])) {
                    append(text[i + 1])
                    i += 2
                } else {
                    append(current)
                    i++
                }
                continue
            }

            if (current == '`') {
                i = appendCode(text, i, end)
                continue
            }

            if (current == '[') {
                val link = findMarkdownLink(text, i, end)
                if (link != null) {
                    withLink(rules.link(link.url)) {
                        appendMarkup(
                            text = text,
                            start = link.labelStart,
                            end = link.labelEnd,
                            rules = rules,
                            // A label inside a link must not create a nested link.
                            linkify = false,
                            depth = depth + 1,
                        )
                    }
                    i = link.end
                    continue
                }
            }

            val marker = markerAt(text, i, end)
            if (marker != null) {
                val contentStart = i + MARKER_LENGTH
                val close = findClosingMarker(text, contentStart, end, marker)
                if (close < 0 || close == contentStart) {
                    // No partner (or an empty span): keep the markers as typed.
                    append(text, i, contentStart)
                    i = contentStart
                    continue
                }
                withStyle(styleFor(marker)) {
                    appendMarkup(
                        text = text,
                        start = contentStart,
                        end = close,
                        rules = rules,
                        linkify = linkify,
                        depth = depth + 1,
                    )
                }
                i = close + MARKER_LENGTH
                continue
            }

            if (linkify) {
                if (current == '@' && startsMention(text, i, end)) {
                    val mentionEnd = scanMention(text, i, end)
                    if (mentionEnd > i + 2) {
                        val url = "https://t.me/" + text.substring(i + 1, mentionEnd)
                        withLink(rules.link(url)) {
                            append(text, i, mentionEnd)
                        }
                        i = mentionEnd
                        continue
                    }
                }
                if (isUrlStart(current)) {
                    val url = matchBareUrl(text, i, end)
                    if (url != null) {
                        withLink(rules.link(url.url)) {
                            append(text, i, url.end)
                        }
                        i = url.end
                        continue
                    }
                }
            }

            append(current)
            i++
        }
    }

    /** Appends a code span starting at [start] and returns the index just past it. */
    private fun AnnotatedString.Builder.appendCode(text: String, start: Int, end: Int): Int {
        if (start + 2 < end && text[start + 1] == '`' && text[start + 2] == '`') {
            val close = findTripleBacktick(text, start + 3, end)
            if (close < 0) {
                // An unmatched fence leaves the rest of the message untouched.
                append(text, start, end)
                return end
            }
            var bodyStart = start + 3
            var bodyEnd = close
            if (bodyStart < bodyEnd && text[bodyStart] == '\r') bodyStart++
            if (bodyStart < bodyEnd && text[bodyStart] == '\n') bodyStart++
            if (bodyEnd > bodyStart && text[bodyEnd - 1] == '\n') {
                bodyEnd--
                if (bodyEnd > bodyStart && text[bodyEnd - 1] == '\r') bodyEnd--
            }
            if (bodyStart >= bodyEnd) {
                append(text, start, close + 3)
            } else {
                withStyle(CodeStyle) { append(text, bodyStart, bodyEnd) }
            }
            return close + 3
        }

        val close = findCodeClose(text, start + 1, end)
        if (close < 0 || close == start + 1) {
            append(text, start, start + 1)
            return start + 1
        }
        withStyle(CodeStyle) { appendCodeContent(text, start + 1, close) }
        return close + 1
    }

    /** Inside code only the closing backtick and the backslash itself are escaped. */
    private fun AnnotatedString.Builder.appendCodeContent(text: String, start: Int, end: Int) {
        var i = start
        while (i < end) {
            val current = text[i]
            if (current == '\\' && i + 1 < end && (text[i + 1] == '`' || text[i + 1] == '\\')) {
                append(text[i + 1])
                i += 2
            } else {
                append(current)
                i++
            }
        }
    }

    private fun findTripleBacktick(text: String, from: Int, end: Int): Int {
        var i = from
        while (i + 2 < end) {
            if (text[i] == '`' && text[i + 1] == '`' && text[i + 2] == '`') return i
            i++
        }
        return -1
    }

    private fun findCodeClose(text: String, from: Int, end: Int): Int {
        var i = from
        while (i < end) {
            when (text[i]) {
                '\\' -> i += 2
                '`' -> return i
                else -> i++
            }
        }
        return -1
    }

    /** Index after the code span that starts at [start], or `start + 1` when unclosed. */
    private fun skipCodeSpan(text: String, start: Int, end: Int): Int {
        if (start + 2 < end && text[start + 1] == '`' && text[start + 2] == '`') {
            val close = findTripleBacktick(text, start + 3, end)
            return if (close < 0) start + 1 else close + 3
        }
        val close = findCodeClose(text, start + 1, end)
        return if (close < 0) start + 1 else close + 1
    }

    /** The `*`, `_` or `~` that starts a two-character marker at [index], if any. */
    private fun markerAt(text: String, index: Int, end: Int): Char? {
        val current = text[index]
        if (current != '*' && current != '_' && current != '~') return null
        return if (index + 1 < end && text[index + 1] == current) current else null
    }

    /**
     * Finds the next closing marker of the same kind, skipping escaped characters and
     * complete code spans so that `**` inside code does not close bold text.
     */
    private fun findClosingMarker(text: String, from: Int, end: Int, marker: Char): Int {
        var i = from
        while (i < end) {
            val current = text[i]
            when {
                current == '\\' -> i += 2
                current == '`' -> i = skipCodeSpan(text, i, end)
                current == marker && i + 1 < end && text[i + 1] == marker -> return i
                else -> i++
            }
        }
        return -1
    }

    private fun styleFor(marker: Char): SpanStyle = when (marker) {
        '*' -> BoldStyle
        '_' -> ItalicStyle
        else -> StrikeStyle
    }

    /**
     * Parses `[label](destination)` at [start]. Returns `null` when the syntax is
     * incomplete, the label contains a nested `[`, or the destination is not a
     * supported link; in that case the caller keeps the opening bracket literal.
     */
    private fun findMarkdownLink(text: String, start: Int, end: Int): LinkMatch? {
        var i = start + 1
        var labelEnd = -1
        while (i < end && labelEnd < 0) {
            when (text[i]) {
                '\\' -> i += 2
                '[' -> return null
                ']' -> labelEnd = i
                else -> i++
            }
        }
        if (labelEnd <= start + 1) return null
        if (labelEnd + 1 >= end || text[labelEnd + 1] != '(') return null

        var destinationEnd = -1
        var parentheses = 0
        var j = labelEnd + 2
        while (j < end && destinationEnd < 0) {
            when (text[j]) {
                '\\' -> j += 2
                '\n', '\r' -> return null
                '(' -> {
                    parentheses++
                    j++
                }
                ')' -> {
                    if (parentheses == 0) {
                        destinationEnd = j
                    } else {
                        parentheses--
                        j++
                    }
                }
                else -> j++
            }
        }
        if (destinationEnd < 0) return null

        val destination = normalizeUrl(text.substring(labelEnd + 2, destinationEnd).trim())
            ?: return null
        return LinkMatch(
            labelStart = start + 1,
            labelEnd = labelEnd,
            url = destination,
            end = destinationEnd + 1,
        )
    }

    /** Normalises a link destination, returning `null` for unsupported schemes. */
    private fun normalizeUrl(raw: String): String? {
        val url = if (raw.indexOf('\\') >= 0) unescape(raw) else raw
        if (url.isEmpty() || url.any { it.isWhitespace() }) return null
        return when {
            url.startsWith("http://", ignoreCase = true) -> url
            url.startsWith("https://", ignoreCase = true) -> url
            url.startsWith("tg://", ignoreCase = true) -> url
            url.startsWith("mailto:", ignoreCase = true) -> url
            url.startsWith("www.", ignoreCase = true) -> "https://$url"
            url.startsWith("t.me/", ignoreCase = true) -> "https://$url"
            else -> null
        }
    }

    private fun unescape(value: String): String {
        val builder = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            if (value[i] == '\\' && i + 1 < value.length) {
                builder.append(value[i + 1])
                i += 2
            } else {
                builder.append(value[i])
                i++
            }
        }
        return builder.toString()
    }

    /**
     * Matches a bare URL at [start]. `www.` and `t.me/` are normalised with an
     * `https://` prefix; the displayed text is always the original slice.
     */
    private fun matchBareUrl(text: String, start: Int, end: Int): UrlMatch? {
        val previous = if (start > 0) text[start - 1] else null
        val atBoundary = previous == null || (!previous.isLetterOrDigit() && previous != '_')

        val prefix = when {
            text.startsWith("https://", start, ignoreCase = true) -> "https://"
            text.startsWith("http://", start, ignoreCase = true) -> "http://"
            text.startsWith("mailto:", start, ignoreCase = true) -> "mailto:"
            text.startsWith("tg://", start, ignoreCase = true) -> "tg://"
            atBoundary && text.startsWith("www.", start, ignoreCase = true) -> "www."
            atBoundary && text.startsWith("t.me/", start, ignoreCase = true) -> "t.me/"
            else -> return null
        }

        val urlEnd = trimUrlEnd(text, start, scanUrlEnd(text, start, end))
        if (urlEnd <= start + prefix.length) return null

        val display = text.substring(start, urlEnd)
        val url = if (prefix == "www." || prefix == "t.me/") "https://$display" else display
        return UrlMatch(url, urlEnd)
    }

    private fun scanUrlEnd(text: String, start: Int, end: Int): Int {
        var i = start
        while (i < end) {
            val current = text[i]
            if (current.isWhitespace() ||
                current == '<' ||
                current == '>' ||
                current == '"' ||
                current == '\u00AB' ||
                current == '\u00BB' ||
                current == '\u201C' ||
                current == '\u201D'
            ) {
                break
            }
            i++
        }
        return i
    }

    /**
     * Drops sentence punctuation from the end of a URL, plus closing brackets that
     * do not have a matching opener inside the URL.
     */
    private fun trimUrlEnd(text: String, start: Int, end: Int): Int {
        var i = end
        while (i > start) {
            val current = text[i - 1]
            if (current == '.' ||
                current == ',' ||
                current == ';' ||
                current == ':' ||
                current == '!' ||
                current == '?' ||
                current == '\'' ||
                current == '\u2026'
            ) {
                i--
                continue
            }
            if (current == ')' && countChar(text, start, i, ')') > countChar(text, start, i, '(')) {
                i--
                continue
            }
            if (current == ']' && countChar(text, start, i, ']') > countChar(text, start, i, '[')) {
                i--
                continue
            }
            if (current == '}' && countChar(text, start, i, '}') > countChar(text, start, i, '{')) {
                i--
                continue
            }
            break
        }
        return i
    }

    private fun countChar(text: String, start: Int, end: Int, target: Char): Int {
        var count = 0
        for (i in start until end) {
            if (text[i] == target) count++
        }
        return count
    }

    private fun startsMention(text: String, index: Int, end: Int): Boolean {
        if (index > 0) {
            val previous = text[index - 1]
            if (previous.isLetterOrDigit() || previous == '_' || previous == '@') return false
        }
        return index + 1 < end && text[index + 1].isLetter()
    }

    private fun scanMention(text: String, start: Int, end: Int): Int {
        var i = start + 1
        while (i < end) {
            val current = text[i]
            if (!current.isLetterOrDigit() && current != '_') break
            i++
        }
        return i
    }

    private fun isUrlStart(current: Char): Boolean = when (current) {
        'h', 'H', 'w', 'W', 'm', 'M', 't', 'T' -> true
        else -> false
    }

    private fun isEscapable(current: Char): Boolean = when (current) {
        '\\', '*', '_', '~', '`', '[', ']', '(', ')' -> true
        else -> false
    }
}
