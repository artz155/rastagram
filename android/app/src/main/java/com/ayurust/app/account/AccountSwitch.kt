package com.ayurust.app.account

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.ayurust.app.MainActivity
import com.ayurust.app.UpdateService
import com.ayurust.app.notifications.MessageNotificationSummary
import com.ayurust.app.notifications.NotificationGroupState
import com.ayurust.app.notifications.chatNotificationId

/**
 * Restarts the UI after [AccountSlots]' active slot changed.
 *
 * A profile switch changes the session file, session key and database path, so
 * nothing cached by the old [com.ayurust.app.AppContainer] may stay alive. The
 * Activity is recreated in the same process with `CLEAR_TASK`; its `onCreate`
 * asks [com.ayurust.app.AyuApplication] for the graph of the new slot, which
 * releases the previous bridge and starts the new one.
 *
 * The foreground sync service is stopped first so it cannot keep polling the
 * old account or post notifications during the hand-off. The new Activity
 * starts it again once the new slot is authorized.
 */
object AccountSwitch {

    fun restart(context: Context) {
        UpdateService.stop(context)
        // A notification posted by the previous account must not survive the
        // switch: its reply action would target the new slot's session.
        clearMessageNotifications(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        context.startActivity(intent)
        // `CLEAR_TASK` destroys the old instance; finish() is a harmless
        // fallback on launchers that reuse the existing task.
        (context as? Activity)?.finish()
    }

    private fun clearMessageNotifications(context: Context) {
        val appContext = context.applicationContext
        val manager = NotificationManagerCompat.from(appContext)
        NotificationGroupState.activeChatIds(appContext).forEach { chatId ->
            manager.cancel(chatNotificationId(chatId))
        }
        NotificationGroupState.retainActive(appContext, emptySet())
        MessageNotificationSummary.update(appContext)
    }
}
