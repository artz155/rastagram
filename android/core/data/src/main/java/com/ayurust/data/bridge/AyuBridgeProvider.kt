package com.ayurust.data.bridge

import com.ayurust.data.model.BridgeStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the single [AyuBridge] instance and its initialization status.
 *
 * Initialization is idempotent and serialized; the UI observes [status] and
 * stays usable while the native core is loading or unavailable.
 */
class AyuBridgeProvider(
    private val open: suspend () -> AyuBridge,
) {
    private val _status = MutableStateFlow<BridgeStatus>(BridgeStatus.Idle)
    val status: StateFlow<BridgeStatus> = _status.asStateFlow()

    @Volatile
    var bridge: AyuBridge? = null
        private set

    private val mutex = Mutex()

    suspend fun initialize(): AyuBridge? {
        bridge?.let { return it }
        return mutex.withLock {
            bridge?.let { return it }
            _status.value = BridgeStatus.Loading
            runCatching { open() }
                .onSuccess { created ->
                    bridge = created
                    _status.value = BridgeStatus.Ready(created.version)
                }
                .onFailure { error ->
                    _status.value = BridgeStatus.Unavailable(
                        error.message ?: error::class.simpleName ?: "native core failed",
                    )
                }
            bridge
        }
    }
}
