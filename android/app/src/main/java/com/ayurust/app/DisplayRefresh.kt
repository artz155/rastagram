package com.ayurust.app

import android.app.Activity
import android.os.Build
import android.view.Display

/**
 * Asks the window to use the fastest display mode the screen offers.
 *
 * Android picks a 60 Hz mode for many apps even on 90/120 Hz panels. Selecting
 * the highest mode explicitly lets Compose render at the panel's refresh rate;
 * devices with a single mode keep it because [requestHighest] is a no-op there.
 */
object DisplayRefresh {

    /** Highest refresh rate we request; very high gaming modes add heat for no gain. */
    private const val MAX_REFRESH_RATE = 120f

    fun requestHighest(activity: Activity) {
        val display: Display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display ?: return
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay ?: return
        }
        val modes = display.supportedModes.filter { it.refreshRate > 0f }
        val best = modes
            .filter { it.refreshRate <= MAX_REFRESH_RATE + 0.5f }
            .maxByOrNull { it.refreshRate }
            ?: modes.maxByOrNull { it.refreshRate }
            ?: return
        if (best.refreshRate <= 60.5f) return
        val attributes = activity.window.attributes
        if (attributes.preferredDisplayModeId == best.modeId &&
            attributes.preferredRefreshRate == best.refreshRate
        ) {
            return
        }
        attributes.preferredDisplayModeId = best.modeId
        attributes.preferredRefreshRate = best.refreshRate
        activity.window.attributes = attributes
    }
}
