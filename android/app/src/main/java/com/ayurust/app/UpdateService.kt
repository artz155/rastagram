package com.ayurust.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.ayurust.app.notifications.MESSAGES_GROUP
import com.ayurust.app.notifications.MESSAGE_HISTORY_LIMIT
import com.ayurust.app.notifications.MessageNotificationSummary
import com.ayurust.app.notifications.NotificationGroupState
import com.ayurust.app.notifications.NotificationMessage
import com.ayurust.app.notifications.SERVICE_NOTIFICATION_ID
import com.ayurust.app.notifications.SUMMARY_NOTIFICATION_ID
import com.ayurust.app.notifications.appDisplayName
import com.ayurust.app.notifications.chatNotificationId
import com.ayurust.app.notifications.messageNotificationPlan
import com.ayurust.app.notifications.notificationStrings
import com.ayurust.app.notifications.shouldPostChatNotification
import com.ayurust.data.model.Chat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Foreground sync loop for notifications. It keeps the MTProto update stream
 * drained while the UI is not visible and posts one MessagingStyle notification
 * per dialog whose unread counter grew, plus a silent group summary. Per-chat
 * sound, vibration and preview overrides and the global quiet-hours window are
 * read from the shared KV settings; muted dialogs are skipped before any of
 * that is evaluated. The service is started only after authorization and stops
 * itself when the session is gone.
 */
class UpdateService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private lateinit var container: AppContainer
    private lateinit var notifications: NotificationSettings
    private lateinit var prefs: SharedPreferences
    private val lastUnread = mutableMapOf<Long, Int>()
    private var baselineReady = false
    private var sessionFailures = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        container = (application as AyuApplication).container
        notifications = container.notifications
        prefs = getSharedPreferences(prefsName(), MODE_PRIVATE)
        prefs.all.forEach { (key, value) ->
            if (key.startsWith(KEY_UNREAD) && value is Int) {
                key.removePrefix(KEY_UNREAD).toLongOrNull()?.let { lastUnread[it] = value }
            }
        }
        baselineReady = prefs.getBoolean(KEY_BASELINE, false)
        createChannels()
        startForegroundCompat(serviceNotification())
        syncGroupSummary()
        loop = scope.launch { runLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        loop?.cancel()
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private suspend fun runLoop() {
        var ticks = 0
        while (scope.isActive) {
            if (!ensureSession()) {
                stopSelf()
                return
            }
            if (ProcessLifecycleOwner.get().lifecycle.currentState
                    .isAtLeast(Lifecycle.State.STARTED)
            ) {
                // The UI's poller owns updates while it is visible; the service
                // only keeps the session alive and the foreground notification.
                delay(POLL_MILLIS)
                continue
            }
            container.telegramRepository.pollUpdates()
                .onSuccess { applied ->
                    if (applied > 0) container.chatRepository.refresh()
                }
            if (ticks % 6 == 0) {
                // Reconcile checks only the newest page after a completed sync;
                // a full traversal is resumed only when it never finished.
                container.chatRepository.reconcile()
            }
            refreshNotifications()
            ticks += 1
            delay(POLL_MILLIS)
        }
    }

    private suspend fun ensureSession(): Boolean {
        if (container.telegramRepository.state.value.authorized) return true
        if (container.bridgeProvider.bridge == null) {
            // StartupCoordinator may still be opening SQLite on a cold process.
            return true
        }
        val apiId = BuildConfig.AYU_API_ID.takeIf { it != 0 } ?: container.secrets.apiId
        val apiHash = BuildConfig.AYU_API_HASH.takeIf { it.isNotBlank() }
            ?: container.secrets.apiHash
        if (apiId == null || apiHash == null) return false
        val restored = container.telegramRepository.restore(
            apiId,
            apiHash,
            // The foreground service belongs to the container of the active
            // slot, so it must restore that slot's session key and file.
            container.secrets.sessionKey(container.accountSlot),
        )
        if (restored.getOrNull()?.authorized == true) {
            sessionFailures = 0
            return true
        }
        sessionFailures += 1
        // Network may be down at boot; retry for about a minute before giving
        // up and letting the OS stop the foreground service.
        return sessionFailures < 6
    }

    private suspend fun refreshNotifications() {
        val bridge = container.bridgeProvider.bridge ?: return
        val chats = runCatching {
            bridge.listDialogs(archived = false, offset = 0, limit = 200)
        }.getOrNull() ?: return

        if (!baselineReady) {
            chats.forEach { lastUnread[it.id] = it.unreadCount }
            baselineReady = true
            persistUnread()
            return
        }

        val currentIds = chats.mapTo(HashSet()) { it.id }
        lastUnread.keys.retainAll(currentIds)
        val visible = ProcessLifecycleOwner.get().lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)
        // The baseline advances even while alerts are suppressed, so enabling
        // them again does not replay messages that arrived in the meantime.
        val alertsAllowed = notifications.enabled && screenAllowsAlerts()
        chats.forEach { chat ->
            val previous = lastUnread[chat.id] ?: 0
            if (shouldPostChatNotification(
                    alertsAllowed = alertsAllowed,
                    uiVisible = visible,
                    muted = chat.muted,
                    unreadCount = chat.unreadCount,
                    previousUnread = previous,
                )
            ) {
                notifyChat(chat)
            }
            lastUnread[chat.id] = chat.unreadCount
        }
        persistUnread()
        syncGroupSummary()
    }

    /** True unless the user restricted alerts to the time the screen is off. */
    private fun screenAllowsAlerts(): Boolean {
        if (!notifications.alertsOnlyWhenScreenOff) return true
        val power = getSystemService(PowerManager::class.java) ?: return true
        return !power.isInteractive
    }

    private fun persistUnread() {
        val editor = prefs.edit().putBoolean(KEY_BASELINE, baselineReady)
        for ((id, count) in lastUnread) {
            editor.putInt(KEY_UNREAD + id, count)
        }
        editor.apply()
    }

    private suspend fun notifyChat(chat: Chat) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val chatSettings = container.chatNotifications.load(chat.id)
        val quiet = container.chatNotifications.quietHours().includes(currentHour())
        val strings = notificationStrings(this)
        // Per-chat preview can only narrow the global master switch.
        val showText = chatSettings.preview && notifications.previewText
        val history = if (showText) recentMessages(chat) else emptyList()
        val currentTimestamp = chat.lastMessageTs * 1_000
        val senderName = history.lastOrNull { it.timestampMillis == currentTimestamp }?.sender
            ?: history.lastOrNull()?.sender
        val plan = messageNotificationPlan(
            previewEnabled = chatSettings.preview,
            showMessageText = notifications.previewText,
            chatTitle = chat.displayTitle,
            messagePreview = chat.lastMessagePreview,
            senderName = senderName,
            appName = appDisplayName(this),
            genericText = strings.notificationsNewMessage,
            soundEnabled = chatSettings.sound,
            vibrateEnabled = chatSettings.vibrate,
            quiet = quiet,
            history = history,
            lastTimestampMillis = currentTimestamp,
        )
        val layout = plan.layout
        val requestCode = chatNotificationId(chat.id)
        val open = PendingIntent.getActivity(
            this,
            requestCode,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_CHAT_ID, chat.id)
                putExtra(EXTRA_CHAT_TITLE, chat.displayTitle)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Mutable because the system attaches the typed RemoteInput result to
        // this broadcast on API 31+. The receiver itself stays unexported.
        val reply = PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(this, NotificationReplyReceiver::class.java)
                .putExtra(EXTRA_CHAT_ID, chat.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val remoteInput = RemoteInput.Builder(NotificationReplyReceiver.REPLY_KEY)
            .setLabel("Reply")
            .build()
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notification,
            "Reply",
            reply,
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .build()
        // MessagingStyle needs at least one Person; the layout always supplies
        // one generic line even when previews are disabled.
        val style = NotificationCompat.MessagingStyle(
            Person.Builder()
                .setName(layout.messages.lastOrNull()?.sender ?: layout.conversationTitle)
                .build(),
        ).setConversationTitle(layout.conversationTitle)
            .setGroupConversation(true)
        layout.messages.forEach { message ->
            style.addMessage(
                message.text,
                message.timestampMillis,
                Person.Builder().setName(message.sender).build(),
            )
        }
        val builder = NotificationCompat.Builder(this, messagesChannel(plan.sound, plan.vibrate))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(layout.title)
            .setContentText(layout.text)
            .setStyle(style)
            .setWhen(currentTimestamp)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setGroup(MESSAGES_GROUP)
            .addAction(replyAction)
            .addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_notification,
                    strings.markAsRead,
                    PendingIntent.getBroadcast(
                        this,
                        requestCode,
                        Intent(this, NotificationActionReceiver::class.java)
                            .setAction(ACTION_MARK_READ)
                            .putExtra(EXTRA_CHAT_ID, chat.id),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).build(),
            )
        // Channels carry the main behaviour; the per-notification fields also
        // cover the pre-channel path and keep the intent explicit.
        if (!plan.sound) {
            builder.setSound(null)
        }
        if (!plan.vibrate) {
            builder.setVibrate(longArrayOf(0L))
        }
        if (!plan.sound && !plan.vibrate) {
            builder.setSilent(true)
        }
        manager.notify(requestCode, builder.build())
        NotificationGroupState.markActive(this, chat.id)
        MessageNotificationSummary.update(this)
    }

    /** Newest five cached incoming messages, oldest first. */
    private suspend fun recentMessages(chat: Chat): List<NotificationMessage> {
        val page = runCatching {
            container.messageRepository.loadPage(
                chatId = chat.id,
                beforeId = null,
                limit = MESSAGE_HISTORY_LIMIT,
            )
        }.getOrNull() ?: return emptyList()
        return page.messages.asReversed()
            .filter { !it.outgoing && !it.deleted }
            .map { message ->
                NotificationMessage(
                    sender = message.senderName.orEmpty(),
                    text = message.text,
                    timestampMillis = message.sentAt * 1_000,
                )
            }
    }

    /**
     * Drops chats whose system notification was cancelled by tapping it and
     * refreshes the summary only when the active set actually changed.
     */
    private fun syncGroupSummary() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val present = manager.activeNotifications
            .asSequence()
            .filter { it.id != SUMMARY_NOTIFICATION_ID && it.notification.group == MESSAGES_GROUP }
            .mapTo(HashSet()) { it.id }
        val active = NotificationGroupState.activeChatIds(this)
        val remaining = active.filterTo(HashSet()) { chatNotificationId(it) in present }
        if (remaining.size != active.size) {
            NotificationGroupState.retainActive(this, remaining)
            MessageNotificationSummary.update(this)
        }
    }

    /**
     * Picks the channel whose system-level sound/vibration flags match the
     * per-chat overrides. Quiet hours reuse the fully silent channel.
     */
    private fun messagesChannel(sound: Boolean, vibrate: Boolean): String = when {
        sound && vibrate -> CHANNEL_MESSAGES
        !sound && vibrate -> CHANNEL_MESSAGES_SILENT
        sound && !vibrate -> CHANNEL_MESSAGES_NO_VIBRATION
        else -> CHANNEL_MESSAGES_SILENT_NO_VIBRATION
    }

    private fun currentHour(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

    /**
     * Unread baseline is per account slot. Slot 0 keeps the historical
     * preference name; other slots get their own file so switching accounts
     * does not compare against the previous account's counters.
     */
    private fun prefsName(): String =
        if (container.accountSlot <= 0) {
            PREFS_NOTIFICATIONS
        } else {
            "$PREFS_NOTIFICATIONS-${container.accountSlot}"
        }

    private fun serviceNotification(): Notification {
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, UpdateService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("AyuRust is connected")
            .setContentText("Receiving messages and notifications")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notification),
                    "Stop",
                    stop,
                ).build(),
            )
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(SERVICE_NOTIFICATION_ID, notification)
        }
    }

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SERVICE,
                "Connection",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps message sync running"
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MESSAGES,
                "Messages",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "New Telegram messages"
                enableVibration(true)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MESSAGES_SILENT,
                "Messages (silent)",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "New Telegram messages without sound"
                setSound(null, null)
                enableVibration(true)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MESSAGES_NO_VIBRATION,
                "Messages (no vibration)",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "New Telegram messages without vibration"
                enableVibration(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MESSAGES_SILENT_NO_VIBRATION,
                "Messages (quiet)",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "New Telegram messages without sound or vibration"
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    companion object {
        private const val CHANNEL_SERVICE = "connection"
        internal const val CHANNEL_MESSAGES = "messages"
        private const val CHANNEL_MESSAGES_SILENT = "messages_silent"
        private const val CHANNEL_MESSAGES_NO_VIBRATION = "messages_no_vibration"
        internal const val CHANNEL_MESSAGES_SILENT_NO_VIBRATION = "messages_silent_no_vibration"
        private const val POLL_MILLIS = 10_000L
        private const val ACTION_STOP = "com.ayurust.app.STOP_SYNC"
        internal const val ACTION_MARK_READ = "com.ayurust.app.MARK_READ"
        private const val PREFS_NOTIFICATIONS = "notifications"
        private const val KEY_UNREAD = "unread_"
        private const val KEY_BASELINE = "baseline_ready"
        const val EXTRA_CHAT_ID = "com.ayurust.app.CHAT_ID"
        const val EXTRA_CHAT_TITLE = "com.ayurust.app.CHAT_TITLE"

        fun start(context: Context) {
            val intent = Intent(context, UpdateService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, UpdateService::class.java))
        }
    }
}
