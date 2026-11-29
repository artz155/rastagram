package com.ayurust.feature.chats

/**
 * Pure math behind the chat-list drawer animation.
 *
 * Progress runs from [Closed] (drawer off screen, content at rest) to [Open]
 * (drawer fully visible, content shifted by a small parallax and dimmed by the
 * scrim). Keeping the thresholds and clamps here lets JVM tests cover the
 * gesture settling rules, including the RTL direction, without an emulator.
 *
 * All `Dp` values are returned as plain floats in dp; the composable converts
 * them to pixels with the current density.
 */
object DrawerMotion {

    /** Progress of a fully closed drawer. */
    const val Closed = 0f

    /** Progress of a fully open drawer. */
    const val Open = 1f

    /** Default fraction of the drawer width a release must cross to stay open. */
    const val SettleThreshold = 0.4f

    /**
     * Progress per second that decides the direction of a release regardless of
     * the travelled distance. With a ~360dp wide drawer this is ~460dp/s.
     */
    const val FlingVelocity = 1.3f

    /** Scrim opacity with the drawer fully open (Material's default scrim). */
    const val MaxScrimAlpha = 0.32f

    /** Content travel at [Open], in dp. Deliberately small (<= 24dp). */
    const val MaxParallaxDp = 20f

    /** Content scale at [Open]. */
    const val ContentScaleAtOpen = 0.98f

    /** Width of the start-edge strip that can start an opening drag. */
    const val EdgeSwipeWidthDp = 20f

    /** Clamps any progress-like value to [Closed]..[Open]; NaN becomes closed. */
    fun clampProgress(value: Float): Float = when {
        value.isNaN() || value <= Closed -> Closed
        value >= Open -> Open
        else -> value
    }

    /**
     * Settles a drag release.
     *
     * [drag] is the current progress (0..1), [velocity] is the progress change
     * per second (positive opens) and [threshold] is the position boundary.
     * A fast fling wins over the position so a short, quick swipe still opens or
     * closes; otherwise the threshold decides. The result is always exactly
     * [Closed] or [Open], which keeps the spring target stable.
     */
    fun progress(drag: Float, velocity: Float, threshold: Float): Float {
        val current = clampProgress(drag)
        val boundary = clampProgress(threshold)
        val speed = if (velocity.isNaN()) 0f else velocity
        return when {
            speed >= FlingVelocity -> Open
            speed <= -FlingVelocity -> Closed
            current >= boundary -> Open
            else -> Closed
        }
    }

    /**
     * Incremental progress for a horizontal drag of [dragPx] pixels. Dragging
     * away from the logical start edge opens the drawer, so the sign flips in
     * RTL where the drawer lives on the right.
     */
    fun dragDelta(dragPx: Float, widthPx: Float, rtl: Boolean): Float {
        if (widthPx <= 0f || dragPx.isNaN() || dragPx == 0f) return 0f
        val direction = if (rtl) -1f else 1f
        return direction * dragPx / widthPx
    }

    /** Applies a horizontal drag to [start] and clamps the result to 0..1. */
    fun dragProgress(start: Float, dragPx: Float, widthPx: Float, rtl: Boolean): Float =
        clampProgress(start + dragDelta(dragPx, widthPx, rtl))

    /** Content travel in dp, capped so the list never drifts far. */
    fun parallax(progress: Float): Float = clampProgress(progress) * MaxParallaxDp

    /** Content scale, from 1 at rest to [ContentScaleAtOpen] when open. */
    fun contentScale(progress: Float): Float =
        1f - (1f - ContentScaleAtOpen) * clampProgress(progress)

    /** Scrim opacity, proportional to progress and capped at [MaxScrimAlpha]. */
    fun scrimAlpha(progress: Float): Float = clampProgress(progress) * MaxScrimAlpha
}
