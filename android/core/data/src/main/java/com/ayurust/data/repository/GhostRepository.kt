package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.GhostAction
import com.ayurust.data.model.GhostAuditEntry
import com.ayurust.data.model.GhostDecision
import com.ayurust.data.model.GhostSettings
import com.ayurust.data.model.GhostSettingsPatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Ghost Mode state. Each flag is independent; toggling one persists just that
 * key through the Rust core. There is no worker, timer or service behind these
 * settings — policies are evaluated synchronously at the call site.
 */
class GhostRepository(
    private val provider: AyuBridgeProvider,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _settings = MutableStateFlow(GhostSettings())
    val settings: StateFlow<GhostSettings> = _settings.asStateFlow()

    private val _audit = MutableStateFlow<List<GhostAuditEntry>>(emptyList())
    val audit: StateFlow<List<GhostAuditEntry>> = _audit.asStateFlow()

    private val _antiRecall = MutableStateFlow(true)
    val antiRecall: StateFlow<Boolean> = _antiRecall.asStateFlow()

    /** Days recalled messages are kept; 0 means unlimited. */
    private val _retentionDays = MutableStateFlow(0)
    val retentionDays: StateFlow<Int> = _retentionDays.asStateFlow()

    suspend fun load() {
        val bridge = provider.bridge ?: return
        try {
            val settings = withContext(dispatcher) { bridge.ghostSettings() }
            _settings.value = settings
            _antiRecall.value = withContext(dispatcher) { bridge.antiRecallEnabled() }
            _retentionDays.value = withContext(dispatcher) { bridge.antiRecallRetentionDays() }
            refreshAudit()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Keep defaults; the settings screen reports unavailable state.
        }
    }

    /** AyuGram-style anti-recall switch; stored as a plain core setting. */
    suspend fun setAntiRecall(enabled: Boolean): Boolean {
        val bridge = provider.bridge ?: return false
        return try {
            val applied = withContext(dispatcher) { bridge.setAntiRecall(enabled, clock()) }
            _antiRecall.value = applied
            applied
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Stores the retention window and immediately prunes rows outside it.
     * Returns the number of recalled rows removed.
     */
    suspend fun setRetention(days: Int): Int {
        val bridge = provider.bridge ?: return 0
        return try {
            val applied = withContext(dispatcher) {
                bridge.setAntiRecallRetention(days, clock())
            }
            _retentionDays.value = applied
            withContext(dispatcher) { bridge.pruneAntiRecall(clock()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            0
        }
    }

    /** Applies the stored window once per launch; safe to call repeatedly. */
    suspend fun pruneRetention(): Int {
        val bridge = provider.bridge ?: return 0
        return try {
            withContext(dispatcher) { bridge.pruneAntiRecall(clock()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            0
        }
    }

    suspend fun update(patch: GhostSettingsPatch): GhostSettings? {
        val bridge = provider.bridge ?: return null
        return try {
            val updated = withContext(dispatcher) {
                bridge.updateGhostSettings(patch, clock())
            }
            _settings.value = updated
            refreshAudit()
            updated
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun refreshAudit() {
        val bridge = provider.bridge ?: return
        try {
            _audit.value = withContext(dispatcher) { bridge.ghostAudit(64) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Diagnostics only.
        }
    }

    suspend fun clearAudit() {
        val bridge = provider.bridge ?: return
        try {
            withContext(dispatcher) { bridge.clearGhostAudit() }
            _audit.value = emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Diagnostics only.
        }
    }

    /** Network layer calls this before every status-bearing request. */
    suspend fun decide(action: GhostAction): GhostDecision {
        val bridge = provider.bridge ?: return GhostDecision.ALLOW
        return try {
            withContext(dispatcher) { bridge.ghostDecide(action, clock()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            GhostDecision.ALLOW
        }
    }
}
