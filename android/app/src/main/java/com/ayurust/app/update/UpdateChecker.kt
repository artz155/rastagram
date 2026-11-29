package com.ayurust.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.ayurust.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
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
            UpdateScheduler.schedule(context)
        }

    val configured: Boolean get() = manifestUrl.isNotBlank()

    /** Returns a newer release, or `null` when the installed build is current. */
    suspend fun check(url: String = manifestUrl): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val feedUrl = url.trim()
            if (!UpdatePolicy.isUrlAllowed(feedUrl, BuildConfig.AYU_UPDATE_LAN_HOST)) {
                error("update feed address is not allowed")
            }
            val body = readManifest(feedUrl)
            val json = JSONObject(body)
            val info = UpdateInfo(
                versionCode = json.optInt("versionCode", 0),
                versionName = json.optString("versionName", ""),
                url = json.optString("url", ""),
                notes = json.optString("notes", ""),
            )
            if (!UpdatePolicy.isNewer(info.versionCode, BuildConfig.VERSION_CODE) ||
                info.url.isBlank()
            ) {
                return@runCatching null
            }
            if (!UpdatePolicy.isApkUrlAllowed(
                    feedUrl,
                    info.url,
                    BuildConfig.AYU_UPDATE_LAN_HOST,
                )
            ) {
                error("update package address is not allowed")
            }
            info
        }
    }

    /** Downloads the APK into `cacheDir/updates` and reports 0..100 progress. */
    suspend fun download(
        info: UpdateInfo,
        onProgress: (Int) -> Unit = {},
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!UpdatePolicy.isUrlAllowed(info.url, BuildConfig.AYU_UPDATE_LAN_HOST)) {
                error("update package address is not allowed")
            }
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, "ayurust-${info.versionCode}.apk")
            val partial = File(dir, "ayurust-${info.versionCode}.apk.part")
            if (target.isFile && target.length() > 0L) return@runCatching target

            val connection = open(info.url, accept = "application/vnd.android.package-archive")
            try {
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
            } finally {
                connection.disconnect()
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
        if (!canInstall()) {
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

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    private fun readManifest(feedUrl: String): String {
        val connection = open(feedUrl, accept = "application/json")
        return try {
            readLimited(connection.inputStream)
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(input: InputStream): String {
        val buffer = ByteArray(8 * 1024)
        val output = ByteArrayOutputStream()
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (output.size() + read > MAX_MANIFEST_BYTES) {
                error("update manifest is too large")
            }
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    /**
     * Opens an HTTP(S) URL and follows redirects manually so every hop is
     * checked. The returned connection is connected; the caller owns
     * [HttpURLConnection.disconnect].
     */
    private fun open(url: String, accept: String): HttpURLConnection {
        val lanHost = BuildConfig.AYU_UPDATE_LAN_HOST
        var current = URL(url.trim())
        repeat(MAX_REDIRECTS + 1) {
            if (!UpdatePolicy.isUrlAllowed(current.toString(), lanHost)) {
                error("update address is not allowed")
            }
            val connection = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "AyuRust/${BuildConfig.VERSION_NAME}")
            }
            var keepConnection = false
            try {
                when (val code = connection.responseCode) {
                    in 200..299 -> {
                        keepConnection = true
                        return connection
                    }
                    in 300..399 -> {
                        val location = connection.getHeaderField("Location")
                            ?: error("redirect without location")
                        val nextUrl = URL(current, location)
                        if (!UpdatePolicy.isRedirectAllowed(current.protocol, nextUrl.protocol) ||
                            !UpdatePolicy.isUrlAllowed(nextUrl.toString(), lanHost)
                        ) {
                            error("redirect target is not allowed")
                        }
                        current = nextUrl
                    }
                    else -> error("HTTP $code")
                }
            } finally {
                if (!keepConnection) connection.disconnect()
            }
        }
        error("too many redirects")
    }

    private companion object {
        const val KEY_URL = "manifest"
        const val MAX_REDIRECTS = 5
        const val MAX_MANIFEST_BYTES = 64 * 1024
    }
}
