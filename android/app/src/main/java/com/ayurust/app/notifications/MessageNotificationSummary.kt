package com.ayurust.app.notifications

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ayurust.app.AyuApplication
import com.ayurust.app.MainActivity
import com.ayurust.app.R
import com.ayurust.app.UpdateService
import com.ayurust.ui.strings.EnglishStrings
import com.ayurust.ui.strings.RussianStrings
import com.ayurust.ui.strings.UiStrings
import java.util.Locale

/**
 * Tracks which chats currently own a posted message notification. The set is
 * kept in the same private preferences file as the unread baseline so the
 * service and the notification action receivers agree on the summary count even
 * when the process was recreated between the post and the "Mark as read" tap.
 */
object NotificationGroupState {

    private const val PREFS = "notifications"
    private const val KEY_ACTIVE_CHATS = "active_chats"

    fun activeChatIds(context: Context): Set<Long> = prefs(context)
        .getStringSet(KEY_ACTIVE_CHATS, emptySet<String>())
        .orEmpty()
        .mapNotNullTo(LinkedHashSet()) { it.toLongOrNull() }

    fun markActive(context: Context, chatId: Long) {
        val ids = activeChatIds(context)
        if (chatId in ids) return
        prefs(context).edit()
            .putStringSet(KEY_ACTIVE_CHATS, (ids + chatId).mapTo(HashSet()) { it.toString() })
            .apply()
    }

    fun markInactive(context: Context, chatId: Long) {
        val ids = activeChatIds(context)
        if (chatId !in ids) return
        prefs(context).edit()
            .putStringSet(KEY_ACTIVE_CHATS, (ids - chatId).mapTo(HashSet()) { it.toString() })
            .apply()
    }

    /** Drops ids whose system notification was cancelled outside the receivers. */
    fun retainActive(context: Context, keep: Set<Long>) {
        val current = activeChatIds(context)
        if (current == keep) return
        prefs(context).edit()
            .putStringSet(KEY_ACTIVE_CHATS, keep.mapTo(HashSet()) { it.toString() })
            .apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Keeps the group summary in sync with [NotificationGroupState]. The summary is
 * silent, grouped with the per-chat notifications and cancelled as soon as the
 * last chat notification disappears.
 */
object MessageNotificationSummary {

    private const val ACTION_OPEN_SUMMARY = "com.ayurust.app.OPEN_MESSAGE_GROUP"

    fun update(context: Context) {
        val appContext = context.applicationContext
        val manager = NotificationManagerCompat.from(appContext)
        val summary = messageGroupSummary(
            activeChats = NotificationGroupState.activeChatIds(appContext).size,
            appName = appDisplayName(appContext),
            genericText = notificationStrings(appContext).notificationsNewMessage,
        )
        if (summary == null || !canPostNotifications(appContext, manager)) {
            manager.cancel(SUMMARY_NOTIFICATION_ID)
            return
        }
        val open = PendingIntent.getActivity(
            appContext,
            SUMMARY_NOTIFICATION_ID,
            Intent(appContext, MainActivity::class.java).apply {
                action = ACTION_OPEN_SUMMARY
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, summaryChannel(appContext))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(summary.title)
            .setContentText(summary.text)
            .setNumber(summary.chatCount)
            .setGroup(MESSAGES_GROUP)
            .setGroupSummary(true)
            // androidx.core 1.15 has no setGroupAlertSummary(false); only the
            // children may alert, so the summary itself stays silent.
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { manager.notify(SUMMARY_NOTIFICATION_ID, notification) }
    }

    private fun summaryChannel(context: Context): String {
        val manager = context.getSystemService(NotificationManager::class.java)
        val quiet = manager?.getNotificationChannel(
            UpdateService.CHANNEL_MESSAGES_SILENT_NO_VIBRATION,
        )
        return if (quiet != null) {
            UpdateService.CHANNEL_MESSAGES_SILENT_NO_VIBRATION
        } else {
            UpdateService.CHANNEL_MESSAGES
        }
    }

    private fun canPostNotifications(
        context: Context,
        manager: NotificationManagerCompat,
    ): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return true
    }
}

/** Application label used as the generic title/summary title. */
internal fun appDisplayName(context: Context): String {
    val info = context.applicationInfo
    if (info.labelRes != 0) {
        runCatching { context.getString(info.labelRes) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
    }
    return context.packageManager.getApplicationLabel(info).toString()
        .ifBlank { context.packageName }
}

/** Strings for notification bodies, following the app language override. */
internal fun notificationStrings(context: Context): UiStrings {
    val language = (context.applicationContext as? AyuApplication)
        ?.container
        ?.language
        ?.language
        ?.value
        ?: Locale.getDefault().language
    return if (language == "ru") RussianStrings else EnglishStrings
}
