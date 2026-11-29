package com.ayurust.feature.chats.media

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.Message
import com.ayurust.feature.chats.VideoPlayback
import com.ayurust.feature.chats.ViewerMedia
import kotlin.math.abs

/**
 * One media item available to the full-screen viewer.
 *
 * [fullSize] is `false` when only the cached chat thumbnail exists. Such an
 * entry is still shown so swiping can cross it, but it is not zoomed to full
 * resolution and videos are not played until their file is downloaded.
 */
internal data class ViewerEntry(
    val messageId: Long,
    val path: String,
    val mimeType: String,
    val isVideo: Boolean,
    val roundVideo: Boolean = false,
    val width: Int? = null,
    val height: Int? = null,
    val fullSize: Boolean = true,
)

/**
 * Immutable zoom/pan/page state of the full-screen media viewer.
 *
 * Paging stops at the edges of the loaded window: the viewer never wraps from
 * the newest loaded item to the oldest one, so one swipe can only move one
 * step. [showIndex] and [previous]/[next] reset the zoom, because a new photo
 * always opens fitted to the screen.
 *
 * All geometry is expressed in pixels; methods accept plain floats so the
 * class stays free of Compose and is covered by plain JVM tests.
 */
internal data class MediaViewerState(
    val ids: List<Long> = emptyList(),
    val index: Int = 0,
    val zoom: Float = MIN_ZOOM,
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    val currentId: Long? get() = ids.getOrNull(index)

    val canGoPrevious: Boolean get() = ids.isNotEmpty() && index > 0
    val canGoNext: Boolean get() = ids.isNotEmpty() && index < ids.lastIndex

    /**
     * Keeps the current media in place when a background refresh replaces the
     * loaded window. When the current item is gone the index is clamped and the
     * zoom is reset; a stale pan must never stick to another photo.
     */
    fun withIds(newIds: List<Long>): MediaViewerState {
        if (newIds == ids) return this
        if (newIds.isEmpty()) {
            return copy(ids = newIds, index = 0, zoom = MIN_ZOOM, panX = 0f, panY = 0f)
        }
        val current = currentId
        val kept = if (current != null) newIds.indexOf(current) else -1
        return if (kept >= 0) {
            copy(ids = newIds, index = kept)
        } else {
            copy(
                ids = newIds,
                index = index.coerceIn(0, newIds.lastIndex),
                zoom = MIN_ZOOM,
                panX = 0f,
                panY = 0f,
            )
        }
    }

    /** Shows [target], clamped to the loaded window, and fits it to the screen. */
    fun showIndex(target: Int): MediaViewerState {
        if (ids.isEmpty()) {
            return copy(index = 0, zoom = MIN_ZOOM, panX = 0f, panY = 0f)
        }
        val safe = target.coerceIn(0, ids.lastIndex)
        if (safe == index) return this
        return copy(index = safe, zoom = MIN_ZOOM, panX = 0f, panY = 0f)
    }

    fun next(): MediaViewerState = showIndex(index + 1)

    fun previous(): MediaViewerState = showIndex(index - 1)

    fun resetZoom(): MediaViewerState =
        if (zoom == MIN_ZOOM && panX == 0f && panY == 0f) {
            this
        } else {
            copy(zoom = MIN_ZOOM, panX = 0f, panY = 0f)
        }

    /** Applies a pinch step and re-clamps the pan to the new content bounds. */
    fun zoomBy(factor: Float, viewportWidth: Float, viewportHeight: Float): MediaViewerState {
        if (!factor.isFinite() || factor <= 0f) return this
        val nextZoom = clampZoom(zoom * factor)
        return copy(
            zoom = nextZoom,
            panX = clampPan(panX, viewportWidth, nextZoom),
            panY = clampPan(panY, viewportHeight, nextZoom),
        )
    }

    /** Moves the zoomed image by a touch delta, never past its edges. */
    fun panBy(dx: Float, dy: Float, viewportWidth: Float, viewportHeight: Float): MediaViewerState {
        if (zoom <= MIN_ZOOM) return resetZoom()
        if (!dx.isFinite() || !dy.isFinite()) return this
        return copy(
            panX = clampPan(panX + dx, viewportWidth, zoom),
            panY = clampPan(panY + dy, viewportHeight, zoom),
        )
    }

    /**
     * Toggles between fitted and [DOUBLE_TAP_ZOOM]. When zooming in, the tapped
     * point stays under the finger; when zooming out everything is recentred.
     */
    fun doubleTap(
        tapX: Float,
        tapY: Float,
        viewportWidth: Float,
        viewportHeight: Float,
    ): MediaViewerState {
        val target = doubleTapZoom(zoom)
        if (target <= MIN_ZOOM) return resetZoom()
        return copy(
            zoom = target,
            panX = doubleTapPan(tapX, viewportWidth, target),
            panY = doubleTapPan(tapY, viewportHeight, target),
        )
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 5f
        const val DOUBLE_TAP_ZOOM = 2.5f

        /** Any zoom above this is "zoomed in"; double tap then fits the photo. */
        const val ZOOMED_EPSILON = 1.01f

        /** Downward drag that reaches this share of the screen height dismisses. */
        const val DISMISS_DISTANCE_FRACTION = 0.22f

        /** A fast downward fling dismisses even below the distance threshold. */
        const val DISMISS_VELOCITY = 1_400f

        /** A fling still needs this much actual travel to avoid accidental dismissal. */
        const val MIN_DISMISS_DRAG_PX = 24f

        /** Horizontal travel that switches to the neighbouring media. */
        const val SWIPE_DISTANCE_FRACTION = 0.18f

        /** A fast horizontal fling switches even below the distance threshold. */
        const val SWIPE_VELOCITY = 1_100f

        /** A swipe still needs this much actual travel to avoid accidental paging. */
        const val MIN_SWIPE_DRAG_PX = 32f

        fun clampZoom(zoom: Float): Float =
            if (zoom.isNaN()) MIN_ZOOM else zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

        /** How far the content may be moved from the centre at [zoom]. */
        fun maxPan(viewportPx: Float, zoom: Float): Float {
            if (viewportPx <= 0f || zoom <= MIN_ZOOM) return 0f
            return viewportPx * (zoom - MIN_ZOOM) / 2f
        }

        fun clampPan(value: Float, viewportPx: Float, zoom: Float): Float {
            if (value.isNaN()) return 0f
            val limit = maxPan(viewportPx, zoom)
            return value.coerceIn(-limit, limit)
        }

        fun doubleTapZoom(current: Float): Float =
            if (current > ZOOMED_EPSILON) MIN_ZOOM else DOUBLE_TAP_ZOOM

        /**
         * Offset that keeps the point [tapPx] (measured from the content centre)
         * fixed while scaling to [targetZoom].
         */
        fun doubleTapPan(tapPx: Float, viewportPx: Float, targetZoom: Float): Float {
            if (viewportPx <= 0f) return 0f
            val offset = (tapPx - viewportPx / 2f) * (MIN_ZOOM - targetZoom)
            return clampPan(offset, viewportPx, targetZoom)
        }

        /** Next index with a hard stop at the last item (no wrap-around). */
        fun nextIndex(index: Int, count: Int): Int =
            if (count <= 0) 0 else (index + 1).coerceIn(0, count - 1)

        /** Previous index with a hard stop at the first item (no wrap-around). */
        fun previousIndex(index: Int, count: Int): Int =
            if (count <= 0) 0 else (index - 1).coerceIn(0, count - 1)

        fun moveIndex(index: Int, count: Int, step: Int): Int =
            if (count <= 0) 0 else (index + step).coerceIn(0, count - 1)

        /**
         * Index of [messageId] in [ids]; an unknown id falls back to the first
         * item, and an empty list answers `-1` (there is nothing to show).
         */
        fun indexOf(ids: List<Long>, messageId: Long): Int {
            if (ids.isEmpty()) return -1
            val found = ids.indexOf(messageId)
            return if (found >= 0) found else 0
        }

        /**
         * Whether releasing a downward drag should close the viewer: either the
         * drag crossed [DISMISS_DISTANCE_FRACTION] of the screen, or it was a
         * fast fling that still travelled [MIN_DISMISS_DRAG_PX].
         */
        fun shouldDismiss(dragY: Float, velocityY: Float, viewportHeight: Float): Boolean {
            if (viewportHeight <= 0f || dragY <= 0f) return false
            val distance = viewportHeight * DISMISS_DISTANCE_FRACTION
            return dragY >= distance ||
                (velocityY >= DISMISS_VELOCITY && dragY >= MIN_DISMISS_DRAG_PX)
        }

        /** `0..1` progress of the dismiss drag; drives the fading scrim. */
        fun dismissProgress(dragY: Float, viewportHeight: Float): Float {
            if (viewportHeight <= 0f || dragY <= 0f) return 0f
            return (dragY / viewportHeight).coerceIn(0f, 1f)
        }

        /**
         * Page step for a horizontal release: `1` shows the next (newer) media,
         * `-1` the previous (older) one, `0` keeps the current item.
         */
        fun swipeStep(dragX: Float, velocityX: Float, viewportWidth: Float): Int {
            if (dragX.isNaN()) return 0
            val travel = abs(dragX)
            val distance = if (viewportWidth <= 0f) {
                MIN_SWIPE_DRAG_PX
            } else {
                (viewportWidth * SWIPE_DISTANCE_FRACTION).coerceAtLeast(MIN_SWIPE_DRAG_PX)
            }
            val farEnough = travel >= distance
            val fastEnough = travel >= MIN_SWIPE_DRAG_PX &&
                abs(velocityX) >= SWIPE_VELOCITY
            if (!farEnough && !fastEnough) return 0
            val left = if (farEnough) dragX < 0f else velocityX < 0f
            return if (left) 1 else -1
        }
    }
}

private val viewerKinds = setOf(
    MediaKind.PHOTO,
    MediaKind.ANIMATION,
    MediaKind.VIDEO,
    MediaKind.VIDEO_NOTE,
)

/**
 * Builds the pager of the full-screen viewer from the media already loaded in
 * the conversation window.
 *
 * Ordering is chronological (oldest first), so a left swipe moves to the newer
 * item and a right swipe to the older one. Only messages whose full file or
 * cached thumbnail is available are included: swiping never starts a network
 * request. The currently open photo or video is always present, even if the
 * loaded window no longer contains its message.
 */
internal fun buildViewerEntries(
    messages: List<Message>,
    mediaFiles: Map<Long, String>,
    thumbnails: Map<Long, String>,
    viewer: ViewerMedia?,
    video: VideoPlayback?,
): List<ViewerEntry> {
    val entries = messages.asSequence()
        .filter { message -> message.media?.kind?.let { it in viewerKinds } == true }
        .filter { message -> message.id > 0L }
        .sortedWith(compareBy<Message> { it.sentAt }.thenBy { it.id })
        .mapNotNull { message ->
            val media = message.media ?: return@mapNotNull null
            val kind = media.kind
            val isVideo = kind == MediaKind.VIDEO || kind == MediaKind.VIDEO_NOTE
            val fullPath = when {
                !isVideo && viewer?.messageId == message.id && viewer.path.isNotBlank() -> viewer.path
                isVideo && video?.messageId == message.id && video.path.isNotBlank() -> video.path
                else -> mediaFiles[message.id]?.takeIf { it.isNotBlank() }
            }
            val preview = thumbnails[message.id]?.takeIf { it.isNotBlank() }
            val path = fullPath ?: preview ?: return@mapNotNull null
            ViewerEntry(
                messageId = message.id,
                path = path,
                mimeType = media.mimeType.ifBlank {
                    if (isVideo) "video/mp4" else "image/jpeg"
                },
                isVideo = isVideo,
                roundVideo = kind == MediaKind.VIDEO_NOTE,
                width = media.width,
                height = media.height,
                fullSize = fullPath != null,
            )
        }
        .toMutableList()

    val viewerEntry = viewer?.takeIf { it.path.isNotBlank() }?.let { opened ->
        ViewerEntry(
            messageId = opened.messageId,
            path = opened.path,
            mimeType = opened.mimeType.ifBlank { "image/jpeg" },
            isVideo = false,
            width = opened.width,
            height = opened.height,
            fullSize = true,
        )
    }
    if (viewerEntry != null && entries.none { it.messageId == viewerEntry.messageId }) {
        entries += viewerEntry
    }

    val videoEntry = video?.takeIf { it.path.isNotBlank() }?.let { opened ->
        ViewerEntry(
            messageId = opened.messageId,
            path = opened.path,
            mimeType = opened.mimeType.ifBlank { "video/mp4" },
            isVideo = true,
            roundVideo = opened.round,
            fullSize = true,
        )
    }
    if (videoEntry != null && entries.none { it.messageId == videoEntry.messageId }) {
        entries += videoEntry
    }

    return entries
}
