package com.ayurust.ui.animation

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset

/** Whether AyuRust transitions should run. The app root supplies the system preference. */
val LocalAyuMotionEnabled = compositionLocalOf { true }

/** Tracks the animator duration setting with one observer for the whole screen tree. */
@Composable
fun rememberAyuMotionEnabled(): Boolean {
    val resolver = LocalView.current.context.contentResolver
    var enabled by remember(resolver) {
        mutableStateOf(Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f)
    }
    DisposableEffect(resolver) {
        fun refresh() {
            enabled = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                refresh()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        refresh()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled
}

/**
 * The app-wide toggle can only reduce motion. Android's animator scale still
 * wins when it is disabled, so the app can never re-enable that animation.
 */
fun effectiveAyuMotionEnabled(
    systemAnimationEnabled: Boolean,
    reduceAyuMotion: Boolean,
): Boolean = systemAnimationEnabled && !reduceAyuMotion

/** Shared timings and reusable lazy-item specs for short, non-spring motion. */
object AyuMotion {
    const val Quick = 120
    const val Standard = 160
    const val Layout = 180
    const val Navigation = 220

    fun <T> tween(durationMillis: Int, delayMillis: Int = 0): TweenSpec<T> =
        TweenSpec(durationMillis, delayMillis, FastOutSlowInEasing)

    val itemFadeIn = tween<Float>(Standard)
    val itemFadeOut = tween<Float>(Quick)
    val itemPlacement = tween<IntOffset>(Layout)
}
