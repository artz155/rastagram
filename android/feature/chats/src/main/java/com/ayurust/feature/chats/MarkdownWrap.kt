package com.ayurust.feature.chats

/**
 * Marker pair inserted by the composer toolbar. The markers follow Telegram's
 * familiar syntax; the Rust side maps `__…__` to an italic entity because the
 * bundled CommonMark parser would otherwise treat it as bold.
 */
enum class MarkdownStyle(val marker: String) {
    BOLD("**"),
    ITALIC("__"),
    STRIKE("~~"),
    MONO("`"),
    CODE_BLOCK("```"),
}

/** Selection in UTF-16 code units, matching Compose's `TextRange`. */
data class MarkdownSelection(val start: Int, val end: Int) {
    val collapsed: Boolean get() = start == end
    val min: Int get() = minOf(start, end)
    val max: Int get() = maxOf(start, end)
}

data class MarkdownEdit(val text: String, val selection: MarkdownSelection)

/**
 * Pure text editing for the Markdown toolbar.
 *
 * A selection is wrapped in the style markers; an empty cursor gets an empty
 * pair with the cursor between the markers. Pressing the same style again
 * removes markers that already surround the selection or the cursor, which
 * makes every toolbar button a toggle. Offsets are normalised so a selection
 * can never split a surrogate pair.
 */
object MarkdownWrap {

    fun apply(
        text: String,
        selection: MarkdownSelection,
        style: MarkdownStyle,
    ): MarkdownEdit {
        val marker = style.marker
        val start = normalizeStart(text, selection.min)
        val end = if (selection.collapsed) start else normalizeEnd(text, selection.max)

        if (start == end) {
            return toggleAtCursor(text, start, marker)
        }

        val selected = text.substring(start, end)
        if (selected.length >= marker.length * 2 &&
            selected.startsWith(marker) &&
            selected.endsWith(marker)
        ) {
            val inner = selected.substring(marker.length, selected.length - marker.length)
            return MarkdownEdit(
                text = text.substring(0, start) + inner + text.substring(end),
                selection = MarkdownSelection(start, start + inner.length),
            )
        }

        if (start >= marker.length &&
            text.substring(start - marker.length, start) == marker &&
            text.startsWith(marker, end)
        ) {
            return MarkdownEdit(
                text = text.substring(0, start - marker.length) +
                    selected +
                    text.substring(end + marker.length),
                selection = MarkdownSelection(start - marker.length, end - marker.length),
            )
        }

        return MarkdownEdit(
            text = text.substring(0, start) + marker + selected + marker + text.substring(end),
            selection = MarkdownSelection(start + marker.length, end + marker.length),
        )
    }

    /**
     * Removes every formatting marker inside the selection, or from the whole
     * text when the cursor is collapsed. The cursor and selection are mapped to
     * the cleaned text.
     */
    fun clear(text: String, selection: MarkdownSelection): MarkdownEdit {
        val start = selection.min.coerceIn(0, text.length)
        val end = selection.max.coerceIn(0, text.length)
        val wholeText = start == end
        val from = if (wholeText) 0 else start
        val to = if (wholeText) text.length else end
        val markers = listOf("```", "**", "__", "~~", "`")

        val output = StringBuilder(text.length)
        var mappedStart = 0
        var mappedEnd = 0
        var mappedCursor = -1
        var index = 0
        while (index < text.length) {
            if (index == start) mappedCursor = output.length
            if (index == from) mappedStart = output.length
            if (index == to) mappedEnd = output.length
            val marker = if (index in from until to) {
                markers.firstOrNull { marker ->
                    index + marker.length <= to && text.startsWith(marker, index)
                }
            } else {
                null
            }
            if (marker != null) {
                index += marker.length
            } else {
                output.append(text[index])
                index += 1
            }
        }
        if (start == text.length) mappedCursor = output.length
        if (from == text.length) mappedStart = output.length
        if (to == text.length) mappedEnd = output.length

        val result = output.toString()
        return if (wholeText) {
            val mapped = if (mappedCursor < 0) result.length else mappedCursor
            val cursor = mapped.coerceIn(0, result.length)
            MarkdownEdit(result, MarkdownSelection(cursor, cursor))
        } else {
            MarkdownEdit(
                result,
                MarkdownSelection(
                    mappedStart.coerceIn(0, result.length),
                    mappedEnd.coerceIn(0, result.length),
                ),
            )
        }
    }

    private fun toggleAtCursor(text: String, cursor: Int, marker: String): MarkdownEdit {
        val before = cursor >= marker.length &&
            text.substring(cursor - marker.length, cursor) == marker
        val after = text.startsWith(marker, cursor)
        if (before && after) {
            return MarkdownEdit(
                text = text.substring(0, cursor - marker.length) +
                    text.substring(cursor + marker.length),
                selection = MarkdownSelection(
                    cursor - marker.length,
                    cursor - marker.length,
                ),
            )
        }
        return MarkdownEdit(
            text = text.substring(0, cursor) + marker + marker + text.substring(cursor),
            selection = MarkdownSelection(cursor + marker.length, cursor + marker.length),
        )
    }

    private fun normalizeStart(text: String, offset: Int): Int {
        val clamped = offset.coerceIn(0, text.length)
        return if (clamped in 1 until text.length &&
            text[clamped - 1].isHighSurrogate() &&
            text[clamped].isLowSurrogate()
        ) {
            clamped - 1
        } else {
            clamped
        }
    }

    private fun normalizeEnd(text: String, offset: Int): Int {
        val clamped = offset.coerceIn(0, text.length)
        return if (clamped in 1 until text.length &&
            text[clamped - 1].isHighSurrogate() &&
            text[clamped].isLowSurrogate()
        ) {
            clamped + 1
        } else {
            clamped
        }
    }
}
