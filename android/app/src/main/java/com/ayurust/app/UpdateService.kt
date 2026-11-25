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
import androidx.core.app.RemoteInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.ayurust.data.model.Chat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground sync loop for notifications. It keeps the MTProto update stream
 * drained while the UI is not visible and posts one notification per dialog
 * whose unread counter grew. The service is started only after authorization
 * and stops itself when the session is gone.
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
        prefs = getSharedPreferences(PREFS_NOTIFICATIONS, MODE_PRIVATE)
        prefs.all.forEach { (key, value) ->
            if (key.startsWith(KEY_UNREAD) && value is Int) {
                key.removePrefix(KEY_UNREAD).toLongOrNull()?.let { lastUnread[it] = value }
            }
        }
        baselineReady = prefs.getBoolean(KEY_BASELINE, false)
        createChannels()
        startForegroundCompat(serviceNotification())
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
                container.telegramRepository.syncDialogs()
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
            container.secrets.sessionKey(),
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
            if (alertsAllowed && !visible && chat.unreadCount > previous && !chat.muted) {
                notifyChat(chat)
            }
            lastUnread[chat.id] = chat.unreadCount
        }
        persistUnread()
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

    private fun notifyChat(chat: Chat) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val open = PendingIntent.getActivity(
            this,
            chat.id.hashCode(),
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
            chat.id.hashCode(),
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
        val preview = chat.lastMessagePreview.trim()
        val showPreview = notifications.previewText && preview.isNotEmpty()
        val text = if (showPreview) preview else "New message"
        val builder = NotificationCompat.Builder(this, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(chat.displayTitle)
            .setContentText(text)
            .setWhen(chat.lastMessageTs * 1_000)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setGroup(GROUP_MESSAGES)
            .addAction(replyAction)
        if (showPreview) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(preview))
        }
        val chatPrefs = container.chatNotifications
        if (!chatPrefs.sound(chat.id)) {
            builder.setSilent(true)
        }
        if (!chatPrefs.vibration(chat.id)) {
            builder.setVibrate(longArrayOf(0L))
        }
        manager.notify(chat.id.hashCode(), builder.build())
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
    }

    companion object {
        private const val CHANNEL_SERVICE = "connection"
        internal const val CHANNEL_MESSAGES = "messages"
        private const val GROUP_MESSAGES = "messages"
        private const val SERVICE_NOTIFICATION_ID = 1
        private const val POLL_MILLIS = 10_000L
        private const val ACTION_STOP = "com.ayurust.app.STOP_SYNC"
        private const val PREFS_NOTIFICATIONS = "notifications"
        private const val KEY_UNREAD = "unread_"
        private const val KEY_BASELINE = "baseline_ready"
        const val EXTRA_CHAT_ID = "com.ayurust.app.CHAT_ID"
        const val EXTRA_CHAT_TITLE = "com.ayurust.app.CHAT_TITLE"

        fun start(context: Context) {
            val intent = Intent(context, UpdateService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, UpdateService::class.java))
        }
    }
}
