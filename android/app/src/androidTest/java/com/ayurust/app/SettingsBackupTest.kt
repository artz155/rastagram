package com.ayurust.app

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ayurust.app.security.Appearance
import com.ayurust.app.security.AutoDownloadSettings as StoredAutoDownloadSettings
import com.ayurust.data.cache.MediaCacheSettings
import com.ayurust.feature.chats.ChatSwipeAction
import com.ayurust.feature.chats.GestureAction
import com.ayurust.feature.chats.media.AutoDownloadKind
import com.ayurust.feature.chats.media.AutoDownloadNetwork
import com.ayurust.feature.chats.media.AutoDownloadPolicy
import com.ayurust.ui.components.FolderCounterMode
import com.ayurust.ui.components.FolderTabMode
import com.ayurust.ui.components.WallpaperStyle
import com.ayurust.ui.theme.AyuAccent
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

/** Schema, atomicity and compatibility checks for local settings restore. */
@RunWith(AndroidJUnit4::class)
class SettingsBackupTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val excludedAppearanceKeys = setOf(
        "use_system_fonts",
        "custom_font_path",
        "custom_font_name",
    )

    private val safeKeys = mapOf(
        "appearance" to listOf(
            "theme_mode",
            "text_scale",
            "use_system_fonts",
            "custom_font_path",
            "custom_font_name",
            "chat_wallpaper_blur",
            "chat_wallpaper_dim",
            "chat_swipe_actions",
            "chat_swipe_right_action",
            "chat_swipe_left_action",
            "accent_colour",
            "chat_wallpaper",
            "show_stories",
            "folder_counters",
            "center_chat_title",
            "folder_icons",
            "underline_active_folder",
            "folder_tab_mode",
            "folder_counter_mode",
            "hide_all_chats_tab",
            "hide_archive_row",
            "block_archive_unarchive_swipe",
            "hide_new_message_fab",
            "ghost_shortcut",
            "archive_shortcut",
            "rounded_chat_avatars",
            "bottom_navigation",
            "show_message_reactions",
            "less_rounded_text_bubbles",
            "reduced_stickers",
            "compact_chat_rows",
            "show_chat_previews",
            "reduce_ayu_motion",
            "quick_transitions",
            "hide_keyboard_on_scroll",
            "swipe_to_reply",
            "double_tap_to_reply",
            "gesture_double_tap_action",
            "gesture_swipe_right_action",
            "gesture_swipe_left_action",
            "search_in_top_bar",
            "archive_on_mute",
            "unarchive_on_unmute",
            "keep_archived_on_open",
        ),
        "auto_download" to listOf(
            "auto_download_photo",
            "auto_download_video",
            "auto_download_files",
            "auto_download_video_max_mb",
            "auto_download_file_max_mb",
        ),
        "notification_settings" to listOf("enabled", "preview_text", "screen_off_only"),
        "language" to listOf("ui"),
        "media_cache" to listOf("quota_mb"),
    )

    private fun snapshot(): Map<String, Map<String, Any?>> = safeKeys.mapValues { (group, keys) ->
        val prefs = context.getSharedPreferences(group, Context.MODE_PRIVATE)
        keys.associateWith { key -> prefs.all[key] }
    }

    private fun restoreSnapshot(snapshot: Map<String, Map<String, Any?>>) {
        snapshot.forEach { (group, values) ->
            val editor = context.getSharedPreferences(group, Context.MODE_PRIVATE).edit()
            values.forEach { (key, value) ->
                when (value) {
                    null -> editor.remove(key)
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    else -> error("unexpected preference type")
                }
            }
            editor.apply()
        }
    }

    private fun writePreferences(group: String, values: Map<String, Any>) {
        val editor = context.getSharedPreferences(group, Context.MODE_PRIVATE).edit()
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                else -> error("unexpected preference type")
            }
        }
        editor.apply()
    }

    private fun rawSnapshot(groups: List<String>): Map<String, Map<String, Any?>> =
        groups.associateWith { group ->
            context.getSharedPreferences(group, Context.MODE_PRIVATE).all.toMap()
        }

    private fun restoreRawSnapshot(snapshot: Map<String, Map<String, Any?>>) {
        snapshot.forEach { (group, values) ->
            val editor = context.getSharedPreferences(group, Context.MODE_PRIVATE)
                .edit()
                .clear()
            values.forEach { (key, value) ->
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(
                        key,
                        value.filterIsInstance<String>().toSet(),
                    )
                    else -> error("unexpected preference type")
                }
            }
            editor.apply()
        }
    }

    @Test
    fun wrongTypeRejectsTheWholeBackupWithoutPartialWrites() {
        val original = snapshot()
        try {
            Appearance(context).apply {
                updateMode(Appearance.Mode.SYSTEM)
                updateShowStories(true)
            }
            val raw = """
                {"format":1,"prefs":{"appearance":{
                  "theme_mode":"DARK",
                  "show_stories":"yes"
                }}}
            """.trimIndent()

            assertThrows(IllegalArgumentException::class.java) {
                SettingsBackup.restore(context, raw)
            }

            assertEquals(Appearance.Mode.SYSTEM, Appearance(context).mode)
            assertTrue(Appearance(context).showStories)
            val stored = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .all["show_stories"]
            assertTrue(stored is Boolean)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun invalidKnownValueRejectsTheWholeBackup() {
        val original = snapshot()
        try {
            Appearance(context).apply {
                updateMode(Appearance.Mode.SYSTEM)
                updateShowStories(true)
            }
            val raw = """
                {"format":1,"prefs":{"appearance":{
                  "theme_mode":"NIGHT",
                  "show_stories":false
                }}}
            """.trimIndent()

            assertThrows(IllegalArgumentException::class.java) {
                SettingsBackup.restore(context, raw)
            }

            assertEquals(Appearance.Mode.SYSTEM, Appearance(context).mode)
            assertTrue(Appearance(context).showStories)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun malformedJsonLeavesPreferencesUntouched() {
        val original = snapshot()
        try {
            Appearance(context).updateMode(Appearance.Mode.LIGHT)
            val raw = """{"format":1,"prefs":"""

            assertThrows(IllegalArgumentException::class.java) {
                SettingsBackup.restore(context, raw)
            }

            assertEquals(Appearance.Mode.LIGHT, Appearance(context).mode)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun trailingJunkAfterValidJsonIsRejectedBeforeAnyWrite() {
        val original = snapshot()
        try {
            Appearance(context).updateMode(Appearance.Mode.LIGHT)
            val raw = """
                {"format":1,"prefs":{"appearance":{"theme_mode":"DARK"}}} trailing
            """.trimIndent()

            assertThrows(IllegalArgumentException::class.java) {
                SettingsBackup.restore(context, raw)
            }

            assertEquals(Appearance.Mode.LIGHT, Appearance(context).mode)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun oversizedBackupIsRejectedBeforeParsing() {
        val oversized = ByteArray(SettingsBackup.MAX_BACKUP_BYTES + 1) { 'x'.code.toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsBackup.readLimited(ByteArrayInputStream(oversized))
        }

        assertThrows(IllegalArgumentException::class.java) {
            SettingsBackup.restore(context, "x".repeat(SettingsBackup.MAX_BACKUP_BYTES + 1))
        }
    }

    @Test
    fun restoreFromLocalContentUriReadsAndAppliesBackup() {
        val original = snapshot()
        val file = File(context.cacheDir, "media/import-test.json")
        try {
            file.parentFile?.mkdirs()
            file.writeText(
                """{"format":1,"prefs":{"appearance":{"show_stories":false}}}""",
            )
            Appearance(context).updateShowStories(true)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.files",
                file,
            )

            val restored = runBlocking {
                SettingsBackup.restoreFromUri(context, uri)
            }

            assertEquals(1, restored)
            assertFalse(Appearance(context).showStories)
        } finally {
            file.delete()
            restoreSnapshot(original)
        }
    }

    @Test
    fun exportContainsOnlySchemaValidKeys() {
        val original = snapshot()
        val appearancePrefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        try {
            Appearance(context).updateMode(Appearance.Mode.LIGHT)
            appearancePrefs.edit()
                .putString("legacy_unknown", "secret")
                .putString("show_stories", "not-a-boolean")
                .apply()

            val exported = JSONObject(SettingsBackup.export(context))
            val appearance = exported.getJSONObject("prefs").getJSONObject("appearance")

            assertEquals("LIGHT", appearance.getString("theme_mode"))
            assertFalse(appearance.has("show_stories"))
            assertFalse(appearance.has("legacy_unknown"))
        } finally {
            appearancePrefs.edit().remove("legacy_unknown").apply()
            restoreSnapshot(original)
        }
    }

    @Test
    fun unknownKeysAndGroupsAreIgnoredWhileKnownKeysApply() {
        val original = snapshot()
        try {
            Appearance(context).updateShowStories(true)
            val raw = """
                {"format":1,"prefs":{
                  "appearance":{"show_stories":false,"future_switch":true},
                  "future_group":{"payload":"ignored"}
                }}
            """.trimIndent()

            val restored = SettingsBackup.restore(context, raw)

            assertEquals(1, restored)
            assertFalse(Appearance(context).showStories)
            val appearancePrefs = context.getSharedPreferences(
                "appearance",
                Context.MODE_PRIVATE,
            )
            assertFalse(appearancePrefs.contains("future_switch"))
            val futurePrefs = context.getSharedPreferences(
                "future_group",
                Context.MODE_PRIVATE,
            )
            assertTrue(futurePrefs.all.isEmpty())
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun backupWithoutNewFieldKeepsTheCurrentChoice() {
        val original = snapshot()
        try {
            Appearance(context).updateLessRoundedTextBubbles(true)
            val legacy = JSONObject()
                .put("format", 1)
                .put(
                    "prefs",
                    JSONObject().put(
                        "appearance",
                        JSONObject().put("theme_mode", Appearance.Mode.LIGHT.name),
                    ),
                )

            assertEquals(1, SettingsBackup.restore(context, legacy.toString()))
            assertEquals(Appearance.Mode.LIGHT, Appearance(context).mode)
            assertTrue(Appearance(context).lessRoundedTextBubbles)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun chatRowSwipeActionsRoundTripRejectUnknownValuesAndTolerateOldBackups() {
        val original = snapshot()
        try {
            Appearance(context).apply {
                updateChatSwipeRightAction(ChatSwipeAction.DELETE)
                updateChatSwipeLeftAction(ChatSwipeAction.NONE)
            }

            val backup = SettingsBackup.export(context)
            Appearance(context).apply {
                updateChatSwipeRightAction(ChatSwipeAction.ARCHIVE)
                updateChatSwipeLeftAction(ChatSwipeAction.MUTE)
            }

            SettingsBackup.restore(context, backup)
            assertEquals(ChatSwipeAction.DELETE, Appearance(context).chatSwipeRightAction)
            assertEquals(ChatSwipeAction.NONE, Appearance(context).chatSwipeLeftAction)

            val invalid = """
                {"format":1,"prefs":{"appearance":{
                  "chat_swipe_right_action":"SUPER_SWIPE"
                }}}
            """.trimIndent()
            assertThrows(IllegalArgumentException::class.java) {
                SettingsBackup.restore(context, invalid)
            }
            assertEquals(ChatSwipeAction.DELETE, Appearance(context).chatSwipeRightAction)

            // A backup written before these keys existed keeps the current choice.
            val legacy = """
                {"format":1,"prefs":{"appearance":{"theme_mode":"LIGHT"}}}
            """.trimIndent()
            SettingsBackup.restore(context, legacy)
            assertEquals(ChatSwipeAction.DELETE, Appearance(context).chatSwipeRightAction)
            assertEquals(ChatSwipeAction.NONE, Appearance(context).chatSwipeLeftAction)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun exportSchemaCoversEveryPortableSettingsKey() {
        val original = snapshot()
        try {
            val appearanceValues = mapOf<String, Any>(
                "theme_mode" to Appearance.Mode.DARK.name,
                "text_scale" to 1.1f,
                "chat_wallpaper_blur" to 12,
                "chat_wallpaper_dim" to 35,
                "chat_swipe_actions" to true,
                "chat_swipe_right_action" to ChatSwipeAction.ARCHIVE.name,
                "chat_swipe_left_action" to ChatSwipeAction.MUTE.name,
                "accent_colour" to AyuAccent.BLUE.name,
                "chat_wallpaper" to WallpaperStyle.PATTERN.name,
                "show_stories" to true,
                "folder_counters" to false,
                "center_chat_title" to true,
                "folder_icons" to true,
                "underline_active_folder" to false,
                "folder_tab_mode" to FolderTabMode.ICONS.name,
                "folder_counter_mode" to FolderCounterMode.HIDDEN.name,
                "hide_all_chats_tab" to true,
                "hide_archive_row" to true,
                "block_archive_unarchive_swipe" to true,
                "hide_new_message_fab" to true,
                "ghost_shortcut" to false,
                "archive_shortcut" to false,
                "rounded_chat_avatars" to true,
                "bottom_navigation" to false,
                "show_message_reactions" to false,
                "less_rounded_text_bubbles" to true,
                "reduced_stickers" to true,
                "compact_chat_rows" to true,
                "show_chat_previews" to false,
                "reduce_ayu_motion" to true,
                "quick_transitions" to true,
                "hide_keyboard_on_scroll" to true,
                "swipe_to_reply" to false,
                "double_tap_to_reply" to true,
                "gesture_double_tap_action" to GestureAction.REPLY.name,
                "gesture_swipe_right_action" to GestureAction.PIN.name,
                "gesture_swipe_left_action" to GestureAction.NONE.name,
                "search_in_top_bar" to false,
                "archive_on_mute" to true,
                "unarchive_on_unmute" to true,
                "keep_archived_on_open" to false,
            )
            val autoDownloadValues = mapOf<String, Any>(
                "auto_download_photo" to AutoDownloadNetwork.WIFI_AND_MOBILE.storageValue,
                "auto_download_video" to AutoDownloadNetwork.WIFI_ONLY.storageValue,
                "auto_download_files" to AutoDownloadNetwork.NEVER.storageValue,
                "auto_download_video_max_mb" to 50,
                "auto_download_file_max_mb" to 5,
            )
            writePreferences("appearance", appearanceValues)
            writePreferences("auto_download", autoDownloadValues)

            val raw = SettingsBackup.export(context)
            val prefs = JSONObject(raw).getJSONObject("prefs")
            val exportedAppearance = prefs.getJSONObject("appearance")

            assertEquals(
                appearanceValues.keys,
                exportedAppearance.keys().asSequence().toSet(),
            )
            assertEquals(
                autoDownloadValues.keys,
                prefs.getJSONObject("auto_download").keys().asSequence().toSet(),
            )
            excludedAppearanceKeys.forEach { key ->
                assertFalse(exportedAppearance.has(key))
            }
            assertTrue(raw.toByteArray(Charsets.UTF_8).size < SettingsBackup.MAX_BACKUP_BYTES)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun newAppearanceSettingsRoundTripWithTheirPreferenceTypes() {
        val original = snapshot()
        try {
            Appearance(context).apply {
                updateWallpaperBlur(18)
                updateWallpaperDim(60)
                updateFolderTabMode(FolderTabMode.TITLES)
                updateFolderCounterMode(FolderCounterMode.UNMUTED_ONLY)
                updateHideAllChatsTab(true)
                updateHideArchiveFromChatList(true)
                updateBlockArchiveUnarchiveSwipe(true)
                updateHideNewMessageFab(true)
                updateArchiveOnMute(true)
                updateUnarchiveOnUnmute(true)
                updateKeepArchivedOnOpen(false)
            }

            val backup = SettingsBackup.export(context)

            Appearance(context).apply {
                updateWallpaperBlur(0)
                updateWallpaperDim(0)
                updateFolderTabMode(FolderTabMode.ICONS)
                updateFolderCounterMode(FolderCounterMode.ALL_UNREAD)
                updateHideAllChatsTab(false)
                updateHideArchiveFromChatList(false)
                updateBlockArchiveUnarchiveSwipe(false)
                updateHideNewMessageFab(false)
                updateArchiveOnMute(false)
                updateUnarchiveOnUnmute(false)
                updateKeepArchivedOnOpen(true)
            }

            assertTrue(SettingsBackup.restore(context, backup) >= 11)

            val appearance = Appearance(context)
            assertEquals(18, appearance.wallpaperBlur)
            assertEquals(60, appearance.wallpaperDim)
            assertEquals(FolderTabMode.TITLES, appearance.folderTabMode)
            assertEquals(FolderCounterMode.UNMUTED_ONLY, appearance.folderCounterMode)
            assertTrue(appearance.hideAllChatsTab)
            assertTrue(appearance.hideArchiveFromChatList)
            assertTrue(appearance.blockArchiveUnarchiveSwipe)
            assertTrue(appearance.hideNewMessageFab)
            assertTrue(appearance.archiveOnMute)
            assertTrue(appearance.unarchiveOnUnmute)
            assertFalse(appearance.keepArchivedOnOpen)

            // The sliders are stored as ints; a Long would break getInt().
            val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
            assertEquals(18, prefs.getInt("chat_wallpaper_blur", -1))
            assertEquals(60, prefs.getInt("chat_wallpaper_dim", -1))
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun autoDownloadSettingsRoundTrip() {
        val original = snapshot()
        try {
            val settings = StoredAutoDownloadSettings(context)
            settings.setNetwork(AutoDownloadKind.PHOTO, AutoDownloadNetwork.NEVER)
            settings.setNetwork(AutoDownloadKind.VIDEO, AutoDownloadNetwork.WIFI_ONLY)
            settings.setNetwork(AutoDownloadKind.FILE, AutoDownloadNetwork.WIFI_AND_MOBILE)
            settings.setLimitMb(AutoDownloadKind.VIDEO, 50)
            settings.setLimitMb(AutoDownloadKind.FILE, 5)

            val backup = SettingsBackup.export(context)

            settings.setNetwork(AutoDownloadKind.PHOTO, AutoDownloadNetwork.WIFI_ONLY)
            settings.setNetwork(AutoDownloadKind.VIDEO, AutoDownloadNetwork.WIFI_AND_MOBILE)
            settings.setNetwork(AutoDownloadKind.FILE, AutoDownloadNetwork.NEVER)
            settings.setLimitMb(AutoDownloadKind.VIDEO, 10)
            settings.setLimitMb(AutoDownloadKind.FILE, 50)

            assertTrue(SettingsBackup.restore(context, backup) >= 5)

            val restored = StoredAutoDownloadSettings(context).read()
            assertEquals(AutoDownloadNetwork.NEVER, restored.photo)
            assertEquals(AutoDownloadNetwork.WIFI_ONLY, restored.video)
            assertEquals(AutoDownloadNetwork.WIFI_AND_MOBILE, restored.file)
            assertEquals(50L * AutoDownloadPolicy.MEGABYTE, restored.videoMaxBytes)
            assertEquals(5L * AutoDownloadPolicy.MEGABYTE, restored.fileMaxBytes)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun backupWithoutNewSettingsKeepsTheCurrentChoices() {
        val original = snapshot()
        try {
            Appearance(context).apply {
                updateWallpaperBlur(14)
                updateWallpaperDim(45)
                updateFolderTabMode(FolderTabMode.TITLES)
                updateFolderCounterMode(FolderCounterMode.HIDDEN)
                updateHideAllChatsTab(true)
                updateHideArchiveFromChatList(true)
                updateBlockArchiveUnarchiveSwipe(true)
                updateHideNewMessageFab(true)
                updateArchiveOnMute(true)
                updateUnarchiveOnUnmute(true)
                updateKeepArchivedOnOpen(false)
            }
            StoredAutoDownloadSettings(context).apply {
                setNetwork(AutoDownloadKind.PHOTO, AutoDownloadNetwork.NEVER)
                setNetwork(AutoDownloadKind.VIDEO, AutoDownloadNetwork.WIFI_ONLY)
                setNetwork(AutoDownloadKind.FILE, AutoDownloadNetwork.WIFI_AND_MOBILE)
                setLimitMb(AutoDownloadKind.VIDEO, 50)
                setLimitMb(AutoDownloadKind.FILE, 5)
            }

            val legacy = """
                {"format":1,"prefs":{"appearance":{"theme_mode":"LIGHT"}}}
            """.trimIndent()
            assertEquals(1, SettingsBackup.restore(context, legacy))

            val appearance = Appearance(context)
            assertEquals(Appearance.Mode.LIGHT, appearance.mode)
            assertEquals(14, appearance.wallpaperBlur)
            assertEquals(45, appearance.wallpaperDim)
            assertEquals(FolderTabMode.TITLES, appearance.folderTabMode)
            assertEquals(FolderCounterMode.HIDDEN, appearance.folderCounterMode)
            assertTrue(appearance.hideAllChatsTab)
            assertTrue(appearance.hideArchiveFromChatList)
            assertTrue(appearance.blockArchiveUnarchiveSwipe)
            assertTrue(appearance.hideNewMessageFab)
            assertTrue(appearance.archiveOnMute)
            assertTrue(appearance.unarchiveOnUnmute)
            assertFalse(appearance.keepArchivedOnOpen)

            val autoDownload = StoredAutoDownloadSettings(context).read()
            assertEquals(AutoDownloadNetwork.NEVER, autoDownload.photo)
            assertEquals(AutoDownloadNetwork.WIFI_ONLY, autoDownload.video)
            assertEquals(AutoDownloadNetwork.WIFI_AND_MOBILE, autoDownload.file)
            assertEquals(50L * AutoDownloadPolicy.MEGABYTE, autoDownload.videoMaxBytes)
            assertEquals(5L * AutoDownloadPolicy.MEGABYTE, autoDownload.fileMaxBytes)
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun everyBrokenNewEnumOrRangeRejectsTheWholeBackup() {
        val original = snapshot()
        try {
            Appearance(context).apply {
                updateMode(Appearance.Mode.LIGHT)
                updateShowStories(true)
            }
            val broken = listOf(
                Triple("appearance", "chat_wallpaper_blur", -1),
                Triple("appearance", "chat_wallpaper_blur", 26),
                Triple("appearance", "chat_wallpaper_blur", "12"),
                Triple("appearance", "chat_wallpaper_dim", -1),
                Triple("appearance", "chat_wallpaper_dim", 81),
                Triple("appearance", "chat_wallpaper_dim", 12.5),
                Triple("appearance", "folder_tab_mode", "ICONS_ONLY"),
                Triple("appearance", "folder_tab_mode", 3),
                Triple("appearance", "folder_counter_mode", "ALL"),
                Triple("auto_download", "auto_download_photo", "cellular"),
                Triple("auto_download", "auto_download_video", "wifi"),
                Triple("auto_download", "auto_download_files", true),
                Triple("auto_download", "auto_download_video_max_mb", 11),
                Triple("auto_download", "auto_download_video_max_mb", 0),
                Triple("auto_download", "auto_download_video_max_mb", "50"),
                Triple("auto_download", "auto_download_file_max_mb", -5),
                Triple("auto_download", "auto_download_file_max_mb", 100),
            )

            broken.forEach { (group, key, value) ->
                val appearance = JSONObject().put("theme_mode", Appearance.Mode.DARK.name)
                if (group == "appearance") appearance.put(key, value)
                val prefs = JSONObject().put("appearance", appearance)
                if (group != "appearance") prefs.put(group, JSONObject().put(key, value))
                val raw = JSONObject().put("format", 1).put("prefs", prefs).toString()

                assertThrows(IllegalArgumentException::class.java) {
                    SettingsBackup.restore(context, raw)
                }
                assertEquals(Appearance.Mode.LIGHT, Appearance(context).mode)
                assertTrue(Appearance(context).showStories)
            }
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun privateKeysAreNeverExported() {
        val original = snapshot()
        val privateGroups = listOf(
            "ayu_secrets",
            "ayu_accounts",
            "app_lock",
            "imported_theme",
            "updates",
            "notifications",
        )
        val originalPrivate = rawSnapshot(privateGroups)
        try {
            writePreferences(
                "ayu_secrets",
                mapOf(
                    "api_id" to 12345,
                    "api_hash" to "SECRET_HASH_VALUE",
                    "session_key" to "SECRET_SESSION_KEY",
                ),
            )
            writePreferences(
                "ayu_accounts",
                mapOf(
                    "phone.0" to "+79990000000",
                    "user_id.0" to 42L,
                    "name.0" to "Private Account Name",
                ),
            )
            writePreferences(
                "app_lock",
                mapOf("salt" to "AABBCC", "hash" to "DDEEFF", "enabled" to true),
            )
            writePreferences(
                "imported_theme",
                mapOf(
                    "id" to "private-theme-id",
                    "wallpaper_link" to "file:///private/theme.jpg",
                ),
            )
            writePreferences("updates", mapOf("url" to "http://192.168.1.5/update.json"))
            writePreferences(
                "appearance",
                mapOf(
                    "use_system_fonts" to false,
                    "custom_font_path" to "/data/user/0/com.ayurust.app/files/fonts/app.ttf",
                    "custom_font_name" to "Private Font",
                ),
            )

            val raw = SettingsBackup.export(context)
            val prefs = JSONObject(raw).getJSONObject("prefs")

            privateGroups.forEach { group -> assertFalse(prefs.has(group)) }
            val appearance = prefs.getJSONObject("appearance")
            excludedAppearanceKeys.forEach { key -> assertFalse(appearance.has(key)) }
            listOf(
                "SECRET_HASH_VALUE",
                "SECRET_SESSION_KEY",
                "+79990000000",
                "192.168.1.5",
                "/data/user/0",
                "Private Account Name",
            ).forEach { privateValue -> assertFalse(raw.contains(privateValue)) }
        } finally {
            restoreRawSnapshot(originalPrivate)
            restoreSnapshot(original)
        }
    }

    @Test
    fun exportedJsonHasNoDuplicateKeysAndStaysWithinBudget() {
        val original = snapshot()
        try {
            Appearance(context).apply {
                updateMode(Appearance.Mode.LIGHT)
                updateWallpaperBlur(10)
                updateWallpaperDim(20)
                updateFolderTabMode(FolderTabMode.ICONS_AND_TITLES)
                updateFolderCounterMode(FolderCounterMode.ALL_UNREAD)
                updateArchiveOnMute(true)
            }
            NotificationSettings(context).updateEnabled(false)
            LanguageStore(context).set("ru")
            MediaCacheSettings(context).quotaMb = 256L
            StoredAutoDownloadSettings(context).apply {
                setNetwork(AutoDownloadKind.PHOTO, AutoDownloadNetwork.WIFI_ONLY)
                setLimitMb(AutoDownloadKind.VIDEO, 10)
            }

            val raw = SettingsBackup.export(context)
            val keys = Regex("\"([^\"]+)\"\\s*:")
                .findAll(raw)
                .map { it.groupValues[1] }
                .toList()

            assertEquals(keys.size, keys.toSet().size)
            assertTrue(raw.toByteArray(Charsets.UTF_8).size < SettingsBackup.MAX_BACKUP_BYTES)
            val prefs = JSONObject(raw).getJSONObject("prefs")
            assertEquals("LIGHT", prefs.getJSONObject("appearance").getString("theme_mode"))
        } finally {
            restoreSnapshot(original)
        }
    }

    @Test
    fun validFormatOneRoundTripRestoresEveryKnownType() {
        val original = snapshot()
        try {
            Appearance(context).apply {
                updateMode(Appearance.Mode.LIGHT)
                updateShowStories(false)
                updateTextScale(1.15f)
                updateShowGhostShortcut(false)
                updateShowArchiveShortcut(false)
                updateUnderlineActiveFolder(true)
                updateRoundedChatAvatars(true)
                updateBottomNavigation(false)
                updateCompactChatRows(true)
                updateShowChatPreviews(false)
                updateLessRoundedTextBubbles(true)
                updateShowMessageReactions(false)
                updateReducedStickers(true)
                updateReduceAyuMotion(true)
                updateSwipeToReply(false)
                updateDoubleTapToReply(true)
                updateSearchInTopBar(false)
            }
            NotificationSettings(context).updateEnabled(false)
            LanguageStore(context).set("ru")
            MediaCacheSettings(context).quotaMb = 512L

            val backup = SettingsBackup.export(context)

            Appearance(context).apply {
                updateMode(Appearance.Mode.DARK)
                updateShowStories(true)
                updateTextScale(1f)
                updateShowGhostShortcut(true)
                updateShowArchiveShortcut(true)
                updateUnderlineActiveFolder(false)
                updateRoundedChatAvatars(false)
                updateBottomNavigation(true)
                updateCompactChatRows(false)
                updateShowChatPreviews(true)
                updateLessRoundedTextBubbles(false)
                updateShowMessageReactions(true)
                updateReducedStickers(false)
                updateReduceAyuMotion(false)
                updateSwipeToReply(true)
                updateDoubleTapToReply(false)
                updateSearchInTopBar(true)
            }
            NotificationSettings(context).updateEnabled(true)
            LanguageStore(context).set("en")
            MediaCacheSettings(context).quotaMb = 2048L

            val restored = SettingsBackup.restore(context, backup)

            assertTrue(restored >= 5)
            assertEquals(Appearance.Mode.LIGHT, Appearance(context).mode)
            assertFalse(Appearance(context).showStories)
            assertEquals(1.15f, Appearance(context).textScale, 0.001f)
            assertFalse(Appearance(context).showGhostShortcut)
            assertFalse(Appearance(context).showArchiveShortcut)
            assertTrue(Appearance(context).underlineActiveFolder)
            assertTrue(Appearance(context).roundedChatAvatars)
            assertFalse(Appearance(context).bottomNavigation)
            assertTrue(Appearance(context).compactChatRows)
            assertFalse(Appearance(context).showChatPreviews)
            assertTrue(Appearance(context).lessRoundedTextBubbles)
            assertFalse(Appearance(context).showMessageReactions)
            assertTrue(Appearance(context).reducedStickers)
            assertTrue(Appearance(context).reduceAyuMotion)
            assertFalse(Appearance(context).swipeToReply)
            assertTrue(Appearance(context).doubleTapToReply)
            assertFalse(Appearance(context).searchInTopBar)
            assertFalse(NotificationSettings(context).enabled)
            assertEquals("ru", LanguageStore(context).language.value)
            assertEquals(512L, MediaCacheSettings(context).quotaMb)
        } finally {
            restoreSnapshot(original)
        }
    }
}
