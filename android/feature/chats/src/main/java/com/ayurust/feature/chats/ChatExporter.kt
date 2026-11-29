package com.ayurust.feature.chats

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Message
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Hard cap on the number of messages written into one export file. */
const val CHAT_EXPORT_MAX_MESSAGES = 5_000

/** Hard cap on the UTF-8 size of one export file. */
const val CHAT_EXPORT_MAX_BYTES = 8 * 1024 * 1024

/** Author shown for messages that carry no sender name. */
private const val UNKNOWN_SENDER = "Неизвестный"

/** Bytes kept aside for the truncation note while the body is being filled. */
private const val NOTE_RESERVE_BYTES = 1_024

private val timestampFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", Locale.ROOT)

/**
 * Builds a self-contained HTML5 document with the conversation [messages],
 * oldest message first. Only [messages] is used: the result has no scripts, no
 * images and no external stylesheets, so it opens offline in any browser.
 *
 * At most [maxMessages] messages and [maxBytes] UTF-8 bytes are written; the
 * remainder is dropped and a note at the end says how many messages are shown.
 *
 * [exportedAt] is an epoch timestamp in milliseconds (as
 * `System.currentTimeMillis()`), [zone] decides the rendered wall-clock time.
 */
fun buildChatHtml(
    title: String,
    messages: List<Message>,
    exportedAt: Long,
    maxMessages: Int = CHAT_EXPORT_MAX_MESSAGES,
    maxBytes: Int = CHAT_EXPORT_MAX_BYTES,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val ordered = messages.sortedWith(compareBy<Message>({ it.sentAt }, { it.id }))
    val total = ordered.size
    val limit = maxMessages.coerceAtLeast(0)
    val header = htmlHeader(title, total, exportedAt, zone)
    val footer = htmlFooter()
    var budget = maxBytes - utf8Size(header) - utf8Size(footer) - NOTE_RESERVE_BYTES
    val body = StringBuilder()
    var shown = 0
    for (message in ordered) {
        if (shown >= limit) break
        val article = renderMessage(message, zone)
        val bytes = utf8Size(article)
        if (bytes > budget) break
        body.append(article)
        budget -= bytes
        shown++
    }
    val truncated = shown < total
    return buildString(header.length + body.length + footer.length + 256) {
        append(header)
        if (total == 0) {
            append("<p class=\"empty\">Нет сообщений.</p>\n")
        } else {
            append(body)
        }
        if (truncated) {
            append("<p class=\"truncated\">Экспорт обрезан: показаны первые ")
            append(shown)
            append(" из ")
            append(total)
            append(" сообщений.</p>\n")
        }
        append(footer)
    }
}

private fun htmlHeader(title: String, total: Int, exportedAt: Long, zone: ZoneId): String {
    val safeTitle = escapeHtml(title.ifBlank { "Чат" })
    val exported = if (exportedAt > 0) {
        timestampFormatter.format(Instant.ofEpochMilli(exportedAt).atZone(zone))
    } else {
        ""
    }
    return buildString(1_024) {
        append("<!DOCTYPE html>\n<html lang=\"ru\">\n<head>\n")
        append("<meta charset=\"utf-8\">\n")
        append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        append("<title>").append(safeTitle).append("</title>\n")
        append("<style>\n")
        append(STYLE)
        append("</style>\n</head>\n<body>\n")
        append("<header class=\"chat\">\n<h1>").append(safeTitle).append("</h1>\n")
        append("<p class=\"meta\">Экспорт от ").append(escapeHtml(exported))
        append(" · всего сообщений: ").append(total).append("</p>\n</header>\n<main>\n")
    }
}

private fun htmlFooter(): String = "</main>\n<footer class=\"page\">Конец экспорта.</footer>\n</body>\n</html>\n"

private fun renderMessage(message: Message, zone: ZoneId): String {
    val classes = buildString {
        append("msg ")
        append(if (message.outgoing) "out" else "in")
        if (message.deleted) append(" deleted")
    }
    val author = message.senderName?.trim()?.takeIf { it.isNotEmpty() } ?: UNKNOWN_SENDER
    val time = formatMessageTime(message.sentAt, zone)
    return buildString(256) {
        append("<article class=\"").append(classes).append("\">\n")
        append("<div class=\"head\"><span class=\"author\">")
        append(escapeHtml(author))
        append("</span><span class=\"dir\">")
        append(if (message.outgoing) "исходящее" else "входящее")
        append("</span><time datetime=\"")
        append(escapeHtml(isoMessageTime(message.sentAt, zone)))
        append("\">")
        append(escapeHtml(time))
        append("</time></div>\n<div class=\"body\">\n")
        if (message.text.isNotBlank()) {
            append("<p class=\"text\">").append(escapeHtml(message.text)).append("</p>\n")
        }
        message.media?.let { media ->
            append("<p class=\"media\">")
            append(escapeHtml(mediaLabel(media.kind, media.fileName)))
            append("</p>\n")
        }
        if (message.text.isBlank() && message.media == null) {
            append("<p class=\"text empty\">(без текста)</p>\n")
        }
        append("</div>\n")
        if (message.edited || message.deleted) {
            append("<div class=\"flags\">")
            if (message.edited) append("<span class=\"flag\">изменено</span>")
            if (message.deleted) append("<span class=\"flag\">удалено</span>")
            append("</div>\n")
        }
        append("</article>\n")
    }
}

/** Plain-text stand-in for an attachment: `[фото]`, `[файл: имя]`, … */
private fun mediaLabel(kind: MediaKind, fileName: String?): String {
    val name = fileName?.trim()?.takeIf { it.isNotEmpty() }
    return when (kind) {
        MediaKind.PHOTO -> "[фото]"
        MediaKind.VIDEO -> "[видео]"
        MediaKind.VIDEO_NOTE -> "[видеосообщение]"
        MediaKind.ANIMATION -> "[гиф]"
        MediaKind.VOICE -> "[голосовое]"
        MediaKind.AUDIO -> "[аудио]"
        MediaKind.DOCUMENT -> if (name != null) "[файл: $name]" else "[файл]"
        MediaKind.STICKER -> "[стикер]"
    }
}

private fun formatMessageTime(unixSeconds: Long, zone: ZoneId): String {
    if (unixSeconds <= 0) return ""
    return timestampFormatter.format(Instant.ofEpochSecond(unixSeconds).atZone(zone))
}

private fun isoMessageTime(unixSeconds: Long, zone: ZoneId): String {
    if (unixSeconds <= 0) return ""
    return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochSecond(unixSeconds).atZone(zone))
}

/** Escapes text so it can be placed in HTML text and attribute contexts. */
private fun escapeHtml(value: String): String {
    val out = StringBuilder(value.length + 16)
    for (ch in value) {
        when (ch) {
            '&' -> out.append("&amp;")
            '<' -> out.append("&lt;")
            '>' -> out.append("&gt;")
            '"' -> out.append("&quot;")
            '\'' -> out.append("&#39;")
            else -> out.append(ch)
        }
    }
    return out.toString()
}

private fun utf8Size(value: String): Int = value.toByteArray(Charsets.UTF_8).size

private const val STYLE =
    "body{margin:0;padding:16px;background:#f4f4f5;color:#111;" +
        "font:15px/1.45 -apple-system,\"Segoe UI\",Roboto,Arial,sans-serif}\n" +
        "header.chat,main,footer.page{max-width:760px;margin-left:auto;margin-right:auto}\n" +
        "h1{font-size:20px;margin:0 0 4px}\n" +
        ".meta,.truncated,.empty{color:#666;font-size:13px;margin:0}\n" +
        "footer.page{margin-top:16px;font-size:12px;color:#888}\n" +
        "article{margin:10px 0 0;padding:8px 10px;border-radius:10px;background:#fff;" +
        "box-shadow:0 1px 1px rgba(0,0,0,.08)}\n" +
        "article.out{background:#e7f2ff}\n" +
        ".head{display:flex;gap:8px;align-items:baseline;font-size:12px;color:#666;margin-bottom:4px}\n" +
        ".author{font-weight:600;color:#111}\n" +
        ".dir{margin-left:auto}\n" +
        ".text{margin:0;white-space:pre-wrap;overflow-wrap:anywhere}\n" +
        ".media{margin:4px 0 0;font-style:italic;color:#444}\n" +
        ".flags{margin-top:4px;font-size:12px;color:#a15c00}\n" +
        ".flag+.flag{margin-left:8px}\n" +
        ".deleted .text{text-decoration:line-through;opacity:.7}\n"
