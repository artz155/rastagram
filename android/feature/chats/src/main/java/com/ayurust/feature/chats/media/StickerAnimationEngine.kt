package com.ayurust.feature.chats.media

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.airbnb.lottie.LottieComposition
import com.airbnb.lottie.LottieCompositionFactory
import com.ayurust.ui.media.AnimatedMediaFormat
import com.ayurust.ui.media.AnimatedMediaLimits
import com.ayurust.ui.media.AnimatedMediaPolicy
import com.ayurust.ui.media.AnimatedMediaRenderMode
import com.ayurust.ui.media.AnimatedMediaRequest
import com.ayurust.ui.media.AnimatedMediaScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/**
 * Shared runtime for animated stickers and inline custom emoji.
 *
 * The pure scheduler lives in `:core:ui`; this class adds the Android pieces it
 * cannot own there: Lottie composition loading, a bounded ExoPlayer pool and the
 * power-saving/animation preference. There is exactly one instance per process,
 * so the sticker panel and every visible message bubble compete for the same
 * 24 MB budget instead of each starting its own decoder.
 *
 * WebM is intentionally not treated as alpha-capable: Media3/MediaCodec expose
 * no VP9 alpha plane, so [AnimatedMediaPolicy.decide] keeps the static thumb for
 * alpha-requiring video stickers. The player pool is still real and is used for
 * callers that explicitly allow opaque WebM.
 */
class StickerAnimationEngine private constructor(
    private val appContext: Context,
    private val limits: AnimatedMediaLimits,
) {

    private data class Instance(
        val key: String,
        val file: File,
        val format: AnimatedMediaFormat,
        val requiresAlpha: Boolean,
        val enabled: Boolean,
        val order: Long,
    )

    private data class Aggregate(
        val key: String,
        val file: File,
        val format: AnimatedMediaFormat,
        val requiresAlpha: Boolean,
        val enabled: Boolean,
    )

    private val scheduler = AnimatedMediaScheduler(limits)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val decodeGate = Semaphore(limits.maxLottieDecoders.coerceAtLeast(1))
    private val lock = Any()
    private val instances = LinkedHashMap<Long, Instance>()
    private val compositions = HashMap<String, LottieComposition>()
    private val loading = HashSet<String>()
    private val failed = HashSet<String>()
    private val playerPool = WebmPlayerPool(appContext, limits.maxVideoPlayers)

    private val _assignments =
        MutableStateFlow<Map<String, AnimatedMediaRenderMode>>(emptyMap())
    val assignments: StateFlow<Map<String, AnimatedMediaRenderMode>> = _assignments.asStateFlow()

    private val _loadedCompositions =
        MutableStateFlow<Map<String, LottieComposition>>(emptyMap())
    val loadedCompositions: StateFlow<Map<String, LottieComposition>> =
        _loadedCompositions.asStateFlow()

    private var handleCounter = 0L
    private var orderCounter = 0L

    /**
     * Registers one composed tile and returns a handle for [detach].
     *
     * [key] must be stable and include file size/mtime, so a re-download starts
     * from a fresh composition instead of reusing a stale one.
     */
    fun attach(
        key: String,
        file: File,
        format: AnimatedMediaFormat,
        requiresAlpha: Boolean,
        enabled: Boolean,
    ): Long {
        val handle = synchronized(lock) {
            val id = ++handleCounter
            instances[id] = Instance(
                key = key,
                file = file,
                format = format,
                requiresAlpha = requiresAlpha,
                enabled = enabled,
                order = ++orderCounter,
            )
            id
        }
        reschedule()
        return handle
    }

    fun detach(handle: Long) {
        val removedKey = synchronized(lock) {
            val removed = instances.remove(handle) ?: return
            removed.key.takeIf { key -> instances.values.none { it.key == key } }
        }
        if (removedKey != null) {
            synchronized(lock) {
                failed.remove(removedKey)
                loading.remove(removedKey)
                compositions.remove(removedKey)
            }
            playerPool.release(removedKey)
        }
        reschedule()
    }

    /** ExoPlayer for a key already assigned [AnimatedMediaRenderMode.VIDEO]. */
    fun playerFor(key: String, path: String): ExoPlayer? = playerPool.acquire(key, path)

    fun releasePlayer(key: String) {
        playerPool.release(key)
    }

    /**
     * Recomputes leases after a lifecycle/power change.
     *
     * Compose calls this by re-attaching, so the method is kept internal to
     * avoid a second source of truth for enabled/disabled state.
     */
    private fun reschedule() {
        val aggregates = synchronized(lock) {
            instances.values
                .groupBy { it.key }
                .map { (key, group) ->
                    val first = group.minBy { it.order }
                    Aggregate(
                        key = key,
                        file = first.file,
                        format = first.format,
                        requiresAlpha = first.requiresAlpha,
                        enabled = group.any { it.enabled },
                    )
                }
                .sortedBy { aggregate ->
                    instances.values.firstOrNull { it.key == aggregate.key }?.order ?: Long.MAX_VALUE
                }
        }

        val requests = aggregates.map { aggregate ->
            when (
                AnimatedMediaPolicy.decide(
                    format = aggregate.format,
                    animationsEnabled = aggregate.enabled,
                    lottieAvailable = true,
                    requiresAlpha = aggregate.requiresAlpha,
                    webmAlphaSupported = AnimatedMediaPolicy.WEBM_ALPHA_SUPPORTED,
                )
            ) {
                AnimatedMediaRenderMode.LOTTIE -> AnimatedMediaRequest.lottie(
                    key = aggregate.key,
                    fileSizeBytes = aggregate.file.length(),
                    limits = limits,
                )
                AnimatedMediaRenderMode.VIDEO -> AnimatedMediaRequest.video(aggregate.key, limits)
                AnimatedMediaRenderMode.STATIC_IMAGE -> AnimatedMediaRequest.static(aggregate.key)
            }
        }

        val schedule = scheduler.update(requests)
        _assignments.value = schedule.assignments

        val byKey = aggregates.associateBy { it.key }
        pruneCompositions()
        for ((key, mode) in schedule.assignments) {
            if (mode == AnimatedMediaRenderMode.LOTTIE) {
                byKey[key]?.let { ensureComposition(it) }
            }
        }
    }

    private fun pruneCompositions() {
        val keep = scheduler.activeKeys() + scheduler.cachedKeys()
        var changed = false
        synchronized(lock) {
            val iterator = compositions.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().key in keep) continue
                iterator.remove()
                changed = true
            }
        }
        if (changed) _loadedCompositions.value = synchronized(lock) { compositions.toMap() }
    }

    private fun ensureComposition(aggregate: Aggregate) {
        val start = synchronized(lock) {
            if (compositions.containsKey(aggregate.key)) return
            if (aggregate.key in loading || aggregate.key in failed) return
            loading.add(aggregate.key)
            true
        }
        if (!start) return
        scope.launch {
            val composition = withContext(Dispatchers.IO) {
                decodeGate.withPermit {
                    try {
                        FileInputStream(aggregate.file).use { input ->
                            LottieCompositionFactory
                                .fromInputStreamSync(appContext, input, null)
                                .value
                        }
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
            val stillWanted = synchronized(lock) {
                loading.remove(aggregate.key)
                if (composition == null) {
                    failed.add(aggregate.key)
                    false
                } else if (instances.values.none { it.key == aggregate.key }) {
                    false
                } else {
                    compositions[aggregate.key] = composition
                    true
                }
            }
            if (stillWanted) {
                _loadedCompositions.value = synchronized(lock) { compositions.toMap() }
            }
        }
    }

    private class WebmPlayerPool(
        private val context: Context,
        private val maxPlayers: Int,
    ) {
        private val players = LinkedHashMap<String, ExoPlayer>()
        private val references = HashMap<String, Int>()

        @Synchronized
        fun acquire(key: String, path: String): ExoPlayer? {
            if (maxPlayers <= 0) return null
            players[key]?.let { player ->
                references[key] = (references[key] ?: 0) + 1
                return player
            }
            while (players.size >= maxPlayers) {
                val eldest = players.keys.firstOrNull() ?: break
                players.remove(eldest)?.release()
                references.remove(eldest)
            }
            val player = try {
                ExoPlayer.Builder(context).build().apply {
                    setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
                    repeatMode = Player.REPEAT_MODE_ONE
                    volume = 0f
                    prepare()
                    playWhenReady = true
                }
            } catch (_: Throwable) {
                return null
            }
            players[key] = player
            references[key] = 1
            return player
        }

        @Synchronized
        fun release(key: String) {
            val remaining = (references[key] ?: 1) - 1
            if (remaining > 0) {
                references[key] = remaining
                return
            }
            references.remove(key)
            players.remove(key)?.release()
        }
    }

    companion object {
        @Volatile
        private var instance: StickerAnimationEngine? = null

        fun get(context: Context): StickerAnimationEngine =
            instance ?: synchronized(this) {
                instance ?: StickerAnimationEngine(
                    appContext = context.applicationContext,
                    limits = AnimatedMediaLimits(),
                ).also { instance = it }
            }
    }
}

@Composable
fun rememberStickerAnimationEngine(): StickerAnimationEngine {
    val context = LocalContext.current.applicationContext
    return remember(context) { StickerAnimationEngine.get(context) }
}

/**
 * `true` when the tile is actually allowed to animate: the host is at least
 * STARTED, the system animator scale is non-zero and battery saver is off.
 */
@Composable
internal fun rememberAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    return remember(lifecycleState, context) {
        lifecycleState.isAtLeast(Lifecycle.State.STARTED) && systemAnimationsEnabled(context)
    }
}

internal fun systemAnimationsEnabled(context: Context): Boolean {
    if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return false
    val powerManager = context.getSystemService(PowerManager::class.java)
    if (powerManager?.isPowerSaveMode == true) return false
    val scale = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
    } catch (_: Throwable) {
        1f
    }
    return scale > 0f
}
