package com.ayurust.app

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import com.ayurust.app.account.AccountSlots

class AyuApplication : Application() {

    lateinit var container: AppContainer
        private set

    private var processObserver: DefaultLifecycleObserver? = null
    private var lockObserver: LifecycleEventObserver? = null

    override fun onCreate() {
        super.onCreate()
        containerFor(AccountSlots(this).activeSlot)
    }

    /**
     * Returns the dependency graph bound to [slot], rebuilding it when the
     * active account changed.
     *
     * A switch restarts the Activity in the same process, so this runs at the
     * `onCreate` boundary of the new Activity before any screen reads a
     * repository. The old graph is detached from the process lifecycle and its
     * coroutine scope is cancelled; the new graph then opens the new slot's
     * database, session file and session key lazily.
     */
    fun containerFor(slot: Int): AppContainer {
        if (::container.isInitialized && container.accountSlot == slot) return container
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        if (::container.isInitialized) {
            processObserver?.let { observer -> lifecycle.removeObserver(observer) }
            lockObserver?.let { observer -> lifecycle.removeObserver(observer) }
            processObserver = null
            lockObserver = null
            UpdateService.stop(this)
            container.release()
        }

        val created = AppContainer(this, slot)
        container = created

        // Process lifecycle is the AndroidX lifecycle of the whole process, not
        // of one Activity: it reports BACKGROUND when the last Activity stops.
        processObserver = created.lifecycleCoordinator.also { observer ->
            lifecycle.addObserver(observer)
        }

        // Lock the app when it goes to the background, like a passcode screen.
        lockObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                created.appLock.lockIfEnabled()
            }
        }.also { observer -> lifecycle.addObserver(observer) }

        // Stage B starts immediately but never blocks the first frame: work is
        // dispatched to an IO coroutine inside StartupCoordinator.
        created.startup.start()
        created.networkMonitor.start()
        return created
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            container.onTrimMemory()
        }
    }

    override fun onTerminate() {
        container.shutdown()
        super.onTerminate()
    }
}
