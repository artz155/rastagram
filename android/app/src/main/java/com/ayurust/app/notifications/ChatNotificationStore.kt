package com.ayurust.app.notifications

import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.notifications.ChatNotificationSettings
import com.ayurust.data.notifications.NotificationSettingKeys
import com.ayurust.data.notifications.QuietHours
import com.ayurust.data.notifications.parseNotificationToggle
import com.ayurust.data.notifications.parseQuietHour
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Persists per-chat notification overrides and the global quiet-hours window
 * through the existing Rust KV settings store, so they survive restarts and are
 * visible to the background sync service without a second source of truth.
 *
 * Reads are failure-tolerant: a missing bridge or a failed call returns the
 * defaults (all toggles on, quiet hours off) instead of breaking notifications.
 */
class ChatNotificationStore(
    private val provider: AyuBridgeProvider,
    private val now: () -> Long = System::currentTimeMillis,
) {

    suspend fun load(chatId: Long): ChatNotificationSettings = ChatNotificationSettings(
        sound = parseNotificationToggle(read(NotificationSettingKeys.sound(chatId))),
        vibrate = parseNotificationToggle(read(NotificationSettingKeys.vibrate(chatId))),
        preview = parseNotificationToggle(read(NotificationSettingKeys.preview(chatId))),
    )

    suspend fun setSound(chatId: Long, enabled: Boolean) {
        write(NotificationSettingKeys.sound(chatId), enabled.toString())
    }

    suspend fun setVibrate(chatId: Long, enabled: Boolean) {
        write(NotificationSettingKeys.vibrate(chatId), enabled.toString())
    }

    suspend fun setPreview(chatId: Long, enabled: Boolean) {
        write(NotificationSettingKeys.preview(chatId), enabled.toString())
    }

    suspend fun quietHours(): QuietHours = QuietHours(
        startHour = parseQuietHour(read(NotificationSettingKeys.QUIET_START)),
        endHour = parseQuietHour(read(NotificationSettingKeys.QUIET_END)),
    )

    /** `null` clears the bound and turns quiet hours off. */
    suspend fun setQuietStart(hour: Int?) {
        write(NotificationSettingKeys.QUIET_START, hour?.toString().orEmpty())
    }

    suspend fun setQuietEnd(hour: Int?) {
        write(NotificationSettingKeys.QUIET_END, hour?.toString().orEmpty())
    }

    private suspend fun read(key: String): String? {
        val bridge = bridge() ?: return null
        return runCatching { bridge.getSetting(key) }.getOrNull()
    }

    private suspend fun write(key: String, value: String) {
        val bridge = bridge() ?: return
        runCatching { bridge.setSetting(key, value, now()) }
    }

    /**
     * Settings may be opened before the startup coordinator has finished
     * opening the core, so wait for the shared provider instead of silently
     * dropping writes. Opening SQLite never runs on the caller's dispatcher.
     */
    private suspend fun bridge(): com.ayurust.data.bridge.AyuBridge? =
        provider.bridge ?: withContext(Dispatchers.IO) { provider.initialize() }
}
