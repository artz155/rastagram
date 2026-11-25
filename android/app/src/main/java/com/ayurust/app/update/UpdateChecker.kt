package com.ayurust.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.ayurust.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Manifest served by the update endpoint. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    val notes: String,
)

/**
 * Checks a small JSON manifest, downloads a newer APK and hands it to the
 * system package installer.
 *
 * Manifest format (`update.json`):
 * ```json
 * { "versionCode": 2, "versionName": "0.1.1",
 *   "url": "https://example.com/AyuRust.apk", "notes": "What changed" }
 * ```
 * The APK must be signed with the same key as the installed build; Android
 * rejects updates signed by a different developer.
 */
class UpdateChecker(private val context: Context) {

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** Manifest URL: user override first, bundled value otherwise. */
    var manifestUrl: String
        get() = prefs.getString(KEY_URL, BuildConfig.AYU_UPDATE_URL).orEmpty()
        set(value) {
            prefs.edit().putString(KEY_URL, value.trim()).apply()
        }

    val configured: Boolean get() = manifestUrl.isNotBlank()

    /** Returns a newer release, or `null` when the installed build is current. */
    suspend fun check(url: String = manifestUrl): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val body = get(url, accept = "application/json").inputStream
                .bufferedReader()
                .use { it.readText() }
            val json = JSONObject(body)
            val info = UpdateInfo(
                versionCode = json.optInt("versionCode", 0),
                versionName = json.optString("versionName", ""),
                url = json.optString("url", ""),
                notes = json.optString("notes", ""),
            )
            if (info.versionCode > BuildConfig.VERSION_CODE && info.url.isNotBlank()) info else null
        }
    }

    /** Downloads the APK into `cacheDir/updates` and reports 0..100 progress. */
    suspend fun download(
        info: UpdateInfo,
        onProgress: (Int) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, "ayurust-${info.versionCode}.apk")
            val partial = File(dir, "ayurust-${info.versionCode}.apk.part")
            if (target.isFile && target.length() > 0L) return@runCatching target

            val connection = get(info.url, accept = "application/vnd.android.package-archive")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (total > 0) {
                            val percent = (copied * 100 / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            if (total > 0 && partial.length() != total) {
                partial.delete()
                error("download incomplete (${partial.length()} of $total bytes)")
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            target
        }
    }

    /**
     * Opens the system installer for a downloaded APK. When the "install
     * unknown apps" permission is missing, sends the user to its settings page
     * instead: the download stays cached, so pressing install again works.
     */
    fun install(file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstall()) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }.onFailure { return false }
        return true
    }

    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    private fun get(url: String, accept: String): HttpURLConnection {
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "update URL must be http(s)"
        }
        var current = URL(url)
        repeat(5) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "AyuRust/${BuildConfig.VERSION_NAME}")
            }
            when (connection.responseCode) {
                in 200..299 -> return connection
                301, 302, 303, 307, 308 -> {
                    val next = connection.getHeaderField("Location") ?: error("redirect without location")
                    current = URL(current, next)
                    connection.disconnect()
                }
                else -> {
                    val code = connection.responseCode
                    connection.disconnect()
                    error("HTTP $code")
                }
            }
        }
        error("too many redirects")
    }

    private companion object {
        const val KEY_URL = "manifest"
    }
}
