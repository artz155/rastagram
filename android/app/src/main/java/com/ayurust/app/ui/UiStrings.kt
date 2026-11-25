package com.ayurust.app.ui

import androidx.compose.runtime.Composable

/**
 * The string table lives in `core:ui` (`com.ayurust.ui.strings`) because feature
 * modules such as `feature:chats` render it through [LocalUiStrings] but cannot
 * depend on the app module. These aliases keep every existing
 * `com.ayurust.app.ui` call site working unchanged.
 */
typealias UiStrings = com.ayurust.ui.strings.UiStrings

val EnglishStrings: UiStrings = com.ayurust.ui.strings.EnglishStrings

val RussianStrings: UiStrings = com.ayurust.ui.strings.RussianStrings

val LocalUiStrings = com.ayurust.ui.strings.LocalUiStrings

/** Provides the string table, optionally overriding the system language. */
@Composable
fun ProvideUiStrings(language: String? = null, content: @Composable () -> Unit) {
    com.ayurust.ui.strings.ProvideUiStrings(language = language, content = content)
}
