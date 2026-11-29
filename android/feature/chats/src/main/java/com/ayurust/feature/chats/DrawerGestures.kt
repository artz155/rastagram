package com.ayurust.feature.chats

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Dp
import kotlin.math.abs

/**
 * Horizontal drag that drives the drawer progress by [onDrag] (progress delta)
 * and settles through [onDragEnd] (progress per second).
 *
 * With [edgeWidth] the gesture is only claimed when it starts inside that strip
 * of the logical start edge, so the folder pager and chat-row swipes keep
 * working everywhere else. Without it the whole node is draggable (the open
 * sheet). Vertical gestures are never consumed, so scrolling stays intact.
 */
internal fun Modifier.drawerDragGestures(
    enabled: Boolean,
    rtl: Boolean,
    drawerWidthPx: Float,
    edgeWidth: Dp? = null,
    onDragStart: () -> Unit = {},
    onDrag: (delta: Float) -> Unit,
    onDragEnd: (velocity: Float) -> Unit,
): Modifier = pointerInput(enabled, rtl, drawerWidthPx, edgeWidth) {
    if (!enabled) return@pointerInput
    val widthPx = drawerWidthPx.coerceAtLeast(1f)
    val edgePx = edgeWidth?.toPx() ?: 0f
    val direction = if (rtl) -1f else 1f

    awaitEachGesture {
        val down = awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial,
        )
        if (edgeWidth != null) {
            val fromEdge = if (rtl) {
                down.position.x >= size.width - edgePx
            } else {
                down.position.x <= edgePx
            }
            if (!fromEdge) return@awaitEachGesture
        }

        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var totalX = 0f
        var totalY = 0f
        var dragging = false

        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            val delta = change.positionChange()
            totalX += delta.x
            totalY += delta.y

            if (!change.pressed) {
                if (dragging) change.consume()
                break
            }

            if (!dragging) {
                val slop = viewConfiguration.touchSlop
                if (abs(totalX) > slop && abs(totalX) > abs(totalY)) {
                    dragging = true
                    onDragStart()
                } else if (abs(totalY) > slop) {
                    // A vertical gesture belongs to the list or the sheet.
                    break
                }
            }

            if (dragging) {
                change.consume()
                tracker.addPosition(change.uptimeMillis, change.position)
                onDrag(direction * delta.x / widthPx)
            }
        }

        if (dragging) {
            onDragEnd(direction * tracker.calculateVelocity().x / widthPx)
        }
    }
}

/**
 * Gestures for the scrim: a tap closes the drawer, a horizontal drag closes it
 * progressively. The scrim is opaque to pointer input, so the list below never
 * sees either gesture.
 */
internal fun Modifier.drawerScrimGestures(
    rtl: Boolean,
    drawerWidthPx: Float,
    onTap: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (delta: Float) -> Unit,
    onDragEnd: (velocity: Float) -> Unit,
): Modifier = pointerInput(rtl, drawerWidthPx) {
    val widthPx = drawerWidthPx.coerceAtLeast(1f)
    val direction = if (rtl) -1f else 1f

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()

        val tracker = VelocityTracker()
        tracker.addPosition(down.uptimeMillis, down.position)
        var totalX = 0f
        var totalY = 0f
        var dragging = false
        var cancelled = false

        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) {
                cancelled = true
                break
            }
            val delta = change.positionChange()
            totalX += delta.x
            totalY += delta.y

            if (!change.pressed) {
                if (dragging) change.consume()
                break
            }

            if (!dragging) {
                val slop = viewConfiguration.touchSlop
                if (abs(totalX) > slop && abs(totalX) > abs(totalY)) {
                    dragging = true
                    onDragStart()
                } else if (abs(totalY) > slop) {
                    cancelled = true
                    break
                }
            }

            if (dragging) {
                change.consume()
                tracker.addPosition(change.uptimeMillis, change.position)
                onDrag(direction * delta.x / widthPx)
            }
        }

        when {
            dragging -> onDragEnd(direction * tracker.calculateVelocity().x / widthPx)
            !cancelled -> onTap()
        }
    }
}
