package com.ayurust.data.repository

import com.ayurust.data.bridge.AyuBridge
import com.ayurust.data.bridge.AyuBridgeProvider
import com.ayurust.data.model.PluginInfo
import com.ayurust.data.model.PluginInspection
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
        it.setPluginEnabled(id, enabled).also { refreshInternal() }
    }

    suspend fun setGrant(
        id: String,
        permission: String,
        granted: Boolean,
    ): Result<PluginInfo> = call {
        it.setPluginGrant(id, permission, granted).also { refreshInternal() }
    }

    suspend fun uninstall(id: String): Result<Unit> = call {
        it.uninstallPlugin(id).also { refreshInternal() }
    }

    suspend fun run(id: String, eventJson: String = "{}"): Result<String> {
        val plugin = _plugins.value.firstOrNull { it.id == id }
        if (plugin?.runtime == "python") {
            return runPython(id, eventJson)
        }
        return call {
            it.pluginRun(id, eventJson)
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
                Result.failure(IllegalStateException(error.replace("\\\"", "\"")))
            } else {
                Result.success(raw)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(error)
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
