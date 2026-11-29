package com.ayurust.app

import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.ayurust.app.notifications.MESSAGES_GROUP
import com.ayurust.app.notifications.MessageNotificationSummary
import com.ayurust.app.notifications.NotificationGroupState
import com.ayurust.app.notifications.chatNotificationId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Handles the inline "Reply" action attached to per-chat notifications by
 * [UpdateService]. The text goes through [com.ayurust.data.repository.TelegramRepository],
 * so Ghost Mode still governs typing/read behaviour; this receiver never sends
 * read receipts itself.
 *
 * The work outlives [onReceive] through [goAsync] and is always finished in a
 * `finally` block, so a send failure cannot leave the broadcast pending or
 * crash the process.
 */
class NotificationReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? AyuApplication
        if (app == null) {
            Log.w(TAG, "Ignoring reply: application is not AyuApplication")
            return
        }
        val chatId = intent.getLongExtra(UpdateService.EXTRA_CHAT_ID, 0L)
        if (chatId == 0L) {
            Log.w(TAG, "Ignoring reply: missing chat id")
            return
        }
        val text = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(REPLY_KEY)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (text.isEmpty()) {
            Log.w(TAG, "Ignoring reply: empty text")
            return
        }

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var sent = false
            try {
                var failure: Throwable? = null
                sent = withTimeout(REPLY_TIMEOUT_MILLIS) {
                    val container = app.container
                    // A notification can outlive the process; wait for the
                    // core instead of failing with "Rust core is not available".
                    container.bridgeProvider.initialize()
                    val result = container.telegramRepository.sendText(chatId, text)
                    failure = result.exceptionOrNull()
                    result.isSuccess
                }
                if (sent) {
                    NotificationManagerCompat.from(context).cancel(chatNotificationId(chatId))
                    NotificationGroupState.markInactive(context, chatId)
                    MessageNotificationSummary.update(context)
                } else {
                    notifyFailure(context, chatId, failure)
                }
            } catch (timeout: TimeoutCancellationException) {
                notifyFailure(context, chatId, timeout)
            } catch (error: Throwable) {
                notifyFailure(context, chatId, error)
            } finally {
                if (sent) {
                    // Tells the system the direct reply was delivered; the
                    // notification is cancelled above, so no spinner remains.
                    runCatching { setResultCode(Activity.RESULT_OK) }
                }
                runCatching { pending.finish() }
            }
        }
    }

    private fun notifyFailure(context: Context, chatId: Long, error: Throwable?) {
        Log.w(TAG, "Inline reply to chat $chatId failed", error)
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager?.getNotificationChannel(UpdateService.CHANNEL_MESSAGES) == null) {
                Log.w(TAG, "Messages channel unavailable; reply error not shown")
                return
            }
            val notifications = NotificationManagerCompat.from(context)
            if (!notifications.areNotificationsEnabled()) {
                Log.w(TAG, "Notifications disabled; reply error not shown")
                return
            }
            val open = PendingIntent.getActivity(
                context,
                chatNotificationId(chatId),
                Intent(context, MainActivity::class.java).apply {
                    // Distinct action so this PendingIntent cannot be confused
                    // with the chat notification's open intent, which shares the
                    // request code.
                    action = ACTION_OPEN_FAILED_REPLY
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(UpdateService.EXTRA_CHAT_ID, chatId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, UpdateService.CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Message not sent")
                .setContentText("Tap to open the chat and try again.")
                .setAutoCancel(true)
                .setContentIntent(open)
                .setGroup(MESSAGES_GROUP)
                .build()
            // Same id as the chat notification, so the failed reply replaces
            // the stale message alert instead of stacking next to it.
            notifications.notify(chatNotificationId(chatId), notification)
            MessageNotificationSummary.update(context)
        }.onFailure { logError ->
            Log.w(TAG, "Could not post reply error notification", logError)
        }
    }

    companion object {
        /** Key shared with the [RemoteInput] built in [UpdateService]. */
        const val REPLY_KEY = "reply_text"

        private const val TAG = "NotificationReply"
        private const val ACTION_OPEN_FAILED_REPLY = "com.ayurust.app.OPEN_FAILED_REPLY"
        private const val REPLY_TIMEOUT_MILLIS = 15_000L
    }
}
