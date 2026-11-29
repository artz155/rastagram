package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
import com.ayurust.data.model.PluginRunOutput
import com.ayurust.data.model.PluginRunParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Installed-plugin list and installer operations. Packages are inspected before
 * anything is written to the registry; the UI decides which declared grants to
 * request.
 */
class PluginRepository(
    private val provider: AyuBridgeProvider,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _plugins = MutableStateFlow<List<PluginInfo>>(emptyList())
    val plugins: StateFlow<List<PluginInfo>> = _plugins.asStateFlow()

    suspend fun refresh(): Result<List<PluginInfo>> = call {
        it.plugins().also { plugins -> _plugins.value = plugins }
    }

    suspend fun safeMode(): Result<Boolean> = call {
        it.pluginSafeMode()
    }

    suspend fun setSafeMode(enabled: Boolean): Result<Boolean> = call {
        it.pluginSetSafeMode(enabled).also {
            refreshInternal()
            if (enabled) {
                PythonRuntimeProvider.runtime?.clearHooks()
                sendHooksWarmed = false
            }
        }
    }

    suspend fun inspect(path: String): Result<PluginInspection> = call {
        it.inspectPlugin(path)
    }

    suspend fun install(
        path: String,
        approved: Boolean,
        grants: List<String>,
    ): Result<PluginInfo> = call {
        it.installPlugin(path, approved, grants).also { refreshInternal() }
    }

    suspend fun setEnabled(id: String, enabled: Boolean): Result<PluginInfo> = call {
        it.setPluginEnabled(id, enabled).also { plugin ->
            refreshInternal()
            if (enabled) {
                sendHooksWarmed = false
            } else {
                forgetHooks(plugin.id)
            }
        }
    }

    suspend fun setGrant(
        id: String,
        permission: String,
        granted: Boolean,
    ): Result<PluginInfo> = call {
        it.setPluginGrant(id, permission, granted).also { plugin ->
            refreshInternal()
            if (!granted && permission == "messages.modify") forgetHooks(plugin.id)
        }
    }

    suspend fun uninstall(id: String): Result<Unit> = call {
        try {
            it.uninstallPlugin(id)
        } finally {
            refreshInternal()
            forgetHooks(id)
        }
    }

    suspend fun run(id: String, eventJson: String = "{}"): Result<String> {
        val plugin = _plugins.value.firstOrNull { it.id == id }
        if (plugin != null && !plugin.enabled) {
            return Result.failure(IllegalStateException("plugin is disabled"))
        }
        if (plugin?.runtime == "python") {
            return runPython(id, eventJson)
        }
        return call {
            it.pluginRun(id, eventJson)
        }
    }

    /** Runs a plugin menu item through the same Python/WASM path and parses it. */
    suspend fun runMenuAction(id: String, itemId: String): Result<PluginRunOutput> =
        run(id, PluginRunParser.menuClickEvent(itemId)).map(PluginRunParser::parse)

    /** Persists one or more edited settings and returns the refreshed rows. */
    suspend fun saveSettings(
        id: String,
        values: Map<String, Any?>,
    ): Result<PluginRunOutput> =
        run(id, PluginRunParser.settingsApplyEvent(values)).map(PluginRunParser::parse)

    @Volatile
    private var sendHooksWarmed = false

    /**
     * Runs the send-hook chain for an outgoing text. Enabled Python plugins are
     * executed once before the first send so the host can register their hooks;
     * a plugin that fails to load is counted by the normal run path and does not
     * block the message.
     */
    suspend fun applySendHooks(account: Long, text: String): SendHookOutcome? {
        val runtime = PythonRuntimeProvider.runtime ?: return null
        ensureSendHooksRegistered()
        val outcome = try {
            withContext(dispatcher) { runtime.sendHooks(account, text) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        outcome?.errors?.forEach { entry ->
            val id = entry.substringBefore(':').trim()
            if (id.isNotEmpty()) {
                val bridge = provider.bridge
                if (bridge != null) {
                    runCatching { reportRunOutcome(bridge, id, entry) }
                }
            }
        }
        return outcome
    }

    /** Drops a plugin's hooks immediately; its next send must re-register. */
    private fun forgetHooks(id: String) {
        PythonRuntimeProvider.runtime?.unregisterHooks(id)
        sendHooksWarmed = false
    }

    private suspend fun ensureSendHooksRegistered() {
        if (sendHooksWarmed) return
        sendHooksWarmed = true
        if (_plugins.value.isEmpty()) refresh()
        for (plugin in _plugins.value.filter {
            it.runtime == "python" &&
                it.enabled &&
                "messages.modify" in it.granted
        }) {
            runCatching { run(plugin.id) }
        }
    }

    /**
     * CPython plugins run in the app process through Chaquopy. Rust still owns
     * the registry, grants and crash counter; this method only hands the script
     * path to the runtime and turns a plugin exception into a failed Result.
     */
    private suspend fun runPython(id: String, eventJson: String): Result<String> {
        val bridge = provider.bridge
            ?: return Result.failure(IllegalStateException("Rust core is not available"))
        val runtime = PythonRuntimeProvider.runtime
            ?: return Result.failure(IllegalStateException("Python runtime is not installed"))
        return try {
            val script = withContext(dispatcher) { bridge.pluginPythonScript(id) }
                ?: return Result.failure(IllegalStateException("plugin files are missing"))
            val raw = withContext(dispatcher) {
                runtime.run(id, script.path, script.entry, eventJson, script.storageAllowed)
            }
            val error = Regex("\"error\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
                .find(raw)
                ?.groupValues
                ?.get(1)
            if (error != null) {
                val message = error.replace("\\\"", "\"")
                reportRunOutcome(bridge, id, message)
                Result.failure(IllegalStateException(message))
            } else {
                reportRunOutcome(bridge, id, null)
                Result.success(raw)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            reportRunOutcome(
                bridge,
                id,
                error.message ?: error::class.simpleName ?: "python plugin failed",
            )
            Result.failure(error)
        }
    }

    /**
     * Mirrors the Python outcome into the Rust registry. Reporting is strictly
     * best-effort: a broken report path must never replace the plugin's own
     * result or exception.
     */
    private suspend fun reportRunOutcome(bridge: AyuBridge, id: String, error: String?) {
        try {
            val updated = if (error == null) {
                bridge.pluginReportSuccess(id)
            } else {
                bridge.pluginReportFailure(id, error)
            }
            _plugins.value = _plugins.value.map { plugin ->
                if (plugin.id == id) updated else plugin
            }
            // The Rust crash budget may have auto-disabled the plugin: its hooks
            // must stop immediately, not at the next restart.
            if (!updated.enabled) forgetHooks(updated.id)
        } catch (_: Throwable) {
            // Keep the original Result and its text.
        }
    }

    suspend fun trustSigner(key: String): Result<Unit> = call {
        it.trustSigner(key)
    }

    suspend fun revokeSigner(key: String): Result<Unit> = call {
        it.revokeSigner(key)
    }

    suspend fun trustedSigners(): Result<List<String>> = call {
        it.trustedSigners()
    }

    private suspend fun refreshInternal() {
        provider.bridge?.let { _plugins.value = withContext(dispatcher) { it.plugins() } }
    }

    private suspend fun <T> call(block: suspend (AyuBridge) -> T): Result<T> {
        val bridge = provider.bridge
            ?: return Result.failure(IllegalStateException("Rust core is not available"))
        return try {
            Result.success(withContext(dispatcher) { block(bridge) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
        }
    }
}
