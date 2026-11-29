package com.ayurust.ui.strings

/**
 * Human-readable label for an event type produced by `telegram_admin_log`.
 *
 * Rust sends stable snake_case ids (`participant_join`, `change_title`, …) and
 * never user-facing text, so the translation lives here. The label table is
 * part of [UiStrings], which keeps the mapping a pure function of the type and
 * the active language: the same call renders English and Russian.
 *
 * Unknown types are prettified (see [prettifyAdminActionType]) so a new server
 * event stays visible instead of rendering blank.
 */
fun humanizeAdminAction(type: String): String = EnglishStrings.adminActionLabel(type)

/** Same mapping against an explicit language table, e.g. `LocalUiStrings.current`. */
fun humanizeAdminAction(type: String, strings: UiStrings): String =
    strings.adminActionLabel(type)

/**
 * Fallback for a type without a translation: `change_wallpaper` becomes
 * "Change wallpaper". Blank input yields "Unknown action" rather than "".
 */
fun prettifyAdminActionType(type: String): String {
    val words = type.split('_', '-', ' ', '.').filter { it.isNotEmpty() }
    if (words.isEmpty()) return "Unknown action"
    return words.joinToString(" ") { word -> word.replaceFirstChar { it.uppercaseChar() } }
}
