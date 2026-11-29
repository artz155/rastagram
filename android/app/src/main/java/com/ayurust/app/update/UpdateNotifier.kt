package com.ayurust.app.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ayurust.app.BuildConfig
import com.ayurust.app.MainActivity
import com.ayurust.app.R
import java.security.MessageDigest

/** Background update notifications; never downloads or installs by itself. */
object UpdateNotifier {

    private const val CHANNEL_ID = "updates"
    private const val NOTIFICATION_ID = 0xA11
    private const val PREFS = "updates_notify"
    private const val KEY_PREFIX = "notified:"

    fun postIfNeeded(context: Context, info: UpdateInfo, manifestUrl: String): Boolean {
        val feed = manifestUrl.trim()
        if (feed.isEmpty()) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storeKey = stateKey(feed)
        val lastNotified = prefs.getInt(storeKey, 0)
        if (!UpdatePolicy.shouldNotify(
                BuildConfig.VERSION_CODE,
                info.versionCode,
                lastNotified,
            )
        ) {
            return false
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val channel = createChannel(context)
        if (channel?.importance == NotificationManager.IMPORTANCE_NONE) {
            return false
        }
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val version = UpdatePolicy.displayVersion(info.versionName)
        val title = if (version != null) {
            context.getString(R.string.update_notification_title, version)
        } else {
            context.getString(R.string.update_notification_title_generic)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.update_notification_body))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .build()
        val posted = runCatching {
            manager.notify(NOTIFICATION_ID, notification)
        }.isSuccess
        if (posted) {
            prefs.edit().putInt(storeKey, info.versionCode).apply()
        }
        return posted
    }

    /** Never stores the raw feed URL, only a digest, so credentials stay out of prefs. */
    private fun stateKey(manifestUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(manifestUrl.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { byte ->
            ((byte.toInt() and 0xFF) + 0x100).toString(16).substring(1)
        }
        return KEY_PREFIX + hex
    }

    private fun createChannel(context: Context): NotificationChannel? {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return null
        manager.getNotificationChannel(CHANNEL_ID)?.let { return it }
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.update_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.update_channel_description)
        }
        manager.createNotificationChannel(channel)
        return channel
    }
}
