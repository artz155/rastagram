package com.ayurust.feature.chats.media

import com.ayurust.data.model.MediaKind
import com.ayurust.data.model.MediaRef
import com.ayurust.data.model.Message
import com.ayurust.data.model.MessageStatus
import com.ayurust.feature.chats.VideoPlayback
import com.ayurust.feature.chats.ViewerMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Geometry, paging and entry building of the full-screen media viewer. */
class MediaViewerStateTest {

    private fun message(
        id: Long,
        kind: MediaKind = MediaKind.PHOTO,
        sentAt: Long = id,
        width: Int? = 800,
        height: Int? = 600,
    ): Message = Message(
        id = id,
        chatId = 1L,
        senderId = 2L,
        sentAt = sentAt,
        text = "",
        outgoing = false,
        status = MessageStatus.SENT,
        replyTo = null,
        media = MediaRef(
            id = "m$id",
            kind = kind,
            sizeBytes = 1_024L,
            mimeType = when (kind) {
                MediaKind.VIDEO, MediaKind.VIDEO_NOTE -> "video/mp4"
                else -> "image/jpeg"
            },
            width = width,
            height = height,
        ),
    )

    private fun state(
        ids: List<Long> = listOf(1L, 2L, 3L),
        index: Int = 0,
        zoom: Float = 1f,
        panX: Float = 0f,
        panY: Float = 0f,
    ) = MediaViewerState(ids = ids, index = index, zoom = zoom, panX = panX, panY = panY)

    @Test
    fun `next index stops at the last item instead of wrapping`() {
        assertEquals(1, MediaViewerState.nextIndex(0, 3))
        assertEquals(2, MediaViewerState.nextIndex(1, 3))
        assertEquals(2, MediaViewerState.nextIndex(2, 3))
    }

    @Test
    fun `previous index stops at the first item instead of wrapping`() {
        assertEquals(0, MediaViewerState.previousIndex(0, 3))
        assertEquals(0, MediaViewerState.previousIndex(1, 3))
        assertEquals(1, MediaViewerState.previousIndex(2, 3))
    }

    @Test
    fun `move index clamps to the loaded window and tolerates an empty list`() {
        assertEquals(0, MediaViewerState.moveIndex(1, 3, -5))
        assertEquals(2, MediaViewerState.moveIndex(0, 3, 9))
        assertEquals(0, MediaViewerState.moveIndex(4, 0, 1))
    }

    @Test
    fun `initial index finds the opened media and falls back to the first item`() {
        assertEquals(1, MediaViewerState.indexOf(listOf(7L, 9L, 11L), 9L))
        assertEquals(0, MediaViewerState.indexOf(listOf(7L, 9L, 11L), 99L))
        assertEquals(-1, MediaViewerState.indexOf(emptyList(), 9L))
    }

    @Test
    fun `clamp zoom keeps the 1x to 5x range and repairs NaN`() {
        assertEquals(1f, MediaViewerState.clampZoom(0.2f), 0f)
        assertEquals(5f, MediaViewerState.clampZoom(8f), 0f)
        assertEquals(3f, MediaViewerState.clampZoom(3f), 0f)
        assertEquals(1f, MediaViewerState.clampZoom(Float.NaN), 0f)
    }

    @Test
    fun `pinching in stops at 5x and pinching out stops at 1x`() {
        var zoomed = state()
        repeat(10) { zoomed = zoomed.zoomBy(2f, 1_000f, 800f) }
        assertEquals(5f, zoomed.zoom, 0f)

        var fitted = state(zoom = 3f, panX = 100f)
        fitted = fitted.zoomBy(0.1f, 1_000f, 800f)
        assertEquals(1f, fitted.zoom, 0f)
        assertEquals(0f, fitted.panX, 0f)
    }

    @Test
    fun `zoom change re-clamps the existing pan to the new content bounds`() {
        val zoomed = state(zoom = 2f, panX = 400f).zoomBy(0.75f, 1_000f, 800f)

        // At 1.5x the content may only move 250px horizontally.
        assertEquals(1.5f, zoomed.zoom, 0.01f)
        assertEquals(250f, zoomed.panX, 0f)
    }

    @Test
    fun `pan is clamped to the zoomed content bounds`() {
        val panned = state(zoom = 2f).panBy(10_000f, -10_000f, 1_000f, 800f)

        assertEquals(500f, panned.panX, 0f)
        assertEquals(-400f, panned.panY, 0f)
    }

    @Test
    fun `pan at 1x returns the image to the centre`() {
        val fitted = state(zoom = 1f, panX = 50f, panY = 50f).panBy(20f, 20f, 1_000f, 800f)

        assertEquals(0f, fitted.panX, 0f)
        assertEquals(0f, fitted.panY, 0f)
    }

    @Test
    fun `double tap zooms to 2_5x around the tapped point`() {
        val zoomed = state().doubleTap(900f, 1_500f, 1_000f, 2_000f)

        assertEquals(2.5f, zoomed.zoom, 0f)
        assertEquals(-600f, zoomed.panX, 0f)
        assertEquals(-750f, zoomed.panY, 0f)
    }

    @Test
    fun `double tap near an edge clamps the centring pan`() {
        val zoomed = state().doubleTap(0f, 0f, 1_000f, 1_000f)

        // Unclamped would be (0 - 500) * (1 - 2.5) = 750, max pan is 750.
        assertEquals(750f, zoomed.panX, 0f)
        assertEquals(750f, zoomed.panY, 0f)
    }

    @Test
    fun `double tap while zoomed fits the image again`() {
        val fitted = state(zoom = 4f, panX = 120f, panY = -80f)
            .doubleTap(500f, 500f, 1_000f, 1_000f)

        assertEquals(1f, fitted.zoom, 0f)
        assertEquals(0f, fitted.panX, 0f)
        assertEquals(0f, fitted.panY, 0f)
    }

    @Test
    fun `showing another item resets zoom and clamps the index`() {
        val zoomed = state(ids = listOf(1L, 2L, 3L), index = 1, zoom = 3f, panX = 40f)

        val next = zoomed.showIndex(2)
        assertEquals(2, next.index)
        assertEquals(1f, next.zoom, 0f)
        assertEquals(0f, next.panX, 0f)

        val clamped = zoomed.showIndex(99)
        assertEquals(2, clamped.index)
    }

    @Test
    fun `swiping past the edge keeps the zoom untouched`() {
        val zoomed = state(ids = listOf(1L, 2L), index = 1, zoom = 3f, panX = 40f)

        val same = zoomed.showIndex(2)

        assertEquals(1, same.index)
        assertEquals(3f, same.zoom, 0f)
        assertEquals(40f, same.panX, 0f)
    }

    @Test
    fun `refreshing the window keeps the visible item and its zoom`() {
        val before = state(ids = listOf(1L, 2L, 3L), index = 1, zoom = 2f, panX = 10f)

        val after = before.withIds(listOf(0L, 1L, 2L, 3L, 4L))

        assertEquals(2, after.index)
        assertEquals(2L, after.currentId)
        assertEquals(2f, after.zoom, 0f)
    }

    @Test
    fun `a removed current item clamps the index and drops the stale zoom`() {
        val before = state(ids = listOf(1L, 2L, 3L), index = 1, zoom = 2f, panX = 10f)

        val after = before.withIds(listOf(1L, 3L, 4L))

        assertEquals(3L, after.currentId)
        assertEquals(1f, after.zoom, 0f)
        assertEquals(0f, after.panX, 0f)
    }

    @Test
    fun `dismiss needs distance or a real downward fling`() {
        assertFalse(MediaViewerState.shouldDismiss(100f, 0f, 1_000f))
        assertTrue(MediaViewerState.shouldDismiss(220f, 0f, 1_000f))
        assertTrue(MediaViewerState.shouldDismiss(60f, 1_500f, 1_000f))
        assertFalse(MediaViewerState.shouldDismiss(10f, 1_500f, 1_000f))
        assertFalse(MediaViewerState.shouldDismiss(-400f, 2_000f, 1_000f))
        assertFalse(MediaViewerState.shouldDismiss(400f, 0f, 0f))
    }

    @Test
    fun `dismiss progress fades the scrim within zero and one`() {
        assertEquals(0f, MediaViewerState.dismissProgress(-50f, 1_000f), 0f)
        assertEquals(0.5f, MediaViewerState.dismissProgress(500f, 1_000f), 0f)
        assertEquals(1f, MediaViewerState.dismissProgress(2_000f, 1_000f), 0f)
        assertEquals(0f, MediaViewerState.dismissProgress(200f, 0f), 0f)
    }

    @Test
    fun `swipe step chooses the neighbouring item by distance or fling`() {
        assertEquals(1, MediaViewerState.swipeStep(-200f, 0f, 1_000f))
        assertEquals(-1, MediaViewerState.swipeStep(200f, 0f, 1_000f))
        assertEquals(0, MediaViewerState.swipeStep(-100f, 0f, 1_000f))
        assertEquals(1, MediaViewerState.swipeStep(-40f, -1_300f, 1_000f))
        assertEquals(0, MediaViewerState.swipeStep(-10f, -2_000f, 1_000f))
        assertEquals(0, MediaViewerState.swipeStep(0f, 1_500f, 1_000f))
    }

    @Test
    fun `entries are chronological and prefer full files over thumbnails`() {
        val entries = buildViewerEntries(
            messages = listOf(
                message(3, sentAt = 30),
                message(1, sentAt = 10),
                message(2, kind = MediaKind.VIDEO, sentAt = 20),
            ),
            mediaFiles = mapOf(1L to "/full/1.jpg", 2L to "/full/2.mp4"),
            thumbnails = mapOf(3L to "/thumbs/3.jpg"),
            viewer = null,
            video = null,
        )

        assertEquals(listOf(1L, 2L, 3L), entries.map { it.messageId })
        assertTrue(entries[0].fullSize)
        assertEquals("/full/1.jpg", entries[0].path)
        assertTrue(entries[1].isVideo)
        assertTrue(entries[1].fullSize)
        assertFalse(entries[2].fullSize)
        assertEquals("/thumbs/3.jpg", entries[2].path)
    }

    @Test
    fun `round videos keep their flag and non visual media are skipped`() {
        val voice = message(4, kind = MediaKind.VOICE)
        val round = message(5, kind = MediaKind.VIDEO_NOTE)

        val entries = buildViewerEntries(
            messages = listOf(voice, round),
            mediaFiles = mapOf(5L to "/full/5.mp4"),
            thumbnails = mapOf(4L to "/thumbs/4.jpg"),
            viewer = null,
            video = null,
        )

        assertEquals(listOf(5L), entries.map { it.messageId })
        assertTrue(entries[0].roundVideo)
        assertTrue(entries[0].isVideo)
    }

    @Test
    fun `media without any cached file is not paged to`() {
        val entries = buildViewerEntries(
            messages = listOf(message(1), message(2)),
            mediaFiles = emptyMap(),
            thumbnails = mapOf(2L to "/thumbs/2.jpg"),
            viewer = null,
            video = null,
        )

        assertEquals(listOf(2L), entries.map { it.messageId })
    }

    @Test
    fun `the opened photo is included even when the window no longer has it`() {
        val entries = buildViewerEntries(
            messages = emptyList(),
            mediaFiles = emptyMap(),
            thumbnails = emptyMap(),
            viewer = ViewerMedia(
                path = "/full/9.jpg",
                mimeType = "image/jpeg",
                messageId = 9L,
                width = 1_000,
                height = 500,
            ),
            video = null,
        )

        assertEquals(listOf(9L), entries.map { it.messageId })
        assertTrue(entries[0].fullSize)
        assertFalse(entries[0].isVideo)
        assertEquals(1_000, entries[0].width)
    }

    @Test
    fun `the opened video is included and marked as a player page`() {
        val entries = buildViewerEntries(
            messages = emptyList(),
            mediaFiles = emptyMap(),
            thumbnails = emptyMap(),
            viewer = null,
            video = VideoPlayback(
                path = "/full/7.mp4",
                mimeType = "video/mp4",
                messageId = 7L,
                round = true,
            ),
        )

        assertEquals(listOf(7L), entries.map { it.messageId })
        assertTrue(entries[0].fullSize)
        assertTrue(entries[0].isVideo)
        assertTrue(entries[0].roundVideo)
    }
}
