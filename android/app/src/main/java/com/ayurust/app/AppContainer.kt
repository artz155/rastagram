package com.ayurust.app

import android.content.Context
import android.util.Log
import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.bridge.NativeAyuBridge
import com.ayurust.data.lifecycle.LifecycleCoordinator
import com.ayurust.data.lifecycle.NetworkMonitor
import com.ayurust.data.repository.CacheRepository
import com.ayurust.data.repository.ChatRepository
import com.ayurust.data.repository.GhostRepository
import com.ayurust.data.repository.MessageRepository
import com.ayurust.data.repository.PluginRepository
import com.ayurust.data.repository.TelegramRepository
import com.ayurust.data.startup.StartupCoordinator
import com.ayurust.app.account.AccountSlots
import com.ayurust.app.security.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File

/**
 * Manual dependency graph. Deliberately no DI framework: the graph is small,
 * explicit and constructed off the main thread where it matters.
 *
 * One container is bound to one Telegram account slot: its bridge opens that
 * slot's database, [TelegramRepository] writes that slot's session file and
 * [SecretStore] wraps that slot's session key. Switching accounts releases this
 * graph and builds a new one (see [com.ayurust.app.AyuApplication.containerFor]).
 */
class AppContainer(
    context: Context,
    /** Account slot this graph is bound to; the active slot by default. */
    val accountSlot: Int = AccountSlots(context.applicationContext).activeSlot,
) {
    /**
     * Unique id of this graph. A screen captures it before an async operation
     * and compares afterwards; a different container (account switch) or a
     * released one means the result must be dropped instead of applied to the
     * new account's UI.
     */
    val generation: Long = NEXT_GENERATION.getAndIncrement()

    @Volatile
    var isReleased: Boolean = false
        private set

    val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // CPython (Chaquopy) is only linked to the app module; register the
        // executor so the plugin repository can run `python` plugins.
        com.ayurust.data.repository.PythonRuntimeProvider.runtime =
            com.ayurust.app.python.ChaquopyPythonRuntime(appContext, accountSlot)
    }

    val bridgeProvider = AyuBridgeProvider { openBridge() }
    val accounts = AccountSlots(appContext)
    val chatRepository = ChatRepository(bridgeProvider, scope = scope)
    val messageRepository = MessageRepository(bridgeProvider)
    val ghostRepository = GhostRepository(bridgeProvider)
    val pluginRepository = PluginRepository(bridgeProvider)
    val cacheRepository = CacheRepository(appContext.cacheDir)
    val secrets = SecretStore(appContext)
    val appLock = com.ayurust.app.security.AppLock(appContext)
    val appearance = com.ayurust.app.security.Appearance(appContext)
    val autoDownloadSettings = com.ayurust.app.security.AutoDownloadSettings(appContext)
    val musicLibrary = com.ayurust.app.music.MusicLibraryStore(appContext)
    val musicPlayer = com.ayurust.app.music.MusicPlayerController(appContext)
    val translationSettings = com.ayurust.app.security.TranslationSettings(appContext)
    val language = LanguageStore(appContext)
    val updates = com.ayurust.app.update.UpdateChecker(appContext)
    val notifications = NotificationSettings(appContext)
    val chatNotifications = com.ayurust.app.notifications.ChatNotificationStore(bridgeProvider)
    val telegramRepository = TelegramRepository(
        provider = bridgeProvider,
        sessionFile = accounts.sessionFile(accountSlot),
    )

    val startup = StartupCoordinator(bridgeProvider, chatRepository, ghostRepository, scope)

    val lifecycleCoordinator = LifecycleCoordinator(
        provider = bridgeProvider,
        chats = chatRepository,
        scope = scope,
        log = { message -> Log.d(TAG, message) },
    )

    val networkMonitor = NetworkMonitor(
        context = appContext,
        onAvailable = lifecycleCoordinator::onNetworkRestored,
        onLost = lifecycleCoordinator::onNetworkLost,
    )

    private fun openBridge(): AyuBridge {
        check(!isReleased) { "account container $generation has been released" }
        val databaseFile = accounts.databaseFile(accountSlot)
        databaseFile.parentFile?.mkdirs()
        return try {
            NativeAyuBridge.open(databaseFile.absolutePath)
        } catch (error: Throwable) {
            if (!looksLikeCorruption(error)) throw error
            // A corrupt cache must not brick startup: move it aside once and
            // recreate. The account can re-sync; local history is a cache.
            quarantine(databaseFile)
            Log.w(TAG, "Corrupt database quarantined; recreating", error)
            NativeAyuBridge.open(databaseFile.absolutePath)
        }
    }

    private fun looksLikeCorruption(error: Throwable): Boolean {
        val message = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase()
        return "corrupt" in message || "malformed" in message || "not a database" in message
    }

    private fun quarantine(databaseFile: File) {
        val stamp = System.currentTimeMillis()
        listOf(databaseFile, File("${databaseFile.path}-wal"), File("${databaseFile.path}-shm"))
            .filter { it.exists() }
            .forEach { file ->
                val target = File("${file.path}.corrupt-$stamp")
                if (!file.renameTo(target)) {
                    file.delete()
                }
            }
    }

    fun onTrimMemory() {
        chatRepository.onMemoryPressure()
    }

    /**
     * Stops background work when the app switches to another account slot.
     * The stale bridge/provider is dropped with the scope; the replacement
     * container gets its own SQLite connection and session.
     *
     * [isReleased] is set before the scope is cancelled so an in-flight call
     * that resumes later cannot open the old slot's database or session again.
     */
    fun release() {
        if (isReleased) return
        isReleased = true
        networkMonitor.stop()
        musicPlayer.release()
        com.ayurust.data.repository.PythonRuntimeProvider.runtime?.clearHooks()
        scope.cancel()
    }

    fun shutdown() {
        if (isReleased) return
        isReleased = true
        networkMonitor.stop()
        musicPlayer.release()
        lifecycleCoordinator.onProcessTerminating()
    }

    /** True while [generation] still identifies the live graph. */
    fun isCurrent(token: Long): Boolean = !isReleased && token == generation

    companion object {
        private const val TAG = "AyuRust"

        private val NEXT_GENERATION = java.util.concurrent.atomic.AtomicLong(1L)
    }
}
