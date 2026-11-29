package com.ayurust.app.security

import android.content.Context
import android.net.Uri
import com.ayurust.ui.theme.TelegramThemeException
import com.ayurust.ui.theme.TelegramThemeFile
import com.ayurust.ui.theme.TelegramThemeParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * One imported Telegram theme as it is stored on this device.
 *
 * [file] is the byte-exact copy of the imported `.attheme`; [wallpaperFile] is
 * the embedded wallpaper when the file carried a JPEG or PNG. Both live in
 * app-private storage and are removed when the import is disabled.
 */
class ImportedTheme(
    val id: String,
    val name: String,
    val file: File,
    val wallpaperFile: File?,
    val theme: TelegramThemeFile,
)

/**
 * Local import of Android Telegram `.attheme` files.
 *
 * The original file is copied into app-private storage before parsing, so a
 * provider that revokes access later cannot break the theme. Nothing leaves the
 * device: `WLS` wallpaper links are recorded but never fetched, and no part of
 * the file is executed.
 */
object ThemeImportStore {

    /** Same cap as the parser; checked before reading so a huge URI is cheap. */
    const val MAX_IMPORT_BYTES = TelegramThemeParser.MAX_BYTES

    private const val DIR = "themes"
    private const val EXTENSION = ".attheme"

    /** Result of a successful import, ready for the Settings summary. */
    class Result(
        val name: String,
        val applied: Int,
        val unsupported: Int,
        val hasWallpaper: Boolean,
        val wallpaperLinkSkipped: Boolean,
    )

    suspend fun import(context: Context, uri: Uri, displayName: String?): Result =
        withContext(Dispatchers.IO) {
            val bytes = readCapped(context, uri)
            val name = displayName?.trim()?.takeIf { it.isNotEmpty() }?.take(80) ?: "Telegram theme"
            val theme = TelegramThemeParser.parse(bytes, name)
            val id = UUID.randomUUID().toString()
            val dir = File(context.filesDir, DIR).apply { mkdirs() }
            val target = File(dir, id + EXTENSION)
            val temp = File(dir, id + ".tmp")
            try {
                temp.writeBytes(bytes)
                if (!temp.renameTo(target)) throw IOException("cannot store the theme")
            } finally {
                temp.delete()
            }
            val wallpaper = theme.wallpaper?.let { image ->
                val file = File(dir, "$id-wallpaper")
                try {
                    file.writeBytes(image)
                    file
                } catch (_: IOException) {
                    file.delete()
                    null
                }
            }
            ThemeImportPreferences.save(
                context,
                ThemeImportPreferences.Stored(
                    id = id,
                    name = name,
                    applied = theme.appliedColorCount,
                    unsupported = theme.unsupportedColorCount,
                    wallpaper = wallpaper != null,
                    wallpaperLink = theme.wallpaperLink,
                ),
            )
            Result(
                name = name,
                applied = theme.appliedColorCount,
                unsupported = theme.unsupportedColorCount,
                hasWallpaper = wallpaper != null,
                wallpaperLinkSkipped = theme.wallpaperLink != null,
            )
        }

    /**
     * Loads the active import, or null when none is stored. A missing or
     * unreadable private file is treated as "no theme" instead of a crash.
     */
    fun load(context: Context): ImportedTheme? {
        val stored = ThemeImportPreferences.read(context) ?: return null
        val dir = File(context.filesDir, DIR)
        val file = File(dir, stored.id + EXTENSION)
        if (!file.isFile) return null
        return try {
            if (file.length() > MAX_IMPORT_BYTES) return null
            val theme = TelegramThemeParser.parse(file.readBytes(), stored.name)
            ImportedTheme(
                id = stored.id,
                name = stored.name,
                file = file,
                wallpaperFile = File(dir, stored.id + "-wallpaper").takeIf { it.isFile },
                theme = theme,
            )
        } catch (_: TelegramThemeException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    /**
     * Drops the active import and its private copies. Built-in themes, accents,
     * wallpaper choices and every other preference stay untouched; files the
     * user picked outside the app are never deleted.
     */
    fun disable(context: Context) {
        val stored = ThemeImportPreferences.read(context)
        ThemeImportPreferences.clear(context)
        if (stored == null) return
        val dir = File(context.filesDir, DIR)
        File(dir, stored.id + EXTENSION).delete()
        File(dir, stored.id + "-wallpaper").delete()
    }

    /** Provider display name for the picker result, or null when unavailable. */
    fun displayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Reads at most [MAX_IMPORT_BYTES]; a larger document is rejected outright. */
    private fun readCapped(context: Context, uri: Uri): ByteArray {
        val declared = context.contentResolver.openAssetFileDescriptor(uri, "r")
            ?.use { it.length }
        if (declared != null && declared > MAX_IMPORT_BYTES) {
            throw TelegramThemeException("theme file is too large")
        }
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw TelegramThemeException("theme file is not readable")
        return stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            val output = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_IMPORT_BYTES) {
                    throw TelegramThemeException("theme file is too large")
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }
}
