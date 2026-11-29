package com.ayurust.feature.chats.media

import com.ayurust.data.model.MediaKind

/** Network the device is currently using; [OFFLINE] blocks every download. */
enum class NetworkKind { WIFI, MOBILE, OFFLINE }

/** Per-media rule picked in Settings → Storage → Auto-download. */
enum class AutoDownloadNetwork {
    /** Wi-Fi and mobile data are both allowed. */
    WIFI_AND_MOBILE,

    /** Only an unmetered (Wi-Fi/ethernet) connection is allowed. */
    WIFI_ONLY,

    /** Never download automatically. */
    NEVER;

    /** Stable value stored in SharedPreferences. */
    val storageValue: String
        get() = when (this) {
            WIFI_AND_MOBILE -> "wifi_mobile"
            WIFI_ONLY -> "wifi_only"
            NEVER -> "never"
        }

    companion object {
        /** Missing or unknown values fall back to [fallback]. */
        fun fromStorage(value: String?, fallback: AutoDownloadNetwork): AutoDownloadNetwork =
            entries.firstOrNull { it.storageValue == value } ?: fallback
    }
}

/** Media groups that share one auto-download choice and size limit. */
enum class AutoDownloadKind { PHOTO, VIDEO, FILE }

/**
 * Auto-download rules. Photos are always capped by
 * [AutoDownloadPolicy.PHOTO_MAX_BYTES]; videos and files use the user's limit.
 *
 * The defaults match Telegram-like behaviour: photos download over any
 * connection, videos and files wait for an explicit opt-in.
 */
data class AutoDownloadSettings(
    val photo: AutoDownloadNetwork = AutoDownloadNetwork.WIFI_AND_MOBILE,
    val video: AutoDownloadNetwork = AutoDownloadNetwork.NEVER,
    val file: AutoDownloadNetwork = AutoDownloadNetwork.NEVER,
    val videoMaxBytes: Long = AutoDownloadPolicy.DEFAULT_LIMIT_BYTES,
    val fileMaxBytes: Long = AutoDownloadPolicy.DEFAULT_LIMIT_BYTES,
) {
    fun networkFor(kind: AutoDownloadKind): AutoDownloadNetwork = when (kind) {
        AutoDownloadKind.PHOTO -> photo
        AutoDownloadKind.VIDEO -> video
        AutoDownloadKind.FILE -> file
    }

    fun maxBytesFor(kind: AutoDownloadKind): Long = when (kind) {
        AutoDownloadKind.PHOTO -> AutoDownloadPolicy.PHOTO_MAX_BYTES
        AutoDownloadKind.VIDEO -> videoMaxBytes
        AutoDownloadKind.FILE -> fileMaxBytes
    }
}

/**
 * Pure decision table for automatic media downloads. It knows nothing about
 * Android, the network stack or storage: the caller supplies the current
 * [NetworkKind], the media size (null when Telegram did not report one) and the
 * user settings.
 */
object AutoDownloadPolicy {

    const val MEGABYTE = 1024L * 1024L

    /** Photos are small; anything above this is treated like a manual request. */
    const val PHOTO_MAX_BYTES = 10L * MEGABYTE

    /** Default cap for videos and files. */
    const val DEFAULT_LIMIT_BYTES = 10L * MEGABYTE

    /** Sizes offered for videos and files in the settings screen. */
    val LIMIT_MB_OPTIONS: List<Int> = listOf(5, 10, 50)

    /** Automatic full-file downloads running at the same time. */
    const val MAX_CONCURRENT = 2

    /**
     * Maps a Telegram media kind to an auto-download group. Voice messages and
     * stickers return null: voice is downloaded on demand by its own player and
     * stickers follow the sticker-panel prefetch.
     */
    fun kindOf(media: MediaKind): AutoDownloadKind? = when (media) {
        MediaKind.PHOTO -> AutoDownloadKind.PHOTO
        MediaKind.VIDEO, MediaKind.VIDEO_NOTE, MediaKind.ANIMATION -> AutoDownloadKind.VIDEO
        MediaKind.DOCUMENT, MediaKind.AUDIO -> AutoDownloadKind.FILE
        MediaKind.VOICE, MediaKind.STICKER -> null
    }

    /** Convenience overload for a message's media kind. */
    fun shouldDownload(
        mediaKind: MediaKind,
        sizeBytes: Long?,
        network: NetworkKind,
        settings: AutoDownloadSettings,
    ): Boolean {
        val kind = kindOf(mediaKind) ?: return false
        return shouldDownload(kind, sizeBytes, network, settings)
    }

    /**
     * True when [kind] may be downloaded now.
     *
     * Rules, in order:
     * - offline or an unknown/zero size never downloads;
     * - the per-kind network choice must allow [network];
     * - the size must be within [AutoDownloadSettings.maxBytesFor] (10 MB for
     *   photos, the user limit for videos and files).
     */
    fun shouldDownload(
        kind: AutoDownloadKind,
        sizeBytes: Long?,
        network: NetworkKind,
        settings: AutoDownloadSettings,
    ): Boolean {
        if (network == NetworkKind.OFFLINE) return false
        if (sizeBytes == null || sizeBytes <= 0L) return false
        if (!networkAllowed(settings.networkFor(kind), network)) return false
        val limit = settings.maxBytesFor(kind)
        if (limit <= 0L) return false
        return sizeBytes <= limit
    }

    /** Whether [network] satisfies the stored [policy]. */
    fun networkAllowed(policy: AutoDownloadNetwork, network: NetworkKind): Boolean = when (policy) {
        AutoDownloadNetwork.WIFI_AND_MOBILE -> network == NetworkKind.WIFI ||
            network == NetworkKind.MOBILE
        AutoDownloadNetwork.WIFI_ONLY -> network == NetworkKind.WIFI
        AutoDownloadNetwork.NEVER -> false
    }
}

/**
 * Session memory of message ids the auto-downloader already claimed.
 *
 * A claim is taken before work starts, so two page applications or an incoming
 * poll cannot start the same download twice. A failed or cancelled attempt is
 * released to allow a later retry; a completed file stays claimed because the
 * file is checked on disk first.
 *
 * Not thread-safe: the conversation ViewModel touches it from the main
 * dispatcher only.
 */
class AutoDownloadTracker {

    private val claimed = HashSet<Long>()

    /** Claims [id]; false when it was already claimed or is not a server id. */
    fun claim(id: Long): Boolean {
        if (id <= 0L) return false
        return claimed.add(id)
    }

    /** Releases [id] after a failure or cancellation so a retry is possible. */
    fun release(id: Long) {
        claimed.remove(id)
    }

    fun isClaimed(id: Long): Boolean = id in claimed

    /** Number of ids currently remembered; diagnostics and tests. */
    val size: Int get() = claimed.size

    fun clear() {
        claimed.clear()
    }
}

/**
 * SharedPreferences keys for the auto-download rules, kept next to the policy
 * so the settings screen and the chat ViewModel read the same contract.
 */
object AutoDownloadKeys {
    const val PREFS = "auto_download"

    const val PHOTO = "auto_download_photo"
    const val VIDEO = "auto_download_video"
    const val FILE = "auto_download_files"

    const val VIDEO_LIMIT_MB = "auto_download_video_max_mb"
    const val FILE_LIMIT_MB = "auto_download_file_max_mb"

    fun networkKey(kind: AutoDownloadKind): String = when (kind) {
        AutoDownloadKind.PHOTO -> PHOTO
        AutoDownloadKind.VIDEO -> VIDEO
        AutoDownloadKind.FILE -> FILE
    }

    fun limitKey(kind: AutoDownloadKind): String? = when (kind) {
        AutoDownloadKind.PHOTO -> null
        AutoDownloadKind.VIDEO -> VIDEO_LIMIT_MB
        AutoDownloadKind.FILE -> FILE_LIMIT_MB
    }
}
