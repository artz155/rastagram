package com.ayurust.ui.media

/** What a media tile should render for the current frame. */
enum class AnimatedMediaRenderMode {
    /** Keep the existing static image / thumbnail. */
    STATIC_IMAGE,

    /** Run a Lottie composition. */
    LOTTIE,

    /** Run a pooled WebM player. */
    VIDEO,
}

/**
 * Memory and decoder limits shared by stickers and inline custom emoji.
 *
 * One engine avoids a second player/renderer stack: the panel, the message
 * bubbles and the emoji picker all compete for the same budget.
 */
data class AnimatedMediaLimits(
    /** Total estimated RAM for active decoders plus cached compositions. */
    val ramBudgetBytes: Long = DEFAULT_RAM_BUDGET_BYTES,
    /** Lottie compositions allowed to animate at the same time. */
    val maxLottieDecoders: Int = DEFAULT_MAX_LOTTIE_DECODERS,
    /** ExoPlayer instances allowed to exist at the same time. */
    val maxVideoPlayers: Int = DEFAULT_MAX_VIDEO_PLAYERS,
    /** Conservative per-player cost: surface, decoder and input buffers. */
    val videoPlayerCostBytes: Long = DEFAULT_VIDEO_PLAYER_COST_BYTES,
    /** Floor for a parsed Lottie composition, which is never tiny. */
    val minLottieCostBytes: Long = DEFAULT_MIN_LOTTIE_COST_BYTES,
) {
    init {
        require(ramBudgetBytes > 0) { "ramBudgetBytes must be positive" }
        require(maxLottieDecoders >= 0) { "maxLottieDecoders must not be negative" }
        require(maxVideoPlayers >= 0) { "maxVideoPlayers must not be negative" }
        require(videoPlayerCostBytes > 0) { "videoPlayerCostBytes must be positive" }
        require(minLottieCostBytes > 0) { "minLottieCostBytes must be positive" }
    }

    companion object {
        const val DEFAULT_RAM_BUDGET_BYTES = 24L * 1024L * 1024L
        const val DEFAULT_MAX_LOTTIE_DECODERS = 2
        const val DEFAULT_MAX_VIDEO_PLAYERS = 3
        const val DEFAULT_VIDEO_PLAYER_COST_BYTES = 8L * 1024L * 1024L
        const val DEFAULT_MIN_LOTTIE_COST_BYTES = 256L * 1024L
    }
}

/** One visible tile asking for a decoder. */
data class AnimatedMediaRequest(
    val key: String,
    val mode: AnimatedMediaRenderMode,
    val costBytes: Long,
) {
    init {
        require(key.isNotBlank()) { "key must not be blank" }
        require(costBytes >= 0L) { "costBytes must not be negative" }
    }

    companion object {
        fun static(key: String): AnimatedMediaRequest =
            AnimatedMediaRequest(key, AnimatedMediaRenderMode.STATIC_IMAGE, 0L)

        fun lottie(
            key: String,
            fileSizeBytes: Long,
            limits: AnimatedMediaLimits = AnimatedMediaLimits(),
        ): AnimatedMediaRequest = AnimatedMediaRequest(
            key = key,
            mode = AnimatedMediaRenderMode.LOTTIE,
            costBytes = AnimatedMediaPolicy.lottieCostBytes(fileSizeBytes, limits.minLottieCostBytes),
        )

        fun video(
            key: String,
            limits: AnimatedMediaLimits = AnimatedMediaLimits(),
        ): AnimatedMediaRequest = AnimatedMediaRequest(
            key = key,
            mode = AnimatedMediaRenderMode.VIDEO,
            costBytes = limits.videoPlayerCostBytes,
        )
    }
}

/**
 * Pure format/capability policy. Kept free of Android and Lottie types so the
 * choice is unit-testable and identical for every caller.
 */
object AnimatedMediaPolicy {

    /**
     * Picks a render mode.
     *
     * WebM alpha is the important honest branch: Media3/MediaCodec do not
     * expose the VP9 alpha plane, so a sticker that requires transparency must
     * keep its static thumbnail instead of silently drawing an opaque box.
     */
    fun decide(
        format: AnimatedMediaFormat,
        animationsEnabled: Boolean = true,
        lottieAvailable: Boolean = true,
        requiresAlpha: Boolean = true,
        webmAlphaSupported: Boolean = false,
    ): AnimatedMediaRenderMode = when {
        !animationsEnabled -> AnimatedMediaRenderMode.STATIC_IMAGE
        format.isLottie ->
            if (lottieAvailable) AnimatedMediaRenderMode.LOTTIE else AnimatedMediaRenderMode.STATIC_IMAGE
        format == AnimatedMediaFormat.WEBM ->
            if (requiresAlpha && !webmAlphaSupported) {
                AnimatedMediaRenderMode.STATIC_IMAGE
            } else {
                AnimatedMediaRenderMode.VIDEO
            }
        else -> AnimatedMediaRenderMode.STATIC_IMAGE
    }

    /**
     * Conservative decoded-size estimate. Lottie keeps parsed layers and some
     * bitmap assets, so four times the file plus a floor is a safer budget than
     * the compressed byte count. A single composition is capped so one huge
     * sticker cannot lock every other tile out.
     */
    fun lottieCostBytes(
        fileSizeBytes: Long,
        minimumBytes: Long = AnimatedMediaLimits.DEFAULT_MIN_LOTTIE_COST_BYTES,
    ): Long {
        val size = fileSizeBytes.coerceIn(0L, MAX_LOTTIE_FILE_BYTES)
        val scaled = if (size > (Long.MAX_VALUE - minimumBytes) / 4L) {
            Long.MAX_VALUE
        } else {
            size * 4L + minimumBytes
        }
        return scaled.coerceIn(minimumBytes, MAX_LOTTIE_COST_BYTES)
    }

    /** Media3 cannot guarantee VP9/WebM alpha, so this is deliberately false. */
    const val WEBM_ALPHA_SUPPORTED = false

    private const val MAX_LOTTIE_FILE_BYTES = 8L * 1024L * 1024L
    private const val MAX_LOTTIE_COST_BYTES = 16L * 1024L * 1024L
}
