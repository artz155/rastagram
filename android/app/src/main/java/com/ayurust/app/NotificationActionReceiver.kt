package com.ayurust.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.ayurust.app.notifications.MessageNotificationSummary
import com.ayurust.app.notifications.NotificationGroupState
import com.ayurust.app.notifications.chatNotificationId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles the "Mark as read" notification action without opening the app.
 *
 * The action carries the chat id; the shared [chatNotificationId] mapping is
 * used here so the receiver cancels the same notification that the service
 * posted and updates the group summary.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateService.ACTION_MARK_READ) return
        val chatId = intent.getLongExtra(UpdateService.EXTRA_CHAT_ID, 0L)
        if (chatId == 0L) return
        val pending = goAsync()
        val app = context.applicationContext as? AyuApplication
        if (app == null) {
            pending.finish()
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching { app.container.telegramRepository.markRead(chatId) }
                NotificationManagerCompat.from(context).cancel(chatNotificationId(chatId))
                NotificationGroupState.markInactive(context, chatId)
                MessageNotificationSummary.update(context)
            } finally {
                pending.finish()
            }
        }
    }
}
