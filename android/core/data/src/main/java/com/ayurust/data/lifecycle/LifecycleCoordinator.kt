package com.ayurust.data.lifecycle

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import android.os.SystemClock
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.LifecycleEffect
import com.ayurust.data.repository.ChatRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Translates Android process lifecycle into core lifecycle events.
 *
 * A single delayed job is scheduled when the app goes to background; it fires
 * once at the idle threshold and is cancelled on return. There is no periodic
 * timer, no polling and no foreground service.
 */
class LifecycleCoordinator(
    private val provider: AyuBridgeProvider,
    private val chats: ChatRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    private val idleAfterMs: Long = IDLE_AFTER_MS,
    private val onEffect: (LifecycleEffect) -> Unit = {},
    private val log: (String) -> Unit = {},
) : DefaultLifecycleObserver {

    private var idleJob: Job? = null
    @Volatile
    private var visiblePending = false
    @Volatile
    private var hiddenPending = false

    init {
        // The first lifecycle event can arrive before the native core finishes
        // opening the database. Replay the latest visibility once the bridge is
        // ready instead of losing it for the whole session.
        scope.launch {
            provider.status.collect { status ->
                if (status is BridgeStatus.Ready) {
                    when {
                        visiblePending -> dispatch("visible-replay") { bridge -> bridge.onVisible(clock()) }
                        hiddenPending -> {
                            hiddenPending = false
                            dispatch("hidden-replay") { bridge -> bridge.onHidden(clock()) }
                        }
                    }
                }
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        visiblePending = true
        hiddenPending = false
        idleJob?.cancel()
        idleJob = null
        dispatch("visible") { bridge -> bridge.onVisible(clock()) }
    }

    override fun onStop(owner: LifecycleOwner) {
        visiblePending = false
        hiddenPending = true
        dispatch("hidden") { bridge -> bridge.onHidden(clock()) }
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(idleAfterMs)
            dispatch("idle-tick") { bridge -> bridge.tick(clock()) }
        }
    }

    fun onNetworkLost() {
        dispatch("network-lost") { bridge -> bridge.onNetworkLost(clock()) }
    }

    fun onNetworkRestored() {
        dispatch("network-restored") { bridge -> bridge.onNetworkRestored() }
    }

    fun onProcessTerminating() {
        dispatch("terminate") { bridge -> bridge.onTerminate() }
    }

    private fun dispatch(
        event: String,
        call: suspend (com.ayurust.data.bridge.AyuBridge) -> List<LifecycleEffect>,
    ) {
        val bridge = provider.bridge ?: return
        scope.launch {
            try {
                val effects = call(bridge)
                effects.forEach { effect ->
                    log("lifecycle=$event effect=$effect")
                    handle(effect)
                }
            } catch (error: Throwable) {
                log("lifecycle=$event failed: ${error.message}")
            }
        }
    }

    private fun handle(effect: LifecycleEffect) {
        when (effect) {
            LifecycleEffect.ReleaseCaches -> chats.onMemoryPressure()
            // Reconnect scheduling belongs to the MTProto session (Stage 4). The
            // effect is surfaced now so the session driver can consume it
            // without changing the state machine.
            is LifecycleEffect.ScheduleReconnect -> Unit
            else -> Unit
        }
        onEffect(effect)
    }

    companion object {
        /** Must match `LifecycleConfig::default().idle_after` in Rust. */
        const val IDLE_AFTER_MS = 10 * 60 * 1000L
    }
}
