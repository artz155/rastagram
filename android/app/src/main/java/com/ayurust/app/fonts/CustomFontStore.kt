package com.ayurust.app.fonts

import android.content.Context
import android.net.Uri
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Private copy of the user's interface font.
 *
 * A picked document is validated by its first four bytes and its extension,
 * streamed into `filesDir/fonts/app.ttf.tmp` and renamed over `app.ttf`, so a
 * crash or a cancelled read never leaves a half-written font behind. The SAF
 * URI itself is not persisted; only the private copy is used afterwards.
 *
 * The validation helpers take plain bytes and files so they stay testable on
 * the JVM without an Android [Context].
 */
object CustomFontStore {

    const val MAX_BYTES = 20L * 1024 * 1024

    const val DIR = "fonts"
    const val FILE_NAME = "app.ttf"
    private const val TEMP_NAME = "app.ttf.tmp"

    private val EXTENSIONS = setOf("ttf", "otf")
    private const val MAX_DISPLAY_NAME = 80

    /** Result of a successful import: the private path and the name to show. */
    class Result(val path: String, val displayName: String)

    /** Copies, validates and atomically stores the picked document. */
    suspend fun import(context: Context, uri: Uri, displayName: String?): Result =
        withContext(Dispatchers.IO) {
            val bytes = readCapped(context, uri)
            if (!isAcceptableFont(bytes, displayName)) {
                throw IOException("not a TTF or OTF font")
            }
            val dir = fontsDir(context.filesDir).apply { mkdirs() }
            val target = File(dir, FILE_NAME)
            val temp = File(dir, TEMP_NAME)
            try {
                temp.writeBytes(bytes)
                if (!temp.renameTo(target)) {
                    // Some file systems refuse to replace an existing file.
                    target.delete()
                    if (!temp.renameTo(target)) throw IOException("cannot store the font")
                }
            } finally {
                temp.delete()
            }
            Result(
                path = target.canonicalPath,
                displayName = displayNameFor(displayName, FILE_NAME),
            )
        }

    /** Deletes the private copy; the user's original document is never touched. */
    fun delete(filesDir: File) {
        File(fontsDir(filesDir), FILE_NAME).delete()
        File(fontsDir(filesDir), TEMP_NAME).delete()
    }

    fun fontsDir(filesDir: File): File = File(filesDir, DIR)

    /**
     * True when [path] points to an existing, non-empty font inside
     * `filesDir/fonts`. Paths outside that directory (or escaping it with
     * `..`) are rejected, so a tampered preference cannot make the app read an
     * arbitrary document.
     */
    fun isUsableFont(filesDir: File, path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        if (!isPathInsideFontsDir(filesDir, path)) return false
        return try {
            val file = File(path)
            file.isFile && file.length() in 1..MAX_BYTES
        } catch (_: SecurityException) {
            false
        }
    }

    /** Canonical containment check; symlinks and `..` cannot escape the folder. */
    fun isPathInsideFontsDir(filesDir: File, path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return try {
            val root = fontsDir(filesDir).canonicalFile
            val candidate = File(path).canonicalFile
            candidate.path.startsWith(root.path + File.separator)
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Accepts a document only when the header is a known TrueType/OpenType
     * signature and, if the provider supplied a name, the extension matches.
     * A provider that hides the extension is still accepted based on bytes.
     */
    fun isAcceptableFont(bytes: ByteArray, displayName: String?): Boolean =
        hasSupportedSignature(bytes) && (displayName.isNullOrBlank() || hasSupportedExtension(displayName))

    /** `0x00010000`, `true`, `OTTO` and `ttcf` are the fonts Android can load. */
    fun hasSupportedSignature(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return true
        val tag = String(byteArrayOf(bytes[0], bytes[1], bytes[2], bytes[3]), Charsets.ISO_8859_1)
        return tag == "true" || tag == "OTTO" || tag == "ttcf"
    }

    fun hasSupportedExtension(name: String?): Boolean {
        val clean = name?.trim()?.substringAfterLast('/')?.substringAfterLast('\\') ?: return false
        val dot = clean.lastIndexOf('.')
        if (dot <= 0 || dot == clean.lastIndex) return false
        return clean.substring(dot + 1).lowercase(Locale.ROOT) in EXTENSIONS
    }

    fun isSizeAllowed(size: Long): Boolean = size in 1..MAX_BYTES

    /**
     * Strips directories and control characters from a provider name so it can
     * be shown in Settings. Falls back to [fallback] for empty input.
     */
    fun displayNameFor(name: String?, fallback: String): String {
        val clean = name
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.filterNot { it.isISOControl() }
            ?.trim()
            ?.take(MAX_DISPLAY_NAME)
        return clean?.takeIf { it.isNotEmpty() } ?: fallback
    }

    /** Provider display name for the picker result, or null when unavailable. */
    fun displayName(context: Context, uri: Uri): String? = try {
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

    /** Reads at most [MAX_BYTES]; larger documents are rejected before copying. */
    private fun readCapped(context: Context, uri: Uri): ByteArray {
        val declared = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        if (declared != null && declared > MAX_BYTES) {
            throw IOException("font file is too large")
        }
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("font file is not readable")
        return stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            val output = ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_BYTES) throw IOException("font file is too large")
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }
}

/**
 * Loads the private font copy into a Compose family. Must run off the main
 * thread: [android.graphics.Typeface.createFromFile] reads the document.
 */
fun loadFontFamily(path: String): FontFamily? = try {
    val file = File(path)
    if (file.isFile) {
        FontFamily(android.graphics.Typeface.createFromFile(file))
    } else {
        null
    }
} catch (_: Throwable) {
    // A corrupt or removed font falls back to the system typeface.
    null
}
