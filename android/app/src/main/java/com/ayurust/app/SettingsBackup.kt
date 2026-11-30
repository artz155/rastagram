package com.ayurust.app

import android.content.Context
import android.net.Uri
import com.ayurust.app.security.Appearance
import com.ayurust.app.security.SafStreams
import com.ayurust.app.security.TranslationSettings
import com.ayurust.feature.chats.ChatRowSwipePolicy
import com.ayurust.feature.chats.GestureAction
import com.ayurust.feature.chats.media.AutoDownloadNetwork
import com.ayurust.feature.chats.media.AutoDownloadPolicy
import com.ayurust.feature.chats.translate.TranslationMode
import com.ayurust.feature.chats.translate.TranslationPolicy
import com.ayurust.ui.components.FolderCounterMode
import com.ayurust.ui.components.FolderTabMode
import com.ayurust.ui.components.WallpaperEffectsPolicy
import com.ayurust.ui.components.WallpaperStyle
import com.ayurust.ui.theme.AyuAccent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.InputStream

/**
 * Local backup of the portable UI preferences: appearance, auto-download,
 * notifications, language and the media cache quota. The Rust database
 * (messages, ghosts settings), accounts, credentials and device-local files are
 * not part of this file.
 */
object SettingsBackup {

    /** Hard limit applied before a backup from SAF is fully loaded. */
    const val MAX_BACKUP_BYTES = 256 * 1024

    /** Raised instead of parsing a document above [MAX_BACKUP_BYTES]. */
    class BackupTooLargeException internal constructor() :
        IllegalArgumentException("settings backup is too large")

    private const val FORMAT = 1
    private const val MAX_QUOTA_MB = 1_048_576L

    /**
     * Only portable keys written by the settings UI, with the exact type and
     * value range each owner accepts. Private or device-bound data is
     * deliberately excluded:
     *
     * - `ayu_secrets` (api id/hash, wrapped session keys), `ayu_accounts`
     *   (phones, user ids, names), `app_lock` (PIN salt/hash) and the session
     *   database/session files never leave the device;
     * - `imported_theme` points at a local wallpaper/theme file;
     * - `updates` is an update-feed address, not a portable preference;
     * - `appearance/custom_font_path` and `custom_font_name` plus
     *   `use_system_fonts` describe a font copied into this device's private
     *   storage and cannot be restored elsewhere;
     * - notification/unread bookkeeping (`notifications`, update baseline) is
     *   runtime state, not a setting.
     */
    private val SCHEMA: Map<String, Map<String, Rule>> = mapOf(
        "appearance" to mapOf(
            "theme_mode" to EnumeratedRule(Appearance.Mode.entries.map { it.name }.toSet()),
            "text_scale" to FloatRule(0.8f, 1.4f),
            "chat_wallpaper_blur" to IntRule(
                WallpaperEffectsPolicy.MIN_BLUR_DP.toInt(),
                WallpaperEffectsPolicy.MAX_BLUR_DP.toInt(),
            ),
            "chat_wallpaper_dim" to IntRule(
                WallpaperEffectsPolicy.MIN_DIM_PERCENT,
                WallpaperEffectsPolicy.MAX_DIM_PERCENT,
            ),
            "chat_swipe_actions" to BooleanRule,
            "chat_swipe_right_action" to EnumeratedRule(ChatRowSwipePolicy.backupNames),
            "chat_swipe_left_action" to EnumeratedRule(ChatRowSwipePolicy.backupNames),
            "accent_colour" to EnumeratedRule(AyuAccent.entries.map { it.name }.toSet()),
            "chat_wallpaper" to EnumeratedRule(WallpaperStyle.entries.map { it.name }.toSet()),
            "show_stories" to BooleanRule,
            "folder_counters" to BooleanRule,
            "center_chat_title" to BooleanRule,
            "folder_icons" to BooleanRule,
            "underline_active_folder" to BooleanRule,
            "folder_tab_mode" to EnumeratedRule(FolderTabMode.entries.map { it.name }.toSet()),
            "folder_counter_mode" to EnumeratedRule(
                FolderCounterMode.entries.map { it.name }.toSet(),
            ),
            "hide_all_chats_tab" to BooleanRule,
            "hide_archive_row" to BooleanRule,
            "block_archive_unarchive_swipe" to BooleanRule,
            "hide_new_message_fab" to BooleanRule,
            "ghost_shortcut" to BooleanRule,
            "archive_shortcut" to BooleanRule,
            "rounded_chat_avatars" to BooleanRule,
            "bottom_navigation" to BooleanRule,
            "show_message_reactions" to BooleanRule,
            "less_rounded_text_bubbles" to BooleanRule,
            "reduced_stickers" to BooleanRule,
            "compact_chat_rows" to BooleanRule,
            "show_chat_previews" to BooleanRule,
            "reduce_ayu_motion" to BooleanRule,
            "quick_transitions" to BooleanRule,
            "hide_keyboard_on_scroll" to BooleanRule,
            "search_in_top_bar" to BooleanRule,
            "swipe_to_reply" to BooleanRule,
            "double_tap_to_reply" to BooleanRule,
            "gesture_double_tap_action" to EnumeratedRule(
                setOf(
                    GestureAction.NONE.name,
                    GestureAction.REPLY.name,
                    GestureAction.REACTION.name,
                ),
            ),
            "gesture_swipe_right_action" to EnumeratedRule(
                setOf(
                    GestureAction.NONE.name,
                    GestureAction.REPLY.name,
                    GestureAction.PIN.name,
                ),
            ),
            "gesture_swipe_left_action" to EnumeratedRule(
                setOf(
                    GestureAction.NONE.name,
                    GestureAction.REPLY.name,
                    GestureAction.PIN.name,
                ),
            ),
            "archive_on_mute" to BooleanRule,
            "unarchive_on_unmute" to BooleanRule,
            "keep_archived_on_open" to BooleanRule,
        ),
        "auto_download" to mapOf(
            "auto_download_photo" to EnumeratedRule(backupNetworks()),
            "auto_download_video" to EnumeratedRule(backupNetworks()),
            "auto_download_files" to EnumeratedRule(backupNetworks()),
            "auto_download_video_max_mb" to IntRule(AutoDownloadPolicy.LIMIT_MB_OPTIONS.toSet()),
            "auto_download_file_max_mb" to IntRule(AutoDownloadPolicy.LIMIT_MB_OPTIONS.toSet()),
        ),
        "notification_settings" to mapOf(
            "enabled" to BooleanRule,
            "preview_text" to BooleanRule,
            "screen_off_only" to BooleanRule,
        ),
        "language" to mapOf(
            "ui" to EnumeratedRule(setOf("en", "ru")),
        ),
        "translation" to mapOf(
            "mode" to EnumeratedRule(TranslationMode.entries.map { it.name }.toSet()),
            "target" to LanguageTagRule,
            "auto_incoming" to BooleanRule,
            "wifi_only" to BooleanRule,
        ),
        "media_cache" to mapOf(
            "quota_mb" to LongRule(0L, MAX_QUOTA_MB),
        ),
    )

    private fun backupNetworks(): Set<String> =
        AutoDownloadNetwork.entries.mapTo(LinkedHashSet()) { it.storageValue }

    fun export(context: Context): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        val prefsJson = JSONObject()
        for ((group, rules) in SCHEMA) {
            val prefs = context.getSharedPreferences(group, Context.MODE_PRIVATE)
            val values = JSONObject()
            for ((key, rule) in rules) {
                if (!prefs.contains(key)) continue
                val stored = prefs.all[key] ?: continue
                val encoded = runCatching { rule.decode(stored) }.getOrNull() ?: continue
                when (encoded) {
                    is String -> values.put(key, encoded)
                    is Boolean -> values.put(key, encoded)
                    is Int -> values.put(key, encoded)
                    is Float -> values.put(key, encoded.toDouble())
                    is Long -> values.put(key, encoded)
                    else -> continue
                }
            }
            prefsJson.put(group, values)
        }
        root.put("prefs", prefsJson)
        return root.toString(2)
    }

    /** Reads at most [MAX_BACKUP_BYTES]; larger input is rejected before parsing. */
    fun readLimited(input: InputStream): String = try {
        SafStreams.readUtf8(input, MAX_BACKUP_BYTES.toLong())
    } catch (_: SafStreams.LimitExceededException) {
        throw BackupTooLargeException()
    }

    /** Opens a local content URI and restores it entirely off the UI thread. */
    suspend fun restoreFromUri(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        val raw = context.contentResolver.openInputStream(uri)
            ?.use { readLimited(it) }
            ?: invalidBackup()
        // The account may have been switched while the document was read; do
        // not apply a stale restore in that case.
        ensureActive()
        restore(context, raw)
    }

    /**
     * Writes the portable backup to a user-selected document, off the UI thread.
     * The serialized document is checked against the same limit as an import so
     * a later restore cannot be rejected by our own writer.
     */
    suspend fun exportToUri(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val json = export(context)
        ensureActive()
        if (json.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            throw BackupTooLargeException()
        }
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: error("cannot open backup destination")
        stream.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(json) }
    }

    /**
     * Validates the whole backup before touching any preference. Unknown keys
     * and groups are ignored for forward compatibility; a known key with the
     * wrong type or an out-of-range value rejects the whole restore. Returns
     * the number of known keys written.
     */
    fun restore(context: Context, raw: String): Int {
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) invalidBackup()
        val root = try {
            val tokener = JSONTokener(raw)
            val parsed = tokener.nextValue()
            if (parsed !is JSONObject) invalidBackup()
            // org.json is lenient; this only checks that the parser consumed the
            // whole input, not that the document is strict RFC 8259 JSON.
            if (tokener.nextClean() != '\u0000') invalidBackup()
            parsed
        } catch (_: JSONException) {
            invalidBackup()
        }
        val formatValue = root.opt("format")
        val formatNumber = formatValue as? Number
        if (formatNumber == null ||
            (formatValue !is Int && formatValue !is Long) ||
            formatNumber.toLong() != FORMAT.toLong()
        ) {
            invalidBackup()
        }
        val prefsJson = root.optJSONObject("prefs") ?: invalidBackup()

        val pending = mutableListOf<PendingValue>()
        for ((group, rules) in SCHEMA) {
            if (!prefsJson.has(group)) continue
            val values = prefsJson.optJSONObject(group) ?: invalidBackup()
            for ((key, rule) in rules) {
                if (!values.has(key)) continue
                pending += PendingValue(group, key, rule.decode(values.get(key)))
            }
        }

        var restored = 0
        pending.groupBy { it.group }.forEach { (group, values) ->
            val editor = context.getSharedPreferences(group, Context.MODE_PRIVATE).edit()
            values.forEach { pendingValue ->
                when (val value = pendingValue.value) {
                    is String -> editor.putString(pendingValue.key, value)
                    is Boolean -> editor.putBoolean(pendingValue.key, value)
                    is Int -> editor.putInt(pendingValue.key, value)
                    is Float -> editor.putFloat(pendingValue.key, value)
                    is Long -> editor.putLong(pendingValue.key, value)
                    else -> invalidBackup()
                }
                restored += 1
            }
            editor.apply()
        }
        return restored
    }

    private data class PendingValue(val group: String, val key: String, val value: Any)

    private sealed interface Rule {
        fun decode(value: Any?): Any
    }

    private object BooleanRule : Rule {
        override fun decode(value: Any?): Boolean = value as? Boolean ?: invalidBackup()
    }

    private class EnumeratedRule(private val allowed: Set<String>) : Rule {
        override fun decode(value: Any?): String {
            val text = value as? String ?: invalidBackup()
            if (text !in allowed) invalidBackup()
            return text
        }
    }

    /**
     * Translation target: an empty string means "system language", anything else
     * must be a tag with an ML Kit model. The stored value is normalized so a
     * backup with `ru-RU` restores as the portable `ru`.
     */
    private object LanguageTagRule : Rule {
        override fun decode(value: Any?): String {
            val text = value as? String ?: invalidBackup()
            if (!TranslationSettings.isPortableTarget(text)) invalidBackup()
            return TranslationPolicy.sanitizeTarget(text)
        }
    }

    private class FloatRule(private val min: Float, private val max: Float) : Rule {
        override fun decode(value: Any?): Float {
            val number = value as? Number ?: invalidBackup()
            val result = number.toFloat()
            if (!result.isFinite() || result < min || result > max) invalidBackup()
            return result
        }
    }

    /**
     * Integer preferences must be restored with [android.content.SharedPreferences.Editor.putInt];
     * writing a Long instead makes the owner's `getInt` throw a ClassCastException.
     */
    private class IntRule(private val allowed: Set<Int>) : Rule {
        constructor(min: Int, max: Int) : this((min..max).toSet())

        override fun decode(value: Any?): Int {
            val result = when (value) {
                is Int -> value
                is Long -> {
                    if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) invalidBackup()
                    value.toInt()
                }
                else -> invalidBackup()
            }
            if (result !in allowed) invalidBackup()
            return result
        }
    }

    private class LongRule(private val min: Long, private val max: Long) : Rule {
        override fun decode(value: Any?): Long {
            val result = when (value) {
                is Int -> value.toLong()
                is Long -> value
                else -> invalidBackup()
            }
            if (result < min || result > max) invalidBackup()
            return result
        }
    }

    private fun invalidBackup(): Nothing =
        throw IllegalArgumentException("invalid settings backup")
}
