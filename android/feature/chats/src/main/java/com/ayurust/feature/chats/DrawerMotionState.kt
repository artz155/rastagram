package com.ayurust.feature.chats

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Compose state for the chat-list drawer.
 *
 * [progress] is read only inside `graphicsLayer` blocks, so a running animation
 * invalidates the layer properties instead of recomposing the chat list.
 * [presented] and [isOpen] change at gesture/animation boundaries and are safe
 * to read during composition.
 *
 * Gesture callbacks are deliberately non-suspending: Compose's pointer scopes
 * are `@RestrictsSuspension`, so settles run in [scope] and can be cancelled by
 * the next drag frame.
 *
 * When [animationsEnabled] is false (system animator scale off or the app-wide
 * reduce-motion switch on) every settle snaps instead of animating, while the
 * drag itself still follows the finger.
 */
@Stable
internal class DrawerMotionState(
    private val scope: CoroutineScope,
    animationsEnabled: Boolean = true,
    private val onOpenChange: (Boolean) -> Unit = {},
) {

    private val openSpec = spring<Float>(
        dampingRatio = 0.82f,
        stiffness = 480f,
    )

    private val closeSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 600f,
    )

    var animationsEnabled: Boolean = animationsEnabled

    var progress by mutableFloatStateOf(DrawerMotion.Closed)
        private set

    /** True while the drawer (or its scrim) must be part of the composition. */
    var presented by mutableStateOf(false)
        private set

    /** True between a completed open and the start of a close. */
    var isOpen by mutableStateOf(false)
        private set

    private var settleJob: Job? = null

    /** Marks the drawer as visible as soon as a drag claims the gesture. */
    fun startDrag() {
        cancelSettle()
        if (!presented) {
            presented = true
            onOpenChange(true)
        }
    }

    /** Follows the finger with no animation; cancels any running settle. */
    fun dragBy(delta: Float) {
        startDrag()
        progress = DrawerMotion.clampProgress(progress + delta)
    }

    /** Releases a drag, settling to fully open or fully closed. */
    fun endDrag(velocity: Float) {
        val target = DrawerMotion.progress(
            drag = progress,
            velocity = velocity,
            threshold = DrawerMotion.SettleThreshold,
        )
        settle(target)
    }

    fun open() {
        presented = true
        if (!isOpen) onOpenChange(true)
        settle(DrawerMotion.Open)
    }

    fun close() {
        settle(DrawerMotion.Closed)
    }

    private fun settle(target: Float) {
        cancelSettle()
        if (!animationsEnabled) {
            progress = target
            finish(target)
            return
        }
        settleJob = scope.launch {
            animate(
                initialValue = progress,
                targetValue = target,
                animationSpec = if (target >= DrawerMotion.Open) openSpec else closeSpec,
            ) { value, _ ->
                progress = value
            }
            finish(target)
        }
    }

    private fun cancelSettle() {
        settleJob?.cancel()
        settleJob = null
    }

    private fun finish(target: Float) {
        val opened = target >= DrawerMotion.Open
        isOpen = opened
        if (!opened) {
            presented = false
            onOpenChange(false)
        }
        settleJob = null
    }
}
