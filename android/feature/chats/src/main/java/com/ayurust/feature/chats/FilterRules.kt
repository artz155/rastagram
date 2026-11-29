package com.ayurust.feature.chats

/** Setting key: apply message filters inside conversations. */
const val FILTER_IN_CHATS_KEY = "filters.in_chats"

/** Setting key: comma-separated chat ids the filters are limited to. */
const val FILTER_CHATS_KEY = "filters.chats"

/** Upper bound for the chat allowlist; ids past it are dropped. */
const val MAX_FILTER_CHAT_IDS = 200

/**
 * Scope of the message filters.
 *
 * @property inChats apply the filters in the conversation itself; `true` keeps
 * the historical behaviour.
 * @property chatIds when non-empty, only these chats are filtered; empty means
 * every chat. Group and channel ids are negative, so no sign restriction.
 */
data class FilterConfig(
    val inChats: Boolean = true,
    val chatIds: Set<Long> = emptySet(),
)

/**
 * Parses the comma-separated allowlist from `filters.chats`.
 *
 * Blank entries and non-numeric tokens are ignored, duplicates collapse and the
 * first [MAX_FILTER_CHAT_IDS] valid ids are kept. Zero is not a chat id and is
 * treated as garbage.
 */
fun parseChatIds(raw: String?): Set<Long> {
    if (raw.isNullOrBlank()) return emptySet()
    val ids = LinkedHashSet<Long>()
    for (token in raw.split(',')) {
        if (ids.size >= MAX_FILTER_CHAT_IDS) break
        val id = token.trim().toLongOrNull() ?: continue
        if (id == 0L) continue
        ids += id
    }
    return ids
}

/**
 * Reads the `filters.in_chats` toggle. Anything but an explicit `false`
 * (case-insensitive, surrounding spaces allowed) keeps filtering enabled, so a
 * missing or corrupt setting falls back to the historical behaviour.
 */
fun parseFilterInChats(raw: String?): Boolean =
    raw?.trim()?.equals("false", ignoreCase = true) != true

/** Builds [FilterConfig] from the two raw settings. */
fun parseFilterConfig(inChatsRaw: String?, chatIdsRaw: String?): FilterConfig =
    FilterConfig(
        inChats = parseFilterInChats(inChatsRaw),
        chatIds = parseChatIds(chatIdsRaw),
    )

/**
 * True when the message filters apply to [chatId]:
 * filtering must be enabled for conversations, and either no allowlist is set
 * or the chat is on it.
 */
fun shouldFilterChat(config: FilterConfig, chatId: Long): Boolean =
    config.inChats && (config.chatIds.isEmpty() || chatId in config.chatIds)

/**
 * Rules that apply to [chatId]: every compiled rule when the chat is in scope,
 * none otherwise. An empty list collapses nothing, which is how a chat outside
 * the allowlist (or `filters.in_chats=false`) shows all of its messages.
 */
fun filterRulesForChat(raw: String?, config: FilterConfig, chatId: Long): List<Regex> =
    if (shouldFilterChat(config, chatId)) compileFilterRules(raw) else emptyList()

/**
 * Compiles the newline-separated message-filter setting.
 *
 * One rule per line; blank lines and lines starting with `#` are ignored. An
 * invalid expression is skipped without disabling the other rules, and an
 * empty or missing setting disables filtering entirely.
 */
fun compileFilterRules(raw: String?): List<Regex> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.lineSequence()
        .map(String::trim)
        .filter { line -> line.isNotEmpty() && !line.startsWith("#") }
        .mapNotNull { pattern ->
            runCatching {
                // Upstream uses Pattern.MULTILINE + optional CASE_INSENSITIVE;
                // AyuRust has always been case-insensitive (no toggle), so the
                // fix only adds MULTILINE. Inline `(?-i)` still overrides case.
                Regex(pattern, setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
            }.getOrNull()
        }
        .toList()
}

/**
 * True when any compiled rule matches [text] (`Matcher.find()` semantics, the
 * same as upstream). Blank text is never filtered.
 */
fun matchesFilterRules(rules: List<Regex>, text: String): Boolean =
    text.isNotBlank() && rules.any { rule -> rule.containsMatchIn(text) }
