package com.ayurust.app.ui

import com.ayurust.feature.chats.translate.TranslateLanguage
import com.ayurust.feature.chats.translate.TranslationLanguages
import java.util.Locale

/** Download state of one ML Kit translation model. */
enum class TranslationModelStatus {
    DOWNLOADED,
    DOWNLOADING,
    AVAILABLE,
}

/**
 * Pure decisions behind [OfflineTranslationScreen].
 *
 * The screen keeps every Android dependency, so this object stays usable from
 * JVM tests without a `Context` or ML Kit.
 */
object TranslationScreenLogic {

    /**
     * Languages matching [query] by localized name, tag or English name.
     *
     * The comparison is case insensitive and a blank query returns [languages]
     * unchanged, so the list is never filtered out by a stray space.
     */
    fun filterLanguages(
        query: String,
        languages: List<TranslateLanguage> = TranslationLanguages.ALL,
    ): List<TranslateLanguage> {
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return languages
        return languages.filter { language ->
            language.tag.lowercase(Locale.ROOT).contains(needle) ||
                language.englishName.lowercase(Locale.ROOT).contains(needle) ||
                TranslationLanguages.displayName(language.tag).lowercase(Locale.ROOT)
                    .contains(needle)
        }
    }

    /**
     * Text of the "N of M" label.
     *
     * [template] carries `{downloaded}` and `{total}` placeholders (the string
     * table is not available here); counts are clamped so a racing refresh can
     * never show "60 of 59".
     */
    fun summary(
        downloaded: Int,
        total: Int,
        template: String = "{downloaded} / {total}",
    ): String {
        val safeTotal = total.coerceAtLeast(0)
        val safeDownloaded = downloaded.coerceIn(0, safeTotal)
        return template
            .replace("{downloaded}", safeDownloaded.toString())
            .replace("{total}", safeTotal.toString())
    }

    /** Download state of [tag] for the model list. */
    fun modelStatus(
        tag: String,
        downloaded: Set<String>,
        busy: Set<String>,
    ): TranslationModelStatus {
        val normalized = TranslationLanguages.normalize(tag) ?: tag
        val busyTags = busy.mapNotNullTo(mutableSetOf()) { TranslationLanguages.normalize(it) }
        if (normalized in busyTags) return TranslationModelStatus.DOWNLOADING
        val downloadedTags =
            downloaded.mapNotNullTo(mutableSetOf()) { TranslationLanguages.normalize(it) }
        return if (normalized in downloadedTags) {
            TranslationModelStatus.DOWNLOADED
        } else {
            TranslationModelStatus.AVAILABLE
        }
    }

    /**
     * Label of the target language row.
     *
     * An empty or unsupported [tag] means "system language" and renders as
     * `System (Russian)`, where [systemLabel] is localized by the caller.
     */
    fun targetLabel(
        tag: String,
        systemTag: String,
        locale: Locale = Locale.getDefault(),
        systemLabel: String = "Системный",
    ): String {
        val normalized = TranslationLanguages.normalize(tag)
        if (normalized == null) {
            val system = TranslationLanguages.normalize(systemTag)
                ?: TranslationLanguages.DEFAULT_TAG
            return "$systemLabel (${TranslationLanguages.displayName(system, locale)})"
        }
        return TranslationLanguages.displayName(normalized, locale)
    }
}
