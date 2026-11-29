package com.ayurust.data.model

/** One clickable menu row returned by a Python/WASM plugin run. */
data class PluginMenuRow(
    val id: String,
    val text: String,
    val menuType: String? = null,
    val subtext: String? = null,
    val priority: Int = 0,
)

/** One option of a plugin selector row. */
data class PluginSettingOption(
    val text: String,
    val value: String,
)

/**
 * One settings row returned by the plugin host. Rows with a [key] can be
 * edited; [value] is the plugin's current value and [options] the selector
 * choices. [fields] keeps every scalar the host sent for diagnostics.
 */
data class PluginSettingRow(
    val kind: String,
    val fields: Map<String, String>,
    val key: String? = null,
    val value: String? = null,
    val options: List<PluginSettingOption> = emptyList(),
) {
    val title: String?
        get() = fields["title"] ?: fields["label"] ?: fields["name"] ?: fields["key"]

    val subtitle: String?
        get() = fields["subtitle"] ?: fields["subtext"] ?: fields["description"]

    val isSwitch: Boolean
        get() = kind.equals("Switch", ignoreCase = true)

    val isSelector: Boolean
        get() = kind.contains("Selector", ignoreCase = true) ||
            kind.contains("Dropdown", ignoreCase = true)

    val isInput: Boolean
        get() = kind.contains("Input", ignoreCase = true) ||
            kind.contains("EditText", ignoreCase = true) ||
            kind.contains("Edit", ignoreCase = true)

    /** A key makes the row writable; headers and plain text stay read-only. */
    val isEditable: Boolean
        get() = !key.isNullOrBlank() &&
            (isSwitch || isSelector || isInput || fields.containsKey("default"))

    val displayValue: String?
        get() = value ?: fields["default"]

    fun optionText(): String =
        options.firstOrNull { it.value == value }?.text ?: displayValue ?: ""
}

/** Parsed view of one `run` result; [raw] is always kept for diagnostics. */
data class PluginRunOutput(
    val raw: String,
    val result: String? = null,
    val error: String? = null,
    val menu: List<PluginMenuRow> = emptyList(),
    val settings: List<PluginSettingRow> = emptyList(),
)

/**
 * Tolerant parser for the JSON returned by the plugin host. Native plugins may
 * omit `menu`/`settings`, and a malformed payload must never crash the UI: it
 * becomes an empty [PluginRunOutput] that still keeps [PluginRunOutput.raw].
 */
object PluginRunParser {

    fun parse(raw: String): PluginRunOutput {
        val root = runCatching { MiniJson.parse(raw) }.getOrNull() as? Map<*, *>
            ?: return PluginRunOutput(raw)
        return PluginRunOutput(
            raw = raw,
            result = root["result"]?.let(::displayValue),
            error = root["error"]?.let(::displayValue),
            menu = parseMenu(root["menu"]),
            settings = parseSettings(root["settings"]),
        )
    }

    /** Exact event payload for a menu click; keeps JSON quoting correct. */
    fun menuClickEvent(itemId: String): String =
        """{"event":"menu_click","args":[${MiniJson.quote(itemId)}]}"""

    /** Exact event payload for saving plugin settings from the editor. */
    fun settingsApplyEvent(values: Map<String, Any?>): String =
        """{"event":"settings_apply","args":[${MiniJson.write(values)}]}"""

    private fun parseMenu(value: Any?): List<PluginMenuRow> {
        val rows = value as? List<*> ?: return emptyList()
        return rows.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val id = map["id"]?.let(::stringValue) ?: return@mapNotNull null
            PluginMenuRow(
                id = id,
                text = map["text"]?.let(::stringValue).orEmpty(),
                menuType = map["menuType"]?.let(::stringValue),
                subtext = map["subtext"]?.let(::stringValue),
                priority = when (val priority = map["priority"]) {
                    is Number -> priority.toInt()
                    is String -> priority.toIntOrNull() ?: 0
                    else -> 0
                },
            )
        }
    }

    private fun parseSettings(value: Any?): List<PluginSettingRow> {
        val rows = value as? List<*> ?: return emptyList()
        return rows.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val fields = linkedMapOf<String, String>()
            for ((key, fieldValue) in map) {
                val name = key as? String ?: continue
                fields[name] = displayValue(fieldValue)
            }
            PluginSettingRow(
                kind = map["kind"]?.let(::stringValue) ?: "setting",
                fields = fields,
                key = map["key"]?.let(::stringValue),
                value = map["value"]?.let(::displayValue),
                options = parseSettingOptions(map["options"]),
            )
        }
    }

    private fun parseSettingOptions(value: Any?): List<PluginSettingOption> {
        val rows = value as? List<*> ?: return emptyList()
        return rows.mapNotNull { item ->
            when (item) {
                is Map<*, *> -> {
                    val optionValue = item["value"]?.let(::displayValue)
                        ?: item["id"]?.let(::displayValue)
                        ?: return@mapNotNull null
                    val text = item["text"]?.let(::stringValue)
                        ?: item["label"]?.let(::stringValue)
                        ?: optionValue
                    PluginSettingOption(text = text, value = optionValue)
                }
                is String -> PluginSettingOption(text = item, value = item)
                null -> null
                else -> displayValue(item).let { PluginSettingOption(text = it, value = it) }
            }
        }
    }

    private fun stringValue(value: Any?): String = when (value) {
        is String -> value
        null -> ""
        else -> displayValue(value)
    }

    private fun displayValue(value: Any?): String = when (value) {
        null -> "null"
        is String -> value
        else -> MiniJson.write(value)
    }
}

private object MiniJson {

    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.skipWhitespace()
        require(reader.atEnd()) { "trailing JSON data" }
        return value
    }

    fun write(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean, is Number -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (key, item) ->
            quote(key.toString()) + ":" + write(item)
        }
        is List<*> -> value.joinToString(",", "[", "]") { write(it) }
        else -> quote(value.toString())
    }

    fun quote(value: String): String = buildString {
        append('"')
        for (character in value) {
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character < ' ') {
                    append("\\u").append(character.code.toString(16).padStart(4, '0'))
                } else {
                    append(character)
                }
            }
        }
        append('"')
    }

    private class Reader(private val text: String) {
        private var position = 0

        fun atEnd(): Boolean = position >= text.length

        fun skipWhitespace() {
            while (position < text.length && text[position].isWhitespace()) position++
        }

        fun value(): Any? {
            skipWhitespace()
            require(position < text.length) { "unexpected end of JSON" }
            return when (val character = text[position]) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> stringValue()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> {
                    require(character == '-' || character.isDigit()) { "unexpected JSON value" }
                    numberValue()
                }
            }
        }

        private fun objectValue(): Map<String, Any?> {
            position++ // {
            val result = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (consume('}')) return result
            while (true) {
                skipWhitespace()
                require(position < text.length && text[position] == '"') { "expected object key" }
                val key = stringValue()
                skipWhitespace()
                require(consume(':')) { "expected ':'" }
                result[key] = value()
                skipWhitespace()
                if (consume('}')) return result
                require(consume(',')) { "expected ',' or '}'" }
            }
        }

        private fun arrayValue(): List<Any?> {
            position++ // [
            val result = mutableListOf<Any?>()
            skipWhitespace()
            if (consume(']')) return result
            while (true) {
                result += value()
                skipWhitespace()
                if (consume(']')) return result
                require(consume(',')) { "expected ',' or ']'" }
            }
        }

        private fun stringValue(): String {
            require(consume('"')) { "expected string" }
            val result = StringBuilder()
            while (position < text.length) {
                val character = text[position++]
                when (character) {
                    '"' -> return result.toString()
                    '\\' -> {
                        require(position < text.length) { "unterminated escape" }
                        when (val escaped = text[position++]) {
                            '"', '\\', '/' -> result.append(escaped)
                            'b' -> result.append('\b')
                            'f' -> result.append('\u000C')
                            'n' -> result.append('\n')
                            'r' -> result.append('\r')
                            't' -> result.append('\t')
                            'u' -> {
                                require(position + 4 <= text.length) { "short unicode escape" }
                                result.append(text.substring(position, position + 4).toInt(16).toChar())
                                position += 4
                            }
                            else -> error("invalid escape")
                        }
                    }
                    else -> result.append(character)
                }
            }
            error("unterminated string")
        }

        private fun numberValue(): Number {
            val start = position
            if (text[position] == '-') position++
            while (position < text.length && text[position].isDigit()) position++
            if (position < text.length && text[position] == '.') {
                position++
                while (position < text.length && text[position].isDigit()) position++
            }
            if (position < text.length && (text[position] == 'e' || text[position] == 'E')) {
                position++
                if (position < text.length && (text[position] == '+' || text[position] == '-')) position++
                while (position < text.length && text[position].isDigit()) position++
            }
            return text.substring(start, position).toDouble()
        }

        private fun literal(expected: String, value: Any?): Any? {
            require(text.startsWith(expected, position)) { "invalid literal" }
            position += expected.length
            return value
        }

        private fun consume(character: Char): Boolean {
            if (position < text.length && text[position] == character) {
                position++
                return true
            }
            return false
        }
    }
}
