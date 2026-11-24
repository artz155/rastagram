package com.ayurust.app

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.lifecycle.ProcessLifecycleOwner

class AyuApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // Process lifecycle is the AndroidX lifecycle of the whole process, not
        // of one Activity: it reports BACKGROUND when the last Activity stops.
        ProcessLifecycleOwner.get().lifecycle.addObserver(container.lifecycleCoordinator)

        // Stage B starts immediately but never blocks the first frame: work is
        // dispatched to an IO coroutine inside StartupCoordinator.
        container.startup.start()
        container.networkMonitor.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            container.onTrimMemory()
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            // Best-effort process-death hook: Android does not call onTerminate
            // on real devices, but this callback is delivered before reclaim.
            container.lifecycleCoordinator.onProcessTerminating()
        }
    }

    override fun onTerminate() {
        container.shutdown()
        super.onTerminate()
    }
}
