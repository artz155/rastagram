package com.ayurust.data.startup

import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.BridgeStatus
import com.ayurust.data.model.StartupPhase
import com.ayurust.data.model.StartupState
import com.ayurust.data.repository.ChatRepository
import com.ayurust.data.repository.GhostRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Staged startup.
 *
 * A. The Activity/Compose tree is already visible; this coordinator never gates
 *    it. B. The native core opens SQLite off the main thread. C. The first local
 *    page is loaded. Network sync is Stage 4 and is explicitly reported as
 *    deferred instead of being simulated.
 */
class StartupCoordinator(
    private val provider: AyuBridgeProvider,
    private val chats: ChatRepository,
    private val ghost: GhostRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(StartupState())
    val state: StateFlow<StartupState> = _state.asStateFlow()

    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            _state.update { it.copy(phase = StartupPhase.CoreLoading) }
            val bridge = provider.initialize()
            if (bridge == null) {
                // Let the repository clear its skeleton; then surface the reason.
                chats.refresh()
                val reason = (provider.status.value as? BridgeStatus.Unavailable)?.reason
                    ?: "native core unavailable"
                _state.update {
                    it.copy(phase = StartupPhase.Failed, detail = reason)
                }
                return@launch
            }
            chats.refresh()
            ghost.load()
            // Retention is applied at startup: recalled rows outside the window
            // are dropped once per launch instead of on every delete.
            ghost.pruneRetention()
            _state.update {
                it.copy(
                    phase = StartupPhase.SyncDeferred,
                    bridgeStatus = BridgeStatus.Ready(bridge.version),
                    detail = "Local data ready; network sync arrives with the MTProto stage.",
                )
            }
        }
    }
}
