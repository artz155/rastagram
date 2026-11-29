package com.ayurust.feature.chats

import com.ayurust.ui.animation.effectiveAyuMotionEnabled

/**
 * Resolves whether AyuRust transitions should run.
 *
 * Both app switches can only turn motion off: the system animator scale still
 * wins when it is disabled, so the app never re-enables an animation Android
 * asked to skip.
 */
fun ayuMotionEnabled(
    systemAnimationEnabled: Boolean,
    reduceAyuMotion: Boolean,
    quickTransitions: Boolean,
): Boolean = effectiveAyuMotionEnabled(systemAnimationEnabled, reduceAyuMotion) &&
    !quickTransitions
