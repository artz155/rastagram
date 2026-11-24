package com.ayurust.feature.recorder

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat

/** Runtime permissions required to record a video note with sound. */
internal val RecorderPermissions = arrayOf(
    Manifest.permission.CAMERA,
    Manifest.permission.RECORD_AUDIO,
)

/** Returns true when both the camera and the microphone are usable right now. */
internal fun Context.hasRecorderPermissions(): Boolean = RecorderPermissions.all { permission ->
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}

/** Returns true when the microphone is usable right now. */
internal fun Context.hasAudioPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

/** Walks up from a (possibly themed) context to the hosting [Activity], if any. */
internal fun Context.findActivity(): Activity? {
    var current: Context = this
    while (true) {
        if (current is Activity) {
            return current
        }
        current = (current as? ContextWrapper)?.baseContext ?: return null
    }
}

/** Opens this application's page in the system settings so permissions can be re-enabled. */
internal fun Context.openAppSettings() {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", packageName, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { startActivity(intent) }
}
