package com.ayurust.feature.chats.translate

/**
 * One language supported by the on-device translator.
 *
 * @property tag BCP-47 style tag used by the application (for example `ru`).
 * @property code language code expected by ML Kit Translate. It matches [tag]
 *   for every supported language, including `he`, `id`, `no` and `tl`.
 * @property englishName English name shown when the system locale has no
 *   localized name for the language.
 */
data class TranslateLanguage(
    val tag: String,
    val code: String,
    val englishName: String,
)

/**
 * The 59 languages of the ML Kit on-device translation models.
 *
 * The list is deliberately pure Kotlin: the UI, the policy and the tests use it
 * without touching ML Kit classes, so it stays testable on the JVM.
 */
object TranslationLanguages {

    /** Language used when neither the setting nor the system provides one. */
    const val DEFAULT_TAG: String = "en"

    /**
     * Supported languages in the order published by ML Kit.
     *
     * `tag` and `code` are equal here; [normalize] is the single place that maps
     * legacy and regional tags onto these entries.
     */
    val ALL: List<TranslateLanguage> = listOf(
        TranslateLanguage("af", "af", "Afrikaans"),
        TranslateLanguage("sq", "sq", "Albanian"),
        TranslateLanguage("ar", "ar", "Arabic"),
        TranslateLanguage("be", "be", "Belarusian"),
        TranslateLanguage("bn", "bn", "Bengali"),
        TranslateLanguage("bg", "bg", "Bulgarian"),
        TranslateLanguage("ca", "ca", "Catalan"),
        TranslateLanguage("zh", "zh", "Chinese"),
        TranslateLanguage("hr", "hr", "Croatian"),
        TranslateLanguage("cs", "cs", "Czech"),
        TranslateLanguage("da", "da", "Danish"),
        TranslateLanguage("nl", "nl", "Dutch"),
        TranslateLanguage("en", "en", "English"),
        TranslateLanguage("eo", "eo", "Esperanto"),
        TranslateLanguage("et", "et", "Estonian"),
        TranslateLanguage("fi", "fi", "Finnish"),
        TranslateLanguage("fr", "fr", "French"),
        TranslateLanguage("gl", "gl", "Galician"),
        TranslateLanguage("ka", "ka", "Georgian"),
        TranslateLanguage("de", "de", "German"),
        TranslateLanguage("el", "el", "Greek"),
        TranslateLanguage("gu", "gu", "Gujarati"),
        TranslateLanguage("ht", "ht", "Haitian Creole"),
        TranslateLanguage("he", "he", "Hebrew"),
        TranslateLanguage("hi", "hi", "Hindi"),
        TranslateLanguage("hu", "hu", "Hungarian"),
        TranslateLanguage("is", "is", "Icelandic"),
        TranslateLanguage("id", "id", "Indonesian"),
        TranslateLanguage("ga", "ga", "Irish"),
        TranslateLanguage("it", "it", "Italian"),
        TranslateLanguage("ja", "ja", "Japanese"),
        TranslateLanguage("kn", "kn", "Kannada"),
        TranslateLanguage("ko", "ko", "Korean"),
        TranslateLanguage("lv", "lv", "Latvian"),
        TranslateLanguage("lt", "lt", "Lithuanian"),
        TranslateLanguage("mk", "mk", "Macedonian"),
        TranslateLanguage("ms", "ms", "Malay"),
        TranslateLanguage("mt", "mt", "Maltese"),
        TranslateLanguage("mr", "mr", "Marathi"),
        TranslateLanguage("no", "no", "Norwegian"),
        TranslateLanguage("fa", "fa", "Persian"),
        TranslateLanguage("pl", "pl", "Polish"),
        TranslateLanguage("pt", "pt", "Portuguese"),
        TranslateLanguage("ro", "ro", "Romanian"),
        TranslateLanguage("ru", "ru", "Russian"),
        TranslateLanguage("sk", "sk", "Slovak"),
        TranslateLanguage("sl", "sl", "Slovenian"),
        TranslateLanguage("es", "es", "Spanish"),
        TranslateLanguage("sw", "sw", "Swahili"),
        TranslateLanguage("sv", "sv", "Swedish"),
        TranslateLanguage("tl", "tl", "Tagalog"),
        TranslateLanguage("ta", "ta", "Tamil"),
        TranslateLanguage("te", "te", "Telugu"),
        TranslateLanguage("th", "th", "Thai"),
        TranslateLanguage("tr", "tr", "Turkish"),
        TranslateLanguage("uk", "uk", "Ukrainian"),
        TranslateLanguage("ur", "ur", "Urdu"),
        TranslateLanguage("vi", "vi", "Vietnamese"),
        TranslateLanguage("cy", "cy", "Welsh"),
    )

    private val byTag: Map<String, TranslateLanguage> = ALL.associateBy { it.tag }

    /**
     * Tags that the platform accepts but ML Kit models do not use directly.
     * Legacy ISO codes and the Philippine `fil` alias all land on an ML Kit code.
     */
    private val aliases: Map<String, String> = mapOf(
        "iw" to "he",
        "in" to "id",
        "nb" to "no",
        "fil" to "tl",
    )

    /**
     * Finds the supported language behind [tag] after normalization.
     *
     * @return the matching entry or `null` when the language has no ML Kit model.
     */
    fun find(tag: String?): TranslateLanguage? {
        val normalized = normalize(tag) ?: return null
        return byTag[normalized]
    }

    /**
     * Reduces a platform tag to a supported ML Kit tag.
     *
     * Regions, scripts and encodings are stripped (`ru-RU` becomes `ru`,
     * `zh-Hans` and `zh-TW` become `zh`), legacy codes are remapped
     * (`iw` becomes `he`, `in` becomes `id`, `nb` becomes `no`, `fil` becomes
     * `tl`), and the comparison is case insensitive.
     *
     * @return the normalized tag or `null` when the language is unsupported.
     */
    fun normalize(tag: String?): String? {
        val raw = tag?.trim()?.lowercase() ?: return null
        if (raw.isEmpty()) return null
        val primary = raw.replace('_', '-').substringBefore('-')
        if (primary.isEmpty()) return null
        val mapped = aliases[primary] ?: primary
        return if (byTag.containsKey(mapped)) mapped else null
    }

    /**
     * Human readable name of [tag] in [locale].
     *
     * Falls back to [TranslateLanguage.englishName] when the locale has no
     * localized name, and to the trimmed input for unknown tags.
     */
    fun displayName(
        tag: String,
        locale: java.util.Locale = java.util.Locale.getDefault(),
    ): String {
        val language = find(tag) ?: return tag.trim()
        val localized = java.util.Locale.forLanguageTag(language.tag).getDisplayLanguage(locale)
        return if (localized.isBlank() || localized.equals(language.tag, ignoreCase = true)) {
            language.englishName
        } else {
            localized
        }
    }

    /** Whether [tag] can be translated on-device. */
    fun isSupported(tag: String?): Boolean = find(tag) != null
}
